package com.wenking.samoyedmusic

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class Task22xArchitectureTest {
    private val productionSources: Map<String, String> by lazy {
        File("src/main/java")
            .walkTopDown()
            .filter { it.isFile && it.extension == "kt" }
            .associate { it.invariantSeparatorsPath to it.readText() }
    }

    @Test
    fun obsoleteParallelActionAndLocalRestorePathsAreAbsent() {
        val allSource = productionSources.values.joinToString("\n")
        listOf(
            "AddSongsToPlaylistRequest",
            "RemoveSongsFromPlaylistRequest",
            "RestoreSongs",
            "LocalRestore",
            "onSongOverflowRequested",
            "onLocalTrackOverflowRequested",
            "onLocalTrackOverflow",
            "SongOverflowAnchor(0, 0, 0, 0)",
        ).forEach { obsolete -> assertFalse(obsolete, allSource.contains(obsolete)) }
    }

    @Test
    fun rootOwnersAndCanonicalDispatchAreUniqueAtTheAppBoundary() {
        val app = source("SamoyedMusicApp.kt")
        val navigation = source("KcpNavHost.kt")
        val allSource = productionSources.values.joinToString("\n")

        assertEquals(1, Regex("remember \\{ defaultStage1PlaylistLibraryState\\(\\) }").findAll(app).count())
        assertEquals(1, Regex("remember \\{ defaultStage1DownloadLibraryState\\(\\) }").findAll(app).count())
        assertEquals(1, Regex("val localLibraryProjectionOwner: LocalLibraryProjectionOwner = viewModel\\(").findAll(app).count())
        assertEquals(1, Regex("LocalLibraryProjectionOwner\\.productionFactory\\(context\\.applicationContext\\)").findAll(app).count())
        assertFalse(app.contains("defaultStage1ExternalLocalLibraryState()"))
        assertEquals(1, Regex("PlaylistAddCoordinator\\(playlistLibrary\\)").findAll(app).count())
        assertEquals(1, Regex("class Stage1PlaylistLibraryState\\(").findAll(allSource).count())
        assertEquals(1, Regex("class Stage1DownloadLibraryState\\(").findAll(allSource).count())
        assertEquals(1, Regex("class Stage1ExternalLocalLibraryState\\(").findAll(allSource).count())
        assertTrue(navigation.contains("downloadLibrary.resolve(request)"))
        assertTrue(app.contains("onAddToPlaylist = playlistAddCoordinator::open"))
        assertFalse(allSource.contains("mutableStateOf(FakeLocalDownloadData.downloadedTracks)"))
    }

    @Test
    fun remoteCallersDeclareCapabilityWithoutHardcodingMembership() {
        val offenders = productionSources.filter { (path, source) ->
            !path.endsWith("SongActionModels.kt") &&
                !path.endsWith("Stage1DownloadLibraryState.kt") &&
                source.contains("SongDownloadState.Available")
        }.keys

        assertTrue("Hardcoded membership callers: $offenders", offenders.isEmpty())
    }

    @Test
    fun videoPageHasFunctionalShareAndCapabilityOwnedQualityWithoutUndefinedOverflow() {
        val screen = source("VideoPlaybackScreens.kt")
        val state = source("VideoPlaybackState.kt")
        val navigation = source("KcpNavHost.kt")
        val app = source("SamoyedMusicApp.kt")

        assertFalse(screen.contains("视频更多操作"))
        assertFalse(screen.contains("Text(\"1080P\""))
        assertTrue(screen.contains("videoQualityPickerContract"))
        assertTrue(state.contains("videoQualityControlMode"))
        assertTrue(state.contains("availableQualities"))
        assertTrue(state.contains("selectedQuality"))
        assertTrue(state.contains("qualityPickerVisible"))
        assertEquals(1, Regex("class FakeVideoPlaybackController").findAll(productionSources.values.joinToString("\n")).count())
        assertTrue(navigation.contains("onShare = { onVideoShare(detail) }"))
        assertTrue(app.contains("chooserTitle = \"分享视频\""))
        assertTrue(app.contains("launchSystemShare"))
        assertTrue(source("FakeEntityDetailCatalog.kt").contains("typealias VideoDetail = com.wenking.samoyedmusic.core.model.VideoEntity"))
        assertTrue(source("VideoPlaybackScreens.kt").contains("当前清晰度"))
    }

    @Test
    fun sectionSpecificDownloadCategoriesAndSelectionDownloadsReachTheRootOwner() {
        val local = source("LocalDownloadScreen.kt")
        val navigation = source("KcpNavHost.kt")
        val favorites = source("FavoritesScreen.kt")
        val recent = source("RecentPlaybackScreen.kt")

        assertFalse(local.contains("LocalMediaCategory.entries"))
        assertTrue(local.contains("localMediaCategories(selectedSection)"))
        assertTrue(local.contains("normalizeLocalMediaCategory(section, selectedCategory)"))
        assertFalse(local.contains("groupDownloadedArtists(downloadLibrary.downloadedTracks)"))
        assertFalse(local.contains("groupDownloadedAlbums(downloadLibrary.downloadedTracks)"))
        assertFalse(local.contains("onDownloadArtistSongs"))
        assertFalse(local.contains("onDownloadAlbumSongs"))
        assertTrue(local.contains("videos = downloadLibrary.downloadedVideos"))
        assertTrue(navigation.contains("FakeEntityDetailCatalog.downloadArtist"))
        assertTrue(navigation.contains("FakeEntityDetailCatalog.downloadAlbum"))
        assertTrue(favorites.contains("downloadLibrary.planDownloads(selectedSongs)"))
        assertTrue(recent.contains("downloadLibrary.planDownloads(selectedSongs)"))
        assertTrue(favorites.contains("Stage1BatchDownloadConfirmation"))
        assertTrue(recent.contains("Stage1BatchDownloadConfirmation"))
        assertTrue(favorites.contains("downloadLibrary.confirmDownloads(pendingPlan)"))
        assertTrue(recent.contains("downloadLibrary.confirmDownloads(pendingPlan)"))
        assertFalse(favorites.contains("completeDownloads(downloadPlan.eligibleMissingSongs)"))
        assertFalse(recent.contains("completeDownloads(downloadPlan.eligibleMissingSongs)"))
    }

    @Test
    fun artistScreenConstructionDoesNotSaveUnsupportedCustomSearchState() {
        val localDetail = source("LocalEntityDetailScreens.kt")
        assertFalse(localDetail.contains("rememberSaveable { mutableStateOf(CollectionSearchState()) }"))
        assertTrue(localDetail.contains("remember(detailId) { mutableStateOf(CollectionSearchState()) }"))
        assertTrue(localDetail.contains("localArtistScreenModel(detail)"))
        assertTrue(localDetail.contains("localAlbumScreenModel(detail)"))
    }

    @Test
    fun groupedDetailsAndLocalUnionUseSharedRootOwnedCollectionArchitecture() {
        val detail = source("LocalEntityDetailScreens.kt")
        val root = source("LocalDownloadScreen.kt")
        val navigation = source("KcpNavHost.kt")
        val allSource = productionSources.values.joinToString("\n")

        assertFalse(detail.contains("列表管理"))
        listOf("LibraryScopedSearchBar", "LibrarySortPicker", "LibrarySelectionHeader", "LibrarySelectionActionBar")
            .forEach { component -> assertTrue(component, detail.contains(component)) }
        listOf("\"搜索\"", "\"排序\"", "\"管理\"")
            .forEach { label -> assertTrue(label, detail.contains(label)) }
        assertTrue(detail.contains("CollectionSelectionPolicies.download"))
        assertTrue(detail.contains("localUnionSelectionPolicy"))
        assertTrue(root.contains("val localTracks: List<LocalDownloadTrack> = externalLibrary.externalTracks"))
        assertFalse(root.contains("derivedLocalTracks(externalLibrary.externalTracks, downloadLibrary.downloadedTracks)"))
        assertFalse(root.contains("mutableStateOf(FakeLocalDownloadData.localTracks)"))
        assertTrue(navigation.contains("val localTracks = externalLocalLibrary.externalTracks"))
        assertFalse(navigation.contains("derivedLocalTracks(externalLocalLibrary.externalTracks, downloadLibrary.downloadedTracks)"))
        assertFalse(allSource.contains("distinctBy { it.title"))
        assertFalse(allSource.contains("enteredFromMv"))
        assertFalse(allSource.contains("enteredFromSongMv"))
    }

    @Test
    fun videoQualityPickerStateAndCallbacksHaveOneRootOwner() {
        val screen = source("VideoPlaybackScreens.kt")
        val state = source("VideoPlaybackState.kt")

        assertFalse(screen.contains("var expanded by remember"))
        assertTrue(screen.contains("pickerVisible = state.qualityPickerVisible"))
        assertTrue(screen.contains("onOpenPicker = controller::openQualityPicker"))
        assertTrue(state.contains("fun openQualityPicker()"))
        assertTrue(state.contains("fun dismissQualityPicker()"))
        assertTrue(state.contains("videoQualityControlMode(state.availableQualities)"))
    }

    @Test
    fun everyNormalCanonicalSongRowCallerUsesTheSharedMvResolver() {
        listOf(
            "DiscoverScreen.kt",
            "FavoritesScreen.kt",
            "RecentPlaybackScreen.kt",
            "ArtistDetailScreen.kt",
            "AlbumDetailScreen.kt",
            "PlaylistDetailScreen.kt",
            "LocalDownloadScreen.kt",
            "LocalEntityDetailScreens.kt",
        ).forEach { fileName ->
            assertTrue(fileName, source(fileName).contains("FakeEntityDetailCatalog.videoForSong"))
        }
        val realRemoteSearch = source("SearchResultsSongs.kt")
        assertFalse(realRemoteSearch.contains("FakeEntityDetailCatalog.videoForSong"))
        assertTrue(realRemoteSearch.contains("onMv = null"))
        assertEquals(
            1,
            Regex("fun videoForSong\\(").findAll(source("FakeEntityDetailCatalog.kt")).count(),
        )
    }

    private fun source(fileName: String): String = productionSources
        .filterKeys { it.endsWith(fileName) }
        .values
        .single()
}
