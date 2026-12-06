package com.midex.app.ui.apps

import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.midex.app.BridgeClient
import com.midex.app.BridgeService
import com.midex.app.DesktopTaskbar
import com.midex.app.MainActivity
import com.midex.app.MidexStatusTag
import com.midex.app.R
import com.midex.app.data.AppCatalogEntry
import com.midex.app.data.AppCatalogRepository
import com.midex.app.ui.ConsoleSnapshot
import com.midex.app.ui.components.ActionRow
import com.midex.app.ui.components.CheckIcon
import com.midex.app.ui.components.InfoRow
import com.midex.app.ui.components.RowIcon
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import top.yukonga.miuix.kmp.basic.*
import top.yukonga.miuix.kmp.blur.Backdrop
import top.yukonga.miuix.kmp.glass.GlassBottomSheet
import top.yukonga.miuix.kmp.preference.SwitchPreference
import top.yukonga.miuix.kmp.squircle.squircleBackground
import top.yukonga.miuix.kmp.squircle.squircleClip
import top.yukonga.miuix.kmp.theme.MiuixTheme
import top.yukonga.miuix.kmp.window.WindowDialog

@Composable
internal fun AppsTab(
    activity: MainActivity,
    snapshot: ConsoleSnapshot,
    loadIcons: Boolean,
    sheetBackdrop: Backdrop?,
    contentPadding: PaddingValues,
    modifier: Modifier,
    onShowMessage: (String) -> Unit,
) {
    val colors = MiuixTheme.colorScheme
    val scope = rememberCoroutineScope()
    val catalogEntries by AppCatalogRepository.entriesFlow.collectAsState()
    val visibleCatalog = remember(catalogEntries, activity.packageName) {
        catalogEntries.filterNot { it.pkg == activity.packageName }
    }
    val loaded = AppCatalogRepository.isLoaded() || visibleCatalog.isNotEmpty()

    var query by rememberSaveable { mutableStateOf("") }
    var filterTab by rememberSaveable { mutableIntStateOf(0) } // 0=All, 1=Custom, 2=Pinned
    var selected by remember { mutableStateOf<AppCatalogEntry?>(null) }
    var overrides by remember { mutableStateOf(snapshot.modes) }
    var reset by remember { mutableStateOf(false) }

    val desktopPrefs = remember { activity.getSharedPreferences("desktop", Context.MODE_PRIVATE) }
    var taskbarPins by remember { mutableStateOf(DesktopTaskbar.pinPackages(activity).toSet()) }
    var desktopShortcuts by remember {
        mutableStateOf(readDesktopShortcuts(activity, desktopPrefs))
    }

    DisposableEffect(desktopPrefs) {
        val listener = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
            if (key == DesktopTaskbar.TASKBAR_PINS) {
                taskbarPins = DesktopTaskbar.pinPackages(activity).toSet()
            } else if (key == "shortcuts") {
                desktopShortcuts = readDesktopShortcuts(activity, desktopPrefs)
            }
        }
        desktopPrefs.registerOnSharedPreferenceChangeListener(listener)
        onDispose { desktopPrefs.unregisterOnSharedPreferenceChangeListener(listener) }
    }

    LaunchedEffect(snapshot.modes) { overrides = snapshot.modes }

    val customCount = remember(overrides) { overrides.count { it.value != 0 } }
    val pinnedCount = remember(visibleCatalog, taskbarPins, desktopShortcuts) {
        visibleCatalog.count { it.pkg in taskbarPins || it.pkg in desktopShortcuts }
    }
    val filtered = remember(visibleCatalog, query, filterTab, overrides, taskbarPins, desktopShortcuts) {
        val byQuery = AppCatalogRepository.filterEntries(visibleCatalog, query)
        when (filterTab) {
            1 -> byQuery.filter { (overrides[it.pkg] ?: 0) != 0 }
            2 -> byQuery.filter { it.pkg in taskbarPins || it.pkg in desktopShortcuts }
            else -> byQuery
        }
    }

    LazyVerticalGrid(
        columns = GridCells.Adaptive(360.dp),
        modifier = modifier,
        overscrollEffect = null,
        contentPadding = contentPadding,
        verticalArrangement = Arrangement.spacedBy(12.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item(key = "apps_search", span = { GridItemSpan(maxLineSpan) }) {
            TextField(
                value = query,
                onValueChange = { query = it },
                label = "搜索应用名称、拼音首字母或包名",
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
                leadingIcon = {
                    Icon(
                        painterResource(R.drawable.ic_search),
                        contentDescription = null,
                        modifier = Modifier.padding(start = 16.dp, end = 8.dp).size(20.dp),
                        tint = colors.onSurfaceVariantSummary,
                    )
                },
                trailingIcon = if (query.isNotEmpty()) {
                    {
                        IconButton(
                            onClick = { query = "" },
                            modifier = Modifier.padding(end = 4.dp),
                        ) {
                            Icon(
                                painterResource(R.drawable.ic_close),
                                contentDescription = "清除搜索",
                                modifier = Modifier.size(18.dp),
                                tint = colors.onSurfaceVariantSummary,
                            )
                        }
                    }
                } else null,
            )
        }
        item(key = "apps_tabs", span = { GridItemSpan(maxLineSpan) }) {
            TabRow(
                tabs = listOf(
                    "全部 (${visibleCatalog.size})",
                    "已自定义 ($customCount)",
                    "已固定 ($pinnedCount)",
                ),
                selectedTabIndex = filterTab,
                onTabSelected = { filterTab = it },
                modifier = Modifier.fillMaxWidth(),
            )
        }
        item(key = "apps_summary", span = { GridItemSpan(maxLineSpan) }) {
            Card {
                InfoRow(
                    R.drawable.ic_window,
                    "分应用显示模式与快捷固定",
                    if (snapshot.status.connected) {
                        "$customCount 个独立显示策略 · $pinnedCount 个外屏固定应用"
                    } else {
                        "激活服务后可配置应用显示策略；固定快捷方式可随时调整"
                    },
                )
                ActionRow(
                    R.drawable.ic_refresh,
                    "重置所有应用策略",
                    enabled = snapshot.status.connected && customCount > 0,
                    onClick = { reset = true },
                )
            }
        }
        if (!loaded) {
            items(5, key = { "skeleton_$it" }, span = { GridItemSpan(maxLineSpan) }) {
                AppSkeletonCard()
            }
        } else if (filtered.isEmpty()) {
            item(key = "apps_empty", span = { GridItemSpan(maxLineSpan) }) {
                Card {
                    InfoRow(
                        R.drawable.ic_info,
                        when {
                            query.isNotEmpty() -> "未找到匹配的应用"
                            filterTab == 1 -> "暂无自定义策略的应用"
                            filterTab == 2 -> "暂无已固定到外屏的应用"
                            else -> "未读取到可启动的应用"
                        },
                        if (query.isNotEmpty()) "支持中文、全拼、首字母和包名搜索" else "切换到「全部」可为任意应用配置模式或固定到外屏",
                    )
                }
            }
        } else {
            items(filtered, key = { it.pkg }) { app ->
                val mode = overrides[app.pkg] ?: 0
                val modeLabel = BridgeClient.appModeLabel(mode)
                val pinnedHere = app.pkg in taskbarPins || app.pkg in desktopShortcuts
                Card {
                    BasicComponent(
                        startAction = {
                            AppIconBadge(activity = activity, pkg = app.pkg, name = app.label, loadIcons = loadIcons)
                        },
                        endActions = {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                if (pinnedHere) {
                                    MidexStatusTag(
                                        label = "固定",
                                        backgroundColor = colors.surfaceContainerHigh,
                                        contentColor = colors.onSurfaceVariantSummary,
                                    )
                                }
                                if (mode != 0) {
                                    MidexStatusTag(
                                        label = modeLabel,
                                        backgroundColor = colors.primaryContainer,
                                        contentColor = colors.onPrimaryContainer,
                                    )
                                } else {
                                    Text(
                                        text = modeLabel,
                                        modifier = Modifier.widthIn(max = 84.dp),
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        fontSize = 12.sp,
                                        color = colors.onSurfaceVariantSummary,
                                    )
                                }
                            }
                        },
                        onClick = { selected = app },
                    ) {
                        Text(
                            app.label,
                            fontSize = MiuixTheme.textStyles.headline1.fontSize,
                            fontWeight = FontWeight.Medium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            app.pkg,
                            fontSize = MiuixTheme.textStyles.body2.fontSize,
                            color = colors.onSurfaceVariantSummary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
        }
    }

    val activeApp = selected
    val currentSelectedMode = activeApp?.let { overrides[it.pkg] ?: 0 } ?: 0
    val isPinnedTaskbar = activeApp != null && activeApp.pkg in taskbarPins
    val isPinnedDesktop = activeApp != null && activeApp.pkg in desktopShortcuts

    GlassBottomSheet(
        show = activeApp != null,
        onDismissRequest = { selected = null },
        backdrop = sheetBackdrop,
        title = activeApp?.label,
    ) {
        if (activeApp != null) {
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
                        .heightIn(max = 440.dp)
                        .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    SmallTitle("窗口显示模式")
                    Card {
                        listOf("跟随系统默认", "强制横屏全屏", "竖屏居中兼容", "自由小窗模式").forEachIndexed { mode, label ->
                            BasicComponent(
                                title = label,
                                enabled = snapshot.status.connected,
                                endActions = { if (currentSelectedMode == mode) CheckIcon() },
                                onClick = {
                                    selected = null
                                    scope.launch {
                                        val ok = withContext(Dispatchers.IO) { BridgeClient.setAppMode(activeApp.pkg, mode, true) }
                                        if (ok) overrides = overrides + (activeApp.pkg to mode)
                                        onShowMessage(if (ok) "已更新「${activeApp.label}」显示模式" else "设置失败，请检查后台服务")
                                        BridgeService.refreshFromReceiver(activity)
                                    }
                                },
                            )
                        }
                    }
                    SmallTitle("外屏快捷固定")
                    Card {
                        SwitchPreference(
                            checked = isPinnedTaskbar,
                            onCheckedChange = { pinned ->
                                DesktopTaskbar.setPinned(activity, activeApp.pkg, pinned)
                                taskbarPins = DesktopTaskbar.pinPackages(activity).toSet()
                                onShowMessage(if (pinned) "已固定到底栏" else "已从底栏取消固定")
                            },
                            title = "固定到外屏底栏",
                            summary = "在外接屏任务栏常驻该应用图标",
                            startAction = { RowIcon(R.drawable.ic_layers) },
                        )
                        SwitchPreference(
                            checked = isPinnedDesktop,
                            onCheckedChange = { pinned ->
                                val next = desktopShortcuts.toMutableSet()
                                if (pinned) next.add(activeApp.pkg) else next.remove(activeApp.pkg)
                                desktopPrefs.edit().putStringSet("shortcuts", next).apply()
                                desktopShortcuts = next
                                activity.sendBroadcast(Intent("com.midex.app.STATE_SYNC").setPackage(activity.packageName))
                                onShowMessage(if (pinned) "已添加到外屏桌面" else "已从外屏桌面移除")
                            },
                            title = "添加到外屏桌面",
                            summary = "在扩展桌面左侧快捷栏显示图标",
                            startAction = { RowIcon(R.drawable.ic_home) },
                        )
                    }
                }
                TextButton(text = "完成", onClick = { selected = null }, modifier = Modifier.fillMaxWidth())
            }
        }
    }

    WindowDialog(
        show = reset,
        title = "重置所有应用",
        summary = "清除自定义显示策略，恢复为跟随系统默认。",
        onDismissRequest = { reset = false },
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            TextButton(text = "取消", onClick = { reset = false }, modifier = Modifier.weight(1f))
            TextButton(
                text = "重置",
                colors = ButtonDefaults.textButtonColorsPrimary(),
                onClick = {
                    reset = false
                    scope.launch {
                        val ok = withContext(Dispatchers.IO) { BridgeClient.resetAllAppModes() }
                        if (ok) overrides = emptyMap()
                        onShowMessage(if (ok) "已重置所有应用策略" else "重置失败，请检查后台服务")
                        BridgeService.refreshFromReceiver(activity)
                    }
                },
                modifier = Modifier.weight(1f),
            )
        }
    }
}

@Composable
private fun AppIconBadge(
    activity: MainActivity,
    pkg: String,
    name: String,
    loadIcons: Boolean,
) {
    val colors = MiuixTheme.colorScheme
    val icon by produceState<ImageBitmap?>(
        initialValue = AppCatalogRepository.getIconBitmapIfCached(pkg),
        key1 = pkg,
        key2 = loadIcons,
    ) {
        if (value == null && loadIcons) {
            value = AppCatalogRepository.loadIconBitmap(activity, pkg)
        }
    }
    if (icon != null) {
        Image(
            bitmap = icon!!,
            contentDescription = name,
            modifier = Modifier
                .padding(end = 6.dp)
                .size(40.dp)
                .squircleClip(11.dp),
        )
    } else {
        Box(
            modifier = Modifier
                .padding(end = 6.dp)
                .size(40.dp)
                .squircleBackground(colors.surfaceContainerHigh, 11.dp),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                painter = painterResource(R.drawable.ic_apps),
                contentDescription = null,
                modifier = Modifier.size(19.dp),
                tint = colors.onSurfaceVariantSummary,
            )
        }
    }
}

@Composable
private fun AppSkeletonCard() {
    val shimmer = MiuixTheme.colorScheme.surfaceContainerHigh
    Card {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Box(Modifier.size(40.dp).squircleBackground(shimmer, 11.dp))
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Box(Modifier.fillMaxWidth(0.45f).height(14.dp).squircleBackground(shimmer, 5.dp))
                Box(Modifier.fillMaxWidth(0.72f).height(11.dp).squircleBackground(shimmer, 5.dp))
            }
        }
    }
}

private fun readDesktopShortcuts(context: Context, prefs: SharedPreferences): Set<String> {
    val saved = prefs.getStringSet("shortcuts", null)
    return saved?.toSet() ?: AppCatalogRepository.getFavoritePackages(context).toSet()
}
