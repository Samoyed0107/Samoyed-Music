package com.wenking.samoyedmusic.feature.video

import androidx.compose.ui.unit.dp
import org.junit.Assert.assertEquals
import org.junit.Test

class VideoCatalogGridContractTest {
    @Test
    fun searchAndArtistUseTheSameFourThreeTwoColumnBreakpoints() {
        assertEquals(4, videoCatalogGridColumns(880.dp))
        assertEquals(4, videoCatalogGridColumns(1240.dp))
        assertEquals(3, videoCatalogGridColumns(879.dp))
        assertEquals(3, videoCatalogGridColumns(640.dp))
        assertEquals(2, videoCatalogGridColumns(639.dp))
    }

    @Test
    fun sharedVideoCardRejectsUntrustedRelativeArtworkAndKeepsSourceFallBack() {
        assertEquals(null, videoCatalogArtworkModel("cover.jpg"))
        assertEquals(null, videoCatalogArtworkModel("https://example.com/cover.jpg", loadFailed = true))
        assertEquals("https://example.com/cover.jpg", videoCatalogArtworkModel(" https://example.com/cover.jpg "))
    }
}
