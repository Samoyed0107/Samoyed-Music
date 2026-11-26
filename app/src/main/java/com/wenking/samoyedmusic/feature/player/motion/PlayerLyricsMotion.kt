package com.wenking.samoyedmusic.feature.player.motion

import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import com.wenking.samoyedmusic.core.navigation.AppDestination

/** Only Full/Lyrics own this space transition. Mini/Full is exclusively the measured container morph. */
internal fun playerSpaceEnter(from: String?, to: String?): EnterTransition = when {
    from == AppDestination.FullPlayer.route && to == AppDestination.ImmersiveLyrics.route ->
        fadeIn(tween(220)) + slideInVertically(tween(260)) { it / 10 }
    from == AppDestination.ImmersiveLyrics.route && to == AppDestination.FullPlayer.route ->
        fadeIn(tween(220)) + slideInVertically(tween(260)) { -it / 12 }
    else -> EnterTransition.None
}

internal fun playerSpaceExit(from: String?, to: String?): ExitTransition = when {
    from == AppDestination.FullPlayer.route && to == AppDestination.ImmersiveLyrics.route ->
        fadeOut(tween(160)) + slideOutVertically(tween(240)) { -it / 12 }
    from == AppDestination.ImmersiveLyrics.route && to == AppDestination.FullPlayer.route ->
        fadeOut(tween(160)) + slideOutVertically(tween(240)) { it / 10 }
    else -> ExitTransition.None
}
