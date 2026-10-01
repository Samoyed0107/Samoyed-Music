package com.wenking.samoyedmusic.feature.library.components

import androidx.compose.ui.unit.dp

/** Frozen Library-specific density policy from UI Density Contract v1.0. */
object LibraryDensity {
    val songRowHeight = 56.dp
    val songArtworkSize = 42.dp
    val tableHeaderHeight = 38.dp
    val topUtilityHeight = 52.dp
    val segmentedControlHeight = 48.dp
    val categoryTabsHeight = 48.dp
    val toolbarHeight = 50.dp
    val sectionGap = 16.dp
    val largeSectionGap = 24.dp
    val indexColumnWidth = 52.dp
    val actionsColumnWidth = 104.dp
}

fun formatLibraryDuration(durationMs: Long?): String {
    val knownDurationMs = durationMs?.takeIf { it > 0L } ?: return ""
    val totalSeconds = knownDurationMs / 1_000L
    val minutes = totalSeconds / 60L
    val seconds = totalSeconds % 60L
    return "$minutes:${seconds.toString().padStart(2, '0')}"
}
