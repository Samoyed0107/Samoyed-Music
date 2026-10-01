package com.wenking.samoyedmusic.feature.library.components

import androidx.compose.ui.unit.dp
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class LibraryDensityTest {
    @Test
    fun densityTokensStayWithinFrozenContract() {
        assertTrue(LibraryDensity.songRowHeight in 52.dp..58.dp)
        assertTrue(LibraryDensity.songArtworkSize in 38.dp..44.dp)
        assertTrue(LibraryDensity.tableHeaderHeight in 36.dp..40.dp)
        assertTrue(LibraryDensity.segmentedControlHeight in 44.dp..48.dp)
        assertTrue(LibraryDensity.categoryTabsHeight in 44.dp..50.dp)
        assertTrue(LibraryDensity.toolbarHeight in 48.dp..52.dp)
    }

    @Test
    fun durationFormatterHandlesMissingAndNormalValues() {
        assertEquals("", formatLibraryDuration(null))
        assertEquals("", formatLibraryDuration(0L))
        assertEquals("", formatLibraryDuration(-1L))
        assertEquals("0:00", formatLibraryDuration(1L))
        assertEquals("4:35", formatLibraryDuration(275_000L))
    }
}
