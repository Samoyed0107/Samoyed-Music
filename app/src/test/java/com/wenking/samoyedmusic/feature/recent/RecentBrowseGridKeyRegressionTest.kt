package com.wenking.samoyedmusic.feature.recent

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class RecentBrowseGridKeyRegressionTest {
    @Test
    fun videoRowsHaveUniqueIdentityKeysRatherThanLiteralPlaceholders() {
        val first = recentBrowseGridRowKey("video", "mv-001")
        val second = recentBrowseGridRowKey("video", "mv-002")
        assertEquals("video:mv-001", first)
        assertNotEquals(first, second)
        assertNotEquals(first, recentBrowseGridRowKey("album", "mv-001"))
        assertNotEquals(first, recentBrowseGridRowKey("playlist", "mv-001"))
    }

    @Test
    fun browseSourceDoesNotEscapeKotlinStringInterpolation() {
        val source = File(
            "src/main/java/com/wenking/samoyedmusic/feature/recent/RecentBrowseContent.kt",
        ).readText()
        val escapedInterpolation = 92.toChar().toString() + 36.toChar() + 123.toChar()
        assertFalse(source.contains(escapedInterpolation))
        for (category in listOf("playlist", "album", "video")) {
            assertTrue(source.contains("recentBrowseGridRowKey(\"$category\", it.first().key)"))
        }
    }

    @Test
    fun recentAndLocalTabsDoNotPaintExtraSolidBackgroundMask() {
        val root = "src/main/java/com/wenking/samoyedmusic/feature/"
        val recentBrowse = File(root + "recent/RecentBrowseContent.kt").readText()
        val recentSongs = File(root + "recent/RecentPlaybackScreen.kt").readText()
        val local = File(root + "localmusic/LocalDownloadScreen.kt").readText()
        val maskedTabs = "Box(Modifier.fillMaxWidth().background(KcpTheme.colors.background)) { categoryTabs() }"
        val maskedSongControls = "Column(Modifier.fillMaxWidth().background(KcpTheme.colors.background))"
        assertFalse(recentBrowse.contains(maskedTabs))
        assertFalse(local.contains(maskedTabs))
        assertFalse(recentSongs.contains(maskedSongControls))
        assertFalse(local.contains(maskedSongControls))
    }
}
