package com.midex.refreshunlock;

import android.content.ContentResolver;
import android.content.Context;
import android.database.ContentObserver;
import android.os.Handler;
import android.os.PowerManager;
import android.provider.Settings;
import android.view.Display;

import java.io.File;
import java.lang.reflect.Constructor;
import java.lang.reflect.Method;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

import de.robv.android.xposed.XC_MethodHook;
import de.robv.android.xposed.XposedBridge;
import de.robv.android.xposed.XposedHelpers;

/**
 * Keeps external DP/HDMI displays and the Midex virtual desktop awake and visible
 * after the user presses the Power button to lock and turn off Display 0.
 *
 * Security boundary: Display 0 (phone internal screen) is never modified and stays
 * fully off and Keyguard-locked. Default disabled; opt-in via Settings.Global.
 */
final class LockscreenCastModule {
    private static final String KILL_SWITCH = "/data/adb/midex/disable_lsposed";
    private static final int POLICY_OFF = 0;
    private static final int POLICY_DOZE = 1;
    private static final int POLICY_BRIGHT = 3;
    private static final long WAKELOCK_LEASE_MS = 30L * 60_000L;
    private static final long WAKELOCK_RENEW_MS = 10L * 60_000L;

    private final boolean integrated;
    private volatile boolean enabled;
    private boolean hooksInstalled;
    private boolean observing;
    private Constructor<?> powerRequestCopyCtor;
    private final Set<Integer> keptAwakeDisplays = ConcurrentHashMap.newKeySet();
    private final Object wakeLockGuard = new Object();
    private PowerManager.WakeLock partialWakeLock;
    private volatile Handler leaseHandler;
    private final Runnable renewWakeLockTask = new Runnable() {
        @Override
        public void run() {
            if (!enabled || keptAwakeDisplays.isEmpty()) return;
            setPartialWakeLock(true);
            Handler h = leaseHandler;
            if (h != null && enabled && !keptAwakeDisplays.isEmpty()) {
                h.postDelayed(this, WAKELOCK_RENEW_MS);
            }
        }
    };

    LockscreenCastModule(boolean integrated) {
        this.integrated = integrated;
    }

    void install(ClassLoader classLoader) {
        if (hooksInstalled) return;
        if (new File(KILL_SWITCH).exists()) {
            log("kill switch present, skipping lockscreen cast hooks");
            return;
        }
        try {
            Class<?> dpcClass = XposedHelpers.findClass(
                    "com.android.server.display.DisplayPowerController", classLoader);
            Class<?> reqClass = XposedHelpers.findClass(
                    "android.hardware.display.DisplayManagerInternal$DisplayPowerRequest", classLoader);
            powerRequestCopyCtor = reqClass.getConstructor(reqClass);
            Method requestPowerState = XposedHelpers.findMethodExact(
                    dpcClass, "requestPowerState", reqClass, boolean.class);
            XposedBridge.hookMethod(requestPowerState, new XC_MethodHook() {
                @Override
                protected void beforeHookedMethod(MethodHookParam hook) {
                    beforeRequestPowerState(hook);
                }
            });
            try {
                XposedBridge.hookAllMethods(dpcClass, "stop", new XC_MethodHook() {
                    @Override
                    protected void afterHookedMethod(MethodHookParam hook) {
                        try {
                            int id = XposedHelpers.getIntField(hook.thisObject, "mDisplayId");
                            if (keptAwakeDisplays.remove(id) && keptAwakeDisplays.isEmpty()) {
                                setPartialWakeLock(false);
                            }
                        } catch (Throwable ignored) {}
                    }
                });
            } catch (Throwable ignored) {}

            installKeyguardHooks(classLoader);
            hooksInstalled = true;
            log("lockscreen cast hooks installed; default disabled");
        } catch (Throwable failure) {
            enabled = false;
            log("lockscreen cast hooks unavailable: " + failure);
        }
    }

    void attachObserver(ContentResolver resolver, Handler handler) {
        if (handler != null) leaseHandler = handler;
        if (!hooksInstalled || observing || resolver == null || handler == null) return;
        try {
            ContentObserver observer = new ContentObserver(handler) {
                @Override
                public void onChange(boolean selfChange) {
                    update(resolver);
                }
            };
            resolver.registerContentObserver(
                    Settings.Global.getUriFor(LockscreenCastContract.SETTING), false, observer);
            resolver.registerContentObserver(
                    Settings.Global.getUriFor(LockscreenCastContract.REQUEST), false, observer);
            resolver.registerContentObserver(
                    Settings.Global.getUriFor(Settings.Global.BOOT_COUNT), false, observer);
            observing = true;
            handler.post(() -> update(resolver));
        } catch (Throwable failure) {
            enabled = false;
            log("lockscreen cast observer unavailable: " + failure);
        }
    }

    private void update(ContentResolver resolver) {
        if (integrated && !RefreshUnlockModule.integratedEnabled(resolver)) return;
        try {
            boolean requested = Settings.Global.getInt(resolver, LockscreenCastContract.SETTING, 0) == 1;
            enabled = requested;
            if (!enabled) releaseAllWakeLocks();
            int boot = Settings.Global.getInt(resolver, Settings.Global.BOOT_COUNT, -1);
            String request = Settings.Global.getString(resolver, LockscreenCastContract.REQUEST);
            Settings.Global.putString(resolver, LockscreenCastContract.STATUS,
                    LockscreenCastContract.report(boot, enabled, request == null ? "initial" : request));
            log("lockscreen cast enabled=" + enabled);
        } catch (Throwable failure) {
            enabled = false;
            try { Settings.Global.putString(resolver, LockscreenCastContract.STATUS, "error"); }
            catch (Throwable ignored) {}
            log("lockscreen cast update failed: " + failure);
        }
    }

    private void beforeRequestPowerState(XC_MethodHook.MethodHookParam hook) {
        if (hook.args == null || hook.args.length < 2 || hook.args[0] == null) return;
        try {
            int displayId = XposedHelpers.getIntField(hook.thisObject, "mDisplayId");
            Object request = hook.args[0];
            int policy = XposedHelpers.getIntField(request, "policy");
            if (displayId <= Display.DEFAULT_DISPLAY) {
                if (policy != POLICY_OFF && policy != POLICY_DOZE) releaseAllWakeLocks();
                return;
            }
            if (!enabled) {
                if (keptAwakeDisplays.remove(displayId) && keptAwakeDisplays.isEmpty()) {
                    setPartialWakeLock(false);
                }
                return;
            }

            Object device = XposedHelpers.getObjectField(hook.thisObject, "mDisplayDevice");
            if (device == null) return;
            Object info = XposedHelpers.callMethod(device, "getDisplayDeviceInfoLocked");
            if (info == null) return;
            int type = XposedHelpers.getIntField(info, "type");
            String name = (String) XposedHelpers.getObjectField(info, "name");
            if (!LockscreenCastContract.shouldKeepDisplayAwake(displayId, type, name)) return;

            if (policy != POLICY_OFF && policy != POLICY_DOZE) {
                if (keptAwakeDisplays.remove(displayId) && keptAwakeDisplays.isEmpty()) {
                    setPartialWakeLock(false);
                }
                return;
            }

            // Clone request so Display 0's shared request object still receives POLICY_OFF untouched.
            Object keepBright = powerRequestCopyCtor.newInstance(request);
            XposedHelpers.setIntField(keepBright, "policy", POLICY_BRIGHT);
            XposedHelpers.setIntField(keepBright, "dozeScreenState", Display.STATE_UNKNOWN);
            XposedHelpers.setBooleanField(keepBright, "blockScreenOn", false);
            hook.args[0] = keepBright;
            hook.args[1] = Boolean.FALSE;
            keptAwakeDisplays.add(displayId);
            setPartialWakeLock(true);
        } catch (Throwable ignored) {
            // Fail open so normal display power transitions never break.
        }
    }

    private void releaseAllWakeLocks() {
        keptAwakeDisplays.clear();
        setPartialWakeLock(false);
    }

    private void setPartialWakeLock(boolean hold) {
        synchronized (wakeLockGuard) {
            try {
                if (hold) {
                    if (partialWakeLock == null) {
                        Class<?> atClass = Class.forName("android.app.ActivityThread");
                        Object at = XposedHelpers.callStaticMethod(atClass, "currentActivityThread");
                        Context sysCtx = at == null ? null : (Context) XposedHelpers.callMethod(at, "getSystemContext");
                        PowerManager pm = sysCtx == null ? null : sysCtx.getSystemService(PowerManager.class);
                        if (pm == null) return;
                        partialWakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "Midex:LockscreenCast");
                        partialWakeLock.setReferenceCounted(false);
                    }
                    partialWakeLock.acquire(WAKELOCK_LEASE_MS);
                    Handler h = leaseHandler;
                    if (h != null) {
                        h.removeCallbacks(renewWakeLockTask);
                        h.postDelayed(renewWakeLockTask, WAKELOCK_RENEW_MS);
                    }
                } else {
                    Handler h = leaseHandler;
                    if (h != null) h.removeCallbacks(renewWakeLockTask);
                    if (partialWakeLock != null && partialWakeLock.isHeld()) {
                        partialWakeLock.release();
                    }
                }
            } catch (Throwable failure) {
                log("partial wakelock err: " + failure);
            }
        }
    }

    private void installKeyguardHooks(ClassLoader classLoader) {
        try {
            Class<?> dcClass = XposedHelpers.findClass("com.android.server.wm.DisplayContent", classLoader);
            XposedBridge.hookAllMethods(dcClass, "isKeyguardLocked", new XC_MethodHook() {
                @Override
                protected void afterHookedMethod(MethodHookParam hook) {
                    if (!enabled || hook.hasThrowable() || !Boolean.TRUE.equals(hook.getResult())) return;
                    if (isMidexDisplayContent(hook.thisObject)) {
                        hook.setResult(Boolean.FALSE);
                    }
                }
            });
        } catch (Throwable failure) {
            log("DisplayContent keyguard hook skipped: " + failure);
        }

        try {
            Class<?> kcClass = XposedHelpers.findClass("com.android.server.wm.KeyguardController", classLoader);
            XC_MethodHook displayIdHook = new XC_MethodHook() {
                @Override
                protected void afterHookedMethod(MethodHookParam hook) {
                    if (!enabled || hook.hasThrowable() || !Boolean.TRUE.equals(hook.getResult())) return;
                    if (hook.args == null || hook.args.length != 1 || !(hook.args[0] instanceof Integer)) return;
                    int displayId = (Integer) hook.args[0];
                    if (displayId <= Display.DEFAULT_DISPLAY) return;
                    if (isMidexDisplayViaKeyguardController(hook.thisObject, displayId)) {
                        hook.setResult(Boolean.FALSE);
                    }
                }
            };
            XposedBridge.hookAllMethods(kcClass, "isKeyguardLocked", displayIdHook);
            XposedBridge.hookAllMethods(kcClass, "isKeyguardShowing", displayIdHook);
            XposedBridge.hookAllMethods(kcClass, "isKeyguardOrAodShowing", displayIdHook);
            XposedBridge.hookAllMethods(kcClass, "isKeyguardUnoccludedOrAodShowing", displayIdHook);

            XC_MethodHook allowActivityHook = new XC_MethodHook() {
                @Override
                protected void afterHookedMethod(MethodHookParam hook) {
                    if (!enabled || hook.hasThrowable() || Boolean.TRUE.equals(hook.getResult())) return;
                    if (hook.args == null || hook.args.length < 1 || hook.args[0] == null) return;
                    try {
                        Object displayContent = XposedHelpers.getObjectField(hook.args[0], "mDisplayContent");
                        if (isMidexDisplayContent(displayContent)) {
                            hook.setResult(Boolean.TRUE);
                        }
                    } catch (Throwable ignored) {}
                }
            };
            XposedBridge.hookAllMethods(kcClass, "canShowActivityWhileKeyguardShowing", allowActivityHook);
            XposedBridge.hookAllMethods(kcClass, "checkKeyguardVisibility", allowActivityHook);
        } catch (Throwable failure) {
            log("KeyguardController hooks skipped: " + failure);
        }
    }

    /**
     * SystemUI hook: prevents KeyguardDisplayManager from placing a grey clock
     * KeyguardPresentation overlay on external/Midex displays while lockscreen cast is enabled.
     */
    void installSystemUi(ClassLoader classLoader) {
        if (new File(KILL_SWITCH).exists()) return;
        try {
            Class<?> kdmClass = XposedHelpers.findClass("com.android.keyguard.KeyguardDisplayManager", classLoader);
            XC_MethodHook skipOverlay = new XC_MethodHook() {
                @Override
                protected void beforeHookedMethod(MethodHookParam hook) {
                    if (hook.args == null || hook.args.length < 1 || !(hook.args[0] instanceof Display)) return;
                    Display display = (Display) hook.args[0];
                    if (display.getDisplayId() <= Display.DEFAULT_DISPLAY) return;
                    try {
                        Object ctxObj = XposedHelpers.getObjectField(hook.thisObject, "mContext");
                        if (!(ctxObj instanceof Context)) return;
                        ContentResolver cr = ((Context) ctxObj).getContentResolver();
                        if (integrated && !RefreshUnlockModule.integratedEnabled(cr)) return;
                        if (Settings.Global.getInt(cr, LockscreenCastContract.SETTING, 0) != 1) return;
                        int type = getDisplayType(display);
                        if (LockscreenCastContract.shouldKeepDisplayAwake(
                                display.getDisplayId(), type, display.getName())) {
                            hook.setResult(Boolean.FALSE);
                        }
                    } catch (Throwable ignored) {}
                }
            };
            XposedBridge.hookAllMethods(kdmClass, "isKeyguardShowable", skipOverlay);
            XposedBridge.hookAllMethods(kdmClass, "showPresentation", skipOverlay);
            log("SystemUI KeyguardDisplayManager hooks installed");
        } catch (Throwable failure) {
            log("SystemUI KeyguardDisplayManager hooks unavailable: " + failure);
        }
    }

    private static int getDisplayType(Display display) {
        try {
            Object res = Display.class.getMethod("getType").invoke(display);
            return res instanceof Integer ? (Integer) res : -1;
        } catch (Throwable ignored) {
            return -1;
        }
    }

    private static boolean isMidexDisplayViaKeyguardController(Object kc, int displayId) {
        if (displayId <= Display.DEFAULT_DISPLAY || kc == null) return false;
        try {
            Object root = XposedHelpers.getObjectField(kc, "mRootWindowContainer");
            if (root == null) return false;
            Object dc = XposedHelpers.callMethod(root, "getDisplayContent", displayId);
            return isMidexDisplayContent(dc);
        } catch (Throwable ignored) {
            return false;
        }
    }

    private static boolean isMidexDisplayContent(Object dc) {
        if (dc == null) return false;
        try {
            int displayId = XposedHelpers.getIntField(dc, "mDisplayId");
            if (displayId <= Display.DEFAULT_DISPLAY) return false;
            Object info = XposedHelpers.callMethod(dc, "getDisplayInfo");
            if (info == null) return false;
            int type = XposedHelpers.getIntField(info, "type");
            String name = (String) XposedHelpers.getObjectField(info, "name");
            return LockscreenCastContract.shouldBypassKeyguard(displayId, type, name);
        } catch (Throwable ignored) {
            return false;
        }
    }

    private static void log(String message) {
        XposedBridge.log("Midex-LockscreenCast: " + message);
    }
}
