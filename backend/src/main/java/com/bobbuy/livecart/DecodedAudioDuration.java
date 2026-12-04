package com.bobbuy.livecart;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

/** Uses FFmpeg demuxing and audio decoding with pipe-only I/O. */
final class DecodedAudioDuration {
    private static final Path FFMPEG = Path.of("/usr/bin/ffmpeg");
    private static final int SAMPLE_RATE = 48_000;
    private static final ScheduledExecutorService TIMEOUTS = Executors.newSingleThreadScheduledExecutor(task -> {
        Thread thread = new Thread(task, "cart-audio-decode-timeout");
        thread.setDaemon(true);
        return thread;
    });

    private DecodedAudioDuration() {}

    private static class RuntimeSupport {
        private static final List<String> DECODERS = listCapabilities("-decoders");
        private static final List<String> FORMATS = listCapabilities("-formats");
        private static final List<String> ENCODERS = listCapabilities("-encoders");
    }

    static boolean supports(boolean webm) {
        return RuntimeSupport.DECODERS.stream().anyMatch(line -> lists(line, 'A', webm ? "opus" : "aac"))
            && RuntimeSupport.FORMATS.stream().anyMatch(line -> lists(line, 'D', webm ? "matroska" : "mov"))
            && RuntimeSupport.FORMATS.stream().anyMatch(line -> lists(line, 'E', "framecrc"))
            && RuntimeSupport.ENCODERS.stream().anyMatch(line -> lists(line, 'A', "pcm_s16le"));
    }

    private static boolean lists(String line, char capability, String name) {
        String[] columns = line.strip().split("\\s+", 3);
        return columns.length == 3 && columns[0].indexOf(capability) >= 0
            && List.of(columns[1].split(",")).contains(name);
    }

    private static List<String> listCapabilities(String option) {
        if (!Files.isExecutable(FFMPEG)) return List.of();
        Process process;
        try {
            process = new ProcessBuilder(FFMPEG.toString(), "-nostdin", "-hide_banner", option)
                .redirectErrorStream(true).start();
        } catch (IOException ex) {
            return List.of();
        }
        var timeout = TIMEOUTS.schedule(process::destroyForcibly, 2, TimeUnit.SECONDS);
        try (var output = process.getInputStream()) {
            byte[] bytes = output.readNBytes(128 * 1024);
            if (bytes.length == 128 * 1024 || process.waitFor() != 0) return List.of();
            return new String(bytes, StandardCharsets.US_ASCII).lines().toList();
        } catch (IOException ex) {
            return List.of();
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            return List.of();
        } finally {
            process.destroyForcibly();
            timeout.cancel(false);
        }
    }

    static Optional<Double> read(byte[] bytes, int maxSeconds, boolean webm) {
        if (!supports(webm)) return Optional.empty();
        Process process;
        try {
            var command = new ArrayList<>(List.of(FFMPEG.toString(), "-nostdin", "-hide_banner",
                "-loglevel", "error", "-xerror", "-max_alloc", "33554432", "-err_detect", "explode",
                "-protocol_whitelist", "pipe", "-threads", "1", "-f", webm ? "matroska" : "mov"));
            command.addAll(List.of("-c:a", webm ? "opus" : "aac", "-i", "pipe:0", "-map", "0", "-c", "copy", "-c:a", "pcm_s16le",
                "-ar", "48000", "-ac", "1", "-threads", "1", "-f", "framecrc", "pipe:1"));
            process = new ProcessBuilder(command).redirectErrorStream(true).start();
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
        }, "cart-audio-decode-input");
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
