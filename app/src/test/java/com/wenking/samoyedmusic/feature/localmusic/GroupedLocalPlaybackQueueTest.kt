package com.wenking.samoyedmusic.feature.localmusic

import com.wenking.samoyedmusic.feature.entitydetail.FakeEntityDetailCatalog
import com.wenking.samoyedmusic.playback.PlaybackQueueSource
import com.wenking.samoyedmusic.playback.PlaybackSourceContext
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class GroupedLocalPlaybackQueueTest {
    private val localTracks = derivedLocalTracks(
        defaultStage1ExternalLocalLibraryState().externalTracks,
        defaultStage1DownloadLibraryState().downloadedTracks,
    )

    @Test
    fun localArtistQueueConstructionPreservesEveryTrackLocalLocation() {
        val detail = requireNotNull(
            FakeEntityDetailCatalog.localArtist(FakeEntityDetailCatalog.LOCAL_ARTIST_JAY, localTracks),
        )

        assertLocalSourceContexts(detail.tracks)
    }

    @Test
    fun localAlbumQueueConstructionPreservesEveryTrackLocalLocation() {
        val detail = requireNotNull(
            FakeEntityDetailCatalog.localAlbum(FakeEntityDetailCatalog.LOCAL_ALBUM_NOVEMBER_CHOPIN, localTracks),
        )

        assertLocalSourceContexts(detail.tracks)
    }

    private fun assertLocalSourceContexts(tracks: List<LocalDownloadTrack>) {
        val entries = tracks.map(LocalDownloadTrack::asPlaybackQueueEntry)

        assertEquals(tracks.size, entries.size)
        assertTrue(entries.isNotEmpty())
        entries.zip(tracks).forEach { (entry, track) ->
            assertEquals(PlaybackQueueSource.LocalLibrary, entry.source)
            assertEquals(
                PlaybackSourceContext.LocalMediaLocation((track as LocalExternalTrack).localLocation),
                entry.sourceContext,
            )
        }
    }
}
