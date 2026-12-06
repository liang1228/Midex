package com.midex.daemon;

import android.content.Context;
import android.hardware.display.DisplayManager;
import android.os.IBinder;
import android.os.PowerManager;
import android.view.Display;

import java.lang.reflect.Method;

/**
 * Controls the physical internal display panel power independently from PowerManager sleep,
 * allowing external DP/HDMI casting to continue while the phone OLED stays dark and touch-suspended.
 */
final class InternalDisplayPower {
    static final int POWER_MODE_OFF = 0;
    static final int POWER_MODE_NORMAL = 2;
    /** Leased wakelock expires automatically if daemon ever stalls; renewed every 10 minutes. */
    static final long WAKELOCK_LEASE_MS = 30L * 60_000L;
    static final long WAKELOCK_RENEW_MS = 10L * 60_000L;

    interface Backend {
        boolean setInternalPowerMode(int mode);
        void setKeepAwake(boolean awake);
        default void setPartialKeepAwake(boolean awake) {}
    }

    static final class Controller {
        private final Backend backend;
        private boolean screenOff;
        private boolean lockscreenPartialAwake;

        Controller(Backend backend) {
            this.backend = backend;
        }

        synchronized boolean isScreenOff() {
            return screenOff;
        }

        synchronized void syncLockscreenKeepAwake(boolean enabled, boolean hasExternalDisplay) {
            boolean want = enabled && hasExternalDisplay;
            if (want == lockscreenPartialAwake) return;
            backend.setPartialKeepAwake(want);
            lockscreenPartialAwake = want;
        }

        synchronized boolean setScreenOff(boolean off, boolean hasExternalDisplay) {
            if (off) {
                if (!hasExternalDisplay) return false;
                if (screenOff) return true;
                if (!backend.setInternalPowerMode(POWER_MODE_OFF)) {
                    backend.setKeepAwake(false);
                    return false;
                }
                backend.setKeepAwake(true);
                screenOff = true;
                return true;
            }
            backend.setKeepAwake(false);
            boolean ok = !screenOff || backend.setInternalPowerMode(POWER_MODE_NORMAL);
            screenOff = false;
            return ok;
        }

        synchronized void onExternalDetached() {
            if (lockscreenPartialAwake) {
                backend.setPartialKeepAwake(false);
                lockscreenPartialAwake = false;
            }
            if (!screenOff) return;
            backend.setKeepAwake(false);
            backend.setInternalPowerMode(POWER_MODE_NORMAL);
            screenOff = false;
        }

        synchronized void onSystemScreenEvent(boolean screenOn) {
            if (!screenOff) return;
            backend.setKeepAwake(false);
            if (screenOn) {
                backend.setInternalPowerMode(POWER_MODE_NORMAL);
            }
            screenOff = false;
        }

        /** Immediately restores the internal phone screen on an incoming voice call. */
        synchronized boolean onIncomingCall() {
            if (!screenOff) return false;
            backend.setKeepAwake(false);
            backend.setInternalPowerMode(POWER_MODE_NORMAL);
            screenOff = false;
            return true;
        }

        /** Refreshes leased wakelocks while active; safe no-op when neither lock is held. */
        synchronized void renewLeasesIfHeld() {
            if (screenOff) backend.setKeepAwake(true);
            if (lockscreenPartialAwake) backend.setPartialKeepAwake(true);
        }

        synchronized void onShutdown() {
            backend.setKeepAwake(false);
            if (lockscreenPartialAwake) {
                backend.setPartialKeepAwake(false);
                lockscreenPartialAwake = false;
            }
            if (screenOff) {
                backend.setInternalPowerMode(POWER_MODE_NORMAL);
                screenOff = false;
            }
        }
    }

    static Controller create(Context ctx, DisplayManager dm) {
        return new Controller(new AndroidBackend(ctx, dm));
    }

    private static final class AndroidBackend implements Backend {
        private final Context ctx;
        private final DisplayManager dm;
        private PowerManager.WakeLock wakeLock;
        private PowerManager.WakeLock partialWakeLock;
        private Class<?> displayControlClass;
        private boolean displayControlAttempted;

        AndroidBackend(Context ctx, DisplayManager dm) {
            this.ctx = ctx;
            this.dm = dm;
        }

        @Override
        public boolean setInternalPowerMode(int mode) {
            try {
                IBinder token = resolveInternalDisplayToken();
                if (token == null) {
                    System.err.println("MIDEX_INTERNAL_POWER token unavailable");
                    return false;
                }
                Class<?> sc = Class.forName("android.view.SurfaceControl");
                Method setPower = sc.getMethod("setDisplayPowerMode", IBinder.class, int.class);
                setPower.invoke(null, token, mode);
                System.out.println("MIDEX_INTERNAL_POWER mode=" + mode);
                return true;
            } catch (Throwable t) {
                System.err.println("MIDEX_INTERNAL_POWER failed mode=" + mode + " err=" + t);
                return false;
            }
        }

        @Override
        @SuppressWarnings("deprecation")
        public void setKeepAwake(boolean awake) {
            if (ctx == null) return;
            try {
                if (awake) {
                    if (wakeLock == null) {
                        PowerManager pm = (PowerManager) ctx.getSystemService(Context.POWER_SERVICE);
                        if (pm == null) return;
                        wakeLock = pm.newWakeLock(
                                PowerManager.SCREEN_DIM_WAKE_LOCK | PowerManager.ON_AFTER_RELEASE,
                                "Midex:ScreenOffCast");
                        wakeLock.setReferenceCounted(false);
                    }
                    // Always re-acquire with finite lease so an orphaned lock can never drain battery forever.
                    wakeLock.acquire(WAKELOCK_LEASE_MS);
                } else if (wakeLock != null && wakeLock.isHeld()) {
                    wakeLock.release();
                }
            } catch (Throwable t) {
                System.err.println("MIDEX_INTERNAL_POWER wakelock err=" + t);
            }
        }

        @Override
        public void setPartialKeepAwake(boolean awake) {
            if (ctx == null) return;
            try {
                if (awake) {
                    if (partialWakeLock == null) {
                        PowerManager pm = (PowerManager) ctx.getSystemService(Context.POWER_SERVICE);
                        if (pm == null) return;
                        partialWakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "Midex:LockscreenCast");
                        partialWakeLock.setReferenceCounted(false);
                    }
                    partialWakeLock.acquire(WAKELOCK_LEASE_MS);
                } else if (partialWakeLock != null && partialWakeLock.isHeld()) {
                    partialWakeLock.release();
                }
            } catch (Throwable t) {
                System.err.println("MIDEX_INTERNAL_POWER partial wakelock err=" + t);
            }
        }

        private IBinder resolveInternalDisplayToken() {
            long defaultPhysId = readDefaultPhysicalDisplayId();
            Class<?> sc = null;
            try { sc = Class.forName("android.view.SurfaceControl"); } catch (Throwable ignored) {}

            // Android 14+: com.android.server.display.DisplayControl in services.jar
            Class<?> dc = loadDisplayControl();
            if (dc != null) {
                try {
                    Method getToken = dc.getMethod("getPhysicalDisplayToken", long.class);
                    if (defaultPhysId >= 0) {
                        Object tok = getToken.invoke(null, defaultPhysId);
                        if (tok instanceof IBinder) return (IBinder) tok;
                    }
                    // Fail-closed scan: NEVER blindly pick ids[0], which may be the external monitor.
                    Method getIds = dc.getMethod("getPhysicalDisplayIds");
                    long[] ids = (long[]) getIds.invoke(null);
                    if (ids != null) {
                        for (long id : ids) {
                            Object tok = getToken.invoke(null, id);
                            if (tok instanceof IBinder && Boolean.TRUE.equals(isInternalStaticInfo(sc, id, (IBinder) tok))) {
                                return (IBinder) tok;
                            }
                        }
                    }
                } catch (Throwable t) {
                    System.err.println("MIDEX_INTERNAL_POWER DisplayControl lookup err=" + t);
                }
            }
            // Legacy Android <= 13 fallback on SurfaceControl
            if (sc != null) {
                try {
                    if (defaultPhysId >= 0) {
                        try {
                            Object tok = sc.getMethod("getPhysicalDisplayToken", long.class).invoke(null, defaultPhysId);
                            if (tok instanceof IBinder) return (IBinder) tok;
                        } catch (NoSuchMethodException ignored) {}
                    }
                    try {
                        Object tok = sc.getMethod("getInternalDisplayToken").invoke(null);
                        if (tok instanceof IBinder) return (IBinder) tok;
                    } catch (NoSuchMethodException ignored) {}
                } catch (Throwable ignored) {}
            }
            return null;
        }

        private static Boolean isInternalStaticInfo(Class<?> sc, long id, IBinder tok) {
            if (sc == null) return null;
            Object info = null;
            try {
                info = sc.getMethod("getStaticDisplayInfo", long.class).invoke(null, id);
            } catch (Throwable ignored) {
                try {
                    info = sc.getMethod("getStaticDisplayInfo", IBinder.class).invoke(null, tok);
                } catch (Throwable ignored2) {}
            }
            if (info == null) return null;
            try {
                return info.getClass().getField("isInternal").getBoolean(info);
            } catch (Throwable ignored) {
                return null;
            }
        }

        private long readDefaultPhysicalDisplayId() {
            if (dm == null) return -1L;
            try {
                Display internal = dm.getDisplay(Display.DEFAULT_DISPLAY);
                if (internal == null) return -1L;
                Object address = Display.class.getMethod("getAddress").invoke(internal);
                if (address == null) return -1L;
                Object id = address.getClass().getMethod("getPhysicalDisplayId").invoke(address);
                return id instanceof Long ? (Long) id : -1L;
            } catch (Throwable ignored) {
                return -1L;
            }
        }

        private Class<?> loadDisplayControl() {
            if (displayControlAttempted) return displayControlClass;
            displayControlAttempted = true;
            try {
                displayControlClass = Class.forName("com.android.server.display.DisplayControl");
                return displayControlClass;
            } catch (ClassNotFoundException ignored) {}
            try {
                Class<?> clf = Class.forName("com.android.internal.os.ClassLoaderFactory");
                Method create = clf.getDeclaredMethod("createClassLoader",
                        String.class, String.class, String.class,
                        ClassLoader.class, int.class, boolean.class, String.class);
                ClassLoader cl = (ClassLoader) create.invoke(null,
                        "/system/framework/services.jar", null, null,
                        ClassLoader.getSystemClassLoader(), 0, true, null);
                Class<?> dc = cl.loadClass("com.android.server.display.DisplayControl");
                Runtime rt = Runtime.getRuntime();
                try {
                    Method loadLib = Runtime.class.getDeclaredMethod("loadLibrary0", Class.class, String.class);
                    loadLib.setAccessible(true);
                    loadLib.invoke(rt, dc, "android_servers");
                } catch (NoSuchMethodException e) {
                    Method nativeLoad = Runtime.class.getDeclaredMethod("nativeLoad", String.class, ClassLoader.class);
                    nativeLoad.setAccessible(true);
                    String err = (String) nativeLoad.invoke(rt, "/system/lib64/libandroid_servers.so", cl);
                    if (err != null) throw new UnsatisfiedLinkError(err);
                }
                displayControlClass = dc;
            } catch (Throwable t) {
                System.err.println("MIDEX_INTERNAL_POWER loadDisplayControl err=" + t);
            }
            return displayControlClass;
        }
    }
}
