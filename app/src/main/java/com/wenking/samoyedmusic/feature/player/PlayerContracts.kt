package com.wenking.samoyedmusic.feature.player

import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import com.wenking.samoyedmusic.feature.settings.LyricFontChoice
import com.wenking.samoyedmusic.feature.settings.LyricSizeLevel
import com.wenking.samoyedmusic.feature.settings.PageLyricsTypographyPreference
import kotlin.math.abs

enum class PlayerLayoutMode {
    TwoPane,
    Stacked,
}

enum class LyricBrowseMode {
    PreviewOnly,
    BrowseAndExplicitSeek,
}

enum class StandardLyricAreaGestureResult {
    OpenImmersive,
    BrowseOnly,
    ChildActionOnly,
}

fun resolveStandardLyricAreaGesture(
    movementDp: Float,
    childConsumedGesture: Boolean,
    touchSlopDp: Float,
): StandardLyricAreaGestureResult = when {
    movementDp > touchSlopDp -> StandardLyricAreaGestureResult.BrowseOnly
    childConsumedGesture -> StandardLyricAreaGestureResult.ChildActionOnly
    else -> StandardLyricAreaGestureResult.OpenImmersive
}

fun dispatchStandardLyricAreaGesture(
    result: StandardLyricAreaGestureResult,
    onOpenImmersive: () -> Unit,
) {
    if (result == StandardLyricAreaGestureResult.OpenImmersive) onOpenImmersive()
}

fun lyricBrowseMode(surface: PlayerSurface, layoutMode: PlayerLayoutMode): LyricBrowseMode = when (surface) {
    PlayerSurface.Standard -> if (layoutMode == PlayerLayoutMode.TwoPane) {
        LyricBrowseMode.BrowseAndExplicitSeek
    } else {
        LyricBrowseMode.PreviewOnly
    }
    PlayerSurface.ImmersiveLyrics -> LyricBrowseMode.BrowseAndExplicitSeek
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
    const val positionThresholdFraction: Float = 0.5f
    const val minimumFlingDistanceDp: Float = 12f
    const val minimumDownwardVelocityDpPerSecond: Float = 900f
    const val safeHandleHeightDp: Float = 48f
}

enum class PlayerDismissAnchor {
    Expanded,
    Dismissed,
}

@Stable
class PlayerDismissDragState {
    var currentAnchor by mutableStateOf(PlayerDismissAnchor.Expanded)
        private set

    var offsetPx by mutableFloatStateOf(0f)
        private set

    var dismissedOffsetPx by mutableFloatStateOf(0f)
        private set

    private var dismissDelivered = false

    fun updateDismissedOffset(heightPx: Int) {
        dismissedOffsetPx = heightPx.coerceAtLeast(0).toFloat()
        offsetPx = when (currentAnchor) {
            PlayerDismissAnchor.Expanded -> offsetPx.coerceIn(0f, dismissedOffsetPx)
            PlayerDismissAnchor.Dismissed -> dismissedOffsetPx
        }
    }

    fun dragBy(deltaPx: Float): Float {
        if (dismissedOffsetPx <= 0f) return 0f
        val previous = offsetPx
        offsetPx = (offsetPx + deltaPx).coerceIn(0f, dismissedOffsetPx)
        currentAnchor = PlayerDismissAnchor.Expanded
        return offsetPx - previous
    }

    /** Nested-scroll children remain authoritative; only their unconsumed downward remainder reaches Player. */
    fun consumeRemainingDownwardDelta(availableYPx: Float): Float =
        if (availableYPx > 0f) dragBy(availableYPx) else 0f

    fun targetAnchor(
        velocityYPxPerSecond: Float,
        minimumVelocityPxPerSecond: Float,
        minimumFlingTravelPx: Float,
    ): PlayerDismissAnchor {
        if (dismissedOffsetPx <= 0f) return PlayerDismissAnchor.Expanded
        val positionDismiss = offsetPx >= dismissedOffsetPx * PlayerDismissGestureContract.positionThresholdFraction
        val velocityDismiss = offsetPx >= minimumFlingTravelPx &&
            velocityYPxPerSecond >= minimumVelocityPxPerSecond
        return if (positionDismiss || velocityDismiss) {
            PlayerDismissAnchor.Dismissed
        } else {
            PlayerDismissAnchor.Expanded
        }
    }

    fun updateAnimatedOffset(valuePx: Float) {
        offsetPx = valuePx.coerceIn(0f, dismissedOffsetPx)
    }

    fun snapTo(anchor: PlayerDismissAnchor) {
        currentAnchor = anchor
        offsetPx = if (anchor == PlayerDismissAnchor.Dismissed) dismissedOffsetPx else 0f
        if (anchor == PlayerDismissAnchor.Expanded) dismissDelivered = false
    }

    fun dispatchDismissReached(onDismiss: () -> Unit): Boolean {
        if (currentAnchor != PlayerDismissAnchor.Dismissed || dismissDelivered) return false
        dismissDelivered = true
        onDismiss()
        return true
    }

    fun resetForNextPresentation() {
        currentAnchor = PlayerDismissAnchor.Expanded
        offsetPx = 0f
        dismissDelivered = false
    }
}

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
