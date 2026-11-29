package com.wenking.samoyedmusic.feature.player

import androidx.compose.ui.graphics.Color

internal object NativeLyricColors {
    val Active = Color(0xFF111827)
    val Secondary = Color(0xFF64748B)
    val Unsung = Color(0xFF8A9CAD)

    fun surrounding(distance: Int): Color = Secondary.copy(
        alpha = when (distance.coerceIn(1, 5)) {
            1 -> 0.72f
            2 -> 0.50f
            3 -> 0.34f
            4 -> 0.24f
            else -> 0.17f
        },
    )
}

internal object AppleLyricColors {
    val Active = Color.White
    val Unsung = Color(0x82FFFFFF)
    val Candidate = Color(0xFFFFD54F)

    fun surrounding(distance: Int): Color = when (distance.coerceIn(1, 5)) {
        1 -> Color(0xADFFFFFF)
        2 -> Color(0x85FFFFFF)
        3 -> Color(0x66FFFFFF)
        4 -> Color(0x50FFFFFF)
        else -> Color(0x40FFFFFF)
    }
}
