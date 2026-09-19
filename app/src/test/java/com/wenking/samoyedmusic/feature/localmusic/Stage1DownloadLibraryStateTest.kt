package com.wenking.samoyedmusic.feature.localmusic

import com.wenking.samoyedmusic.core.model.AudioQuality
import com.wenking.samoyedmusic.core.model.PlaybackAccess
import com.wenking.samoyedmusic.core.model.RemoteCatalogEntityKind
import com.wenking.samoyedmusic.core.model.RemoteCatalogProvider
import com.wenking.samoyedmusic.core.model.RemoteCatalogRef
import com.wenking.samoyedmusic.core.model.Song
import com.wenking.samoyedmusic.core.navigation.AppDestination
import com.wenking.samoyedmusic.feature.entitydetail.FakeEntityDetailCatalog
import com.wenking.samoyedmusic.feature.player.FakeFavoriteUiState
import com.wenking.samoyedmusic.feature.songaction.SongAction
import com.wenking.samoyedmusic.feature.songaction.SongActionContext
import com.wenking.samoyedmusic.feature.songaction.SongActionHandlers
import com.wenking.samoyedmusic.feature.songaction.SongActionId
import com.wenking.samoyedmusic.feature.songaction.dispatchSongAction
import com.wenking.samoyedmusic.feature.songaction.isDownloadStructurallyRequestable
import com.wenking.samoyedmusic.feature.songaction.remoteSongActionRequest
import com.wenking.samoyedmusic.feature.songaction.songActionsFor
import com.wenking.samoyedmusic.playback.FakePlayerController
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class Stage1DownloadLibraryStateTest {
    @Test
    fun initialDownloadTabEntriesComeFromTheRootOwner() {
        val state = defaultStage1DownloadLibraryState()

        assertEquals(
            FakeLocalDownloadData.downloadedTracks.map { it.song.id },
            state.downloadedTracks.map { it.song.id },
        )
        assertEquals(state.managedSongIds, state.downloadedTracks.mapTo(linkedSetOf()) { it.song.id })
        assertEquals(FakeLocalDownloadData.downloadedVideos, state.downloadedVideos)
    }

    @Test
    fun downloadedVideoMembershipIsExplicitAndIndependentFromSongMvAvailability() {
        val mvBackedTrack = FakeLocalDownloadData.downloadedTracks.first { track ->
            FakeEntityDetailCatalog.videoForSong(track.song.id) != null
        }
        val songOnlyState = Stage1DownloadLibraryState(initialDownloads = listOf(mvBackedTrack))

        assertTrue(songOnlyState.downloadedVideos.isEmpty())

        val explicitVideo = FakeLocalDownloadData.downloadedVideos.single()
        val state = Stage1DownloadLibraryState(
            initialDownloads = listOf(mvBackedTrack),
            initialVideos = listOf(explicitVideo, explicitVideo),
        )
        assertEquals(listOf(explicitVideo.id), state.downloadedVideos.map { it.id })
        assertFalse(FakeEntityDetailCatalog.videoForSong(mvBackedTrack.song.id)?.id == explicitVideo.id)

        state.removeSongs(listOf(mvBackedTrack.song.id))
        assertEquals(listOf(explicitVideo.id), state.downloadedVideos.map { it.id })
    }

    @Test
    fun downloadAndDeleteLiveSyncAcrossCanonicalContexts() {
        val state = Stage1DownloadLibraryState(emptyList())
        val song = song("cross-page")
        val searchRequest = state.resolve(
            remoteSongActionRequest(song, SongActionContext.Search),
        )

        val download = songActionsFor(searchRequest, false).single { it.id == SongActionId.Download }
        dispatchSongAction(download, searchRequest, handlers(state))

        assertEquals(listOf(song.id), state.downloadedTracks.map { it.song.id })
        val recentRequest = state.resolve(
            remoteSongActionRequest(song, SongActionContext.Recent),
        )
        val delete = songActionsFor(recentRequest, false).single { it.id == SongActionId.DeleteDownload }
        dispatchSongAction(delete, recentRequest, handlers(state))

        assertTrue(state.downloadedTracks.isEmpty())
        val searchAfterDelete = state.resolve(
            remoteSongActionRequest(song, SongActionContext.Search),
        )
        assertTrue(songActionsFor(searchAfterDelete, false).any { it.id == SongActionId.Download })
    }

    @Test
    fun duplicateCompletionDoesNotDuplicateDownloadRows() {
        val state = Stage1DownloadLibraryState(emptyList())
        val song = song("duplicate")

        state.completeDownload(song)
        state.completeDownload(song)
        state.completeDownloads(listOf(song, song))

        assertEquals(1, state.downloadedTracks.size)
        assertEquals(song.id, state.downloadedTracks.single().song.id)
    }

    @Test
    fun localExternalTrackNeverReceivesGenericDownloadAction() {
        val state = defaultStage1DownloadLibraryState()
        val track = FakeLocalDownloadData.localTracks.first { it.kugouSongMapping == null }
        val request = state.resolve(
            localTrackSongActionRequest(track, SongActionContext.LocalLibrary),
        )

        assertFalse(songActionsFor(request, false).any { it.id == SongActionId.Download })
        assertFalse(songActionsFor(request, false).any { it.id == SongActionId.DeleteDownload })
    }

    @Test
    fun downloadMembershipMutationDoesNotTouchPlayback() {
        val song = song("playback-safe")
        val next = song("next")
        val player = FakePlayerController(
            queue = listOf(song, next),
            initialQueueIndex = 0,
            initialPositionMs = 72_000L,
            initiallyPlaying = true,
        )
        val before = player.state
        val state = Stage1DownloadLibraryState(emptyList())

        state.completeDownload(song)
        state.removeSongs(listOf(song.id))

        assertEquals(before, player.state)
    }

    @Test
    fun selectionPlanEnablesForEligibleMissingSongsAndSkipsCompletedUnavailableAndDuplicates() {
        val completed = song("completed")
        val missing = song("missing")
        val unavailable = song("unavailable").copy(playbackAccess = PlaybackAccess.Unavailable("not licensed"))
        val unmapped = song("unmapped").copy(hash = null)
        val selected = listOf(completed, missing, missing, unavailable, unmapped)
        val state = Stage1DownloadLibraryState(emptyList())
        state.completeDownload(completed)
        val player = FakePlayerController(listOf(completed, missing), initiallyPlaying = true)
        val playbackBefore = player.state

        val plan = state.planDownloads(selected)

        assertTrue(plan.isEnabled)
        assertEquals(4, plan.selectedCount)
        assertEquals(1, plan.alreadyDownloadedCount)
        assertEquals(2, plan.eligibleMissingCount)
        assertEquals(1, plan.unavailableCount)
        assertEquals(listOf(missing.id, unavailable.id), plan.eligibleMissingSongs.map(Song::id))
        assertEquals(setOf(completed.id), state.managedSongIds)
        assertEquals(2, state.confirmDownloads(plan))
        assertEquals(setOf(completed.id, missing.id, unavailable.id), state.managedSongIds)
        assertEquals(0, state.confirmDownloads(state.planDownloads(selected)))
        assertEquals(selected, listOf(completed, missing, missing, unavailable, unmapped))
        assertEquals(playbackBefore, player.state)
    }

    @Test
    fun playbackAccessDoesNotAffectStructuralDownloadCapability() {
        val free = song("free")
        val unresolved = free.copy(playbackAccess = PlaybackAccess.Unresolved)

        assertTrue(isDownloadStructurallyRequestable(free))
        assertTrue(isDownloadStructurallyRequestable(unresolved))
    }

    @Test
    fun providerRequestableQualityIsRequiredForStage1DownloadCapability() {
        AudioQuality.providerRequestable.forEach { quality ->
            assertTrue(isDownloadStructurallyRequestable(song("known-${quality.name}").copy(quality = quality)))
        }

        assertFalse(isDownloadStructurallyRequestable(song("unknown").copy(quality = AudioQuality.Unknown)))
    }

    @Test
    fun unknownQualityIsUnavailableThroughOrdinarySongActions() {
        val unknown = song("unknown-action").copy(quality = AudioQuality.Unknown)
        val state = Stage1DownloadLibraryState(emptyList())
        val request = state.resolve(
            remoteSongActionRequest(unknown, SongActionContext.Search),
        )

        assertFalse(request.capabilities.canDownload)
        assertEquals(
            com.wenking.samoyedmusic.feature.songaction.SongDownloadState.Unsupported,
            request.capabilities.downloadState,
        )
        assertFalse(songActionsFor(request, false).any { it.id == SongActionId.Download })
    }

    @Test
    fun directUnknownCompletionCannotCreateManagedRecordOrFabricateFormat() {
        val state = Stage1DownloadLibraryState(emptyList())
        val unknown = song("unknown-direct").copy(quality = AudioQuality.Unknown)

        assertNull(state.completeDownload(unknown))
        assertTrue(state.downloadedTracks.isEmpty())
        assertFalse(state.downloadedTracks.any { it.song.quality == AudioQuality.Unknown })
        assertFalse(state.downloadedTracks.any { it.format == "MP3" || it.format == "FLAC" })
    }

    @Test
    fun knownTierFormatsAreExactAndUnknownQualityOverrideIsRejected() {
        val state = Stage1DownloadLibraryState(emptyList())
        val expectedFormats = mapOf(
            AudioQuality.Standard to "MP3",
            AudioQuality.HighQuality to "MP3",
            AudioQuality.SuperQuality to "FLAC",
            AudioQuality.HiRes to "FLAC",
        )

        expectedFormats.forEach { (quality, expectedFormat) ->
            val downloaded = requireNotNull(
                state.completeDownload(song("format-${quality.name}").copy(quality = quality)),
            )
            assertEquals(expectedFormat, downloaded.format)
        }
        val unknownOverride = song("unknown-override")
        assertNull(state.completeDownload(unknownOverride, AudioQuality.Unknown))
        assertFalse(state.isDownloaded(unknownOverride.id))
    }

    @Test
    fun batchCompletionKeepsKnownSongAndRejectsUnknownSong() {
        val state = Stage1DownloadLibraryState(emptyList())
        val known = song("batch-known").copy(quality = AudioQuality.Standard)
        val unknown = song("batch-unknown").copy(quality = AudioQuality.Unknown)

        assertEquals(1, state.completeDownloads(listOf(known, unknown)))
        assertEquals(listOf(known.id), state.downloadedTracks.map { it.song.id })
        assertFalse(state.downloadedTracks.any { it.song.quality == AudioQuality.Unknown })
    }

    @Test
    fun planningAndDismissDoNotWriteAndAllDownloadedConfirmationCannotDuplicate() {
        val first = song("first")
        val second = song("second")
        val state = Stage1DownloadLibraryState(emptyList())

        val pending = state.planDownloads(listOf(first, first, second))
        assertEquals(2, pending.selectedCount)
        assertTrue(state.managedSongIds.isEmpty())

        // Dismiss/cancel is represented by dropping the immutable plan without confirming it.
        assertTrue(state.managedSongIds.isEmpty())
        assertEquals(2, state.confirmDownloads(pending))
        val allDownloaded = state.planDownloads(listOf(first, second, second))
        assertTrue(allDownloaded.isAllDownloaded)
        assertEquals(2, allDownloaded.alreadyDownloadedCount)
        assertEquals(0, allDownloaded.eligibleMissingCount)
        assertEquals(0, state.confirmDownloads(allDownloaded))
        assertEquals(setOf(first.id, second.id), state.managedSongIds)
    }

    @Test
    fun liveDownloadArtistAndAlbumGroupsResolveFromCurrentRootState() {
        val state = Stage1DownloadLibraryState(emptyList())
        val song = song("new-group").copy(artist = "New Artist", album = "New Album")
        state.completeDownload(song)

        val artist = groupDownloadedArtists(state.downloadedTracks).single()
        val artistRoute = AppDestination.DownloadArtistSongs.routeFor(artist.id)
        val artistArgument = requireNotNull(AppDestination.DownloadArtistSongs.artistIdFromRoute(artistRoute))
        val artistDetail = requireNotNull(FakeEntityDetailCatalog.downloadArtist(artistArgument, state.downloadedTracks))
        assertEquals(listOf(song.id), artistDetail.tracks.map { it.asPlaybackSong().id })

        val album = groupDownloadedAlbums(state.downloadedTracks).single()
        val albumRoute = AppDestination.DownloadAlbumSongs.routeFor(album.id)
        val albumArgument = requireNotNull(AppDestination.DownloadAlbumSongs.albumIdFromRoute(albumRoute))
        val albumDetail = requireNotNull(FakeEntityDetailCatalog.downloadAlbum(albumArgument, state.downloadedTracks))
        assertEquals(listOf(song.id), albumDetail.tracks.map { it.asPlaybackSong().id })

        state.removeSongs(listOf(song.id))
        assertTrue(groupDownloadedArtists(state.downloadedTracks).isEmpty())
        assertTrue(groupDownloadedAlbums(state.downloadedTracks).isEmpty())
    }

    private fun handlers(state: Stage1DownloadLibraryState) = SongActionHandlers(
        onPlayNext = {},
        onToggleFavorite = FakeFavoriteUiState()::toggle,
        onAddToPlaylist = {},
        onDownload = { state.completeDownload(it) },
        onShare = {},
        onShowInformation = {},
        onConfirmationRequired = { _: SongAction, confirmed: () -> Unit -> confirmed() },
    )

    private fun song(id: String) = Song(
        id = RemoteCatalogRef(RemoteCatalogProvider.Kugou, RemoteCatalogEntityKind.Song, id).canonicalId(),
        hash = "hash-$id",
        title = "Song $id",
        artist = "Artist",
        album = "Album",
        artworkUrl = null,
        durationMs = 180_000L,
        quality = AudioQuality.HighQuality,
        playbackAccess = PlaybackAccess.Free,
    )
}
