package com.midex.app.ui.settings

import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.runtime.*
import androidx.compose.ui.res.stringResource
import com.midex.app.AppColorMode
import com.midex.app.BridgeClient
import com.midex.app.BuildConfig
import com.midex.app.MainActivity
import com.midex.app.PREF_EXTERNAL_HUD
import com.midex.app.R
import com.midex.app.WindowRefreshRate
import com.midex.app.consolePrefs
import com.midex.app.diagnostics.AppHealthChecks
import com.midex.app.ui.PermissionSnapshot
import com.midex.app.ui.components.ActionRow
import com.midex.app.ui.components.InfoRow
import com.midex.app.ui.components.RowIcon
import com.midex.app.update.AppUpdateLogic
import com.midex.app.update.AppUpdateManager
import com.midex.app.update.UpdateUiState
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.SmallTitle
import top.yukonga.miuix.kmp.preference.SwitchPreference
import top.yukonga.miuix.kmp.preference.WindowDropdownPreference

internal fun LazyListScope.settingsTab(
    activity: MainActivity,
    hasRoot: Boolean,
    rootMode: Boolean,
    runtime: BridgeClient.RuntimeInfo,
    permissions: PermissionSnapshot,
    health: AppHealthChecks.HealthSnapshot,
    onFixHardKeyboardIme: () -> Unit,
    checkingAccess: Boolean,
    checkAccess: () -> Unit,
    activate: () -> Unit,
    activateAdb: () -> Unit,
    openAutostart: () -> Unit,
    setRootMode: (Boolean) -> Unit,
    glass: Boolean,
    setGlass: (Boolean) -> Unit,
    colorMode: AppColorMode,
    onColorModeChange: (AppColorMode) -> Unit,
    updateState: UpdateUiState,
    onCheckUpdate: () -> Unit,
    openDriver: () -> Unit,
    openLogs: () -> Unit,
) {
    item(key = "settings_mode_title") { SmallTitle("运行模式") }
    item(key = "settings_mode_card") {
        Card {
            if (hasRoot) {
                SwitchPreference(
                    checked = rootMode,
                    onCheckedChange = setRootMode,
                    title = "Root 模式",
                    summary = "Root 激活、开机常驻和内置扩展",
                    startAction = { RowIcon(R.drawable.ic_shield, accent = rootMode) },
                )
            }
            if (runtime.valid) {
                InfoRow(R.drawable.ic_info, "当前服务", BridgeClient.hostModeLabel(runtime.hostModeName))
            }
            ActionRow(
                icon = R.drawable.ic_zap,
                title = if (hasRoot) "Root 一键激活" else "Root 设备激活引导",
                summary = if (hasRoot) "使用 Root 权限直接拉起后台" else "查看 KernelSU / Magisk 授权步骤并激活",
                onClick = activate,
            )
            ActionRow(R.drawable.ic_terminal, "Shizuku / ADB 激活", "Shizuku、无线调试或电脑 ADB", onClick = activateAdb)
            if (rootMode) {
                ActionRow(R.drawable.ic_plug, "外屏即插即用", "安装或关闭内置开机模块", onClick = openAutostart)
            }
            InfoRow(R.drawable.ic_sliders, "控制中心快捷磁贴", "可在系统下拉控制中心添加「Midex 桌面」「Midex 触摸板」「熄屏投屏」")
            if (health.legacyPackages.isNotEmpty()) {
                val pkg = health.legacyPackages.first()
                ActionRow(
                    icon = R.drawable.ic_shield,
                    title = "卸载旧版残留包",
                    summary = "检测到 ${health.legacyPackages.joinToString()}，点击前往应用信息卸载",
                    accent = true,
                    onClick = { AppHealthChecks.openPackageSettings(activity, pkg) },
                )
            }
            if (health.showImeWithHardKeyboard) {
                ActionRow(
                    icon = R.drawable.ic_keyboard,
                    title = "关闭实体键盘屏幕键盘",
                    summary = "修复 HyperOS 外接实体键盘时字母无法输入的问题",
                    accent = true,
                    onClick = onFixHardKeyboardIme,
                )
            }
        }
    }

    item(key = "settings_appearance_title") { SmallTitle("界面与交互") }
    item(key = "settings_appearance_card") {
        val prefs = remember { consolePrefs(activity) }
        var highRefresh by remember { mutableStateOf(WindowRefreshRate.isEnabled(activity)) }
        var externalHud by remember { mutableStateOf(prefs.getBoolean(PREF_EXTERNAL_HUD, false)) }
        var naturalScroll by remember { mutableStateOf(prefs.getBoolean("touchpadNaturalScroll", true)) }
        var touchpadHaptics by remember { mutableStateOf(prefs.getBoolean("touchpadHaptics", true)) }
        val modeEntries = remember { AppColorMode.entries }
        val modeLabels = remember { modeEntries.map { it.label } }
        Card {
            SwitchPreference(
                checked = glass,
                onCheckedChange = setGlass,
                title = "液态玻璃质感",
                summary = "顶部渐进模糊、悬浮玻璃底栏与交互高光",
                startAction = { RowIcon(R.drawable.ic_layers, accent = glass) },
            )
            WindowDropdownPreference(
                title = "颜色模式",
                summary = "浅色、深色与莫奈动态取色",
                items = modeLabels,
                selectedIndex = modeEntries.indexOf(colorMode).coerceAtLeast(0),
                startAction = { RowIcon(R.drawable.ic_palette) },
                onSelectedIndexChange = { index ->
                    modeEntries.getOrNull(index)?.let(onColorModeChange)
                },
            )
            SwitchPreference(
                checked = highRefresh,
                title = "内屏高刷新率",
                summary = "为控制台和触摸板请求屏幕最高刷新率，系统策略仍可能限制",
                startAction = { RowIcon(R.drawable.ic_gauge) },
                onCheckedChange = { highRefresh = it; activity.setHighRefresh(it) },
            )
            SwitchPreference(
                checked = externalHud,
                title = "外接屏性能角标",
                summary = "在外接桌面右上角显示当前分辨率、刷新率与 IPC 耗时（默认关闭）",
                startAction = { RowIcon(R.drawable.ic_monitor) },
                onCheckedChange = { enabled ->
                    externalHud = enabled
                    prefs.edit().putBoolean(PREF_EXTERNAL_HUD, enabled).apply()
                },
            )
            SwitchPreference(
                checked = naturalScroll,
                title = "触摸板自然滚动",
                summary = "双指或右边缘滑动方向与页面移动一致",
                startAction = { RowIcon(R.drawable.ic_touchpad) },
                onCheckedChange = { enabled ->
                    naturalScroll = enabled
                    prefs.edit().putBoolean("touchpadNaturalScroll", enabled).apply()
                },
            )
            SwitchPreference(
                checked = touchpadHaptics,
                title = "触摸板触感反馈",
                summary = "轻点、拖拽锁定与三指手势触发震动",
                startAction = { RowIcon(R.drawable.ic_sliders) },
                onCheckedChange = { enabled ->
                    touchpadHaptics = enabled
                    prefs.edit().putBoolean("touchpadHaptics", enabled).apply()
                },
            )
        }
    }

    item(key = "settings_perm_title") { SmallTitle("权限") }
    item(key = "settings_perm_card") {
        Card {
            ActionRow(
                icon = R.drawable.ic_window,
                title = "悬浮窗",
                summary = if (permissions.overlayGranted) "已授权" else "用于光标与浮动控制条",
            ) {
                activity.startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:${activity.packageName}")))
            }
            ActionRow(
                icon = R.drawable.ic_bell,
                title = "通知",
                summary = if (permissions.notifGranted) "已授权" else "用于快捷控制与无线配对",
            ) {
                activity.startActivity(Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, activity.packageName))
            }
            ActionRow(
                icon = R.drawable.ic_touchpad,
                title = "辅助手势",
                summary = if (permissions.a11yRunning) "已开启" else "可选",
            ) {
                activity.startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
            }
            if (!hasRoot) {
                ActionRow(
                    icon = R.drawable.ic_shield,
                    title = if (checkingAccess) "正在检查权限" else "检查设备权限",
                    enabled = !checkingAccess,
                    onClick = checkAccess,
                )
            }
        }
    }

    item(key = "settings_update_title") { SmallTitle("应用更新") }
    item(key = "settings_update_card") {
        var autoCheck by remember { mutableStateOf(AppUpdateManager.isAutoCheckEnabled(activity)) }
        var downloadRoute by remember { mutableStateOf(AppUpdateManager.getDownloadRoute(activity)) }
        val routeEntries = remember { AppUpdateLogic.DownloadRoute.entries }
        val routeLabels = remember { routeEntries.map { it.label } }
        val updateSummary = when (updateState) {
            is UpdateUiState.Checking -> "正在检查新版本…"
            is UpdateUiState.UpdateAvailable -> "发现新版本 ${updateState.release.tagName}，点击查看"
            is UpdateUiState.Downloading -> "正在下载 ${updateState.release.tagName}…"
            is UpdateUiState.Verifying -> "正在校验安装包…"
            is UpdateUiState.ReadyToInstall -> "${updateState.release.tagName} 已校验就绪，点击安装"
            is UpdateUiState.UpToDate -> "当前已是最新（v${updateState.currentVersion}）"
            is UpdateUiState.Error -> "上次检查失败，点击重试"
            UpdateUiState.Idle -> "当前版本 v${BuildConfig.VERSION_NAME} · GitHub Releases"
        }
        Card {
            SwitchPreference(
                checked = autoCheck,
                onCheckedChange = { enabled ->
                    autoCheck = enabled
                    AppUpdateManager.setAutoCheckEnabled(activity, enabled)
                },
                title = "启动时静默检查更新",
                summary = "每 6 小时最多静默查询一次 GitHub Releases",
                startAction = { RowIcon(R.drawable.ic_bell) },
            )
            WindowDropdownPreference(
                title = "更新下载线路",
                summary = downloadRoute.summary,
                items = routeLabels,
                selectedIndex = routeEntries.indexOf(downloadRoute).coerceAtLeast(0),
                startAction = { RowIcon(R.drawable.ic_share) },
                onSelectedIndexChange = { index ->
                    routeEntries.getOrNull(index)?.let { chosen ->
                        downloadRoute = chosen
                        AppUpdateManager.setDownloadRoute(activity, chosen)
                    }
                },
            )
            ActionRow(
                icon = R.drawable.ic_refresh,
                title = "检查更新",
                summary = updateSummary,
                onClick = onCheckUpdate,
            )
        }
    }

    item(key = "settings_about_title") { SmallTitle("关于") }
    item(key = "settings_about_card") {
        Card {
            ActionRow(R.drawable.ic_terminal, "运行日志与诊断", "查看应用与守护进程日志，支持脱敏复制与分享", onClick = openLogs)
            ActionRow(R.drawable.ic_chip, "驱动信息", "采集并导出本机显示与外设硬件信息", onClick = openDriver)
            InfoRow(R.drawable.ic_info, stringResource(R.string.app_name), "v${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})")
        }
    }
}
