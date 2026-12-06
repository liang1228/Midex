package com.midex.daemon;

import static org.junit.Assert.*;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.Locale;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.IntSupplier;
import org.junit.Test;

/**
 * Verifies correctness and measures real speedup of DaemonReflectionCache
 * (FastAuthCache, TaskAccessor, and cached reflection lookup vs legacy probing).
 */
public final class DaemonPerformanceBenchmarkTest {
    public static final class FakeTaskInfo {
        public int taskId = 42;
        public int id = 42;
        public int displayId = 2;
        public boolean isRunning = true;
        public FakeComponent topActivity = new FakeComponent("com.example.browser");
        public FakeConfiguration configuration = new FakeConfiguration();
    }

    public static final class FakeComponent {
        private final String pkg;
        FakeComponent(String pkg) { this.pkg = pkg; }
        public String getPackageName() { return pkg; }
    }

    public static final class FakeConfiguration {
        public FakeWindowConfig windowConfiguration = new FakeWindowConfig();
    }

    public static final class FakeWindowConfig {
        public int getWindowingMode() { return 5; }
        public String getBounds() { return "0,0,1920,1080"; }
    }

    @Test
    public void fastAuthCacheHitsAndInvalidatesCorrectly() {
        DaemonReflectionCache.FastAuthCache cache = new DaemonReflectionCache.FastAuthCache(500L);
        AtomicInteger resolverCalls = new AtomicInteger(0);
        IntSupplier resolver = () -> {
            resolverCalls.incrementAndGet();
            return 10248;
        };

        assertEquals(10248, cache.getOrVerify(1_000L, resolver));
        assertEquals(1, resolverCalls.get());

        // Steady-state cache hit within TTL: 0 resolver invocations
        for (int i = 0; i < 10_000; i++) {
            assertEquals(10248, cache.getOrVerify(1_200L, resolver));
        }
        assertEquals(1, resolverCalls.get());

        // After TTL expiry: refreshes once
        assertEquals(10248, cache.getOrVerify(2_000L, resolver));
        assertEquals(2, resolverCalls.get());

        // Explicit package change invalidation forces immediate refresh
        cache.invalidate();
        assertEquals(10248, cache.getOrVerify(2_010L, resolver));
        assertEquals(3, resolverCalls.get());
    }

    @Test
    public void taskAccessorAndFastAuthBenchmark() throws Exception {
        FakeTaskInfo task = new FakeTaskInfo();

        // Warm up JIT for both legacy uncached reflection and cached TaskAccessor
        for (int i = 0; i < 5_000; i++) {
            readLegacyUncached(task);
            DaemonReflectionCache.TaskAccessor acc = DaemonReflectionCache.taskAccessor(task);
            acc.taskId(task, -1);
            acc.displayId(task, -1);
            acc.isRunning(task, false);
        }

        final int iterations = 25_000;

        // Baseline: legacy uncached reflection lookup (probing missing field first -> NoSuchFieldException)
        long t0 = System.nanoTime();
        int legacyChecksum = 0;
        for (int i = 0; i < iterations; i++) {
            legacyChecksum += readLegacyUncached(task);
        }
        long legacyNs = System.nanoTime() - t0;

        // Optimized: cached TaskAccessor (single class map lookup + direct cached Field read)
        long t1 = System.nanoTime();
        int cachedChecksum = 0;
        for (int i = 0; i < iterations; i++) {
            DaemonReflectionCache.TaskAccessor acc = DaemonReflectionCache.taskAccessor(task);
            cachedChecksum += acc.taskId(task, -1)
                    + acc.displayId(task, -1)
                    + (acc.isRunning(task, false) ? 1 : 0);
        }
        long cachedNs = Math.max(1L, System.nanoTime() - t1);

        assertEquals(legacyChecksum, cachedChecksum);
        double speedup = (double) legacyNs / (double) cachedNs;
        System.out.printf(
                Locale.US,
                "[BENCH] TaskAccessor reflection (%d iters): legacy=%.2f ms, cached=%.2f ms, speedup=%.1fx%n",
                iterations,
                legacyNs / 1_000_000.0,
                cachedNs / 1_000_000.0,
                speedup);
        assertTrue("Expected cached reflection accessor to be significantly faster (>20x), got " + speedup + "x",
                speedup > 20.0);

        // Benchmark FastAuthCache vs simulated SHA-256 cert digest verification
        byte[] fakeCertBytes = new byte[1024];
        for (int i = 0; i < fakeCertBytes.length; i++) fakeCertBytes[i] = (byte) (i * 31);
        String expected = DaemonSecurity.sha256Hex(fakeCertBytes);
        DaemonReflectionCache.FastAuthCache authCache = new DaemonReflectionCache.FastAuthCache(60_000L);
        IntSupplier certCheck = () -> {
            String hex = DaemonSecurity.sha256Hex(fakeCertBytes);
            return DaemonSecurity.matchesPinnedCertSha256(expected, hex) ? 10248 : -1;
        };
        authCache.getOrVerify(1_000L, certCheck); // prime cache

        final int authIters = 10_000;
        long a0 = System.nanoTime();
        int uncachedSum = 0;
        for (int i = 0; i < authIters; i++) {
            uncachedSum += certCheck.getAsInt();
        }
        long uncachedAuthNs = System.nanoTime() - a0;

        long a1 = System.nanoTime();
        int cachedSum = 0;
        for (int i = 0; i < authIters; i++) {
            cachedSum += authCache.getOrVerify(2_000L, certCheck);
        }
        long cachedAuthNs = Math.max(1L, System.nanoTime() - a1);

        assertEquals(uncachedSum, cachedSum);
        double authSpeedup = (double) uncachedAuthNs / (double) cachedAuthNs;
        System.out.printf(
                Locale.US,
                "[BENCH] FastAuthCache (%d iters): uncachedSha256=%.2f ms, cachedHit=%.2f ms, speedup=%.1fx%n",
                authIters,
                uncachedAuthNs / 1_000_000.0,
                cachedAuthNs / 1_000_000.0,
                authSpeedup);
        assertTrue("Expected FastAuthCache steady-state hit to be >100x faster than per-call cert verification, got " + authSpeedup + "x",
                authSpeedup > 100.0);
    }

    private static int readLegacyUncached(Object task) throws Exception {
        int tid = 0;
        try {
            Field missing = task.getClass().getField("mTaskId");
            tid = missing.getInt(task);
        } catch (NoSuchFieldException ignored) {
            Field f = task.getClass().getField("taskId");
            tid = f.getInt(task);
        }
        int did = 0;
        try {
            Field missing = task.getClass().getField("mDisplayId");
            did = missing.getInt(task);
        } catch (NoSuchFieldException ignored) {
            Field f = task.getClass().getField("displayId");
            did = f.getInt(task);
        }
        Field runF = task.getClass().getField("isRunning");
        boolean running = runF.getBoolean(task);
        Object top = task.getClass().getField("topActivity").get(task);
        Method m = top.getClass().getMethod("getPackageName");
        Object pkg = m.invoke(top);
        return tid + did + (running && pkg != null ? 1 : 0);
    }
}
