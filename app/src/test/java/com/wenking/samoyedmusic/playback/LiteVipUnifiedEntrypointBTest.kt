package com.wenking.samoyedmusic.playback

import com.google.gson.JsonObject
import com.wenking.samoyedmusic.core.model.AudioQuality
import com.wenking.samoyedmusic.core.model.PlaybackAccess
import com.wenking.samoyedmusic.core.model.RemoteCatalogEntityKind
import com.wenking.samoyedmusic.core.model.RemoteCatalogProvider
import com.wenking.samoyedmusic.core.model.RemoteCatalogRef
import com.wenking.samoyedmusic.core.model.Song
import com.wenking.samoyedmusic.core.navigation.asAccountPlaylistPlaybackEntries
import com.wenking.samoyedmusic.core.navigation.asLitePlaylistPlaybackEntries
import com.wenking.samoyedmusic.core.remote.KugouBackend
import com.wenking.samoyedmusic.core.remote.KugouBackendProvenance
import com.wenking.samoyedmusic.core.remote.KugouNativeIdentity
import com.wenking.samoyedmusic.core.remote.KugouNativeIdentityRole
import com.wenking.samoyedmusic.core.remote.KugouRemoteBinding
import com.wenking.samoyedmusic.core.remote.RemotePlaybackSourceFailure
import com.wenking.samoyedmusic.core.remote.RemotePlaybackSourceIdentity
import com.wenking.samoyedmusic.core.remote.RemotePlaybackSourceRepository
import com.wenking.samoyedmusic.core.remote.RemotePlaybackSourceRequest
import com.wenking.samoyedmusic.core.remote.RemotePlaybackSourceResult
import com.wenking.samoyedmusic.data.remote.kugou.KugouCapability
import com.wenking.samoyedmusic.data.remote.kugou.KugouEndpointFamily
import com.wenking.samoyedmusic.data.remote.kugou.KugouOperationRouteBinding
import com.wenking.samoyedmusic.data.remote.kugou.KugouRequestProfileId
import com.wenking.samoyedmusic.data.remote.kugou.KugouRoutingPolicy
import com.wenking.samoyedmusic.data.remote.kugou.LiteAlbumAudioHashes
import com.wenking.samoyedmusic.data.remote.kugou.LiteAlbumDetail
import com.wenking.samoyedmusic.data.remote.kugou.LiteAlbumId
import com.wenking.samoyedmusic.data.remote.kugou.LiteAlbumSongMember
import com.wenking.samoyedmusic.feature.entitydetail.liteAlbumPlaybackQueue
import com.wenking.samoyedmusic.providerNativePlayerMoreActionRequest
import com.wenking.samoyedmusic.feature.songaction.SongActionId
import com.wenking.samoyedmusic.feature.songaction.playerMoreActionsFor
import com.wenking.samoyedmusic.feature.recent.ProductionRecentSongEntry
import com.wenking.samoyedmusic.feature.recent.toPlaybackQueueEntryOrNull
import com.wenking.samoyedmusic.feature.search.SearchSongResult
import com.wenking.samoyedmusic.feature.search.SearchSongResults
import com.wenking.samoyedmusic.feature.search.qualifySearchSongResults
import com.wenking.samoyedmusic.feature.search.toPlaybackQueueEntries
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.yield
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LiteVipUnifiedEntrypointBTest {
    private val hash = "0123456789abcdef0123456789abcdef"

    @Test
    fun productionNativeAlbumQueueProjectsActualQualityAndManualMenuOnlyWhenAuthorized() {
        val entry = albumEntry()
        assertNull(entry.song)
        assertTrue(entry.requiresProviderNativeRemoteResolution())
        assertEquals(KugouBackendProvenance.Known(KugouBackend.LITE), entry.remoteBinding?.provenance)

        val structural = PlaybackStructuralSnapshot(
            queueEntries = listOf(entry), currentQueueIndex = 0,
            currentOccurrenceId = entry.occurrenceId,
            resolvedPlaybackQuality = AudioQuality.SuperQuality,
            playbackMode = PlaybackMode.Sequential, phase = PlaybackPhase.Ready, error = null,
            qualitySwitchAvailable = true,
        )
        val merged = mergePlaybackControllerState(
            structural, PlaybackControllerTiming(connected = true), emptyPlaybackControllerState(),
        )
        assertEquals(AudioQuality.SuperQuality, merged.currentPlaybackQuality)
        assertTrue(merged.qualityInfo?.manualSwitchSupported == true)
        assertEquals(PlaybackQualityAvailability.Current,
            merged.qualityInfo?.capabilities?.single { it.quality == AudioQuality.SuperQuality }?.availability)
        val menu = requireNotNull(providerNativePlayerMoreActionRequest(entry, qualitySwitchAvailable =
            merged.qualityInfo?.manualSwitchSupported == true))
        assertTrue(playerMoreActionsFor(menu).any { it.id == SongActionId.Quality })

        val noQuality = mergePlaybackControllerState(
            structural.copy(qualitySwitchAvailable = false),
            PlaybackControllerTiming(), emptyPlaybackControllerState(),
        )
        assertFalse(noQuality.qualityInfo?.manualSwitchSupported == true)
        val unavailable = requireNotNull(providerNativePlayerMoreActionRequest(entry,
            qualitySwitchAvailable = noQuality.qualityInfo?.manualSwitchSupported == true))
        assertFalse(playerMoreActionsFor(unavailable).any { it.id == SongActionId.Quality })
        val unresolved = mergePlaybackControllerState(
            structural.copy(resolvedPlaybackQuality = null),
            PlaybackControllerTiming(), emptyPlaybackControllerState(),
        )
        assertEquals(AudioQuality.Unknown, unresolved.currentPlaybackQuality)
    }

    @Test
    fun mandatoryLiteEntryPointsProduceTypedRequestsForTheSameRemoteStateMachine() = runBlocking {
        val search = searchEntry("101")
        val album = albumEntry()
        val publicPlaylist = listOf(song("201")).asLitePlaylistPlaybackEntries().single()
        val favorites = listOf(song("301")).asAccountPlaylistPlaybackEntries(KugouBackend.LITE).single()
        val created = listOf(song("302")).asAccountPlaylistPlaybackEntries(KugouBackend.LITE).single()
        val saved = listOf(song("303")).asAccountPlaylistPlaybackEntries(KugouBackend.LITE).single()
        val recentBinding = liteMixBinding("401")
        val recent = requireNotNull(
            ProductionRecentSongEntry(
                key = "known-lite-recent",
                song = song("401"),
                localAssetKey = null,
                lastPlayedSequence = 9,
                canonicalSongId = song("401").id,
                remoteBinding = recentBinding,
            ).toPlaybackQueueEntryOrNull { null },
        )

        val entries = listOf(search, album, publicPlaylist, favorites, created, saved, recent)
        entries.forEach { entry ->
            assertEquals(KugouBackendProvenance.Known(KugouBackend.LITE), entry.remoteBinding?.provenance)
            val request = captureSingleRequest(entry)
            assertEquals(entry.remoteBinding, request.remoteBinding)
            assertEquals(AudioQuality.HiRes, request.requestedQuality)
        }

        assertTrue(captureSingleRequest(search).identity is RemotePlaybackSourceIdentity.CanonicalCatalog)
        assertTrue(captureSingleRequest(album).identity is RemotePlaybackSourceIdentity.KugouProviderNative)
        assertEquals(
            listOf("201", "301", "302", "303", "401"),
            listOf(publicPlaylist, favorites, created, saved, recent).map {
                (captureSingleRequest(it).identity as RemotePlaybackSourceIdentity.CanonicalCatalog).catalogRef.nativeId
            },
        )
    }

    private suspend fun captureSingleRequest(entry: PlaybackQueueEntry): RemotePlaybackSourceRequest {
        val requests = mutableListOf<RemotePlaybackSourceRequest>()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val machine = RemotePlaybackSourceStateMachine(
            scope = scope,
            repository = RemotePlaybackSourceRepository { request ->
                requests += request
                RemotePlaybackSourceResult.Failure(RemotePlaybackSourceFailure.SourceMissing)
            },
            requestedQualityProvider = { AudioQuality.HiRes },
        )
        return try {
            machine.reconcile(listOf(entry), entry.occurrenceId)
            yield()
            requests.single()
        } finally {
            machine.release()
            scope.cancel()
        }
    }

    private fun searchEntry(nativeId: String): PlaybackQueueEntry {
        val song = song(nativeId)
        val results = SearchSongResults(
            totalCount = 1,
            songs = listOf(SearchSongResult(song.id, song, null, null, song.id)),
        )
        val binding = KugouOperationRouteBinding(
            capability = KugouCapability.SEARCH_SONGS,
            requestedBackend = KugouBackend.LITE,
            actualBackend = KugouBackend.LITE,
            profileId = KugouRequestProfileId(
                KugouBackend.LITE,
                KugouEndpointFamily.MAIN,
                "lite-vip-b-entrypoint-test",
            ),
            routingPolicy = KugouRoutingPolicy.PreferenceBasedNewOperation,
        )
        return qualifySearchSongResults(results, binding).toPlaybackQueueEntries().single()
    }

    private fun albumEntry(): PlaybackQueueEntry {
        val detail = LiteAlbumDetail(
            albumId = LiteAlbumId.of(55),
            name = "Album",
            publishDate = null,
            cover = null,
            sizableCover = null,
            intro = null,
            language = null,
            heat = null,
            type = null,
            quality = null,
            authorName = null,
            exclusive = null,
            isPublish = null,
            authors = null,
            transParam = null,
        )
        val member = LiteAlbumSongMember(
            nativeAudioId = 66,
            nativeAlbumAudioId = 77,
            title = "Native album member",
            artist = "Artist",
            authors = null,
            durationMs = 180_000,
            hashes = LiteAlbumAudioHashes(hash, hash, null, null, null, null),
            bitrate = null,
            filesize = null,
            providerSort = 1,
            copyright = null,
            audioInfo = JsonObject(),
        )
        return liteAlbumPlaybackQueue(detail, listOf(member)).single()
    }

    private fun song(nativeId: String): Song = Song(
        id = RemoteCatalogRef(
            RemoteCatalogProvider.Kugou,
            RemoteCatalogEntityKind.Song,
            nativeId,
        ).canonicalId(),
        hash = hash,
        title = "Song $nativeId",
        artist = "Artist",
        album = null,
        artworkUrl = null,
        durationMs = 180_000,
        quality = AudioQuality.Standard,
        playbackAccess = PlaybackAccess.Unresolved,
    )

    private fun liteMixBinding(nativeId: String) = KugouRemoteBinding(
        provenance = KugouBackendProvenance.Known(KugouBackend.LITE),
        nativeIdentity = KugouNativeIdentity(KugouNativeIdentityRole.MIX_SONG_ID, nativeId),
    )
}
