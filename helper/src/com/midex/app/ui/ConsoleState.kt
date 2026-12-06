package com.midex.app.ui

import androidx.compose.runtime.Immutable
import com.midex.app.BridgeClient
import com.midex.app.RefreshCapabilities
import java.math.BigDecimal
import java.math.RoundingMode

@Immutable
internal data class ConsoleSnapshot(
    val status: BridgeClient.Status = BridgeClient.Status(),
    val runtime: BridgeClient.RuntimeInfo = BridgeClient.RuntimeInfo(),
    val modes: Map<String, Int> = emptyMap(),
    val internalRefresh: String = "",
    val extension: RefreshCapabilities? = null,
    val lastRpcUs: Long = 0L,
)

@Immutable
internal data class PermissionSnapshot(
    val overlayGranted: Boolean = false,
    val notifGranted: Boolean = false,
    val a11yRunning: Boolean = false,
)

@Immutable
internal data class OutputMode(
    val id: Int,
    val width: Int,
    val height: Int,
    val rate: Float,
)

internal fun formatRate(rate: Float): String =
    BigDecimal.valueOf(rate.toDouble())
        .setScale(2, RoundingMode.HALF_UP)
        .stripTrailingZeros()
        .toPlainString()

internal fun outputModes(raw: String?): List<OutputMode> =
    raw.orEmpty().split(';').mapNotNull { entry ->
        val parts = entry.split(':', 'x', '@')
        if (parts.size != 4) return@mapNotNull null
        val id = parts[0].toIntOrNull() ?: return@mapNotNull null
        val width = parts[1].toIntOrNull() ?: return@mapNotNull null
        val height = parts[2].toIntOrNull() ?: return@mapNotNull null
        val rate = parts[3].toFloatOrNull() ?: return@mapNotNull null
        if (!rate.isFinite() || rate <= 0f) null else OutputMode(id, width, height, rate)
    }
