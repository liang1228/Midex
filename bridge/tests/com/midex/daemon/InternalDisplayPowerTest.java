package com.midex.daemon;

import java.util.ArrayList;
import java.util.List;

public final class InternalDisplayPowerTest {
    private static final class FakeBackend implements InternalDisplayPower.Backend {
        boolean nextResult = true;
        boolean awake;
        boolean partialAwake;
        final List<Integer> modes = new ArrayList<>();

        @Override
        public boolean setInternalPowerMode(int mode) {
            modes.add(mode);
            return nextResult;
        }

        @Override
        public void setKeepAwake(boolean awake) {
            this.awake = awake;
        }

        @Override
        public void setPartialKeepAwake(boolean awake) {
            this.partialAwake = awake;
        }
    }

    public static void main(String[] args) {
        FakeBackend backend = new FakeBackend();
        InternalDisplayPower.Controller ctl = new InternalDisplayPower.Controller(backend);

        // Reject screen-off when no external display is connected
        check(!ctl.setScreenOff(true, false), "must reject when no external display");
        check(!ctl.isScreenOff(), "remains on");
        check(!backend.awake, "no wakelock when rejected");
        check(backend.modes.isEmpty(), "no power mode call when rejected");

        // Backend failure keeps state clean and wakelock released
        backend.nextResult = false;
        check(!ctl.setScreenOff(true, true), "returns false on backend failure");
        check(!ctl.isScreenOff(), "remains on after backend failure");
        check(!backend.awake, "wakelock released on failure");

        // Normal enable + idempotent re-enable + manual restore
        backend.nextResult = true;
        backend.modes.clear();
        check(ctl.setScreenOff(true, true), "enables screen off");
        check(ctl.isScreenOff(), "screenOff true");
        check(backend.awake, "wakelock acquired");
        check(backend.modes.size() == 1 && backend.modes.get(0) == InternalDisplayPower.POWER_MODE_OFF, "POWER_MODE_OFF sent");

        check(ctl.setScreenOff(true, true), "idempotent enable");
        check(backend.modes.size() == 1, "idempotent enable does not resend");

        check(ctl.setScreenOff(false, true), "restores screen on");
        check(!ctl.isScreenOff(), "screenOff false");
        check(!backend.awake, "wakelock released");
        check(backend.modes.size() == 2 && backend.modes.get(1) == InternalDisplayPower.POWER_MODE_NORMAL, "POWER_MODE_NORMAL sent");

        // Auto-restore when external cable is unplugged
        backend.modes.clear();
        check(ctl.setScreenOff(true, true), "enable before detach");
        ctl.onExternalDetached();
        check(!ctl.isScreenOff(), "detach clears screenOff");
        check(!backend.awake, "detach releases wakelock");
        check(backend.modes.size() == 2 && backend.modes.get(1) == InternalDisplayPower.POWER_MODE_NORMAL, "detach restores panel");

        // Power button sleep event releases wakelock without forcing panel back on
        backend.modes.clear();
        check(ctl.setScreenOff(true, true), "enable before sleep");
        ctl.onSystemScreenEvent(false);
        check(!ctl.isScreenOff(), "sleep clears screenOff");
        check(!backend.awake, "sleep releases wakelock");
        check(backend.modes.size() == 1, "sleep does not force NORMAL while sleeping");

        // Shutdown always restores panel and releases wakelock
        backend.modes.clear();
        check(ctl.setScreenOff(true, true), "enable before shutdown");
        ctl.onShutdown();
        check(!ctl.isScreenOff(), "shutdown clears screenOff");
        check(!backend.awake, "shutdown releases wakelock");
        check(backend.modes.size() == 2 && backend.modes.get(1) == InternalDisplayPower.POWER_MODE_NORMAL, "shutdown restores panel");

        // Lockscreen partial wakelock follows setting + external attachment, releases on detach/shutdown
        ctl.syncLockscreenKeepAwake(true, false);
        check(!backend.partialAwake, "no partial wakelock without external display");
        ctl.syncLockscreenKeepAwake(true, true);
        check(backend.partialAwake, "partial wakelock held with external display");
        ctl.onExternalDetached();
        check(!backend.partialAwake, "detach releases partial wakelock");
        ctl.syncLockscreenKeepAwake(true, true);
        check(backend.partialAwake, "partial wakelock re-acquired");
        ctl.onShutdown();
        check(!backend.partialAwake, "shutdown releases partial wakelock");

        System.out.println("PASS: InternalDisplayPowerTest (all safety invariants verified)");
    }

    private static void check(boolean cond, String msg) {
        if (!cond) throw new AssertionError(msg);
    }
}
