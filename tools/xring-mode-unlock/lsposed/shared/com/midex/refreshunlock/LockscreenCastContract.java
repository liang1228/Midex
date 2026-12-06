package com.midex.refreshunlock;

/** Independent contract and security predicates for lockscreen-independent external casting. */
public final class LockscreenCastContract {
    public static final String SETTING = "midex_lockscreen_cast";
    public static final String REQUEST = "midex_lockscreen_cast_request";
    public static final String STATUS = "midex_lockscreen_cast_status";
    private static final int PROTOCOL = 1;

    private LockscreenCastContract() {}

    public static boolean isMidexDisplayName(String displayName) {
        return displayName != null
                && (displayName.startsWith("Midex-") || displayName.startsWith("ExtBridge-"));
    }

    /**
     * External physical displays (type 2) and Midex virtual desktops (type 5) stay awake
     * while the default internal display (id 0) turns off and locks normally.
     */
    public static boolean shouldKeepDisplayAwake(int displayId, int displayType, String displayName) {
        if (displayId <= 0) return false;
        if (displayType == 2) return true;
        return displayType == 5 && isMidexDisplayName(displayName);
    }

    /**
     * Only the Midex virtual desktop bypasses Keyguard visibility suppression.
     * Display 0 (phone internal screen) is strictly excluded and remains fully locked.
     */
    public static boolean shouldBypassKeyguard(int displayId, int displayType, String displayName) {
        if (displayId <= 0) return false;
        return displayType == 5 && isMidexDisplayName(displayName);
    }

    public static String report(int boot, boolean enabled, String nonce) {
        return PROTOCOL + ":" + boot + ":" + (enabled ? "1" : "0") + ":" + nonce;
    }

    public static boolean isLoaded(String report, int boot) {
        if (boot < 0 || report == null) return false;
        String[] parts = report.split(":", -1);
        return parts.length == 4
                && String.valueOf(PROTOCOL).equals(parts[0])
                && String.valueOf(boot).equals(parts[1])
                && ("0".equals(parts[2]) || "1".equals(parts[2]))
                && !parts[3].isEmpty();
    }

    public static boolean isEnabled(String report, int boot) {
        return isLoaded(report, boot) && "1".equals(report.split(":", -1)[2]);
    }
}
