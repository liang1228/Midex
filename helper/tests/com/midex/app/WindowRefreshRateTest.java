package com.midex.app;

public final class WindowRefreshRateTest {
    public static void main(String[] args) {
        // Disabled always yields 0f
        check(0f, WindowRefreshRate.targetRate(false, 120f, 120f, false), "disabled standalone");
        check(0f, WindowRefreshRate.targetRate(false, 60f, 120f, true), "disabled external");

        // Standalone (no external display): always requests highest rate even when LTPO idle at 60 Hz
        check(120f, WindowRefreshRate.targetRate(true, 120f, 120f, false), "standalone 120");
        check(120f, WindowRefreshRate.targetRate(true, 60f, 120f, false), "standalone LTPO idle 60 -> request 120");

        // External display connected and clamping internal panel to 60 Hz: yield 0f to prevent 60<->120 flicker
        check(0f, WindowRefreshRate.targetRate(true, 60f, 120f, true), "external clamped 60 vs 120 -> 0f");
        check(0f, WindowRefreshRate.targetRate(true, 60f, 144f, true), "external clamped 60 vs 144 -> 0f");

        // External display connected with refresh unlocked (internal running 120 Hz): allow 120 Hz
        check(120f, WindowRefreshRate.targetRate(true, 120f, 120f, true), "external unlocked 120 -> 120");
        check(120f, WindowRefreshRate.targetRate(true, 119.8f, 120f, true), "external unlocked within 1Hz -> 120");

        System.out.println("PASS: WindowRefreshRateTest (8 cases)");
    }

    private static void check(float expected, float actual, String msg) {
        if (Math.abs(expected - actual) > 0.01f) {
            throw new AssertionError(msg + ": expected=" + expected + " actual=" + actual);
        }
    }
}
