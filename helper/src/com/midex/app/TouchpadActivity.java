package com.midex.app;

import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.SharedPreferences;
import android.content.res.Configuration;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.os.Bundle;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.Looper;
import android.os.Process;
import android.os.SystemClock;
import android.view.HapticFeedbackConstants;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.View;

import androidx.activity.ComponentActivity;

public class TouchpadActivity extends ComponentActivity {
    static final String PREF_SPEED = "touchpadSpeed";
    static final String PREF_NATURAL_SCROLL = "touchpadNaturalScroll";
    static final String PREF_HAPTICS = "touchpadHaptics";

    private WindowRefreshRate mRefreshRate;
    private final TouchpadUi mUi = new TouchpadUi();
    private final Handler mHandler = new Handler(Looper.getMainLooper());
    private HandlerThread mInputThread;
    private Handler mInputHandler;

    private final Object mMoveLock = new Object();
    private float mPendingDx = 0f;
    private float mPendingDy = 0f;
    private boolean mMoveFlushScheduled = false;

    private volatile float mPredX = 0f;
    private volatile float mPredY = 0f;
    private long mLastCursorUiUpdateMs = 0L;

    private final Runnable mFlushMoveTask = () -> {
        float dx;
        float dy;
        synchronized (mMoveLock) {
            dx = mPendingDx;
            dy = mPendingDy;
            mPendingDx = 0f;
            mPendingDy = 0f;
            mMoveFlushScheduled = false;
        }
        if (dx != 0f || dy != 0f) {
            BridgeClient.sendMouseOneway(0, dx, dy);
        }
    };

    private int dp(int v) {
        return Math.max(1, Math.round(v * getResources().getDisplayMetrics().density));
    }

    private float dpF(float v) {
        return v * getResources().getDisplayMetrics().density;
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        mRefreshRate = new WindowRefreshRate(this);
        if (ensureOnDisplay0()) return;
        mInputThread = new HandlerThread("MidexTouchpadInput", Process.THREAD_PRIORITY_URGENT_DISPLAY);
        mInputThread.start();
        mInputHandler = new Handler(mInputThread.getLooper());
        loadTouchpadPrefs();
        BridgeService.ensureStarted(this);
        mUi.show(this);
    }

    private void loadTouchpadPrefs() {
        SharedPreferences prefs = getSharedPreferences("MainActivity", MODE_PRIVATE);
        float savedSpeed = prefs.getFloat(PREF_SPEED, 1.6f);
        boolean naturalScroll = prefs.getBoolean(PREF_NATURAL_SCROLL, true);
        boolean haptics = prefs.getBoolean(PREF_HAPTICS, true);
        mUi.applyPreferences(savedSpeed, naturalScroll, haptics);
    }

    void persistSpeed(float speed) {
        getSharedPreferences("MainActivity", MODE_PRIVATE).edit().putFloat(PREF_SPEED, speed).apply();
    }

    void persistNaturalScroll(boolean natural) {
        getSharedPreferences("MainActivity", MODE_PRIVATE).edit().putBoolean(PREF_NATURAL_SCROLL, natural).apply();
    }

    void persistHaptics(boolean enabled) {
        getSharedPreferences("MainActivity", MODE_PRIVATE).edit().putBoolean(PREF_HAPTICS, enabled).apply();
    }

    private boolean ensureOnDisplay0() {
        try {
            if (getDisplay() != null && getDisplay().getDisplayId() != 0) {
                android.content.Intent i = new android.content.Intent(this, TouchpadActivity.class)
                        .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK | android.content.Intent.FLAG_ACTIVITY_MULTIPLE_TASK);
                android.app.ActivityOptions o0 = android.app.ActivityOptions.makeBasic();
                o0.setLaunchDisplayId(0);
                startActivity(i, o0.toBundle());
                finishAndRemoveTask();
                return true;
            }
        } catch (Throwable ignored) {}
        return false;
    }

    @Override
    protected void onResume() {
        super.onResume();
        mRefreshRate.start();
        loadTouchpadPrefs();
        BridgeClient.setOnBinderReady(this::refreshStatusAsync);
        if (!BridgeClient.hasCachedService()) {
            mInputHandler.post(() -> {
                if (BridgeClient.getService() == null) BridgeClient.requestBinder(this);
                refreshStatusAsync();
            });
        } else {
            refreshStatusAsync();
        }
    }

    @Override
    protected void onPause() {
        if (mUi.getDragLocked()) toggleDragLock();
        super.onPause();
        mRefreshRate.stop();
        BridgeClient.setOnBinderReady(null);
    }

    @Override
    protected void onDestroy() {
        if (mInputHandler != null) mInputHandler.removeCallbacksAndMessages(null);
        if (mInputThread != null) mInputThread.quitSafely();
        super.onDestroy();
    }

    @Override
    public void onConfigurationChanged(Configuration newConfig) {
        super.onConfigurationChanged(newConfig);
        mRefreshRate.apply();
    }

    private void refreshStatusAsync() {
        if (mInputHandler == null) return;
        mInputHandler.post(() -> {
            BridgeClient.Status st = BridgeClient.getStatus();
            mPredX = st.cursorX;
            mPredY = st.cursorY;
            mHandler.post(() -> mUi.updateStatus(st));
        });
    }

    void toggleDragLock() {
        boolean lock = !mUi.getDragLocked();
        mUi.setDragLocked(lock);
        if (mInputHandler == null) return;
        mInputHandler.post(() -> {
            flushPendingMovesLocked();
            int[] xy = BridgeClient.sendMouse(lock ? 3 : 4, 0f, 0f);
            if (xy != null && xy.length >= 2) {
                syncPredictedCursor(xy[0], xy[1], lock);
            } else {
                mHandler.post(() -> mUi.setDragLocked(!lock));
            }
        });
    }

    void toggleInputAsync() {
        if (mInputHandler == null) return;
        mInputHandler.post(() -> {
            int mode = BridgeClient.toggleInput();
            mHandler.post(() -> {
                if (mode >= 0) mUi.updateInputMode(mode);
                BridgeService.refreshFromReceiver(this);
            });
        });
    }

    void sendDesktopActionAsync(Runnable action) {
        if (mInputHandler == null) return;
        mInputHandler.post(action);
    }

    void commitImeText(String txt, boolean useCtrlV) {
        if (txt.isEmpty()) {
            sendDesktopActionAsync(() -> BridgeClient.sendKey(KeyEvent.KEYCODE_ENTER, 0));
            return;
        }
        boolean asciiOnly = true;
        for (int i = 0; i < txt.length(); i++) {
            char c = txt.charAt(i);
            if (c < 0x20 || c > 0x7E) {
                asciiOnly = false;
                break;
            }
        }
        if (asciiOnly) {
            sendDesktopActionAsync(() -> BridgeClient.sendAscii(txt));
        } else {
            ClipboardManager cm = (ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
            if (cm != null) {
                cm.setPrimaryClip(ClipData.newPlainText("midex", txt));
            }
            mHandler.postDelayed(() -> sendDesktopActionAsync(() -> BridgeClient.sendPaste(useCtrlV)), 35);
        }
    }

    /** Coalesced zero-wait mouse delta dispatch (TX 56 oneway) with local cursor prediction. */
    private void enqueueRelativeMove(float dx, float dy, boolean pressing) {
        int maxW = mUi.getDesktopWidth();
        int maxH = mUi.getDesktopHeight();
        if (maxW > 0 && maxH > 0) {
            mPredX = Math.max(0f, Math.min(maxW - 1f, mPredX + dx));
            mPredY = Math.max(0f, Math.min(maxH - 1f, mPredY + dy));
            BridgeService.moveCursor(mPredX, mPredY, pressing);
            long now = SystemClock.uptimeMillis();
            if (now - mLastCursorUiUpdateMs >= 50L) {
                mLastCursorUiUpdateMs = now;
                mUi.updateCursor(Math.round(mPredX), Math.round(mPredY));
            }
        }
        synchronized (mMoveLock) {
            mPendingDx += dx;
            mPendingDy += dy;
            if (!mMoveFlushScheduled && mInputHandler != null) {
                mMoveFlushScheduled = true;
                mInputHandler.post(mFlushMoveTask);
            }
        }
    }

    private void enqueueScroll(float hScroll, float vScroll) {
        if (mInputHandler == null) return;
        float sign = mUi.getNaturalScroll() ? 1f : -1f;
        final float hx = hScroll * sign;
        final float vy = vScroll * sign;
        mInputHandler.post(() -> BridgeClient.sendMouseOneway(5, hx, vy));
    }

    private void flushPendingMovesLocked() {
        float dx;
        float dy;
        synchronized (mMoveLock) {
            dx = mPendingDx;
            dy = mPendingDy;
            mPendingDx = 0f;
            mPendingDy = 0f;
            mMoveFlushScheduled = false;
        }
        if (dx != 0f || dy != 0f) {
            BridgeClient.sendMouseOneway(0, dx, dy);
        }
    }

    private void syncPredictedCursor(int x, int y, boolean pressing) {
        mPredX = x;
        mPredY = y;
        BridgeService.moveCursor(x, y, pressing);
        mHandler.post(() -> mUi.updateCursor(x, y));
    }

    /** Async non-blocking discrete mouse action (click, right-click, drag down/up). */
    boolean sendMouseSync(int type, float a1, float a2) {
        if (mInputHandler == null) return false;
        final boolean dragLocked = mUi.getDragLocked();
        mInputHandler.post(() -> {
            flushPendingMovesLocked();
            int[] xy = BridgeClient.sendMouse(type, a1, a2);
            if (xy != null && xy.length >= 2) {
                boolean pressing = type == 3 || (dragLocked && type != 4);
                syncPredictedCursor(xy[0], xy[1], pressing);
            }
        });
        return true;
    }

    class TouchpadView extends View {
        private final Paint mDotPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint mRingPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint mRailPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint mRailTickPaint = new Paint(Paint.ANTI_ALIAS_FLAG);

        private Bitmap mBgCache;
        private int mCacheW = 0;
        private int mCacheH = 0;
        private int mDotColor = 0;
        private int mRailColor = 0;
        private int mTickColor = 0;

        // 0=idle, 1=1finger, 2=2finger, 3=drag1finger, 4=rightEdgeScroll, 5=3fingerGesture
        private int mMode = 0;
        private long mDownTime = 0L;
        private long mLastTapUpTime = 0L;
        private float mDownX, mDownY;
        private float mLastX, mLastY;
        private float mLast2Y, mLast2X;
        private float mStart3X, mStart3Y;
        private boolean mThreeFingerFired = false;
        private float mTotalMove = 0f;
        private float mScrollAccumV = 0f;
        private float mScrollAccumH = 0f;
        private float mTouchVisX = -1f, mTouchVisY = -1f;

        TouchpadView(Context ctx) {
            super(ctx);
            setContentDescription("手势区");
            mRingPaint.setStyle(Paint.Style.STROKE);
            mRingPaint.setStrokeWidth(dpF(1.6f));
            mRailTickPaint.setStrokeWidth(dpF(1.2f));
        }

        void setPalette(int dot, int ring, int rail, int tick) {
            boolean bgChanged = (dot != mDotColor || rail != mRailColor || tick != mTickColor);
            mDotColor = dot;
            mRailColor = rail;
            mTickColor = tick;
            mDotPaint.setColor(dot);
            mRingPaint.setColor(ring);
            mRailPaint.setColor(rail);
            mRailTickPaint.setColor(tick);
            if (bgChanged) {
                invalidateBgCache();
            }
            invalidate();
        }

        private void invalidateBgCache() {
            if (mBgCache != null && !mBgCache.isRecycled()) {
                mBgCache.recycle();
            }
            mBgCache = null;
            mCacheW = 0;
            mCacheH = 0;
        }

        private void ensureBgCache(int w, int h) {
            if (w <= 0 || h <= 0) return;
            if (mBgCache != null && !mBgCache.isRecycled() && mCacheW == w && mCacheH == h) return;
            invalidateBgCache();
            Bitmap bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
            Canvas c = new Canvas(bmp);
            int railW = dp(26);
            int step = Math.max(24, dp(30));
            float dotR = dpF(1.2f);
            for (int y = step; y < h; y += step) {
                for (int x = step; x < w - railW; x += step) {
                    c.drawCircle(x, y, dotR, mDotPaint);
                }
            }
            int railLeft = Math.max(0, w - railW);
            c.drawRoundRect(railLeft, dpF(10), w - dpF(4), h - dpF(10),
                    dpF(12), dpF(12), mRailPaint);
            for (int y = dp(24); y < h - dp(24); y += dp(16)) {
                c.drawLine(railLeft + dpF(7), y, w - dpF(7), y, mRailTickPaint);
            }
            mBgCache = bmp;
            mCacheW = w;
            mCacheH = h;
        }

        @Override
        protected void onDetachedFromWindow() {
            invalidateBgCache();
            super.onDetachedFromWindow();
        }

        private void triggerHaptic(int constant) {
            if (mUi.getHapticsEnabled()) {
                performHapticFeedback(constant, HapticFeedbackConstants.FLAG_IGNORE_GLOBAL_SETTING);
            }
        }

        @Override
        protected void onDraw(Canvas canvas) {
            int w = getWidth();
            int h = getHeight();
            ensureBgCache(w, h);
            if (mBgCache != null && !mBgCache.isRecycled()) {
                canvas.drawBitmap(mBgCache, 0f, 0f, null);
            }
            if (mTouchVisX >= 0 && mTouchVisY >= 0) {
                canvas.drawCircle(mTouchVisX, mTouchVisY, dpF(20), mRingPaint);
            }
        }

        @Override
        public boolean onTouchEvent(MotionEvent ev) {
            int action = ev.getActionMasked();
            int cnt = ev.getPointerCount();
            long now = ev.getEventTime();
            float density = Math.max(1.0f, getResources().getDisplayMetrics().density);
            float tapSlop = 8f * density;
            float twoFingerTapSlop = 12f * density;
            float scrollStepV = 16f * density;
            float scrollStepH = 20f * density;
            float accelCap = 18f * density;
            float distFloor = 0.2f * density;
            float railW = 26f * density;

            switch (action) {
                case MotionEvent.ACTION_DOWN:
                    mDownTime = now;
                    mDownX = ev.getX();
                    mDownY = ev.getY();
                    mLastX = mDownX;
                    mLastY = mDownY;
                    mTotalMove = 0f;
                    mScrollAccumV = 0f;
                    mScrollAccumH = 0f;
                    mThreeFingerFired = false;
                    mTouchVisX = mDownX;
                    mTouchVisY = mDownY;
                    if (!mUi.getDragLocked() && (now - mLastTapUpTime) < 240) {
                        mMode = 3; // double tap drag
                        triggerHaptic(HapticFeedbackConstants.LONG_PRESS);
                        sendMouseSync(3, 0f, 0f);
                    } else if (mDownX >= getWidth() - railW && getWidth() > railW * 3f) {
                        mMode = 4; // right-edge single-finger scroll strip
                    } else {
                        mMode = 1;
                    }
                    invalidate();
                    return true;

                case MotionEvent.ACTION_POINTER_DOWN:
                    if (cnt == 3) {
                        if (mMode == 3) sendMouseSync(4, 0f, 0f);
                        mMode = 5;
                        mStart3X = (ev.getX(0) + ev.getX(1) + ev.getX(2)) / 3f;
                        mStart3Y = (ev.getY(0) + ev.getY(1) + ev.getY(2)) / 3f;
                        mThreeFingerFired = false;
                        mTotalMove = 0f;
                    } else if (cnt == 2 && mMode != 5) {
                        if (mMode == 3) sendMouseSync(4, 0f, 0f);
                        mMode = 2;
                        mLast2X = (ev.getX(0) + ev.getX(1)) * 0.5f;
                        mLast2Y = (ev.getY(0) + ev.getY(1)) * 0.5f;
                        mScrollAccumV = 0f;
                        mScrollAccumH = 0f;
                        mTotalMove = 0f;
                    }
                    return true;

                case MotionEvent.ACTION_MOVE:
                    mTouchVisX = ev.getX(0);
                    mTouchVisY = ev.getY(0);
                    invalidate();
                    if (mMode == 5 && cnt >= 3) {
                        if (!mThreeFingerFired) {
                            float cx = (ev.getX(0) + ev.getX(1) + ev.getX(2)) / 3f;
                            float cy = (ev.getY(0) + ev.getY(1) + ev.getY(2)) / 3f;
                            float dx = cx - mStart3X;
                            float dy = cy - mStart3Y;
                            if (Math.hypot(dx, dy) >= 44f * density) {
                                mThreeFingerFired = true;
                                triggerHaptic(HapticFeedbackConstants.LONG_PRESS);
                                if (Math.abs(dy) >= Math.abs(dx)) {
                                    if (dy < 0f) {
                                        // 3-finger swipe up: external desktop
                                        sendDesktopActionAsync(BridgeClient::relaunchLauncher);
                                    } else {
                                        // 3-finger swipe down: switch input target
                                        toggleInputAsync();
                                    }
                                } else {
                                    if (dx < 0f) {
                                        // 3-finger swipe left: Back
                                        sendDesktopActionAsync(BridgeClient::sendBack);
                                    } else {
                                        // 3-finger swipe right: App Switch / Recents
                                        sendDesktopActionAsync(() -> BridgeClient.sendKey(KeyEvent.KEYCODE_APP_SWITCH, 0));
                                    }
                                }
                            }
                        }
                    } else if (mMode == 1 || mMode == 3) {
                        float curX = ev.getX(0);
                        float curY = ev.getY(0);
                        float dx = curX - mLastX;
                        float dy = curY - mLastY;
                        mLastX = curX;
                        mLastY = curY;
                        float dist = (float) Math.hypot(dx, dy);
                        mTotalMove += dist;
                        if (dist > distFloor) {
                            float padW = Math.max(320f, getWidth() - railW);
                            float portraitGain = Math.max(1.0f, Math.min(2.1f, (mUi.getDesktopWidth() / padW) * 0.65f));
                            float dpiNorm = 2.0f / density;
                            float accel = mUi.getSpeed() * dpiNorm * portraitGain
                                    * (1.0f + Math.min(dist, accelCap) * (0.045f / density));
                            enqueueRelativeMove(dx * accel, dy * accel, mMode == 3 || mUi.getDragLocked());
                        }
                    } else if (mMode == 4) {
                        float dx = ev.getX(0) - mLastX;
                        float dy = ev.getY(0) - mLastY;
                        mLastX = ev.getX(0);
                        mLastY = ev.getY(0);
                        mTotalMove += (float) Math.hypot(dx, dy);
                        mScrollAccumV += dy / scrollStepV;
                        if (Math.abs(mScrollAccumV) >= 0.25f) {
                            enqueueScroll(0f, mScrollAccumV);
                            mScrollAccumV = 0f;
                        }
                    } else if (mMode == 2 && cnt >= 2) {
                        float cx = (ev.getX(0) + ev.getX(1)) * 0.5f;
                        float cy = (ev.getY(0) + ev.getY(1)) * 0.5f;
                        float dx = cx - mLast2X;
                        float dy = cy - mLast2Y;
                        mLast2X = cx;
                        mLast2Y = cy;
                        mTotalMove += (float) Math.hypot(dx, dy);
                        mScrollAccumV += dy / scrollStepV;
                        mScrollAccumH += dx / scrollStepH;
                        if (Math.abs(mScrollAccumV) >= 0.25f || Math.abs(mScrollAccumH) >= 0.25f) {
                            enqueueScroll(-mScrollAccumH, mScrollAccumV);
                            mScrollAccumV = 0f;
                            mScrollAccumH = 0f;
                        }
                    }
                    return true;

                case MotionEvent.ACTION_POINTER_UP:
                    if (mMode == 2 && (now - mDownTime) < 260 && mTotalMove < twoFingerTapSlop) {
                        triggerHaptic(HapticFeedbackConstants.CLOCK_TICK);
                        sendMouseSync(2, 0f, 0f); // two-finger tap -> right click
                        mMode = 0;
                    }
                    return true;

                case MotionEvent.ACTION_UP:
                    mTouchVisX = -1f;
                    mTouchVisY = -1f;
                    invalidate();
                    if (mMode == 3) {
                        sendMouseSync(4, 0f, 0f);
                    } else if ((mMode == 1 || mMode == 4) && (now - mDownTime) < 220 && mTotalMove < tapSlop) {
                        triggerHaptic(HapticFeedbackConstants.CLOCK_TICK);
                        sendMouseSync(1, 0f, 0f);
                        mLastTapUpTime = now;
                    }
                    mMode = 0;
                    return true;

                case MotionEvent.ACTION_CANCEL:
                    mTouchVisX = -1f;
                    mTouchVisY = -1f;
                    if (mMode == 3) sendMouseSync(4, 0f, 0f);
                    mMode = 0;
                    invalidate();
                    return true;
            }
            return super.onTouchEvent(ev);
        }
    }
}
