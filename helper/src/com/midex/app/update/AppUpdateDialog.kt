package com.midex.app.update

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.midex.app.BuildConfig
import com.midex.app.MainActivity
import top.yukonga.miuix.kmp.basic.*
import top.yukonga.miuix.kmp.squircle.squircleBackground
import top.yukonga.miuix.kmp.theme.MiuixTheme
import top.yukonga.miuix.kmp.window.WindowDialog

@Composable
fun AppUpdateDialog(
    activity: MainActivity,
    show: Boolean,
    state: UpdateUiState,
    onDismiss: () -> Unit,
) {
    val colors = MiuixTheme.colorScheme
    var selectedRoute by remember(show) { mutableStateOf(AppUpdateManager.getDownloadRoute(activity)) }

    val title = when (state) {
        is UpdateUiState.Checking -> "检查更新"
        is UpdateUiState.UpToDate -> "已是最新版本"
        is UpdateUiState.UpdateAvailable -> "发现新版本 ${state.release.tagName}"
        is UpdateUiState.Downloading -> "正在下载 ${state.release.tagName}"
        is UpdateUiState.Verifying -> "正在校验安装包"
        is UpdateUiState.ReadyToInstall -> "更新已就绪"
        is UpdateUiState.Error -> "更新检查失败"
        UpdateUiState.Idle -> "应用更新"
    }

    val summary = when (state) {
        is UpdateUiState.UpdateAvailable ->
            "当前版本 v${BuildConfig.VERSION_NAME} → 新版本 v${state.release.versionName}" +
                if (state.release.apkSizeBytes > 0) " · ${AppUpdateManager.formatBytes(state.release.apkSizeBytes)}" else ""
        is UpdateUiState.ReadyToInstall ->
            "已通过 SHA-256 与包名校验，可安全安装 ${state.release.tagName}。"
        else -> null
    }

    WindowDialog(
        show = show,
        title = title,
        summary = summary,
        onDismissRequest = onDismiss,
    ) {
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            when (state) {
                UpdateUiState.Idle -> {
                    Text(
                        text = "当前版本 v${BuildConfig.VERSION_NAME}（${BuildConfig.VERSION_CODE}）。",
                        fontSize = 14.sp,
                        color = colors.onSurface,
                    )
                    TextButton(
                        text = "立即检查更新",
                        colors = ButtonDefaults.textButtonColorsPrimary(),
                        modifier = Modifier.fillMaxWidth(),
                        onClick = { AppUpdateManager.checkForUpdates(activity, manual = true) },
                    )
                    TextButton(text = "关闭", modifier = Modifier.fillMaxWidth(), onClick = onDismiss)
                }

                is UpdateUiState.Checking -> {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        InfiniteProgressIndicator(size = 18.dp)
                        Text(
                            text = "正在向 GitHub Releases 查询最新版本…",
                            fontSize = 14.sp,
                            color = colors.onSurface,
                        )
                    }
                    TextButton(text = "后台继续", modifier = Modifier.fillMaxWidth(), onClick = onDismiss)
                }

                is UpdateUiState.UpToDate -> {
                    Text(
                        text = if (state.note.isNotEmpty()) {
                            "${state.note}。当前安装版本为 v${state.currentVersion}。"
                        } else {
                            "当前版本 v${state.currentVersion} 已是最新（远端最新 v${state.latestVersion}）。"
                        },
                        fontSize = 14.sp,
                        color = colors.onSurface,
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        TextButton(
                            text = "Releases 页面",
                            modifier = Modifier.weight(1f),
                            onClick = { AppUpdateManager.openReleasesPage(activity) },
                        )
                        TextButton(
                            text = "关闭",
                            colors = ButtonDefaults.textButtonColorsPrimary(),
                            modifier = Modifier.weight(1f),
                            onClick = onDismiss,
                        )
                    }
                }

                is UpdateUiState.UpdateAvailable -> {
                    val notes = state.release.releaseNotes.ifBlank { "此版本未附带详细更新日志。" }
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 64.dp, max = 210.dp)
                            .squircleBackground(colors.surfaceContainerHigh, 14.dp)
                            .verticalScroll(rememberScrollState())
                            .padding(12.dp),
                    ) {
                        Text(
                            text = notes,
                            fontSize = 13.sp,
                            color = colors.onSurface,
                        )
                    }
                    Text(
                        text = "下载线路",
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Medium,
                        color = colors.onSurfaceVariantSummary,
                    )
                    val routes = remember { AppUpdateLogic.DownloadRoute.entries }
                    TabRow(
                        tabs = remember { routes.map { it.label } },
                        selectedTabIndex = routes.indexOf(selectedRoute).coerceAtLeast(0),
                        onTabSelected = { idx ->
                            val chosen = routes.getOrNull(idx) ?: return@TabRow
                            selectedRoute = chosen
                            AppUpdateManager.setDownloadRoute(activity, chosen)
                        },
                        modifier = Modifier.fillMaxWidth(),
                    )
                    TextButton(
                        text = "下载并校验更新",
                        colors = ButtonDefaults.textButtonColorsPrimary(),
                        modifier = Modifier.fillMaxWidth(),
                        onClick = { AppUpdateManager.startDownload(activity, state.release) },
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        TextButton(
                            text = "忽略此版本",
                            modifier = Modifier.weight(1f),
                            onClick = {
                                AppUpdateManager.ignoreRelease(activity, state.release.tagName)
                                onDismiss()
                            },
                        )
                        TextButton(
                            text = "浏览器查看",
                            modifier = Modifier.weight(1f),
                            onClick = { AppUpdateManager.openReleasesPage(activity, state.release.htmlUrl) },
                        )
                    }
                }

                is UpdateUiState.Downloading -> {
                    val progress = if (state.totalBytes > 0L) {
                        (state.downloadedBytes.toFloat() / state.totalBytes.toFloat()).coerceIn(0f, 1f)
                    } else null
                    val pctText = if (progress != null) "${(progress * 100).toInt()}%" else "下载中"
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Text(
                                text = "线路：${state.route.label}",
                                fontSize = 13.sp,
                                color = colors.onSurfaceVariantSummary,
                            )
                            Text(
                                text = "${AppUpdateManager.formatBytes(state.downloadedBytes)} / ${AppUpdateManager.formatBytes(state.totalBytes)} · $pctText",
                                fontSize = 13.sp,
                                fontFamily = FontFamily.Monospace,
                                color = colors.onSurface,
                            )
                        }
                        if (progress != null) {
                            LinearProgressIndicator(progress = { progress }, modifier = Modifier.fillMaxWidth())
                        } else {
                            LinearProgressIndicator(progress = null, modifier = Modifier.fillMaxWidth())
                        }
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        TextButton(
                            text = "取消下载",
                            modifier = Modifier.weight(1f),
                            onClick = { AppUpdateManager.cancelDownload() },
                        )
                        TextButton(
                            text = "后台下载",
                            modifier = Modifier.weight(1f),
                            onClick = onDismiss,
                        )
                    }
                }

                is UpdateUiState.Verifying -> {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        InfiniteProgressIndicator(size = 18.dp)
                        Text(
                            text = "正在核验 ${state.release.apkAssetName} 的 SHA-256 摘要与安装包信息…",
                            fontSize = 14.sp,
                            color = colors.onSurface,
                        )
                    }
                    TextButton(text = "隐藏窗口", modifier = Modifier.fillMaxWidth(), onClick = onDismiss)
                }

                is UpdateUiState.ReadyToInstall -> {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .squircleBackground(colors.surfaceContainerHigh, 12.dp)
                            .padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        Text(
                            text = "SHA-256 摘要已匹配",
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Medium,
                            color = colors.primary,
                        )
                        Text(
                            text = state.sha256,
                            fontSize = 11.5.sp,
                            fontFamily = FontFamily.Monospace,
                            color = colors.onSurfaceVariantSummary,
                        )
                    }
                    TextButton(
                        text = "立即安装",
                        colors = ButtonDefaults.textButtonColorsPrimary(),
                        modifier = Modifier.fillMaxWidth(),
                        onClick = { AppUpdateManager.installApk(activity, state.apkFile) },
                    )
                    TextButton(text = "稍后安装", modifier = Modifier.fillMaxWidth(), onClick = onDismiss)
                }

                is UpdateUiState.Error -> {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .squircleBackground(colors.surfaceContainerHigh, 12.dp)
                            .padding(12.dp),
                    ) {
                        Text(text = state.message, fontSize = 13.5.sp, color = colors.onSurface)
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        TextButton(
                            text = "重试",
                            colors = ButtonDefaults.textButtonColorsPrimary(),
                            modifier = Modifier.weight(1f),
                            onClick = {
                                val rel = state.release
                                if (rel != null) AppUpdateManager.startDownload(activity, rel)
                                else AppUpdateManager.checkForUpdates(activity, manual = true)
                            },
                        )
                        if (state.openReleasesFallback) {
                            TextButton(
                                text = "打开 Releases",
                                modifier = Modifier.weight(1f),
                                onClick = {
                                    AppUpdateManager.openReleasesPage(
                                        activity,
                                        state.release?.htmlUrl ?: AppUpdateLogic.GITHUB_RELEASES_PAGE,
                                    )
                                },
                            )
                        }
                    }
                    TextButton(text = "关闭", modifier = Modifier.fillMaxWidth(), onClick = onDismiss)
                }
            }
        }
    }
}
