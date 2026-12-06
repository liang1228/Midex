package com.midex.app.ui.display

import android.widget.Toast
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import com.midex.app.BridgeClient
import com.midex.app.BridgeService
import com.midex.app.MainActivity
import com.midex.app.R
import com.midex.app.RefreshCapabilities
import com.midex.app.RefreshExtension
import com.midex.app.data.DisplayProfile
import com.midex.app.data.DisplayProfileStore
import com.midex.app.ui.components.ActionRow
import com.midex.app.ui.components.CheckIcon
import com.midex.app.ui.components.InfoRow
import com.midex.app.ui.components.RowIcon
import com.midex.app.ui.formatRate
import com.midex.app.ui.outputModes
import com.midex.refreshunlock.WindowDecorationContract
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import top.yukonga.miuix.kmp.basic.*
import top.yukonga.miuix.kmp.blur.Backdrop
import top.yukonga.miuix.kmp.glass.GlassBottomSheet
import top.yukonga.miuix.kmp.preference.SliderPreference
import top.yukonga.miuix.kmp.preference.SwitchPreference
import top.yukonga.miuix.kmp.squircle.squircleBackground
import top.yukonga.miuix.kmp.squircle.squircleBorder
import top.yukonga.miuix.kmp.squircle.squircleClip
import top.yukonga.miuix.kmp.theme.MiuixTheme
import top.yukonga.miuix.kmp.window.WindowDialog
import kotlin.math.abs
import kotlin.math.roundToInt

@Composable
internal fun DisplayTab(
    activity: MainActivity,
    status: BridgeClient.Status,
    wide: Boolean,
    sheetBackdrop: Backdrop?,
    extension: RefreshCapabilities?,
    onShowMessage: (String) -> Unit,
) {
    val colors = MiuixTheme.colorScheme
    var width by rememberSaveable { mutableStateOf("2560") }
    var height by rememberSaveable { mutableStateOf("1440") }
    var dpi by rememberSaveable { mutableIntStateOf(240) }
    var fps by rememberSaveable { mutableFloatStateOf(60f) }
    var physicalMode by rememberSaveable { mutableIntStateOf(-1) }
    var initializedSource by rememberSaveable { mutableStateOf("") }
    var picker by remember { mutableStateOf("") }
    var applying by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf("") }
    var profiles by remember { mutableStateOf(DisplayProfileStore.loadAll(activity)) }
    var saveDialogOpen by remember { mutableStateOf(false) }
    var profileNameDraft by remember { mutableStateOf("") }
    var deleteCandidate by remember { mutableStateOf<DisplayProfile?>(null) }

    val scope = rememberCoroutineScope()
    val modes = remember(status.modesRaw) { outputModes(status.modesRaw) }
    val requestedWidth = width.toIntOrNull()
    val requestedHeight = height.toIntOrNull()
    val matching = modes.filter { it.width == requestedWidth && it.height == requestedHeight }
    val rateModes = matching.ifEmpty { modes.filter { it.width == status.physW && it.height == status.physH } }
    val rates = rateModes.map { it.rate }.distinct().sortedDescending()
    val selectedFps = if (rates.isNotEmpty() && rates.none { abs(it - fps) < 0.02f }) 0f else fps
    val hasExternalDisplay = status.connected && status.extId > 0
    val currentOutput = if (status.physicalModeConfirmed) {
        "${status.physW} × ${status.physH} · ${formatRate(status.physFps)} Hz"
    } else {
        "暂无法确认实际输出"
    }
    val targetPending = status.targetPhysFps > 0f && (
        !status.physicalModeConfirmed ||
            status.targetPhysW != status.physW || status.targetPhysH != status.physH ||
            abs(status.targetPhysFps - status.physFps) >= 0.02f
        )

    LaunchedEffect(status.connected, status.extId, status.daemonVersion) {
        physicalMode = -1
        val source = "${status.daemonVersion}:${status.extId}"
        if (hasExternalDisplay && initializedSource != source) {
            width = status.virtW.toString()
            height = status.virtH.toString()
            dpi = status.virtDpi.coerceIn(120, 400)
            fps = status.requestedFps
            initializedSource = source
        }
        if (!hasExternalDisplay) {
            initializedSource = ""
            if (picker == "外屏刷新率" || picker == "物理输出模式") picker = ""
        }
    }

    val applyConfiguration: (Int, Int, Int, Float, Int) -> Unit = { w, h, requestedDpi, requestedRate, requestedMode ->
        if (w !in 640..7680 || h !in 480..4320) {
            error = "宽度需为 640–7680，高度需为 480–4320"
        } else {
            applying = true
            error = ""
            val expectedExtId = status.extId
            scope.launch {
                val wakeup = Channel<Unit>(Channel.CONFLATED)
                val listener = BridgeClient.DaemonEventListener { mask ->
                    if ((mask and (BridgeClient.EVENT_CONFIG_CHANGED or BridgeClient.EVENT_DISPLAY_CHANGED)) != 0) {
                        wakeup.trySend(Unit)
                    }
                }
                val pushAttached = withContext(Dispatchers.IO) {
                    BridgeClient.addEventListener(listener)
                    BridgeClient.isPushSupported()
                }
                try {
                    val requestId = withContext(Dispatchers.IO) {
                        BridgeClient.applyConfig(w, h, requestedDpi, requestedRate, requestedMode, expectedExtId)
                    }
                    when {
                        requestId == BridgeClient.CONFIG_DISPLAY_CHANGED -> error = "外屏连接已变化，请重新选择档位"
                        requestId < 0 -> error = "应用失败，请检查后台服务和所选模式"
                        !hasExternalDisplay -> error = "配置已保存，连接外屏后自动尝试应用"
                        requestId == 0L -> error = "配置已提交，重新激活新版后台服务后可确认切换结果"
                        else -> {
                            var current = BridgeClient.Status()
                            val deadline = System.currentTimeMillis() + 5000L
                            while (System.currentTimeMillis() < deadline) {
                                val remaining = (deadline - System.currentTimeMillis()).coerceAtLeast(1L)
                                if (pushAttached) {
                                    withTimeoutOrNull(minOf(remaining, 350L)) { wakeup.receive() }
                                } else {
                                    delay(minOf(remaining, 300L))
                                }
                                current = withContext(Dispatchers.IO) { BridgeClient.getStatus() }
                                if (current.connected && (
                                        current.configStage == "SUBMIT_FAILED" ||
                                            current.confirmedConfigRequestId == requestId ||
                                            current.configRequestId != requestId
                                        )
                                ) break
                            }
                            error = when {
                                !current.connected -> "配置已提交，但服务连接中断，无法确认是否生效"
                                current.configRequestId != requestId -> "配置已保存，外屏连接或配置请求已变化"
                                current.confirmedConfigRequestId == requestId -> ""
                                current.configStage == "SUBMIT_FAILED" -> "配置已保存，后台未能向系统提交外屏档位"
                                current.extId <= 0 -> "配置已保存，等待外屏就绪"
                                current.configStage == "WAITING_FOR_RENDER" ->
                                    "SurfaceFlinger 已读取目标档位，渲染率尚未同步"
                                current.configStage == "WAITING_FOR_DRM" ->
                                    "SurfaceFlinger 已读取目标档位，DRM 尚未确认实际输出"
                                current.configStage == "WAITING_FOR_SF" && !current.physicalModeConfirmed ->
                                    "系统已接收请求，SurfaceFlinger 尚未确认目标档位"
                                current.drmReadback && !current.physicalModeConfirmed ->
                                    "配置已保存，DRM 与 SurfaceFlinger 尚未确认同一输出模式"
                                current.targetPhysFps <= 0f || !current.physicalModeConfirmed ->
                                    "配置已保存，暂无法确认外屏实际模式"
                                current.targetPhysW != current.physW || current.targetPhysH != current.physH ||
                                    abs(current.targetPhysFps - current.physFps) >= 0.02f ->
                                    "外屏请求 ${current.targetPhysW} × ${current.targetPhysH} · ${formatRate(current.targetPhysFps)} Hz，当前仍为 ${current.physW} × ${current.physH} · ${formatRate(current.physFps)} Hz"
                                else -> "外屏档位已确认，扩展桌面配置尚未同步"
                            }
                            if (error.isEmpty()) {
                                val message = when {
                                    current.drmReadback && current.mirrorMode != 0 -> "外屏模式已生效"
                                    current.drmReadback -> "外屏与扩展桌面配置已生效"
                                    else -> "系统已确认目标显示配置"
                                }
                                onShowMessage(message)
                            }
                        }
                    }
                } finally {
                    withContext(Dispatchers.IO) { BridgeClient.removeEventListener(listener) }
                    wakeup.close()
                    applying = false
                    BridgeService.refreshFromReceiver(activity)
                }
            }
        }
    }

    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Card {
            InfoRow(
                R.drawable.ic_monitor,
                "外屏当前模式",
                if (hasExternalDisplay) currentOutput else "未连接外接显示器",
            )
            if (hasExternalDisplay && targetPending) {
                InfoRow(
                    R.drawable.ic_gauge,
                    "外屏请求模式",
                    "${status.targetPhysW} × ${status.targetPhysH} · ${formatRate(status.targetPhysFps)} Hz · 尚未确认生效",
                )
            }
            InfoRow(
                R.drawable.ic_window,
                "扩展桌面",
                if (status.vdId > 0) {
                    "${status.virtW} × ${status.virtH} · ${status.virtDpi} dpi · ${formatRate(status.virtFps)} Hz"
                } else {
                    "尚未创建"
                },
            )
        }

        // Display Profile Presets
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                SmallTitle("常用显示方案")
                Text(
                    text = "+ 保存当前方案",
                    fontSize = 12.5.sp,
                    fontWeight = FontWeight.Medium,
                    color = colors.primary,
                    modifier = Modifier
                        .squircleClip(8.dp)
                        .clickable {
                            profileNameDraft = "${width}×${height}"
                            saveDialogOpen = true
                        }
                        .padding(horizontal = 8.dp, vertical = 4.dp),
                )
            }
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                profiles.forEach { profile ->
                    val isCurrent = requestedWidth == profile.width &&
                        requestedHeight == profile.height &&
                        dpi == profile.dpi &&
                        (profile.fps == 0f || abs(selectedFps - profile.fps) < 0.05f)
                    val bg = if (isCurrent) colors.primaryContainer else colors.surfaceContainer
                    val border = if (isCurrent) colors.primary.copy(alpha = 0.45f) else colors.outline.copy(alpha = 0.14f)
                    val titleColor = if (isCurrent) colors.onPrimaryContainer else colors.onSurface
                    val subColor = if (isCurrent) colors.onPrimaryContainer.copy(alpha = 0.78f) else colors.onSurfaceVariantSummary
                    Column(
                        modifier = Modifier
                            .widthIn(min = 126.dp)
                            .squircleClip(16.dp)
                            .squircleBackground(bg, 16.dp)
                            .squircleBorder(1.dp, border, 16.dp)
                            .clickable(enabled = !applying) {
                                width = profile.width.toString()
                                height = profile.height.toString()
                                dpi = profile.dpi.coerceIn(120, 400)
                                fps = profile.fps
                                physicalMode = -1
                                if (status.connected) {
                                    applyConfiguration(profile.width, profile.height, dpi, profile.fps, -1)
                                } else {
                                    onShowMessage("已载入方案「${profile.name}」")
                                }
                            }
                            .padding(horizontal = 13.dp, vertical = 10.dp),
                        verticalArrangement = Arrangement.spacedBy(2.dp),
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            Text(
                                text = profile.name,
                                fontSize = 13.5.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = titleColor,
                                maxLines = 1,
                            )
                            if (!profile.builtIn) {
                                Icon(
                                    painter = painterResource(R.drawable.ic_close),
                                    contentDescription = "删除方案",
                                    tint = subColor,
                                    modifier = Modifier
                                        .size(14.dp)
                                        .clickable { deleteCandidate = profile },
                                )
                            }
                        }
                        val hzLabel = if (profile.fps <= 0f) "自动高刷" else "${formatRate(profile.fps)}Hz"
                        Text(
                            text = "${profile.width}×${profile.height} · ${profile.dpi}dpi",
                            fontSize = 11.5.sp,
                            color = subColor,
                            maxLines = 1,
                        )
                        Text(
                            text = hzLabel,
                            fontSize = 11.sp,
                            color = subColor,
                            maxLines = 1,
                        )
                    }
                }
            }
        }

        if (extension?.rootPresent == true) RootRefreshExtension(activity, extension, status)

        val configuration: @Composable () -> Unit = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                SmallTitle("桌面配置")
                Card {
                    ActionRow(
                        icon = R.drawable.ic_gauge,
                        title = "外屏刷新率",
                        summary = when {
                            !hasExternalDisplay -> "接上显示器后可选档"
                            selectedFps == 0f -> "自动 · 优先同分辨率稳态高刷（最高 144 Hz）"
                            else -> "手动 · ${formatRate(selectedFps)} Hz"
                        },
                        enabled = hasExternalDisplay,
                        onClick = { picker = "外屏刷新率" },
                    )
                    ActionRow(R.drawable.ic_monitor, "分辨率", "$width × $height") { picker = "分辨率" }
                    SliderPreference(
                        value = dpi.coerceIn(120, 400).toFloat(),
                        onValueChange = { raw ->
                            val snapped = ((raw / 20f).roundToInt() * 20).coerceIn(120, 400)
                            dpi = snapped
                        },
                        title = "显示密度",
                        summary = "调小更紧凑，调大字体更清晰",
                        valueText = "$dpi dpi",
                        startAction = { RowIcon(R.drawable.ic_sliders) },
                        valueRange = 120f..400f,
                        steps = 13,
                        showKeyPoints = true,
                        keyPoints = listOf(160f, 200f, 240f, 280f, 320f),
                    )
                    ActionRow(
                        icon = R.drawable.ic_layers,
                        title = "物理输出模式",
                        summary = if (physicalMode == -1) "自动" else "模式 $physicalMode",
                        enabled = hasExternalDisplay,
                        onClick = { picker = "物理输出模式" },
                    )
                }
                Button(
                    onClick = {
                        val w = width.toIntOrNull()
                        val h = height.toIntOrNull()
                        if (w == null || h == null) {
                            error = "请输入有效的分辨率宽度与高度"
                            return@Button
                        }
                        applyConfiguration(w, h, dpi, selectedFps, physicalMode)
                    },
                    modifier = Modifier.fillMaxWidth(),
                    enabled = status.connected && !applying,
                    colors = ButtonDefaults.buttonColorsPrimary(),
                ) {
                    if (applying) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            InfiniteProgressIndicator(size = 16.dp, color = colors.onPrimary)
                            Text("正在应用…")
                        }
                    } else {
                        Text("应用配置")
                    }
                }
                if (hasExternalDisplay && status.drmReadback) {
                    Card {
                        ActionRow(
                            icon = R.drawable.ic_zap,
                            title = "强制最高刷新率",
                            summary = "保持外屏分辨率 · 使用 OPlusAutoHR Canary 1.0",
                            enabled = !applying,
                        ) {
                            applying = true
                            error = ""
                            val expectedExtId = status.extId
                            scope.launch {
                                try {
                                    val result = withContext(Dispatchers.IO) {
                                        BridgeClient.forceHighestExternalRefresh(expectedExtId)
                                    }
                                    when (result) {
                                        "CONFIRMED", "ALREADY_HIGHEST" -> onShowMessage(
                                            if (result == "CONFIRMED") "外屏最高刷新率已生效" else "外屏已在当前分辨率的最高档",
                                        )
                                        "DISPLAY_CHANGED" -> error = "外屏连接已变化，请重新尝试"
                                        "ROOT_REQUIRED" -> error = "请使用 Root 激活后重试"
                                        "MODULE_REQUIRED" -> error = "此功能需要已启用的 OPlusAutoHR Canary 1.0 模块"
                                        "ENGINE_UNAVAILABLE" -> error = "OPlusAutoHR 引擎尚未就绪，请在模块界面查看状态"
                                        "CURRENT_MODE_UNVERIFIED" -> error = "暂无法确认外屏当前输出，请等待显示稳定"
                                        "READBACK_MISMATCH" -> error = "SurfaceFlinger 与 DRM 未共同确认最高档，预览将自动回退"
                                        "SWITCH_UNCONFIRMED" -> error = "未确认切换成功，请检查 OPlusAutoHR 和外屏输出"
                                        "OLD_DAEMON" -> error = "请重新激活新版 Root 后台"
                                        "NOT_CONNECTED" -> error = "后台已断开，请重新连接"
                                        else -> error = "无法读取 OPlusAutoHR 的切档结果"
                                    }
                                } finally {
                                    applying = false
                                    BridgeService.refreshFromReceiver(activity)
                                }
                            }
                        }
                    }
                }
                if (!status.connected) {
                    Text(
                        "激活服务后可应用显示配置",
                        modifier = Modifier.padding(horizontal = 16.dp),
                        color = colors.onSurfaceVariantSummary,
                        fontSize = 13.5.sp,
                    )
                }
                if (error.isNotEmpty()) {
                    Text(
                        error,
                        modifier = Modifier.padding(horizontal = 16.dp),
                        color = colors.primary,
                        fontSize = 13.5.sp,
                    )
                }
            }
        }

        val controls: @Composable () -> Unit = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                SmallTitle("显示与输入")
                Card {
                    SwitchPreference(
                        checked = status.mirrorMode == 1,
                        title = "镜像模式",
                        summary = "同步主屏画面",
                        startAction = { RowIcon(R.drawable.ic_monitor, enabled = status.connected) },
                        enabled = status.connected,
                        onCheckedChange = {
                            scope.launch {
                                withContext(Dispatchers.IO) { BridgeClient.toggleMirrorMode() }
                                BridgeService.refreshFromReceiver(activity)
                            }
                        },
                    )
                    SwitchPreference(
                        checked = status.inputToExt == 1,
                        title = "键鼠控制扩展屏",
                        startAction = { RowIcon(R.drawable.ic_keyboard, enabled = status.connected) },
                        enabled = status.connected,
                        onCheckedChange = {
                            scope.launch {
                                withContext(Dispatchers.IO) { BridgeClient.toggleInput() }
                                BridgeService.refreshFromReceiver(activity)
                            }
                        },
                    )
                    SwitchPreference(
                        checked = status.fullscreenPolicy == 1,
                        title = "全屏策略",
                        summary = "隐藏扩展屏的系统栏",
                        startAction = { RowIcon(R.drawable.ic_fullscreen, enabled = status.connected) },
                        enabled = status.connected,
                        onCheckedChange = {
                            scope.launch {
                                withContext(Dispatchers.IO) { BridgeClient.toggleFullscreenPolicy() }
                                BridgeService.refreshFromReceiver(activity)
                            }
                        },
                    )
                    ActionRow(
                        icon = R.drawable.ic_refresh,
                        title = "重建扩展桌面",
                        enabled = status.connected,
                        onClick = {
                            scope.launch {
                                withContext(Dispatchers.IO) { BridgeClient.rebuild() }
                                BridgeService.refreshFromReceiver(activity)
                                onShowMessage("已请求重建扩展桌面")
                            }
                        },
                    )
                }
            }
        }

        if (wide) {
            Row(horizontalArrangement = Arrangement.spacedBy(20.dp)) {
                Box(Modifier.weight(1f)) { configuration() }
                Box(Modifier.weight(1f)) { controls() }
            }
        } else {
            configuration()
            controls()
        }
    }

    GlassBottomSheet(
        show = picker.isNotEmpty(),
        onDismissRequest = { picker = "" },
        backdrop = sheetBackdrop,
        title = picker.ifEmpty { null },
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(bottom = 16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 420.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                when (picker) {
                    "分辨率" -> {
                        Card {
                            listOf(
                                3840 to 2160,
                                2560 to 1600,
                                2560 to 1440,
                                1920 to 1200,
                                1920 to 1080,
                                1600 to 900,
                                1280 to 720,
                            ).forEach { (w, h) ->
                                val selected = requestedWidth == w && requestedHeight == h
                                BasicComponent(
                                    title = "$w × $h",
                                    endActions = { if (selected) CheckIcon() },
                                    onClick = { width = "$w"; height = "$h"; picker = "" },
                                )
                            }
                        }
                        Spacer(Modifier.height(6.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            TextField(
                                value = width,
                                onValueChange = { width = it; error = "" },
                                label = "宽度",
                                modifier = Modifier.weight(1f),
                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                                singleLine = true,
                            )
                            TextField(
                                value = height,
                                onValueChange = { height = it; error = "" },
                                label = "高度",
                                modifier = Modifier.weight(1f),
                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                                singleLine = true,
                            )
                        }
                    }

                    "外屏刷新率" -> {
                        Text(
                            "当前输出  $currentOutput",
                            modifier = Modifier.padding(horizontal = 4.dp, vertical = 4.dp),
                            fontSize = 13.sp,
                            color = colors.onSurfaceVariantSummary,
                        )
                        Card {
                            BasicComponent(
                                title = "自动",
                                summary = "优先同分辨率稳态高刷（最高 144 Hz，避免 HBR2 极限闪屏）",
                                endActions = { if (selectedFps == 0f) CheckIcon() },
                                onClick = { fps = 0f; physicalMode = -1; picker = "" },
                            )
                            rates.forEach { rate ->
                                val highBandwidth = (requestedWidth ?: status.physW) >= 2560 && rate > 144.5f
                                BasicComponent(
                                    title = "${formatRate(rate)} Hz",
                                    summary = if (highBandwidth) "手动 · 接近 DP 带宽上限，如闪屏建议选 144/120 Hz" else "手动",
                                    endActions = { if (abs(selectedFps - rate) < 0.02f) CheckIcon() },
                                    onClick = { fps = rate; physicalMode = -1; picker = "" },
                                )
                            }
                        }
                        val targetSize = rateModes.firstOrNull()?.let { "${it.width} × ${it.height}" }
                        val hint = when (rates.size) {
                            0 -> "暂未读取到此分辨率的手动档位。"
                            1 -> "$targetSize 仅提供 ${formatRate(rates.first())} Hz。"
                            else -> "$targetSize 提供 ${rates.size} 个档位。"
                        }
                        Text(
                            "$hint 选择后点「应用配置」。",
                            modifier = Modifier.padding(horizontal = 4.dp, vertical = 6.dp),
                            fontSize = 12.5.sp,
                            color = colors.onSurfaceVariantSummary,
                        )
                    }

                    "物理输出模式" -> {
                        Card {
                            BasicComponent(
                                title = "自动",
                                endActions = { if (physicalMode == -1) CheckIcon() },
                                onClick = { physicalMode = -1; picker = "" },
                            )
                            status.modesRaw.orEmpty().split(";").filter { it.isNotBlank() }.forEach { raw ->
                                val parts = raw.split(":", limit = 2)
                                val id = parts.firstOrNull()?.toIntOrNull()
                                val description = parts.getOrNull(1).orEmpty()
                                val dimensions = description.substringBefore('@').split('x')
                                val rate = description.substringAfter('@', "").toFloatOrNull()
                                if (id != null) {
                                    BasicComponent(
                                        title = description,
                                        endActions = { if (physicalMode == id) CheckIcon() },
                                        onClick = {
                                            physicalMode = id
                                            if (dimensions.size == 2 && rate != null && rate.isFinite() && rate > 0) {
                                                width = dimensions[0]
                                                height = dimensions[1]
                                                fps = rate
                                            }
                                            picker = ""
                                        },
                                    )
                                }
                            }
                        }
                    }
                }
            }
            TextButton(text = "完成", onClick = { picker = "" }, modifier = Modifier.fillMaxWidth())
        }
    }

    WindowDialog(
        show = saveDialogOpen,
        title = "保存显示方案",
        summary = "当前参数：$width × $height · $dpi dpi · ${if (selectedFps <= 0f) "自动高刷" else "${formatRate(selectedFps)} Hz"}",
        onDismissRequest = { saveDialogOpen = false },
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            TextField(
                value = profileNameDraft,
                onValueChange = { profileNameDraft = it.take(24) },
                label = "方案名称",
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                TextButton(text = "取消", onClick = { saveDialogOpen = false }, modifier = Modifier.weight(1f))
                TextButton(
                    text = "保存",
                    colors = ButtonDefaults.textButtonColorsPrimary(),
                    enabled = profileNameDraft.isNotBlank() && requestedWidth != null && requestedHeight != null,
                    modifier = Modifier.weight(1f),
                    onClick = {
                        val w = requestedWidth ?: return@TextButton
                        val h = requestedHeight ?: return@TextButton
                        profiles = DisplayProfileStore.saveCustom(activity, profileNameDraft, w, h, dpi, selectedFps)
                        saveDialogOpen = false
                        onShowMessage("已保存方案「${profileNameDraft.trim()}」")
                    },
                )
            }
        }
    }

    WindowDialog(
        show = deleteCandidate != null,
        title = "删除显示方案",
        summary = deleteCandidate?.let { "确认删除自定义方案「${it.name}」？" },
        onDismissRequest = { deleteCandidate = null },
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            TextButton(text = "取消", onClick = { deleteCandidate = null }, modifier = Modifier.weight(1f))
            TextButton(
                text = "删除",
                colors = ButtonDefaults.textButtonColorsPrimary(),
                modifier = Modifier.weight(1f),
                onClick = {
                    val target = deleteCandidate ?: return@TextButton
                    profiles = DisplayProfileStore.deleteCustom(activity, target.id)
                    deleteCandidate = null
                    onShowMessage("已删除方案「${target.name}」")
                },
            )
        }
    }
}

@Composable
private fun RootRefreshExtension(activity: MainActivity, extension: RefreshCapabilities, status: BridgeClient.Status) {
    var busy by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf("") }
    var openManager by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        if (!extension.legacy || extension.loaded || extension.windowsLoaded) {
            SmallTitle("Root 扩展")
            Card {
                if (!extension.legacy) {
                    InfoRow(R.drawable.ic_puzzle, "内置显示与窗口扩展", extension.summary())
                    if (extension.tier != RefreshCapabilities.Tier.UNSUPPORTED) {
                        ActionRow(
                            R.drawable.ic_layers,
                            "配置内置 LSPosed 扩展",
                            "系统框架和系统界面",
                            enabled = !busy,
                            onClick = {
                                busy = true
                                scope.launch {
                                    val error = withContext(Dispatchers.IO) { RefreshExtension.prepareIntegrated() }
                                    openManager = error == null
                                    message = error ?: "在 LSPosed 中启用「Midex」，勾选「系统框架」和「系统界面」，然后重启设备。"
                                    busy = false
                                }
                            },
                        )
                    }
                }
                if (extension.loaded) {
                    SwitchPreference(
                        checked = extension.enabled,
                        title = "解除内屏外接限刷",
                        summary = "连接外屏时保留内屏高刷，并隔离外屏 120/144 Hz 不受内屏策略限制",
                        startAction = { RowIcon(R.drawable.ic_gauge) },
                        enabled = !busy,
                        onCheckedChange = { enabled ->
                            busy = true
                            scope.launch {
                                message = withContext(Dispatchers.IO) { RefreshExtension.setEnabled(activity, enabled) }
                                busy = false
                            }
                        },
                    )
                }
                if (extension.lockscreenCastLoaded) {
                    SwitchPreference(
                        checked = extension.lockscreenCastEnabled,
                        title = "真锁屏继续投屏",
                        summary = "按电源键锁定并熄灭手机屏幕后，外屏桌面保持常亮运行（锁屏期间外接键鼠仍可操作外屏）",
                        startAction = { RowIcon(R.drawable.ic_lock) },
                        enabled = !busy,
                        onCheckedChange = { enabled ->
                            busy = true
                            scope.launch {
                                message = withContext(Dispatchers.IO) { RefreshExtension.setLockscreenCast(activity, enabled) }
                                busy = false
                            }
                        },
                    )
                }
                if (extension.windowsLoaded) {
                    listOf(
                        Triple(WindowDecorationContract.SQUARE, "去掉窗口圆角", extension.squareWindows),
                        Triple(WindowDecorationContract.CAPTION, "内置窗口栏", extension.nativeCaption),
                    ).forEach { (key, title, checked) ->
                        val isSquare = key == WindowDecorationContract.SQUARE
                        SwitchPreference(
                            checked = checked,
                            title = title,
                            summary = if (isSquare) {
                                "外屏桌面使用直角窗口，保留内屏样式"
                            } else {
                                "窗口内预留标题栏，支持拖动、长按分屏吸附、最小化、最大化与关闭"
                            },
                            startAction = { RowIcon(if (isSquare) R.drawable.ic_square else R.drawable.ic_window) },
                            enabled = !busy,
                            onCheckedChange = { enabled ->
                                busy = true
                                scope.launch {
                                    message = withContext(Dispatchers.IO) { RefreshExtension.setWindowFeature(activity, key, enabled) }
                                    busy = false
                                }
                            },
                        )
                    }
                }
            }
        }
        if (RefreshExtension.supportsExternalRefreshTools()) {
            SmallTitle("外屏刷新率工具")
            Card {
                ActionRow(
                    R.drawable.ic_layers,
                    "安装内置外屏工具",
                    "随 App 提供直连 DP 与手动刷新率工具",
                    enabled = !busy,
                    onClick = {
                        busy = true
                        scope.launch {
                            openManager = false
                            message = withContext(Dispatchers.IO) { RefreshExtension.installRootTools(activity) }
                            busy = false
                        }
                    },
                )
                ExternalRefreshControl(status.extId, status.vdId)
                ManualRefreshControl(status.extId, status.vdId)
            }
        }
    }
    val dismissMessage = { message = ""; openManager = false }
    WindowDialog(show = message.isNotEmpty(), title = "Root 扩展", onDismissRequest = dismissMessage) {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(message, modifier = Modifier.padding(horizontal = 4.dp, vertical = 4.dp), fontSize = 14.5.sp)
            if (openManager) {
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    TextButton(text = "知道了", onClick = dismissMessage, modifier = Modifier.weight(1f))
                    TextButton(
                        text = "打开 LSPosed",
                        colors = ButtonDefaults.textButtonColorsPrimary(),
                        onClick = {
                            dismissMessage()
                            RefreshExtension.openManager(activity)
                        },
                        modifier = Modifier.weight(1f),
                    )
                }
            } else {
                TextButton(
                    text = "知道了",
                    colors = ButtonDefaults.textButtonColorsPrimary(),
                    onClick = dismissMessage,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }
    }
}

private val externalRefreshWaiting = setOf("STARTING", "WAIT_UNPLUG", "READY_TO_RECONNECT")
private val externalRefreshReady = setOf("IDLE", "FAILED_RESTORED")
private val externalRefreshOptions = listOf(
    Triple(144, RefreshExtension.ExternalRefreshAction.CHECK_144, RefreshExtension.ExternalRefreshAction.START_144),
    Triple(165, RefreshExtension.ExternalRefreshAction.CHECK_165, RefreshExtension.ExternalRefreshAction.START_165),
)

@Composable
private fun ExternalRefreshControl(extId: Int, desktopId: Int) {
    var open by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var state by remember { mutableStateOf("") }
    var error by remember { mutableStateOf("") }
    var checks by remember(extId, desktopId) { mutableStateOf<Map<Int, String>?>(null) }
    val scope = rememberCoroutineScope()
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val waiting = state in externalRefreshWaiting
    LaunchedEffect(open, busy, lifecycle, extId, desktopId) {
        if (!open || busy) return@LaunchedEffect
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            checks = null
            do {
                state = withContext(Dispatchers.IO) {
                    RefreshExtension.externalRefresh(RefreshExtension.ExternalRefreshAction.STATUS)
                }
                if (state !in externalRefreshWaiting) break
                delay(1000)
            } while (true)
            if (extId > 0 && state in externalRefreshReady) {
                checks = withContext(Dispatchers.IO) {
                    externalRefreshOptions.associate { (rate, action) ->
                        rate to RefreshExtension.externalRefresh(action)
                    }
                }
            }
        }
    }
    val runAction: (RefreshExtension.ExternalRefreshAction) -> Unit = { action ->
        busy = true
        error = ""
        scope.launch {
            val result = withContext(Dispatchers.IO) { RefreshExtension.externalRefresh(action) }
            if (result.startsWith("ERROR")) error = result else if (result.isNotEmpty()) state = result
            busy = false
        }
    }
    ActionRow(
        R.drawable.ic_zap,
        "直连 DP 高刷新率",
        "2560 × 1440 · 按本次连接启用",
        onClick = { error = ""; state = ""; checks = null; open = true },
    )
    WindowDialog(show = open, title = "直连 DP 高刷新率", onDismissRequest = { open = false }) {
        val message = when (state) {
            "" -> "正在读取高刷状态…"
            "STARTING" -> "正在检查设备和显示器…"
            "WAIT_UNPLUG" -> "请拔下平板的 USB-C → DP 线，等页面提示后再插回。"
            "READY_TO_RECONNECT" -> "现在插回同一根 DP 线，随后查看显示器提示的刷新率。"
            "CONFIGURED 144", "CONFIGURED 165" ->
                "输出已设为 2560 × 1440 @ ${state.substringAfter(' ')} Hz。重新接线可恢复常规模式。"
            "IDLE" -> "选择 2560 × 1440 的刷新率，再按提示重新插线。"
            "FAILED_RESTORED" -> "未能启用高刷，临时改动已恢复。"
            "RESTORE_ERROR" -> "高刷工具未能确认恢复，请查看设备端日志。"
            "NOT_INSTALLED" -> "此设备尚未安装 Midex 外屏高刷工具。"
            "UNSUPPORTED" -> "当前固件暂无适配。"
            else -> "读取高刷状态失败。$state"
        }
        val results = checks
        val available = externalRefreshOptions.filter { (rate) ->
            results?.get(rate)?.lineSequence()?.lastOrNull() == "CHECK_OK"
        }
        val statusMessage = when {
            state !in externalRefreshReady -> message
            extId <= 0 -> "请先通过 USB-C → DP 直连显示器。"
            results == null -> "正在检查当前连接可用的高刷档位…"
            available.isNotEmpty() -> message
            results.values.any { it.contains("Monitor EDID mismatch") } ->
                "当前连接未通过直连 DP 的显示器校验。可在「外屏刷新率」中选择此连接提供的档位。"
            else -> "当前设备或连接未通过高刷检查。\n${results.values.first()}"
        }
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(statusMessage, modifier = Modifier.padding(horizontal = 4.dp, vertical = 4.dp), fontSize = 14.5.sp)
            if (error.isNotEmpty()) Text(error, modifier = Modifier.padding(horizontal = 4.dp), fontSize = 13.5.sp)
            if (waiting) {
                TextButton(
                    text = "取消本次切换",
                    enabled = !busy,
                    colors = ButtonDefaults.textButtonColorsPrimary(),
                    modifier = Modifier.fillMaxWidth(),
                    onClick = { runAction(RefreshExtension.ExternalRefreshAction.CANCEL) },
                )
            } else if (state in externalRefreshReady && extId > 0) {
                available.forEach { (rate, _, action) ->
                    TextButton(
                        text = "启用 $rate Hz",
                        enabled = !busy,
                        colors = ButtonDefaults.textButtonColorsPrimary(),
                        modifier = Modifier.fillMaxWidth(),
                        onClick = { runAction(action) },
                    )
                }
            }
            TextButton(text = "关闭", onClick = { open = false }, modifier = Modifier.fillMaxWidth())
        }
    }
}

private data class ManualRefreshBudget(val clockKHz: Int, val minimum: Int, val maximum: Int)

@Composable
private fun ManualRefreshControl(extId: Int, desktopId: Int) {
    var open by rememberSaveable { mutableStateOf(false) }
    var input by rememberSaveable { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var state by remember { mutableStateOf("") }
    var budget by remember(extId, desktopId) { mutableStateOf<ManualRefreshBudget?>(null) }
    var issue by remember { mutableStateOf("") }
    val scope = rememberCoroutineScope()
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val waiting = state in externalRefreshWaiting
    val requested = input.toIntOrNull()

    LaunchedEffect(open, busy, lifecycle, extId, desktopId) {
        if (!open || busy) return@LaunchedEffect
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            budget = null
            do {
                state = withContext(Dispatchers.IO) {
                    RefreshExtension.manualRefresh(RefreshExtension.ManualRefreshAction.STATUS, 0)
                }
                if (state !in externalRefreshWaiting) break
                delay(700)
            } while (true)
            if (extId <= 0 || !(
                    state == "IDLE" || state.startsWith("CONFIGURED ") ||
                        state.startsWith("FAILED_RESTORED ")
                    )
            ) return@repeatOnLifecycle
            val result = withContext(Dispatchers.IO) {
                RefreshExtension.manualRefresh(RefreshExtension.ManualRefreshAction.BUDGET, 0)
            }
            val fields = result.split(' ')
            val clock = fields.getOrNull(1)?.toIntOrNull()
            val minimum = fields.getOrNull(2)?.toIntOrNull()
            val maximum = fields.getOrNull(3)?.toIntOrNull()
            if (fields.first() == "BUDGET" && clock != null && minimum != null && maximum != null) {
                budget = ManualRefreshBudget(clock, minimum, maximum)
            } else {
                issue = result
            }
        }
    }

    val runAction: (RefreshExtension.ManualRefreshAction) -> Unit = { action ->
        busy = true
        issue = ""
        scope.launch {
            val result = withContext(Dispatchers.IO) { RefreshExtension.manualRefresh(action, requested ?: 0) }
            if (result.startsWith("ERROR")) issue = result
            else if (result.isNotEmpty()) state = result
            busy = false
        }
    }
    ActionRow(
        R.drawable.ic_sliders,
        "自定义外屏刷新率",
        "2560 × 1440 · 自动计算链路预算",
        onClick = { issue = ""; budget = null; open = true },
    )
    WindowDialog(show = open, title = "自定义外屏刷新率", onDismissRequest = { open = false }) {
        val limits = budget
        val message = when {
            state == "STARTING" -> "正在复查当前链路和目标刷新率…"
            state == "WAIT_UNPLUG" -> "请拔下平板侧的 USB-C 线，等页面提示后再插回。"
            state == "READY_TO_RECONNECT" -> "请插回同一条线，保持扩展坞和显示器的连接方式。"
            state.startsWith("CONFIGURED ") ->
                "已检测到 2560 × 1440 @ ${state.split(' ')[1]} Hz。重插可恢复常规模式。"
            state == "FAILED_RESTORED OUT_OF_BUDGET" -> "目标超出当前预算。请选择范围内的刷新率。"
            state.startsWith("FAILED_RESTORED ") -> "切换未完成。临时设置已恢复，重插可恢复常规模式。"
            state == "RESTORE_ERROR" -> "清理未确认。请查看设备端高刷日志。"
            state == "NOT_INSTALLED" -> "此设备尚未安装内置外屏工具。"
            state == "UNSUPPORTED" -> "当前固件暂无适配。"
            state.isEmpty() -> "正在读取链路预算…"
            else -> ""
        }
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Column(
                modifier = Modifier.padding(horizontal = 4.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                if (message.isNotEmpty()) Text(message, fontSize = 14.5.sp)
                if (issue.isNotEmpty()) {
                    Text(
                        when (issue) {
                            "ERROR NEED_2K" -> "请先将外屏物理输出设为 2560 × 1440。"
                            "ERROR SESSION_BUSY" -> "另一次刷新率切换正在进行。"
                            "ERROR LINK_BUDGET", "ERROR NO_LINK" -> "暂时无法读取链路预算。请检查外屏连接。"
                            else -> "无法读取或应用自定义刷新率。$issue"
                        },
                        fontSize = 13.5.sp,
                    )
                }
                if (!waiting && limits != null) {
                    Text("链路像素时钟预算 ${limits.clockKHz / 1000.0} MHz", fontSize = 14.5.sp)
                    if (limits.maximum == 0) {
                        Text("当前链路和显示器范围内没有 60 Hz 以上的自定义档位。", fontSize = 13.5.sp)
                    } else {
                        Text(
                            "估算上限 ${limits.maximum} Hz · 可输入 ${limits.minimum}–${limits.maximum} Hz",
                            fontSize = 13.5.sp,
                            color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                        )
                        TextField(
                            value = input,
                            onValueChange = { value -> input = value.filter { it in '0'..'9' }.take(3) },
                            label = "目标刷新率（Hz）",
                            singleLine = true,
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                            modifier = Modifier.fillMaxWidth(),
                        )
                        if (requested != null && requested !in limits.minimum..limits.maximum) {
                            Text("目标刷新率超出当前可试范围。", fontSize = 13.5.sp, color = MiuixTheme.colorScheme.primary)
                        }
                    }
                }
            }
            if (waiting) {
                TextButton(
                    text = "取消本次切换",
                    enabled = !busy,
                    colors = ButtonDefaults.textButtonColorsPrimary(),
                    modifier = Modifier.fillMaxWidth(),
                    onClick = { runAction(RefreshExtension.ManualRefreshAction.CANCEL) },
                )
            } else if (limits != null && limits.maximum > 0) {
                TextButton(
                    text = "应用并按提示重插",
                    enabled = !busy && requested != null && requested in limits.minimum..limits.maximum,
                    colors = ButtonDefaults.textButtonColorsPrimary(),
                    modifier = Modifier.fillMaxWidth(),
                    onClick = { runAction(RefreshExtension.ManualRefreshAction.START) },
                )
            }
            TextButton(text = "关闭", onClick = { open = false }, modifier = Modifier.fillMaxWidth())
        }
    }
}
