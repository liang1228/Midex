package com.midex.app;

import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.drawable.Drawable;
import android.net.wifi.SupplicantState;
import android.net.wifi.WifiInfo;
import android.net.wifi.WifiManager;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextClock;
import android.widget.TextView;

import com.midex.app.data.AppCatalogEntry;
import com.midex.app.data.AppCatalogRepository;

import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;

/** The same taskbar is hosted by the desktop Activity and the overlay service. */
public final class DesktopTaskbar extends LinearLayout {
    interface Actions {
        void apps();
        void search();
        void back();
        void home();
        void recents();
        void touchpad();
        void quickSettings();
        void launch(String pkg, String cls);
    }

    final LinearLayout tasks;
    final LinearLayout tray;
    private final TextView battery;
    private final WifiManager wifiManager;
    private final DesktopStyle.WifiSignal wifiSignal = new DesktopStyle.WifiSignal();
    public static final String TASKBAR_PINS = "taskbarPins";
    private final LinearLayout pinnedArea;
    private final Actions actions;
    private final SharedPreferences desktopPrefs;
    private final Map<String, View> runningIndicators = new HashMap<>();
    private List<BridgeClient.TaskEntry> running = Collections.emptyList();
    private int lastBatteryPercent = Integer.MIN_VALUE;
    private final SharedPreferences.OnSharedPreferenceChangeListener pinsChanged = (prefs, key) -> {
        if (TASKBAR_PINS.equals(key)) refreshPins();
    };
    private final AppCatalogRepository.CatalogListener catalogListener = entries -> refreshPins();

    DesktopTaskbar(Context context, Actions actions) {
        super(context);
        this.actions = actions;
        desktopPrefs = context.getSharedPreferences("desktop", Context.MODE_PRIVATE);
        wifiManager = context.getApplicationContext().getSystemService(WifiManager.class);
        setOrientation(HORIZONTAL);
        setGravity(Gravity.CENTER_VERTICAL);
        setBaselineAligned(false);
        setPadding(dp(14), dp(4), dp(14), dp(4));
        setBackground(DesktopStyle.surface(context, DesktopStyle.SURFACE_TASKBAR, 0));
        setElevation(dp(8));
        addControl("apps", "应用", actions::apps);
        addControl("search", "搜索应用", actions::search);
        addDivider();
        addControl("back", "返回", actions::back);
        addControl("home", "显示桌面", actions::home);
        addControl("recent", "最近任务", actions::recents);
        addDivider();

        HorizontalScrollView scroll = new HorizontalScrollView(context);
        scroll.setHorizontalScrollBarEnabled(false);
        LinearLayout appArea = new LinearLayout(context);
        appArea.setGravity(Gravity.CENTER_VERTICAL);
        pinnedArea = new LinearLayout(context);
        appArea.addView(pinnedArea);
        tasks = new LinearLayout(context);
        tasks.setGravity(Gravity.CENTER_VERTICAL);
        appArea.addView(tasks);
        scroll.addView(appArea, new FrameLayout.LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.MATCH_PARENT));
        addView(scroll, new LayoutParams(0, dp(44), 1));
        addControl("keyboard", "平板触摸板", actions::touchpad);

        tray = new LinearLayout(context);
        tray.setGravity(Gravity.CENTER_VERTICAL);
        tray.setPadding(dp(4), 0, dp(4), 0);
        tray.setBackground(DesktopStyle.feedback(context, 8));
        tray.setContentDescription("快捷设置，Wi-Fi 未连接");
        tray.setTooltipText("快捷设置");
        tray.setFocusable(true);
        tray.setOnClickListener(v -> actions.quickSettings());
        UiMotion.pressFeedback(tray);
        ImageView wifi = new ImageView(context);
        wifi.setImageDrawable(wifiSignal);
        tray.addView(wifi, new LayoutParams(dp(20), dp(20)));
        ImageView volume = new ImageView(context);
        volume.setImageDrawable(new DesktopStyle.Glyph("volume", DesktopStyle.TEXT));
        LayoutParams volumeLp = new LayoutParams(dp(20), dp(20));
        // Account for the different insets of the Wi-Fi, volume, and battery glyphs.
        volumeLp.setMargins(dp(13), 0, dp(17), 0);
        tray.addView(volume, volumeLp);
        battery = new TextView(context);
        battery.setTextColor(DesktopStyle.TEXT);
        battery.setTextSize(android.util.TypedValue.COMPLEX_UNIT_DIP, 11);
        battery.setFontFeatureSettings("'tnum'");
        battery.setIncludeFontPadding(false);
        battery.setText("—");
        tray.addView(battery);
        addView(tray, new LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(42)));

        LinearLayout clock = new LinearLayout(context);
        clock.setOrientation(VERTICAL);
        clock.setGravity(Gravity.CENTER_VERTICAL);
        clock.setPadding(dp(12), 0, 0, 0);
        for (String format : new String[]{"HH:mm:ss", "M月d日"}) {
            TextClock text = new TextClock(context);
            text.setFormat24Hour(format);
            text.setFormat12Hour(format);
            text.setTextColor(DesktopStyle.TEXT);
            text.setTextSize(android.util.TypedValue.COMPLEX_UNIT_DIP, 11);
            text.setGravity(Gravity.RIGHT);
            text.setFontFeatureSettings("'tnum'");
            text.setIncludeFontPadding(false);
            clock.addView(text);
        }
        clock.setContentDescription("日期和时间");
        clock.setOnClickListener(v -> actions.quickSettings());
        addView(clock);
    }

    @Override protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        desktopPrefs.registerOnSharedPreferenceChangeListener(pinsChanged);
        AppCatalogRepository.ensureLoaded(getContext());
        AppCatalogRepository.addListener(catalogListener);
        refreshPins();
    }

    @Override protected void onDetachedFromWindow() {
        AppCatalogRepository.removeListener(catalogListener);
        desktopPrefs.unregisterOnSharedPreferenceChangeListener(pinsChanged);
        super.onDetachedFromWindow();
    }

    void status(int percent) {
        if (percent != lastBatteryPercent) {
            lastBatteryPercent = percent;
            battery.setText(percent >= 0 ? percent + "%" : "—");
        }
        if (wifiSignal.setLevel(wifiLevel())) {
            int level = wifiSignal.getLevel();
            tray.setContentDescription("快捷设置，" + (level == 0 ? "Wi-Fi 未连接" : "Wi-Fi 信号 " + level + " 格"));
        }
    }

    @SuppressWarnings("deprecation")
    private int wifiLevel() {
        if (wifiManager == null || !wifiManager.isWifiEnabled()) return 0;
        WifiInfo info = wifiManager.getConnectionInfo();
        if (info == null || info.getSupplicantState() != SupplicantState.COMPLETED) return 0;
        return 1 + WifiManager.calculateSignalLevel(info.getRssi(), 4);
    }

    void runningTasks(List<BridgeClient.TaskEntry> tasks) {
        running = tasks;
        for (Map.Entry<String, View> pin : runningIndicators.entrySet()) {
            int color = 0;
            for (BridgeClient.TaskEntry task : tasks) {
                if (!pin.getKey().equals(task.pkg)) continue;
                color = task.isTopExt() ? 0xFFC4DDFF : 0xFF94A3B8;
                if (task.isTopExt()) break;
            }
            pin.getValue().setBackgroundColor(color);
        }
    }

    boolean hasPin(String pkg) { return runningIndicators.containsKey(pkg); }

    private void refreshPins() {
        Context context = getContext();
        AppCatalogRepository.ensureLoaded(context);
        pinnedArea.removeAllViews();
        runningIndicators.clear();
        for (String pkg : pinPackages(context)) {
            AppCatalogEntry entry = AppCatalogRepository.findByPackage(pkg);
            if (entry == null) continue;
            FrameLayout slot = new FrameLayout(context);
            slot.setBackground(DesktopStyle.feedback(context, 8));
            slot.setContentDescription(entry.getLabel());
            slot.setTooltipText(entry.getLabel());
            slot.setFocusable(true);
            slot.setOnClickListener(v -> actions.launch(entry.getPkg(), entry.getCls()));
            UiMotion.pressFeedback(slot);

            ImageView icon = new ImageView(context);
            icon.setScaleType(ImageView.ScaleType.FIT_CENTER);
            icon.setTag(entry.getPkg());
            Drawable cached = AppCatalogRepository.getIconDrawableIfCached(entry.getPkg());
            if (cached != null) {
                icon.setImageDrawable(cached);
            } else {
                AppCatalogRepository.loadIconDrawableAsync(context, entry.getPkg(), (loadedPkg, drawable) -> {
                    if (drawable != null && loadedPkg.equals(icon.getTag())) {
                        icon.setImageDrawable(drawable);
                    }
                });
            }
            slot.addView(icon, new FrameLayout.LayoutParams(dp(28), dp(28), Gravity.CENTER));
            View indicator = new View(context);
            FrameLayout.LayoutParams indicatorParams = new FrameLayout.LayoutParams(
                    dp(8), dp(2), Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL);
            indicatorParams.bottomMargin = dp(3);
            slot.addView(indicator, indicatorParams);
            pinnedArea.addView(slot, new LayoutParams(dp(42), dp(42)));
            runningIndicators.put(entry.getPkg(), indicator);
        }
        runningTasks(running);
    }

    public static LinkedHashSet<String> pinPackages(Context context) {
        String stored = context.getSharedPreferences("desktop", Context.MODE_PRIVATE).getString(TASKBAR_PINS, null);
        LinkedHashSet<String> packages = new LinkedHashSet<>();
        if (stored == null) {
            packages.addAll(AppCatalogRepository.getFavoritePackages(context));
        } else if (!stored.isEmpty()) {
            Collections.addAll(packages, stored.split(","));
        }
        return packages;
    }

    public static void setPinned(Context context, String pkg, boolean pinned) {
        LinkedHashSet<String> packages = pinPackages(context);
        if (pinned) packages.add(pkg); else packages.remove(pkg);
        context.getSharedPreferences("desktop", Context.MODE_PRIVATE).edit()
                .putString(TASKBAR_PINS, String.join(",", packages)).apply();
    }

    private int dp(float value) { return DesktopStyle.dp(getContext(), value); }

    private void addControl(String glyph, String label, Runnable action) {
        ImageView button = new ImageView(getContext());
        button.setImageDrawable(new DesktopStyle.Glyph(glyph, DesktopStyle.TEXT));
        button.setBackground(DesktopStyle.feedback(getContext(), 8));
        button.setPadding(dp(10), dp(10), dp(10), dp(10));
        button.setContentDescription(label);
        button.setTooltipText(label);
        button.setFocusable(true);
        button.setOnClickListener(v -> action.run());
        UiMotion.pressFeedback(button);
        addView(button, new LayoutParams(dp(40), dp(40)));
    }

    private void addDivider() {
        View divider = new View(getContext());
        divider.setBackgroundColor(0x24FFFFFF);
        LayoutParams lp = new LayoutParams(dp(.5f), dp(20));
        lp.setMargins(dp(7), 0, dp(7), 0);
        addView(divider, lp);
    }
}
