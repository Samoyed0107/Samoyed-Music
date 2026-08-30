package com.kugouconcept.pad.feature.localmusic

import com.kugouconcept.pad.feature.library.components.CollectionSearchState
import com.kugouconcept.pad.feature.library.components.CollectionSelectionActionId
import com.kugouconcept.pad.feature.library.components.CollectionSelectionPolicies
import com.kugouconcept.pad.feature.library.components.CollectionSelectionState
import com.kugouconcept.pad.feature.library.components.CollectionSortState
import com.kugouconcept.pad.feature.songaction.SongActionContext
import com.kugouconcept.pad.feature.songaction.SongActionId
import com.kugouconcept.pad.feature.songaction.SongActionRequest
import com.kugouconcept.pad.feature.songaction.songActionsFor
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LocalDownloadInteractionTest {
    @Test
    fun localAndDownloadSongs_shareSearchAndSortWithoutCollapsingSourceTypes() {
        val titleSearch = CollectionSearchState().activate().updateQuery("枫")
        val localOptions = localTrackSortOptions(LocalDownloadSection.Local)
        val downloadOptions = localTrackSortOptions(LocalDownloadSection.Downloaded)
        val localDefaultSort = CollectionSortState.create(localOptions)
        val downloadDefaultSort = CollectionSortState.create(downloadOptions)
        val local = localTrackCollectionResult(
            FakeLocalDownloadData.localTracks,
            titleSearch,
            localDefaultSort,
            localOptions,
        )

        assertEquals(listOf("local-external-001"), local.tracks.map { it.id })
        assertTrue(local.tracks.single() is LocalExternalTrack)
        assertTrue(local.titleMatches.getValue("local-external-001").isNotEmpty())

        val artistSearch = CollectionSearchState().activate().updateQuery("周末信号")
        val downloads = localTrackCollectionResult(
            FakeLocalDownloadData.downloadedTracks,
            artistSearch,
            downloadDefaultSort,
            downloadOptions,
        )
        assertEquals(listOf("downloaded-kugou-002"), downloads.tracks.map { it.id })
        assertTrue(downloads.tracks.single() is DownloadedKugouTrack)
        assertTrue(downloads.artistMatches.getValue("downloaded-kugou-002").isNotEmpty())

        val byTitle = localDefaultSort.select("title", localOptions)
        val sorted = localTrackCollectionResult(
            FakeLocalDownloadData.localTracks,
            CollectionSearchState(),
            byTitle,
            localOptions,
        )
        assertEquals(
            sorted.tracks.map { it.title }.sortedWith(String.CASE_INSENSITIVE_ORDER),
            sorted.tracks.map { it.title },
        )
        assertEquals(listOf("source_time", "title", "artist", "play_count"), localOptions.map { it.id })
        assertEquals(listOf("添加时间", "歌曲名", "歌手名", "播放次数"), localOptions.map { it.label })
        assertEquals(listOf("下载时间", "歌曲名", "歌手名", "播放次数"), downloadOptions.map { it.label })
        assertFalse((localOptions + downloadOptions).any { it.id == "custom" || it.label == "自定义" })
    }

    @Test
    fun localAndDownloadSongs_useIndependentDeterministicSelectionPolicies() {
        val localIds = FakeLocalDownloadData.localTracks.map { it.id }
        val downloadIds = FakeLocalDownloadData.downloadedTracks.map { it.id }
        val localSelection = CollectionSelectionState<String>().enter().selectAll(localIds)
        val downloadSelection = CollectionSelectionState<String>().enter().toggle(downloadIds.first())

        assertEquals(localIds.size, localSelection.selectedCount)
        assertTrue(localSelection.isAllSelected(localIds))
        assertEquals(1, downloadSelection.selectedCount)
        assertEquals(CollectionSelectionActionId.RemoveLocal, CollectionSelectionPolicies.local.actions.last().id)
        assertEquals(CollectionSelectionActionId.DeleteDownload, CollectionSelectionPolicies.download.actions.last().id)
        assertTrue(CollectionSelectionPolicies.local.actions.map { it.id } != CollectionSelectionPolicies.download.actions.map { it.id })
    }

    @Test
    fun artistAndAlbumCollections_areDeterministicBrowseOnlyGroups() {
        val duplicated = FakeLocalDownloadData.localTracks + FakeLocalDownloadData.localTracks.first().copy(
            id = "local-external-copy",
        )
        val artists = groupLocalArtists(duplicated)
        val albums = groupLocalAlbums(duplicated)

        assertEquals(2, artists.single { it.artist == "周杰伦" }.songCount)
        assertEquals(2, albums.single { it.album == "十一月的萧邦" }.songCount)
        assertEquals(artists, groupLocalArtists(duplicated))
        assertEquals(albums, groupLocalAlbums(duplicated))
        listOf(localArtistsBrowsePolicy, localAlbumsBrowsePolicy).forEach { policy ->
            assertFalse(policy.search)
            assertFalse(policy.sort)
            assertFalse(policy.manage)
            assertFalse(policy.multiSelect)
        }
    }

    @Test
    fun scanLifecycle_isExplicitAndDeterministic() {
        val lastScanned = LocalScanState(scannedTrackCount = 4)
        val scanning = lastScanned.start()
        val completed = scanning.complete()

        assertEquals(LocalScanPhase.LastScanned, lastScanned.phase)
        assertEquals(LocalScanPhase.Scanning, scanning.phase)
        assertTrue(scanning.isScanning)
        assertEquals(LocalScanPhase.Completed, completed.phase)
        assertEquals(6, completed.scannedTrackCount)
        assertEquals("刚刚", completed.lastUpdatedLabel)
    }

    @Test
    fun restoreLifecycle_onlyCompletesWithExplicitSelection() {
        val initial = LocalRestoreState()
        val picking = initial.open(listOf("a", "b", "a"))
        val unchanged = picking.complete()
        val completed = picking.toggle("b").complete()

        assertEquals(LocalRestorePhase.Picking, picking.phase)
        assertEquals(listOf("a", "b"), picking.availableTrackIds)
        assertEquals(picking, unchanged)
        assertEquals(LocalRestorePhase.Completed, completed.phase)
        assertEquals(listOf("b"), completed.selectedTrackIds)
        assertEquals(listOf("a"), completed.availableTrackIds)
        assertEquals(LocalRestoreState(), completed.close())
    }

    @Test
    fun rowMore_isSourceSpecificAndNeverOffersUpgradeQualityOrLocalDownload() {
        val unmappedLocal = FakeLocalDownloadData.localTracks.first { it.kugouSongMapping == null }
        val mappedLocal = FakeLocalDownloadData.localTracks.first { it.kugouSongMapping != null }
        val downloaded = FakeLocalDownloadData.downloadedTracks.first()

        val unmappedIds = songActionsFor(
            localTrackSongActionRequest(
                unmappedLocal,
                SongActionContext.LocalLibrary,
                onRemoveLocalConfirmed = {},
            ),
            isFavorite = false,
        ).map { it.id }
        val mappedIds = songActionsFor(
            localTrackSongActionRequest(
                mappedLocal,
                SongActionContext.LocalLibrary,
                onRemoveLocalConfirmed = {},
            ),
            isFavorite = false,
        ).map { it.id }
        val downloadedActions = songActionsFor(
            localTrackSongActionRequest(
                downloaded,
                SongActionContext.DownloadCollection,
                onDeleteDownloadConfirmed = {},
            ),
            isFavorite = false,
        )
        val downloadedIds = downloadedActions.map { it.id }

        assertEquals(
            listOf(
                SongActionId.PlayNext,
                SongActionId.Share,
                SongActionId.SongInfo,
                SongActionId.RemoveLocal,
            ),
            unmappedIds,
        )
        assertTrue(SongActionId.Favorite !in unmappedIds)
        assertTrue(SongActionId.AddToPlaylist !in unmappedIds)
        assertTrue(SongActionId.Download !in unmappedIds)
        assertTrue(SongActionId.Favorite in mappedIds)
        assertTrue(SongActionId.AddToPlaylist in mappedIds)
        assertTrue(SongActionId.DeleteDownload !in mappedIds)
        assertTrue(SongActionId.DeleteDownload in downloadedIds)
        assertTrue(SongActionId.RemoveLocal !in downloadedIds)
        assertTrue(downloadedActions.none { "升级音质" in it.label })
    }

    @Test
    fun localRowOverflow_dispatchesOneCanonicalSongActionRequest() {
        val track = FakeLocalDownloadData.localTracks.first()
        val requests = mutableListOf<SongActionRequest>()

        requestLocalTrackSongActions(
            track = track,
            context = SongActionContext.LocalLibrary,
            onSongActionRequest = requests::add,
        )

        assertEquals(1, requests.size)
        assertEquals(track.asPlaybackSong(), requests.single().song)
        assertEquals(SongActionContext.LocalLibrary, requests.single().context)
    }

    @Test
    fun confirmationCopy_isProductFacingAndKeepsFilesOnDeviceForLocalRemoval() {
        val localRequest = localConfirmationRequest(
            LocalConfirmationKind.RemoveLocal,
            listOf(FakeLocalDownloadData.localTracks.first()),
        )
        val downloadRequest = localConfirmationRequest(
            LocalConfirmationKind.DeleteDownload,
            FakeLocalDownloadData.downloadedTracks.take(2),
        )

        requireNotNull(localRequest)
        requireNotNull(downloadRequest)
        assertFalse(localRequest.mutatesPhysicalFiles)
        assertFalse(downloadRequest.mutatesPhysicalFiles)
        assertEquals("从本地音乐移除", localRequest.title)
        assertEquals("确定从本地音乐移除“${localRequest.targetLabel}”吗？歌曲文件将保留在设备中。", localRequest.message)
        assertEquals("删除下载", downloadRequest.title)
        assertEquals("确定删除“${downloadRequest.targetLabel}”的下载吗？", downloadRequest.message)
        assertEquals(2, downloadRequest.trackIds.size)
    }
}
