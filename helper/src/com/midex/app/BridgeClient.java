package com.midex.app;

import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.os.Binder;
import android.os.Bundle;
import android.os.DeadObjectException;
import android.os.IBinder;
import android.os.Parcel;
import android.os.RemoteException;
import android.os.SystemClock;

import com.midex.daemon.MidexBuildConfig;

import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;

public class BridgeClient {
    private static Parcel obtainData() {
        Parcel p = Parcel.obtain();
        p.writeInterfaceToken(MidexBuildConfig.BINDER_DESC);
        return p;
    }

    public static class DesktopWindow {
        public int displayId;
        public int taskId;
        public String pkg;
        public android.graphics.Rect bounds;
    }

    public static DesktopWindow getDesktopWindow() {
        IBinder binder = getService();
        if (binder == null) return null;
        Parcel data = obtainData();
        Parcel reply = Parcel.obtain();
        try {
            if (!binder.transact(43, data, reply, 0) || reply.readInt() != 1) return null;
            DesktopWindow window = new DesktopWindow();
            window.displayId = reply.readInt(); window.taskId = reply.readInt(); window.pkg = reply.readString();
            window.bounds = new android.graphics.Rect(reply.readInt(), reply.readInt(), reply.readInt(), reply.readInt());
            return window;
        } catch (Throwable ignored) { return null; }
        finally { data.recycle(); reply.recycle(); }
    }

    public static final int WIN_ACTION_BOUNDS = 0;
    public static final int WIN_ACTION_MINIMIZE = 1;
    public static final int WIN_ACTION_MAXIMIZE = 2;
    public static final int WIN_ACTION_RESTORE = 3;
    public static final int WIN_ACTION_CLOSE = 4;
    public static final int WIN_ACTION_SNAP_LEFT = 5;
    public static final int WIN_ACTION_SNAP_RIGHT = 6;
    public static final int WIN_ACTION_SNAP_CENTER = 7;

    public static boolean controlWindow(int taskId, int action, android.graphics.Rect bounds) {
        IBinder binder = getService();
        if (binder == null) return false;
        Parcel data = obtainData();
        Parcel reply = Parcel.obtain();
        android.graphics.Rect rect = bounds == null ? new android.graphics.Rect() : bounds;
        try {
            data.writeInt(taskId); data.writeInt(action);
            data.writeInt(rect.left); data.writeInt(rect.top); data.writeInt(rect.right); data.writeInt(rect.bottom);
            return binder.transact(42, data, reply, 0) && reply.readInt() == 1;
        } catch (DeadObjectException dead) {
            clearDeadBinder(binder);
            return false;
        } catch (Throwable ignored) { return false; }
        finally { data.recycle(); reply.recycle(); }
    }

    public static boolean snapWindow(int taskId, int snapAction) {
        return controlWindow(taskId, snapAction, null);
    }
    public static final int SYS_WIFI = 1;
    public static final int SYS_BT = 2;
    public static final int SYS_AIRPLANE = 3;
    public static final int SYS_POWER_SAVE = 4;
    public static final int SYS_OPEN_SETTINGS = 5;

    public static class TaskEntry {
        public int taskId;
        public String pkg;
        public int flags;
        public boolean onExt() { return (flags & 1) != 0; }
        public boolean isRunning() { return (flags & 2) != 0; }
        public boolean isTopExt() { return (flags & 4) != 0; }
    }

    public static class SysStatus {
        public boolean valid;
        public boolean wifiOn;
        public String wifiSsid = "";
        public boolean btOn;
        public String btName = "";
        public boolean airplaneOn;
        public boolean powerSaveOn;
    }

    private static volatile Bitmap sCachedWpBitmap;
    public static class Status {
        public boolean connected;
        public int extId = -1;
        public int vdId = -1;
        public int physW = 0;
        public int physH = 0;
        public float physFps = 60f;
        public boolean physicalModeConfirmed;
        public boolean drmReadback;
        public int targetPhysW;
        public int targetPhysH;
        public float targetPhysFps;
        public long configRequestId;
        public long confirmedConfigRequestId;
        public String configStage = "";
        public int virtW = 2560;
        public int virtH = 1440;
        public int virtDpi = 240;
        public float virtFps = 60f;
        public float requestedFps = 0f;
        public int inputToExt = 1;
        public int cursorX = 1280;
        public int cursorY = 720;
        public int extInputCnt = 0;
        public String modesRaw = "";
        public String renderMode = "NONE";
        public int mirrorMode = 0;
        public int fullscreenPolicy = 0;
        public String hostMode = "";
        public String daemonVersion = "";
        public boolean internalScreenOff;

        public boolean hasPrivilegedBackend() {
            return "root".equals(hostMode) || "system_server".equals(hostMode);
        }

        @Override
        public boolean equals(Object o) {
            if (this == o) return true;
            if (!(o instanceof Status)) return false;
            Status s = (Status) o;
            return connected == s.connected
                    && extId == s.extId
                    && vdId == s.vdId
                    && physW == s.physW
                    && physH == s.physH
                    && Float.compare(s.physFps, physFps) == 0
                    && physicalModeConfirmed == s.physicalModeConfirmed
                    && drmReadback == s.drmReadback
                    && targetPhysW == s.targetPhysW
                    && targetPhysH == s.targetPhysH
                    && Float.compare(s.targetPhysFps, targetPhysFps) == 0
                    && configRequestId == s.configRequestId
                    && confirmedConfigRequestId == s.confirmedConfigRequestId
                    && virtW == s.virtW
                    && virtH == s.virtH
                    && virtDpi == s.virtDpi
                    && Float.compare(s.virtFps, virtFps) == 0
                    && Float.compare(s.requestedFps, requestedFps) == 0
                    && inputToExt == s.inputToExt
                    && extInputCnt == s.extInputCnt
                    && mirrorMode == s.mirrorMode
                    && fullscreenPolicy == s.fullscreenPolicy
                    && internalScreenOff == s.internalScreenOff
                    && java.util.Objects.equals(configStage, s.configStage)
                    && java.util.Objects.equals(modesRaw, s.modesRaw)
                    && java.util.Objects.equals(renderMode, s.renderMode)
                    && java.util.Objects.equals(hostMode, s.hostMode)
                    && java.util.Objects.equals(daemonVersion, s.daemonVersion);
        }

        @Override
        public int hashCode() {
            return java.util.Objects.hash(connected, extId, vdId, physW, physH, physFps,
                    physicalModeConfirmed, drmReadback, targetPhysW, targetPhysH, targetPhysFps,
                    configRequestId, confirmedConfigRequestId, configStage, virtW, virtH, virtDpi,
                    virtFps, requestedFps, inputToExt, extInputCnt, modesRaw, renderMode,
                    mirrorMode, fullscreenPolicy, internalScreenOff, hostMode, daemonVersion);
        }
    }

    public static class RuntimeInfo {
        public boolean valid;
        public int hostMode;
        public String hostModeName = "";
        public int uid;
        public int pid;
        public String daemonVersion = "";
        public String selinux = "";

        @Override
        public boolean equals(Object o) {
            if (this == o) return true;
            if (!(o instanceof RuntimeInfo)) return false;
            RuntimeInfo r = (RuntimeInfo) o;
            return valid == r.valid
                    && hostMode == r.hostMode
                    && uid == r.uid
                    && pid == r.pid
                    && java.util.Objects.equals(hostModeName, r.hostModeName)
                    && java.util.Objects.equals(daemonVersion, r.daemonVersion)
                    && java.util.Objects.equals(selinux, r.selinux);
        }

        @Override
        public int hashCode() {
            return java.util.Objects.hash(valid, hostMode, hostModeName, uid, pid, daemonVersion, selinux);
        }
    }

    public interface DaemonEventListener {
        void onDaemonEvent(int eventMask);
    }

    public static final class CombinedSnapshot {
        public final Status status;
        public final RuntimeInfo runtime;
        public final List<TaskEntry> tasks;
        public final SysStatus sysStatus;
        public final DesktopWindow focusedWindow;
        public final Map<String, Integer> appModes;
        public final long daemonTickUs;
        public final long daemonIpcCount;
        public final long clientRpcUs;

        public CombinedSnapshot(
                Status status,
                RuntimeInfo runtime,
                List<TaskEntry> tasks,
                SysStatus sysStatus,
                DesktopWindow focusedWindow,
                Map<String, Integer> appModes,
                long daemonTickUs,
                long daemonIpcCount,
                long clientRpcUs) {
            this.status = status;
            this.runtime = runtime;
            this.tasks = tasks;
            this.sysStatus = sysStatus;
            this.focusedWindow = focusedWindow;
            this.appModes = appModes;
            this.daemonTickUs = daemonTickUs;
            this.daemonIpcCount = daemonIpcCount;
            this.clientRpcUs = clientRpcUs;
        }
    }

    public static final int SNAP_TASKS = 1;
    public static final int SNAP_SYS = 2;
    public static final int SNAP_WINDOW = 4;
    public static final int SNAP_APP_MODES = 8;

    public static final int EVENT_DISPLAY_CHANGED = 1;
    public static final int EVENT_CONFIG_CHANGED = 2;
    public static final int EVENT_TASKS_CHANGED = 4;
    public static final int EVENT_SYS_CHANGED = 8;
    public static final int EVENT_INPUT_CHANGED = 16;
    public static final int EVENT_WINDOW_CHANGED = 32;

    public static boolean isPushSupported() {
        return sPushSupported && hasCachedService();
    }

    private static volatile IBinder sBinder;
    private static volatile IBinder.DeathRecipient sBinderDeath;
    private static volatile boolean sPushSupported = true;
    private static volatile boolean sBatchSupported = true;
    private static volatile boolean sOnewayMouseSupported = true;
    private static volatile long sLastRpcUs = 0L;
    private static volatile Method sSmGetService;
    private static volatile boolean sSmLookupTried;
    private static volatile Runnable sOnBinderReady;
    private static final java.util.concurrent.atomic.AtomicBoolean sRequestPending = new java.util.concurrent.atomic.AtomicBoolean();
    private static final CopyOnWriteArrayList<DaemonEventListener> sEventListeners = new CopyOnWriteArrayList<>();

    private static final Binder sRemoteEventReceiver = new Binder() {
        @Override
        protected boolean onTransact(int code, Parcel data, Parcel reply, int flags) throws RemoteException {
            if (code == 1 && data != null) {
                data.enforceInterface(MidexBuildConfig.BINDER_DESC);
                int mask = data.readInt();
                for (DaemonEventListener l : sEventListeners) {
                    try { l.onDaemonEvent(mask); } catch (Throwable ignored) {}
                }
                return true;
            }
            return super.onTransact(code, data, reply, flags);
        }
    };

    public static void addEventListener(DaemonEventListener listener) {
        if (listener == null) return;
        boolean wasEmpty = sEventListeners.isEmpty();
        if (!sEventListeners.contains(listener)) {
            sEventListeners.add(listener);
        }
        if (wasEmpty) {
            registerPushIfPossible(sBinder);
        }
    }

    public static void removeEventListener(DaemonEventListener listener) {
        if (listener == null) return;
        sEventListeners.remove(listener);
        if (sEventListeners.isEmpty()) {
            unregisterPushIfPossible(sBinder);
        }
    }

    public static boolean isPushActive() {
        return sBinder != null && sPushSupported && !sEventListeners.isEmpty();
    }

    public static boolean hasCachedService() {
        return sBinder != null;
    }

    public static long getLastRpcUs() {
        return sLastRpcUs;
    }

    private static void registerPushIfPossible(IBinder b) {
        if (b == null || !sPushSupported || sEventListeners.isEmpty()) return;
        Parcel d = obtainData();
        Parcel r = Parcel.obtain();
        try {
            d.writeInt(1);
            d.writeStrongBinder(sRemoteEventReceiver);
            if (!b.transact(55, d, r, 0)) {
                sPushSupported = false;
            }
        } catch (DeadObjectException dead) {
            clearDeadBinder(b);
        } catch (Throwable ignored) {
            sPushSupported = false;
        } finally {
            d.recycle();
            r.recycle();
        }
    }

    private static void unregisterPushIfPossible(IBinder b) {
        if (b == null || !sPushSupported) return;
        Parcel d = obtainData();
        Parcel r = Parcel.obtain();
        try {
            d.writeInt(0);
            d.writeStrongBinder(sRemoteEventReceiver);
            b.transact(55, d, r, IBinder.FLAG_ONEWAY);
        } catch (Throwable ignored) {
        } finally {
            d.recycle();
            r.recycle();
        }
    }

    private static synchronized void clearDeadBinder(IBinder dead) {
        if (sBinder != dead || dead == null) return;
        IBinder.DeathRecipient dr = sBinderDeath;
        sBinder = null;
        sBinderDeath = null;
        if (dr != null) {
            try { dead.unlinkToDeath(dr, 0); } catch (Throwable ignored) {}
        }
        for (DaemonEventListener l : sEventListeners) {
            try { l.onDaemonEvent(1); } catch (Throwable ignored) {}
        }
    }

    public static void setOnBinderReady(Runnable r) {
        sOnBinderReady = r;
    }

    public static void setBinder(IBinder b) {
        if (b == null) return;
        synchronized (BridgeClient.class) {
            if (sBinder == b) return;
            IBinder prev = sBinder;
            IBinder.DeathRecipient prevDr = sBinderDeath;
            if (prev != null && prevDr != null) {
                try { prev.unlinkToDeath(prevDr, 0); } catch (Throwable ignored) {}
            }
            IBinder.DeathRecipient dr = () -> clearDeadBinder(b);
            try {
                b.linkToDeath(dr, 0);
            } catch (RemoteException dead) {
                return;
            }
            sBinder = b;
            sBinderDeath = dr;
            sPushSupported = true;
            sBatchSupported = true;
            sOnewayMouseSupported = true;
        }
        registerPushIfPossible(b);
        Runnable r = sOnBinderReady;
        if (r != null) r.run();
        for (DaemonEventListener l : sEventListeners) {
            try { l.onDaemonEvent(0xFF); } catch (Throwable ignored) {}
        }
    }

    public static void requestBinder(android.content.Context ctx) {
        // app_process has no registered ActivityThread receiver on some OEM builds.
        // A credential-checked, blocking socket wakes the daemon only on an explicit UI request.
        if (sRequestPending.compareAndSet(false, true)) new Thread(() -> {
            try (android.net.LocalSocket socket = new android.net.LocalSocket()) {
                socket.connect(new android.net.LocalSocketAddress("midex.daemon.singleton"));
            } catch (java.io.IOException ignored) {
                // Existing shell / older LSPosed backends still use the broadcasts below.
            } finally { sRequestPending.set(false); }
        }, "Midex-binder-request").start();
        try {
            android.content.Intent i1 = new android.content.Intent("com.midex.daemon.NEED_BINDER");
            i1.setPackage("android");
            ctx.sendBroadcast(i1);
            android.content.Intent i2 = new android.content.Intent("com.midex.daemon.NEED_BINDER");
            i2.setPackage("com.android.shell");
            ctx.sendBroadcast(i2);
            ctx.sendBroadcast(new android.content.Intent("com.midex.daemon.NEED_BINDER"));
        } catch (Throwable ignored) {}
    }

    /**
     * Zero-IPC fast path: returns the linkToDeath-guarded cached IBinder directly without pingBinder().
     */
    public static IBinder getService() {
        IBinder b = sBinder;
        if (b != null) return b;
        try {
            if (!sSmLookupTried) {
                sSmLookupTried = true;
                Class<?> sm = Class.forName("android.os.ServiceManager");
                sSmGetService = sm.getMethod("getService", String.class);
            }
            Method m = sSmGetService;
            if (m != null) {
                b = (IBinder) m.invoke(null, "midex");
                if (b != null) setBinder(b);
            }
        } catch (Throwable ignored) {}
        return sBinder;
    }

    private static Status readStatusFromParcel(Parcel reply) {
        Status st = new Status();
        st.connected = true;
        st.extId = reply.readInt();
        st.vdId = reply.readInt();
        st.physW = reply.readInt();
        st.physH = reply.readInt();
        st.physFps = reply.readInt() / 100f;
        st.virtW = reply.readInt();
        st.virtH = reply.readInt();
        st.virtDpi = reply.readInt();
        st.virtFps = reply.readInt() / 100f;
        st.inputToExt = reply.readInt();
        st.cursorX = reply.readInt();
        st.cursorY = reply.readInt();
        st.extInputCnt = reply.readInt();
        st.modesRaw = reply.readString();
        st.renderMode = reply.readString();
        if (reply.dataAvail() > 0) {
            st.mirrorMode = reply.readInt();
            st.fullscreenPolicy = reply.readInt();
        }
        if (reply.dataAvail() > 0) {
            st.hostMode = reply.readString();
        }
        if (reply.dataAvail() > 0) {
            st.daemonVersion = reply.readString();
        }
        st.requestedFps = reply.dataAvail() > 0 ? reply.readInt() / 100f : st.virtFps;
        if (reply.dataAvail() >= 16) {
            st.physicalModeConfirmed = reply.readInt() != 0;
            st.targetPhysW = reply.readInt();
            st.targetPhysH = reply.readInt();
            st.targetPhysFps = reply.readInt() / 100f;
        }
        if (reply.dataAvail() >= 20) {
            st.configRequestId = reply.readLong();
            st.confirmedConfigRequestId = reply.readLong();
            st.drmReadback = reply.readInt() != 0;
        }
        if (reply.dataAvail() > 0) st.configStage = reply.readString();
        if (reply.dataAvail() >= 4) st.internalScreenOff = reply.readInt() != 0;
        return st;
    }

    private static Status readStatusFixedFromBatch(Parcel reply) {
        Status st = new Status();
        st.connected = true;
        st.extId = reply.readInt();
        st.vdId = reply.readInt();
        st.physW = reply.readInt();
        st.physH = reply.readInt();
        st.physFps = reply.readInt() / 100f;
        st.virtW = reply.readInt();
        st.virtH = reply.readInt();
        st.virtDpi = reply.readInt();
        st.virtFps = reply.readInt() / 100f;
        st.inputToExt = reply.readInt();
        st.cursorX = reply.readInt();
        st.cursorY = reply.readInt();
        st.extInputCnt = reply.readInt();
        st.modesRaw = reply.readString();
        st.renderMode = reply.readString();
        st.mirrorMode = reply.readInt();
        st.fullscreenPolicy = reply.readInt();
        st.hostMode = reply.readString();
        st.daemonVersion = reply.readString();
        st.requestedFps = reply.readInt() / 100f;
        st.physicalModeConfirmed = reply.readInt() != 0;
        st.targetPhysW = reply.readInt();
        st.targetPhysH = reply.readInt();
        st.targetPhysFps = reply.readInt() / 100f;
        st.configRequestId = reply.readLong();
        st.confirmedConfigRequestId = reply.readLong();
        st.drmReadback = reply.readInt() != 0;
        st.configStage = reply.readString();
        st.internalScreenOff = reply.readInt() != 0;
        return st;
    }

    private static RuntimeInfo readRuntimeInfoFromParcel(Parcel reply) {
        RuntimeInfo ri = new RuntimeInfo();
        ri.valid = true;
        ri.hostMode = reply.readInt();
        ri.hostModeName = reply.readString();
        ri.uid = reply.readInt();
        ri.pid = reply.readInt();
        ri.daemonVersion = reply.readString();
        ri.selinux = reply.readString();
        return ri;
    }

    private static List<TaskEntry> readTasksFromParcel(Parcel r) {
        int n = r.readInt();
        List<TaskEntry> out = new ArrayList<>(Math.max(0, Math.min(n, 20)));
        for (int i = 0; i < n && i < 20; i++) {
            TaskEntry te = new TaskEntry();
            te.taskId = r.readInt();
            te.pkg = r.readString();
            te.flags = r.readInt();
            if (te.pkg != null && !te.pkg.isEmpty()) out.add(te);
        }
        return out;
    }

    private static SysStatus readSysStatusFromParcel(Parcel r) {
        SysStatus st = new SysStatus();
        st.valid = true;
        st.wifiOn = r.readInt() == 1;
        String ws = r.readString();
        st.wifiSsid = ws != null ? ws : "";
        st.btOn = r.readInt() == 1;
        String bn = r.readString();
        st.btName = bn != null ? bn : "";
        st.airplaneOn = r.readInt() == 1;
        st.powerSaveOn = r.readInt() == 1;
        return st;
    }

    private static DesktopWindow readDesktopWindowFromParcel(Parcel reply) {
        if (reply.readInt() != 1) return null;
        DesktopWindow window = new DesktopWindow();
        window.displayId = reply.readInt();
        window.taskId = reply.readInt();
        window.pkg = reply.readString();
        window.bounds = new android.graphics.Rect(reply.readInt(), reply.readInt(), reply.readInt(), reply.readInt());
        return window;
    }

    private static Map<String, Integer> parseAppModesString(String s) {
        if (s == null || s.isEmpty()) return Collections.emptyMap();
        Map<String, Integer> map = new HashMap<>();
        for (String item : s.split(";")) {
            int eq = item.indexOf('=');
            if (eq > 0 && eq < item.length() - 1) {
                try {
                    String pkg = item.substring(0, eq).trim();
                    int mode = Integer.parseInt(item.substring(eq + 1).trim());
                    if (!pkg.isEmpty() && mode >= 0 && mode <= 3) {
                        map.put(pkg, mode);
                    }
                } catch (NumberFormatException ignored) {}
            }
        }
        return map;
    }

    /**
     * Fetches Status + RuntimeInfo + optional Tasks/SysStatus/FocusedWindow/AppModes in a single
     * Binder IPC (TX 54), automatically falling back to legacy RPCs on older daemons.
     */
    public static CombinedSnapshot getCombinedSnapshot(int includeMask) {
        long t0 = SystemClock.elapsedRealtimeNanos();
        IBinder b = getService();
        if (b == null) {
            return new CombinedSnapshot(new Status(), new RuntimeInfo(), null, null, null,
                    Collections.emptyMap(), 0L, 0L, 0L);
        }
        if (sBatchSupported) {
            Parcel data = obtainData();
            Parcel reply = Parcel.obtain();
            try {
                data.writeInt(includeMask);
                if (b.transact(54, data, reply, 0) && reply.dataAvail() >= 4 && reply.readInt() == 1) {
                    Status st = readStatusFixedFromBatch(reply);
                    RuntimeInfo ri = readRuntimeInfoFromParcel(reply);
                    List<TaskEntry> tasks = reply.readInt() == 1 ? readTasksFromParcel(reply) : null;
                    SysStatus sys = reply.readInt() == 1 ? readSysStatusFromParcel(reply) : null;
                    DesktopWindow win = reply.readInt() == 1 ? readDesktopWindowFromParcel(reply) : null;
                    Map<String, Integer> modes = reply.readInt() == 1
                            ? parseAppModesString(reply.readString()) : Collections.emptyMap();
                    long tickUs = reply.dataAvail() >= 8 ? reply.readLong() : 0L;
                    long ipcCnt = reply.dataAvail() >= 8 ? reply.readLong() : 0L;
                    long rpcUs = Math.max(1L, (SystemClock.elapsedRealtimeNanos() - t0) / 1000L);
                    sLastRpcUs = rpcUs;
                    return new CombinedSnapshot(st, ri, tasks, sys, win, modes, tickUs, ipcCnt, rpcUs);
                } else {
                    sBatchSupported = false;
                }
            } catch (DeadObjectException dead) {
                clearDeadBinder(b);
                return new CombinedSnapshot(new Status(), new RuntimeInfo(), null, null, null,
                        Collections.emptyMap(), 0L, 0L, 0L);
            } catch (Throwable ignored) {
                sBatchSupported = false;
            } finally {
                data.recycle();
                reply.recycle();
            }
        }
        Status st = getStatus();
        RuntimeInfo ri = st.connected ? getRuntimeInfo() : new RuntimeInfo();
        boolean active = st.connected && st.vdId > 0;
        List<TaskEntry> tasks = (active && (includeMask & SNAP_TASKS) != 0) ? getTasks() : null;
        SysStatus sys = (active && (includeMask & SNAP_SYS) != 0) ? getSysStatus() : null;
        DesktopWindow win = (active && (includeMask & SNAP_WINDOW) != 0) ? getDesktopWindow() : null;
        Map<String, Integer> modes = (st.connected && (includeMask & SNAP_APP_MODES) != 0)
                ? getAllAppModes() : Collections.emptyMap();
        long rpcUs = Math.max(1L, (SystemClock.elapsedRealtimeNanos() - t0) / 1000L);
        sLastRpcUs = rpcUs;
        return new CombinedSnapshot(st, ri, tasks, sys, win, modes, 0L, 0L, rpcUs);
    }

    public static Status getStatus() {
        IBinder b = getService();
        if (b == null) return new Status();
        Parcel data = obtainData();
        Parcel reply = Parcel.obtain();
        try {
            if (b.transact(15, data, reply, 0)) {
                return readStatusFromParcel(reply);
            }
        } catch (DeadObjectException dead) {
            clearDeadBinder(b);
        } catch (Throwable ignored) {
        } finally {
            data.recycle();
            reply.recycle();
        }
        return new Status();
    }

    /** 读取守护进程运行模式（root / shell / system_server）。 */
    public static RuntimeInfo getRuntimeInfo() {
        IBinder b = getService();
        if (b == null) return new RuntimeInfo();
        Parcel data = obtainData();
        Parcel reply = Parcel.obtain();
        try {
            if (b.transact(41, data, reply, 0)) {
                return readRuntimeInfoFromParcel(reply);
            }
        } catch (DeadObjectException dead) {
            clearDeadBinder(b);
        } catch (Throwable ignored) {
        } finally {
            data.recycle();
            reply.recycle();
        }
        return new RuntimeInfo();
    }

    /** 驱动/硬件信息 JSON（需要守护进程为 root 或 system_server 才能读全）。 */
    public static String getDriverJson() {
        IBinder b = getService();
        if (b == null) return null;
        Parcel data = obtainData();
        Parcel reply = Parcel.obtain();
        try {
            if (b.transact(40, data, reply, 0)) {
                return reply.readString();
            }
        } catch (Throwable ignored) {
        } finally {
            data.recycle();
            reply.recycle();
        }
        return null;
    }

    public static String hostModeLabel(String mode) {
        if ("root".equals(mode)) return "Root 模式";
        if ("system_server".equals(mode)) return "LSPosed 系统框架模式";
        if ("shell".equals(mode)) return "ADB Shell 模式";
        return "未知模式";
    }

    public static int toggleInput() {
        return simpleCall(10);
    }

    public static int setInputMode(int mode) {
        IBinder b = getService();
        if (b == null) return -1;
        Parcel d = obtainData();
        Parcel r = Parcel.obtain();
        try {
            d.writeInt(mode);
            b.transact(19, d, r, 0);
            return r.readInt();
        } catch (Throwable t) {
            return -1;
        } finally {
            d.recycle();
            r.recycle();
        }
    }

    public static void sendBack() { simpleOneWay(11); }
    public static void relaunchLauncher() { simpleOneWay(12); }
    public static void sendHome() { simpleOneWay(13); }
    public static void prepareDesktop() { simpleOneWay(44); }
    public static void rebuild() { simpleOneWay(21); }

    public static final long CONFIG_DISPLAY_CHANGED = -2;

    public static String forceHighestExternalRefresh(int expectedExtId) {
        IBinder service = getService();
        if (service == null) return "NOT_CONNECTED";
        Parcel request = obtainData();
        Parcel reply = Parcel.obtain();
        try {
            request.writeInt(expectedExtId);
            return service.transact(50, request, reply, 0) ? reply.readString() : "OLD_DAEMON";
        } catch (RemoteException | RuntimeException e) {
            return "NOT_CONNECTED";
        } finally {
            request.recycle();
            reply.recycle();
        }
    }

    /** Positive request ID, zero for a legacy daemon, or a negative error code. */
    public static long applyConfig(int w, int h, int dpi, float fps, int physModeId, int expectedExtId) {
        IBinder b = getService();
        if (b == null) return -1;
        Parcel d = obtainData();
        Parcel r = Parcel.obtain();
        try {
            d.writeInt(w);
            d.writeInt(h);
            d.writeInt(dpi);
            d.writeInt(Math.round(fps * 100f));
            d.writeInt(physModeId);
            d.writeInt(expectedExtId);
            if (!b.transact(16, d, r, 0)) return -1;
            if (r.readInt() != 1) {
                return r.dataAvail() >= 8 && r.readLong() == CONFIG_DISPLAY_CHANGED
                        ? CONFIG_DISPLAY_CHANGED : -1;
            }
            return r.dataAvail() >= 8 ? r.readLong() : 0;
        } catch (Throwable t) {
            return -1;
        } finally {
            d.recycle();
            r.recycle();
        }
    }

    public static int[] sendMouse(int actionType, float a1, float a2) {
        IBinder b = getService();
        if (b == null) return null;
        Parcel d = obtainData();
        Parcel r = Parcel.obtain();
        try {
            d.writeInt(actionType);
            d.writeFloat(a1);
            d.writeFloat(a2);
            b.transact(17, d, r, 0);
            return new int[]{r.readInt(), r.readInt()};
        } catch (DeadObjectException dead) {
            clearDeadBinder(b);
            return null;
        } catch (Throwable t) {
            return null;
        } finally {
            d.recycle();
            r.recycle();
        }
    }

    /**
     * Non-blocking FLAG_ONEWAY mouse dispatch (TX 56) for 120-240Hz touchpad streaming.
     * Falls back to TX 17 if connected to an older daemon.
     */
    public static boolean sendMouseOneway(int actionType, float a1, float a2) {
        IBinder b = getService();
        if (b == null) return false;
        if (sOnewayMouseSupported) {
            Parcel d = obtainData();
            try {
                d.writeInt(actionType);
                d.writeFloat(a1);
                d.writeFloat(a2);
                if (b.transact(56, d, null, IBinder.FLAG_ONEWAY)) {
                    return true;
                }
                sOnewayMouseSupported = false;
            } catch (DeadObjectException dead) {
                clearDeadBinder(b);
                return false;
            } catch (Throwable ignored) {
                sOnewayMouseSupported = false;
            } finally {
                d.recycle();
            }
        }
        return sendMouse(actionType, a1, a2) != null;
    }

    public static void sendKey(int keyCode, int metaState) {
        IBinder b = getService();
        if (b == null) return;
        Parcel d = obtainData();
        Parcel r = Parcel.obtain();
        try {
            d.writeInt(0);
            d.writeInt(keyCode);
            d.writeInt(metaState);
            d.writeString(null);
            b.transact(18, d, r, 0);
        } catch (Throwable ignored) {
        } finally {
            d.recycle();
            r.recycle();
        }
    }

    public static void sendAscii(String txt) {
        IBinder b = getService();
        if (b == null) return;
        Parcel d = obtainData();
        Parcel r = Parcel.obtain();
        try {
            d.writeInt(1);
            d.writeInt(0);
            d.writeInt(0);
            d.writeString(txt);
            b.transact(18, d, r, 0);
        } catch (Throwable ignored) {
        } finally {
            d.recycle();
            r.recycle();
        }
    }

    public static void sendPaste(boolean useCtrlV) {
        IBinder b = getService();
        if (b == null) return;
        Parcel d = obtainData();
        Parcel r = Parcel.obtain();
        try {
            d.writeInt(2);
            d.writeInt(useCtrlV ? 1 : 0);
            d.writeInt(0);
            d.writeString(null);
            b.transact(18, d, r, 0);
        } catch (Throwable ignored) {
        } finally {
            d.recycle();
            r.recycle();
        }
    }

    public static void launchComponent(String pkg, String cls) {
        IBinder b = getService();
        if (b == null) return;
        Parcel d = obtainData();
        Parcel r = Parcel.obtain();
        try {
            d.writeString(pkg);
            d.writeString(cls);
            b.transact(20, d, r, 0);
        } catch (Throwable ignored) {
        } finally {
            d.recycle();
            r.recycle();
        }
    }

    public static Bitmap getWallpaperBitmap(boolean force) {
        if (!force && sCachedWpBitmap != null && !sCachedWpBitmap.isRecycled()) {
            return sCachedWpBitmap;
        }
        IBinder b = getService();
        if (b == null) return sCachedWpBitmap;
        Parcel d = obtainData();
        Parcel r = Parcel.obtain();
        try {
            d.writeInt(force ? 1 : 0);
            if (b.transact(22, d, r, 0)) {
                byte[] bytes = r.createByteArray();
                if (bytes != null && bytes.length > 0) {
                    Bitmap bmp = BitmapFactory.decodeByteArray(bytes, 0, bytes.length);
                    if (bmp != null) {
                        sCachedWpBitmap = bmp;
                        return bmp;
                    }
                }
            }
        } catch (Throwable ignored) {
        } finally {
            d.recycle();
            r.recycle();
        }
        return sCachedWpBitmap;
    }

    public static List<TaskEntry> getTasks() {
        List<TaskEntry> out = new ArrayList<>();
        IBinder b = getService();
        if (b == null) return out;
        Parcel d = obtainData();
        Parcel r = Parcel.obtain();
        try {
            if (b.transact(23, d, r, 0)) {
                int n = r.readInt();
                for (int i = 0; i < n && i < 20; i++) {
                    TaskEntry te = new TaskEntry();
                    te.taskId = r.readInt();
                    te.pkg = r.readString();
                    te.flags = r.readInt();
                    if (te.pkg != null && !te.pkg.isEmpty()) out.add(te);
                }
            }
        } catch (Throwable ignored) {
        } finally {
            d.recycle();
            r.recycle();
        }
        return out;
    }

    public static boolean switchToTask(int taskId, String pkg) {
        IBinder b = getService();
        if (b == null) return false;
        Parcel d = obtainData();
        Parcel r = Parcel.obtain();
        try {
            d.writeInt(taskId);
            d.writeString(pkg);
            b.transact(24, d, r, 0);
            return r.readInt() == 1;
        } catch (Throwable ignored) {
            return false;
        } finally {
            d.recycle();
            r.recycle();
        }
    }

    public static boolean removeTask(int taskId) {
        IBinder b = getService();
        if (b == null) return false;
        Parcel d = obtainData();
        Parcel r = Parcel.obtain();
        try {
            d.writeInt(taskId);
            b.transact(25, d, r, 0);
            return r.readInt() == 1;
        } catch (Throwable ignored) {
            return false;
        } finally {
            d.recycle();
            r.recycle();
        }
    }

    public static SysStatus getSysStatus() {
        SysStatus st = new SysStatus();
        IBinder b = getService();
        if (b == null) return st;
        Parcel d = obtainData();
        Parcel r = Parcel.obtain();
        try {
            if (b.transact(26, d, r, 0)) {
                st.valid = true;
                st.wifiOn = r.readInt() == 1;
                String ws = r.readString();
                st.wifiSsid = ws != null ? ws : "";
                st.btOn = r.readInt() == 1;
                String bn = r.readString();
                st.btName = bn != null ? bn : "";
                st.airplaneOn = r.readInt() == 1;
                st.powerSaveOn = r.readInt() == 1;
            }
        } catch (Throwable ignored) {
        } finally {
            d.recycle();
            r.recycle();
        }
        return st;
    }

    public static boolean execSysAction(int act, int arg, String str) {
        IBinder b = getService();
        if (b == null) return false;
        Parcel d = obtainData();
        Parcel r = Parcel.obtain();
        try {
            d.writeInt(act);
            d.writeInt(arg);
            d.writeString(str);
            b.transact(27, d, r, 0);
            return r.readInt() == 1;
        } catch (Throwable ignored) {
            return false;
        } finally {
            d.recycle();
            r.recycle();
        }
    }

    static List<Bundle> connectionRows(boolean wifi, boolean scan) {
        IBinder binder = getService();
        if (binder == null) return null;
        Parcel data = obtainData();
        Parcel reply = Parcel.obtain();
        try {
            data.writeInt(wifi ? 1 : 0);
            data.writeInt(scan ? 1 : 0);
            return binder.transact(46, data, reply, 0) ? reply.createTypedArrayList(Bundle.CREATOR) : null;
        } catch (RuntimeException | RemoteException ignored) {
            return null;
        } finally {
            data.recycle();
            reply.recycle();
        }
    }

    static boolean changeConnection(boolean wifi, boolean connect, String id) {
        IBinder binder = getService();
        if (binder == null) return false;
        Parcel data = obtainData();
        Parcel reply = Parcel.obtain();
        try {
            data.writeInt(wifi ? 1 : 0);
            data.writeInt(connect ? 1 : 0);
            data.writeString(id);
            return binder.transact(47, data, reply, 0) && reply.readInt() == 1;
        } catch (RuntimeException | RemoteException ignored) {
            return false;
        } finally {
            data.recycle();
            reply.recycle();
        }
    }

    static boolean joinWifi(String ssid, String security, String password) {
        IBinder binder = getService();
        if (binder == null) return false;
        Parcel data = obtainData();
        Parcel reply = Parcel.obtain();
        try {
            data.writeString(ssid);
            data.writeString(security);
            data.writeString(password);
            return binder.transact(48, data, reply, 0) && reply.readInt() == 1;
        } catch (RuntimeException | RemoteException ignored) {
            return false;
        } finally {
            data.recycle();
            reply.recycle();
        }
    }

    static boolean answerBluetoothPairing(String address, boolean accept, String pin) {
        IBinder binder = getService();
        if (binder == null) return false;
        Parcel data = obtainData();
        Parcel reply = Parcel.obtain();
        try {
            data.writeString(address);
            data.writeInt(accept ? 1 : 0);
            data.writeString(pin);
            if (!binder.transact(49, data, reply, 0)) {
                android.util.Log.w("Midex", "Bluetooth pairing reply RPC unsupported");
                return false;
            }
            return reply.readInt() == 1;
        } catch (RuntimeException | RemoteException failure) {
            android.util.Log.w("Midex", "Bluetooth pairing reply RPC failed", failure);
            return false;
        } finally {
            data.recycle();
            reply.recycle();
        }
    }

    public static int setMirrorMode(int mode) {
        IBinder b = getService();
        if (b == null) return -1;
        Parcel d = obtainData();
        Parcel r = Parcel.obtain();
        try {
            d.writeInt(mode);
            b.transact(28, d, r, 0);
            return r.readInt();
        } catch (Throwable ignored) {
            return -1;
        } finally {
            d.recycle();
            r.recycle();
        }
    }

    public static int toggleMirrorMode() {
        return setMirrorMode(-1);
    }

    public static int setFullscreenPolicy(int enable) {
        IBinder b = getService();
        if (b == null) return -1;
        Parcel d = obtainData();
        Parcel r = Parcel.obtain();
        try {
            d.writeInt(enable);
            b.transact(29, d, r, 0);
            return r.readInt();
        } catch (Throwable ignored) {
            return -1;
        } finally {
            d.recycle();
            r.recycle();
        }
    }

    public static int toggleFullscreenPolicy() {
        return setFullscreenPolicy(-1);
    }

    /** Returns 1 if internal screen is now off, 0 if on, or -1 if unavailable/failed. */
    public static int setInternalScreenOff(int mode) {
        IBinder b = getService();
        if (b == null) return -1;
        Parcel d = obtainData();
        Parcel r = Parcel.obtain();
        try {
            d.writeInt(mode);
            if (!b.transact(51, d, r, 0) || r.dataAvail() < 8) return -1;
            int isOff = r.readInt();
            int ok = r.readInt();
            return ok == 1 ? isOff : -1;
        } catch (Throwable ignored) {
            return -1;
        } finally {
            d.recycle();
            r.recycle();
        }
    }

    public static int toggleInternalScreenOff() {
        return setInternalScreenOff(-1);
    }

    public static final int APP_MODE_DEFAULT = 0;
    public static final int APP_MODE_LAND_FULL = 1;
    public static final int APP_MODE_PORT_COMPAT = 2;
    public static final int APP_MODE_FREEFORM = 3;

    public static String appModeLabel(int mode) {
        switch (mode) {
            case APP_MODE_LAND_FULL: return "强制横屏全屏";
            case APP_MODE_PORT_COMPAT: return "竖屏居中兼容";
            case APP_MODE_FREEFORM: return "自由小窗模式";
            default: return "桌面默认窗口";
        }
    }

    public static String appModeBadge(int mode) {
        switch (mode) {
            case APP_MODE_LAND_FULL: return "横屏全屏";
            case APP_MODE_PORT_COMPAT: return "竖屏兼容";
            case APP_MODE_FREEFORM: return "自由小窗";
            default: return "";
        }
    }

    public static int prepareAppLaunch(String pkg) {
        if (pkg == null || pkg.isEmpty()) return 0;
        IBinder b = getService();
        if (b == null) return 0;
        Parcel d = obtainData();
        Parcel r = Parcel.obtain();
        try {
            d.writeString(pkg);
            b.transact(30, d, r, 0);
            return r.readInt();
        } catch (Throwable ignored) {
            return 0;
        } finally {
            d.recycle();
            r.recycle();
        }
    }

    public static Map<String, Integer> getAllAppModes() {
        Map<String, Integer> map = new HashMap<>();
        IBinder b = getService();
        if (b == null) return map;
        Parcel d = obtainData();
        Parcel r = Parcel.obtain();
        try {
            b.transact(31, d, r, 0);
            String s = r.readString();
            if (s != null && !s.isEmpty()) {
                for (String item : s.split(";")) {
                    int eq = item.indexOf('=');
                    if (eq > 0 && eq < item.length() - 1) {
                        String pkg = item.substring(0, eq).trim();
                        int mode = Integer.parseInt(item.substring(eq + 1).trim());
                        if (!pkg.isEmpty() && mode >= 0 && mode <= 3) {
                            map.put(pkg, mode);
                        }
                    }
                }
            }
        } catch (Throwable ignored) {
        } finally {
            d.recycle();
            r.recycle();
        }
        return map;
    }

    public static boolean setAppMode(String pkg, int mode, boolean restart) {
        if (pkg == null || pkg.isEmpty()) return false;
        IBinder b = getService();
        if (b == null) return false;
        Parcel d = obtainData();
        Parcel r = Parcel.obtain();
        try {
            d.writeString(pkg);
            d.writeInt(mode);
            d.writeInt(restart ? 1 : 0);
            b.transact(32, d, r, 0);
            return r.readInt() == 1;
        } catch (Throwable ignored) {
            return false;
        } finally {
            d.recycle();
            r.recycle();
        }
    }

    public static boolean resetAllAppModes() {
        return simpleCall(33) == 1;
    }

    private static int simpleCall(int code) {
        IBinder b = getService();
        if (b == null) return -1;
        Parcel d = obtainData();
        Parcel r = Parcel.obtain();
        try {
            b.transact(code, d, r, 0);
            return r.readInt();
        } catch (Throwable t) {
            return -1;
        } finally {
            d.recycle();
            r.recycle();
        }
    }

    /** Disables Settings.Secure.show_ime_with_hard_keyboard via daemon TX 53 (fixes HyperOS hardware keyboard bug). */
    public static boolean disableShowImeWithHardKeyboard() {
        return simpleCall(53) == 1;
    }

    /** Reads recent daemon logs via TX 52 (in-memory ring buffer or fallback log file tail). */
    public static String getDaemonLogs(int maxLines) {
        IBinder b = getService();
        if (b == null) return "";
        Parcel d = obtainData();
        Parcel r = Parcel.obtain();
        try {
            d.writeInt(Math.max(16, Math.min(400, maxLines)));
            if (b.transact(52, d, r, 0)) {
                String s = r.readString();
                return s != null ? s : "";
            }
        } catch (Throwable ignored) {
        } finally {
            d.recycle();
            r.recycle();
        }
        return "";
    }

    private static void simpleOneWay(int code) {
        IBinder b = getService();
        if (b == null) return;
        Parcel d = obtainData();
        try {
            b.transact(code, d, null, IBinder.FLAG_ONEWAY);
        } catch (Throwable ignored) {
        } finally {
            d.recycle();
        }
    }
}
