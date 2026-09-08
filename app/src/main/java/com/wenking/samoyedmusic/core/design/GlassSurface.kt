package com.wenking.samoyedmusic.core.design

import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

enum class GlassLevel {
    Level0,
    Level1,
    Level2,
}

@Immutable
data class GlassStyle(
    val containerColor: Color,
    val borderColor: Color,
    val borderWidth: Dp,
    val tonalElevation: Dp,
    val shadowElevation: Dp,
)

@Composable
fun glassStyle(level: GlassLevel): GlassStyle {
    val colors = KcpTheme.colors
    return when (level) {
        GlassLevel.Level0 -> GlassStyle(
            containerColor = colors.surface,
            borderColor = Color.Transparent,
            borderWidth = 0.dp,
            tonalElevation = 0.dp,
            shadowElevation = 0.dp,
        )

        GlassLevel.Level1 -> GlassStyle(
            containerColor = colors.glassSubtle,
            borderColor = colors.glassBorder,
            borderWidth = 1.dp,
            tonalElevation = 0.dp,
            shadowElevation = 1.dp,
        )

        GlassLevel.Level2 -> GlassStyle(
            containerColor = colors.glassStrong,
            borderColor = colors.glassBorder,
            borderWidth = 1.dp,
            tonalElevation = 1.dp,
            shadowElevation = 4.dp,
        )
    }
}

@Composable
fun KcpGlassSurface(
    level: GlassLevel,
    shape: Shape,
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit,
) {
    val style = glassStyle(level)
    val borderModifier = if (style.borderWidth > 0.dp) {
        Modifier.border(style.borderWidth, style.borderColor, shape)
    } else {
        Modifier
    }

    Surface(
        modifier = modifier.then(borderModifier),
        shape = shape,
        color = style.containerColor,
        contentColor = KcpTheme.colors.textPrimary,
        tonalElevation = style.tonalElevation,
        shadowElevation = style.shadowElevation,
    ) {
        Box(content = { content() })
    }
}
