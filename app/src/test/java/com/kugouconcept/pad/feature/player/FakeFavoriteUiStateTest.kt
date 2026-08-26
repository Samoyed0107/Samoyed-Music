package com.kugouconcept.pad.feature.player

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class FakeFavoriteUiStateTest {
    @Test
    fun sharedFullPlayerOwner_preservesPerSongStateAcrossBothSurfaces() {
        val sharedOwner = FakeFavoriteUiState()
        val standardPlayerState = sharedOwner
        val immersiveLyricsState = sharedOwner

        standardPlayerState.toggle("song-001")
        assertTrue(immersiveLyricsState.isFavorite("song-001"))

        immersiveLyricsState.toggle("song-002")
        assertTrue(standardPlayerState.isFavorite("song-001"))
        assertTrue(standardPlayerState.isFavorite("song-002"))
    }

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
