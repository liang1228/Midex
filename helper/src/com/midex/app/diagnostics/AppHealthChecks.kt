package com.midex.app.diagnostics

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.Settings

/**
 * Runtime health & migration checks:
 * 1. Detects legacy pre-migration ExtBridge packages that can conflict with Midex LSPosed hooks/services.
 * 2. Detects `Settings.Secure.show_ime_with_hard_keyboard == 1`, which blocks hardware keyboard letters
 *    on external monitor apps on Xiaomi HyperOS until toggled off.
 */
object AppHealthChecks {
    const val LEGACY_MAIN_PACKAGE = "com.extbridge.app"
    const val LEGACY_EXTENSION_PACKAGE = "com.extbridge.refreshunlock"
    const val KEY_SHOW_IME_WITH_HARD_KEYBOARD = "show_ime_with_hard_keyboard"

    private val LEGACY_PACKAGES = listOf(LEGACY_MAIN_PACKAGE, LEGACY_EXTENSION_PACKAGE)

    data class HealthSnapshot(
        val legacyPackages: List<String> = emptyList(),
        val showImeWithHardKeyboard: Boolean = false,
    ) {
        val hasAnyWarning: Boolean
            get() = legacyPackages.isNotEmpty() || showImeWithHardKeyboard
    }

    /** Pure-JVM evaluator for deterministic unit tests. */
    fun evaluate(installedPackages: Set<String>, showImeWithHardKeyboardValue: Int): HealthSnapshot {
        val foundLegacy = LEGACY_PACKAGES.filter { it in installedPackages }
        return HealthSnapshot(
            legacyPackages = foundLegacy,
            showImeWithHardKeyboard = showImeWithHardKeyboardValue == 1,
        )
    }

    fun inspect(ctx: Context): HealthSnapshot {
        val pm = ctx.packageManager
        val installed = HashSet<String>(2)
        for (pkg in LEGACY_PACKAGES) {
            try {
                pm.getPackageInfo(pkg, 0)
                installed.add(pkg)
            } catch (_: Throwable) {
            }
        }
        val showIme = try {
            Settings.Secure.getInt(ctx.contentResolver, KEY_SHOW_IME_WITH_HARD_KEYBOARD, 0)
        } catch (_: Throwable) {
            0
        }
        return evaluate(installed, showIme)
    }

    fun openPackageSettings(ctx: Context, packageName: String) {
        try {
            val intent = Intent(
                Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                Uri.parse("package:$packageName"),
            ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            ctx.startActivity(intent)
        } catch (_: Throwable) {
        }
    }

    fun openHardKeyboardSettings(ctx: Context) {
        val actions = listOf(
            Settings.ACTION_HARD_KEYBOARD_SETTINGS,
            Settings.ACTION_INPUT_METHOD_SETTINGS,
            Settings.ACTION_SETTINGS,
        )
        for (action in actions) {
            try {
                ctx.startActivity(Intent(action).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                return
            } catch (_: Throwable) {
            }
        }
    }
}
