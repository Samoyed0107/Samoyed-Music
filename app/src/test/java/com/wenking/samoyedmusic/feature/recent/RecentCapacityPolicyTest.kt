package com.wenking.samoyedmusic.feature.recent

import com.wenking.samoyedmusic.core.model.AudioQuality
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RecentCapacityPolicyTest {
    @Test
    fun fourBucketsRetainOnlyNewestAndClearEvictedCollectionReferences() {
        val state = PlaybackHistoryPersistentState(
            lastAssignedSequence = 1100,
            songsByKey = (1..1002).associate { i ->
                "song$i" to PlaybackHistorySong(
                    key = "song$i", identityKind = PlaybackHistorySongIdentityKind.LOCAL_MEDIASTORE,
                    title = "Song $i", artist = "Artist", quality = AudioQuality.Unknown,
                    lastPlayedSequence = i.toLong(),
                    playlistHistoryKey = if (i == 1002) "playlist1" else null,
                    albumHistoryKey = if (i == 1002) "album1" else null,
                )
            },
            playlistsByKey = (1..723).associate { i ->
                "playlist$i" to PlaybackHistoryPlaylist("playlist$i", "List $i", lastPlayedSequence = i.toLong())
            },
            albumsByKey = (1..723).associate { i ->
                "album$i" to PlaybackHistoryAlbum(
                    "album$i", PlaybackHistoryAlbumRouteKind.LOCAL_LIBRARY, "Album $i",
                    lastPlayedSequence = i.toLong(),
                )
            },
            videosByKey = (1..723).associate { i ->
                "video$i" to PlaybackHistoryVideo("video$i", "song$i", "Video $i", "Artist", lastPlayedSequence = i.toLong())
            },
        )
        val trimmed = boundedPlaybackHistory(state)
        assertEquals(RECENT_SONG_LIMIT, trimmed.songsByKey.size)
        assertEquals(RECENT_COLLECTION_LIMIT, trimmed.playlistsByKey.size)
        assertEquals(RECENT_COLLECTION_LIMIT, trimmed.albumsByKey.size)
        assertEquals(RECENT_COLLECTION_LIMIT, trimmed.videosByKey.size)
        assertFalse(trimmed.songsByKey.containsKey("song1"))
        assertTrue(trimmed.songsByKey.containsKey("song1002"))
        assertNull(trimmed.songsByKey.getValue("song1002").playlistHistoryKey)
        assertNull(trimmed.songsByKey.getValue("song1002").albumHistoryKey)
        assertEquals(trimmed, boundedPlaybackHistory(trimmed))
    }
}
