package com.wenking.samoyedmusic.feature.favorite

import com.wenking.samoyedmusic.core.model.PlaybackAccess
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertTrue
import org.junit.Test

class FakeFavoritesDataTest {
    @Test
    fun songs_areStableUniqueAndDeterministic() {
        val firstRead = FakeFavoritesData.songs
        val secondRead = FakeFavoritesData.songs

        assertEquals(
            (1..8).map { index -> "favorite-song-%02d".format(index) },
            firstRead.map { song -> song.id },
        )
        assertEquals(firstRead.size, firstRead.map { song -> song.id }.distinct().size)
        assertEquals(firstRead, secondRead)
    }

    @Test
    fun songs_areCompletePlayableSongObjects() {
        assertTrue(
            FakeFavoritesData.songs.all { song ->
                song.id.isNotBlank() &&
                    !song.hash.isNullOrBlank() &&
                    song.title.isNotBlank() &&
                    song.artist.isNotBlank() &&
                    !song.album.isNullOrBlank() &&
                    (song.durationMs ?: 0L) > 0L &&
                    song.playbackAccess is PlaybackAccess.Free
            },
        )
    }

    @Test
    fun playbackRequestsCopyTheCentralListInsteadOfSharingMutableIdentity() {
        val request = requireNotNull(favoritePlaybackRequest(FakeFavoritesData.songs, 0))

        assertEquals(FakeFavoritesData.songs, request.queue)
        assertNotSame(FakeFavoritesData.songs, request.queue)
    }
}
