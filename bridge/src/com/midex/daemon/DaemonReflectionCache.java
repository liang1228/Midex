package com.midex.daemon;

import android.graphics.Rect;
import android.os.IBinder;
import android.view.Display;
import android.view.MotionEvent;

import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.List;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.IntSupplier;

/**
 * Thread-safe, zero-exception-on-hot-path reflection and auth cache for MidexDaemon.
 * Resolves hidden Android framework classes, methods, and fields once per runtime class
 * so steady-state task/window/display/input paths allocate nothing and never capture
 * NoSuchFieldException / NoSuchMethodException stack traces.
 */
public final class DaemonReflectionCache {
    private DaemonReflectionCache() {}

    /* --------------------------- FastAuthCache --------------------------- */

    /**
     * Lock-free UID verification cache invalidated immediately on package change
     * or when TTL expires. Pure JVM so unit tests and microbenchmarks exercise the exact code.
     */
    public static final class FastAuthCache {
        private final long ttlMs;
        private volatile int cachedUid = -1;
        private volatile long cachedAtMs = Long.MIN_VALUE;

        public FastAuthCache(long ttlMs) {
            this.ttlMs = Math.max(0L, ttlMs);
        }

        public int getOrVerify(long nowMs, IntSupplier verifier) {
            int uid = cachedUid;
            long at = cachedAtMs;
            if (uid > 0 && at != Long.MIN_VALUE && (nowMs - at) < ttlMs) {
                return uid;
            }
            synchronized (this) {
                uid = cachedUid;
                at = cachedAtMs;
                if (uid > 0 && at != Long.MIN_VALUE && (nowMs - at) < ttlMs) {
                    return uid;
                }
                int verified = verifier.getAsInt();
                cachedUid = verified;
                cachedAtMs = verified > 0 ? nowMs : Long.MIN_VALUE;
                return verified;
            }
        }

        public void invalidate() {
            cachedUid = -1;
            cachedAtMs = Long.MIN_VALUE;
        }

        public int peekCachedUid() {
            return cachedUid;
        }
    }

    /* ---------------------- Field / TaskInfo Cache ----------------------- */

    private static final ConcurrentHashMap<Class<?>, TaskAccessor> TASK_ACCESSORS =
            new ConcurrentHashMap<>();
    private static final ConcurrentHashMap<Class<?>, Field> WIN_CFG_FIELDS =
            new ConcurrentHashMap<>();
    private static final ConcurrentHashMap<Class<?>, WindowConfigAccessor> WIN_CFG_ACCESSORS =
            new ConcurrentHashMap<>();
    private static final ConcurrentHashMap<Class<?>, Method> GET_LIST_METHODS =
            new ConcurrentHashMap<>();
    private static final ConcurrentHashMap<Class<?>, Method> PHYS_ID_METHODS =
            new ConcurrentHashMap<>();
    private static final ConcurrentHashMap<Class<?>, DynModeFields> DYN_MODE_FIELDS =
            new ConcurrentHashMap<>();
    private static final ConcurrentHashMap<Class<?>, DynInfoFields> DYN_INFO_FIELDS =
            new ConcurrentHashMap<>();

    static Field findField(Class<?> cls, String name) {
        Class<?> c = cls;
        while (c != null && c != Object.class) {
            try {
                Field f = c.getDeclaredField(name);
                f.setAccessible(true);
                return f;
            } catch (Throwable ignored) {
                c = c.getSuperclass();
            }
        }
        return null;
    }

    static Field findPublicField(Class<?> cls, String name) {
        try {
            Field f = cls.getField(name);
            f.setAccessible(true);
            return f;
        } catch (Throwable ignored) {
            return findField(cls, name);
        }
    }

    /**
     * Pre-resolved field bundle for a concrete TaskInfo / RunningTaskInfo / RecentTaskInfo subclass.
     * Eliminates repeated superclass walks and NoSuchFieldException allocations.
     */
    public static final class TaskAccessor {
        final Field taskId;
        final Field id;
        final Field rootTaskId;
        final Field displayId;
        final Field isVisible;
        final Field isRunning;
        final Field topActivity;
        final Field realActivity;
        final Field baseIntent;
        final Field baseActivity;
        final Field configuration;
        final Field token;
        final Field windowingMode;

        TaskAccessor(Class<?> cls) {
            taskId = findField(cls, "taskId");
            id = findField(cls, "id");
            rootTaskId = findField(cls, "rootTaskId");
            displayId = findField(cls, "displayId");
            isVisible = findField(cls, "isVisible");
            isRunning = findField(cls, "isRunning");
            topActivity = findField(cls, "topActivity");
            realActivity = findField(cls, "realActivity");
            baseIntent = findField(cls, "baseIntent");
            baseActivity = findField(cls, "baseActivity");
            configuration = findField(cls, "configuration");
            token = findField(cls, "token");
            windowingMode = findField(cls, "windowingMode");
        }

        public int taskId(Object task, int def) {
            int v = getInt(taskId, task, Integer.MIN_VALUE);
            if (v != Integer.MIN_VALUE) return v;
            return getInt(id, task, def);
        }

        public int rootTaskId(Object task, int def) {
            return getInt(rootTaskId, task, def);
        }

        public int displayId(Object task, int def) {
            return getInt(displayId, task, def);
        }

        public int windowingMode(Object task, int def) {
            return getInt(windowingMode, task, def);
        }

        public boolean isVisible(Object task, boolean def) {
            return getBool(isVisible, task, def);
        }

        public boolean isRunning(Object task, boolean def) {
            return getBool(isRunning, task, def);
        }

        public Object topActivity(Object task) { return getObj(topActivity, task); }
        public Object realActivity(Object task) { return getObj(realActivity, task); }
        public Object baseIntent(Object task) { return getObj(baseIntent, task); }
        public Object baseActivity(Object task) { return getObj(baseActivity, task); }
        public Object configuration(Object task) { return getObj(configuration, task); }
        public Object token(Object task) { return getObj(token, task); }

        private static int getInt(Field f, Object obj, int def) {
            if (f == null || obj == null) return def;
            try {
                return f.getInt(obj);
            } catch (Throwable ignored) {
                return def;
            }
        }

        private static boolean getBool(Field f, Object obj, boolean def) {
            if (f == null || obj == null) return def;
            try {
                return f.getBoolean(obj);
            } catch (Throwable ignored) {
                return def;
            }
        }

        private static Object getObj(Field f, Object obj) {
            if (f == null || obj == null) return null;
            try {
                return f.get(obj);
            } catch (Throwable ignored) {
                return null;
            }
        }
    }

    public static TaskAccessor taskAccessor(Object task) {
        if (task == null) return null;
        return TASK_ACCESSORS.computeIfAbsent(task.getClass(), TaskAccessor::new);
    }

    public static final class WindowConfigAccessor {
        final Method getBounds;
        final Method getWindowingMode;

        WindowConfigAccessor(Class<?> cls) {
            Method gb = null;
            Method gwm = null;
            try { gb = cls.getMethod("getBounds"); } catch (Throwable ignored) {}
            try { gwm = cls.getMethod("getWindowingMode"); } catch (Throwable ignored) {}
            this.getBounds = gb;
            this.getWindowingMode = gwm;
        }
    }

    public static Object windowConfiguration(Object task) {
        if (task == null) return null;
        Object cfg = taskAccessor(task).configuration(task);
        if (cfg == null) return null;
        Field f = WIN_CFG_FIELDS.computeIfAbsent(cfg.getClass(), c -> findField(c, "windowConfiguration"));
        if (f == null) return null;
        try {
            return f.get(cfg);
        } catch (Throwable ignored) {
            return null;
        }
    }

    public static Rect taskBounds(Object task) throws Exception {
        Object wc = windowConfiguration(task);
        if (wc == null) throw new IllegalStateException("windowConfiguration unavailable");
        WindowConfigAccessor acc = WIN_CFG_ACCESSORS.computeIfAbsent(wc.getClass(), WindowConfigAccessor::new);
        if (acc.getBounds == null) throw new NoSuchMethodException("getBounds");
        return new Rect((Rect) acc.getBounds.invoke(wc));
    }

    public static int taskWindowingModeFromConfig(Object task) throws Exception {
        Object wc = windowConfiguration(task);
        if (wc == null) throw new IllegalStateException("windowConfiguration unavailable");
        WindowConfigAccessor acc = WIN_CFG_ACCESSORS.computeIfAbsent(wc.getClass(), WindowConfigAccessor::new);
        if (acc.getWindowingMode == null) throw new NoSuchMethodException("getWindowingMode");
        return (Integer) acc.getWindowingMode.invoke(wc);
    }

    /* ---------------------- ATM / WM Proxy Cache ------------------------- */

    static final class AtmMethods {
        final Method getTasks;
        final int getTasksArity;
        final Method getRecentTasks;
        final Method getAllRootTaskInfosOnDisplay;
        final Method moveRootTaskToDisplay;
        final Method startActivityFromRecents;
        final Method removeTask;
        final Method setTaskWindowingMode;
        final int setTaskWindowingModeArity;
        final Method getWindowOrganizerController;

        AtmMethods(Class<?> cls) {
            Method mGetTasks = null;
            int mGetTasksArity = 0;
            Method mGetRecent = null;
            Method mGetAllRoots = null;
            Method mMoveRoot = null;
            Method mStartRecent = null;
            Method mRemoveTask = null;
            Method mSetWm = null;
            int mSetWmArity = 0;
            Method mGetOrg = null;

            for (Method m : cls.getMethods()) {
                String n = m.getName();
                int pc = m.getParameterCount();
                if ("getTasks".equals(n) && pc >= 1 && pc <= 4 && mGetTasks == null) {
                    mGetTasks = m;
                    mGetTasksArity = pc;
                } else if ("getRecentTasks".equals(n) && pc == 3 && mGetRecent == null) {
                    mGetRecent = m;
                } else if ("getAllRootTaskInfosOnDisplay".equals(n) && pc == 1 && mGetAllRoots == null) {
                    mGetAllRoots = m;
                } else if ("moveRootTaskToDisplay".equals(n) && pc == 2 && mMoveRoot == null) {
                    mMoveRoot = m;
                } else if ("startActivityFromRecents".equals(n) && pc == 2 && mStartRecent == null) {
                    mStartRecent = m;
                } else if ("removeTask".equals(n) && pc == 1 && mRemoveTask == null) {
                    mRemoveTask = m;
                } else if ("setTaskWindowingMode".equals(n) && mSetWm == null) {
                    Class<?>[] pt = m.getParameterTypes();
                    if (pt.length == 2 && pt[0] == int.class && pt[1] == int.class) {
                        mSetWm = m;
                        mSetWmArity = 2;
                    } else if (pt.length == 3 && pt[0] == int.class && pt[1] == int.class && pt[2] == boolean.class) {
                        mSetWm = m;
                        mSetWmArity = 3;
                    }
                } else if ("getWindowOrganizerController".equals(n) && pc == 0 && mGetOrg == null) {
                    mGetOrg = m;
                }
            }
            this.getTasks = mGetTasks;
            this.getTasksArity = mGetTasksArity;
            this.getRecentTasks = mGetRecent;
            this.getAllRootTaskInfosOnDisplay = mGetAllRoots;
            this.moveRootTaskToDisplay = mMoveRoot;
            this.startActivityFromRecents = mStartRecent;
            this.removeTask = mRemoveTask;
            this.setTaskWindowingMode = mSetWm;
            this.setTaskWindowingModeArity = mSetWmArity;
            this.getWindowOrganizerController = mGetOrg;
        }

        List<?> queryTasks(Object atm, int maxNum) {
            if (atm == null || getTasks == null) return null;
            try {
                Object res;
                switch (getTasksArity) {
                    case 1: res = getTasks.invoke(atm, maxNum); break;
                    case 2: res = getTasks.invoke(atm, maxNum, false); break;
                    case 3: res = getTasks.invoke(atm, maxNum, false, true); break;
                    case 4: res = getTasks.invoke(atm, maxNum, false, true, -1); break;
                    default: return null;
                }
                return unwrapList(res);
            } catch (Throwable ignored) {
                return null;
            }
        }

        List<?> queryRecentTasks(Object atm, int maxNum) {
            if (atm == null || getRecentTasks == null) return null;
            try {
                return unwrapList(getRecentTasks.invoke(atm, maxNum, 0, 0));
            } catch (Throwable ignored) {
                return null;
            }
        }

        private static List<?> unwrapList(Object res) {
            if (res instanceof List<?>) return (List<?>) res;
            if (res == null) return null;
            try {
                Method m = GET_LIST_METHODS.computeIfAbsent(res.getClass(), c -> {
                    try { return c.getMethod("getList"); } catch (Throwable ignored) { return null; }
                });
                if (m != null) {
                    Object list = m.invoke(res);
                    if (list instanceof List<?>) return (List<?>) list;
                }
            } catch (Throwable ignored) {}
            return null;
        }
    }

    static final class WmMethods {
        final Method setWindowingMode;
        final Method setIgnoreOrientationRequest;
        final Method freezeDisplayRotation3;
        final Method freezeDisplayRotation2;
        final Method thawDisplayRotation2;
        final Method thawDisplayRotation1;
        final Method setDisplayWindowingMode;

        WmMethods(Class<?> cls) {
            Method mSetWm = null;
            Method mIgnoreOri = null;
            Method mFreeze3 = null;
            Method mFreeze2 = null;
            Method mThaw2 = null;
            Method mThaw1 = null;
            Method mSetDispWm = null;

            for (Method m : cls.getMethods()) {
                String n = m.getName();
                int pc = m.getParameterCount();
                if ("setWindowingMode".equals(n) && pc == 2 && mSetWm == null) {
                    Class<?>[] pt = m.getParameterTypes();
                    if (pt[0] == int.class && pt[1] == int.class) mSetWm = m;
                } else if ("setIgnoreOrientationRequest".equals(n) && pc == 2 && mIgnoreOri == null) {
                    mIgnoreOri = m;
                } else if ("freezeDisplayRotation".equals(n)) {
                    if (pc == 3 && mFreeze3 == null) mFreeze3 = m;
                    else if (pc == 2 && mFreeze2 == null) mFreeze2 = m;
                } else if ("thawDisplayRotation".equals(n)) {
                    if (pc == 2 && mThaw2 == null) mThaw2 = m;
                    else if (pc == 1 && mThaw1 == null) mThaw1 = m;
                } else if ("setDisplayWindowingMode".equals(n) && pc == 2 && mSetDispWm == null) {
                    mSetDispWm = m;
                }
            }
            this.setWindowingMode = mSetWm;
            this.setIgnoreOrientationRequest = mIgnoreOri;
            this.freezeDisplayRotation3 = mFreeze3;
            this.freezeDisplayRotation2 = mFreeze2;
            this.thawDisplayRotation2 = mThaw2;
            this.thawDisplayRotation1 = mThaw1;
            this.setDisplayWindowingMode = mSetDispWm;
        }
    }

    private static volatile AtmMethods sAtmMethods;
    private static volatile WmMethods sWmMethods;

    static AtmMethods atmMethods(Object atm) {
        if (atm == null) return null;
        AtmMethods m = sAtmMethods;
        if (m == null) {
            m = new AtmMethods(atm.getClass());
            sAtmMethods = m;
        }
        return m;
    }

    static WmMethods wmMethods(Object wm) {
        if (wm == null) return null;
        WmMethods m = sWmMethods;
        if (m == null) {
            m = new WmMethods(wm.getClass());
            sWmMethods = m;
        }
        return m;
    }

    /* ---------------- Display / SurfaceControl / Input Cache ------------- */

    static final class DynInfoFields {
        final Field activeDisplayModeId;
        final Field supportedDisplayModes;
        final Field renderFrameRate;

        DynInfoFields(Class<?> cls) {
            activeDisplayModeId = findPublicField(cls, "activeDisplayModeId");
            supportedDisplayModes = findPublicField(cls, "supportedDisplayModes");
            renderFrameRate = findPublicField(cls, "renderFrameRate");
        }
    }

    static final class DynModeFields {
        final Field id;
        final Field width;
        final Field height;
        final Field rate;

        DynModeFields(Class<?> cls) {
            id = findPublicField(cls, "id");
            width = findPublicField(cls, "width");
            height = findPublicField(cls, "height");
            Field r = findPublicField(cls, "vsyncRate");
            if (r == null) r = findPublicField(cls, "refreshRate");
            rate = r;
        }
    }

    static DynInfoFields dynInfoFields(Class<?> cls) {
        return DYN_INFO_FIELDS.computeIfAbsent(cls, DynInfoFields::new);
    }

    static DynModeFields dynModeFields(Class<?> cls) {
        return DYN_MODE_FIELDS.computeIfAbsent(cls, DynModeFields::new);
    }

    static final class SurfaceHandles {
        final Class<?> scCls;
        final Class<?> txCls;
        final Constructor<?> txCtor;
        final Method txSetLayer;
        final Method txSetColor;
        final Method txSetAlpha;
        final Method txSetWindowCrop;
        final Method txSetMatrix;
        final Method txSetPosition;
        final Method txShow;
        final Method txReparent;
        final Method txRemove;
        final Method txApply;
        final Method scGetDynamicDisplayInfoLong;
        final Method scGetDynamicDisplayInfoToken;
        final Method scGetPhysicalDisplayToken;
        final Method scGetDesiredDisplayModeSpecs;

        SurfaceHandles() {
            Class<?> sc = null;
            Class<?> tx = null;
            Constructor<?> ctor = null;
            Method mLayer = null, mColor = null, mAlpha = null, mCrop = null, mMatrix = null;
            Method mPos = null, mShow = null, mReparent = null, mRemove = null, mApply = null;
            Method mDynLong = null, mDynTok = null, mPhysTok = null, mSpecs = null;
            try {
                sc = Class.forName("android.view.SurfaceControl");
                tx = Class.forName("android.view.SurfaceControl$Transaction");
                ctor = tx.getConstructor();
                mLayer = tx.getMethod("setLayer", sc, int.class);
                mColor = tx.getMethod("setColor", sc, float[].class);
                mAlpha = tx.getMethod("setAlpha", sc, float.class);
                mCrop = tx.getMethod("setWindowCrop", sc, int.class, int.class);
                mMatrix = tx.getMethod("setMatrix", sc, float.class, float.class, float.class, float.class);
                mPos = tx.getMethod("setPosition", sc, float.class, float.class);
                mShow = tx.getMethod("show", sc);
                mReparent = tx.getMethod("reparent", sc, sc);
                mRemove = tx.getMethod("remove", sc);
                mApply = tx.getMethod("apply");
            } catch (Throwable ignored) {}
            if (sc != null) {
                try { mDynLong = sc.getMethod("getDynamicDisplayInfo", long.class); } catch (Throwable ignored) {}
                try { mPhysTok = sc.getMethod("getPhysicalDisplayToken", long.class); } catch (Throwable ignored) {}
                try { mDynTok = sc.getMethod("getDynamicDisplayInfo", IBinder.class); } catch (Throwable ignored) {}
                try { mSpecs = sc.getMethod("getDesiredDisplayModeSpecs", IBinder.class); } catch (Throwable ignored) {}
            }
            scCls = sc; txCls = tx; txCtor = ctor;
            txSetLayer = mLayer; txSetColor = mColor; txSetAlpha = mAlpha; txSetWindowCrop = mCrop;
            txSetMatrix = mMatrix; txSetPosition = mPos; txShow = mShow; txReparent = mReparent;
            txRemove = mRemove; txApply = mApply;
            scGetDynamicDisplayInfoLong = mDynLong; scGetDynamicDisplayInfoToken = mDynTok;
            scGetPhysicalDisplayToken = mPhysTok; scGetDesiredDisplayModeSpecs = mSpecs;
        }
    }

    static final class WindowControlHandles {
        final Class<?> tokenCls;
        final Class<?> wctCls;
        final Constructor<?> wctCtor;
        final Method wctSetWindowingMode;
        final Method wctSetBounds;
        final Method wctReorder;
        final Method wctSetHidden;
        final Class<?> miuiInfoCls;
        final Constructor<?> miuiInfoCtor;
        final Method miuiInfoSetScale;
        final Method wctSetMiuiInfo;

        WindowControlHandles() {
            Class<?> tok = null, wct = null, miui = null;
            Constructor<?> wctC = null, miuiC = null;
            Method mWm = null, mBounds = null, mReorder = null, mHidden = null, mScale = null, mSetMiui = null;
            try {
                tok = Class.forName("android.window.WindowContainerToken");
                wct = Class.forName("android.window.WindowContainerTransaction");
                wctC = wct.getConstructor();
                mWm = wct.getMethod("setWindowingMode", tok, int.class);
                mBounds = wct.getMethod("setBounds", tok, Rect.class);
                mReorder = wct.getMethod("reorder", tok, boolean.class);
                mHidden = wct.getMethod("setHidden", tok, boolean.class);
            } catch (Throwable ignored) {}
            if (tok != null && wct != null) {
                try {
                    miui = Class.forName("miui.app.MiuiFreeFormManager$MiuiFreeFormInfoChange");
                    miuiC = miui.getConstructor();
                    mScale = miui.getMethod("setMiuiFreeformScale", float.class);
                    mSetMiui = wct.getMethod("setMiuiFreeformInfoChange", tok, miui);
                } catch (Throwable ignored) {}
            }
            tokenCls = tok; wctCls = wct; wctCtor = wctC;
            wctSetWindowingMode = mWm; wctSetBounds = mBounds; wctReorder = mReorder; wctSetHidden = mHidden;
            miuiInfoCls = miui; miuiInfoCtor = miuiC; miuiInfoSetScale = mScale; wctSetMiuiInfo = mSetMiui;
        }
    }

    static final class OrganizerMethods {
        final Method startNewTransition;
        final Method applyTransaction;

        OrganizerMethods(Class<?> cls, Class<?> wctCls) {
            Method mStart = null;
            Method mApply = null;
            if (wctCls != null) {
                try { mStart = cls.getMethod("startNewTransition", int.class, wctCls); } catch (Throwable ignored) {}
                try { mApply = cls.getMethod("applyTransaction", wctCls); } catch (Throwable ignored) {}
            }
            this.startNewTransition = mStart;
            this.applyTransaction = mApply;
        }
    }

    private static volatile SurfaceHandles sSurfaceHandles;
    private static volatile WindowControlHandles sWindowControlHandles;
    private static final ConcurrentHashMap<Class<?>, OrganizerMethods> ORGANIZER_METHODS =
            new ConcurrentHashMap<>();

    private static volatile boolean sDisplayMethodsInit;
    private static Method sDisplayGetType;
    private static Method sDisplayGetUniqueId;
    private static Method sDisplayGetAddress;
    private static Method sMotionSetActionButton;
    private static Method sActivityOptionsSetWindowingMode;

    static SurfaceHandles surfaceHandles() {
        SurfaceHandles h = sSurfaceHandles;
        if (h == null) {
            h = new SurfaceHandles();
            sSurfaceHandles = h;
        }
        return h;
    }

    static WindowControlHandles windowControlHandles() {
        WindowControlHandles h = sWindowControlHandles;
        if (h == null) {
            h = new WindowControlHandles();
            sWindowControlHandles = h;
        }
        return h;
    }

    static OrganizerMethods organizerMethods(Object organizer) {
        if (organizer == null) return null;
        WindowControlHandles wch = windowControlHandles();
        return ORGANIZER_METHODS.computeIfAbsent(
                organizer.getClass(), c -> new OrganizerMethods(c, wch.wctCls));
    }

    private static void ensureMiscMethods() {
        if (sDisplayMethodsInit) return;
        try { sDisplayGetType = Display.class.getMethod("getType"); } catch (Throwable ignored) {}
        try { sDisplayGetUniqueId = Display.class.getMethod("getUniqueId"); } catch (Throwable ignored) {}
        try { sDisplayGetAddress = Display.class.getMethod("getAddress"); } catch (Throwable ignored) {}
        try { sMotionSetActionButton = MotionEvent.class.getMethod("setActionButton", int.class); } catch (Throwable ignored) {}
        try { sActivityOptionsSetWindowingMode = android.app.ActivityOptions.class.getMethod("setLaunchWindowingMode", int.class); } catch (Throwable ignored) {}
        sDisplayMethodsInit = true;
    }

    static int displayType(Display d) {
        if (d == null) return -1;
        ensureMiscMethods();
        if (sDisplayGetType == null) return -1;
        try {
            return (Integer) sDisplayGetType.invoke(d);
        } catch (Throwable ignored) {
            return -1;
        }
    }

    static String displayUniqueId(Display d) {
        if (d == null) return null;
        ensureMiscMethods();
        if (sDisplayGetUniqueId == null) return null;
        try {
            return (String) sDisplayGetUniqueId.invoke(d);
        } catch (Throwable ignored) {
            return null;
        }
    }

    static long physicalDisplayId(Display d) {
        if (d == null) return -1L;
        ensureMiscMethods();
        if (sDisplayGetAddress == null) return -1L;
        try {
            Object addr = sDisplayGetAddress.invoke(d);
            if (addr == null) return -1L;
            Method m = PHYS_ID_METHODS.computeIfAbsent(addr.getClass(), c -> {
                try { return c.getMethod("getPhysicalDisplayId"); } catch (Throwable ignored) { return null; }
            });
            return m == null ? -1L : (Long) m.invoke(addr);
        } catch (Throwable ignored) {
            return -1L;
        }
    }

    static void setActionButton(MotionEvent ev, int actionButton) {
        if (ev == null || actionButton == 0) return;
        ensureMiscMethods();
        if (sMotionSetActionButton != null) {
            try { sMotionSetActionButton.invoke(ev, actionButton); } catch (Throwable ignored) {}
        }
    }

    static void setLaunchWindowingMode(android.app.ActivityOptions opts, int mode) {
        if (opts == null) return;
        ensureMiscMethods();
        if (sActivityOptionsSetWindowingMode != null) {
            try { sActivityOptionsSetWindowingMode.invoke(opts, mode); } catch (Throwable ignored) {}
        }
    }
}
