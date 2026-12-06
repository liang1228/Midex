package com.midex.app;

import android.app.Activity;
import android.hardware.display.DisplayManager;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.view.Display;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import java.util.Locale;

/** A foreground window preference; never writes device-wide refresh settings. */
public final class WindowRefreshRate implements DisplayManager.DisplayListener {
    private final Activity activity;
    private final DisplayManager manager;

    WindowRefreshRate(Activity activity) {
        this.activity = activity;
        manager = activity.getSystemService(DisplayManager.class);
    }

    void start() {
        manager.registerDisplayListener(this, new Handler(Looper.getMainLooper()));
        apply();
    }

    void stop() {
        manager.unregisterDisplayListener(this);
        setRate(0f);
    }

    public static boolean isEnabled(Activity activity) {
        return activity.getSharedPreferences("display_ui", 0).getBoolean("highRefresh", true);
    }

    static float highestRate(Display display) {
        Display.Mode current = display.getMode();
        float rate = current.getRefreshRate();
        for (Display.Mode mode : display.getSupportedModes()) {
            if (mode.getPhysicalWidth() == current.getPhysicalWidth()
                    && mode.getPhysicalHeight() == current.getPhysicalHeight())
                rate = Math.max(rate, mode.getRefreshRate());
        }
        return rate;
    }

    /**
     * Avoid fighting an external display pacesetter / OEM HDMI refresh cap on LTPO internal panels,
     * which otherwise triggers rapid 60@normal <-> 120@idle flicker.
     */
    static float targetRate(boolean enabled, float currentHz, float highestHz, boolean externalConnected) {
        if (!enabled || !Float.isFinite(highestHz) || highestHz <= 0f) return 0f;
        if (externalConnected && Float.isFinite(currentHz) && currentHz > 0f && highestHz - currentHz > 1.0f) {
            return 0f;
        }
        return highestHz;
    }

    static boolean hasExternalDisplay(DisplayManager dm) {
        if (dm == null) return false;
        Display[] displays = null;
        try {
            displays = dm.getDisplays(DisplayManager.DISPLAY_CATEGORY_PRESENTATION);
        } catch (Throwable ignored) {}
        if (displays == null || displays.length == 0) {
            try { displays = dm.getDisplays(); } catch (Throwable ignored) {}
        }
        if (displays == null) return false;
        for (Display d : displays) {
            if (d == null || !d.isValid() || d.getDisplayId() == Display.DEFAULT_DISPLAY) continue;
            String name = d.getName();
            if (name != null && (name.contains("Midex") || name.contains("ExtBridge") || name.contains("RedmiKPad"))) {
                continue;
            }
            if ((d.getFlags() & Display.FLAG_PRESENTATION) != 0) return true;
        }
        return false;
    }

    static String summary(Activity activity) {
        Display display = activity.getDisplay();
        if (display == null) return "等待窗口显示";
        float current = display.getRefreshRate();
        float highest = highestRate(display);
        boolean external = hasExternalDisplay(activity.getSystemService(DisplayManager.class));
        if (external && highest - current > 1.0f) {
            return String.format(Locale.ROOT, "当前 %.0f Hz · 外屏联动防闪烁", current);
        }
        return String.format(Locale.ROOT, "当前 %.0f Hz · 最高 %.0f Hz", current, highest);
    }

    void apply() {
        Display display = activity.getDisplay();
        if (display == null) return;
        boolean external = hasExternalDisplay(manager);
        setRate(targetRate(isEnabled(activity), display.getRefreshRate(), highestRate(display), external));
    }

    private void setRate(float rate) {
        WindowManager.LayoutParams params = activity.getWindow().getAttributes();
        if (params.preferredRefreshRate != rate) {
            params.preferredRefreshRate = rate;
            activity.getWindow().setAttributes(params);
        }
        if (Build.VERSION.SDK_INT >= 35) requestViewRate(activity.getWindow().getDecorView(), rate);
    }

    private void requestViewRate(View view, float rate) {
        if (Build.VERSION.SDK_INT >= 35) view.setRequestedFrameRate(rate);
        if (view instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) view;
            for (int i = 0; i < group.getChildCount(); i++) requestViewRate(group.getChildAt(i), rate);
        }
    }

    @Override public void onDisplayAdded(int id) {
        if (id != Display.DEFAULT_DISPLAY) apply();
    }
    @Override public void onDisplayRemoved(int id) {
        if (id != Display.DEFAULT_DISPLAY) apply();
    }
    @Override public void onDisplayChanged(int id) {
        Display display = activity.getDisplay();
        if (display != null && (display.getDisplayId() == id || id != Display.DEFAULT_DISPLAY)) apply();
    }
}
