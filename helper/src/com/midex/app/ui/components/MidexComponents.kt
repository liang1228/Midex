package com.midex.app.ui.components

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp
import com.midex.app.R
import top.yukonga.miuix.kmp.basic.BasicComponent
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.preference.ArrowPreference
import top.yukonga.miuix.kmp.squircle.squircleBackground
import top.yukonga.miuix.kmp.theme.MiuixTheme

@Composable
internal fun RowIcon(
    resource: Int,
    enabled: Boolean = true,
    accent: Boolean = false,
    tint: Color = when {
        !enabled -> MiuixTheme.colorScheme.disabledOnSurface
        accent -> MiuixTheme.colorScheme.primary
        else -> MiuixTheme.colorScheme.onSurface
    },
) {
    val colors = MiuixTheme.colorScheme
    val containerColor = when {
        !enabled -> colors.surfaceContainerHigh.copy(alpha = 0.72f)
        accent -> colors.primaryContainer.copy(alpha = 0.78f)
        else -> colors.surfaceContainerHigh
    }
    Box(
        modifier = Modifier
            .padding(end = 6.dp)
            .size(32.dp)
            .squircleBackground(color = containerColor, cornerRadius = 9.dp),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            painter = painterResource(resource),
            contentDescription = null,
            modifier = Modifier.size(18.dp),
            tint = tint,
        )
    }
}

@Composable
internal fun CheckIcon() {
    Icon(
        painter = painterResource(R.drawable.ic_check),
        contentDescription = "已选中",
        modifier = Modifier.size(20.dp),
        tint = MiuixTheme.colorScheme.primary,
    )
}

@Composable
internal fun InfoRow(
    icon: Int,
    title: String,
    value: String,
    accent: Boolean = false,
) {
    BasicComponent(
        title = title,
        summary = value,
        startAction = { RowIcon(icon, accent = accent) },
    )
}

@Composable
internal fun ActionRow(
    icon: Int,
    title: String,
    summary: String? = null,
    enabled: Boolean = true,
    accent: Boolean = false,
    onClick: () -> Unit,
) {
    ArrowPreference(
        title = title,
        summary = summary,
        startAction = { RowIcon(icon, enabled = enabled, accent = accent) },
        enabled = enabled,
        onClick = onClick,
    )
}
