package com.wenking.samoyedmusic.core.design

import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/** Window-constraint-based visual placement only; does not own Queue or Comments state. */
fun playerPaneFromBottom(width: Dp, height: Dp): Boolean =
    width < 600.dp && height >= 480.dp
