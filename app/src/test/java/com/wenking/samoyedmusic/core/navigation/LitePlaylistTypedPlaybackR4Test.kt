package com.wenking.samoyedmusic.core.navigation

import com.wenking.samoyedmusic.core.model.*
import com.wenking.samoyedmusic.core.remote.*
import com.wenking.samoyedmusic.playback.*
import org.junit.Assert.*
import org.junit.Test

class LitePlaylistTypedPlaybackR4Test {
    private fun song(id: String): Song = Song(
        id = RemoteCatalogRef(RemoteCatalogProvider.Kugou, RemoteCatalogEntityKind.Song, id).canonicalId(),
        hash = "A1B2C3D4E5F6",
        title = "Song $id",
        artist = "Artist",
        album = null,
        artworkUrl = null,
        durationMs = 180_000,
        quality = AudioQuality.Unknown,
        playbackAccess = PlaybackAccess.Unresolved,
    )

    @Test
    fun playlistOrderClickedIndexAndKnownLiteMixSongSurviveTypedQueue() {
        val tracks = listOf(song("11"), song("22"), song("33"))
        val queue = tracks.asLitePlaylistPlaybackEntries()
        assertEquals(tracks, queue.map { it.song })
        val clickedIndex = 1
        assertEquals("22", queue[clickedIndex].remoteBinding!!.nativeIdentity.value)
        queue.forEachIndexed { index, entry ->
            assertEquals(tracks[index].hash, entry.song!!.hash)
            assertEquals(PlaybackQueueSource.RemoteCatalog, entry.source)
            assertEquals(PlaybackSourceContext.RemoteResolution, entry.sourceContext)
            assertEquals(KugouBackendProvenance.Known(KugouBackend.LITE), entry.remoteBinding!!.provenance)
            assertEquals(KugouNativeIdentityRole.MIX_SONG_ID, entry.remoteBinding!!.nativeIdentity.role)
            assertEquals((index + 1L).toString() + (index + 1L), entry.remoteBinding!!.nativeIdentity.value)
        }
    }

    @Test
    fun nonSongOrUnqualifiedIdentityCannotProduceLiteEntry() {
        val fake = song("123").copy(id = "unqualified-song")
        assertTrue(listOf(fake).asLitePlaylistPlaybackEntries().isEmpty())
        val album = song("456").copy(id = RemoteCatalogRef(
            RemoteCatalogProvider.Kugou, RemoteCatalogEntityKind.Album, "456",
        ).canonicalId())
        assertTrue(listOf(album).asLitePlaylistPlaybackEntries().isEmpty())
    }
}
