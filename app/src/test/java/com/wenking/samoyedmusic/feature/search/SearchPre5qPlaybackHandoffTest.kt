package com.wenking.samoyedmusic.feature.search

import com.wenking.samoyedmusic.core.model.AudioQuality
import com.wenking.samoyedmusic.core.model.PlaybackAccess
import com.wenking.samoyedmusic.core.model.RemoteCatalogEntityKind
import com.wenking.samoyedmusic.core.model.RemoteCatalogProvider
import com.wenking.samoyedmusic.core.model.RemoteCatalogRef
import com.wenking.samoyedmusic.core.model.Song
import com.wenking.samoyedmusic.core.remote.KugouBackend
import com.wenking.samoyedmusic.core.remote.KugouBackendProvenance
import com.wenking.samoyedmusic.data.remote.kugou.KugouCapability
import com.wenking.samoyedmusic.data.remote.kugou.KugouEndpointFamily
import com.wenking.samoyedmusic.data.remote.kugou.KugouOperationRouteBinding
import com.wenking.samoyedmusic.data.remote.kugou.KugouRequestProfileId
import com.wenking.samoyedmusic.data.remote.kugou.KugouRoutingPolicy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test

class SearchPre5qPlaybackHandoffTest {
    @Test
    fun standardRoutedSearchResultsBecomeQualifiedQueueEntriesWithoutRewritingSongIdentity() {
        val routed = qualifySearchSongResults(results(), binding(KugouBackend.STANDARD))
        val entries = routed.toPlaybackQueueEntries()

        assertEquals(1, entries.size)
        assertEquals(routed.songs.single().result.song.id, entries.single().song!!.id)
        assertEquals(routed.songs.single().remoteBinding, entries.single().remoteBinding)
        assertEquals(KugouBackendProvenance.Known(KugouBackend.STANDARD), entries.single().remoteBinding!!.provenance)
    }

    @Test
    fun liteQueuePreservesBackendIdentityAndAllowsAudioActionsOnly() {
        val routed = qualifySearchSongResults(results(), binding(KugouBackend.LITE))
        val entries = routed.toPlaybackQueueEntries()
        val standardEntry = qualifySearchSongResults(
            results(),
            binding(KugouBackend.STANDARD),
        ).toPlaybackQueueEntries().single()
        var callbacks = 0
        val result = dispatchSearchProviderAction(
            routed.routeBinding,
            SearchProviderAction.ROW_PLAYBACK,
        ) {
            callbacks += entries.size
        }

        assertEquals(1, callbacks)
        assertEquals(KugouBackendProvenance.Known(KugouBackend.LITE), entries.single().remoteBinding!!.provenance)
        assertEquals(false, selectsCurrentQualifiedPlayback(standardEntry, entries.single()))
        assertEquals(true, searchAudioPlaybackActionsEnabled(routed.routeBinding))
        assertEquals(false, searchProviderActionsEnabled(routed.routeBinding))
        assertEquals(SearchProviderActionDispatch.Executed, result)
        assertEquals(SearchProviderActionDispatch.Executed, dispatchSearchProviderAction(routed.routeBinding, SearchProviderAction.PLAY_ALL) { callbacks++ })
        assertEquals(2, callbacks)
        // Lite song actions now open the capability-bounded sheet; provider write actions remain disabled.
        assertEquals(SearchProviderActionDispatch.Executed,
            dispatchSearchProviderAction(routed.routeBinding, SearchProviderAction.SONG_ACTION) { callbacks++ })
        assertEquals(3, callbacks)
        assertNotEquals(
            standardEntry.remoteBinding,
            entries.single().remoteBinding,
        )
    }

    private fun binding(backend: KugouBackend) = KugouOperationRouteBinding(
        capability = KugouCapability.SEARCH_SONGS,
        requestedBackend = backend,
        actualBackend = backend,
        profileId = KugouRequestProfileId(
            backend,
            KugouEndpointFamily.MAIN,
            if (backend == KugouBackend.STANDARD) "standard-search-r1" else "synthetic-lite-search-test",
        ),
        routingPolicy = KugouRoutingPolicy.PreferenceBasedNewOperation,
    )

    private fun results(): SearchSongResults {
        val ref = RemoteCatalogRef(RemoteCatalogProvider.Kugou, RemoteCatalogEntityKind.Song, "pre5q")
        val song = Song(
            id = ref.canonicalId(),
            hash = "PRE5Q-HASH",
            title = "PRE5Q",
            artist = "Samoyed",
            album = null,
            artworkUrl = null,
            durationMs = 120_000L,
            quality = AudioQuality.Standard,
            playbackAccess = PlaybackAccess.Unresolved,
        )
        return SearchSongResults(
            totalCount = 1,
            songs = listOf(SearchSongResult(song.id, song, null, null, song.id)),
        )
    }
}
