package com.wenking.samoyedmusic.feature.localmusic

import com.wenking.samoyedmusic.playback.FakePlayerController
import com.wenking.samoyedmusic.feature.library.components.CollectionSearchState
import com.wenking.samoyedmusic.feature.library.components.CollectionSelectionActionId
import com.wenking.samoyedmusic.feature.library.components.CollectionSelectionPolicies
import com.wenking.samoyedmusic.feature.library.components.CollectionSelectionState
import com.wenking.samoyedmusic.feature.library.components.CollectionSortState
import com.wenking.samoyedmusic.feature.songaction.SongActionContext
import com.wenking.samoyedmusic.feature.songaction.SongActionId
import com.wenking.samoyedmusic.feature.songaction.SongActionRequest
import com.wenking.samoyedmusic.feature.songaction.songActionsFor
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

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

        val byTitle = localDefaultSort.select("song_name", localOptions)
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
        assertEquals(listOf("source_order", "song_name", "artist_name", "custom"), localOptions.map { it.id })
        assertEquals(listOf("添加时间", "歌曲名", "歌手名", "自定义排序"), localOptions.map { it.label })
        assertEquals(listOf("下载时间", "歌曲名", "歌手名", "自定义排序"), downloadOptions.map { it.label })
        assertTrue((localOptions + downloadOptions).filter { it.id == "custom" }.all { !it.isSelectable })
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
    fun localAndDownloadedUseSectionSpecificCategoriesWithDeterministicNormalization() {
        assertEquals(
            listOf(LocalMediaCategory.Songs, LocalMediaCategory.Artists, LocalMediaCategory.Albums),
            localMediaCategories(LocalDownloadSection.Local),
        )
        assertEquals(
            listOf(LocalMediaCategory.Songs, LocalMediaCategory.Videos),
            localMediaCategories(LocalDownloadSection.Downloaded),
        )
        assertEquals(
            LocalMediaCategory.Songs,
            normalizeLocalMediaCategory(LocalDownloadSection.Downloaded, LocalMediaCategory.Artists),
        )
        assertEquals(
            LocalMediaCategory.Songs,
            normalizeLocalMediaCategory(LocalDownloadSection.Local, LocalMediaCategory.Videos),
        )
        assertEquals(
            LocalMediaCategory.Songs,
            normalizeLocalMediaCategory(LocalDownloadSection.Downloaded, LocalMediaCategory.Songs),
        )
        assertEquals("视频", LocalMediaCategory.Videos.label)
    }

    @Test
    fun downloadVideoSurfaceUsesExplicitRootMembershipAndCanonicalVideoRouting() {
        val screen = File("src/main/java/com/wenking/samoyedmusic/feature/localmusic/LocalDownloadScreen.kt").readText()
        val navigation = File("src/main/java/com/wenking/samoyedmusic/core/navigation/KcpNavHost.kt").readText()

        assertFalse(screen.contains("LocalMediaCategory.entries"))
        assertFalse(screen.contains("groupDownloadedArtists(downloadLibrary.downloadedTracks)"))
        assertFalse(screen.contains("groupDownloadedAlbums(downloadLibrary.downloadedTracks)"))
        assertFalse(screen.contains("onDownloadArtistSongs"))
        assertFalse(screen.contains("onDownloadAlbumSongs"))
        assertFalse(screen.contains("videos = downloadLibrary.downloadedVideos"))
        assertTrue(screen.contains("state = downloadedVideoLibraryState"))
        assertTrue(screen.contains("items(state.rows.chunked(columns)"))
        assertTrue(screen.contains("onVideoClick(video.operationId)"))
        assertTrue(screen.contains("presentation.isPlayable"))
        assertTrue(navigation.contains("onVideoClick = { navController.navigate(AppDestination.VideoPlayback.routeFor(it)) }"))
        assertTrue(navigation.contains("downloadedVideoLibraryState = downloadedVideoLibraryState"))
        assertTrue(navigation.contains("AppDestination.DownloadedVideoGraph.routeFor(operationId.value)"))
    }

    @Test
    fun downloadedAudioRemainsPartOfTheDerivedLocalAudioProjection() {
        val downloads = defaultStage1DownloadLibraryState()
        val local = derivedLocalTracks(FakeLocalDownloadData.localTracks, downloads.downloadedTracks)

        assertTrue(downloads.downloadedTracks.all { it in local })
        assertEquals(
            FakeLocalDownloadData.localTracks.size + downloads.downloadedTracks.size,
            local.size,
        )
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
        val indexById = localTrackIndexById(duplicated)
        duplicated.forEachIndexed { index, track -> assertEquals(index, indexById[track.id]) }
        listOf(localArtistsBrowsePolicy, localAlbumsBrowsePolicy).forEach { policy ->
            assertFalse(policy.search)
            assertFalse(policy.sort)
            assertFalse(policy.manage)
            assertFalse(policy.multiSelect)
        }
    }

    @Test
    fun scanLifecycle_isExplicitAndDeterministic() {
        val lastScanned = LocalScanState.LastScanned(discoveredSongCount = 4)
        val scanning = lastScanned.start()
        val completed = scanning.complete() as LocalScanState.Completed
        val rescanning = completed.start()
        val rescanned = rescanning.complete()

        assertEquals(LocalScanState.Scanning, scanning)
        assertEquals(scanning, scanning.start())
        assertEquals(6, completed.discoveredSongCount)
        assertEquals("刚刚", completed.lastUpdatedLabel)
        assertEquals(LocalScanState.Scanning, rescanning)
        assertEquals(completed, rescanned)
        assertEquals(lastScanned, lastScanned.complete())
        assertEquals(LocalPageActionId.ScanSongs, LocalPageActionPolicy.actions.single().id)
    }

    @Test
    fun scanPolicy_isFakeLocalSourceOnlyAndDoesNotMutatePlayback() {
        val controller = FakePlayerController(
            queue = FakeLocalDownloadData.localTracks.map(LocalDownloadTrack::asPlaybackSong),
            initialQueueIndex = 1,
            initialPositionMs = 12_000L,
            initiallyPlaying = true,
        )
        val playbackBeforeScan = controller.state

        LocalScanState.LastScanned().start().complete()

        assertEquals("用户可见的本地音乐来源", LocalScanPolicy.sourceDescription)
        assertTrue(LocalScanPolicy.isDeterministicFake)
        assertFalse(LocalScanPolicy.performsStorageAccess)
        assertFalse(LocalScanPolicy.mutatesPlayback)
        assertEquals(playbackBeforeScan, controller.state)
    }

    @Test
    fun localFeature_hasNoRestoreFlowOrRawStorageApiAndDomainStaysAndroidFree() {
        val localRoot = File("src/main/java/com/wenking/samoyedmusic/feature/localmusic")
        val localSource = localRoot
            .walkTopDown()
            .filter { it.isFile && it.extension == "kt" }
            .joinToString(separator = "\n") { it.readText() }
        val domainSource = File(localRoot, "domain")
            .walkTopDown()
            .filter { it.isFile && it.extension == "kt" }
            .joinToString(separator = "\n") { it.readText() }
        val storageLeaks = localRoot.walkTopDown()
            .filter { it.isFile && it.extension == "kt" }
            .filter { file -> localStorageApiLeak(file.relativeTo(localRoot).invariantSeparatorsPath, file.readText()) }
            .toList()

        listOf("LocalRestore", "RestoreSongs", "恢复歌曲", "已恢复").forEach { forbidden ->
            assertFalse(localSource.contains(forbidden))
        }
        listOf(
            "android.provider.MediaStore",
            "contentResolver.query(",
            "ContentResolver",
            "MediaMetadataRetriever",
            "READ_MEDIA_AUDIO",
        ).forEach { forbidden ->
            assertFalse(domainSource.contains(forbidden))
        }
        listOf(
            "DocumentFile",
            "ACTION_OPEN_DOCUMENT",
            "ACTION_OPEN_DOCUMENT_TREE",
            "WRITE_EXTERNAL_STORAGE",
            "MANAGE_EXTERNAL_STORAGE",
            "Files.walk",
            "walkTopDown",
        ).forEach { forbidden ->
            assertFalse(localSource.contains(forbidden))
        }
        val legacyReadUsers = localRoot.walkTopDown().filter { file ->
            file.isFile && file.extension == "kt" && file.readText().contains("READ_EXTERNAL_STORAGE")
        }.map { it.relativeTo(localRoot).invariantSeparatorsPath }.toList()
        assertEquals(listOf("data/mediastore/MediaStoreAudioDiscoveryAdapter.kt"), legacyReadUsers)
        assertTrue(storageLeaks.isEmpty())
        assertTrue(localStorageApiLeak("LocalDownloadScreen.kt", "val resolver: ContentResolver"))
        assertTrue(localStorageApiLeak("ui/Fake.kt", "MediaMetadataRetriever()"))
        assertFalse(localStorageApiLeak("data/mediastore/Adapter.kt", "val resolver: ContentResolver"))
        assertFalse(localStorageApiLeak("domain/LocalAssetDomain.kt", "MediaStoreAssetKey(\"external_primary\", 1L)"))
    }

    private fun localStorageApiLeak(relativePath: String, source: String): Boolean {
        val normalizedPath = relativePath.replace('\\', '/')
        if (normalizedPath.startsWith("data/mediastore/")) return false
        return listOf(
            "android.provider.MediaStore",
            "MediaStore.",
            "ContentResolver",
            "contentResolver.query(",
            "MediaMetadataRetriever",
            "READ_MEDIA_AUDIO",
        ).any(source::contains)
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
            ),
            isFavorite = false,
        ).map { it.id }
        val mappedIds = songActionsFor(
            localTrackSongActionRequest(
                mappedLocal,
                SongActionContext.LocalLibrary,
            ),
            isFavorite = false,
        ).map { it.id }
        val downloadedActions = songActionsFor(
            Stage1DownloadLibraryState(FakeLocalDownloadData.downloadedTracks).resolve(
                localTrackSongActionRequest(
                    downloaded,
                    SongActionContext.DownloadCollection,
                ),
            ),
            isFavorite = false,
        )
        val downloadedIds = downloadedActions.map { it.id }

        assertEquals(
            listOf(
                SongActionId.Share,
                SongActionId.SongInfo,
            ),
            unmappedIds,
        )
        assertTrue(SongActionId.Favorite !in unmappedIds)
        assertTrue(SongActionId.AddToPlaylist !in unmappedIds)
        assertTrue(SongActionId.Download !in unmappedIds)
        assertTrue(SongActionId.PlayNext !in unmappedIds)
        assertTrue(SongActionId.RemoveLocal !in unmappedIds)
        assertTrue(SongActionId.PlayNext in mappedIds)
        assertTrue(SongActionId.Favorite in mappedIds)
        assertTrue(SongActionId.AddToPlaylist in mappedIds)
        assertTrue(SongActionId.DeleteDownload !in mappedIds)
        assertTrue(SongActionId.DeleteDownload in downloadedIds)
        assertTrue(SongActionId.RemoveLocal !in downloadedIds)
        assertTrue(downloadedActions.none { "升级音质" in it.label })

        val sameTextWithoutCanonicalMapping = mappedLocal.copy(
            id = "same-text-without-canonical-mapping",
            kugouSongMapping = null,
        )
        val sameTextIds = songActionsFor(
            localTrackSongActionRequest(sameTextWithoutCanonicalMapping, SongActionContext.LocalLibrary),
            isFavorite = false,
        ).map { it.id }
        assertEquals(mappedLocal.title, sameTextWithoutCanonicalMapping.title)
        assertEquals(mappedLocal.artist, sameTextWithoutCanonicalMapping.artist)
        assertFalse(SongActionId.Favorite in sameTextIds)
        assertFalse(SongActionId.AddToPlaylist in sameTextIds)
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
