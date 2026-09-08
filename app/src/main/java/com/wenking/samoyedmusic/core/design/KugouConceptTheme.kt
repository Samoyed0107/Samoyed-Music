package com.wenking.samoyedmusic.core.design

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.staticCompositionLocalOf

private val LocalKcpColors = staticCompositionLocalOf { KcpLightColors }
private val LocalLyricTypography = staticCompositionLocalOf { DefaultLyricTypography }

object KcpTheme {
    val colors: KcpColors
        @Composable
        @ReadOnlyComposable
        get() = LocalKcpColors.current

    val lyricTypography: LyricTypography
        @Composable
        @ReadOnlyComposable
        get() = LocalLyricTypography.current
}

@Composable
fun KugouConceptTheme(content: @Composable () -> Unit) {
    val colors = KcpLightColors

    CompositionLocalProvider(
        LocalKcpColors provides colors,
        LocalLyricTypography provides DefaultLyricTypography,
    ) {
        MaterialTheme(
            colorScheme = lightColorScheme(
                primary = colors.accent,
                onPrimary = colors.surface,
                primaryContainer = colors.accentSoft,
                onPrimaryContainer = colors.textPrimary,
                background = colors.background,
                onBackground = colors.textPrimary,
                surface = colors.surface,
                onSurface = colors.textPrimary,
                surfaceVariant = colors.surfaceElevated,
                onSurfaceVariant = colors.textSecondary,
                outlineVariant = colors.divider,
            ),
            typography = KcpMaterialTypography,
            content = content,
        )
    }
}
