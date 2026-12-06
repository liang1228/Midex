package com.midex.app.diagnostics

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.os.Build
import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.FileProvider
import com.midex.app.BridgeClient
import com.midex.app.BuildConfig
import com.midex.app.MainActivity
import com.midex.app.R
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import top.yukonga.miuix.kmp.basic.*
import top.yukonga.miuix.kmp.blur.layerBackdrop
import top.yukonga.miuix.kmp.blur.rememberLayerBackdrop
import top.yukonga.miuix.kmp.glass.GlassIconButton
import top.yukonga.miuix.kmp.glass.GlassTopAppBar
import top.yukonga.miuix.kmp.theme.MiuixTheme
import top.yukonga.miuix.kmp.utils.overScrollVertical
import top.yukonga.miuix.kmp.utils.scrollEndHaptic
import java.io.File
import java.io.FileOutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Immutable
private data class SanitizedAppLog(
    val seq: Long,
    val level: MidexLogLevel,
    val tag: String,
    val timestamp: String,
    val sanitizedMessage: String,
)

@Composable
internal fun DiagnosticsLogScreen(
    activity: MainActivity,
    status: BridgeClient.Status,
    runtime: BridgeClient.RuntimeInfo,
    wide: Boolean,
    glass: Boolean,
    onBack: () -> Unit,
) {
    val colors = MiuixTheme.colorScheme
    val scope = rememberCoroutineScope()
    val appEntries by MidexLogStore.entriesFlow.collectAsState()

    var sourceTab by remember { mutableIntStateOf(0) } // 0 = App, 1 = Daemon
    var levelTab by remember { mutableIntStateOf(0) } // 0 = All, 1 = Warn+, 2 = Error
    var query by remember { mutableStateOf("") }
    var daemonLogs by remember { mutableStateOf("") }
    var loadingDaemon by remember { mutableStateOf(false) }

    val minLevel = when (levelTab) {
        1 -> MidexLogLevel.WARN
        2 -> MidexLogLevel.ERROR
        else -> null
    }

    val refreshDaemonLogs: () -> Unit = {
        if (!loadingDaemon) {
            loadingDaemon = true
            scope.launch {
                val text = withContext(Dispatchers.IO) {
                    BridgeClient.getDaemonLogs(320)
                }
                daemonLogs = text
                loadingDaemon = false
            }
        }
    }

    LaunchedEffect(Unit) {
        refreshDaemonLogs()
    }

    var filteredAppEntries by remember { mutableStateOf<List<SanitizedAppLog>>(emptyList()) }
    LaunchedEffect(appEntries, minLevel, query) {
        filteredAppEntries = withContext(Dispatchers.Default) {
            DiagnosticSanitizer.filterEntries(appEntries, minLevel, query)
                .asReversed()
                .map { entry ->
                    SanitizedAppLog(
                        seq = entry.seq,
                        level = entry.level,
                        tag = entry.tag,
                        timestamp = entry.timestamp,
                        sanitizedMessage = DiagnosticSanitizer.sanitizeText(entry.message),
                    )
                }
        }
    }

    var filteredDaemonLines by remember { mutableStateOf<List<String>>(emptyList()) }
    LaunchedEffect(daemonLogs, query) {
        filteredDaemonLines = withContext(Dispatchers.Default) {
            val q = query.trim().lowercase(Locale.ROOT)
            daemonLogs.lineSequence()
                .map { DiagnosticSanitizer.sanitizeText(it.trimEnd()) }
                .filter { it.isNotBlank() && (q.isEmpty() || it.lowercase(Locale.ROOT).contains(q)) }
                .toList()
                .asReversed()
        }
    }

    val buildReportText: () -> String = {
        val ts = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(Date())
        val runtimeText = if (runtime.valid) {
            "${BridgeClient.hostModeLabel(runtime.hostModeName)} uid=${runtime.uid} pid=${runtime.pid} ver=${runtime.daemonVersion}"
        } else {
            "服务未连接"
        }
        val displayText = if (status.connected && status.extId > 0) {
            "extId=${status.extId} vdId=${status.vdId} ${status.physW}x${status.physH}@${status.physFps}Hz"
        } else {
            "未连接外接显示器"
        }
        DiagnosticSanitizer.buildSanitizedReport(
            appVersion = "v${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})",
            deviceSummary = "${Build.MANUFACTURER} ${Build.MODEL} · Android ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})",
            runtimeSummary = runtimeText,
            displaySummary = displayText,
            helperEntries = appEntries,
            daemonLogText = daemonLogs,
            generatedAtText = ts,
        )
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
                title = "运行日志与诊断",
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
                actions = {
                    GlassIconButton(
                        onClick = refreshDaemonLogs,
                        modifier = Modifier.padding(end = 12.dp),
                    ) {
                        Icon(
                            painter = painterResource(R.drawable.ic_refresh),
                            contentDescription = "刷新日志",
                            tint = colors.onSurface,
                            modifier = Modifier.size(19.dp),
                        )
                    }
                },
                scrollBehavior = scrollBehavior,
            )
        },
    ) { padding ->
        val direction = LocalLayoutDirection.current
        val contentPadding = PaddingValues(
            start = (if (wide) 24.dp else 12.dp) + padding.calculateStartPadding(direction),
            end = (if (wide) 24.dp else 12.dp) + padding.calculateEndPadding(direction),
            top = padding.calculateTopPadding() + 12.dp,
            bottom = padding.calculateBottomPadding() + 28.dp,
        )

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
                contentPadding = contentPadding,
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                item {
                    Card {
                        Column(
                            modifier = Modifier.fillMaxWidth().padding(14.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            TabRow(
                                tabs = listOf(
                                    "应用日志 (${appEntries.size})",
                                    "守护进程 (${filteredDaemonLines.size})",
                                ),
                                selectedTabIndex = sourceTab,
                                onTabSelected = { idx ->
                                    sourceTab = idx
                                    if (idx == 1) refreshDaemonLogs()
                                },
                                modifier = Modifier.fillMaxWidth(),
                            )
                            TextField(
                                value = query,
                                onValueChange = { query = it },
                                label = "过滤关键词或模块名",
                                singleLine = true,
                                modifier = Modifier.fillMaxWidth(),
                                leadingIcon = {
                                    Icon(
                                        painter = painterResource(R.drawable.ic_search),
                                        contentDescription = null,
                                        modifier = Modifier.padding(start = 14.dp, end = 6.dp).size(18.dp),
                                        tint = colors.onSurfaceVariantSummary,
                                    )
                                },
                                trailingIcon = if (query.isNotEmpty()) {
                                    {
                                        IconButton(onClick = { query = "" }) {
                                            Icon(
                                                painter = painterResource(R.drawable.ic_close),
                                                contentDescription = "清除",
                                                modifier = Modifier.size(18.dp),
                                                tint = colors.onSurfaceVariantSummary,
                                            )
                                        }
                                    }
                                } else null,
                            )
                            if (sourceTab == 0) {
                                TabRow(
                                    tabs = listOf("全部", "警告+", "仅错误"),
                                    selectedTabIndex = levelTab,
                                    onTabSelected = { levelTab = it },
                                    modifier = Modifier.fillMaxWidth(),
                                )
                            }
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                TextButton(
                                    text = "复制脱敏报告",
                                    colors = ButtonDefaults.textButtonColorsPrimary(),
                                    modifier = Modifier.weight(1f),
                                    insideMargin = PaddingValues(horizontal = 10.dp, vertical = 10.dp),
                                    onClick = {
                                        scope.launch {
                                            val report = withContext(Dispatchers.Default) { buildReportText() }
                                            val cm = activity.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                                            cm?.setPrimaryClip(ClipData.newPlainText("midex_diagnostics", report))
                                            Toast.makeText(activity, "已复制脱敏诊断报告到剪贴板", Toast.LENGTH_SHORT).show()
                                        }
                                    },
                                )
                                TextButton(
                                    text = "导出分享",
                                    modifier = Modifier.weight(1f),
                                    insideMargin = PaddingValues(horizontal = 10.dp, vertical = 10.dp),
                                    onClick = {
                                        scope.launch {
                                            val report = withContext(Dispatchers.Default) { buildReportText() }
                                            shareSanitizedReport(activity, report)
                                        }
                                    },
                                )
                            }
                            if (sourceTab == 0 && appEntries.isNotEmpty()) {
                                TextButton(
                                    text = "清空应用日志",
                                    modifier = Modifier.fillMaxWidth(),
                                    insideMargin = PaddingValues(horizontal = 10.dp, vertical = 9.dp),
                                    onClick = {
                                        MidexLogStore.clear()
                                        Toast.makeText(activity, "已清空应用侧内存日志", Toast.LENGTH_SHORT).show()
                                    },
                                )
                            }
                            Text(
                                text = "导出与复制报告会自动脱敏本地路径、配对码、令牌、MAC 与局域网 IP 后段。",
                                fontSize = 12.sp,
                                color = colors.onSurfaceVariantSummary,
                            )
                        }
                    }
                }

                if (sourceTab == 0) {
                    if (filteredAppEntries.isEmpty()) {
                        item {
                            Card {
                                Box(modifier = Modifier.fillMaxWidth().padding(18.dp)) {
                                    Text(
                                        text = if (appEntries.isEmpty()) "暂无应用侧运行日志。" else "当前筛选条件下没有匹配的日志。",
                                        fontSize = 13.5.sp,
                                        color = colors.onSurfaceVariantSummary,
                                    )
                                }
                            }
                        }
                    } else {
                        items(filteredAppEntries, key = { it.seq }) { entry ->
                            val badgeColor = when (entry.level) {
                                MidexLogLevel.ERROR -> Color(0xFFD93025)
                                MidexLogLevel.WARN -> Color(0xFFD97706)
                                MidexLogLevel.INFO -> colors.primary
                            }
                            Card {
                                Column(
                                    modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 10.dp),
                                    verticalArrangement = Arrangement.spacedBy(4.dp),
                                ) {
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically,
                                    ) {
                                        Text(
                                            text = "[${entry.level.code}/${entry.tag}]",
                                            fontSize = 12.sp,
                                            fontWeight = FontWeight.SemiBold,
                                            fontFamily = FontFamily.Monospace,
                                            color = badgeColor,
                                        )
                                        Text(
                                            text = entry.timestamp,
                                            fontSize = 11.5.sp,
                                            fontFamily = FontFamily.Monospace,
                                            color = colors.onSurfaceVariantSummary,
                                        )
                                    }
                                    Text(
                                        text = entry.sanitizedMessage,
                                        fontSize = 12.5.sp,
                                        fontFamily = FontFamily.Monospace,
                                        color = colors.onSurface,
                                    )
                                }
                            }
                        }
                    }
                } else {
                    if (loadingDaemon && filteredDaemonLines.isEmpty()) {
                        item {
                            Card {
                                Row(
                                    modifier = Modifier.fillMaxWidth().padding(18.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                                ) {
                                    InfiniteProgressIndicator(size = 18.dp)
                                    Text(
                                        text = "正在读取守护进程日志…",
                                        fontSize = 13.5.sp,
                                        color = colors.onSurfaceVariantSummary,
                                    )
                                }
                            }
                        }
                    } else if (filteredDaemonLines.isEmpty()) {
                        item {
                            Card {
                                Box(modifier = Modifier.fillMaxWidth().padding(18.dp)) {
                                    Text(
                                        text = if (status.connected) {
                                            "守护进程暂无匹配日志输出，点击右上角刷新重试。"
                                        } else {
                                            "守护进程未连接，无法拉取实时内存日志。请先通过 Shizuku、Root 或 ADB 激活服务。"
                                        },
                                        fontSize = 13.5.sp,
                                        color = colors.onSurfaceVariantSummary,
                                    )
                                }
                            }
                        }
                    } else {
                        itemsIndexed(filteredDaemonLines, key = { idx, _ -> "daemon_$idx" }) { _, line ->
                            Text(
                                text = line,
                                fontSize = 11.5.sp,
                                lineHeight = 16.sp,
                                fontFamily = FontFamily.Monospace,
                                color = colors.onSurface,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 8.dp),
                            )
                        }
                    }
                }
            }
        }
    }
}

private suspend fun shareSanitizedReport(activity: MainActivity, report: String) {
    val file = withContext(Dispatchers.IO) {
        try {
            val dir = File(activity.cacheDir, "logs").apply { mkdirs() }
            dir.listFiles()?.forEach { runCatching { it.delete() } }
            val stamp = SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(Date())
            val out = File(dir, "midex-diagnostics-$stamp.txt")
            FileOutputStream(out).use { it.write(report.toByteArray(Charsets.UTF_8)) }
            out
        } catch (_: Throwable) {
            null
        }
    }
    try {
        if (file != null && file.isFile) {
            val uri = FileProvider.getUriForFile(activity, "${activity.packageName}.fileprovider", file)
            val intent = Intent(Intent.ACTION_SEND).apply {
                type = "text/plain"
                putExtra(Intent.EXTRA_SUBJECT, "Midex 脱敏诊断报告")
                putExtra(Intent.EXTRA_STREAM, uri)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            activity.startActivity(Intent.createChooser(intent, "分享脱敏诊断报告"))
        } else {
            val intent = Intent(Intent.ACTION_SEND).apply {
                type = "text/plain"
                putExtra(Intent.EXTRA_SUBJECT, "Midex 脱敏诊断报告")
                putExtra(Intent.EXTRA_TEXT, report)
            }
            activity.startActivity(Intent.createChooser(intent, "分享脱敏诊断报告"))
        }
    } catch (t: Throwable) {
        Toast.makeText(activity, "分享失败：${t.message}", Toast.LENGTH_SHORT).show()
    }
}
