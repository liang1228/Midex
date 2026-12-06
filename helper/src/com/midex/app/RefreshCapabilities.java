package com.midex.app;

import com.midex.refreshunlock.LockscreenCastContract;
import com.midex.refreshunlock.RefreshUnlockContract;
import com.midex.refreshunlock.WindowDecorationContract;

/** Permission and module state; independent of Android so the gate can be tested on the host. */
public final class RefreshCapabilities {
    public enum Tier { BASE, UNSUPPORTED, INSTALL, UPDATE, ACTIVATE, READY, ENABLED }

    public final Tier tier;
    public final boolean rootPresent;
    public final boolean installed;
    public final boolean loaded;
    public final boolean enabled;
    public final boolean windowsLoaded;
    public final boolean squareWindows;
    public final boolean nativeCaption;
    public final boolean lockscreenCastLoaded;
    public final boolean lockscreenCastEnabled;
    public final boolean legacy;

    public RefreshCapabilities(boolean rootPresent, boolean supported, long installedVersion,
            String report, int boot) {
        this(rootPresent, supported, installedVersion, report, null, null, boot, false);
    }

    public RefreshCapabilities(boolean rootPresent, boolean supported, long installedVersion,
            String report, String windowsReport, int boot) {
        this(rootPresent, supported, installedVersion, report, windowsReport, null, boot, false);
    }

    RefreshCapabilities(boolean rootPresent, boolean supported, long installedVersion,
            String report, String windowsReport, int boot, boolean legacy) {
        this(rootPresent, supported, installedVersion, report, windowsReport, null, boot, legacy);
    }

    RefreshCapabilities(boolean rootPresent, boolean supported, long installedVersion,
            String report, String windowsReport, String lockscreenReport, int boot, boolean legacy) {
        this.rootPresent = rootPresent;
        this.legacy = legacy;
        installed = installedVersion > 0;
        loaded = rootPresent && supported && installedVersion == RefreshUnlockContract.VERSION
                && RefreshUnlockContract.isLoaded(report, boot);
        enabled = loaded && RefreshUnlockContract.isEnabled(report, boot);
        windowsLoaded = rootPresent && supported && installedVersion == RefreshUnlockContract.VERSION
                && WindowDecorationContract.isLoaded(windowsReport, boot);
        squareWindows = windowsLoaded && WindowDecorationContract.square(windowsReport, boot);
        nativeCaption = windowsLoaded && WindowDecorationContract.caption(windowsReport, boot);
        lockscreenCastLoaded = rootPresent && supported && installedVersion == RefreshUnlockContract.VERSION
                && LockscreenCastContract.isLoaded(lockscreenReport, boot);
        lockscreenCastEnabled = lockscreenCastLoaded && LockscreenCastContract.isEnabled(lockscreenReport, boot);
        if (!rootPresent) tier = Tier.BASE;
        else if (!supported) tier = Tier.UNSUPPORTED;
        else if (!installed) tier = Tier.INSTALL;
        else if (installedVersion != RefreshUnlockContract.VERSION) tier = Tier.UPDATE;
        else if (!loaded) tier = Tier.ACTIVATE;
        else tier = enabled ? Tier.ENABLED : Tier.READY;
    }

    public String summary() {
        switch (tier) {
            case UNSUPPORTED: return "当前固件暂无适配";
            case INSTALL: return "内置模块不可用";
            case UPDATE: return "可迁移到主 App 内置扩展";
            case ACTIVATE: return "等待在 LSPosed 中启用并重启设备";
            case READY: return "模块已加载，内屏限刷解锁未开启";
            case ENABLED: return "模块已加载，内屏限刷解锁已开启";
            default: return "使用原有显示设置";
        }
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) return true;
        if (!(o instanceof RefreshCapabilities)) return false;
        RefreshCapabilities r = (RefreshCapabilities) o;
        return tier == r.tier
                && rootPresent == r.rootPresent
                && installed == r.installed
                && loaded == r.loaded
                && enabled == r.enabled
                && windowsLoaded == r.windowsLoaded
                && squareWindows == r.squareWindows
                && nativeCaption == r.nativeCaption
                && lockscreenCastLoaded == r.lockscreenCastLoaded
                && lockscreenCastEnabled == r.lockscreenCastEnabled
                && legacy == r.legacy;
    }

    @Override
    public int hashCode() {
        return java.util.Objects.hash(tier, rootPresent, installed, loaded, enabled,
                windowsLoaded, squareWindows, nativeCaption,
                lockscreenCastLoaded, lockscreenCastEnabled, legacy);
    }
}
