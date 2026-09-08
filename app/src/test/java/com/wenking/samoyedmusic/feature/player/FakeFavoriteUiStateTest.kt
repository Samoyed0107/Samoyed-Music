package com.wenking.samoyedmusic.feature.player

import com.wenking.samoyedmusic.core.model.FakeMusicData
import com.wenking.samoyedmusic.feature.favorite.FakeFavoritesData
import com.wenking.samoyedmusic.playback.FakePlayerController
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class FakeFavoriteUiStateTest {
    @Test
    fun sharedFullPlayerOwner_preservesPerSongStateAcrossBothSurfaces() {
        val sharedOwner = FakeFavoriteUiState()
        val standardPlayerState = sharedOwner
        val immersiveLyricsState = sharedOwner

        standardPlayerState.toggle(FakeMusicData.songs[0])
        assertTrue(immersiveLyricsState.isFavorite("song-001"))

        immersiveLyricsState.toggle(FakeMusicData.songs[1])
        assertTrue(standardPlayerState.isFavorite("song-001"))
        assertTrue(standardPlayerState.isFavorite("song-002"))
    }

    @Test
    fun toggle_tracksFavoritesPerSongWithoutPlaybackOwnership() {
        val state = FakeFavoriteUiState()

        state.toggle(FakeMusicData.songs[0])
        state.toggle(FakeMusicData.songs[1])

        assertTrue(state.isFavorite("song-001"))
        assertTrue(state.isFavorite("song-002"))

        state.toggle(FakeMusicData.songs[0])

        assertFalse(state.isFavorite("song-001"))
        assertTrue(state.isFavorite("song-002"))
    }

    @Test
    fun playerAndFavoritesCollectionShareOneStableIdOwnerWithoutTouchingPlayback() {
        val controller = FakePlayerController(
            queue = FakeMusicData.songs,
            initialQueueIndex = 2,
            initialPositionMs = 31_000L,
            initiallyPlaying = true,
        )
        val song = requireNotNull(controller.state.currentSong)
        val playbackBefore = controller.state
        val favorites = FakeFavoriteUiState(initialFavoriteSongs = FakeFavoritesData.songs)

        favorites.toggle(song)
        assertTrue(favorites.isFavorite(song.id))
        assertTrue(favorites.favoriteSongs.any { it.id == song.id })
        assertEquals(playbackBefore, controller.state)

        favorites.removeAll(listOf(song.id))
        assertFalse(favorites.isFavorite(song.id))
        assertTrue(favorites.favoriteSongs.none { it.id == song.id })
        assertEquals(playbackBefore, controller.state)

        favorites.toggle(song)
        assertTrue(favorites.isFavorite(song.id))
        assertEquals(playbackBefore, controller.state)
    }
}
