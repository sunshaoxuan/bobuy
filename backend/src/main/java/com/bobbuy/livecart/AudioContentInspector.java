package com.bobbuy.livecart;

import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.Optional;

/** Reads the container itself; request filenames, MIME headers and client clocks are not trusted. */
final class AudioContentInspector {
    record Media(String mimeType, double durationSeconds) {}

    static Optional<Media> inspect(byte[] bytes, int maxDurationSeconds) {
        if (bytes == null || bytes.length < 12) return Optional.empty();
        Optional<Double> mp4 = mp4Duration(bytes);
        if (mp4.isPresent()) return Optional.of(new Media("audio/mp4", mp4.get()));
        Optional<Double> webm = isWebm(bytes) ? WebmOpusDuration.read(bytes, maxDurationSeconds) : Optional.empty();
        return webm.map(value -> new Media("audio/webm", value));
    }

    private static Optional<Double> mp4Duration(byte[] bytes) {
        if (!ascii(bytes, 4, "ftyp")) return Optional.empty();
        for (int i = 4; i + 24 < bytes.length; i++) {
            if (!ascii(bytes, i, "mvhd")) continue;
            int p = i + 4;
            int version = bytes[p] & 0xff;
            int scaleAt = p + (version == 1 ? 20 : 12);
            int durationAt = scaleAt + 4;
            if (durationAt + (version == 1 ? 8 : 4) > bytes.length) return Optional.empty();
            long scale = uint32(bytes, scaleAt);
            long duration = version == 1 ? ByteBuffer.wrap(bytes, durationAt, 8).getLong() : uint32(bytes, durationAt);
            if (scale <= 0 || duration <= 0) return Optional.empty();
            return finite((double) duration / scale);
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
    private static Optional<Double> finite(double value) { return Double.isFinite(value) && value > 0 ? Optional.of(value) : Optional.empty(); }
}
