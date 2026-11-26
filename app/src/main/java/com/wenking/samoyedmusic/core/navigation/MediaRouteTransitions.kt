package com.wenking.samoyedmusic.core.navigation

import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideOutHorizontally

/**
 * Player Mini/Full already owns its measured morph. Video destinations own the
 * video output surface. Neither should inherit NavHost's 700ms crossfade:
 * outgoing pages/surfaces can remain visible over the incoming destination.
 *
 * Other destinations retain exactly the previous default NavHost crossfade.
 * Full/Lyrics use their explicit destination-level transitions instead.
 */
internal fun hasIndependentMediaTransition(from: String?, to: String?): Boolean =
    isIndependentMediaRoute(from) || isIndependentMediaRoute(to)

private fun isIndependentMediaRoute(route: String?): Boolean =
    route == AppDestination.FullPlayer.route ||
        route == AppDestination.ImmersiveLyrics.route ||
        route == AppDestination.FullscreenVideoPlayback.route ||
        route == AppDestination.RemoteVideoPlayback.route ||
        route == AppDestination.RemoteFullscreenVideoPlayback.route ||
        route == AppDestination.DownloadedVideoPlayback.route ||
        route == AppDestination.DownloadedFullscreenVideoPlayback.route

internal fun rootMediaEnter(from: String?, to: String?): EnterTransition =
    if (hasIndependentMediaTransition(from, to)) EnterTransition.None
    else fadeIn(animationSpec = tween(700))

internal fun rootMediaExit(from: String?, to: String?): ExitTransition =
    if (hasIndependentMediaTransition(from, to)) ExitTransition.None
    else fadeOut(animationSpec = tween(700))

/**
 * Only secondary destinations participate in horizontal back. The system and
 * NavHost own the gesture progress, cancellation and single back-stack pop.
 * Player morph, lyrics, fullscreen video and the Discover/My tabs stay with
 * their independent presentation contracts.
 */
internal fun isSideSwipePop(from: String?, to: String?): Boolean =
    from != null && to != null &&
        from !in AppDestination.topLevelDestinations.map { it.route } &&
        !isSpecialPresentationRoute(from) && !isSpecialPresentationRoute(to)

private fun isSpecialPresentationRoute(route: String): Boolean =
    route == AppDestination.FullPlayer.route ||
        route == AppDestination.ImmersiveLyrics.route ||
        route == AppDestination.FullscreenVideoPlayback.route ||
        route == AppDestination.RemoteFullscreenVideoPlayback.route ||
        route == AppDestination.DownloadedFullscreenVideoPlayback.route

internal fun rootSideSwipePopEnter(from: String?, to: String?): EnterTransition =
    if (isSideSwipePop(from, to)) EnterTransition.None else rootMediaEnter(from, to)

internal fun sideSwipePopDurationMillis(from: String?, isPad: Boolean): Int =
    when (from) {
        AppDestination.VideoPlayback.route,
        AppDestination.RemoteVideoPlayback.route,
        AppDestination.DownloadedVideoPlayback.route -> 280
        else -> if (isPad) 413 else 366
    }

internal fun rootSideSwipePopExit(
    from: String?,
    to: String?,
    isPad: Boolean = false,
): ExitTransition =
    if (isSideSwipePop(from, to)) {
        slideOutHorizontally(
            animationSpec = tween(sideSwipePopDurationMillis(from, isPad), easing = FastOutSlowInEasing),
        ) { width -> width }
    } else {
        rootMediaExit(from, to)
    }
