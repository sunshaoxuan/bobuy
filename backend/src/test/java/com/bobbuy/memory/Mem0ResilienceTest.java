package com.bobbuy.memory;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.Executors;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.TimeoutException;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.web.client.RestClient;

class Mem0ResilienceTest {
    private final AtomicInteger requests = new AtomicInteger();
    private volatile int status = 503;
    private volatile long delayMillis;
    private HttpServer server;
    private ExecutorService executor;

    @BeforeEach
    void startFixture() throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", this::respond);
        executor = Executors.newCachedThreadPool();
        server.setExecutor(executor);
        server.start();
    }

    @AfterEach
    void stopFixture() { server.stop(0); executor.shutdownNow(); }

    @Test
    void rejectsTheFourthCallThenUsesOneHalfOpenProbeAfterCooldown() throws Exception {
        Mem0MemoryService service = service(Duration.ofMillis(300), Duration.ofMillis(500), Duration.ofMillis(120));

        for (int i = 0; i < 3; i++)
            assertThatThrownBy(() -> service.list(1)).isNotInstanceOf(MemoryCircuitOpenException.class);
        assertThat(requests).hasValue(3);
        assertThat(service.permitsRequest()).isFalse();
        assertThatThrownBy(() -> service.list(1)).isInstanceOf(MemoryCircuitOpenException.class)
            .hasMessage("External memory is temporarily unavailable");
        assertThat(requests).hasValue(3);

        Thread.sleep(150);
        status = 200;
        assertThat(service.list(1)).isEmpty();
        assertThat(service.permitsRequest()).isTrue();
        assertThat(service.list(1)).isEmpty();
        assertThat(requests).hasValue(5);
    }

    @Test
    void enforcesSeparateOverallReadAndWriteDeadlines() {
        Mem0MemoryService service = service(Duration.ofMillis(100), Duration.ofMillis(600), Duration.ofSeconds(1));
        status = 200;
        delayMillis = 300;

        long readStarted = System.nanoTime();
        assertThatThrownBy(() -> service.list(2)).hasRootCauseInstanceOf(TimeoutException.class);
        assertThat(Duration.ofNanos(System.nanoTime() - readStarted)).isLessThan(Duration.ofMillis(500));

        service.write(2, 3, "batch", List.of("偏好无糖"), List.of());
        assertThat(requests).hasValue(2);
    }

    private Mem0MemoryService service(Duration read, Duration write, Duration cooldown) {
        return new Mem0MemoryService(RestClient.builder(), new PreferenceSanitizer(),
            "http://127.0.0.1:" + server.getAddress().getPort(), "placeholder", read, write, cooldown);
    }

    private void respond(HttpExchange exchange) throws IOException {
        requests.incrementAndGet();
        try (exchange) {
            try { Thread.sleep(delayMillis); }
            catch (InterruptedException interrupted) { Thread.currentThread().interrupt(); }
            if (status == 204) {
                exchange.sendResponseHeaders(204, -1);
                return;
            }
            byte[] body = (status == 200 ? "{\"results\":[]}" : "unavailable").getBytes();
            exchange.getResponseHeaders().set("Content-Type", "application/json");
            exchange.sendResponseHeaders(status, body.length);
            try { exchange.getResponseBody().write(body); }
            catch (IOException clientTimedOut) { /* Expected for the deadline fixture. */ }
        }
    }
}
