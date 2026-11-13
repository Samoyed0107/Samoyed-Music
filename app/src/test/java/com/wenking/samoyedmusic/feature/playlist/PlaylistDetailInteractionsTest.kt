package com.wenking.samoyedmusic.feature.playlist

import com.wenking.samoyedmusic.core.model.AudioQuality
import com.wenking.samoyedmusic.core.model.FakePlaylistCatalog
import com.wenking.samoyedmusic.core.model.PlaybackAccess
import com.wenking.samoyedmusic.core.model.PlaylistOrigin
import com.wenking.samoyedmusic.core.model.PlaylistSummary
import com.wenking.samoyedmusic.core.model.PlaylistWriteOwnership
import com.wenking.samoyedmusic.core.model.RemoteCatalogEntityKind
import com.wenking.samoyedmusic.core.model.RemoteCatalogProvider
import com.wenking.samoyedmusic.core.model.RemoteCatalogRef
import com.wenking.samoyedmusic.core.model.Song
import com.wenking.samoyedmusic.feature.download.DownloadAccess
import com.wenking.samoyedmusic.feature.download.DownloadQualityCapability
import com.wenking.samoyedmusic.feature.library.components.CollectionAccess
import com.wenking.samoyedmusic.feature.library.components.CollectionSearchState
import com.wenking.samoyedmusic.feature.library.components.CollectionSelectionActionId
import com.wenking.samoyedmusic.feature.library.components.CollectionSelectionPolicies
import com.wenking.samoyedmusic.feature.library.components.CollectionSelectionState
import com.wenking.samoyedmusic.feature.library.components.CollectionSortState
import com.wenking.samoyedmusic.feature.library.components.filterCollectionSearchItems
import com.wenking.samoyedmusic.feature.library.components.sortCollectionItems
import com.wenking.samoyedmusic.playback.FakePlayerController
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class PlaylistDetailInteractionsTest {
    private val detail = FakePlaylistDetailData.allDetails.first()

    @Test
    fun playlistSearchActivatesMatchesTitleAndArtistAndCancelsExplicitly() {
        val titleTrack = detail.tracks.first()
        val artistTrack = detail.tracks.last()
        val items = playlistSearchItems(playlistTrackRows(detail.id, detail.tracks))

        val titleState = CollectionSearchState().activate().updateQuery(titleTrack.title)
        val titleResults = filterCollectionSearchItems(items, titleState)
        assertTrue(titleResults.items.any { result -> result.item.value.song.id == titleTrack.id })
        assertTrue(titleResults.items.first { it.item.value.song.id == titleTrack.id }.hasTitleMatch)

        val artistState = titleState.updateQuery(artistTrack.artist)
        val artistResults = filterCollectionSearchItems(items, artistState)
        assertTrue(artistResults.items.any { result -> result.item.value.song.id == artistTrack.id })
        assertTrue(artistResults.items.first { it.item.value.song.id == artistTrack.id }.hasArtistMatch)
        assertEquals(CollectionSearchState(), artistState.cancel())
    }

    @Test
    fun displayedPlaylistIndexIsExactOneBasedPositionWithoutClamping() {
        assertEquals(1, playlistDisplayedIndex(0))
        assertEquals(9, playlistDisplayedIndex(8))
        assertEquals(10, playlistDisplayedIndex(9))
        assertEquals(99, playlistDisplayedIndex(98))
        assertEquals(100, playlistDisplayedIndex(99))
        assertEquals(154, playlistDisplayedIndex(153))
        assertEquals(1000, playlistDisplayedIndex(999))
    }

    @Test
    fun playlistTrackArtworkUsesRoundedSquareWhileCreatorAvatarRemainsCircular() {
        val screen = File(
            "src/main/java/com/wenking/samoyedmusic/feature/playlist/PlaylistDetailScreen.kt",
        ).readText()
        val visuals = File(
            "src/main/java/com/wenking/samoyedmusic/feature/playlist/PlaylistDetailVisuals.kt",
        ).readText()

        val trackArtwork = screen.substringAfter("PlaylistArtwork(\n                                        identity = track.id")
            .substringBefore("titleContent = {")
        assertTrue(trackArtwork.contains("cornerRadius = KcpRadii.sm"))
        assertTrue(visuals.substringAfter("private fun CreatorArtwork(").contains(".clip(CircleShape)"))
    }

    @Test
    fun playlistSortOptionsUseCanonicalOwnedMatrixAndFutureOnlyCustomSort() {
        val options = playlistSortOptions(detail.tracks)
        assertEquals(
            listOf("歌单顺序", "歌曲名", "歌手名", "自定义排序"),
            options.map { option -> option.label },
        )
        assertFalse(options.last().isSelectable)
        assertEquals("当前版本暂不支持", options.last().supportingText)

        val titleState = CollectionSortState.create(options).select("song_name", options)
        val sorted = sortCollectionItems(detail.tracks, titleState, options)
        assertEquals(
            detail.tracks.map(Song::title).sortedWith(String.CASE_INSENSITIVE_ORDER),
            sorted.map(Song::title),
        )
    }

    @Test
    fun removalPolicyUsesKnownOwnershipWithoutInventingNewSortRules() {
        val owned = FakePlaylistCatalog.personalPlaylists.first()
        val other = FakePlaylistCatalog.discoverRecommendations.first()

        assertTrue(
            playlistSelectionPolicy(owned).actions.any {
                it.id == CollectionSelectionActionId.RemoveFromPlaylist
            },
        )
        assertFalse(
            playlistSelectionPolicy(other).actions.any {
                it.id == CollectionSelectionActionId.RemoveFromPlaylist
            },
        )
        val ownedTracks = requireNotNull(FakePlaylistDetailData.detail(owned.id)).tracks
        val otherTracks = requireNotNull(FakePlaylistDetailData.detail(other.id)).tracks
        assertEquals(
            playlistSortOptions(ownedTracks).map { it.id },
            playlistSortOptions(otherTracks).map { it.id },
        )
    }

    @Test
    fun capabilityClassificationRequiresExplicitOwnershipAndUnknownDefaultsReadOnly() {
        val owned = FakePlaylistCatalog.personalPlaylists.first()
        val readOnly = FakePlaylistCatalog.discoverRecommendations.first()
        val unknown = PlaylistSummary(
            id = "unconfirmed",
            title = "未确认写权限",
            songCount = 1,
            description = null,
            origin = PlaylistOrigin.PersonalLibrary,
            writeOwnership = PlaylistWriteOwnership.Unknown,
        )

        val ownedCapabilities = playlistCollectionCapabilities(owned)
        assertEquals(CollectionAccess.OWNED_MANAGEABLE, ownedCapabilities.access)
        assertTrue(ownedCapabilities.canSearch)
        assertTrue(ownedCapabilities.canSort)
        assertTrue(ownedCapabilities.canMultiSelect)
        assertTrue(ownedCapabilities.canRemoveFromSource)
        assertFalse(ownedCapabilities.canReorderSource)

        listOf(readOnly, unknown).forEach { playlist ->
            val capabilities = playlistCollectionCapabilities(playlist)
            assertEquals(CollectionAccess.READ_ONLY, capabilities.access)
            assertFalse(capabilities.canSearch)
            assertFalse(capabilities.canSort)
            assertTrue(capabilities.canMultiSelect)
            assertFalse(capabilities.canRemoveFromSource)
            assertFalse(capabilities.canReorderSource)
        }
    }

    @Test
    fun readOnlySelectionActionsAreExactlySafeBatchActions() {
        val readOnly = FakePlaylistCatalog.discoverRecommendations.first()
        val policy = playlistSelectionPolicy(readOnly)

        assertEquals(
            listOf(
                CollectionSelectionActionId.PlayNext,
                CollectionSelectionActionId.Download,
                CollectionSelectionActionId.AddTo,
            ),
            policy.actions.map { it.id },
        )
        assertEquals(listOf("下一首播放", "下载", "添加"), policy.actions.map { it.label })
        assertTrue(policy.actions.none { it.destructive })
        assertFalse(playlistCollectionCapabilities(readOnly).canRemoveFromSource)
        assertFalse(playlistCollectionCapabilities(readOnly).canReorderSource)
    }

    @Test
    fun playlistSelectionPolicyAndSelectedCountStayPageSpecific() {
        val policy = CollectionSelectionPolicies.playlist
        assertEquals(
            listOf(
                CollectionSelectionActionId.PlayNext,
                CollectionSelectionActionId.Download,
                CollectionSelectionActionId.AddTo,
                CollectionSelectionActionId.RemoveFromPlaylist,
            ),
            policy.actions.map { action -> action.id },
        )
        val selection = CollectionSelectionState<String>().enter()
            .toggle(detail.tracks[0].id)
            .toggle(detail.tracks[1].id)
        assertEquals(2, selection.selectedCount)
        assertTrue(policy.actions.all { action -> action.isEnabled(selection.selectedCount) })
    }

    @Test
    fun downloadSurfaceTracksScopeAndOnlyOffersProviderCapabilities() {
        val canonicalTrack = detail.tracks.first().copy(
            id = RemoteCatalogRef(
                RemoteCatalogProvider.Kugou,
                RemoteCatalogEntityKind.Song,
                "playlist-download-options",
            ).canonicalId(),
            hash = "0123456789abcdef0123456789abcdef",
            quality = AudioQuality.HighQuality,
            playbackAccess = PlaybackAccess.Unresolved,
        )
        val canonicalDetail = FakePlaylistDetailData.ownedDetail(detail.playlist, listOf(canonicalTrack))
        val ids = canonicalDetail.tracks.map(Song::id)
        val advertised = mapOf(canonicalTrack.id to listOf(
            DownloadQualityCapability(AudioQuality.Standard, canonicalTrack.hash!!, DownloadAccess.Free),
            DownloadQualityCapability(AudioQuality.HighQuality, canonicalTrack.hash, DownloadAccess.VipRequired),
        ))
        val options = playlistDownloadOptions(canonicalDetail.tracks, advertised)
        assertTrue(options.isNotEmpty())
        assertFalse(options.any { it.quality == AudioQuality.Unknown })
        assertEquals(listOf(AudioQuality.Standard, AudioQuality.HighQuality), options.map { it.quality })
        assertTrue(options.all { (it.estimatedBytes ?: 0L) > 0L })
        assertFalse(options.first().requiresPrivilege)
        assertTrue(options.last().requiresPrivilege)

        val vipPlaybackDetail = FakePlaylistDetailData.ownedDetail(
            detail.playlist,
            listOf(canonicalTrack.copy(playbackAccess = PlaybackAccess.VipRequired)),
        )
        assertEquals(
            options.map(PlaylistDownloadOption::quality),
            playlistDownloadOptions(vipPlaybackDetail.tracks, advertised).map(PlaylistDownloadOption::quality),
        )

        assertEquals(null, AudioQuality.Unknown.estimatedDownloadBitrateKbps())
        assertEquals(128L, AudioQuality.Standard.estimatedDownloadBitrateKbps())
        assertEquals(320L, AudioQuality.HighQuality.estimatedDownloadBitrateKbps())
        assertEquals(900L, AudioQuality.SuperQuality.estimatedDownloadBitrateKbps())
        assertEquals(1_800L, AudioQuality.HiRes.estimatedDownloadBitrateKbps())

        val request = PlaylistDownloadRequest(PlaylistDownloadScope.WholePlaylist, ids)
        val restoringState = PlaylistInteractionState().openDownloadWhenReady(request, options, isRootReady = false)
        assertEquals(PlaylistInteractionSurface.None, restoringState.surface)
        assertEquals("正在恢复下载状态，请稍候", restoringState.feedback)

        val state = PlaylistInteractionState().openDownloadWhenReady(
            request = request,
            options = options,
            isRootReady = true,
        )
        assertEquals(PlaylistInteractionSurface.DownloadQuality, state.surface)
        assertEquals(request, state.downloadRequest)
        assertEquals(options.first().quality, state.selectedDownloadQuality)
    }

    @Test
    fun shareSurfaceExposesTemporaryPayloadCopyAndSystemShareState() {
        val payload = playlistSharePayload(detail)
        assertTrue(payload.isTemporary)
        assertTrue(payload.copyLink.contains(detail.id))
        assertTrue(payload.copyLink.contains("example.invalid"))
        assertFalse(payload.systemShareText.contains("Stage 1"))

        val opened = PlaylistInteractionState().openShare()
        assertEquals(PlaylistInteractionSurface.Share, opened.surface)
        assertFalse(opened.linkCopied)
        assertTrue(opened.markLinkCopied().linkCopied)
        assertEquals(PlaylistInteractionSurface.None, opened.dismissSurface().surface)
    }

    @Test
    fun destructivePlaylistDeleteUsesExistingInteractionSurfaceAndCancellationIsZeroDispatch() {
        var dispatches = 0
        val opened = PlaylistInteractionState().openPlaylistDeleteConfirmation()

        assertEquals(PlaylistInteractionSurface.ConfirmPlaylistDelete, opened.surface)
        val cancelled = opened.dismissSurface()
        assertEquals(PlaylistInteractionSurface.None, cancelled.surface)
        assertEquals(0, dispatches)

        val confirmed = opened.confirmPlaylistDelete { dispatches += 1 }
        assertEquals(PlaylistInteractionSurface.None, confirmed.surface)
        assertEquals(1, dispatches)
    }

    @Test
    fun explicitPlayNextActionChangesOnlyTheRootQueueAsRequested() {
        val rootQueue = detail.tracks.take(3)
        val selected = detail.tracks.drop(3).take(2)
        val controller = FakePlayerController(
            queue = rootQueue,
            initialQueueIndex = 1,
            initialPositionMs = 22_000L,
            initiallyPlaying = true,
        )
        val currentSong = controller.state.currentSong

        controller.enqueueNext(selected)

        assertEquals(rootQueue.take(2) + selected + rootQueue.drop(2), controller.state.queue)
        assertSame(currentSong, controller.state.currentSong)
        assertEquals(1, controller.state.currentQueueIndex)
        assertEquals(22_000L, controller.state.currentPositionMs)
        assertTrue(controller.state.isPlaying)
    }

    @Test
    fun playlistUiKeepsSongCountButDoesNotRenderTotalRuntime() {
        assertEquals("${detail.tracks.size}首歌曲", detail.songCountLabel)
        val source = File(
            "src/main/java/com/wenking/samoyedmusic/feature/playlist/PlaylistDetailScreen.kt",
        ).readText()
        assertFalse(source.contains("总时长"))
        assertFalse(source.contains("歌单总播放时长"))
        assertFalse(source.contains("text = detail.songCountLabel"))
    }
}
