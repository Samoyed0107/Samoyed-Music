package com.wenking.samoyedmusic.feature.favorite

import com.wenking.samoyedmusic.core.model.FakeMusicData
import com.wenking.samoyedmusic.playback.FakePlayerController
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class FavoritePlaybackTest {
    @Test
    fun playAllPreservesCentralFavoriteOrderAndStartsAtFirstSong() {
        val request = requireNotNull(
            favoritePlaybackRequest(FakeFavoritesData.songs, startIndex = 0),
        )
        val controller = FakePlayerController(queue = FakeMusicData.songs)

        controller.playQueue(request.queue, request.startIndex)

        assertEquals(FakeFavoritesData.songs, controller.state.queue)
        assertEquals(0, controller.state.currentQueueIndex)
        assertEquals(FakeFavoritesData.songs.first(), controller.state.currentSong)
        assertTrue(controller.state.isPlaying)
    }

    @Test
    fun everyVisibleRowMapsToTheSameFavoriteQueueIndex() {
        FakeFavoritesData.songs.indices.forEach { rowIndex ->
            val request = requireNotNull(
                favoritePlaybackRequest(FakeFavoritesData.songs, rowIndex),
            )
            val controller = FakePlayerController(queue = FakeMusicData.songs)

            controller.playQueue(request.queue, request.startIndex)

            assertEquals(FakeFavoritesData.songs, controller.state.queue)
            assertEquals(rowIndex, controller.state.currentQueueIndex)
            assertEquals(FakeFavoritesData.songs[rowIndex], controller.state.currentSong)
            assertTrue(controller.state.isPlaying)
        }
    }

    @Test
    fun invalidRowIndicesDoNotCreatePlaybackRequests() {
        assertNull(favoritePlaybackRequest(FakeFavoritesData.songs, -1))
        assertNull(favoritePlaybackRequest(FakeFavoritesData.songs, FakeFavoritesData.songs.size))
        assertNull(favoritePlaybackRequest(emptyList(), 0))
    }

    @Test
    fun currentAndPlayingPresentationDerivesOnlyFromRootPlayerState() {
        val uiState = FavoritesUiState()
        val selectedSong = FakeFavoritesData.songs[3]
        val controller = FakePlayerController(queue = FakeMusicData.songs)

        val beforePlayback = favoriteSongPlaybackState(selectedSong, controller.state)
        assertFalse(beforePlayback.isCurrent)
        assertFalse(beforePlayback.isPlaying)

        controller.playQueue(FakeFavoritesData.songs, startIndex = 3)
        val whilePlaying = favoriteSongPlaybackState(selectedSong, controller.state)
        assertTrue(whilePlaying.isCurrent)
        assertTrue(whilePlaying.isPlaying)

        controller.togglePlayPause()
        val whilePaused = favoriteSongPlaybackState(selectedSong, controller.state)
        assertTrue(whilePaused.isCurrent)
        assertFalse(whilePaused.isPlaying)

        assertEquals(FavoriteCollectionSegment.Favorites, uiState.selectedCollection)
        assertEquals(FavoriteContentCategory.Songs, uiState.selectedCategory)
    }
}
