package com.wenking.samoyedmusic.core.navigation

import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally

internal fun primaryTabDirection(from: String?, to: String?): Int {
    val routes = AppDestination.topLevelDestinations.map { it.route }
    val start = routes.indexOf(from)
    val end = routes.indexOf(to)
    return if (start < 0 || end < 0) 0 else (end - start).compareTo(0)
}

internal fun primaryTabEnter(from: String?, to: String?): EnterTransition? {
    val direction = primaryTabDirection(from, to)
    return if (direction == 0) null else
        fadeIn(tween(180)) + slideInHorizontally(tween(180)) { direction * it / 24 }
}

internal fun primaryTabExit(from: String?, to: String?): ExitTransition? {
    val direction = primaryTabDirection(from, to)
    return if (direction == 0) null else
        fadeOut(tween(120)) + slideOutHorizontally(tween(180)) { -direction * it / 24 }
}
