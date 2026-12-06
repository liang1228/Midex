package com.midex.app

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.provider.Settings
import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.midex.app.bootstrap.ShizukuBootstrap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import top.yukonga.miuix.kmp.basic.*
import top.yukonga.miuix.kmp.preference.ArrowPreference
import top.yukonga.miuix.kmp.preference.SwitchPreference
import top.yukonga.miuix.kmp.squircle.squircleBackground
import top.yukonga.miuix.kmp.theme.MiuixTheme
import top.yukonga.miuix.kmp.window.WindowDialog

@Composable
fun ActivationDialog(
    activity: MainActivity,
    show: Boolean,
    showRootOption: Boolean = false,
    onChooseRoot: (() -> Unit)? = null,
    onDismiss: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    var mode by remember(show) { mutableIntStateOf(0) }
    var host by remember(show) { mutableStateOf("127.0.0.1") }
    var pairPort by remember(show) { mutableStateOf("") }
    var pairCode by remember(show) { mutableStateOf("") }
    var connectPort by remember(show) { mutableStateOf("") }
    var hostEdited by remember(show) { mutableStateOf(false) }
    var pairEdited by remember(show) { mutableStateOf(false) }
    var connectEdited by remember(show) { mutableStateOf(false) }
    var discovery by remember(show) { mutableStateOf("正在查找无线调试服务…") }
    var status by remember(show) { mutableStateOf("") }
    var working by remember(show) { mutableStateOf(false) }
    var shizukuRev by remember(show) { mutableIntStateOf(0) }
    var autoActivateShizuku by remember(show) { mutableStateOf(ShizukuBootstrap.isAutoActivateEnabled(activity)) }

    LaunchedEffect(show) {
        if (!show) return@LaunchedEffect
        val detectedIp = withContext(Dispatchers.IO) { AdbBootstrap.getLocalIpv4() }
        if (!hostEdited && detectedIp.isNotBlank()) {
            host = detectedIp
        }
    }

    val shizukuListener = remember(show) {
        object : ShizukuBootstrap.Listener {
            override fun onStep(message: String) { status = message }
            override fun onResult(success: Boolean, message: String) {
                working = false
                status = message
                shizukuRev++
                if (success) {
                    scope.launch {
                        val connected = withContext(Dispatchers.IO) { BridgeClient.getStatus().connected }
                        if (connected) {
                            AdbBootstrap.cancelPairingNotification(activity)
                            onDismiss()
                        }
                    }
                }
            }
        }
    }

    DisposableEffect(show) {
        if (show) {
            ShizukuBootstrap.bindUiCallbacks(
                onStateChanged = { shizukuRev++ },
                onPermissionResult = { granted ->
                    shizukuRev++
                    if (granted) {
                        status = "Shizuku 授权成功，正在自动启动后台服务…"
                        if (!working) {
                            working = true
                            ShizukuBootstrap.activateAsync(activity, shizukuListener)
                        }
                    } else {
                        status = "Shizuku 授权未通过，可在 Shizuku 应用内手动授权 Midex。"
                    }
                },
            )
        }
        onDispose { if (show) ShizukuBootstrap.unbindUiCallbacks() }
    }

    DisposableEffect(show, mode) {
        if (show && mode == 1) {
            AdbBootstrap.startDiscovery(activity) { state ->
                val pair = if (state.pairingPort > 0) "${state.pairingHost}:${state.pairingPort}" else "未开启配对弹窗"
                val connection = if (state.connectPort > 0) "${state.connectHost}:${state.connectPort}" else "待检测"
                discovery = "配对  $pair\n连接  $connection"
                val bestHost = state.pairingHost.ifEmpty { state.connectHost }
                if (!hostEdited && bestHost.isNotEmpty()) host = bestHost
                if (!pairEdited && state.pairingPort > 0) pairPort = state.pairingPort.toString()
                if (!connectEdited && state.connectPort > 0) connectPort = state.connectPort.toString()
            }
        }
        onDispose { if (show && mode == 1) AdbBootstrap.stopDiscovery() }
    }

    val shizukuAlive = remember(show, shizukuRev) { ShizukuBootstrap.isBinderAlive() }
    val shizukuPreV11 = remember(show, shizukuRev) { ShizukuBootstrap.isPreV11() }
    val shizukuGranted = remember(show, shizukuRev) { ShizukuBootstrap.isPermissionGranted() }
    val shizukuRationale = remember(show, shizukuRev) { ShizukuBootstrap.shouldShowRationale() }
    val shizukuInstalled = remember(show, shizukuRev) { ShizukuBootstrap.isShizukuInstalled(activity) }
    val shizukuSummary = remember(show, shizukuRev) { ShizukuBootstrap.buildStateSummary(activity) }

    val listener = remember(show) {
        object : AdbBootstrap.ProgressListener {
            override fun onStep(message: String) { status = message }
            override fun onResult(success: Boolean, message: String) {
                working = false
                status = message
                if (success) {
                    scope.launch {
                        val connected = withContext(Dispatchers.IO) { BridgeClient.getStatus().connected }
                        if (connected) {
                            AdbBootstrap.cancelPairingNotification(activity)
                            onDismiss()
                        }
                    }
                }
            }
        }
    }

    val colors = MiuixTheme.colorScheme
    val directPrimary = pairPort.isBlank() && pairCode.isBlank() && connectPort.isNotBlank()
    val hasRootEntry = showRootOption && onChooseRoot != null

    val dialogTitle = when {
        mode == 0 && hasRootEntry -> "激活 Midex"
        mode == 3 -> "Shizuku 激活"
        else -> "ADB 激活"
    }
    val dialogSummary = when {
        mode == 0 && hasRootEntry ->
            "支持 Root 授权、Shizuku / Sui 一键激活、无线调试或电脑 ADB。"
        mode == 3 ->
            "通过已运行的 Shizuku 或 Sui 免配对码启动 Midex 守护进程。"
        else ->
            "使用 Shizuku、无线调试或电脑 ADB 启动 Midex。设备重启后需重新激活。"
    }

    WindowDialog(
        show = show,
        title = dialogTitle,
        summary = dialogSummary,
        onDismissRequest = onDismiss,
    ) {
        val scroll = key(mode) { rememberScrollState() }
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 420.dp)
                    .verticalScroll(scroll)
                    .padding(top = 6.dp, bottom = 4.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                when (mode) {
                    0 -> {
                        Card(
                            colors = CardDefaults.defaultColors(color = colors.surfaceContainerHigh),
                        ) {
                            if (hasRootEntry) {
                                ArrowPreference(
                                    title = "Root 设备激活",
                                    summary = "通过 KernelSU / Magisk / APatch 授权引导并激活",
                                    startAction = {
                                        Icon(
                                            painter = painterResource(R.drawable.ic_shield),
                                            contentDescription = null,
                                            modifier = Modifier.padding(end = 4.dp).size(22.dp),
                                            tint = colors.primary,
                                        )
                                    },
                                    onClick = { onChooseRoot() },
                                )
                            }
                            ArrowPreference(
                                title = "Shizuku / Sui 一键激活",
                                summary = when {
                                    shizukuAlive && !shizukuPreV11 && shizukuGranted -> "已运行并授权，点击免配对码一键激活"
                                    shizukuAlive && !shizukuPreV11 -> "Shizuku 运行中，点击授权并激活"
                                    shizukuInstalled -> "已安装 Shizuku，需先启动服务"
                                    else -> "支持 Shizuku / Sui 免配对码启动后台服务"
                                },
                                startAction = {
                                    Icon(
                                        painter = painterResource(R.drawable.ic_zap),
                                        contentDescription = null,
                                        modifier = Modifier.padding(end = 4.dp).size(22.dp),
                                        tint = if (shizukuAlive && !shizukuPreV11) colors.primary else colors.onSurface,
                                    )
                                },
                                onClick = {
                                    status = ""
                                    mode = 3
                                },
                            )
                            ArrowPreference(
                                title = "无线调试",
                                summary = "免电脑在本机配对并启动后台服务",
                                startAction = {
                                    Icon(
                                        painter = painterResource(R.drawable.ic_plug),
                                        contentDescription = null,
                                        modifier = Modifier.padding(end = 4.dp).size(22.dp),
                                        tint = colors.onSurface,
                                    )
                                },
                                onClick = { mode = 1 },
                            )
                            ArrowPreference(
                                title = "电脑 ADB 命令",
                                summary = "通过 USB 或无线 ADB 在电脑执行命令",
                                startAction = {
                                    Icon(
                                        painter = painterResource(R.drawable.ic_terminal),
                                        contentDescription = null,
                                        modifier = Modifier.padding(end = 4.dp).size(22.dp),
                                        tint = colors.onSurface,
                                    )
                                },
                                onClick = { mode = 2 },
                            )
                        }
                    }

                    1 -> {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(14.dp))
                                .background(colors.surfaceContainerHigh)
                                .padding(horizontal = 14.dp, vertical = 10.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            Text(
                                text = "自动发现",
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Medium,
                                color = colors.onSurfaceVariantSummary,
                            )
                            Text(
                                text = discovery,
                                fontSize = 12.5.sp,
                                fontFamily = FontFamily.Monospace,
                                color = colors.onSurface,
                            )
                        }
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            TextButton(
                                text = "打开无线调试",
                                modifier = Modifier.weight(1f),
                                insideMargin = PaddingValues(horizontal = 10.dp, vertical = 11.dp),
                                onClick = {
                                    activity.ensureNotifPermAndShowPairNotif()
                                    try {
                                        activity.startActivity(Intent(Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS))
                                    } catch (_: Exception) {
                                        activity.startActivity(Intent(Settings.ACTION_SETTINGS))
                                    }
                                },
                            )
                            TextButton(
                                text = "发送配对通知",
                                modifier = Modifier.weight(1f),
                                insideMargin = PaddingValues(horizontal = 10.dp, vertical = 11.dp),
                                onClick = {
                                    activity.ensureNotifPermAndShowPairNotif()
                                    Toast.makeText(activity, "请在通知中输入配对码", Toast.LENGTH_SHORT).show()
                                },
                            )
                        }
                        TextField(
                            value = host,
                            onValueChange = { host = it; hostEdited = true },
                            label = "本机 IP 地址",
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth(),
                        )
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            TextField(
                                value = pairPort,
                                onValueChange = { pairPort = it; pairEdited = true },
                                label = "配对端口",
                                singleLine = true,
                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                                modifier = Modifier.weight(1f),
                            )
                            TextField(
                                value = pairCode,
                                onValueChange = { pairCode = it },
                                label = "6 位配对码",
                                singleLine = true,
                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                                modifier = Modifier.weight(1f),
                            )
                        }
                        TextField(
                            value = connectPort,
                            onValueChange = { connectPort = it; connectEdited = true },
                            label = "连接端口",
                            singleLine = true,
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                            modifier = Modifier.fillMaxWidth(),
                        )
                        Text(
                            text = "已配对设备可直接填写连接端口；也可通过通知栏快捷输入配对码。",
                            fontSize = 12.5.sp,
                            color = colors.onSurfaceVariantSummary,
                        )
                        if (status.isNotEmpty()) {
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(12.dp))
                                    .background(colors.surfaceContainerHigh)
                                    .padding(horizontal = 12.dp, vertical = 8.dp),
                            ) {
                                Text(status, fontSize = 13.sp, color = colors.onSurface)
                            }
                        }
                        TextButton(
                            text = if (working) "正在处理…" else "配对并激活",
                            enabled = !working,
                            colors = if (directPrimary) ButtonDefaults.textButtonColors()
                            else ButtonDefaults.textButtonColorsPrimary(),
                            modifier = Modifier.fillMaxWidth(),
                            onClick = {
                                working = true
                                status = "正在配对并启动服务…"
                                AdbBootstrap.pairAndBootstrapAsync(
                                    activity,
                                    host.trim(),
                                    pairPort.toIntOrNull() ?: 0,
                                    pairCode.trim(),
                                    host.trim(),
                                    connectPort.toIntOrNull() ?: 0,
                                    listener,
                                )
                            },
                        )
                        TextButton(
                            text = "已配对，直接连接",
                            enabled = !working,
                            colors = if (directPrimary) ButtonDefaults.textButtonColorsPrimary()
                            else ButtonDefaults.textButtonColors(),
                            modifier = Modifier.fillMaxWidth(),
                            onClick = {
                                working = true
                                status = "正在连接并启动服务…"
                                AdbBootstrap.connectAndBootstrapAsync(
                                    activity,
                                    host.trim(),
                                    connectPort.toIntOrNull() ?: 0,
                                    listener,
                                )
                            },
                        )
                    }

                    3 -> {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(14.dp))
                                .background(colors.surfaceContainerHigh)
                                .padding(horizontal = 14.dp, vertical = 12.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            Text(
                                text = "服务状态",
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Medium,
                                color = colors.onSurfaceVariantSummary,
                            )
                            Text(
                                text = shizukuSummary,
                                fontSize = 13.5.sp,
                                color = colors.onSurface,
                            )
                        }
                        Card(
                            colors = CardDefaults.defaultColors(color = colors.surfaceContainerHigh),
                        ) {
                            SwitchPreference(
                                title = "启动时自动 Shizuku 激活",
                                summary = "已授权且后台未运行时，打开 Midex 自动拉起守护进程",
                                checked = autoActivateShizuku,
                                onCheckedChange = { checked ->
                                    autoActivateShizuku = checked
                                    ShizukuBootstrap.setAutoActivateEnabled(activity, checked)
                                },
                            )
                        }
                        if (status.isNotEmpty()) {
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(12.dp))
                                    .background(colors.surfaceContainerHigh)
                                    .padding(horizontal = 12.dp, vertical = 8.dp),
                            ) {
                                Text(status, fontSize = 13.sp, color = colors.onSurface)
                            }
                        }
                        when {
                            shizukuAlive && !shizukuPreV11 && shizukuGranted -> {
                                TextButton(
                                    text = if (working) "正在通过 Shizuku 激活…" else "通过 Shizuku 一键激活",
                                    enabled = !working,
                                    colors = ButtonDefaults.textButtonColorsPrimary(),
                                    modifier = Modifier.fillMaxWidth(),
                                    onClick = {
                                        working = true
                                        status = "正在通过 Shizuku 启动守护进程…"
                                        ShizukuBootstrap.activateAsync(activity, shizukuListener)
                                    },
                                )
                            }
                            shizukuAlive && !shizukuPreV11 && !shizukuRationale -> {
                                TextButton(
                                    text = if (working) "正在等待授权…" else "授权 Shizuku 并激活",
                                    enabled = !working,
                                    colors = ButtonDefaults.textButtonColorsPrimary(),
                                    modifier = Modifier.fillMaxWidth(),
                                    onClick = {
                                        status = "请在系统弹窗中允许 Midex 使用 Shizuku…"
                                        val requested = ShizukuBootstrap.requestPermissionIfPossible()
                                        if (!requested) {
                                            status = "无法弹出授权请求，请打开 Shizuku 手动授权。"
                                            ShizukuBootstrap.openShizukuAppOrWebsite(activity)
                                        }
                                    },
                                )
                            }
                            else -> {
                                TextButton(
                                    text = if (shizukuInstalled) "打开 Shizuku" else "前往获取 Shizuku",
                                    enabled = !working,
                                    colors = ButtonDefaults.textButtonColorsPrimary(),
                                    modifier = Modifier.fillMaxWidth(),
                                    onClick = {
                                        ShizukuBootstrap.openShizukuAppOrWebsite(activity)
                                    },
                                )
                            }
                        }
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            if (shizukuAlive || shizukuInstalled) {
                                TextButton(
                                    text = "打开 Shizuku",
                                    enabled = !working,
                                    modifier = Modifier.weight(1f),
                                    onClick = { ShizukuBootstrap.openShizukuAppOrWebsite(activity) },
                                )
                            }
                            TextButton(
                                text = "刷新状态",
                                enabled = !working,
                                modifier = Modifier.weight(1f),
                                onClick = {
                                    shizukuRev++
                                    status = ShizukuBootstrap.buildStateSummary(activity)
                                },
                            )
                        }
                    }

                    else -> {
                        Text(
                            text = "在电脑通过 USB 或无线 ADB 连接本机后，复制并执行以下命令：",
                            fontSize = 13.5.sp,
                            color = colors.onSurface,
                        )
                        val command = remember { AdbBootstrap.buildPcAdbCommand() }
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(14.dp))
                                .background(colors.surfaceContainerHigh)
                                .padding(12.dp),
                        ) {
                            SelectionContainer {
                                Text(
                                    text = command,
                                    fontSize = 12.sp,
                                    fontFamily = FontFamily.Monospace,
                                    color = colors.onSurfaceVariantSummary,
                                )
                            }
                        }
                        TextButton(
                            text = "复制 ADB 激活命令",
                            colors = ButtonDefaults.textButtonColorsPrimary(),
                            modifier = Modifier.fillMaxWidth(),
                            onClick = {
                                val clipboard = activity.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                                clipboard?.setPrimaryClip(ClipData.newPlainText("midex_adb", command))
                                Toast.makeText(activity, "已复制命令到剪贴板", Toast.LENGTH_SHORT).show()
                            },
                        )
                        Text(
                            text = "命令执行成功后将自动关闭此窗口。",
                            fontSize = 12.5.sp,
                            color = colors.onSurfaceVariantSummary,
                        )
                    }
                }
            }

            if (mode == 0) {
                TextButton(text = "关闭", modifier = Modifier.fillMaxWidth(), onClick = onDismiss)
            } else {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    TextButton(
                        text = "更换方式",
                        modifier = Modifier.weight(1f),
                        onClick = { mode = 0 },
                    )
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
