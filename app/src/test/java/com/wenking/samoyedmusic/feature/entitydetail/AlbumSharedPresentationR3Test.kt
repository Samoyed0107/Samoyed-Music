package com.wenking.samoyedmusic.feature.entitydetail

import com.wenking.samoyedmusic.feature.entitydetail.remote.normalizeKugouArtistArtwork
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.assertFalse
import org.junit.Test

class AlbumSharedPresentationR3Test {
    @Test
    fun kugouAlbumArtworkIsNormalizedAndUntrustedSourcesAreRejected() {
        assertEquals(
            "https://imge.kugou.com/stdmusic/400/cover.jpg",
            normalizeKugouArtistArtwork(" https://imge.kugou.com/stdmusic/{size}/cover.jpg "),
        )
        assertEquals(
            "https://singerimg.kugou.com/a.jpg",
            normalizeKugouArtistArtwork("http://singerimg.kugou.com/a.jpg"),
        )
        assertEquals(
            "https://imge.kugou.com/a.jpg",
            normalizeKugouArtistArtwork("https://imge.kugou.com/a.jpg"),
        )
        listOf(null, "", "  ", "not-a-url", "file:///tmp/image.jpg", "ftp://imge.kugou.com/a.jpg",
            "https://evil.example/a.jpg", "https://imge.kugou.com.evil.example/a.jpg",
        ).forEach { assertNull("Rejected artwork: $it", normalizeKugouArtistArtwork(it)) }
    }

    @Test
    fun bothBackendsUseTheCanonicalSharedAlbumScaffold() {
        val root = "src/main/java/com/wenking/samoyedmusic/feature/entitydetail/"
        val standard = File(root + "AlbumDetailScreen.kt").readText()
        val lite = File(root + "LiteAlbumDetailDestination.kt").readText()
        val shared = File(root + "SharedAlbumHeader.kt").readText()
        assertTrue(standard.contains("SharedAlbumPresentation("))
        assertTrue(lite.contains("SharedAlbumPresentation("))
        assertFalse(standard.contains("LazyColumn("))
        assertFalse(lite.contains("LazyColumn("))
        assertTrue(shared.contains("BoxWithConstraints("))
        assertTrue(shared.contains("EntityArtwork("))
        assertFalse(shared.contains("DetailAtmosphere("))
        assertTrue(shared.contains("SharedAlbumHeader("))
        assertTrue(shared.contains("SharedAlbumActionStrip("))
        assertTrue(shared.contains("LibraryListToolbar("))
        assertTrue(shared.contains("CanonicalCompactSongTableHeader("))
        assertTrue(shared.contains("LazyColumn("))
        assertTrue(standard.contains("LibrarySongRow("))
        assertTrue(lite.contains("LibrarySongRow("))
        assertTrue(lite.contains("playbackEnabled = localEntry != null || index in queue.indices"))
        assertTrue(lite.contains("dimTitleWhenPlaybackUnavailable = false"))
        assertTrue(lite.contains("onOverflow = providerEntry?.let"))
        assertTrue(lite.contains("normalizeKugouArtistArtwork("))
        assertTrue(standard.contains("onFavoriteToggle"))
        assertTrue(standard.contains("onSongActionRequest"))
    }
}
