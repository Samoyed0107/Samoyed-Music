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
        assertEquals(0, Regex("remember \\{ defaultStage1DownloadLibraryState\\(\\) }").findAll(app).count())
        assertEquals(1, Regex("val downloadLibrary: ProductionDownloadLibrary = downloadRootViewModel").findAll(app).count())
        assertEquals(1, Regex("val localLibraryProjectionOwner: LocalLibraryProjectionOwner = viewModel\\(").findAll(app).count())
        assertEquals(1, Regex("LocalLibraryProjectionOwner\\.productionFactory\\(context\\.applicationContext\\)").findAll(app).count())
        assertFalse(app.contains("defaultStage1ExternalLocalLibraryState()"))
        assertEquals(1, Regex("PlaylistAddCoordinator\\(playlistLibrary\\)").findAll(app).count())
        assertEquals(1, Regex("class Stage1PlaylistLibraryState\\(").findAll(allSource).count())
        assertEquals(1, Regex("class Stage1DownloadLibraryState\\(").findAll(allSource).count())
        assertEquals(1, Regex("class Stage1ExternalLocalLibraryState\\(").findAll(allSource).count())
        assertTrue(navigation.contains("downloadLibrary.resolve("))
        assertTrue(app.contains("onAddToPlaylist = playlistAddCoordinator::open"))
        assertFalse(allSource.contains("mutableStateOf(FakeLocalDownloadData.downloadedTracks)"))
    }
    @Test
    fun importedExternalLocalRemovalConstructionIsCentralized() {
        val constructions = productionSources.flatMap { (path, source) ->
            constructorInvocations(source, "SongSourceRemoval")
                .map { invocation -> ProductionInvocation(path, invocation) }
        }
        val localConstructions = constructions.filter { invocation ->
            invocation.span.text.contains("SongSourceRemovalKind.LocalLibrary")
        }

        assertEquals(1, localConstructions.size)
        val localConstruction = localConstructions.single()
        assertTrue(
            localConstruction.path.endsWith(
                "src/main/java/com/wenking/samoyedmusic/feature/localmusic/LocalSongActions.kt",
            ),
        )

        val localActions = source("LocalSongActions.kt")
        val canonicalBody = functionBody(localActions, "withAuthoritativeLocalRemoval")
        assertTrue(canonicalBody.contains(localConstruction.span))
        assertTrue(
            localConstruction.span.text.contains(
                "canRequestConfirmation = { !removalInProgress() }",
            ),
        )
        assertTrue(canonicalBody.text.contains("if (removalInProgress()) return@removal"))
        assertTrue(
            canonicalBody.text.contains(
                "externalLibrary.findAuthoritativeRemovalRequest(removalRequest.track.id)",
            ),
        )
        assertTrue(canonicalBody.text.contains("current?.key == removalRequest.key"))

        val baseBuilderBody = functionBody(localActions, "localTrackSongActionRequest")
        assertTrue(baseBuilderBody.text.contains("require(onRemoveLocalConfirmed == null)"))
        assertFalse(baseBuilderBody.text.contains("SongSourceRemoval("))
        assertFalse(baseBuilderBody.text.contains("SongSourceRemovalKind.LocalLibrary"))

        assertTrue(
            constructions.any { it.span.text.contains("SongSourceRemovalKind.OwnedPlaylist") },
        )
        assertTrue(
            constructions.any { it.span.text.contains("SongSourceRemovalKind.Recent") },
        )
    }

    @Test
    fun remoteCallersDeclareCapabilityWithoutHardcodingMembership() {
        val offenders = productionSources.filter { (path, source) ->
                !path.endsWith("SongActionModels.kt") &&
                !path.endsWith("Stage1DownloadLibraryState.kt") &&
                !path.endsWith("ProductionDownloadRootViewModel.kt") &&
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
        assertFalse(local.contains("videos = downloadLibrary.downloadedVideos"))
        assertTrue(local.contains("state = downloadedVideoLibraryState"))
        assertTrue(navigation.contains("FakeEntityDetailCatalog.downloadArtist"))
        assertTrue(navigation.contains("FakeEntityDetailCatalog.downloadAlbum"))
        assertTrue(favorites.contains("downloadLibrary.planDownloads(selectedSongs)"))
        assertTrue(recent.contains("downloadLibrary.planDownloads(selectedSongs)"))
        assertTrue(favorites.contains("StandardManagedBatchDownloadQualitySurface"))
        assertTrue(recent.contains("StandardManagedBatchDownloadQualitySurface"))
        assertTrue(favorites.contains("downloadLibrary.confirmDownloads(pendingPlan, quality)"))
        assertTrue(recent.contains("downloadLibrary.confirmDownloads(pendingPlan, quality)"))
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
        assertTrue(root.contains("val localTracks: List<LocalDownloadTrack> = derivedLocalTracks("))
        assertTrue(root.contains("activeDownloads = downloadLibrary.activeDownloads"))
        assertTrue(root.contains("completedTracks = downloadLibrary.downloadedTracks"))
        assertTrue(root.contains("managedDownloads = downloadSongs.completedTracks"))
        assertFalse(root.contains("managedDownloads = downloadLibrary.activeDownloads"))
        assertFalse(root.contains("mutableStateOf(FakeLocalDownloadData.localTracks)"))
        assertTrue(navigation.contains("val localTracks = derivedLocalTracks(externalLocalLibrary.externalTracks, downloadLibrary.downloadedTracks)"))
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
            "DiscoverCollectionScreen.kt",
            "FavoritesScreen.kt",
            "RecentPlaybackScreen.kt",
            "ListeningRankScreen.kt",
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

    @Test
    fun discoverLandingRestoresTodaySongRowsWithSharedLocalMvResolver() {
        val discover = source("DiscoverScreen.kt")

        assertTrue(discover.contains("TodayRecommendations"))
        assertTrue(discover.contains("RecommendedSongRow"))
        assertTrue(discover.contains("FakeEntityDetailCatalog.videoForSong"))
    }

    private data class SourceSpan(
        val text: String,
        val startIndex: Int,
        val endIndexExclusive: Int,
    ) {
        fun contains(other: SourceSpan): Boolean =
            other.startIndex >= startIndex && other.endIndexExclusive <= endIndexExclusive
    }

    private data class ProductionInvocation(
        val path: String,
        val span: SourceSpan,
    )

    private fun constructorInvocations(source: String, constructorName: String): List<SourceSpan> {
        val marker = "$constructorName("
        val invocations = mutableListOf<SourceSpan>()
        var searchFrom = 0
        while (true) {
            val start = source.indexOf(marker, searchFrom)
            if (start < 0) return invocations
            if (isClassDeclaration(source, start)) {
                searchFrom = start + marker.length
                continue
            }

            val openParenthesis = start + constructorName.length
            val closeParenthesis = balancedEnd(source, openParenthesis, '(', ')')
            invocations += SourceSpan(
                text = source.substring(start, closeParenthesis + 1),
                startIndex = start,
                endIndexExclusive = closeParenthesis + 1,
            )
            searchFrom = closeParenthesis + 1
        }
    }

    private fun isClassDeclaration(source: String, constructorStart: Int): Boolean {
        val prefixStart = (constructorStart - 64).coerceAtLeast(0)
        val prefix = source.substring(prefixStart, constructorStart)
        return Regex("""\b(?:data\s+)?class\s+$""").containsMatchIn(prefix)
    }

    private fun functionBody(source: String, functionName: String): SourceSpan {
        val declaration = Regex(
            """\bfun\s+(?:[A-Za-z0-9_<>?,.]+\.)?${Regex.escape(functionName)}\s*\(""",
        ).find(source) ?: error("Missing function $functionName")
        val openParenthesis = source.indexOf('(', declaration.range.first)
        val closeParenthesis = balancedEnd(source, openParenthesis, '(', ')')
        val openBrace = source.indexOf('{', closeParenthesis + 1)
        require(openBrace >= 0) { "Missing body for function $functionName" }
        val closeBrace = balancedEnd(source, openBrace, '{', '}')
        return SourceSpan(
            text = source.substring(openBrace, closeBrace + 1),
            startIndex = openBrace,
            endIndexExclusive = closeBrace + 1,
        )
    }

    private fun balancedEnd(
        source: String,
        openIndex: Int,
        open: Char,
        close: Char,
    ): Int {
        require(openIndex in source.indices && source[openIndex] == open)
        var depth = 0
        for (index in openIndex until source.length) {
            when (source[index]) {
                open -> depth += 1
                close -> {
                    depth -= 1
                    if (depth == 0) return index
                }
            }
        }
        error("Unbalanced $open$close starting at $openIndex")
    }

    private fun source(fileName: String): String = productionSources
        .filterKeys { File(it).name == fileName }
        .values
        .single()
}
