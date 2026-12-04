package com.bobbuy.livecart;

import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.Optional;

/** Reads the container itself; request filenames, MIME headers and client clocks are not trusted. */
final class AudioContentInspector {
    record Media(String mimeType, double durationSeconds) {}

    static Optional<Media> inspect(byte[] bytes, int maxDurationSeconds) {
        if (bytes == null || bytes.length < 12) return Optional.empty();
        if (ascii(bytes, 4, "ftyp")) {
            return DecodedAudioDuration.read(bytes, maxDurationSeconds, false).map(value -> new Media("audio/mp4", value));
        }
        if (isWebm(bytes)) {
            return DecodedAudioDuration.read(bytes, maxDurationSeconds, true).map(value -> new Media("audio/webm", value));
        }
        return Optional.empty();
    }

    private static boolean isWebm(byte[] bytes) {
        if (uint32(bytes, 0) != 0x1a45dfa3L) return false;
        Vint header = vint(bytes, 4, bytes.length, true);
        if (header == null || header.value > bytes.length - header.end) return false;
        int end = header.end + (int) header.value;
        for (int cursor = header.end; cursor < end;) {
            Vint id = vint(bytes, cursor, end, false);
            if (id == null) return false;
            Vint size = vint(bytes, id.end, end, true);
            if (size == null || size.value > end - size.end) return false;
            if (id.value == 0x4282) return size.value == 4 && ascii(bytes, size.end, "webm");
            cursor = size.end + (int) size.value;
        }
        return false;
    }

    private record Vint(int end, long value) {}

    private static Vint vint(byte[] bytes, int offset, int end, boolean size) {
        if (offset >= end) return null;
        int first = bytes[offset] & 0xff;
        if (first == 0) return null;
        int length = Integer.numberOfLeadingZeros(first) - 23;
        if (length > end - offset || (!size && length > 4)) return null;
        long value = size ? first & (0xff >>> length) : first;
        for (int i = 1; i < length; i++) value = (value << 8) | (bytes[offset + i] & 0xff);
        if (size && value == (1L << (7 * length)) - 1) return null;
        return new Vint(offset + length, value);
    }

    private static long uint32(byte[] bytes, int offset) { return Integer.toUnsignedLong(ByteBuffer.wrap(bytes, offset, 4).getInt()); }
    private static boolean ascii(byte[] bytes, int offset, String text) { return offset >= 0 && offset + text.length() <= bytes.length && text.equals(new String(bytes, offset, text.length(), StandardCharsets.US_ASCII)); }
}
