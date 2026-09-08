package com.wenking.samoyedmusic.core.design

import androidx.compose.runtime.Immutable
import androidx.compose.ui.graphics.Color

@Immutable
data class KcpColors(
    val background: Color,
    val surface: Color,
    val surfaceElevated: Color,
    val textPrimary: Color,
    val textSecondary: Color,
    val accent: Color,
    val accentSoft: Color,
    val divider: Color,
    val glassSubtle: Color,
    val glassStrong: Color,
    val glassBorder: Color,
)

internal val KcpLightColors = KcpColors(
    background = Color(0xFFF5F9FE),
    surface = Color(0xFFFFFFFF),
    surfaceElevated = Color(0xFFFBFDFF),
    textPrimary = Color(0xFF162333),
    textSecondary = Color(0xFF66778B),
    accent = Color(0xFF3696D8),
    accentSoft = Color(0xFFDDF1FF),
    divider = Color(0x1F56728F),
    glassSubtle = Color(0xCCFFFFFF),
    glassStrong = Color(0xE8FFFFFF),
    glassBorder = Color(0xA8FFFFFF),
)
