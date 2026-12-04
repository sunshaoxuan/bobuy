package com.bobbuy.livecart;

import com.bobbuy.api.BobbuyApplication;
import com.bobbuy.model.Role;
import com.bobbuy.model.User;
import com.bobbuy.repository.UserRepository;
import com.bobbuy.security.JwtTokenService;
import java.io.ByteArrayOutputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Bean;

import static org.junit.jupiter.api.Assertions.*;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

@SpringBootTest(classes = {BobbuyApplication.class, CartAudioHttpTest.AdapterConfiguration.class}, webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
    "bobbuy.security.header-auth.enabled=false", "bobbuy.seed.enabled=false", "bobbuy.seed.force-reset-on-invoke=false",
    "bobbuy.cart-audio.provider=synthetic-local", "bobbuy.cart-audio.approved=true",
    "bobbuy.cart-audio.verified=true", "bobbuy.cart-audio.max-duration-seconds=1"
})
class CartAudioHttpTest {
    @LocalServerPort int port;
    @Autowired JwtTokenService tokens;
    @Autowired UserRepository users;
    @Autowired SyntheticProvider provider;

    @Test
    void acceptsChromiumOpusAndRejectsInvalidOrOverLimitAudioBeforeTheProvider() throws Exception {
        assumeTrue(DecodedAudioDuration.supports(true), "Chromium WebM integration requires /usr/bin/ffmpeg");
        int before = provider.calls.get();
        byte[] shortClip = fixture("chromium-short.webm");
        byte[] longClip = fixture("chromium-long.webm");
        assertTrue(AudioContentInspector.inspect(shortClip, 1).isPresent());
        assertTrue(AudioContentInspector.inspect(longClip, 60).orElseThrow().durationSeconds() > 1);
        String customer = token(91021203L, Role.CUSTOMER);
        String agent = token(91021204L, Role.AGENT);
        assertEquals(401, post(shortClip, null, 0.5).statusCode());
        assertEquals(403, post(shortClip, agent, 0.5).statusCode());
        var success = post(shortClip, customer, 0.5);
        assertEquals(200, success.statusCode(), success.body());
        assertEquals("{\"text\":\"Editable synthetic draft\"}", success.body());
        assertEquals(400, post(longClip, customer, 0.5).statusCode());
        assertEquals(400, post(Arrays.copyOf(shortClip, shortClip.length - 1), customer, 0.5).statusCode());
        assertEquals(before + 1, provider.calls.get());
    }

    @Test
    void acceptsDecodedAacAndRejectsMp4WithoutAudioOrWithIncompleteContent() throws Exception {
        assumeTrue(DecodedAudioDuration.supports(false), "MP4 integration requires FFmpeg with AAC support");
        int before = provider.calls.get();
        byte[] shortClip = fixture("synthetic-fragmented.mp4");
        byte[] longClip = fixture("synthetic-long.mp4");
        assertTrue(AudioContentInspector.inspect(longClip, 60).orElseThrow().durationSeconds() > 1);
        String customer = token(91021205L, Role.CUSTOMER);
        var success = post(shortClip, customer, 0.5, "audio/mp4");
        assertEquals(200, success.statusCode(), success.body());
        assertEquals("{\"text\":\"Editable synthetic draft\"}", success.body());
        assertEquals(400, post(longClip, customer, 0.5, "audio/mp4").statusCode());
        assertEquals(400, post(fixture("synthetic-no-audio.mp4"), customer, 0.5, "audio/mp4").statusCode());
        assertEquals(400, post(Arrays.copyOf(shortClip, shortClip.length / 2), customer, 0.5, "audio/mp4").statusCode());
        assertEquals(before + 1, provider.calls.get());
    }

    private byte[] fixture(String name) throws Exception {
        try (var stream = getClass().getResourceAsStream("/cart-audio/" + name)) {
            return stream.readAllBytes();
        }
    }

    private HttpResponse<String> post(byte[] audio, String bearer, double claimedDuration) throws Exception {
        return post(audio, bearer, claimedDuration, "audio/webm");
    }

    private HttpResponse<String> post(byte[] audio, String bearer, double claimedDuration, String mime) throws Exception {
        String boundary = "synthetic-audio-test-boundary";
        var body = new ByteArrayOutputStream();
        body.write(("--" + boundary + "\r\nContent-Disposition: form-data; name=\"audio\"; filename=\"synthetic-audio\"\r\n"
            + "Content-Type: " + mime + "\r\n\r\n").getBytes(StandardCharsets.UTF_8));
        body.write(audio);
        body.write(("\r\n--" + boundary + "--\r\n").getBytes(StandardCharsets.UTF_8));
        var request = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port
                + "/api/cart/audio-transcription?durationSeconds=" + claimedDuration + "&locale=en-US"))
            .header("Content-Type", "multipart/form-data; boundary=" + boundary)
            .POST(HttpRequest.BodyPublishers.ofByteArray(body.toByteArray()));
        if (bearer != null) request.header("Authorization", "Bearer " + bearer);
        return HttpClient.newHttpClient().send(request.build(), HttpResponse.BodyHandlers.ofString());
    }

    private String token(long id, Role role) {
        User user = new User(id, role.name(), role, 0);
        user.setUsername("audio-http-" + id);
        users.saveAndFlush(user);
        return tokens.createAccessToken(user);
    }

    @TestConfiguration(proxyBeanMethods = false)
    static class AdapterConfiguration {
        @Bean
        SyntheticProvider syntheticProvider() {
            return new SyntheticProvider();
        }
    }

    static class SyntheticProvider implements AudioTranscriptionProvider {
        final AtomicInteger calls = new AtomicInteger();
        public String id() { return "synthetic-local"; }
        public Set<String> supportedMimeTypes() { return Set.of("audio/webm", "audio/mp4"); }
        public String transcribe(byte[] bytes, String mime, String locale) {
            calls.incrementAndGet();
            return "Editable synthetic draft";
        }
    }
}
