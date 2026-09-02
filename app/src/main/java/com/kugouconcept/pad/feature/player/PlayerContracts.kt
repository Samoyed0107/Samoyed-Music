package com.kugouconcept.pad.feature.player

import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import com.kugouconcept.pad.feature.settings.LyricFontChoice
import com.kugouconcept.pad.feature.settings.LyricSizeLevel
import com.kugouconcept.pad.feature.settings.PageLyricsTypographyPreference
import kotlin.math.abs

enum class PlayerLayoutMode {
    TwoPane,
    Stacked,
}

fun playerLayoutMode(widthDp: Float): PlayerLayoutMode =
    if (widthDp < 840f) PlayerLayoutMode.Stacked else PlayerLayoutMode.TwoPane

fun standardLyricPreviewLineCount(
    layoutMode: PlayerLayoutMode,
    heightDp: Float,
): Int = if (layoutMode == PlayerLayoutMode.Stacked && heightDp < 720f) 3 else 5

fun immersiveVisibleLyricLineCount(
    layoutMode: PlayerLayoutMode,
    heightDp: Float,
): Int = if (layoutMode == PlayerLayoutMode.Stacked || heightDp < 640f) 5 else 7

enum class PlayerControl {
    Repeat,
    Previous,
    PlayPause,
    Next,
    Favorite,
    Queue,
}

val frozenPlayerControlOrder: List<PlayerControl> = listOf(
    PlayerControl.Repeat,
    PlayerControl.Previous,
    PlayerControl.PlayPause,
    PlayerControl.Next,
    PlayerControl.Favorite,
    PlayerControl.Queue,
)

enum class PlayerSurface {
    Standard,
    ImmersiveLyrics,
}

enum class PlayerNavigationTarget {
    PreviousAppRoute,
    StandardPlayer,
}

fun playerBackTarget(surface: PlayerSurface): PlayerNavigationTarget = when (surface) {
    PlayerSurface.Standard -> PlayerNavigationTarget.PreviousAppRoute
    PlayerSurface.ImmersiveLyrics -> PlayerNavigationTarget.StandardPlayer
}

fun playerDownSwipeTarget(@Suppress("UNUSED_PARAMETER") surface: PlayerSurface): PlayerNavigationTarget =
    PlayerNavigationTarget.PreviousAppRoute

object PlayerDismissGestureContract {
    const val minimumDownwardDistanceDp: Float = 72f
    const val maximumHorizontalToVerticalRatio: Float = 0.65f
    const val safeHandleHeightDp: Float = 48f
}

fun isSafePlayerDismissDrag(horizontalDp: Float, verticalDp: Float): Boolean =
    verticalDp >= PlayerDismissGestureContract.minimumDownwardDistanceDp &&
        abs(horizontalDp) <= verticalDp * PlayerDismissGestureContract.maximumHorizontalToVerticalRatio

val PageLyricsTypographyPreference.fontFamily: FontFamily
    get() = when (font) {
        LyricFontChoice.FollowDefault -> FontFamily.Default
        LyricFontChoice.SystemSans -> FontFamily.SansSerif
        LyricFontChoice.SystemSerif -> FontFamily.Serif
        LyricFontChoice.SystemMonospace -> FontFamily.Monospace
    }

val PageLyricsTypographyPreference.sizeScale: Float
    get() = when (size) {
        LyricSizeLevel.Tiny -> 0.72f
        LyricSizeLevel.VerySmall -> 0.82f
        LyricSizeLevel.Small -> 0.91f
        LyricSizeLevel.Standard -> 1.00f
        LyricSizeLevel.Large -> 1.10f
        LyricSizeLevel.VeryLarge -> 1.22f
        LyricSizeLevel.Huge -> 1.36f
    }

fun TextStyle.withPageLyricsTypography(preference: PageLyricsTypographyPreference): TextStyle = copy(
    fontFamily = preference.fontFamily,
    fontSize = fontSize * preference.sizeScale,
    lineHeight = lineHeight * preference.sizeScale,
)
