package com.midex.app

import android.content.Context
import android.content.SharedPreferences
import android.graphics.Color as AndroidColor
import android.view.WindowInsetsController
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.background
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.blur.LayerBackdrop
import top.yukonga.miuix.kmp.blur.blur
import top.yukonga.miuix.kmp.blur.drawBackdrop
import top.yukonga.miuix.kmp.blur.rememberLayerBackdrop
import top.yukonga.miuix.kmp.material.isRuntimeShaderSupported
import top.yukonga.miuix.kmp.squircle.squircleBackground
import top.yukonga.miuix.kmp.theme.ColorSchemeMode
import top.yukonga.miuix.kmp.theme.MiuixTheme
import top.yukonga.miuix.kmp.theme.ThemeController

internal const val CONSOLE_PREFS_NAME = "MainActivity"
internal const val PREF_LIQUID_GLASS = "liquidGlass"
internal const val PREF_COLOR_MODE = "colorMode"
internal const val PREF_EXTERNAL_HUD = BridgeService.PREF_EXTERNAL_HUD

internal enum class AppColorMode(val prefValue: Int, val label: String, val schemeMode: ColorSchemeMode) {
    SYSTEM(0, "跟随系统", ColorSchemeMode.System),
    LIGHT(1, "浅色", ColorSchemeMode.Light),
    DARK(2, "深色", ColorSchemeMode.Dark),
    MONET_SYSTEM(3, "莫奈 · 跟随系统", ColorSchemeMode.MonetSystem),
    MONET_LIGHT(4, "莫奈 · 浅色", ColorSchemeMode.MonetLight),
    MONET_DARK(5, "莫奈 · 深色", ColorSchemeMode.MonetDark);

    companion object {
        fun fromPref(value: Int): AppColorMode = entries.firstOrNull { it.prefValue == value } ?: SYSTEM
    }
}

internal fun consolePrefs(context: Context): SharedPreferences =
    context.getSharedPreferences(CONSOLE_PREFS_NAME, Context.MODE_PRIVATE)

internal val LocalMidexDarkTheme = staticCompositionLocalOf { false }

@Composable
internal fun MidexTheme(
    activity: ComponentActivity,
    colorMode: AppColorMode,
    content: @Composable () -> Unit,
) {
    val systemDark = isSystemInDarkTheme()
    val isDark = when (colorMode) {
        AppColorMode.LIGHT, AppColorMode.MONET_LIGHT -> false
        AppColorMode.DARK, AppColorMode.MONET_DARK -> true
        AppColorMode.SYSTEM, AppColorMode.MONET_SYSTEM -> systemDark
    }
    val controller = remember(colorMode, isDark) {
        ThemeController(colorSchemeMode = colorMode.schemeMode, isDark = isDark)
    }
    DisposableEffect(activity, isDark) {
        activity.enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.auto(AndroidColor.TRANSPARENT, AndroidColor.TRANSPARENT) { isDark },
            navigationBarStyle = SystemBarStyle.auto(AndroidColor.TRANSPARENT, AndroidColor.TRANSPARENT) { isDark },
        )
        activity.window?.isNavigationBarContrastEnforced = false
        onDispose {}
    }
    MiuixTheme(controller = controller) {
        val bgColor = MiuixTheme.colorScheme.background
        LaunchedEffect(isDark, bgColor) {
            val window = activity.window ?: return@LaunchedEffect
            val flags = if (isDark) 0 else (
                WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS or
                    WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS
                )
            val mask = WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS or
                WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS
            window.insetsController?.setSystemBarsAppearance(flags, mask)
            window.decorView.setBackgroundColor(bgColor.toArgb())
        }
        CompositionLocalProvider(LocalMidexDarkTheme provides isDark) {
            content()
        }
    }
}

@Composable
internal fun rememberTopBarBackdrop(enabled: Boolean): LayerBackdrop? {
    if (!enabled || !isRuntimeShaderSupported()) return null
    val surfaceColor = MiuixTheme.colorScheme.surface
    return rememberLayerBackdrop {
        drawRect(surfaceColor)
        drawContent()
    }
}

@Composable
internal fun BlurredTopBar(
    backdrop: LayerBackdrop?,
    blurActive: Boolean = true,
    content: @Composable () -> Unit,
) {
    val surface = MiuixTheme.colorScheme.surface
    Box(
        modifier = if (blurActive && backdrop != null) {
            Modifier.drawBackdrop(
                backdrop = backdrop,
                shape = { RectangleShape },
                effects = { blur(18.dp.toPx()) },
                onDrawSurface = { drawRect(surface.copy(alpha = 0.86f)) },
            )
        } else {
            Modifier.background(surface)
        },
    ) {
        content()
    }
}

@Composable
internal fun MidexStatusTag(
    label: String,
    backgroundColor: Color,
    contentColor: Color,
    modifier: Modifier = Modifier,
) {
    Box(
        modifier = modifier.squircleBackground(color = backgroundColor, cornerRadius = 7.dp),
    ) {
        Text(
            modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.5.dp),
            text = label,
            color = contentColor,
            fontSize = 10.5.sp,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
            softWrap = false,
        )
    }
}
