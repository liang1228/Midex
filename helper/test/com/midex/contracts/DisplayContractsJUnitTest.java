package com.midex.contracts;

import static org.junit.Assert.*;

import com.midex.app.RefreshCapabilities;
import com.midex.refreshunlock.LockscreenCastContract;
import com.midex.refreshunlock.ModeOverrideGuard;
import com.midex.refreshunlock.RefreshUnlockContract;
import org.junit.Test;

/**
 * Integrates Midex's core lockscreen/mode-guard/refresh contract invariants
 * into standard Gradle JUnit execution (`:helper:testDebugUnitTest`).
 */
public final class DisplayContractsJUnitTest {

    @Test
    public void lockscreenCastNeverKeepsDisplayZeroAwakeOrBypassesKeyguard() {
        assertFalse(LockscreenCastContract.shouldKeepDisplayAwake(0, 1, "Built-in"));
        assertFalse(LockscreenCastContract.shouldKeepDisplayAwake(0, 2, "Midex-fake"));
        assertFalse(LockscreenCastContract.shouldBypassKeyguard(0, 5, "Midex-25019PNF3C"));
        assertTrue(LockscreenCastContract.shouldKeepDisplayAwake(2, 2, "Mi Monitor"));
        assertFalse(LockscreenCastContract.shouldBypassKeyguard(2, 2, "Mi Monitor"));
        assertTrue(LockscreenCastContract.shouldKeepDisplayAwake(5, 5, "Midex-25019PNF3C"));
        assertTrue(LockscreenCastContract.shouldBypassKeyguard(5, 5, "Midex-25019PNF3C"));
        assertFalse(LockscreenCastContract.shouldKeepDisplayAwake(6, 5, "ScreenRecorder"));

        String on = LockscreenCastContract.report(38, true, "nonce-1");
        assertTrue(LockscreenCastContract.isLoaded(on, 38));
        assertTrue(LockscreenCastContract.isEnabled(on, 38));
        assertFalse(LockscreenCastContract.isLoaded(on, 39));
    }

    @Test
    public void modeOverrideGuardIsolatesInternalDisplayAndPreventsCollapse() {
        assertFalse(ModeOverrideGuard.shouldSuppress(
                true, true, 3200, 2136, 3200, 2136, 640, 480));
        assertTrue(ModeOverrideGuard.shouldSuppress(
                true, false, 2560, 1440, 2560, 1440, 640, 480));
        assertFalse(ModeOverrideGuard.shouldSuppress(
                true, false, 2560, 1440, 2560, 1440, 2560, 1440));
    }

    @Test
    public void refreshCapabilitiesSummaryRemainsConsistent() {
        int ver = RefreshUnlockContract.VERSION;
        String enabled = RefreshUnlockContract.report(14, true, "nonce");
        RefreshCapabilities base = new RefreshCapabilities(false, true, ver, enabled, 14);
        assertEquals(RefreshCapabilities.Tier.BASE, base.tier);
        assertFalse(base.enabled);

        RefreshCapabilities active = new RefreshCapabilities(true, true, ver, enabled, 14);
        assertEquals(RefreshCapabilities.Tier.ENABLED, active.tier);
        assertTrue(active.loaded);
        assertTrue(active.enabled);
    }
}
