package com.wenking.samoyedmusic.feature.discover

import com.wenking.samoyedmusic.core.model.PlaylistOrigin
import com.wenking.samoyedmusic.core.model.PlaylistWriteOwnership
import com.wenking.samoyedmusic.core.navigation.AppDestination
import com.wenking.samoyedmusic.feature.entitydetail.FakeEntityDetailCatalog
import com.wenking.samoyedmusic.feature.library.components.CollectionAccess
import com.wenking.samoyedmusic.feature.library.components.CollectionSelectionActionId
import com.wenking.samoyedmusic.feature.playlist.FakePlaylistDetailData
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DiscoverStage1ContractTest {
    @Test
    fun moreRecommendations_hasOnlyFrozenStage1Entries() {
        assertEquals(
            listOf(
                DiscoverMoreEntry.Daily,
                DiscoverMoreEntry.Ranking,
                DiscoverMoreEntry.PlaylistRecommendation,
            ),
            DiscoverMoreEntry.entries,
        )
        assertFalse(DiscoverMoreEntry.entries.any { it.label == "风格推荐" })
    }

    @Test
    fun dailyRankingAndNewSongs_areExplicitReadOnlyCollectionsWithSafeSelectionOnly() {
        val collections = listOf(
            dailyRecommendationCollection(),
            rankingCollection(RankingSource.Rising),
            rankingCollection(RankingSource.Hot),
            rankingCollection(RankingSource.New),
            newSongRecommendationCollection(),
        )
        collections.forEach { collection ->
            assertEquals(CollectionAccess.READ_ONLY, collection.capabilities.access)
            assertFalse(collection.capabilities.canSearch)
            assertFalse(collection.capabilities.canSort)
            assertTrue(collection.capabilities.canMultiSelect)
            assertFalse(collection.capabilities.canRemoveFromSource)
            assertFalse(collection.capabilities.canReorderSource)
            assertEquals(
                listOf(
                    CollectionSelectionActionId.PlayNext,
                    CollectionSelectionActionId.Download,
                    CollectionSelectionActionId.AddTo,
                ),
                collection.selectionPolicy.actions.map { it.id },
            )
            assertTrue(collection.selectionPolicy.actions.none { it.destructive })
        }
    }

    @Test
    fun productionHeaderPolicyMatchesDailyRankingAndNewSongAcceptance() {
        val playAllOnly = listOf(DiscoverHeaderAction.PlayAll)
        assertEquals(playAllOnly, discoverHeaderActions(DiscoverCollectionKind.Daily))
        assertEquals(playAllOnly, discoverHeaderActions(DiscoverCollectionKind.Ranking))
        assertEquals(playAllOnly, discoverHeaderActions(DiscoverCollectionKind.NewSongs))
        DiscoverCollectionKind.entries.forEach { kind ->
            assertFalse(discoverHeaderActions(kind).any { it.label.contains("收藏") })
        }
        assertEquals(
            listOf("下一首播放", "下载", "添加"),
            rankingCollection(RankingSource.Rising).selectionPolicy.actions.map { it.label },
        )
    }

    @Test
    fun productionHeaderConsumesPolicyAndSharesRealPlayAllWithListToolbar() {
        val screen = productionSource("DiscoverCollectionScreen.kt")

        assertTrue(screen.contains("discoverHeaderActions(collection.kind).forEach"))
        assertTrue(screen.contains("DiscoverHeaderAction.PlayAll -> DiscoverHeaderAction("))
        assertTrue(screen.contains("onClick = onPlayAll"))
        assertTrue(screen.contains("val onPlayAll: () -> Unit = { if (songs.isNotEmpty()) onPlayQueue(songs, 0) }"))
        assertEquals(2, Regex("onPlayAll = onPlayAll").findAll(screen).count())
        assertTrue(screen.contains("label = \"多选\""))
        assertTrue(screen.contains("onClick = { selection = selection.enter() }"))
        assertFalse(screen.contains("DiscoverHeaderAction.Download"))
        assertFalse(screen.contains("DiscoverHeaderAction.Share"))
        assertTrue(screen.contains("CollectionSelectionActionId.Download"))
    }

    @Test
    fun newSongProductCopyContainsNoImplementationOrTestWording() {
        val collection = newSongRecommendationCollection()
        val visibleCopy = listOf(collection.title, collection.subtitle).joinToString(" ")

        assertEquals("精选新歌 · 演示内容", collection.subtitle)
        listOf("Stage1", "Stage 1", "Fake", "Mock", "用于验证", "测试状态", "调试")
            .forEach { forbidden -> assertFalse(forbidden, visibleCopy.contains(forbidden, ignoreCase = true)) }
    }

    @Test
    fun discoverCollectionFavoriteOwnershipIsRemovedWithoutTouchingEntityOwners() {
        val favoriteState = productionSource("FakeFavoriteUiState.kt")
        val collectionScreen = productionSource("DiscoverCollectionScreen.kt")
        val navHost = productionSource("KcpNavHost.kt")

        listOf("DiscoverCollectionFavorite", "favoriteDiscoverCollection", "isCollectionFavorite")
            .forEach { removed ->
                assertFalse(favoriteState.contains(removed))
                assertFalse(collectionScreen.contains(removed))
                assertFalse(navHost.contains(removed))
            }
        listOf("isFavorite", "isArtistFavorite", "isAlbumFavorite", "isVideoFavorite", "isPlaylistSaved")
            .forEach { existingOwner -> assertTrue(favoriteState.contains(existingOwner)) }
    }

    @Test
    fun rankingSourceSelector_changesSourceAndDatasetWithoutSortState() {
        val initial = RankingSourceSelection()
        val hot = initial.select(RankingSource.Hot)

        assertEquals(RankingSource.Rising, initial.selected)
        assertEquals(RankingSource.Hot, hot.selected)
        assertEquals(listOf("飙升榜", "热歌榜", "新歌榜"), RankingSource.entries.map { it.label })
        assertNotEquals(
            rankingCollection(initial.selected).songs.map { it.id },
            rankingCollection(hot.selected).songs.map { it.id },
        )
        val source = productionSource("DiscoverCollectionScreen.kt")
        assertFalse(source.contains("CollectionSort"))
        assertFalse(source.contains("LibrarySortPicker"))
        assertFalse(source.contains("\"排序\""))
    }

    @Test
    fun recommendedPlaylistGrid_isFourByThreeAndUsesCanonicalReadOnlyDetail() {
        val recommendations = FakeDiscoverData.moreRecommendations

        assertEquals(12, recommendations.size)
        recommendations.forEach { recommendation ->
            assertEquals(PlaylistOrigin.DiscoverRecommendation, recommendation.playlist.origin)
            assertEquals(PlaylistWriteOwnership.ReadOnly, recommendation.playlist.writeOwnership)
            assertNotNull(FakePlaylistDetailData.detail(recommendation.id))
            assertEquals(
                AppDestination.PlaylistDetail,
                AppDestination.fromRoute(AppDestination.PlaylistDetail.routeFor(recommendation.id)),
            )
        }
    }

    @Test
    fun discoverLandingRecommendationsCloseThroughMinimalSharedRoutes() {
        assertEquals(
            listOf(
                DiscoverTarget.PlaylistRecommendations,
                DiscoverTarget.AlbumRecommendations,
                DiscoverTarget.NewSongRecommendations,
            ),
            FakeDiscoverData.heroRecommendations.map(HeroRecommendation::target),
        )
        assertTrue(FakeDiscoverData.playlistRecommendations.isNotEmpty())
        FakeDiscoverData.playlistRecommendations.forEach { playlist ->
            assertEquals(PlaylistWriteOwnership.ReadOnly, playlist.writeOwnership)
            assertNotNull(FakePlaylistDetailData.detail(playlist.id))
            assertEquals(
                AppDestination.PlaylistDetail,
                AppDestination.fromRoute(AppDestination.PlaylistDetail.routeFor(playlist.id)),
            )
        }
        assertTrue(FakeDiscoverData.albumRecommendations.isNotEmpty())
        FakeDiscoverData.albumRecommendations.forEach { album ->
            assertNotNull(FakeEntityDetailCatalog.album(album.id))
            assertEquals(
                AppDestination.AlbumDetail,
                AppDestination.fromRoute(AppDestination.AlbumDetail.routeFor(album.id)),
            )
        }
        assertEquals(
            AppDestination.DiscoverNewSongRecommendations,
            AppDestination.fromRoute("discover/recommend/new-songs"),
        )
    }

    @Test
    fun recognitionStateMachine_coversEveryFrozenState() {
        val match = FakeDiscoverData.recognitionMatch
        val listening = reduceRecognitionState(RecognitionUiState.Idle, RecognitionEvent.Start)
        val matching = reduceRecognitionState(
            listening,
            checkNotNull(deterministicRecognitionAdvance(listening, match)),
        )
        val matched = reduceRecognitionState(
            matching,
            checkNotNull(deterministicRecognitionAdvance(matching, match)),
        )

        assertEquals(RecognitionUiState.Listening, listening)
        assertEquals(RecognitionUiState.Matching, matching)
        assertEquals(RecognitionUiState.Matched(match), matched)
        assertEquals(
            RecognitionUiState.NoMatch,
            reduceRecognitionState(matching, RecognitionEvent.MatchNotFound),
        )
        assertTrue(
            reduceRecognitionState(RecognitionUiState.Idle, RecognitionEvent.Failed()) is RecognitionUiState.Error,
        )
        assertEquals(
            RecognitionUiState.PermissionRelated,
            reduceRecognitionState(RecognitionUiState.Idle, RecognitionEvent.PermissionUnavailable),
        )
        assertEquals(
            RecognitionUiState.Idle,
            reduceRecognitionState(matched, RecognitionEvent.Reset),
        )
        assertEquals(null, deterministicRecognitionAdvance(RecognitionUiState.Idle, match))
    }

    @Test
    fun recognitionRenderer_keepsAllSevenFrozenStateTypes() {
        val match = FakeDiscoverData.recognitionMatch
        val states = listOf(
            RecognitionUiState.Idle,
            RecognitionUiState.Listening,
            RecognitionUiState.Matching,
            RecognitionUiState.Matched(match),
            RecognitionUiState.NoMatch,
            RecognitionUiState.Error("暂时不可用"),
            RecognitionUiState.PermissionRelated,
        )

        assertEquals(7, states.size)
        assertEquals(7, states.map(::recognitionTitle).distinct().size)
        assertTrue(states.all { recognitionTitle(it).isNotBlank() })
        assertTrue(states.all { recognitionMessage(it).isNotBlank() })
    }

    @Test
    fun recognitionDisclosesDemoAndMatchedEntitiesStayCanonical() {
        val match = FakeDiscoverData.recognitionMatch
        val artistRef = checkNotNull(match.artistRef)
        val artist = FakeEntityDetailCatalog.artist(artistRef.id)

        assertEquals("演示模式", RECOGNITION_DEMO_DISCLOSURE)
        assertFalse(recognitionMessage(RecognitionUiState.Matching).contains("Fake", ignoreCase = true))
        assertFalse(recognitionMessage(RecognitionUiState.Matching).contains("Mock", ignoreCase = true))
        assertNotNull(artist)
        assertEquals(artist!!.id, artistRef.id)
        assertEquals(artist.name, artistRef.name)
        assertTrue(artist.songs.any { it.id == match.song.id })
        assertEquals(
            AppDestination.ArtistDetail,
            AppDestination.fromRoute(AppDestination.ArtistDetail.routeFor(artist.id)),
        )
    }

    @Test
    fun recognitionOrbIsPrimaryAndProductionStateInjectorsAreAbsent() {
        val screen = productionSource("RecognitionScreen.kt")

        assertEquals("开始听歌识曲", RECOGNITION_ORB_START_DESCRIPTION)
        assertTrue(screen.contains("RecognitionOrb("))
        assertTrue(screen.contains("clickable(role = Role.Button, onClick = onStart)"))
        assertTrue(screen.contains("contentDescription = RECOGNITION_ORB_START_DESCRIPTION"))
        assertTrue(screen.contains("LaunchedEffect(state)"))
        assertTrue(screen.contains("deterministicRecognitionAdvance("))
        listOf(
            "继续匹配",
            "查看识别结果",
            "体验其他状态",
            "Text(\"未识别到\")",
            "Text(\"服务异常\")",
            "Text(\"权限说明\")",
        ).forEach { forbidden -> assertFalse(forbidden, screen.contains(forbidden)) }
    }

    @Test
    fun recognitionMakesNoRealCaptureOrApiClaimAndCanonicalHandoffIsUnchanged() {
        val screen = productionSource("RecognitionScreen.kt")
        val navHost = productionSource("KcpNavHost.kt")

        listOf("AudioRecord", "MediaRecorder", "android.Manifest.permission.RECORD_AUDIO", "/audio/match")
            .forEach { forbidden -> assertFalse(forbidden, screen.contains(forbidden)) }
        assertTrue(screen.contains("RECOGNITION_DEMO_DISCLOSURE"))
        assertTrue(navHost.contains("onPlayerPlayQueue(listOf(match.song), 0)"))
        assertTrue(navHost.contains("navController.navigateToFullPlayer()"))
        assertTrue(navHost.contains("AppDestination.ArtistDetail.routeFor(artistRef.id)"))
        assertFalse(navHost.contains("artist.name =="))
        assertFalse(productionSource("DiscoverContracts.kt").contains("val artistId:"))
    }

    @Test
    fun recognitionMatchedCardAndPlayButtonShareFullPlayerHandoff() {
        val screen = productionSource("RecognitionScreen.kt")
        val navHost = productionSource("KcpNavHost.kt")

        assertTrue(screen.contains("播放${'$'}{result.song.title}并打开完整播放器"))
        assertTrue(screen.contains(".clickable(role = Role.Button) { onSong(result) }"))
        assertTrue(screen.contains("Button(onClick = { onSong(result) }) { Text(\"播放\") }"))
        assertTrue(screen.contains("onArtist(result.artistRef)"))
        assertTrue(navHost.contains("onPlayerPlayQueue(listOf(match.song), 0)"))
        assertTrue(navHost.contains("navController.navigateToFullPlayer()"))
    }

    @Test
    fun discoverCollectionsReuseRootDownloadAndCanonicalMultiTargetAddTo() {
        val collectionScreen = productionSource("DiscoverCollectionScreen.kt")
        val navHost = productionSource("KcpNavHost.kt")

        assertTrue(collectionScreen.contains("downloadLibrary.planDownloads"))
        assertTrue(collectionScreen.contains("downloadLibrary.confirmDownloads"))
        assertTrue(collectionScreen.contains("ManagedBatchDownloadConfirmation"))
        assertTrue(collectionScreen.contains("PlaylistAddRequest.of(selectedSongs)?.let(onAddToPlaylist)"))
        assertTrue(navHost.contains("onAddToPlaylist = onAddToPlaylist"))
        assertFalse(collectionScreen.contains("onRemoveFromPlaylist"))
        assertFalse(collectionScreen.contains("从此歌单移除"))
        assertFalse(collectionScreen.contains("删除源歌曲"))
    }

    private fun productionSource(fileName: String): String = File("src/main/java")
        .walkTopDown()
        .single { it.isFile && it.name == fileName }
        .readText()
}
