package com.seowon.cubextest;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Generates CPU or memory pressure while Maven builds the CubeX test application.
 *
 * <p>Usage: {@code BuildStress memory <targetMiB>} or {@code BuildStress cpu <threads> <hashesPerThread>}.
 * Progress and the container's cgroup limits are printed to the build log.
 */
public final class BuildStress {
    private static final long MIB = 1024L * 1024L;
    private static final int MEMORY_CHUNK_MIB = 64;
    private static final long CPU_REPORT_INTERVAL_MILLIS = 15_000L;
    private static final long START_NANOS = System.nanoTime();
    private static volatile long sink;

    private BuildStress() {
    }

    public static void main(String[] args) throws Exception {
        if (args.length == 0) {
            throw new IllegalArgumentException("mode is required: memory or cpu");
        }
        Runtime runtime = Runtime.getRuntime();
        log("mode=" + args[0]
                + " availableProcessors=" + runtime.availableProcessors()
                + " jvmMaxHeapMiB=" + runtime.maxMemory() / MIB);
        log("cgroup memory limit=" + firstReadable("/sys/fs/cgroup/memory.max",
                "/sys/fs/cgroup/memory/memory.limit_in_bytes"));
        log("cgroup cpu limit=" + firstReadable("/sys/fs/cgroup/cpu.max",
                "/sys/fs/cgroup/cpu/cpu.cfs_quota_us", "/sys/fs/cgroup/cpu,cpuacct/cpu.cfs_quota_us"));

        switch (args[0]) {
            case "memory" -> memory(parsePositiveLong(args, 1, "targetMiB"));
            case "cpu" -> cpu((int) parsePositiveLong(args, 1, "threads"), parsePositiveLong(args, 2, "hashesPerThread"));
            default -> throw new IllegalArgumentException("unknown mode: " + args[0]);
        }
    }

    private static void memory(long targetMiB) throws InterruptedException {
        List<byte[]> retained = new ArrayList<>();
        long allocatedMiB = 0;
        log("memory stress: allocating up to " + targetMiB + " MiB in " + MEMORY_CHUNK_MIB + " MiB chunks");
        while (allocatedMiB < targetMiB) {
            byte[] chunk = new byte[(int) (MEMORY_CHUNK_MIB * MIB)];
            Arrays.fill(chunk, (byte) 1);
            retained.add(chunk);
            allocatedMiB += MEMORY_CHUNK_MIB;
            if (allocatedMiB % 256 == 0) {
                log("memory stress: allocated " + allocatedMiB + " MiB, cgroup memory usage="
                        + firstReadable("/sys/fs/cgroup/memory.current",
                                "/sys/fs/cgroup/memory/memory.usage_in_bytes"));
            }
            Thread.sleep(100);
        }
        log("memory stress: finished, retained " + retained.size() + " chunks (" + allocatedMiB + " MiB)");
    }

    private static void cpu(int threads, long hashesPerThread) throws InterruptedException {
        AtomicLong done = new AtomicLong();
        long total = threads * hashesPerThread;
        log("cpu stress: " + threads + " threads x " + hashesPerThread + " SHA-256 hashes (1 KiB each)");
        List<Thread> workers = new ArrayList<>();
        for (int i = 0; i < threads; i++) {
            int seed = i;
            Thread worker = new Thread(() -> hash(seed, hashesPerThread, done), "cpu-stress-" + i);
            worker.start();
            workers.add(worker);
        }
        for (Thread worker : workers) {
            while (worker.isAlive()) {
                worker.join(CPU_REPORT_INTERVAL_MILLIS);
                if (worker.isAlive()) {
                    log("cpu stress: " + (done.get() * 100 / total) + "% done, " + throttling());
                }
            }
        }
        log("cpu stress: finished " + total + " hashes, " + throttling());
    }

    private static void hash(int seed, long count, AtomicLong done) {
        MessageDigest digest;
        try {
            digest = MessageDigest.getInstance("SHA-256");
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
        byte[] buffer = new byte[1024];
        Arrays.fill(buffer, (byte) seed);
        long local = 0;
        for (long i = 1; i <= count; i++) {
            buffer[0] = (byte) i;
            local ^= digest.digest(buffer)[0];
            if (i % 10_000 == 0) {
                done.addAndGet(10_000);
            }
        }
        done.addAndGet(count % 10_000);
        sink ^= local;
    }

    private static String throttling() {
        for (String path : List.of("/sys/fs/cgroup/cpu.stat", "/sys/fs/cgroup/cpu/cpu.stat",
                "/sys/fs/cgroup/cpu,cpuacct/cpu.stat")) {
            try {
                List<String> throttled = Files.readAllLines(Path.of(path), StandardCharsets.UTF_8).stream()
                        .filter(line -> line.contains("throttled"))
                        .toList();
                return "cgroup throttling " + String.join(", ", throttled);
            } catch (IOException ignored) {
                // Try the next cgroup layout.
            }
        }
        return "cgroup throttling unavailable";
    }

    private static String firstReadable(String... paths) {
        for (String path : paths) {
            try {
                return Files.readString(Path.of(path), StandardCharsets.UTF_8).trim();
            } catch (IOException ignored) {
                // Try the next cgroup layout.
            }
        }
        return "unavailable";
    }

    private static long parsePositiveLong(String[] args, int index, String name) {
        if (args.length <= index) {
            throw new IllegalArgumentException(name + " is required");
        }
        long value = Long.parseLong(args[index]);
        if (value <= 0) {
            throw new IllegalArgumentException(name + " must be positive");
        }
        return value;
    }

    private static void log(String message) {
        Duration elapsed = Duration.ofNanos(System.nanoTime() - START_NANOS);
        System.out.printf("[CubeX build stress +%ds] %s%n", elapsed.toSeconds(), message);
    }
}
