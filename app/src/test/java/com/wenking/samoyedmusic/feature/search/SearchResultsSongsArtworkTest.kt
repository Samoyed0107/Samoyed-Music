package com.wenking.samoyedmusic.feature.search

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Test

class SearchResultsSongsArtworkTest {
    @Test
    fun validRealSongArtworkSelectsRemotePresentationInsteadOfSyntheticIdentity() {
        val realArtwork = "https://imge.kugou.com/stdmusic/400/real-song.jpg"
        val syntheticIdentity = "remote:kugou:song:123"

        val model = searchSongArtworkModel("  $realArtwork  ")

        assertEquals(realArtwork, model)
        assertNotEquals(syntheticIdentity, model)
    }

    @Test
    fun nullBlankMalformedAndNonHttpSongArtworkSelectFallback() {
        assertNull(searchSongArtworkModel(null))
        assertNull(searchSongArtworkModel("   "))
        assertNull(searchSongArtworkModel("cover.jpg"))
        assertNull(searchSongArtworkModel("https://"))
        assertNull(searchSongArtworkModel("https://[malformed"))
    }

    @Test
    fun imageLoadFailureSelectsFallbackEvenForOtherwiseValidSongArtwork() {
        val realArtwork = "https://imge.kugou.com/stdmusic/400/real-song.jpg"

        assertNull(searchSongArtworkModel(realArtwork, loadFailed = true))
    }
}
