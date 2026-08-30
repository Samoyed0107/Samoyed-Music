package com.kugouconcept.pad.feature.playlist

import com.kugouconcept.pad.core.model.AudioQuality
import com.kugouconcept.pad.core.model.FakePlaylistCatalog
import com.kugouconcept.pad.core.model.PlaylistOrigin
import com.kugouconcept.pad.core.model.PlaylistSummary
import com.kugouconcept.pad.core.model.PlaylistWriteOwnership
import com.kugouconcept.pad.core.model.Song
import com.kugouconcept.pad.feature.library.components.CollectionAccess
import com.kugouconcept.pad.feature.library.components.CollectionSearchState
import com.kugouconcept.pad.feature.library.components.CollectionSelectionActionId
import com.kugouconcept.pad.feature.library.components.CollectionSelectionPolicies
import com.kugouconcept.pad.feature.library.components.CollectionSelectionState
import com.kugouconcept.pad.feature.library.components.CollectionSortState
import com.kugouconcept.pad.feature.library.components.filterCollectionSearchItems
import com.kugouconcept.pad.feature.library.components.sortCollectionItems
import com.kugouconcept.pad.playback.FakePlayerController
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
        val items = playlistSearchItems(detail.tracks)

        val titleState = CollectionSearchState().activate().updateQuery(titleTrack.title)
        val titleResults = filterCollectionSearchItems(items, titleState)
        assertTrue(titleResults.items.any { result -> result.item.id == titleTrack.id })
        assertTrue(titleResults.items.first { it.item.id == titleTrack.id }.hasTitleMatch)

        val artistState = titleState.updateQuery(artistTrack.artist)
        val artistResults = filterCollectionSearchItems(items, artistState)
        assertTrue(artistResults.items.any { result -> result.item.id == artistTrack.id })
        assertTrue(artistResults.items.first { it.item.id == artistTrack.id }.hasArtistMatch)
        assertEquals(CollectionSearchState(), artistState.cancel())
    }

    @Test
    fun playlistSortOptionsAreDatasetAwareAndContainNoFakeCustomSort() {
        val options = playlistSortOptions(detail.tracks)
        assertEquals(
            listOf("歌单顺序", "歌曲名", "歌手名", "播放次数"),
            options.map { option -> option.label },
        )
        assertFalse(options.any { option -> option.id == "custom" || option.label == "自定义排序" })

        val titleState = CollectionSortState.create(options).select("title", options)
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
    fun downloadSurfaceTracksScopeAndOnlyOffersCommonModeledQualities() {
        val ids = detail.tracks.map(Song::id)
        val options = playlistDownloadOptions(detail, ids)
        assertTrue(options.isNotEmpty())
        options.forEach { option ->
            assertTrue(
                detail.downloadCapabilities
                    .filter { capability -> capability.trackId in ids }
                    .all { capability -> option.quality in capability.availableQualities },
            )
            assertTrue((option.estimatedBytes ?: 0L) > 0L)
        }
        AudioQuality.values()
            .filterNot { quality -> options.any { option -> option.quality == quality } }
            .forEach { unsupported ->
                assertTrue(
                    detail.downloadCapabilities.any { capability ->
                        capability.trackId in ids && unsupported !in capability.availableQualities
                    },
                )
            }

        val request = PlaylistDownloadRequest(PlaylistDownloadScope.WholePlaylist, ids)
        val state = PlaylistInteractionState().openDownload(request, options.first().quality)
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
    fun confirmedFakeRemovalPreservesPlaylistCatalogIdentityAndOriginalDetail() {
        val originalPlaylist = detail.playlist
        val originalTracks = detail.tracks
        val removedIds = originalTracks.take(2).map(Song::id)
        val displayed = removeDisplayedPlaylistTracks(originalTracks, removedIds)

        assertEquals(originalTracks.size - 2, displayed.size)
        assertTrue(displayed.none { track -> track.id in removedIds })
        assertSame(originalPlaylist, detail.playlist)
        assertEquals(originalTracks, detail.tracks)
        assertSame(originalPlaylist, FakePlaylistCatalog.playlist(detail.id))
    }

    @Test
    fun displayListRemovalDoesNotSilentlyMutateRootPlaybackQueue() {
        val controller = FakePlayerController(
            queue = detail.tracks,
            initialQueueIndex = 0,
            initiallyPlaying = true,
        )
        val rootQueue = controller.state.queue
        val currentSong = controller.state.currentSong

        val displayed = removeDisplayedPlaylistTracks(detail.tracks, listOf(currentSong!!.id))

        assertFalse(displayed.any { track -> track.id == currentSong.id })
        assertSame(rootQueue, controller.state.queue)
        assertSame(currentSong, controller.state.currentSong)
        assertTrue(controller.state.isPlaying)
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
            "src/main/java/com/kugouconcept/pad/feature/playlist/PlaylistDetailScreen.kt",
        ).readText()
        assertFalse(source.contains("总时长"))
        assertFalse(source.contains("歌单总播放时长"))
    }
}
