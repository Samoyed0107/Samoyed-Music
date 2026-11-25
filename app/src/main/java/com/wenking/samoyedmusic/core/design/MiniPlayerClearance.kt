package com.wenking.samoyedmusic.core.design

import androidx.compose.runtime.Composable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/** Mini footprint within the app's safe viewport. System insets are handled by the root. */
internal val LocalMiniPlayerClearance = compositionLocalOf { 0.dp }

/** Use at the owner of a vertical scroll tail, preserving any existing minimum. */
@Composable
internal fun miniPlayerScrollClearance(minimum: Dp = 0.dp): Dp =
    maxOf(minimum, LocalMiniPlayerClearance.current)
