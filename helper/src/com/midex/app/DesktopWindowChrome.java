package com.midex.app;

import android.content.ContentResolver;
import android.content.Context;
import android.database.ContentObserver;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.provider.Settings;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.WindowManager;
import android.widget.LinearLayout;
import android.widget.PopupMenu;
import android.widget.TextView;

import com.midex.app.data.AppCatalogRepository;
import com.midex.refreshunlock.WindowDecorationContract;

/** Controls the real focused task on the external display, without embedding its content. */
final class DesktopWindowChrome {
    interface Actions { void perform(int taskId, int action, Rect bounds); }
    private static final long DRAG_IPC_INTERVAL_MS = 16L;

    private final Context context;
    private final WindowManager manager;
    private final Actions actions;
    private final LinearLayout caption;
    private final TextView title;
    private final TextView resize;
    private final WindowManager.LayoutParams captionLp;
    private final WindowManager.LayoutParams resizeLp;
    private final Rect bounds = new Rect();
    private final int screenWidth;
    private final int screenHeight;
    private final int bootCount;
    private final ContentObserver decorationObserver;

    private volatile String cachedDecoStatus;
    private volatile String cachedDecoTasks;
    private int taskId = -1;
    private String lastPkg = "";
    private boolean dragging;
    private float downX, downY;
    private Rect start;
    private long lastMove;
    private long lastTitleDownMs;
    private int lastCaptionX = Integer.MIN_VALUE;
    private int lastCaptionY = Integer.MIN_VALUE;
    private int lastCaptionW = Integer.MIN_VALUE;
    private int lastResizeX = Integer.MIN_VALUE;
    private int lastResizeY = Integer.MIN_VALUE;

    DesktopWindowChrome(Context context, WindowManager manager, int type, int width, int height, Actions actions) {
        this.context = context; this.manager = manager; this.actions = actions;
        screenWidth = width; screenHeight = height;
        int boot = -1;
        try {
            boot = Settings.Global.getInt(context.getContentResolver(), Settings.Global.BOOT_COUNT, -1);
        } catch (Throwable ignored) {}
        this.bootCount = boot;
        refreshDecorationSettings();

        decorationObserver = new ContentObserver(new Handler(Looper.getMainLooper())) {
            @Override
            public void onChange(boolean selfChange) {
                refreshDecorationSettings();
            }
        };
        try {
            ContentResolver cr = context.getContentResolver();
            cr.registerContentObserver(Settings.Global.getUriFor(WindowDecorationContract.STATUS), false, decorationObserver);
            cr.registerContentObserver(Settings.Global.getUriFor(WindowDecorationContract.TASKS), false, decorationObserver);
        } catch (Throwable ignored) {}

        caption = new LinearLayout(context);
        caption.setGravity(Gravity.CENTER_VERTICAL);
        caption.setPadding(dp(10), 0, dp(2), 0);
        caption.setBackground(DesktopStyle.surface(context, DesktopStyle.SURFACE_CAPTION, 8));
        title = new TextView(context);
        title.setTextColor(DesktopStyle.TEXT); title.setTextSize(android.util.TypedValue.COMPLEX_UNIT_DIP, 11);
        title.setSingleLine(true); title.setEllipsize(android.text.TextUtils.TruncateAt.END);
        title.setGravity(Gravity.CENTER_VERTICAL);
        title.setContentDescription("拖动窗口");
        title.setOnTouchListener((v, event) -> drag(event, false));
        caption.addView(title, new LinearLayout.LayoutParams(0, -1, 1));
        addButton("minimize", "最小化", () -> command(1), null);
        addButton("maximize", "最大化或还原（长按吸附分屏）",
                () -> command(bounds.width() >= screenWidth - dp(8) ? 3 : 2),
                this::showSnapMenu);
        addButton("close", "关闭窗口", () -> command(4), null);
        resize = DesktopStyle.button(context, "resize", "拖动调整窗口大小");
        resize.setBackground(DesktopStyle.surface(context, DesktopStyle.SURFACE_CAPTION, 6));
        resize.setPadding(0, dp(2), 0, 0);
        resize.setOnTouchListener((v, event) -> drag(event, true));
        captionLp = params(type, dp(400), dp(32));
        resizeLp = params(type, dp(24), dp(24));
        caption.setVisibility(View.GONE); resize.setVisibility(View.GONE);
        manager.addView(caption, captionLp); manager.addView(resize, resizeLp);
    }

    private void refreshDecorationSettings() {
        try {
            ContentResolver cr = context.getContentResolver();
            cachedDecoStatus = Settings.Global.getString(cr, WindowDecorationContract.STATUS);
            cachedDecoTasks = Settings.Global.getString(cr, WindowDecorationContract.TASKS);
        } catch (Throwable ignored) {}
    }

    private int dp(float value) { return DesktopStyle.dp(context, value); }

    private WindowManager.LayoutParams params(int type, int width, int height) {
        WindowManager.LayoutParams lp = new WindowManager.LayoutParams(width, height, type,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
                PixelFormat.TRANSLUCENT);
        lp.gravity = Gravity.TOP | Gravity.LEFT;
        return lp;
    }

    private void addButton(String glyph, String label, Runnable action, View.OnLongClickListener longClick) {
        TextView button = DesktopStyle.button(context, glyph, label);
        button.setOnClickListener(v -> action.run());
        if (longClick != null) {
            button.setOnLongClickListener(longClick);
        }
        caption.addView(button, new LinearLayout.LayoutParams(dp(34), dp(30)));
    }

    private boolean showSnapMenu(View anchor) {
        if (taskId <= 0) return false;
        PopupMenu menu = new PopupMenu(context, anchor);
        menu.getMenu().add("左半屏吸附").setOnMenuItemClickListener(i -> { command(5); return true; });
        menu.getMenu().add("右半屏吸附").setOnMenuItemClickListener(i -> { command(6); return true; });
        menu.getMenu().add("居中窗口").setOnMenuItemClickListener(i -> { command(7); return true; });
        boolean isMax = bounds.width() >= screenWidth - dp(8);
        menu.getMenu().add(isMax ? "还原窗口" : "最大化").setOnMenuItemClickListener(i -> {
            command(isMax ? 3 : 2); return true;
        });
        menu.show();
        return true;
    }

    void update(BridgeClient.DesktopWindow window) {
        if (dragging) return;
        boolean show = window != null && window.bounds != null && !window.bounds.isEmpty();
        boolean nativeCaption = show
                && WindowDecorationContract.caption(cachedDecoStatus, bootCount)
                && WindowDecorationContract.hasCaption(cachedDecoTasks, bootCount, window.taskId);
        int vis = (show && !nativeCaption) ? View.VISIBLE : View.GONE;
        if (caption.getVisibility() != vis) caption.setVisibility(vis);
        if (resize.getVisibility() != vis) resize.setVisibility(vis);
        if (!show) { taskId = -1; return; }
        taskId = window.taskId;
        bounds.set(window.bounds);
        if (window.pkg != null && !window.pkg.equals(lastPkg)) {
            lastPkg = window.pkg;
            title.setText(AppCatalogRepository.getLabel(context, window.pkg));
        }
        position();
    }

    private void position() {
        int cx = Math.max(0, bounds.left);
        int cy = Math.max(0, bounds.top - dp(32));
        int cw = Math.max(dp(150), bounds.width());
        if (cx != lastCaptionX || cy != lastCaptionY || cw != lastCaptionW) {
            captionLp.x = cx;
            captionLp.y = cy;
            captionLp.width = cw;
            lastCaptionX = cx;
            lastCaptionY = cy;
            lastCaptionW = cw;
            manager.updateViewLayout(caption, captionLp);
        }
        int rx = Math.min(screenWidth - dp(24), bounds.right - dp(24));
        int ry = Math.min(screenHeight - dp(52) - dp(24), bounds.bottom - dp(24));
        if (rx != lastResizeX || ry != lastResizeY) {
            resizeLp.x = rx;
            resizeLp.y = ry;
            lastResizeX = rx;
            lastResizeY = ry;
            manager.updateViewLayout(resize, resizeLp);
        }
    }

    private void command(int action) {
        if (taskId > 0) actions.perform(taskId, action, null);
    }

    private boolean drag(MotionEvent event, boolean sizing) {
        if (taskId <= 0) return false;
        int masked = event.getActionMasked();
        if (masked == MotionEvent.ACTION_DOWN) {
            long now = SystemClock.uptimeMillis();
            if (!sizing && (now - lastTitleDownMs) < 280L) {
                lastTitleDownMs = 0L;
                command(bounds.width() >= screenWidth - dp(8) ? 3 : 2);
                return true;
            }
            if (!sizing) lastTitleDownMs = now;
            dragging = true; downX = event.getRawX(); downY = event.getRawY();
            start = new Rect(bounds); lastMove = 0;
        } else if (masked == MotionEvent.ACTION_MOVE && dragging) {
            int x = Math.round(event.getRawX() - downX), y = Math.round(event.getRawY() - downY);
            bounds.set(start);
            if (sizing) {
                bounds.right = Math.min(screenWidth, Math.max(bounds.left + dp(240), start.right + x));
                bounds.bottom = Math.min(screenHeight - dp(52), Math.max(bounds.top + dp(160), start.bottom + y));
            } else {
                int left = Math.max(0, Math.min(screenWidth - start.width(), start.left + x));
                int top = Math.max(dp(34), Math.min(screenHeight - dp(52) - start.height(), start.top + y));
                bounds.offsetTo(left, top);
            }
            position();
            long now = SystemClock.uptimeMillis();
            if (now - lastMove >= DRAG_IPC_INTERVAL_MS) {
                lastMove = now;
                actions.perform(taskId, 0, new Rect(bounds));
            }
        } else if (masked == MotionEvent.ACTION_UP || masked == MotionEvent.ACTION_CANCEL) {
            if (dragging) actions.perform(taskId, 0, new Rect(bounds));
            dragging = false;
        }
        return true;
    }

    void destroy() {
        try { context.getContentResolver().unregisterContentObserver(decorationObserver); } catch (Throwable ignored) {}
        try { manager.removeViewImmediate(caption); } catch (Exception ignored) {}
        try { manager.removeViewImmediate(resize); } catch (Exception ignored) {}
    }
}
