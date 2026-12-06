package com.midex.app.ui.home

import android.os.Build
import android.widget.Toast
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.midex.app.BridgeClient
import com.midex.app.BuildConfig
import com.midex.app.LocalMidexDarkTheme
import com.midex.app.MainActivity
import com.midex.app.MidexStatusTag
import com.midex.app.R
import com.midex.app.diagnostics.AppHealthChecks
import com.midex.app.ui.ConsoleSnapshot
import com.midex.app.ui.components.ActionRow
import com.midex.app.ui.components.InfoRow
import com.midex.app.ui.formatRate
import com.midex.app.update.UpdateUiState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import top.yukonga.miuix.kmp.basic.*
import top.yukonga.miuix.kmp.theme.MiuixTheme
import top.yukonga.miuix.kmp.utils.PressFeedbackType
import java.util.Locale

@Composable
internal fun HomeTab(
    activity: MainActivity,
    state: ConsoleSnapshot,
    wide: Boolean,
    rootMode: Boolean,
    updateState: UpdateUiState,
    health: AppHealthChecks.HealthSnapshot,
    onFixHardKeyboardIme: () -> Unit,
    activate: () -> Unit,
    openDriver: () -> Unit,
    openUpdate: () -> Unit,
) {
    val status = state.status
    val scope = rememberCoroutineScope()
    val launchDesktopAsync: () -> Unit = {
        scope.launch {
            withContext(Dispatchers.IO) { BridgeClient.relaunchLauncher() }
        }
    }

    Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
        HomeStatusCard(
            status = status,
            runtime = state.runtime,
            lastRpcUs = state.lastRpcUs,
            rootMode = rootMode,
            onActivate = activate,
            onOpenDesktop = launchDesktopAsync,
        )
        if (health.hasAnyWarning) {
            Card {
                if (health.legacyPackages.isNotEmpty()) {
                    val pkg = health.legacyPackages.first()
                    ActionRow(
                        icon = R.drawable.ic_shield,
                        title = "检测到旧版残留包",
                        summary = "已安装 ${health.legacyPackages.joinToString()}，新旧共存可能导致 LSPosed Hook 冲突，点击前往卸载",
                        accent = true,
                        onClick = { AppHealthChecks.openPackageSettings(activity, pkg) },
                    )
                }
                if (health.showImeWithHardKeyboard) {
                    ActionRow(
                        icon = R.drawable.ic_keyboard,
                        title = "实体键盘外屏输入兼容提醒",
                        summary = "系统开启了「连接实体键盘时显示屏幕键盘」，HyperOS 上可能导致外屏无法打字，点击一键关闭",
                        accent = true,
                        onClick = onFixHardKeyboardIme,
                    )
                }
            }
        }
        when (updateState) {
            is UpdateUiState.UpdateAvailable -> {
                Card {
                    ActionRow(
                        icon = R.drawable.ic_bell,
                        title = "发现新版本 ${updateState.release.tagName}",
                        summary = "点击查看更新日志并安全校验下载",
                        accent = true,
                        onClick = openUpdate,
                    )
                }
            }
            is UpdateUiState.ReadyToInstall -> {
                Card {
                    ActionRow(
                        icon = R.drawable.ic_check_circle,
                        title = "新版本 ${updateState.release.tagName} 已就绪",
                        summary = "已通过 SHA-256 校验，点击立即安装",
                        accent = true,
                        onClick = openUpdate,
                    )
                }
            }
            is UpdateUiState.Downloading -> {
                val pct = if (updateState.totalBytes > 0) {
                    "${(updateState.downloadedBytes * 100 / updateState.totalBytes).coerceIn(0, 100)}%"
                } else "下载中"
                Card {
                    ActionRow(
                        icon = R.drawable.ic_refresh,
                        title = "正在下载 ${updateState.release.tagName} ($pct)",
                        summary = "点击查看下载进度或取消",
                        accent = true,
                        onClick = openUpdate,
                    )
                }
            }
            else -> Unit
        }
        val device: @Composable () -> Unit = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                SmallTitle("本机")
                Card {
                    InfoRow(R.drawable.ic_layers, "管理器版本", "v${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})")
                    InfoRow(R.drawable.ic_chip, "内核版本", System.getProperty("os.version") ?: "未知")
                    InfoRow(R.drawable.ic_smartphone, "设备型号", "${Build.MANUFACTURER} ${Build.MODEL}")
                    InfoRow(
                        R.drawable.ic_shield,
                        "运行模式",
                        if (state.runtime.valid) {
                            val modeName = BridgeClient.hostModeLabel(state.runtime.hostModeName)
                            if (state.lastRpcUs > 0L) {
                                "$modeName · IPC ${String.format(Locale.US, "%.2f", state.lastRpcUs / 1000.0)} ms"
                            } else {
                                modeName
                            }
                        } else {
                            "服务未运行"
                        },
                    )
                    InfoRow(R.drawable.ic_gauge, "内屏刷新率", state.internalRefresh)
                }
            }
        }
        val desktop: @Composable () -> Unit = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                SmallTitle("扩展桌面")
                Card {
                    InfoRow(
                        R.drawable.ic_monitor,
                        "外接显示器",
                        when {
                            !status.connected -> "激活服务后自动检测"
                            status.extId < 0 -> "未连接"
                            !status.physicalModeConfirmed -> "等待确认外屏输出"
                            else -> "${status.physW} × ${status.physH} · ${formatRate(status.physFps)} Hz"
                        },
                    )
                    if (status.vdId > 0) {
                        InfoRow(
                            R.drawable.ic_gauge,
                            "桌面同步",
                            "${formatRate(status.virtFps)} Hz · ${status.virtDpi} dpi",
                        )
                    }
                    InfoRow(
                        R.drawable.ic_keyboard,
                        "输入设备",
                        when {
                            !status.connected -> "等待服务连接"
                            status.extId < 0 -> "连接外屏后自动接管键鼠"
                            else -> "${status.extInputCnt.coerceAtLeast(0)} 个设备 · ${if (status.inputToExt == 1) "控制扩展屏" else "控制主屏"}"
                        },
                    )
                }
                Card {
                    ActionRow(
                        icon = R.drawable.ic_window,
                        title = "打开扩展桌面",
                        summary = "在外接显示器上打开启动器",
                        enabled = status.connected && status.vdId > 0,
                        accent = status.connected && status.vdId > 0,
                        onClick = launchDesktopAsync,
                    )
                    ActionRow(R.drawable.ic_touchpad, "触摸板", "使用本机控制扩展屏 · 支持三指手势", onClick = activity::openTouchpad)
                    ActionRow(
                        icon = R.drawable.ic_power,
                        title = if (status.internalScreenOff) "点亮手机屏幕" else "熄屏投屏",
                        summary = if (status.internalScreenOff) {
                            "手机屏与触控已关闭 · 外屏桌面保持常亮"
                        } else {
                            "关闭手机屏幕与触控，外屏继续运行（按电源键、外屏快捷面板或拔线可恢复）"
                        },
                        enabled = status.connected && status.extId > 0,
                        onClick = {
                            scope.launch {
                                val next = withContext(Dispatchers.IO) { BridgeClient.toggleInternalScreenOff() }
                                if (next < 0) {
                                    Toast.makeText(
                                        activity,
                                        "熄屏投屏不可用，请重新激活新版后台服务",
                                        Toast.LENGTH_SHORT,
                                    ).show()
                                }
                            }
                        },
                    )
                    ActionRow(R.drawable.ic_chip, "驱动信息", "显示、GPU、面板与 Type-C 硬件采集", onClick = openDriver)
                }
            }
        }
        if (wide) {
            Row(horizontalArrangement = Arrangement.spacedBy(20.dp)) {
                Box(Modifier.weight(1f)) { device() }
                Box(Modifier.weight(1f)) { desktop() }
            }
        } else {
            desktop()
            device()
        }
    }
}

@Composable
private fun HomeStatusCard(
    status: BridgeClient.Status,
    runtime: BridgeClient.RuntimeInfo,
    lastRpcUs: Long,
    rootMode: Boolean,
    onActivate: () -> Unit,
    onOpenDesktop: () -> Unit,
) {
    val colors = MiuixTheme.colorScheme
    val isDark = LocalMidexDarkTheme.current
    val isDynamic = MiuixTheme.isDynamicColor

    val desktopActive = status.connected && status.vdId > 0 && status.mirrorMode != 1
    val cardColor = when {
        desktopActive -> when {
            isDynamic -> colors.secondaryContainer
            isDark -> Color(0xFF173122)
            else -> Color(0xFFE3F8E9)
        }
        status.connected -> when {
            isDynamic -> colors.primaryContainer
            isDark -> Color(0xFF17273E)
            else -> Color(0xFFE6F1FF)
        }
        else -> colors.surfaceContainer
    }
    val watermarkTint = when {
        desktopActive -> if (isDynamic) colors.primary.copy(alpha = 0.24f) else Color(0xFF34C759).copy(alpha = if (isDark) 0.24f else 0.28f)
        status.connected -> colors.primary.copy(alpha = if (isDark) 0.24f else 0.20f)
        else -> colors.onSurface.copy(alpha = 0.055f)
    }
    val watermarkIcon = when {
        desktopActive -> R.drawable.ic_check_circle
        status.connected -> R.drawable.ic_display
        else -> R.drawable.ic_zap
    }
    val modeBadge = when {
        !status.connected -> null
        runtime.valid && runtime.hostModeName == "root" -> "ROOT"
        runtime.valid && runtime.hostModeName == "system_server" -> "LSPOSED"
        runtime.valid && runtime.hostModeName == "shell" -> "ADB"
        else -> BridgeClient.hostModeLabel(status.hostMode)
    }
    val badgeBg = when {
        isDynamic -> colors.tertiaryContainer
        desktopActive -> if (isDark) Color(0xFF275035) else Color(0xFFBFE9CA)
        else -> if (isDark) Color(0xFF233E66) else Color(0xFFC9E1FF)
    }
    val badgeFg = when {
        isDynamic -> colors.onTertiaryContainer
        desktopActive -> if (isDark) Color(0xFFC4F1D0) else Color(0xFF144726)
        else -> if (isDark) Color(0xFFC8E2FF) else Color(0xFF123A70)
    }
    val title = when {
        !status.connected -> "未激活"
        status.mirrorMode == 1 -> "镜像模式"
        status.vdId > 0 -> "扩展桌面已连接"
        else -> "服务已就绪"
    }
    val subtitle = when {
        !status.connected -> if (rootMode) "点击使用 Root 一键激活后台服务" else "点击选择 Root、Shizuku、无线调试或电脑 ADB 激活"
        status.extId < 0 -> "已启动后台 · 等待连接外接显示器"
        status.physicalModeConfirmed -> {
            val base = "${status.physW} × ${status.physH} · ${formatRate(status.physFps)} Hz"
            if (lastRpcUs > 0L) "$base · ${String.format(Locale.US, "%.2f", lastRpcUs / 1000.0)} ms" else base
        }
        else -> BridgeClient.hostModeLabel(status.hostMode)
    }

    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.defaultColors(color = cardColor),
        onClick = when {
            !status.connected -> onActivate
            status.vdId > 0 -> onOpenDesktop
            else -> null
        },
        showIndication = !status.connected || status.vdId > 0,
        pressFeedbackType = PressFeedbackType.Tilt,
    ) {
        Box(modifier = Modifier.fillMaxWidth().defaultMinSize(minHeight = 98.dp)) {
            Box(
                modifier = Modifier
                    .matchParentSize()
                    .offset(x = if (status.connected) 22.dp else 18.dp, y = if (status.connected) 26.dp else 28.dp),
                contentAlignment = Alignment.BottomEnd,
            ) {
                Icon(
                    painter = painterResource(watermarkIcon),
                    contentDescription = null,
                    modifier = Modifier.size(if (status.connected) 96.dp else 82.dp),
                    tint = watermarkTint,
                )
            }
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 18.dp, vertical = 18.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Text(
                            text = title,
                            fontSize = 21.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = colors.onSurface,
                        )
                        if (modeBadge != null) {
                            MidexStatusTag(
                                label = modeBadge,
                                backgroundColor = badgeBg,
                                contentColor = badgeFg,
                            )
                        }
                    }
                    Text(
                        text = subtitle,
                        fontSize = 13.5.sp,
                        color = colors.onSurfaceVariantSummary,
                    )
                }
                if (!status.connected) {
                    TextButton(
                        text = "激活",
                        colors = ButtonDefaults.textButtonColorsPrimary(),
                        insideMargin = PaddingValues(horizontal = 16.dp, vertical = 9.dp),
                        onClick = onActivate,
                    )
                }
            }
        }
    }
}
