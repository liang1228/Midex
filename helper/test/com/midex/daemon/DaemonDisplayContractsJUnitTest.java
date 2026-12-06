package com.midex.daemon;

import static org.junit.Assert.*;

import java.util.ArrayList;
import java.util.List;
import org.junit.Test;

/**
 * Package-level JUnit tests for daemon display/power contract classes.
 */
public final class DaemonDisplayContractsJUnitTest {

    @Test
    public void internalDisplayPowerFailsSafeOnDetachAndShutdown() {
        List<Integer> modes = new ArrayList<>();
        boolean[] awake = {false};
        boolean[] partial = {false};
        InternalDisplayPower.Controller ctl = new InternalDisplayPower.Controller(
                new InternalDisplayPower.Backend() {
                    @Override public boolean setInternalPowerMode(int mode) {
                        modes.add(mode);
                        return true;
                    }
                    @Override public void setKeepAwake(boolean a) { awake[0] = a; }
                    @Override public void setPartialKeepAwake(boolean a) { partial[0] = a; }
                });

        assertFalse(ctl.setScreenOff(true, false));
        assertTrue(modes.isEmpty());

        assertTrue(ctl.setScreenOff(true, true));
        assertTrue(ctl.isScreenOff());
        assertTrue(awake[0]);
        assertEquals(Integer.valueOf(InternalDisplayPower.POWER_MODE_OFF), modes.get(0));

        ctl.onExternalDetached();
        assertFalse(ctl.isScreenOff());
        assertFalse(awake[0]);
        assertEquals(Integer.valueOf(InternalDisplayPower.POWER_MODE_NORMAL), modes.get(1));

        ctl.syncLockscreenKeepAwake(true, true);
        assertTrue(partial[0]);
        ctl.onShutdown();
        assertFalse(partial[0]);
    }

    @Test
    public void incomingCallRestoresInternalScreenAndLeaseRenewalRefreshesHeldLocks() {
        List<Integer> modes = new ArrayList<>();
        int[] keepAwakeCalls = {0};
        int[] partialCalls = {0};
        boolean[] awake = {false};
        boolean[] partial = {false};
        InternalDisplayPower.Controller ctl = new InternalDisplayPower.Controller(
                new InternalDisplayPower.Backend() {
                    @Override public boolean setInternalPowerMode(int mode) {
                        modes.add(mode);
                        return true;
                    }
                    @Override public void setKeepAwake(boolean a) {
                        awake[0] = a;
                        if (a) keepAwakeCalls[0]++;
                    }
                    @Override public void setPartialKeepAwake(boolean a) {
                        partial[0] = a;
                        if (a) partialCalls[0]++;
                    }
                });

        assertFalse(ctl.onIncomingCall());
        assertTrue(ctl.setScreenOff(true, true));
        ctl.syncLockscreenKeepAwake(true, true);
        assertEquals(1, keepAwakeCalls[0]);
        assertEquals(1, partialCalls[0]);

        // Periodic lease renewal refreshes active locks without altering panel mode
        ctl.renewLeasesIfHeld();
        assertEquals(2, keepAwakeCalls[0]);
        assertEquals(2, partialCalls[0]);
        assertEquals(1, modes.size());

        // Incoming voice call immediately wakes internal OLED panel
        assertTrue(ctl.onIncomingCall());
        assertFalse(ctl.isScreenOff());
        assertFalse(awake[0]);
        assertEquals(Integer.valueOf(InternalDisplayPower.POWER_MODE_NORMAL), modes.get(1));
        assertFalse(ctl.onIncomingCall());
    }

    @Test
    public void externalModeVerificationEnforcesDrmReadbackAgreement() {
        assertTrue(ExternalModeVerification.agreesWithDrm(2560, 1440, 100f, 100f, "2560 1440 99.94644"));
        assertFalse(ExternalModeVerification.agreesWithDrm(2560, 1440, 100f, 60f, "2560 1440 99.94644"));
        assertFalse(ExternalModeVerification.agreesWithDrm(2560, 1440, 100f, 100f, "1920 1080 99.94644"));
        assertFalse(ExternalModeVerification.agreesWithDrm(2560, 1440, 100f, 100f, null));
    }
}
