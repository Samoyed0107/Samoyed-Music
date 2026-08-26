package com.kugouconcept.pad.feature.player

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class FakeFavoriteUiStateTest {
    @Test
    fun toggle_tracksFavoritesPerSongWithoutPlaybackOwnership() {
        val state = FakeFavoriteUiState()

        state.toggle("song-001")
        state.toggle("song-002")

        assertTrue(state.isFavorite("song-001"))
        assertTrue(state.isFavorite("song-002"))

        state.toggle("song-001")

        assertFalse(state.isFavorite("song-001"))
        assertTrue(state.isFavorite("song-002"))
    }
}
