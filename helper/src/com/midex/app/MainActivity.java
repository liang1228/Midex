package com.midex.app;

import androidx.activity.ComponentActivity;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.res.Configuration;
import android.os.Build;
import android.os.Bundle;
import android.widget.Toast;

import com.midex.app.diagnostics.MidexLogStore;

import java.util.Locale;

public class MainActivity extends ComponentActivity {
    private WindowRefreshRate mRefreshRate;


    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        mRefreshRate = new WindowRefreshRate(this);
        setTheme(R.style.ConsoleTheme);
        if (ensureOnDisplay0()) return;
        MidexLogStore.i("MainActivity", "控制台已启动 v" + BuildConfig.VERSION_NAME + " (" + BuildConfig.VERSION_CODE + ")");
        BridgeService.ensureStarted(this);
        ConsoleUi.show(this);
    }

    @Override
    protected void onResume() {
        super.onResume();
        mRefreshRate.start();
        BridgeClient.requestBinder(this);
        BridgeService.ensureStarted(this);
    }

    @Override
    protected void onPause() {
        mRefreshRate.stop();
        super.onPause();
    }

    public void setHighRefresh(boolean enabled) {
        getSharedPreferences("display_ui", 0).edit().putBoolean("highRefresh", enabled).apply();
        mRefreshRate.apply();
    }

    @Override
    public void onConfigurationChanged(Configuration newConfig) {
        super.onConfigurationChanged(newConfig);
        mRefreshRate.apply();
    }

    @Override
    protected void onDestroy() {
        AdbBootstrap.stopDiscovery();
        super.onDestroy();
    }

    public void openTouchpad() {
        startActivity(new Intent(this, TouchpadActivity.class));
    }

    public void openDesktop() {
        BridgeClient.relaunchLauncher();
    }

    public void rebuildDesktop() {
        BridgeClient.rebuild();
        BridgeService.refreshFromReceiver(this);
    }

    private boolean ensureOnDisplay0() {
        try {
            if (getDisplay() != null && getDisplay().getDisplayId() != 0) {
                Intent i = new Intent(this, MainActivity.class)
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_MULTIPLE_TASK);
                android.app.ActivityOptions o0 = android.app.ActivityOptions.makeBasic();
                o0.setLaunchDisplayId(0);
                startActivity(i, o0.toBundle());
                finishAndRemoveTask();
                return true;
            }
        } catch (Throwable ignored) {}
        return false;
    }

    public void exportDriverJson(String json) {
        if (json == null || json.isEmpty()) {
            Toast.makeText(this, "请先采集驱动信息", Toast.LENGTH_SHORT).show();
            return;
        }
        String name = "midex-driver-" + new java.text.SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US)
                .format(new java.util.Date()) + ".json";
        RootBootstrap.saveJsonAsync(this, json, name, new RootBootstrap.Listener() {
            @Override public void onStep(String message) {}
            @Override public void onResult(boolean success, String message) {
                Toast.makeText(MainActivity.this, success ? "已保存: " + message : "保存失败: " + message,
                        Toast.LENGTH_LONG).show();
            }
        });
    }

    public void shareDriverJson(String json) {
        if (json == null || json.isEmpty()) {
            Toast.makeText(this, "请先采集驱动信息", Toast.LENGTH_SHORT).show();
            return;
        }
        Intent i = new Intent(Intent.ACTION_SEND);
        i.setType("text/plain");
        i.putExtra(Intent.EXTRA_SUBJECT, "Midex 驱动信息");
        i.putExtra(Intent.EXTRA_TEXT, json);
        startActivity(Intent.createChooser(i, "分享驱动信息"));
    }

    public static String formatDriverSummary(org.json.JSONObject o) {
        StringBuilder sb = new StringBuilder();
        try {
            org.json.JSONObject dev = o.optJSONObject("device");
            if (dev != null) {
                sb.append("设备  ").append(dev.optString("manufacturer")).append(' ')
                        .append(dev.optString("model")).append(" (").append(dev.optString("device")).append(")\n");
                String soc = (dev.optString("socManufacturer") + " " + dev.optString("socModel")).trim();
                sb.append("SoC   ").append(soc.isEmpty() ? dev.optString("hardware") : soc).append('\n');
                sb.append("系统  Android ").append(dev.optString("androidRelease"))
                        .append(" (API ").append(dev.optInt("sdk")).append(") · ").append(dev.optString("buildId")).append('\n');
                sb.append("内核  ").append(dev.optString("kernelRelease")).append('\n');
            }
            String mode = o.optString("hostMode");
            sb.append("采集  ").append("root".equals(mode) ? "Root (uid 0)" : mode)
                    .append(" · SELinux ").append(o.optString("selinux")).append('\n');

            org.json.JSONObject drm = o.optJSONObject("drm");
            if (drm != null) {
                org.json.JSONArray cs = drm.optJSONArray("connectors");
                sb.append("\nDRM 连接器\n");
                if (cs != null) {
                    for (int i = 0; i < cs.length(); i++) {
                        org.json.JSONObject c = cs.optJSONObject(i);
                        if (c == null) continue;
                        sb.append("• ").append(c.optString("name")).append(": ")
                                .append(c.optString("status")).append(" / ").append(c.optString("enabled"));
                        org.json.JSONArray modes = c.optJSONArray("modes");
                        if (modes != null && modes.length() > 0) {
                            sb.append("  ").append(modes.optString(0));
                            if (modes.length() > 1) sb.append(" … +").append(modes.length() - 1);
                        }
                        org.json.JSONObject edid = c.optJSONObject("edid");
                        if (edid != null) {
                            sb.append("\n   EDID: ").append(edid.optString("manufacturerId"))
                                    .append(' ').append(edid.optString("productName"))
                                    .append(" · ").append(edid.optInt("widthCm")).append('×').append(edid.optInt("heightCm")).append("cm");
                            if (!edid.optBoolean("checksumValid", true)) sb.append(" · 校验异常");
                            if (!edid.optBoolean("complete", true)) sb.append(" · 扩展数据不完整");
                            org.json.JSONArray timings = edid.optJSONArray("detailedTimings");
                            if (timings != null && timings.length() > 0) {
                                sb.append("\n   显示器声明的详细时序：");
                                for (int j = 0; j < timings.length(); j++) {
                                    org.json.JSONObject t = timings.optJSONObject(j);
                                    if (t == null) continue;
                                    sb.append("\n   ").append(t.optInt("width")).append('×').append(t.optInt("height"))
                                            .append(" @ ").append(t.optDouble("refresh")).append(" Hz")
                                            .append(t.optBoolean("interlaced") ? " (隔行)" : "")
                                            .append(" · ").append(t.optString("source", "base"));
                                }
                            }
                        }
                        sb.append('\n');
                    }
                }
            }

            org.json.JSONArray displays = o.optJSONArray("displays");
            if (displays != null && displays.length() > 0) {
                sb.append("\n系统显示模式（实际可选）\n");
                for (int i = 0; i < displays.length(); i++) {
                    org.json.JSONObject d = displays.optJSONObject(i);
                    if (d == null) continue;
                    org.json.JSONObject dmode = d.optJSONObject("mode");
                    sb.append("• #").append(d.optInt("id")).append(' ').append(d.optString("name"))
                            .append(" type=").append(d.optInt("type"));
                    if (dmode != null) sb.append("  ").append(dmode.optInt("width")).append('×')
                            .append(dmode.optInt("height")).append('@').append(dmode.optDouble("refresh"));
                    sb.append('\n');
                    org.json.JSONArray supported = d.optJSONArray("supportedModes");
                    if (supported != null) for (int j = 0; j < supported.length(); j++) {
                        org.json.JSONObject s = supported.optJSONObject(j);
                        if (s != null) sb.append("   ").append(s.optInt("width")).append('×').append(s.optInt("height"))
                                .append(" @ ").append(s.optDouble("refresh")).append(" Hz\n");
                    }
                }
            }

            org.json.JSONObject gpu = o.optJSONObject("gpu");
            if (gpu != null) {
                String g = gpu.optString("model");
                if (g.isEmpty()) g = gpu.optString("maliInfo");
                if (!g.isEmpty()) sb.append("\nGPU   ").append(g).append('\n');
                String cur = gpu.optString("curFreq");
                if (!cur.isEmpty()) sb.append("频率  ").append(cur).append('\n');
            }

            org.json.JSONObject panel = o.optJSONObject("panel");
            if (panel != null) {
                String dt = panel.optString("deviceTreeModel");
                if (!dt.isEmpty()) sb.append("\n面板  ").append(dt).append('\n');
                org.json.JSONArray bl = panel.optJSONArray("backlights");
                if (bl != null) for (int i = 0; i < bl.length(); i++) {
                    org.json.JSONObject b = bl.optJSONObject(i);
                    if (b != null) sb.append("背光  ").append(b.optString("name"))
                            .append(' ').append(b.optString("brightness")).append('/')
                            .append(b.optString("maxBrightness")).append('\n');
                }
            }

            org.json.JSONObject typec = o.optJSONObject("typec");
            if (typec != null) {
                org.json.JSONArray ports = typec.optJSONArray("ports");
                if (ports != null) for (int i = 0; i < ports.length(); i++) {
                    org.json.JSONObject p = ports.optJSONObject(i);
                    if (p == null) continue;
                    String dr = p.optString("data_role");
                    if (dr.isEmpty()) continue;
                    sb.append("\nType-C ").append(p.optString("name")).append('\n')
                            .append("• data_role=").append(dr).append('\n')
                            .append("• power_role=").append(p.optString("power_role")).append('\n')
                            .append("• port_type=").append(p.optString("port_type")).append('\n')
                            .append("• PD=").append(p.optString("usb_power_delivery_revision")).append('\n');
                    break;
                }
            }

            org.json.JSONArray inputs = o.optJSONArray("inputs");
            if (inputs != null) {
                sb.append("\n输入设备  ").append(inputs.length()).append(" 个\n");
                for (int i = 0; i < inputs.length() && i < 10; i++) {
                    org.json.JSONObject in = inputs.optJSONObject(i);
                    if (in != null) sb.append("• ").append(in.optString("name")).append('\n');
                }
            }
            org.json.JSONObject debug = o.optJSONObject("debug");
            if (debug != null) {
                org.json.JSONArray dm = debug.optJSONArray("dmesg");
                if (dm != null) sb.append("\ndmesg 相关行  ").append(dm.length()).append(" 条（见下方 JSON）\n");
            }
        } catch (Throwable t) {
            sb.append("摘要生成失败: ").append(t).append('\n');
        }
        return sb.toString();
    }

    public void ensureNotifPermAndShowPairNotif() {
        if (Build.VERSION.SDK_INT >= 33
                && checkSelfPermission("android.permission.POST_NOTIFICATIONS") != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{"android.permission.POST_NOTIFICATIONS"}, 3902);
        }
        AdbBootstrap.showPairingNotification(this, null);
    }

}
