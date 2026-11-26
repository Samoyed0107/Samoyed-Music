package com.wenking.samoyedmusic.feature.player

import com.wenking.samoyedmusic.resolvePlayerMoreRequest
import com.wenking.samoyedmusic.resolvePlayerMoreDownload
import com.wenking.samoyedmusic.enqueueSongActionNext
import com.wenking.samoyedmusic.core.model.AudioQuality
import com.wenking.samoyedmusic.core.model.FakeMusicData
import com.wenking.samoyedmusic.core.model.RemoteCatalogEntityKind
import com.wenking.samoyedmusic.core.model.RemoteCatalogProvider
import com.wenking.samoyedmusic.core.model.RemoteCatalogRef
import com.wenking.samoyedmusic.feature.cloud.Stage1CloudDemoData
import com.wenking.samoyedmusic.feature.cloud.cloudDownloadToLocalUnavailableReason
import com.wenking.samoyedmusic.feature.cloud.cloudSongActionRequest
import com.wenking.samoyedmusic.feature.localmusic.Stage1DownloadLibraryState
import com.wenking.samoyedmusic.feature.localmusic.DownloadedKugouTrack
import com.wenking.samoyedmusic.feature.localmusic.LocalArtworkStyle
import com.wenking.samoyedmusic.feature.localmusic.asPlaybackQueueEntry
import com.wenking.samoyedmusic.feature.download.DownloadLibraryProjection
import com.wenking.samoyedmusic.feature.songaction.SongActionRequest
import com.wenking.samoyedmusic.feature.songaction.SongDownloadState
import com.wenking.samoyedmusic.feature.songaction.SongAction
import com.wenking.samoyedmusic.feature.songaction.SongActionContext
import com.wenking.samoyedmusic.feature.songaction.SongActionId
import com.wenking.samoyedmusic.feature.songaction.SongActionHandlers
import com.wenking.samoyedmusic.feature.songaction.dispatchSongAction
import com.wenking.samoyedmusic.feature.songaction.remoteSongActionRequest
import com.wenking.samoyedmusic.feature.songaction.playerMoreActionsFor
import com.wenking.samoyedmusic.feature.songaction.songActionsFor
import com.wenking.samoyedmusic.playback.FakePlayerController
import com.wenking.samoyedmusic.playback.PlaybackQualityAvailability
import com.wenking.samoyedmusic.playback.PlaybackMode
import com.wenking.samoyedmusic.playback.PlaybackQueueSource
import com.wenking.samoyedmusic.playback.PlaybackSourceContext
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class PlayerMoreContractTest {
    private val song = FakeMusicData.songs.first().copy(
        id = RemoteCatalogRef(
            RemoteCatalogProvider.Kugou,
            RemoteCatalogEntityKind.Song,
            "player-more",
        ).canonicalId(),
    )

    @Test
    fun playerMoreMatchesBothDirectionsOfExactLocalUriAndPreservesConversionAuthority() {
        fun download(id: String, asset: Long) = DownloadedKugouTrack(
            id = id, song = song, artworkStyle = LocalArtworkStyle.Missing,
            downloadedQualityLabel = "Standard", format = "MP3", fileSizeLabel = null,
            downloadedTimeLabel = null,
            localLocation = "content://media/external_primary/audio/media/$asset",
            managedDownloadId = id,
        )
        val lite = download("lite-managed", 101L)
        val standard = download("standard-managed", 102L)
        val downloads = object : DownloadLibraryProjection {
            override val downloadedTracks = listOf(lite, standard)
            override fun resolve(request: SongActionRequest): SongActionRequest =
                request.copy(capabilities = request.capabilities.copy(
                    downloadState = if (request.managedDownloadId != null &&
                        downloadedTracks.any { it.managedDownloadId == request.managedDownloadId &&
                            it.localLocation == request.selectedLocalLocation }
                    ) SongDownloadState.CompletedManaged {} else SongDownloadState.Unsupported,
                ))
        }
        val player = FakePlayerController(emptyList())
        val anchor = com.wenking.samoyedmusic.feature.songaction.SongOverflowAnchor(0, 0, 1, 1)
        listOf(standard, lite).forEach { selected ->
            player.playQueueEntries(listOf(selected.asPlaybackQueueEntry()), startIndex = 0)
            val initial = requireNotNull(resolvePlayerMoreRequest(
                player.state, downloads, emptyList(), anchor,
            ))
            val final = resolvePlayerMoreDownload(initial, downloads::resolve)
            assertEquals(selected.managedDownloadId, final.managedDownloadId)
            assertEquals(selected.localLocation, final.selectedLocalLocation)
            assertEquals(selected.asPlaybackQueueEntry().sourceContext, final.playbackEntry?.sourceContext)
            assertTrue(final.capabilities.downloadState is SongDownloadState.CompletedManaged)
        }
        val ambiguous = object : DownloadLibraryProjection {
            override val downloadedTracks = listOf(lite, lite.copy(id = "duplicate", managedDownloadId = "duplicate"))
            override fun resolve(request: SongActionRequest) = downloads.resolve(request)
        }
        player.playQueueEntries(listOf(lite.asPlaybackQueueEntry()), startIndex = 0)
        val noArbitrarySelection = requireNotNull(resolvePlayerMoreRequest(
            player.state, ambiguous, emptyList(), anchor,
        ))
        assertNull(noArbitrarySelection.managedDownloadId)
        assertFalse(playerMoreActionsFor(noArbitrarySelection).any { it.id == SongActionId.DeleteDownload })
    }

    @Test
    fun playerMoreUsesExactFrozenEntriesAndNeverDuplicatesFavorite() {
        val downloads = Stage1DownloadLibraryState(emptyList())
        val request = downloads.resolve(
            remoteSongActionRequest(song = song, context = SongActionContext.RemoteCatalog),
        )

        assertEquals(
            listOf(
                SongActionId.Download,
                SongActionId.AddToPlaylist,
                SongActionId.Share,
                SongActionId.SongInfo,
                SongActionId.Quality,
            ),
            playerMoreActionsFor(request).map(SongAction::id),
        )
        assertFalse(playerMoreActionsFor(request).any { it.id == SongActionId.Favorite })
    }

    @Test
    fun managedDownloadChangesOnlyFirstEntryToDeleteDownload() {
        val downloads = Stage1DownloadLibraryState(emptyList())
        downloads.completeDownload(song)
        val request = downloads.resolve(
            remoteSongActionRequest(song, SongActionContext.RemoteCatalog),
        )

        val actions = playerMoreActionsFor(request)
        assertEquals(SongActionId.DeleteDownload, actions.first().id)
        assertEquals("删除下载", actions.first().label)
        assertFalse(actions.any { it.id == SongActionId.Download })
    }

    @Test
    fun unknownQualityNeverAdvertisesPlayerMoreDownload() {
        val unknown = song.copy(
            id = "player-more-unknown-quality",
            hash = "player-more-unknown-quality-hash",
            quality = AudioQuality.Unknown,
        )
        val downloads = Stage1DownloadLibraryState(emptyList())
        val request = downloads.resolve(
            remoteSongActionRequest(unknown, SongActionContext.RemoteCatalog),
        )

        assertFalse(request.capabilities.canDownload)
        assertFalse(playerMoreActionsFor(request).any { it.id == SongActionId.Download })
    }

    @Test
    fun cloudPlayerMoreRetainsCloudActionsWithoutGenericDownloadOrDelete() {
        val player = FakePlayerController(emptyList())
        player.playQueueEntries(
            Stage1CloudDemoData.remoteMembership.map { com.wenking.samoyedmusic.playback.cloudCanonicalTestEntry(it.song) },
            startIndex = 0,
        )
        val request = requireNotNull(
            resolvePlayerMoreRequest(
                playerState = player.state,
                downloadLibrary = Stage1DownloadLibraryState(emptyList()),
                externalLocalTracks = emptyList(),
                anchor = com.wenking.samoyedmusic.feature.songaction.SongOverflowAnchor(0, 0, 1, 1),
            ),
        )
        val actions = playerMoreActionsFor(request)

        assertEquals(SongActionContext.CloudLibrary, request.context)
        assertEquals(
            listOf(SongActionId.AddToPlaylist, SongActionId.Share, SongActionId.SongInfo, SongActionId.Quality),
            actions.map(SongAction::id),
        )
        assertFalse(actions.any { it.id == SongActionId.Download || it.id == SongActionId.DeleteDownload || it.id == SongActionId.Favorite })
        // Cloud player-more has no original-file transfer action/authority.
        // It must not expose a misleading disabled "download to local" row.
        assertFalse(actions.any { it.id == SongActionId.DownloadToLocal })
    }

    @Test
    fun identitylessCloudPlayerMorePreservesOccurrenceWithoutInventingCatalogAuthority() {
        val entry = com.wenking.samoyedmusic.playback.cloudTestEntry()
        val player = FakePlayerController(emptyList())
        player.playQueueEntries(listOf(entry), startIndex = 0)

        assertNull(player.state.currentSong)
        val current = requireNotNull(player.state.currentOccurrence)
        val request = requireNotNull(
            resolvePlayerMoreRequest(
                playerState = player.state,
                downloadLibrary = Stage1DownloadLibraryState(emptyList()),
                externalLocalTracks = emptyList(),
                anchor = com.wenking.samoyedmusic.feature.songaction.SongOverflowAnchor(0, 0, 1, 1),
            ),
        )
        val actions = playerMoreActionsFor(request)
        val originalSourceContext = entry.sourceContext as PlaybackSourceContext.PrivateMusicCloudResolution
        val resolvedSourceContext = request.playbackEntry?.sourceContext as PlaybackSourceContext.PrivateMusicCloudResolution

        assertEquals(SongActionContext.CloudLibrary, request.context)
        assertNull(request.song)
        assertEquals(entry.presentation.title, request.title)
        assertEquals(current, request.playbackEntry)
        assertEquals(PlaybackQueueSource.PrivateMusicCloud, request.playbackEntry?.source)
        assertEquals(entry.sourceContext, request.playbackEntry?.sourceContext)
        assertEquals(entry.presentation, request.playbackEntry?.presentation)
        assertEquals(originalSourceContext.membershipId, resolvedSourceContext.membershipId)
        assertEquals(originalSourceContext.sourceRef, resolvedSourceContext.sourceRef)
        assertNull(request.capabilities.favoriteSong)
        assertNull(request.capabilities.playlistSong)
        assertFalse(request.capabilities.canAddToPlaylist)
        assertFalse(request.capabilities.canShare)
        assertFalse(actions.any { it.id == SongActionId.Favorite })
        assertFalse(actions.any { it.id == SongActionId.AddToPlaylist })
        assertFalse(actions.any { it.id == SongActionId.Quality })
        assertNull(player.state.currentFavoriteWriteMetadata)
        assertFalse(player.state.qualityInfo?.manualSwitchSupported ?: true)
        assertTrue(actions.any { it.id == SongActionId.SongInfo })
    }

    @Test
    fun remoteQueueEnqueueCloudThenAdvanceUsesCloudPlayerMore() {
        val player = FakePlayerController(listOf(song))
        val cloudSong = Stage1CloudDemoData.remoteMembership.first().song
        val request = cloudSongActionRequest(cloudSong, playbackEntry = com.wenking.samoyedmusic.playback.cloudCanonicalTestEntry(cloudSong))

        dispatchSongAction(
            songActionsFor(request, false).single { it.id == SongActionId.PlayNext },
            request,
            playNextHandlers(player),
        )
        player.playNext()

        assertEquals(PlaybackQueueSource.PrivateMusicCloud, player.state.currentQueueSource)
        val moreRequest = requireNotNull(
            resolvePlayerMoreRequest(
                player.state,
                Stage1DownloadLibraryState(emptyList()),
                emptyList(),
                com.wenking.samoyedmusic.feature.songaction.SongOverflowAnchor(0, 0, 1, 1),
            ),
        )
        val actions = playerMoreActionsFor(moreRequest)
        assertEquals(SongActionContext.CloudLibrary, moreRequest.context)
        assertFalse(actions.any { it.id == SongActionId.Download })
        assertFalse(actions.any { it.id == SongActionId.DownloadToLocal })
    }

    @Test
    fun cloudQueueEnqueueRemoteThenAdvanceUsesRemotePlayerMore() {
        val cloudSong = Stage1CloudDemoData.remoteMembership.first().song
        val player = FakePlayerController(emptyList())
        player.playQueueEntries(listOf(com.wenking.samoyedmusic.playback.cloudCanonicalTestEntry(cloudSong)), 0)
        val request = remoteSongActionRequest(song, SongActionContext.RemoteCatalog)

        dispatchSongAction(
            songActionsFor(request, false).single { it.id == SongActionId.PlayNext },
            request,
            playNextHandlers(player),
        )
        player.playNext()

        assertEquals(PlaybackQueueSource.RemoteCatalog, player.state.currentQueueSource)
        val moreRequest = requireNotNull(
            resolvePlayerMoreRequest(
                player.state,
                Stage1DownloadLibraryState(emptyList()),
                emptyList(),
                com.wenking.samoyedmusic.feature.songaction.SongOverflowAnchor(0, 0, 1, 1),
            ),
        )
        val actions = playerMoreActionsFor(moreRequest)
        assertEquals(SongActionContext.RemoteCatalog, moreRequest.context)
        assertFalse(actions.any { it.id == SongActionId.DownloadToLocal })
        assertTrue(actions.any { it.id == SongActionId.Download })
    }

    @Test
    fun qualityPresentationSeparatesFactualCurrentQualityFromFourRequestChoices() {
        val player = FakePlayerController(listOf(song), initialPositionMs = 42_000L, initiallyPlaying = true)
        val before = player.state
        val quality = requireNotNull(player.state.qualityInfo)

        assertEquals(song.quality, quality.currentQuality)
        assertFalse(quality.manualSwitchSupported)
        assertEquals(
            PlaybackQualityAvailability.Current,
            quality.capabilities.single { it.quality == song.quality }.availability,
        )
        assertTrue(
            quality.capabilities.filterNot { it.quality == song.quality }
                .all { it.availability == PlaybackQualityAvailability.Unknown },
        )
        val resolved = com.wenking.samoyedmusic.playback.PlaybackQualityInfo.forResolvedPlayback(
            song = song.copy(quality = AudioQuality.HiRes),
            resolvedQuality = AudioQuality.Standard,
            manualSwitchSupported = true,
        )
        assertEquals(AudioQuality.Standard, resolved.currentQuality)
        assertTrue(resolved.manualSwitchSupported)
        assertEquals(
            listOf(
                AudioQuality.Standard,
                AudioQuality.HighQuality,
                AudioQuality.SuperQuality,
                AudioQuality.HiRes,
            ),
            playbackQualityRequestChoices(),
        )
        assertFalse(playbackQualityRequestChoices().contains(AudioQuality.Unknown))
        assertEquals(before, player.state)
        assertSame(before.currentSong, player.state.currentSong)
    }

    @Test
    fun queueDoesNotAdvertiseUnavailableDragReorder() {
        val source = File("src/main/java/com/wenking/samoyedmusic/feature/player/queue/PlaybackQueueDrawer.kt").readText()
        assertFalse(source.contains("ReorderHint"))
        assertFalse(source.contains("detectDragGestures"))
        assertTrue(source.contains("从队列移除"))
        assertTrue(source.contains("清空队列"))
        assertTrue(source.contains("currentQueueIndex"))
        assertTrue(source.contains("onPlaybackModeSelected"))
        assertTrue(source.contains("itemsIndexed(state.queueEntries, key = { _, entry -> entry.occurrenceId.value })"))
        assertFalse(source.contains("itemsIndexed(state.queue, key ="))
        assertEquals(1, source.lineSequence().count { it.contains("text = \"清空队列\"") })
        listOf("顺序播放", "列表随机", "单曲循环").forEach { label ->
            assertTrue(PlaybackMode.entries.any { it.displayLabel == label })
        }
    }

    @Test
    fun unresolvedAccessUsesNeutralDescriptionAndNeverReusesVipBadgePresentation() {
        val standard = File("src/main/java/com/wenking/samoyedmusic/feature/player/StandardPlayerScreen.kt").readText()
        val more = File("src/main/java/com/wenking/samoyedmusic/feature/player/PlayerMoreSurfaces.kt").readText()
        val unresolvedLine = more.lineSequence().single { "PlaybackAccess.Unresolved ->" in it }

        val presentation = File("src/main/java/com/wenking/samoyedmusic/feature/player/PlayerMetadataPresentation.kt").readText()
        assertTrue(standard.contains("playerMetadataPresentation(playerState)"))
        assertTrue(standard.contains("metadata.vipLabel?.let"))
        assertTrue(presentation.contains("metadataVipBadgeLabel(playback.playbackAccess)"))
        assertFalse(standard.contains("song.playbackAccess is PlaybackAccess.Unresolved"))
        assertTrue(unresolvedLine.contains("可尝试播放"))
        assertFalse(unresolvedLine.contains("VIP"))
        assertFalse(unresolvedLine.contains("不可播放"))
        assertFalse(unresolvedLine.contains("无版权"))
        assertFalse(unresolvedLine.contains("免费"))
    }

    @Test
    fun bothPlayerSurfacesCaptureTriggerLocalAnchorAndUseAdaptiveSharedSurface() {
        val standard = File("src/main/java/com/wenking/samoyedmusic/feature/player/StandardPlayerScreen.kt").readText()
        val immersive = File("src/main/java/com/wenking/samoyedmusic/feature/player/ImmersiveLyricsScreen.kt").readText()
        val sharedSurface = File("src/main/java/com/wenking/samoyedmusic/feature/songaction/SongActionSurfaces.kt").readText()

        listOf(standard, immersive).forEach { source ->
            assertTrue(source.contains("boundsInWindow()"))
            assertTrue(source.contains("SongOverflowAnchor("))
        }
        assertTrue(sharedSurface.contains("PopupProperties(focusable = true"))
        assertTrue(sharedSurface.contains("dismissOnBackPress = true"))
        assertTrue(sharedSurface.contains("dismissOnClickOutside = true"))
        assertTrue(sharedSurface.contains("windowWidthPx.toDp() < 600.dp"))
    }

    @Test
    fun standardAndImmersiveQualityBadgesConsumeSharedPlayerRuntimeQualityProjection() {
        val standard = File("src/main/java/com/wenking/samoyedmusic/feature/player/StandardPlayerScreen.kt").readText()
        val immersive = File("src/main/java/com/wenking/samoyedmusic/feature/player/ImmersiveLyricsScreen.kt").readText()

        val presentation = File("src/main/java/com/wenking/samoyedmusic/feature/player/PlayerMetadataPresentation.kt").readText()
        assertTrue(standard.contains("RuntimeResolvedQualityBadge(metadata.runtimeResolvedQuality)"))
        assertTrue(immersive.contains("metadata?.runtimeResolvedQuality"))
        assertTrue(presentation.contains("state.hasCurrentResolvedRemoteSourceAuthority"))
        listOf(standard, immersive).forEach { source ->
            assertFalse(source.contains("QualityBadge(song.quality)"))
        }
    }

    private fun playNextHandlers(player: FakePlayerController) = SongActionHandlers(
        onPlayNext = { enqueueSongActionNext(player, it) },
        onToggleFavorite = {},
        onAddToPlaylist = {},
        onDownload = {},
        onShare = {},
        onShowInformation = {},
        onConfirmationRequired = { _, confirmed -> confirmed() },
    )
}
