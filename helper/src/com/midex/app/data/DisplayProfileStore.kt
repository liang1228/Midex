package com.midex.app.data

import android.content.Context
import androidx.compose.runtime.Immutable
import java.net.URLDecoder
import java.net.URLEncoder
import java.nio.charset.StandardCharsets

@Immutable
data class DisplayProfile(
    val id: String,
    val name: String,
    val width: Int,
    val height: Int,
    val dpi: Int,
    val fps: Float,
    val builtIn: Boolean = false,
)

/**
 * Manages built-in and user-defined external display configuration presets.
 * Uses pure-Kotlin zero-dependency record serialization for speed and JVM testability.
 */
object DisplayProfileStore {
    private const val PREFS_NAME = "display_profiles"
    private const val KEY_CUSTOM_PROFILES = "custom_profiles_v1"
    private const val MAX_CUSTOM_PROFILES = 12
    private const val RECORD_PREFIX = "v1"

    val builtInProfiles: List<DisplayProfile> = listOf(
        DisplayProfile(
            id = "builtin_2k_steady",
            name = "2K 稳态",
            width = 2560,
            height = 1440,
            dpi = 240,
            fps = 0f,
            builtIn = true,
        ),
        DisplayProfile(
            id = "builtin_4k_sharp",
            name = "4K 精细",
            width = 3840,
            height = 2160,
            dpi = 320,
            fps = 60f,
            builtIn = true,
        ),
        DisplayProfile(
            id = "builtin_1080p_smooth",
            name = "1080p 流畅",
            width = 1920,
            height = 1080,
            dpi = 200,
            fps = 0f,
            builtIn = true,
        ),
    )

    fun loadAll(context: Context): List<DisplayProfile> {
        val raw = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getString(KEY_CUSTOM_PROFILES, null)
        return builtInProfiles + parseCustomProfiles(raw)
    }

    fun loadCustom(context: Context): List<DisplayProfile> {
        val raw = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getString(KEY_CUSTOM_PROFILES, null)
        return parseCustomProfiles(raw)
    }

    fun saveCustom(
        context: Context,
        name: String,
        width: Int,
        height: Int,
        dpi: Int,
        fps: Float,
    ): List<DisplayProfile> {
        val clean = sanitizeNewProfile(name, width, height, dpi, fps) ?: return loadAll(context)
        val current = loadCustom(context).filterNot { it.name == clean.name }.toMutableList()
        current.add(0, clean)
        val trimmed = current.take(MAX_CUSTOM_PROFILES)
        persistCustom(context, trimmed)
        return builtInProfiles + trimmed
    }

    fun deleteCustom(context: Context, id: String): List<DisplayProfile> {
        val updated = loadCustom(context).filterNot { it.id == id }
        persistCustom(context, updated)
        return builtInProfiles + updated
    }

    internal fun sanitizeNewProfile(
        name: String,
        width: Int,
        height: Int,
        dpi: Int,
        fps: Float,
    ): DisplayProfile? {
        val cleanName = name.trim().take(24)
        if (cleanName.isEmpty()) return null
        if (width !in 640..7680 || height !in 480..4320) return null
        val clampedDpi = dpi.coerceIn(120, 480)
        val cleanFps = if (!fps.isFinite() || fps < 0f) 0f else fps.coerceAtMost(360f)
        return DisplayProfile(
            id = "custom_${System.currentTimeMillis()}_${cleanName.hashCode()}",
            name = cleanName,
            width = width,
            height = height,
            dpi = clampedDpi,
            fps = cleanFps,
            builtIn = false,
        )
    }

    internal fun parseCustomProfiles(raw: String?): List<DisplayProfile> {
        if (raw.isNullOrBlank()) return emptyList()
        val result = ArrayList<DisplayProfile>()
        for (line in raw.lineSequence()) {
            val parts = line.split('\t')
            if (parts.size != 7 || parts[0] != RECORD_PREFIX) continue
            try {
                val id = decode(parts[1]).trim()
                val name = decode(parts[2]).trim()
                val w = parts[3].toIntOrNull() ?: continue
                val h = parts[4].toIntOrNull() ?: continue
                val dpi = (parts[5].toIntOrNull() ?: 240).coerceIn(120, 480)
                val fps = (parts[6].toFloatOrNull() ?: 0f).let {
                    if (!it.isFinite() || it < 0f) 0f else it.coerceAtMost(360f)
                }
                if (id.isNotEmpty() && name.isNotEmpty() && w in 640..7680 && h in 480..4320) {
                    result.add(DisplayProfile(id, name, w, h, dpi, fps, builtIn = false))
                }
            } catch (_: Throwable) {
            }
            if (result.size >= MAX_CUSTOM_PROFILES) break
        }
        return result
    }

    internal fun serializeCustomProfiles(profiles: List<DisplayProfile>): String {
        val sb = StringBuilder()
        for (p in profiles) {
            if (p.builtIn) continue
            if (sb.isNotEmpty()) sb.append('\n')
            sb.append(RECORD_PREFIX).append('\t')
                .append(encode(p.id)).append('\t')
                .append(encode(p.name)).append('\t')
                .append(p.width).append('\t')
                .append(p.height).append('\t')
                .append(p.dpi).append('\t')
                .append(p.fps)
        }
        return sb.toString()
    }

    private fun encode(value: String): String =
        URLEncoder.encode(value, StandardCharsets.UTF_8.name())

    private fun decode(value: String): String =
        URLDecoder.decode(value, StandardCharsets.UTF_8.name())

    private fun persistCustom(context: Context, custom: List<DisplayProfile>) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_CUSTOM_PROFILES, serializeCustomProfiles(custom))
            .apply()
    }
}
