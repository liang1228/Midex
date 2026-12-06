package com.midex.app

import android.content.res.Configuration
import android.view.KeyEvent
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import top.yukonga.miuix.kmp.basic.*
import top.yukonga.miuix.kmp.blur.layerBackdrop
import top.yukonga.miuix.kmp.blur.rememberLayerBackdrop
import top.yukonga.miuix.kmp.glass.GlassFloatingToolbar
import top.yukonga.miuix.kmp.preference.SliderPreference
import top.yukonga.miuix.kmp.preference.SwitchPreference
import top.yukonga.miuix.kmp.squircle.squircleBackground
import top.yukonga.miuix.kmp.squircle.squircleBorder
import top.yukonga.miuix.kmp.squircle.squircleClip
import top.yukonga.miuix.kmp.theme.MiuixTheme
import top.yukonga.miuix.kmp.window.WindowDialog
import kotlin.math.roundToInt

class TouchpadUi {
    var speed by mutableFloatStateOf(1.6f)
        private set
    var naturalScroll by mutableStateOf(true)
        private set
    var hapticsEnabled by mutableStateOf(true)
        private set
    var dragLocked by mutableStateOf(false)
    private var inputMode by mutableIntStateOf(-1)
    var desktopWidth by mutableIntStateOf(0)
        private set
    var desktopHeight by mutableIntStateOf(0)
        private set
    private var cursor by mutableStateOf(IntOffset.Zero)

    fun applyPreferences(savedSpeed: Float, savedNaturalScroll: Boolean, savedHaptics: Boolean) {
        speed = savedSpeed.coerceIn(0.6f, 3.5f)
        naturalScroll = savedNaturalScroll
        hapticsEnabled = savedHaptics
    }

    fun updateInputMode(mode: Int) {
        inputMode = mode
    }

    fun updateCursor(x: Int, y: Int) {
        if (cursor.x != x || cursor.y != y) {
            cursor = IntOffset(x, y)
        }
    }

    fun updateStatus(status: BridgeClient.Status) {
        inputMode = if (status.connected) status.inputToExt else -1
        desktopWidth = if (status.connected && status.vdId > 0) status.virtW else 0
        desktopHeight = status.virtH
        updateCursor(status.cursorX, status.cursorY)
    }

    fun show(activity: TouchpadActivity) {
        activity.enableEdgeToEdge()
        activity.setContent {
            val prefs = remember { consolePrefs(activity) }
            var colorMode by remember { mutableStateOf(AppColorMode.fromPref(prefs.getInt(PREF_COLOR_MODE, 0))) }
            var glass by remember { mutableStateOf(prefs.getBoolean(PREF_LIQUID_GLASS, true)) }
            val lifecycle = LocalLifecycleOwner.current.lifecycle
            DisposableEffect(lifecycle, prefs) {
                val observer = LifecycleEventObserver { _, event ->
                    if (event == Lifecycle.Event.ON_RESUME) {
                        colorMode = AppColorMode.fromPref(prefs.getInt(PREF_COLOR_MODE, 0))
                        glass = prefs.getBoolean(PREF_LIQUID_GLASS, true)
                    }
                }
                lifecycle.addObserver(observer)
                onDispose { lifecycle.removeObserver(observer) }
            }
            MidexTheme(activity = activity, colorMode = colorMode) { Screen(activity, glass) }
        }
    }

    @Composable
    private fun Screen(activity: TouchpadActivity, glass: Boolean) {
        val colors = MiuixTheme.colorScheme
        val portrait = LocalConfiguration.current.orientation == Configuration.ORIENTATION_PORTRAIT
        var oneHand by rememberSaveable { mutableStateOf(false) }
        var keyboardOpen by rememberSaveable { mutableStateOf(false) }
        var tuningOpen by rememberSaveable { mutableStateOf(false) }
        var draft by rememberSaveable { mutableStateOf("") }
        var ctrlV by rememberSaveable { mutableStateOf(false) }
        val keyboard = LocalSoftwareKeyboardController.current
        val closeKeyboard = { keyboard?.hide(); keyboardOpen = false }
        val send = { activity.commitImeText(draft, ctrlV); draft = "" }
        BackHandler(keyboardOpen, onBack = closeKeyboard)

        BoxWithConstraints(
            Modifier
                .fillMaxSize()
                .background(colors.surface)
                .safeDrawingPadding()
                .imePadding(),
        ) {
            val margin = if (maxWidth >= 600.dp) 24.dp else 12.dp
            val compact = maxHeight < 330.dp
            val narrow = maxWidth < 480.dp
            val hint = "单指移动轻点 · 双指右键/滚动 · 三指滑动切桌面/返回/切屏"
            Column(
                Modifier
                    .fillMaxSize()
                    .padding(horizontal = margin, vertical = 6.dp),
                verticalArrangement = Arrangement.spacedBy(if (compact) 4.dp else 10.dp),
            ) {
                if (!compact || !keyboardOpen) {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(
                                "触摸板",
                                fontSize = if (compact) 22.sp else 28.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = colors.onSurface,
                            )
                            if (!compact && !narrow) {
                                Text(hint, fontSize = 12.5.sp, color = colors.onSurfaceVariantSummary)
                            }
                        }
                        if (desktopWidth > 0) CursorLabel()
                        PadButton("退出", icon = R.drawable.ic_close, onClick = activity::finish)
                    }
                    if (!compact && narrow) {
                        Text(hint, fontSize = 12.5.sp, color = colors.onSurfaceVariantSummary)
                    }
                }
                if (portrait && oneHand && !keyboardOpen) Spacer(Modifier.weight(.72f))

                val surface = colors.surfaceContainer
                val ink = colors.onSurface
                val primary = colors.primary
                val backdrop = rememberLayerBackdrop {
                    drawRect(surface)
                    drawContent()
                }
                Box(
                    Modifier
                        .fillMaxWidth()
                        .weight(1f)
                        .squircleClip(24.dp)
                        .squircleBorder(1.dp, colors.outline.copy(alpha = .2f), 24.dp),
                ) {
                    AndroidView(
                        factory = { activity.TouchpadView(it) },
                        modifier = Modifier
                            .fillMaxSize()
                            .then(if (glass) Modifier.layerBackdrop(backdrop) else Modifier)
                            .background(surface),
                        update = {
                            it.setPalette(
                                ink.copy(alpha = .12f).toArgb(),
                                primary.toArgb(),
                                ink.copy(alpha = .045f).toArgb(),
                                ink.copy(alpha = .23f).toArgb(),
                            )
                        },
                    )
                    if (!keyboardOpen) {
                        GlassFloatingToolbar(
                            modifier = Modifier.align(Alignment.BottomCenter),
                            backdrop = if (glass) backdrop else null,
                            outSidePadding = PaddingValues(horizontal = 10.dp, vertical = 12.dp),
                        ) {
                            Row(
                                modifier = Modifier
                                    .horizontalScroll(rememberScrollState())
                                    .padding(horizontal = 6.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                PadButton("键盘", onClick = { keyboardOpen = true })
                                val speedLabel = "%.1f×".format(speed)
                                PadButton("手感 $speedLabel", icon = R.drawable.ic_sliders, onClick = { tuningOpen = true })
                                PadButton(
                                    when (inputMode) {
                                        1 -> "控制扩展屏"
                                        0 -> "控制本机"
                                        else -> "服务未连接"
                                    },
                                    icon = R.drawable.ic_display,
                                    enabled = inputMode >= 0,
                                ) {
                                    activity.toggleInputAsync()
                                }
                                if (portrait) PadButton("单手", active = oneHand) { oneHand = !oneHand }
                                PadButton("桌面", icon = R.drawable.ic_home) {
                                    activity.sendDesktopActionAsync { BridgeClient.relaunchLauncher() }
                                }
                                PadButton("返回") {
                                    activity.sendDesktopActionAsync { BridgeClient.sendBack() }
                                }
                            }
                        }
                    }
                }
                if (!compact || !keyboardOpen) {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        PadButton("左键", Modifier.weight(1f), filled = true) { activity.sendMouseSync(1, 0f, 0f) }
                        PadButton(
                            if (dragLocked) "拖拽中" else "拖拽锁定",
                            Modifier.weight(1f),
                            icon = R.drawable.ic_lock,
                            active = dragLocked,
                            filled = true,
                            onClick = activity::toggleDragLock,
                        )
                        PadButton("右键", Modifier.weight(1f), filled = true) { activity.sendMouseSync(2, 0f, 0f) }
                    }
                }
                if (keyboardOpen) {
                    val focus = remember { FocusRequester() }
                    LaunchedEffect(Unit) { focus.requestFocus(); keyboard?.show() }
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        PadButton(if (ctrlV) "粘贴方式 Ctrl+V" else "粘贴方式 Paste", filled = true) { ctrlV = !ctrlV }
                        for ((label, key, meta) in shortcuts) {
                            PadButton(label, filled = true) {
                                activity.sendDesktopActionAsync { BridgeClient.sendKey(key, meta) }
                            }
                        }
                    }
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        TextField(
                            value = draft,
                            onValueChange = { draft = it },
                            label = "输入文字",
                            modifier = Modifier
                                .weight(1f)
                                .focusRequester(focus),
                            singleLine = true,
                            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                            keyboardActions = KeyboardActions(onSend = { send() }),
                        )
                        PadButton("发送", active = true, onClick = send)
                        PadButton("收起", onClick = closeKeyboard)
                    }
                }
            }
        }

        WindowDialog(
            show = tuningOpen,
            title = "触摸板手感与手势",
            onDismissRequest = { tuningOpen = false },
        ) {
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Card(colors = CardDefaults.defaultColors(color = colors.surfaceContainerHigh)) {
                    SliderPreference(
                        value = speed,
                        onValueChange = { v ->
                            val snapped = ((v * 10f).roundToInt() / 10f).coerceIn(0.6f, 3.5f)
                            speed = snapped
                        },
                        onValueChangeFinished = { activity.persistSpeed(speed) },
                        title = "指针灵敏度",
                        valueText = "%.1f×".format(speed),
                        valueRange = 0.6f..3.5f,
                        showKeyPoints = true,
                        keyPoints = listOf(1.0f, 1.6f, 2.3f, 3.2f),
                    )
                    SwitchPreference(
                        checked = naturalScroll,
                        onCheckedChange = {
                            naturalScroll = it
                            activity.persistNaturalScroll(it)
                        },
                        title = "自然滚动方向",
                        summary = "双指或右边缘滑动方向与内容一致",
                    )
                    SwitchPreference(
                        checked = hapticsEnabled,
                        onCheckedChange = {
                            hapticsEnabled = it
                            activity.persistHaptics(it)
                        },
                        title = "操作触感反馈",
                        summary = "轻点、拖拽锁定及三指手势提供轻震动反馈",
                    )
                }
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .squircleBackground(colors.surfaceContainerHigh, 14.dp)
                        .padding(horizontal = 14.dp, vertical = 10.dp),
                    verticalArrangement = Arrangement.spacedBy(3.dp),
                ) {
                    Text("三指手势", fontSize = 12.5.sp, fontWeight = FontWeight.Medium, color = colors.onSurface)
                    Text(
                        "上滑返回桌面 · 左滑返回 · 右滑最近任务 · 下滑切换控制目标",
                        fontSize = 12.sp,
                        lineHeight = 17.sp,
                        color = colors.onSurfaceVariantSummary,
                    )
                }
                TextButton(
                    text = "完成",
                    colors = ButtonDefaults.textButtonColorsPrimary(),
                    modifier = Modifier.fillMaxWidth(),
                    onClick = { tuningOpen = false },
                )
            }
        }
    }

    @Composable
    private fun CursorLabel() {
        Column(Modifier.padding(horizontal = 14.dp), horizontalAlignment = Alignment.End) {
            Text("${desktopWidth} × ${desktopHeight}", fontSize = 13.5.sp, fontWeight = FontWeight.Medium)
            Text(
                "光标 ${cursor.x}, ${cursor.y}",
                fontSize = 12.sp,
                fontFamily = FontFamily.Monospace,
                color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
            )
        }
    }
}

@Composable
private fun PadButton(
    label: String,
    modifier: Modifier = Modifier,
    icon: Int? = null,
    active: Boolean = false,
    filled: Boolean = false,
    enabled: Boolean = true,
    onClick: () -> Unit,
) {
    val colors = MiuixTheme.colorScheme
    val background = when {
        active -> colors.primary
        filled -> colors.surfaceContainer
        else -> Color.Transparent
    }
    val ink = when {
        !enabled -> colors.disabledOnSurface
        active -> colors.onPrimary
        else -> colors.onSurface
    }
    Button(
        onClick = onClick,
        modifier = modifier,
        enabled = enabled,
        minWidth = 44.dp,
        minHeight = 44.dp,
        insideMargin = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
        colors = ButtonDefaults.buttonColors(color = background, disabledColor = background),
    ) {
        if (icon != null) {
            Icon(painter = painterResource(icon), contentDescription = null, tint = ink, modifier = Modifier.size(17.dp))
            Spacer(Modifier.width(5.dp))
        }
        Text(label, fontSize = 13.5.sp, color = ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

private const val CTRL = KeyEvent.META_CTRL_ON or KeyEvent.META_CTRL_LEFT_ON
private val shortcuts = listOf(
    Triple("回车", KeyEvent.KEYCODE_ENTER, 0), Triple("退格", KeyEvent.KEYCODE_DEL, 0),
    Triple("空格", KeyEvent.KEYCODE_SPACE, 0), Triple("Esc", KeyEvent.KEYCODE_ESCAPE, 0),
    Triple("Tab", KeyEvent.KEYCODE_TAB, 0), Triple("全选", KeyEvent.KEYCODE_A, CTRL),
    Triple("复制", KeyEvent.KEYCODE_C, CTRL), Triple("粘贴", KeyEvent.KEYCODE_V, CTRL),
    Triple("↑", KeyEvent.KEYCODE_DPAD_UP, 0), Triple("↓", KeyEvent.KEYCODE_DPAD_DOWN, 0),
    Triple("←", KeyEvent.KEYCODE_DPAD_LEFT, 0), Triple("→", KeyEvent.KEYCODE_DPAD_RIGHT, 0),
    Triple("主页", KeyEvent.KEYCODE_HOME, 0),
)
