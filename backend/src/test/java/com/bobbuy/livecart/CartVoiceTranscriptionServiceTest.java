package com.bobbuy.livecart;

import com.bobbuy.api.response.ApiException;
import java.time.Clock;
import java.time.Duration;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockMultipartFile;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class CartVoiceTranscriptionServiceTest {
    private final AudioTranscriptionProvider mock = new AudioTranscriptionProvider() {
        public String id() { return "contract-mock"; }
        public Set<String> supportedMimeTypes() { return Set.of("audio/webm", "audio/mp4"); }
        public String transcribe(byte[] bytes, String mime, String locale) { return " two cartons of milk "; }
    };

    private CartVoiceTranscriptionService service(boolean approved, int rate) {
        return new CartVoiceTranscriptionService(List.of(mock), "contract-mock", approved, approved, 60, 100, 1, rate, Duration.ofMinutes(1), Clock.systemUTC(), Duration.ofSeconds(30));
    }

    @Test
    void fixtureDurationIsReadable() {
        var media = AudioContentInspector.inspect(mp4(12.5));
        assertTrue(media.isPresent(), java.util.Arrays.toString(mp4(12.5)));
        assertEquals(12.5, media.get().durationSeconds(), 0.01);
        assertEquals("audio/mp4", media.get().mimeType());
        var webm = AudioContentInspector.inspect(webm(2000f));
        assertTrue(webm.isPresent());
        assertEquals("audio/webm", webm.get().mimeType());
        assertEquals(2.0, webm.get().durationSeconds(), 0.05);
    }

    @Test
    void mockProviderHasRepeatableCapabilityAndTranscriptContract() {
        var service = service(true, 2);
        assertTrue(service.capability().enabled());
        assertEquals(List.of("audio/mp4", "audio/webm"), service.capability().mimeTypes());
        var file = new MockMultipartFile("audio", "clip.mp4", "audio/mp4", mp4(12.5));
        assertEquals("two cartons of milk", service.transcribe("customer-1", file, 12.5, "en-US").text());
    }

    @Test
    void remainsHiddenWithoutApprovalAndRejectsSpoofedFormatDurationLimitsAndRate() {
        assertFalse(service(false, 2).capability().enabled());
        var service = service(true, 1);
        assertThrows(ApiException.class, () -> service.transcribe("a", new MockMultipartFile("audio", "x.mp4", "audio/mp4", new byte[]{1}), 2, "en"));
        assertThrows(ApiException.class, () -> service.transcribe("a", new MockMultipartFile("audio", "x.webm", "audio/webm", mp4(2)), 2, "en"));
        assertThrows(ApiException.class, () -> service.transcribe("a", new MockMultipartFile("audio", "x.mp4", "audio/mp4", mp4(61)), 61, "en"));
        assertThrows(ApiException.class, () -> service.transcribe("a", new MockMultipartFile("audio", "x.mp4", "audio/mp4", mp4(20)), 2, "en"));
        service.transcribe("b", new MockMultipartFile("audio", "x.mp4", "audio/mp4", mp4(2)), 2, "en");
        assertThrows(ApiException.class, () -> service.transcribe("b", new MockMultipartFile("audio", "x.mp4", "audio/mp4", mp4(2)), 2, "en"));
    }

    @Test
    void timeoutInterruptsProviderWorkerAndReleasesConcurrency() throws Exception {
        CountDownLatch interrupted = new CountDownLatch(1);
        AudioTranscriptionProvider blocking = new AudioTranscriptionProvider() {
            public String id() { return "blocking"; }
            public Set<String> supportedMimeTypes() { return Set.of("audio/mp4"); }
            public String transcribe(byte[] bytes, String mime, String locale) throws Exception {
                try {
                    Thread.sleep(30_000);
                    return "late";
                } catch (InterruptedException ex) {
                    interrupted.countDown();
                    throw ex;
                }
            }
        };
        var service = new CartVoiceTranscriptionService(List.of(blocking), "blocking", true, true, 60, 100, 1, 5, Duration.ofMinutes(1), Clock.systemUTC(), Duration.ofMillis(150));
        var first = assertThrows(ApiException.class, () -> service.transcribe("a", new MockMultipartFile("audio", "x.mp4", "audio/mp4", mp4(2)), 2, "en"));
        var second = assertThrows(ApiException.class, () -> service.transcribe("a", new MockMultipartFile("audio", "x.mp4", "audio/mp4", mp4(2)), 2, "en"));
        assertEquals("audio.failed", first.getMessage());
        assertEquals("audio.failed", second.getMessage());
    }

    private static byte[] mp4(double seconds) {
        byte[] out = new byte[64];
        System.arraycopy("ftyp".getBytes(), 0, out, 4, 4);
        System.arraycopy("mvhd".getBytes(), 0, out, 16, 4);
        java.nio.ByteBuffer buffer = java.nio.ByteBuffer.wrap(out);
        buffer.putInt(32, 1000);
        buffer.putInt(36, Math.max(1, (int) (seconds * 1000)));
        return out;
    }

    private static byte[] webm(float ticks) {
        byte[] out = new byte[16];
        out[0] = 0x1a;
        out[1] = 0x45;
        out[2] = (byte) 0xdf;
        out[3] = (byte) 0xa3;
        out[4] = 0x44;
        out[5] = (byte) 0x89;
        out[6] = (byte) 0x84;
        java.nio.ByteBuffer.wrap(out).putFloat(7, ticks);
        return out;
    }
}
