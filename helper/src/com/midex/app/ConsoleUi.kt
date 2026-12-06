package com.midex.app

import android.app.NotificationManager
import android.provider.Settings
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.res.vectorResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import com.midex.app.bootstrap.ShizukuBootstrap
import com.midex.app.data.AppCatalogRepository
import com.midex.app.diagnostics.AppHealthChecks
import com.midex.app.diagnostics.DiagnosticsLogScreen
import com.midex.app.diagnostics.MidexLogStore
import com.midex.app.ui.ConsoleSnapshot
import com.midex.app.ui.PermissionSnapshot
import com.midex.app.ui.apps.AppsTab
import com.midex.app.ui.display.DisplayTab
import com.midex.app.ui.home.HomeTab
import com.midex.app.ui.settings.settingsTab
import com.midex.app.update.AppUpdateDialog
import com.midex.app.update.AppUpdateManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import top.yukonga.miuix.kmp.basic.*
import top.yukonga.miuix.kmp.blur.layerBackdrop
import top.yukonga.miuix.kmp.blur.rememberLayerBackdrop
import top.yukonga.miuix.kmp.glass.GlassNavigationBar
import top.yukonga.miuix.kmp.glass.GlassNavigationItem
import top.yukonga.miuix.kmp.glass.GlassTopAppBar
import top.yukonga.miuix.kmp.theme.MiuixTheme
import top.yukonga.miuix.kmp.utils.overScrollVertical
import top.yukonga.miuix.kmp.utils.scrollEndHaptic
import kotlin.math.sqrt

object ConsoleUi {
    @JvmStatic
    fun show(activity: MainActivity) {
        activity.enableEdgeToEdge()
        activity.setContent {
            val prefs = remember { consolePrefs(activity) }
            var colorMode by remember {
                mutableStateOf(AppColorMode.fromPref(prefs.getInt(PREF_COLOR_MODE, 0)))
            }
            MidexTheme(activity = activity, colorMode = colorMode) {
                Console(
                    activity = activity,
                    colorMode = colorMode,
                    onColorModeChange = { next ->
                        colorMode = next
                        prefs.edit().putInt(PREF_COLOR_MODE, next.prefValue).apply()
                    },
                )
            }
        }
    }
}

private const val ROOT_MODE = "rootMode"

@Composable
private fun Console(
    activity: MainActivity,
    colorMode: AppColorMode,
    onColorModeChange: (AppColorMode) -> Unit,
) {
    val scope = rememberCoroutineScope()
    val snackbarHostState = remember { SnackbarHostState() }
    val showMessage: (String) -> Unit = remember(scope, snackbarHostState) {
        { msg ->
            scope.launch {
                snackbarHostState.newestSnackbarData()?.dismiss()
                snackbarHostState.showSnackbar(msg, duration = SnackbarDuration.Short)
            }
        }
    }

    var driver by rememberSaveable { mutableStateOf(false) }
    var logsScreen by rememberSaveable { mutableStateOf(false) }
    var driverJson by remember { mutableStateOf<String?>(null) }
    val preferences = remember { consolePrefs(activity) }
    val updateState by AppUpdateManager.state.collectAsState()
    var updateDialogOpen by remember { mutableStateOf(false) }
    var updateDialogMounted by remember { mutableStateOf(false) }
    val openUpdateDialog = {
        updateDialogMounted = true
        updateDialogOpen = true
    }
    var glass by remember { mutableStateOf(preferences.getBoolean(PREF_LIQUID_GLASS, true)) }
    var rootPreference by remember {
        mutableStateOf(
            if (preferences.contains(ROOT_MODE)) preferences.getBoolean(ROOT_MODE, false) else null,
        )
    }
    var hasRoot by remember { mutableStateOf(RootBootstrap.hasVerifiedRoot()) }
    var checkingAccess by remember { mutableStateOf(false) }
    val checkAccess = {
        checkingAccess = true
        RootBootstrap.checkRootAccessAsync { granted ->
            hasRoot = granted
            checkingAccess = false
            if (!granted && !activity.isDestroyed) {
                showMessage("未获得额外权限，可继续使用 ADB 或 Shizuku 激活")
            }
        }
    }
    var snapshot by remember { mutableStateOf(ConsoleSnapshot()) }
    var permissions by remember { mutableStateOf(PermissionSnapshot()) }
    var health by remember { mutableStateOf(AppHealthChecks.HealthSnapshot()) }
    var refreshing by remember { mutableStateOf(false) }
    val refreshSignal = remember { Channel<Unit>(Channel.CONFLATED) }

    val fixHardKeyboardIme: () -> Unit = {
        scope.launch {
            val ok = withContext(Dispatchers.IO) { BridgeClient.disableShowImeWithHardKeyboard() }
            if (ok) {
                MidexLogStore.i("Health", "已一键关闭 show_ime_with_hard_keyboard")
                showMessage("已关闭实体键盘屏幕键盘选项，外屏打字即刻恢复")
                health = withContext(Dispatchers.IO) { AppHealthChecks.inspect(activity) }
            } else {
                Toast.makeText(activity, "服务未连接或无权写入，请到系统实体键盘设置中手动关闭", Toast.LENGTH_LONG).show()
                AppHealthChecks.openHardKeyboardSettings(activity)
            }
        }
    }
    val rootMode = hasRoot && rootPreference != false
    var activationOpen by remember { mutableStateOf(false) }
    var activationMounted by remember { mutableStateOf(false) }
    var activationShowRoot by remember { mutableStateOf(true) }
    var rootActivationOpen by remember { mutableStateOf(false) }
    var rootActivationMounted by remember { mutableStateOf(false) }
    var autostartOpen by remember { mutableStateOf(false) }
    var autostartMounted by remember { mutableStateOf(false) }

    val activateAdb = {
        activationShowRoot = false
        activationMounted = true
        activationOpen = true
    }
    val activateChooser = {
        activationShowRoot = true
        activationMounted = true
        activationOpen = true
    }
    val activateRoot = {
        rootPreference = true
        preferences.edit().putBoolean(ROOT_MODE, true).apply()
        rootActivationMounted = true
        rootActivationOpen = true
    }
    val activate = if (rootMode) activateRoot else activateChooser

    val homeIcon = ImageVector.vectorResource(R.drawable.ic_home)
    val displayIcon = ImageVector.vectorResource(R.drawable.ic_display)
    val appsIcon = ImageVector.vectorResource(R.drawable.ic_apps)
    val settingsIcon = ImageVector.vectorResource(R.drawable.ic_settings)
    val tabs = remember(homeIcon, displayIcon, appsIcon, settingsIcon) {
        listOf(
            GlassNavigationItem(icon = homeIcon, label = "首页"),
            GlassNavigationItem(icon = displayIcon, label = "显示"),
            GlassNavigationItem(icon = appsIcon, label = "应用"),
            GlassNavigationItem(icon = settingsIcon, label = "设置"),
        )
    }
    val pagerState = rememberPagerState(initialPage = 0, pageCount = { tabs.size })
    var selectedTab by rememberSaveable { mutableIntStateOf(0) }
    var isNavigating by remember { mutableStateOf(false) }
    var navJob by remember { mutableStateOf<Job?>(null) }
    val pagerSpringSpec = remember {
        spring<Float>(
            stiffness = 322.2f,
            dampingRatio = 32.31f / (2f * sqrt(322.2f)),
        )
    }
    var beyondPages by remember { mutableIntStateOf(0) }

    val navigateToTab: (Int) -> Unit = remember(pagerState, scope) {
        { idx ->
            driver = false
            logsScreen = false
            if (idx == 2) AppCatalogRepository.ensureLoaded(activity)
            if (idx != selectedTab) {
                selectedTab = idx
                navJob?.cancel()
                isNavigating = true
                navJob = scope.launch {
                    val myJob = coroutineContext.job
                    try {
                        pagerState.animateScrollToPage(idx, animationSpec = pagerSpringSpec)
                    } finally {
                        if (navJob == myJob) {
                            isNavigating = false
                            if (pagerState.currentPage != idx) {
                                selectedTab = pagerState.currentPage
                            }
                        }
                    }
                }
            }
        }
    }

    LaunchedEffect(pagerState.currentPage) {
        if (!isNavigating && selectedTab != pagerState.currentPage) {
            selectedTab = pagerState.currentPage
        }
        if (pagerState.currentPage == 2) {
            AppCatalogRepository.ensureLoaded(activity)
        }
    }

    // Paint frame 0 immediately, then warm remaining pager tabs and shared AppCatalogRepository asynchronously.
    LaunchedEffect(Unit) {
        withFrameNanos { }
        withFrameNanos { }
        for (target in 1 until tabs.size) {
            beyondPages = target
            withFrameNanos { }
        }
        AppCatalogRepository.ensureLoaded(activity)
        ShizukuBootstrap.maybeAutoActivateOnLaunch(activity)
        AppUpdateManager.maybeSilentCheckOnStartup(activity)
    }

    val lifecycle = LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(lifecycle) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            val (nextPerms, nextHealth) = withContext(Dispatchers.IO) {
                val nm = activity.getSystemService(NotificationManager::class.java)
                val perms = PermissionSnapshot(
                    overlayGranted = Settings.canDrawOverlays(activity),
                    notifGranted = nm != null && nm.areNotificationsEnabled(),
                    a11yRunning = NavAssistService.isRunning(),
                )
                perms to AppHealthChecks.inspect(activity)
            }
            if (nextPerms != permissions) permissions = nextPerms
            if (nextHealth != health) health = nextHealth
        }
    }

    // Event-driven daemon state sync (TX 55 push + TX 54 single batched snapshot) with low-frequency fallback.
    LaunchedEffect(lifecycle) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            val daemonListener = BridgeClient.DaemonEventListener { _ ->
                refreshSignal.trySend(Unit)
            }
            var pushAttached = false
            try {
                while (true) {
                    val next = withContext(Dispatchers.IO) {
                        val snap = BridgeClient.getCombinedSnapshot(BridgeClient.SNAP_APP_MODES)
                        if (!snap.status.connected) {
                            BridgeClient.requestBinder(activity)
                            pushAttached = false
                        } else if (!pushAttached) {
                            BridgeClient.addEventListener(daemonListener)
                            pushAttached = BridgeClient.isPushSupported()
                        }
                        val runtime = snap.runtime ?: BridgeClient.RuntimeInfo()
                        val modes = if (snap.status.connected) snap.appModes ?: emptyMap() else emptyMap()
                        ConsoleSnapshot(
                            status = snap.status,
                            runtime = runtime,
                            modes = modes,
                            extension = RefreshExtension.read(activity),
                            lastRpcUs = BridgeClient.getLastRpcUs(),
                        )
                    }.copy(internalRefresh = WindowRefreshRate.summary(activity))

                    val wasConnected = snapshot.status.connected
                    if (next != snapshot) {
                        snapshot = next
                    }
                    val rootNow = next.extension?.rootPresent == true
                    if (rootNow != hasRoot) hasRoot = rootNow
                    if (activationOpen && !wasConnected && next.status.connected && next.runtime.valid &&
                        (next.runtime.uid == 2000 || next.runtime.uid == 0)
                    ) {
                        activationOpen = false
                        AdbBootstrap.cancelPairingNotification(activity)
                    }
                    val waitMs = if (pushAttached && next.status.connected) 6000L else 2000L
                    withTimeoutOrNull(waitMs) { refreshSignal.receive() }
                }
            } finally {
                withContext(Dispatchers.IO) {
                    BridgeClient.removeEventListener(daemonListener)
                }
            }
        }
    }

    if (activationMounted) {
        ActivationDialog(
            activity = activity,
            show = activationOpen,
            showRootOption = activationShowRoot,
            onChooseRoot = {
                activationOpen = false
                activateRoot()
            },
            onDismiss = { activationOpen = false },
        )
    }
    if (rootActivationMounted) {
        RootActivationDialog(
            activity = activity,
            show = rootActivationOpen,
            onDismiss = { rootActivationOpen = false },
            onRootVerified = { hasRoot = RootBootstrap.hasVerifiedRoot() },
            onOpenAutostart = {
                rootActivationOpen = false
                autostartMounted = true
                autostartOpen = true
            },
            onSwitchToAdb = {
                rootActivationOpen = false
                activateAdb()
            },
        )
    }
    if (autostartMounted) {
        AutostartDialog(activity, autostartOpen) { autostartOpen = false }
    }
    if (updateDialogMounted) {
        AppUpdateDialog(
            activity = activity,
            show = updateDialogOpen,
            state = updateState,
            onDismiss = { updateDialogOpen = false },
        )
    }

    BackHandler(driver || logsScreen || selectedTab != 0) {
        when {
            logsScreen -> logsScreen = false
            driver -> driver = false
            else -> navigateToTab(0)
        }
    }

    val isDark = LocalMidexDarkTheme.current
    val surfaceColor = MiuixTheme.colorScheme.surface
    val navBackdrop = rememberLayerBackdrop {
        drawRect(surfaceColor)
        drawContent()
    }
    val scrollBehaviors = listOf(
        MiuixScrollBehavior(),
        MiuixScrollBehavior(),
        MiuixScrollBehavior(),
        MiuixScrollBehavior(),
    )
    val activeScroll = scrollBehaviors[selectedTab]
    val activeTitle = if (selectedTab == 0) stringResource(R.string.app_name) else (tabs[selectedTab].label ?: "")

    BoxWithConstraints(Modifier.fillMaxSize().background(surfaceColor)) {
        val wide = maxWidth >= 1000.dp
        val pageWidth = if (maxWidth > maxHeight) Modifier
        else Modifier.widthIn(max = if (wide) 1200.dp else 840.dp)

        Box(
            Modifier
                .align(Alignment.TopCenter)
                .then(pageWidth)
                .fillMaxSize(),
        ) {
            Scaffold(
                modifier = Modifier.fillMaxSize(),
                snackbarHost = {
                    SnackbarHost(
                        state = snackbarHostState,
                        modifier = Modifier.padding(bottom = 12.dp),
                    )
                },
                topBar = {
                    GlassTopAppBar(
                        title = activeTitle,
                        expandable = false,
                        progressiveBlur = glass,
                        backdrop = if (glass) navBackdrop else null,
                        scrollBehavior = activeScroll,
                    )
                },
                bottomBar = {
                    Box(
                        modifier = Modifier.fillMaxWidth(),
                        contentAlignment = Alignment.BottomCenter,
                    ) {
                        GlassNavigationBar(
                            items = tabs,
                            selectedIndex = selectedTab,
                            onSelect = navigateToTab,
                            backdrop = if (glass) navBackdrop else null,
                            visible = !driver && !logsScreen,
                            modifier = Modifier
                                .widthIn(max = 560.dp)
                                .padding(horizontal = 24.dp),
                        )
                    }
                },
            ) { padding ->
                val direction = LocalLayoutDirection.current
                val contentPadding = PaddingValues(
                    start = (if (wide) 24.dp else 12.dp) + padding.calculateStartPadding(direction),
                    end = (if (wide) 24.dp else 12.dp) + padding.calculateEndPadding(direction),
                    top = padding.calculateTopPadding() + 12.dp,
                    bottom = padding.calculateBottomPadding() + 28.dp,
                )
                val sheetBackdrop = if (glass) navBackdrop else null
                Box(
                    Modifier
                        .fillMaxSize()
                        .then(if (glass) Modifier.layerBackdrop(navBackdrop) else Modifier)
                        .background(surfaceColor),
                ) {
                    HorizontalPager(
                        state = pagerState,
                        beyondViewportPageCount = beyondPages,
                        overscrollEffect = null,
                        modifier = Modifier.fillMaxSize(),
                    ) { tab ->
                        val pageScroll = scrollBehaviors[tab]
                        if (tab == 2) {
                            AppsTab(
                                activity = activity,
                                snapshot = snapshot,
                                loadIcons = selectedTab == 2,
                                sheetBackdrop = sheetBackdrop,
                                contentPadding = contentPadding,
                                modifier = Modifier
                                    .fillMaxSize()
                                    .scrollEndHaptic()
                                    .overScrollVertical()
                                    .nestedScroll(pageScroll.nestedScrollConnection),
                                onShowMessage = showMessage,
                            )
                        } else if (tab == 0) {
                            val listState = rememberLazyListState()
                            PullToRefresh(
                                isRefreshing = refreshing,
                                onRefresh = {
                                    if (!refreshing) {
                                        refreshing = true
                                        scope.launch {
                                            refreshSignal.trySend(Unit)
                                            health = withContext(Dispatchers.IO) { AppHealthChecks.inspect(activity) }
                                            delay(350)
                                            refreshing = false
                                        }
                                    }
                                },
                                contentPadding = PaddingValues(top = padding.calculateTopPadding()),
                                topAppBarScrollBehavior = pageScroll,
                                modifier = Modifier.fillMaxSize(),
                            ) {
                                LazyColumn(
                                    modifier = Modifier
                                        .fillMaxSize()
                                        .scrollEndHaptic()
                                        .overScrollVertical()
                                        .nestedScroll(pageScroll.nestedScrollConnection),
                                    state = listState,
                                    overscrollEffect = null,
                                    contentPadding = contentPadding,
                                    verticalArrangement = Arrangement.spacedBy(12.dp),
                                ) {
                                    item(key = "home_tab") {
                                        HomeTab(
                                            activity = activity,
                                            state = snapshot,
                                            wide = wide,
                                            rootMode = rootMode,
                                            updateState = updateState,
                                            health = health,
                                            onFixHardKeyboardIme = fixHardKeyboardIme,
                                            activate = activate,
                                            openDriver = { driver = true },
                                            openUpdate = openUpdateDialog,
                                        )
                                    }
                                }
                            }
                        } else {
                            val listState = rememberLazyListState()
                            LazyColumn(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .scrollEndHaptic()
                                    .overScrollVertical()
                                    .nestedScroll(pageScroll.nestedScrollConnection),
                                state = listState,
                                overscrollEffect = null,
                                contentPadding = contentPadding,
                                verticalArrangement = Arrangement.spacedBy(12.dp),
                            ) {
                                if (tab == 1) {
                                    item(key = "display_tab") {
                                        DisplayTab(
                                            activity = activity,
                                            status = snapshot.status,
                                            wide = wide,
                                            sheetBackdrop = sheetBackdrop,
                                            extension = snapshot.extension.takeIf { rootMode },
                                            onShowMessage = showMessage,
                                        )
                                    }
                                } else {
                                    settingsTab(
                                        activity = activity,
                                        hasRoot = hasRoot,
                                        rootMode = rootMode,
                                        runtime = snapshot.runtime,
                                        permissions = permissions,
                                        health = health,
                                        onFixHardKeyboardIme = fixHardKeyboardIme,
                                        checkingAccess = checkingAccess,
                                        checkAccess = checkAccess,
                                        activate = activateRoot,
                                        activateAdb = activateAdb,
                                        openAutostart = {
                                            autostartMounted = true
                                            autostartOpen = true
                                        },
                                        setRootMode = { value ->
                                            rootPreference = value
                                            preferences.edit().putBoolean(ROOT_MODE, value).apply()
                                        },
                                        glass = glass,
                                        setGlass = { value ->
                                            glass = value
                                            preferences.edit().putBoolean(PREF_LIQUID_GLASS, value).apply()
                                        },
                                        colorMode = colorMode,
                                        onColorModeChange = onColorModeChange,
                                        updateState = updateState,
                                        onCheckUpdate = {
                                            AppUpdateManager.checkForUpdates(activity, manual = true)
                                            openUpdateDialog()
                                        },
                                        openDriver = { driver = true },
                                        openLogs = { logsScreen = true },
                                    )
                                }
                            }
                        }
                    }

                    // Soft bottom fade keeps floating GlassNavigationBar crisp over dense lists.
                    Box(
                        modifier = Modifier
                            .align(Alignment.BottomCenter)
                            .fillMaxWidth()
                            .height(100.dp)
                            .background(
                                Brush.verticalGradient(
                                    0.0f to Color.Transparent,
                                    0.55f to surfaceColor.copy(alpha = if (isDark) 0.56f else 0.60f),
                                    1.0f to surfaceColor.copy(alpha = if (isDark) 0.88f else 0.90f),
                                ),
                            ),
                    )
                }
            }
        }

        AnimatedVisibility(
            visible = driver,
            enter = fadeIn(tween(180)) + slideInHorizontally(tween(200)) { it / 8 },
            exit = fadeOut(tween(140)) + slideOutHorizontally(tween(160)) { it / 8 },
            modifier = Modifier.align(Alignment.TopCenter).then(pageWidth).fillMaxSize(),
        ) {
            DriverScreen(
                activity = activity,
                rootMode = rootMode,
                wide = wide,
                glass = glass,
                driverJson = driverJson,
                onDriverJsonChanged = { driverJson = it },
                onBack = { driver = false },
            )
        }

        AnimatedVisibility(
            visible = logsScreen,
            enter = fadeIn(tween(180)) + slideInHorizontally(tween(200)) { it / 8 },
            exit = fadeOut(tween(140)) + slideOutHorizontally(tween(160)) { it / 8 },
            modifier = Modifier.align(Alignment.TopCenter).then(pageWidth).fillMaxSize(),
        ) {
            DiagnosticsLogScreen(
                activity = activity,
                status = snapshot.status,
                runtime = snapshot.runtime,
                wide = wide,
                glass = glass,
                onBack = { logsScreen = false },
            )
        }
    }
}
