package com.midex.refreshunlock;

public final class LockscreenCastContractTest {
    public static void main(String[] args) {
        // Hard security invariant: Display 0 (phone internal screen) NEVER stays awake or bypasses keyguard
        check(!LockscreenCastContract.shouldKeepDisplayAwake(0, 1, "Built-in"), "display 0 never kept awake");
        check(!LockscreenCastContract.shouldKeepDisplayAwake(0, 2, "Midex-fake"), "display 0 never kept awake even if type 2");
        check(!LockscreenCastContract.shouldKeepDisplayAwake(-1, 2, "DP"), "negative display rejected");
        check(!LockscreenCastContract.shouldBypassKeyguard(0, 5, "Midex-25019PNF3C"), "display 0 never bypasses keyguard");

        // External physical display stays awake, does NOT directly bypass keyguard on its own
        check(LockscreenCastContract.shouldKeepDisplayAwake(2, 2, "Mi Monitor"), "external DP stays awake");
        check(!LockscreenCastContract.shouldBypassKeyguard(2, 2, "Mi Monitor"), "physical external is not virtual desktop");

        // Midex virtual display stays awake AND bypasses keyguard suppression
        check(LockscreenCastContract.shouldKeepDisplayAwake(5, 5, "Midex-25019PNF3C"), "Midex VD stays awake");
        check(LockscreenCastContract.shouldBypassKeyguard(5, 5, "Midex-25019PNF3C"), "Midex VD bypasses keyguard");
        check(LockscreenCastContract.shouldKeepDisplayAwake(5, 5, "ExtBridge-25019PNF3C"), "Legacy ExtBridge VD stays awake");

        // Unrelated third-party virtual displays must NEVER stay awake or bypass keyguard
        check(!LockscreenCastContract.shouldKeepDisplayAwake(6, 5, "ScreenRecorder"), "third-party VD untouched");
        check(!LockscreenCastContract.shouldBypassKeyguard(6, 5, "ScreenRecorder"), "third-party VD keyguard untouched");
        check(!LockscreenCastContract.shouldBypassKeyguard(6, 5, null), "null name rejected");

        // Receipt validation
        String off = LockscreenCastContract.report(38, false, "initial");
        String on = LockscreenCastContract.report(38, true, "nonce-1");
        check(LockscreenCastContract.isLoaded(off, 38) && !LockscreenCastContract.isEnabled(off, 38), "loaded disabled");
        check(LockscreenCastContract.isLoaded(on, 38) && LockscreenCastContract.isEnabled(on, 38), "loaded enabled");
        check(!LockscreenCastContract.isLoaded(on, 39), "stale boot rejected");
        check(!LockscreenCastContract.isLoaded("1:38:1:", 38), "empty nonce rejected");
        check(!LockscreenCastContract.isLoaded("2:38:1:n", 38), "wrong protocol rejected");
        check(!LockscreenCastContract.isLoaded("error", 38), "error rejected");

        System.out.println("PASS: LockscreenCastContractTest (18 security & receipt cases)");
    }

    private static void check(boolean cond, String msg) {
        if (!cond) throw new AssertionError(msg);
    }
}
