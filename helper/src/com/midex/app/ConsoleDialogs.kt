package com.midex.app

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.widget.Toast
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import top.yukonga.miuix.kmp.basic.*
import top.yukonga.miuix.kmp.blur.layerBackdrop
import top.yukonga.miuix.kmp.blur.rememberLayerBackdrop
import top.yukonga.miuix.kmp.glass.GlassIconButton
import top.yukonga.miuix.kmp.glass.GlassTopAppBar
import top.yukonga.miuix.kmp.preference.ArrowPreference
import top.yukonga.miuix.kmp.theme.MiuixTheme
import top.yukonga.miuix.kmp.utils.overScrollVertical
import top.yukonga.miuix.kmp.utils.scrollEndHaptic
import top.yukonga.miuix.kmp.window.WindowDialog

private enum class RootGuideStage {
    GUIDE,
    RUNNING,
    SUCCESS,
    LSPOSED,
    FAILED,
}

private data class RootManagerApp(val label: String, val packageName: String)

private val KNOWN_ROOT_MANAGERS = listOf(
    "me.weishu.kernelsu",
    "com.rifsxd.ksunext",
    "com.sukisu.ultra",
    "me.bmax.apatch",
    "com.topjohnwu.magisk",
    "me.weishu.kernelsu.debug",
)

private fun findInstalledRootManager(context: Context): RootManagerApp? {
    val pm = context.packageManager
    for (pkg in KNOWN_ROOT_MANAGERS) {
        try {
            if (pm.getLaunchIntentForPackage(pkg) != null) {
                val info = pm.getApplicationInfo(pkg, 0)
                val label = pm.getApplicationLabel(info).toString().takeIf { it.isNotBlank() } ?: pkg
                return RootManagerApp(label, pkg)
            }
        } catch (_: Throwable) {
        }
    }
    return null
}

private fun launchRootManager(activity: MainActivity, manager: RootManagerApp) {
    val intent = activity.packageManager.getLaunchIntentForPackage(manager.packageName)
    if (intent != null) {
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        try {
            activity.startActivity(intent)
        } catch (_: Throwable) {
            Toast.makeText(activity, "无法打开 ${manager.label}", Toast.LENGTH_SHORT).show()
        }
    } else {
        Toast.makeText(activity, "未找到 ${manager.label}", Toast.LENGTH_SHORT).show()
    }
}

@Composable
private fun RootGuideStepRow(step: String, title: String, detail: String) {
    val colors = MiuixTheme.colorScheme
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalAlignment = Alignment.Top,
    ) {
        Box(
            modifier = Modifier
                .padding(top = 2.dp)
                .size(22.dp)
                .clip(CircleShape)
                .background(colors.primaryContainer),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text = step,
                fontSize = 12.sp,
                fontWeight = FontWeight.SemiBold,
                color = colors.onPrimaryContainer,
            )
        }
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Text(
                text = title,
                fontSize = 14.sp,
                fontWeight = FontWeight.Medium,
                color = colors.onSurface,
            )
            Text(
                text = detail,
                fontSize = 12.5.sp,
                lineHeight = 18.sp,
                color = colors.onSurfaceVariantSummary,
            )
        }
    }
}

@Composable
internal fun RootActivationDialog(
    activity: MainActivity,
    show: Boolean,
    onDismiss: () -> Unit,
    onRootVerified: () -> Unit,
    onOpenAutostart: () -> Unit,
    onSwitchToAdb: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    var stage by remember(show) { mutableStateOf(RootGuideStage.GUIDE) }
    var message by remember(show) { mutableStateOf("") }
    var permissionMissing by remember(show) { mutableStateOf(false) }
    var manager by remember(show) { mutableStateOf<RootManagerApp?>(null) }

    val startRootActivation: () -> Unit = {
        stage = RootGuideStage.RUNNING
        permissionMissing = false
        message = "正在检查当前运行状态…"
        scope.launch {
            val ri = withContext(Dispatchers.IO) { BridgeClient.getRuntimeInfo() }
            if (ri.valid && "system_server" == ri.hostModeName) {
                stage = RootGuideStage.LSPOSED
                message = "当前已由 LSPosed 系统框架模式接管，无需再启动 Root 守护进程。\n\n如需改用 Root 模式，请先在 LSPosed 管理器中停用 Midex 模块并重启。"
                return@launch
            }
            message = "正在请求 Root 权限…\n如使用 Magisk，请在系统弹窗中点击允许；KernelSU / APatch 需先在超级用户列表中开启授权。"
            RootBootstrap.activateAsync(activity, object : RootBootstrap.Listener {
                override fun onStep(stepMessage: String) {
                    message = stepMessage
                }

                override fun onResult(success: Boolean, resultMessage: String) {
                    if (success) {
                        onRootVerified()
                        stage = RootGuideStage.SUCCESS
                        message = resultMessage
                    } else {
                        permissionMissing = !RootBootstrap.hasVerifiedRoot()
                        stage = RootGuideStage.FAILED
                        message = resultMessage
                    }
                }
            })
        }
    }

    LaunchedEffect(show) {
        if (!show) return@LaunchedEffect
        manager = withContext(Dispatchers.IO) { findInstalledRootManager(activity) }
        val ri = withContext(Dispatchers.IO) { BridgeClient.getRuntimeInfo() }
        if (ri.valid && "system_server" == ri.hostModeName) {
            stage = RootGuideStage.LSPOSED
            message = "当前已由 LSPosed 系统框架模式接管，无需再启动 Root 守护进程。\n\n如需改用 Root 模式，请先在 LSPosed 管理器中停用 Midex 模块并重启。"
        } else if (RootBootstrap.hasVerifiedRoot()) {
            startRootActivation()
        } else {
            stage = RootGuideStage.GUIDE
            message = ""
        }
    }

    val colors = MiuixTheme.colorScheme
    val isDark = LocalMidexDarkTheme.current
    val dialogTitle = when (stage) {
        RootGuideStage.GUIDE -> "Root 设备激活引导"
        RootGuideStage.RUNNING -> "正在激活 Root 服务"
        RootGuideStage.SUCCESS -> "Root 激活成功"
        RootGuideStage.LSPOSED -> "Root 激活"
        RootGuideStage.FAILED -> if (permissionMissing) "尚未获得 Root 授权" else "Root 激活失败"
    }
    val dialogSummary = when (stage) {
        RootGuideStage.GUIDE -> "按步骤完成授权并启动 Root 后台，免连电脑。"
        RootGuideStage.FAILED -> if (permissionMissing) {
            "请先在 ${manager?.label ?: "KernelSU / Magisk / APatch"} 中为 Midex 开启超级用户权限后重试。"
        } else null
        else -> null
    }

    WindowDialog(
        show = show,
        title = dialogTitle,
        summary = dialogSummary,
        onDismissRequest = { if (stage != RootGuideStage.RUNNING) onDismiss() },
    ) {
        val scroll = key(stage) { rememberScrollState() }
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            when (stage) {
                RootGuideStage.GUIDE -> {
                    val managerLabel = manager?.label ?: "KernelSU / Magisk / APatch"
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(max = 380.dp)
                            .verticalScroll(scroll)
                            .clip(RoundedCornerShape(16.dp))
                            .background(colors.surfaceContainerHigh)
                            .padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        RootGuideStepRow(
                            step = "1",
                            title = "在 $managerLabel 中授予权限",
                            detail = "打开 $managerLabel → 超级用户，找到 Midex（${activity.packageName}）并开启 Root 授权。",
                        )
                        RootGuideStepRow(
                            step = "2",
                            title = "一键激活后台服务",
                            detail = "授权完成后返回本页，点击下方按钮自动拉起 Root 守护进程并完成握手。",
                        )
                        RootGuideStepRow(
                            step = "3",
                            title = "开启外屏即插即用与扩展（可选）",
                            detail = "激活后可在设置中安装即插即用开机模块；如需直角窗口与内屏高刷解锁，再在 LSPosed 中启用 Midex。",
                        )
                    }
                    manager?.let { detected ->
                        TextButton(
                            text = "打开 ${detected.label} 授权",
                            modifier = Modifier.fillMaxWidth(),
                            onClick = { launchRootManager(activity, detected) },
                        )
                    }
                    TextButton(
                        text = "已授权，开始 Root 激活",
                        colors = ButtonDefaults.textButtonColorsPrimary(),
                        modifier = Modifier.fillMaxWidth(),
                        onClick = startRootActivation,
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        TextButton(
                            text = "改用 ADB 激活",
                            modifier = Modifier.weight(1f),
                            onClick = onSwitchToAdb,
                        )
                        TextButton(
                            text = "关闭",
                            modifier = Modifier.weight(1f),
                            onClick = onDismiss,
                        )
                    }
                }

                RootGuideStage.RUNNING -> {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(max = 300.dp)
                            .verticalScroll(scroll)
                            .clip(RoundedCornerShape(14.dp))
                            .background(colors.surfaceContainerHigh)
                            .padding(14.dp),
                    ) {
                        Text(
                            text = message,
                            fontSize = 14.sp,
                            lineHeight = 20.sp,
                            color = colors.onSurface,
                        )
                    }
                }

                RootGuideStage.SUCCESS -> {
                    val bannerBg = if (isDark) Color(0xFF1A3825) else Color(0xFFDFFAE4)
                    val bannerAccent = if (isDark) Color(0xFF6EE79A) else Color(0xFF1B7A3D)
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(14.dp))
                            .background(bannerBg)
                            .padding(14.dp),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        verticalAlignment = Alignment.Top,
                    ) {
                        Icon(
                            painter = painterResource(R.drawable.ic_check_circle),
                            contentDescription = null,
                            tint = bannerAccent,
                            modifier = Modifier.padding(top = 1.dp).size(22.dp),
                        )
                        Text(
                            text = message,
                            fontSize = 13.5.sp,
                            lineHeight = 19.sp,
                            color = colors.onSurface,
                            modifier = Modifier.weight(1f),
                        )
                    }
                    Text(
                        text = "推荐继续开启「外屏即插即用」模块：插线自动打开外屏桌面，拔线自动释放后台。",
                        fontSize = 12.5.sp,
                        lineHeight = 18.sp,
                        color = colors.onSurfaceVariantSummary,
                        modifier = Modifier.padding(horizontal = 4.dp),
                    )
                    TextButton(
                        text = "配置外屏即插即用",
                        modifier = Modifier.fillMaxWidth(),
                        onClick = onOpenAutostart,
                    )
                    TextButton(
                        text = "完成",
                        colors = ButtonDefaults.textButtonColorsPrimary(),
                        modifier = Modifier.fillMaxWidth(),
                        onClick = onDismiss,
                    )
                }

                RootGuideStage.LSPOSED -> {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(14.dp))
                            .background(colors.surfaceContainerHigh)
                            .padding(14.dp),
                    ) {
                        Text(
                            text = message,
                            fontSize = 14.sp,
                            lineHeight = 20.sp,
                            color = colors.onSurface,
                        )
                    }
                    TextButton(
                        text = "知道了",
                        colors = ButtonDefaults.textButtonColorsPrimary(),
                        modifier = Modifier.fillMaxWidth(),
                        onClick = onDismiss,
                    )
                }

                RootGuideStage.FAILED -> {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(max = 260.dp)
                            .verticalScroll(scroll)
                            .clip(RoundedCornerShape(14.dp))
                            .background(colors.surfaceContainerHigh)
                            .padding(14.dp),
                    ) {
                        SelectionContainer {
                            Text(
                                text = message,
                                fontSize = 12.sp,
                                lineHeight = 17.sp,
                                fontFamily = FontFamily.Monospace,
                                color = colors.onSurface,
                            )
                        }
                    }
                    if (permissionMissing) {
                        manager?.let { detected ->
                            TextButton(
                                text = "打开 ${detected.label} 授权",
                                modifier = Modifier.fillMaxWidth(),
                                onClick = { launchRootManager(activity, detected) },
                            )
                        }
                    }
                    TextButton(
                        text = "重试 Root 激活",
                        colors = ButtonDefaults.textButtonColorsPrimary(),
                        modifier = Modifier.fillMaxWidth(),
                        onClick = startRootActivation,
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        if (permissionMissing) {
                            TextButton(
                                text = "改用 ADB 激活",
                                modifier = Modifier.weight(1f),
                                onClick = onSwitchToAdb,
                            )
                        } else {
                            TextButton(
                                text = "复制日志",
                                modifier = Modifier.weight(1f),
                                onClick = {
                                    val cm = activity.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                                    cm?.setPrimaryClip(ClipData.newPlainText("midex_root_log", message))
                                    Toast.makeText(activity, "已复制错误日志", Toast.LENGTH_SHORT).show()
                                },
                            )
                        }
                        TextButton(
                            text = "关闭",
                            modifier = Modifier.weight(1f),
                            onClick = onDismiss,
                        )
                    }
                }
            }
        }
    }
}

@Composable
internal fun AutostartDialog(
    activity: MainActivity,
    show: Boolean,
    onDismiss: () -> Unit,
) {
    var loading by remember(show) { mutableStateOf(true) }
    var busy by remember(show) { mutableStateOf(false) }
    var enabled by remember(show) { mutableStateOf(false) }
    var status by remember(show) { mutableStateOf("") }

    LaunchedEffect(show) {
        if (!show) return@LaunchedEffect
        loading = true
        busy = false
        status = ""
        enabled = withContext(Dispatchers.IO) { RootBootstrap.isAutostartEnabled() }
        loading = false
    }

    val colors = MiuixTheme.colorScheme
    WindowDialog(
        show = show,
        title = "外屏即插即用",
        onDismissRequest = { if (!busy) onDismiss() },
    ) {
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            val description = when {
                loading -> "正在读取内置开机模块状态…"
                busy -> status.ifEmpty { "正在处理模块配置…" }
                enabled -> "即插即用模块已开启。开机加载轻量插拔监听，无需保留控制台后台。拔线后释放桌面并停止前台服务和轮询；接屏后自动打开桌面。\n\n关闭仅取消下次开机自启动，当前桌面继续运行。"
                else -> "安装 Root 即插即用模块，开机自动监听外屏连接，无需保留控制台后台。未接屏时不轮询、不持有唤醒锁；接屏后自动启动桌面。需要 KernelSU 或 Magisk 模块支持。"
            }
            Text(
                text = description,
                fontSize = 14.sp,
                color = colors.onSurfaceVariantSummary,
                modifier = Modifier.padding(horizontal = 4.dp),
            )
            if (!loading && !busy) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    TextButton(
                        text = "取消",
                        modifier = Modifier.weight(1f),
                        onClick = onDismiss,
                    )
                    TextButton(
                        text = if (enabled) "关闭自启" else "开启自启",
                        colors = ButtonDefaults.textButtonColorsPrimary(),
                        modifier = Modifier.weight(1f),
                        onClick = {
                            busy = true
                            status = if (enabled) "正在关闭开机模块…" else "正在安装并启动开机模块…"
                            RootBootstrap.setAutostartAsync(activity, !enabled, object : RootBootstrap.Listener {
                                override fun onStep(stepMessage: String) {
                                    if (stepMessage.isNotEmpty()) status = stepMessage
                                }

                                override fun onResult(success: Boolean, resultMessage: String) {
                                    busy = false
                                    Toast.makeText(activity, resultMessage, Toast.LENGTH_LONG).show()
                                    onDismiss()
                                }
                            })
                        },
                    )
                }
            }
        }
    }
}

@Immutable
private data class ParsedDriverReport(
    val summary: String,
    val rawLines: List<String>,
)

@Composable
internal fun DriverScreen(
    activity: MainActivity,
    rootMode: Boolean,
    wide: Boolean,
    glass: Boolean,
    driverJson: String?,
    onDriverJsonChanged: (String) -> Unit,
    onBack: () -> Unit,
) {
    val colors = MiuixTheme.colorScheme
    val scope = rememberCoroutineScope()
    var collecting by remember { mutableStateOf(false) }
    var progressText by remember { mutableStateOf("") }
    var errorMessage by remember { mutableStateOf("") }
    var showRawJson by remember { mutableStateOf(false) }
    var parsed by remember { mutableStateOf<ParsedDriverReport?>(null) }

    LaunchedEffect(driverJson) {
        if (driverJson.isNullOrBlank()) {
            parsed = null
            return@LaunchedEffect
        }
        parsed = withContext(Dispatchers.Default) {
            try {
                val obj = JSONObject(driverJson)
                val summary = MainActivity.formatDriverSummary(obj).trimEnd()
                val rawLines = obj.toString(2).lines()
                ParsedDriverReport(summary, rawLines)
            } catch (t: Throwable) {
                ParsedDriverReport("JSON 解析失败: $t", driverJson.lines())
            }
        }
    }

    val startCollect = {
        if (!collecting) {
            collecting = true
            errorMessage = ""
            progressText = "正在并发读取 DRM / EDID / GPU / 面板 / Type-C / 输入设备…"
            scope.launch {
                val jsonFromService = withContext(Dispatchers.IO) {
                    val ri = BridgeClient.getRuntimeInfo()
                    if (!ri.valid) return@withContext null
                    try {
                        BridgeClient.getDriverJson()?.takeIf { it.trim().startsWith("{") }
                    } catch (_: Throwable) {
                        null
                    }
                }
                if (jsonFromService != null) {
                    onDriverJsonChanged(jsonFromService)
                    collecting = false
                    progressText = ""
                    return@launch
                }
                val canProbeRoot = rootMode && RootBootstrap.hasVerifiedRoot()
                if (!canProbeRoot) {
                    collecting = false
                    progressText = ""
                    errorMessage = if (rootMode) {
                        "请先在 KernelSU / Magisk 中授予 Midex Root 权限，或在设置页检查设备权限。"
                    } else {
                        "请先通过无线调试或电脑 ADB 激活 Midex 服务。"
                    }
                    return@launch
                }
                progressText = "正在以 Root 运行驱动采集探针…"
                RootBootstrap.probeAsync(activity) { json2, error ->
                    collecting = false
                    progressText = ""
                    if (json2 != null) {
                        onDriverJsonChanged(json2)
                    } else {
                        errorMessage = error ?: "未知错误"
                    }
                }
            }
        }
    }

    val scrollBehavior = MiuixScrollBehavior()
    val surfaceColor = colors.surface
    val topBackdrop = rememberLayerBackdrop {
        drawRect(surfaceColor)
        drawContent()
    }

    Scaffold(
        modifier = Modifier.fillMaxSize().background(colors.background),
        topBar = {
            GlassTopAppBar(
                title = "驱动信息",
                expandable = false,
                progressiveBlur = glass,
                backdrop = if (glass) topBackdrop else null,
                navigationIcon = {
                    GlassIconButton(
                        onClick = onBack,
                        modifier = Modifier.padding(start = 12.dp),
                    ) {
                        Icon(
                            painter = painterResource(R.drawable.ic_arrow_left),
                            contentDescription = "返回",
                            tint = colors.onSurface,
                            modifier = Modifier.size(20.dp),
                        )
                    }
                },
                scrollBehavior = scrollBehavior,
            )
        },
    ) { padding ->
        val direction = LocalLayoutDirection.current
        Box(
            modifier = Modifier
                .fillMaxSize()
                .then(if (glass) Modifier.layerBackdrop(topBackdrop) else Modifier)
                .background(surfaceColor),
        ) {
            LazyColumn(
                modifier = Modifier
                    .fillMaxSize()
                    .scrollEndHaptic()
                    .overScrollVertical()
                    .nestedScroll(scrollBehavior.nestedScrollConnection),
                overscrollEffect = null,
                contentPadding = PaddingValues(
                    start = (if (wide) 24.dp else 12.dp) + padding.calculateStartPadding(direction),
                    end = (if (wide) 24.dp else 12.dp) + padding.calculateEndPadding(direction),
                    top = padding.calculateTopPadding() + 12.dp,
                    bottom = padding.calculateBottomPadding() + 32.dp,
                ),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                item {
                    Card {
                        Column(
                            modifier = Modifier.padding(16.dp),
                            verticalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                Text(
                                    text = "本机显示与外设硬件采集",
                                    fontSize = 16.sp,
                                    fontWeight = FontWeight.Medium,
                                    color = colors.onSurface,
                                )
                                Text(
                                    text = "并发读取 DRM / EDID、系统可选模式、GPU、面板、Type-C 与输入设备信息。",
                                    fontSize = 13.sp,
                                    color = colors.onSurfaceVariantSummary,
                                )
                            }
                            TextButton(
                                text = if (collecting) "正在采集…" else if (parsed == null) "采集驱动信息" else "重新采集",
                                enabled = !collecting,
                                colors = ButtonDefaults.textButtonColorsPrimary(),
                                modifier = Modifier.fillMaxWidth(),
                                onClick = startCollect,
                            )
                            if (collecting || progressText.isNotEmpty()) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                                ) {
                                    if (collecting) InfiniteProgressIndicator(size = 18.dp)
                                    Text(
                                        text = progressText,
                                        fontSize = 13.sp,
                                        color = colors.onSurfaceVariantSummary,
                                    )
                                }
                            }
                        }
                    }
                }

                val report = parsed
                if (report != null && driverJson != null) {
                    item { SmallTitle("导出与分享") }
                    item {
                        Card {
                            ArrowPreference(
                                title = "复制完整 JSON",
                                startAction = {
                                    Icon(
                                        painter = painterResource(R.drawable.ic_copy),
                                        contentDescription = null,
                                        modifier = Modifier.padding(end = 4.dp).size(22.dp),
                                        tint = colors.onSurface,
                                    )
                                },
                                onClick = {
                                    val cm = activity.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                                    cm?.setPrimaryClip(ClipData.newPlainText("midex_driver", driverJson))
                                    Toast.makeText(activity, "已复制驱动 JSON", Toast.LENGTH_SHORT).show()
                                },
                            )
                            if (rootMode && RootBootstrap.hasVerifiedRoot()) {
                                ArrowPreference(
                                    title = "保存 JSON 到下载目录",
                                    startAction = {
                                        Icon(
                                            painter = painterResource(R.drawable.ic_export),
                                            contentDescription = null,
                                            modifier = Modifier.padding(end = 4.dp).size(22.dp),
                                            tint = colors.onSurface,
                                        )
                                    },
                                    onClick = { activity.exportDriverJson(driverJson) },
                                )
                            }
                            ArrowPreference(
                                title = "分享采集结果",
                                startAction = {
                                    Icon(
                                        painter = painterResource(R.drawable.ic_share),
                                        contentDescription = null,
                                        modifier = Modifier.padding(end = 4.dp).size(22.dp),
                                        tint = colors.onSurface,
                                    )
                                },
                                onClick = { activity.shareDriverJson(driverJson) },
                            )
                        }
                    }

                    item { SmallTitle("硬件摘要") }
                    item {
                        Card {
                            SelectionContainer {
                                Text(
                                    text = report.summary,
                                    fontSize = 13.sp,
                                    lineHeight = 19.sp,
                                    color = colors.onSurface,
                                    modifier = Modifier.padding(16.dp),
                                )
                            }
                        }
                    }

                    item { SmallTitle("原始数据") }
                    item {
                        Card {
                            ArrowPreference(
                                title = if (showRawJson) "收起原始 JSON" else "展开原始 JSON",
                                summary = "${driverJson.length} 字符 · ${report.rawLines.size} 行",
                                startAction = {
                                    Icon(
                                        painter = painterResource(R.drawable.ic_chip),
                                        contentDescription = null,
                                        modifier = Modifier.padding(end = 4.dp).size(22.dp),
                                        tint = colors.onSurface,
                                    )
                                },
                                onClick = { showRawJson = !showRawJson },
                            )
                        }
                    }
                    if (showRawJson) {
                        itemsIndexed(report.rawLines, key = { idx, _ -> "raw_$idx" }) { _, line ->
                            Text(
                                text = line,
                                fontSize = 11.sp,
                                lineHeight = 15.5.sp,
                                fontFamily = FontFamily.Monospace,
                                color = colors.onSurfaceVariantSummary,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 12.dp),
                            )
                        }
                    }
                }
            }
        }
    }

    WindowDialog(
        show = errorMessage.isNotEmpty(),
        title = "驱动采集",
        onDismissRequest = { errorMessage = "" },
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            SelectionContainer {
                Text(
                    text = errorMessage,
                    fontSize = 14.sp,
                    color = colors.onSurfaceVariantSummary,
                    modifier = Modifier.padding(horizontal = 4.dp),
                )
            }
            TextButton(
                text = "知道了",
                colors = ButtonDefaults.textButtonColorsPrimary(),
                modifier = Modifier.fillMaxWidth(),
                onClick = { errorMessage = "" },
            )
        }
    }
}
