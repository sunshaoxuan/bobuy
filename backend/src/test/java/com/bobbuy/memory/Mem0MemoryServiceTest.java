package com.bobbuy.memory;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.web.client.RestClient;

class Mem0MemoryServiceTest {
    private final List<Call> calls = new CopyOnWriteArrayList<>();
    private HttpServer server;
    private Mem0MemoryService service;

    @BeforeEach
    void startMem0Fixture() throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", this::handleRequest);
        server.start();
        service = new Mem0MemoryService(RestClient.builder(), new PreferenceSanitizer(),
            "http://127.0.0.1:" + server.getAddress().getPort(), "placeholder");
    }

    @AfterEach
    void stopMem0Fixture() {
        server.stop(0);
    }

    @Test
    void normalDeleteRequiresStrictEmptyGetInTheSameUserNamespace() {
        service.deleteUser(42);

        assertThat(calls).containsExactly(
            new Call("DELETE", "/entities/user/bobuy_42", "placeholder"),
            new Call("GET", "/memories?user_id=bobuy_42", "placeholder"));
    }

    @Test
    void nonEmptyOrMalformedReadbackCannotConfirmDeletion() {
        assertThatThrownBy(() -> service.deleteUser(7)).isInstanceOf(IllegalStateException.class)
            .hasMessage("Mem0 deletion was not confirmed");
        assertThatThrownBy(() -> service.deleteUser(8)).isInstanceOf(IllegalStateException.class)
            .hasMessage("Invalid Mem0 response");

        assertThat(calls).containsExactly(
            new Call("DELETE", "/entities/user/bobuy_7", "placeholder"),
            new Call("GET", "/memories?user_id=bobuy_7", "placeholder"),
            new Call("DELETE", "/entities/user/bobuy_8", "placeholder"),
            new Call("GET", "/memories?user_id=bobuy_8", "placeholder"));
    }

    private void handleRequest(HttpExchange exchange) throws IOException {
        try (exchange) {
            calls.add(new Call(exchange.getRequestMethod(), exchange.getRequestURI().toString(),
                exchange.getRequestHeaders().getFirst("X-API-Key")));
            if ("DELETE".equals(exchange.getRequestMethod())) {
                exchange.sendResponseHeaders(204, -1);
                return;
            }

            String response = switch (exchange.getRequestURI().getQuery()) {
                case "user_id=bobuy_7" -> """
                    {"results":[{"id":"late","memory":"I prefer tea"}]}
                    """;
                case "user_id=bobuy_8" -> "{}";
                default -> "{\"results\":[]}";
            };
            byte[] body = response.getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().set("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, body.length);
            exchange.getResponseBody().write(body);
        }
    }

    private record Call(String method, String uri, String apiKey) {}
}
