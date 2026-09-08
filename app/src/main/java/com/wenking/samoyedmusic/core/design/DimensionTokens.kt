package com.wenking.samoyedmusic.core.design

import androidx.compose.ui.unit.dp

object KcpSpacing {
    val xxs = 4.dp
    val xs = 8.dp
    val sm = 12.dp
    val md = 16.dp
    val lg = 20.dp
    val xl = 24.dp
    val xxl = 32.dp
    val xxxl = 40.dp
    val huge = 48.dp
    val giant = 64.dp
}

object KcpRadii {
    val sm = 12.dp
    val md = 16.dp
    val lg = 20.dp
    val xl = 24.dp
    val xxl = 32.dp
    val pill = 100.dp
}

object KcpDimensions {
    val minimumTouchTarget = 48.dp
    val artworkThumbnailSize = 64.dp
    val topLevelNavigationHeight = 56.dp
    val contentMaxWidth = 1440.dp
    val pagePaddingCompact = 48.dp
    val pagePaddingMedium = 64.dp
    val pagePaddingExpanded = 80.dp
    val mediumWindowWidth = 840.dp
    val expandedWindowWidth = 1200.dp
}

enum class KcpContentLane(val maxWidth: androidx.compose.ui.unit.Dp) {
    Default(KcpDimensions.contentMaxWidth),
    Editorial(1200.dp),
    Library(1320.dp),
}
