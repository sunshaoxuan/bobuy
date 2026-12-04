package com.bobbuy.livecart;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Optional;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

/** Uses FFmpeg's WebM demuxer and Opus decoder with pipe-only I/O. */
final class WebmOpusDuration {
    private static final Path FFMPEG = Path.of("/usr/bin/ffmpeg");
    private static final int SAMPLE_RATE = 48_000;
    private static final ScheduledExecutorService TIMEOUTS = Executors.newSingleThreadScheduledExecutor(task -> {
        Thread thread = new Thread(task, "cart-webm-timeout");
        thread.setDaemon(true);
        return thread;
    });

    private WebmOpusDuration() {}

    static boolean available() {
        return Files.isExecutable(FFMPEG);
    }

    static Optional<Double> read(byte[] bytes, int maxSeconds) {
        if (!available()) return Optional.empty();
        Process process;
        try {
            process = new ProcessBuilder(FFMPEG.toString(), "-nostdin", "-hide_banner", "-loglevel", "error",
                "-xerror", "-max_alloc", "33554432", "-err_detect", "explode", "-protocol_whitelist", "pipe",
                "-threads", "1", "-f", "matroska", "-c:a", "opus", "-i", "pipe:0",
                "-map", "0", "-c", "copy", "-c:a", "pcm_s16le", "-ar", "48000", "-ac", "1", "-threads", "1",
                "-f", "framecrc", "pipe:1").redirectErrorStream(true).start();
        } catch (IOException ex) {
            return Optional.empty();
        }
        var timeout = TIMEOUTS.schedule(process::destroyForcibly, 5, TimeUnit.SECONDS);
        Thread writer = new Thread(() -> {
            try (var stdin = process.getOutputStream()) {
                stdin.write(bytes);
            } catch (IOException ignored) {
                // The decoder may close its pipe early when rejecting the input.
            }
        }, "cart-webm-input");
        writer.setDaemon(true);
        writer.start();
        try (var frames = new BufferedReader(new InputStreamReader(process.getInputStream(), StandardCharsets.US_ASCII))) {
            double duration = duration(frames, (long) maxSeconds * SAMPLE_RATE);
            if (duration == 0 || process.waitFor() != 0) return Optional.empty();
            return Optional.of(duration);
        } catch (IOException | ArithmeticException | NumberFormatException ex) {
            return Optional.empty();
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            return Optional.empty();
        } finally {
            process.destroyForcibly();
            timeout.cancel(false);
        }
    }

    private static double duration(BufferedReader frames, long limit) throws IOException {
        boolean expectedTimeBase = false;
        int audioStreams = 0;
        long samples = 0;
        long end = 0;
        String line;
        while ((line = frames.readLine()) != null) {
            if (line.startsWith("#tb ")) {
                if (expectedTimeBase || !line.equals("#tb 0: 1/48000")) return 0;
                expectedTimeBase = true;
            }
            if (line.startsWith("#media_type ")) {
                if (++audioStreams != 1 || !line.equals("#media_type 0: audio")) return 0;
            }
            if (line.startsWith("#")) continue;
            String[] fields = line.split(",", 6);
            if (!expectedTimeBase || audioStreams != 1 || fields.length != 6 || !fields[0].strip().equals("0")) return 0;
            long start = Long.parseLong(fields[2].strip());
            long count = Long.parseLong(fields[3].strip());
            long size = Long.parseLong(fields[4].strip());
            if (start < 0 || count <= 0 || count > limit || size != count * 2) return 0;
            samples = Math.addExact(samples, count);
            end = Math.max(end, Math.addExact(start, count));
            if (samples > limit || end > limit) return 0;
        }
        return (double) Math.max(samples, end) / SAMPLE_RATE;
    }
}
