package com.wenking.samoyedmusic.feature.localmusic

import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.click
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTouchInput
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleRegistry
import androidx.navigation.NavHostController
import androidx.navigation.compose.rememberNavController
import com.wenking.samoyedmusic.core.model.RemoteCatalogEntityKind
import com.wenking.samoyedmusic.core.model.RemoteCatalogProvider
import com.wenking.samoyedmusic.core.model.RemoteCatalogRef
import com.wenking.samoyedmusic.core.navigation.AppDestination
import com.wenking.samoyedmusic.core.navigation.KcpNavHost
import com.wenking.samoyedmusic.core.remote.KugouBackend
import com.wenking.samoyedmusic.feature.account.auth.ProductionAuthState
import com.wenking.samoyedmusic.feature.account.login.ProductionLoginOperations
import com.wenking.samoyedmusic.feature.account.login.ProductionLoginStateOwner
import com.wenking.samoyedmusic.feature.account.session.AccountSessionState
import com.wenking.samoyedmusic.feature.download.ProductionDownloadLibrary
import com.wenking.samoyedmusic.feature.entitydetail.FakeVideoPlaybackController
import com.wenking.samoyedmusic.feature.localmusic.data.persistence.LocalImportRepository
import com.wenking.samoyedmusic.feature.player.FakeFavoriteUiState
import com.wenking.samoyedmusic.feature.player.PlayerLyricsLoadState
import com.wenking.samoyedmusic.feature.playlist.defaultStage1PlaylistLibraryState
import com.wenking.samoyedmusic.feature.search.SearchHistoryStateOwner
import com.wenking.samoyedmusic.feature.video.DownloadedVideoPlaybackPresentation
import com.wenking.samoyedmusic.feature.video.DownloadedVideoPlaybackFailure
import com.wenking.samoyedmusic.feature.video.DownloadedVideoPlaybackResolution
import com.wenking.samoyedmusic.feature.video.DownloadedVideoPlaybackResolver
import com.wenking.samoyedmusic.feature.video.DownloadedFullscreenVideoPlaybackScreen
import com.wenking.samoyedmusic.feature.video.DownloadedSingleVideoPlaybackScreen
import com.wenking.samoyedmusic.feature.video.VideoPlaybackEngine
import com.wenking.samoyedmusic.feature.video.VideoPlaybackEngineListener
import com.wenking.samoyedmusic.feature.video.VideoPlaybackFailure
import com.wenking.samoyedmusic.feature.video.VideoPlaybackMediaGeneration
import com.wenking.samoyedmusic.feature.video.VideoPlaybackPreparedSource
import com.wenking.samoyedmusic.feature.video.VideoPlaybackSessionOwner
import com.wenking.samoyedmusic.feature.video.VideoPresentation
import com.wenking.samoyedmusic.feature.video.download.VideoDownloadOperationId
import com.wenking.samoyedmusic.feature.video.download.AtomicFileVideoDownloadRepository
import com.wenking.samoyedmusic.feature.video.download.CompletedVideoDownload
import com.wenking.samoyedmusic.feature.video.download.VideoDownloadAttempt
import com.wenking.samoyedmusic.feature.video.download.VideoDownloadAttemptPhase
import com.wenking.samoyedmusic.feature.video.download.VideoDownloadIdentity
import com.wenking.samoyedmusic.feature.video.download.VideoDownloadPresentation
import com.wenking.samoyedmusic.feature.video.download.VideoDownloadPublicationIntent
import com.wenking.samoyedmusic.feature.video.download.VideoDownloadStorageLayout
import com.wenking.samoyedmusic.feature.video.download.VideoDownloadStateFile
import com.wenking.samoyedmusic.feature.video.download.VideoDownloadRenditionIdentity
import com.wenking.samoyedmusic.feature.video.download.data.mediastore.MediaStoreVideoDownloadPublisher
import java.io.File
import com.wenking.samoyedmusic.playback.FakePlayerController
import java.lang.reflect.Proxy
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertSame
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.RuntimeEnvironment

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class DownloadedVideoGraphBehaviorTest {
    @get:Rule val composeRule = createComposeRule()
    private val fixtureStateFile = MemoryStateFile()
    private val fixtureRepository = AtomicFileVideoDownloadRepository(fixtureStateFile)

    @Test
    fun productionDownloadedGraphKeepsOneParentOwnerAndOnePrepareThroughFullscreen() {
        val operationId = VideoDownloadOperationId("vdo_r43_graph_owner_0001")
        val redraw = mutableIntStateOf(0)
        val engine = RecordingEngine()
        val owner = owner(engine)
        lateinit var navController: NavHostController
        composeRule.setContent {
            navController = rememberNavController()
            host(navController, Modifier.testTag("downloaded-host-${redraw.intValue}"))
        }

        composeRule.runOnIdle {
            navController.navigate(AppDestination.DownloadedVideoGraph.routeFor(operationId.value))
            seedParentOwner(navController, owner)
        }
        composeRule.waitForIdle()
        composeRule.runOnIdle {
            assertEquals(AppDestination.DownloadedVideoPlayback.route, navController.currentDestination?.route)
            assertSame(owner, parentOwner(navController))
            assertEquals(operationId, owner.state.downloadedOperationId)
            assertEquals(1, engine.prepareCount)
            assertEquals(1, engine.playCount)
            assertEquals(true, owner.state.userPlayIntent)
            val prepared = engine.preparedSources.single() as VideoPlaybackPreparedSource.Downloaded
            assertEquals(operationId, prepared.operationId)
            assertEquals("content://media/external_primary/video/media/41", prepared.contentUri)
        }

        composeRule.runOnIdle { redraw.intValue++ }
        composeRule.waitForIdle()
        composeRule.runOnIdle {
            assertEquals(1, engine.prepareCount)
            assertEquals(1, engine.playCount)
            owner.pause()
            assertEquals(false, owner.state.userPlayIntent)
        }

        composeRule.runOnIdle { redraw.intValue++ }
        composeRule.waitForIdle()
        composeRule.runOnIdle {
            assertEquals(1, engine.prepareCount)
            assertEquals(1, engine.playCount)
            assertEquals(false, owner.state.userPlayIntent)
        }

        composeRule.onNodeWithContentDescription("进入全屏").performClick()
        composeRule.runOnIdle {
            assertEquals(AppDestination.DownloadedFullscreenVideoPlayback.route, navController.currentDestination?.route)
            assertSame(owner, parentOwner(navController))
            assertEquals(operationId, owner.state.downloadedOperationId)
            assertEquals(VideoPresentation.Fullscreen, owner.state.presentation)
            assertEquals(1, engine.prepareCount)
            assertEquals(1, engine.playCount)
            assertEquals(false, owner.state.userPlayIntent)
        }

        composeRule.onNodeWithContentDescription("退出全屏").performClick()
        composeRule.runOnIdle {
            assertEquals(AppDestination.DownloadedVideoPlayback.route, navController.currentDestination?.route)
            assertSame(owner, parentOwner(navController))
            assertEquals(operationId, owner.state.downloadedOperationId)
            assertEquals(VideoPresentation.Single, owner.state.presentation)
            assertEquals(1, engine.prepareCount)
            assertEquals(1, engine.playCount)
            assertEquals(false, owner.state.userPlayIntent)
        }
    }

    @Test
    fun downloadedSingleUsesSharedTimelineSeekAndFullscreenAffordance_withoutLegacySeekRow() {
        val operationId = VideoDownloadOperationId("vdo_r43_shared_single_0001")
        val engine = RecordingEngine()
        val owner = owner(engine)
        composeRule.mainClock.autoAdvance = false

        composeRule.setContent {
            DownloadedSingleVideoPlaybackScreen(
                operationId = operationId,
                owner = owner,
                onBack = {},
                onFullscreen = {},
            )
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithContentDescription("暂停视频").assertExists()
        composeRule.onNodeWithContentDescription("视频播放进度").assertExists()
        composeRule.onNodeWithContentDescription("进入全屏").assertExists()
        composeRule.onNodeWithText("0:00").assertExists()
        composeRule.onNodeWithText("2:03").assertExists()
        composeRule.onNodeWithText("-10 秒").assertDoesNotExist()
        composeRule.onNodeWithText("+10 秒").assertDoesNotExist()

        composeRule.onNodeWithContentDescription("视频播放进度")
            .performSemanticsAction(SemanticsActions.SetProgress) { setProgress -> setProgress(60_000f) }
        composeRule.runOnIdle { assertEquals(60_000L, owner.state.positionMs) }
        settleComposeFrame()
        composeRule.onNodeWithText("1:00").assertExists()
    }

    @Test
    fun downloadedSinglePlayingAutoHidesAndBareTapRevealsForFreshInterval() {
        val operationId = VideoDownloadOperationId("vdo_r43_shared_single_hide_0001")
        val owner = owner(RecordingEngine())
        composeRule.mainClock.autoAdvance = false

        composeRule.setContent {
            DownloadedSingleVideoPlaybackScreen(
                operationId = operationId,
                owner = owner,
                onBack = {},
                onFullscreen = {},
            )
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithContentDescription("暂停视频").assertExists()

        composeRule.mainClock.advanceTimeBy(2_900L)
        composeRule.waitForIdle()
        composeRule.mainClock.advanceTimeBy(160L) // Wait for the 115ms exit fade and one Compose frame
            composeRule.waitForIdle()
            composeRule.onNodeWithContentDescription("暂停视频").assertDoesNotExist()

        tapBarePlaybackArea()
        settleComposeFrame()
        composeRule.onNodeWithContentDescription("暂停视频").assertExists()
        composeRule.mainClock.advanceTimeBy(2_700L)
        composeRule.waitForIdle()
        composeRule.onNodeWithContentDescription("暂停视频").assertExists()
        composeRule.mainClock.advanceTimeBy(200L)
        composeRule.waitForIdle()
        composeRule.mainClock.advanceTimeBy(160L) // Wait for the 115ms exit fade and one Compose frame
            composeRule.waitForIdle()
            composeRule.onNodeWithContentDescription("暂停视频").assertDoesNotExist()
    }

    @Test
    fun downloadedPausedSingleControlsStayVisibleAcrossBareTapAndInactivity() {
        val operationId = VideoDownloadOperationId("vdo_r43_shared_single_pause_0001")
        val owner = owner(RecordingEngine())
        composeRule.mainClock.autoAdvance = false

        composeRule.setContent {
            DownloadedSingleVideoPlaybackScreen(
                operationId = operationId,
                owner = owner,
                onBack = {},
                onFullscreen = {},
            )
        }
        composeRule.waitForIdle()
        composeRule.runOnIdle { owner.pause() }
        settleComposeFrame()
        composeRule.onNodeWithContentDescription("播放视频").assertExists()

        composeRule.mainClock.advanceTimeBy(4_000L)
        composeRule.waitForIdle()
        composeRule.onNodeWithContentDescription("播放视频").assertExists()
        tapBarePlaybackArea()
        settleComposeFrame()
        composeRule.mainClock.advanceTimeBy(4_000L)
        composeRule.waitForIdle()
        composeRule.onNodeWithContentDescription("播放视频").assertExists()
        composeRule.runOnIdle { assertEquals(false, owner.state.userPlayIntent) }
    }

    @Test
    fun downloadedFullscreenUsesSharedChromeTimelineAndAutoHide_withoutLegacyTransportRow() {
        val operationId = VideoDownloadOperationId("vdo_r43_shared_fullscreen_0001")
        val owner = owner(RecordingEngine())
        composeRule.mainClock.autoAdvance = false

        composeRule.setContent {
            DownloadedFullscreenVideoPlaybackScreen(
                operationId = operationId,
                owner = owner,
                onBack = {},
            )
        }
        composeRule.waitForIdle()
        settleComposeFrame()
        composeRule.runOnIdle { owner.play() }
        settleComposeFrame()

        composeRule.onNodeWithText("Offline MV").assertExists()
        composeRule.onNodeWithContentDescription("暂停视频").assertExists()
        composeRule.onNodeWithContentDescription("视频播放进度").assertExists()
        composeRule.onNodeWithText("-10 秒").assertDoesNotExist()
        composeRule.onNodeWithText("+10 秒").assertDoesNotExist()

        composeRule.mainClock.advanceTimeBy(2_900L)
        composeRule.waitForIdle()
        composeRule.mainClock.advanceTimeBy(160L) // Wait for the 115ms exit fade and one Compose frame
            composeRule.waitForIdle()
            composeRule.onNodeWithContentDescription("暂停视频").assertDoesNotExist()
        composeRule.onNodeWithContentDescription("视频播放区域").performClick()
        settleComposeFrame()
        composeRule.onNodeWithContentDescription("暂停视频").assertExists()

        composeRule.onNodeWithContentDescription("暂停视频").performClick()
        settleComposeFrame()
        composeRule.onNodeWithContentDescription("播放视频").assertExists()
        composeRule.mainClock.advanceTimeBy(4_000L)
        composeRule.waitForIdle()
        composeRule.onNodeWithContentDescription("播放视频").assertExists()
    }

    @Test
    fun missingDownloadedAssetFailsClosedWithoutPreparePlayOrRemoteFallback() {
        val operationId = VideoDownloadOperationId("vdo_r43_missing_asset_0001")
        val engine = RecordingEngine()
        val owner = owner(engine, downloadedFailure = DownloadedVideoPlaybackFailure.AssetMissing)

        composeRule.setContent {
            DownloadedSingleVideoPlaybackScreen(
                operationId = operationId,
                owner = owner,
                onBack = {},
                onFullscreen = {},
            )
        }
        composeRule.waitForIdle()

        composeRule.runOnIdle {
            assertEquals(operationId, owner.state.downloadedOperationId)
            assertEquals(
                VideoPlaybackFailure.Downloaded(DownloadedVideoPlaybackFailure.AssetMissing),
                owner.state.failure,
            )
            assertEquals(false, owner.state.userPlayIntent)
            assertEquals(0, engine.prepareCount)
            assertEquals(0, engine.playCount)
        }
        composeRule.onNodeWithText("本地视频文件已不存在。").assertExists()
    }

    @Test
    fun freshHostReconstructsDownloadedPlaybackFromParentOperationOnly() {
        val operationId = VideoDownloadOperationId("vdo_r43_fresh_host_0001")
        val hostGeneration = mutableIntStateOf(0)
        lateinit var navController: NavHostController
        composeRule.setContent {
            key(hostGeneration.intValue) {
                navController = rememberNavController()
                host(navController)
            }
        }

        val firstNavController = navController
        val firstEngine = RecordingEngine()
        val firstOwner = owner(firstEngine)
        composeRule.runOnIdle {
            navController.navigate(AppDestination.DownloadedVideoGraph.routeFor(operationId.value))
            seedParentOwner(navController, firstOwner)
        }
        composeRule.runOnIdle {
            assertEquals(operationId, firstOwner.state.downloadedOperationId)
            assertEquals(1, firstEngine.prepareCount)
        }

        composeRule.runOnIdle { hostGeneration.intValue++ }
        composeRule.waitForIdle()
        assertNotSame(firstNavController, navController)

        val freshEngine = RecordingEngine()
        val freshOwner = owner(freshEngine)
        composeRule.runOnIdle {
            navController.navigate(AppDestination.DownloadedVideoGraph.routeFor(operationId.value))
            seedParentOwner(navController, freshOwner)
        }
        composeRule.runOnIdle {
            assertNotSame(firstOwner, freshOwner)
            val parent = navController.getBackStackEntry(AppDestination.DownloadedVideoGraph.route)
            assertEquals(operationId.value, parent.arguments?.getString(AppDestination.DownloadedVideoGraph.operationIdArgument))
            assertSame(freshOwner, parentOwner(navController))
            assertEquals(operationId, freshOwner.state.downloadedOperationId)
            assertEquals(operationId, (freshOwner.state.preparedSource as VideoPlaybackPreparedSource.Downloaded).operationId)
            assertEquals(1, freshEngine.prepareCount)
        }
    }

    @Test
    fun productionLocalDownloadRouteRefreshesOnEntryCategoryReturnAndResumeWithoutPolling() {
        publish(1)
        val redraw = mutableIntStateOf(0)
        lateinit var navController: NavHostController
        composeRule.setContent {
            navController = rememberNavController()
            host(navController, Modifier.testTag("download-host-${redraw.intValue}"))
        }

        composeRule.runOnIdle { navController.navigate(AppDestination.LocalDownload.route) }
        composeRule.onNodeWithText("下载").performClick()
        composeRule.onNodeWithText("视频").performClick()
        awaitText("MV-1")

        publish(2)
        composeRule.onNodeWithText("歌曲").performClick()
        composeRule.onNodeWithText("视频").performClick()
        awaitText("MV-2")

        publish(3)
        composeRule.runOnIdle {
            val entry = navController.getBackStackEntry(AppDestination.LocalDownload.route)
            (entry.lifecycle as LifecycleRegistry).handleLifecycleEvent(Lifecycle.Event.ON_PAUSE)
            (entry.lifecycle as LifecycleRegistry).handleLifecycleEvent(Lifecycle.Event.ON_RESUME)
        }
        awaitText("MV-3")

        publish(4)
        composeRule.runOnIdle { redraw.intValue++ }
        composeRule.waitForIdle()
        composeRule.onNodeWithText("MV-4").assertDoesNotExist()
        composeRule.mainClock.advanceTimeBy(60_000L)
        composeRule.onNodeWithText("MV-4").assertDoesNotExist()
    }

    private fun tapBarePlaybackArea() {
        val playbackArea = composeRule.onNodeWithContentDescription("视频播放区域")
        val bounds = playbackArea.fetchSemanticsNode().boundsInRoot
        playbackArea.performTouchInput { click(Offset(bounds.width * 0.18f, bounds.height * 0.35f)) }
    }

    private fun settleComposeFrame() {
        composeRule.waitForIdle()
        composeRule.mainClock.advanceTimeByFrame()
        composeRule.waitForIdle()
    }

    private fun awaitText(text: String) {
        composeRule.waitUntil(timeoutMillis = 5_000L) {
            composeRule.onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty()
        }
    }

    private fun publish(index: Int) {
        val application = RuntimeEnvironment.getApplication()
        val operationId = VideoDownloadOperationId("vdo_r43_lifecycle_000$index")
        val videoRef = RemoteCatalogRef(RemoteCatalogProvider.Kugou, RemoteCatalogEntityKind.Video, "video-$index")
        val rendition = VideoDownloadRenditionIdentity(
            providerFamily = RemoteCatalogProvider.Kugou,
            codecFamily = "AVC_H264",
            providerTier = "hd",
            width = 1920,
            height = 1080,
            bitrate = 2_400_000L,
            declaredFileSize = 8L,
            providerHash = "provider-hash-$index",
            containerFamily = "mp4",
        )
        val identity = VideoDownloadIdentity(videoRef, rendition, expectedTotalBytes = 8L)
        val presentation = VideoDownloadPresentation("MV-$index", 123_000L)
        val attempt = VideoDownloadAttempt(
            operationId = operationId,
            managedVideoDownloadId = identity.managedVideoDownloadId,
            identity = identity,
            presentation = presentation,
            partialPath = "video_download/partials/${identity.managedVideoDownloadId}.part",
            phase = VideoDownloadAttemptPhase.Ready,
            updatedAtEpochMillis = index.toLong(),
        )
        val token = "r43lifecycle0000000$index"
        val publicationIntent = VideoDownloadPublicationIntent(
            managedVideoDownloadId = identity.managedVideoDownloadId,
            publicationToken = token,
            collectionUri = "content://media/external_primary/video/media",
            volumeName = "external_primary",
            relativePath = "Movies/Samoyed Music/Downloads/",
            pendingDisplayName = ".samoyed_pending_${token}.mp4",
            finalDisplayName = "MV-$index.mp4",
            containerFamily = "mp4",
            extension = "mp4",
            mimeType = "video/mp4",
            presentation = presentation,
            expectedTotalBytes = 8L,
        )
        val partial = File.createTempFile("r43-video-$index-", ".part", application.cacheDir).apply {
            writeBytes(ByteArray(8) { index.toByte() })
            deleteOnExit()
        }
        val publisher = MediaStoreVideoDownloadPublisher(application)
        val owned = publisher.createPending(publicationIntent)
        val copied = publisher.copyIntoPending(owned, partial)
        val published = publisher.finalizePending(owned, publicationIntent, copied)
        assertEquals(8L, copied)
        val completed = CompletedVideoDownload(
            operationId = operationId,
            managedVideoDownloadId = identity.managedVideoDownloadId,
            identity = identity,
            presentation = presentation,
            asset = published,
            completedAtEpochMillis = index.toLong(),
        )
        fixtureRepository.putAttempt(attempt)
        fixtureRepository.commitCompleted(attempt.managedVideoDownloadId, completed)
        val stateFile = VideoDownloadStorageLayout(application.noBackupFilesDir).stateFile
        requireNotNull(stateFile.parentFile).mkdirs()
        stateFile.writeText(requireNotNull(fixtureStateFile.payload))
        assertEquals(index, AtomicFileVideoDownloadRepository(application).loadState().completedById.size)
    }

    private fun seedParentOwner(navController: NavHostController, owner: VideoPlaybackSessionOwner) {
        val parent = navController.getBackStackEntry(AppDestination.DownloadedVideoGraph.route)
        val factory = object : ViewModelProvider.Factory {
            @Suppress("UNCHECKED_CAST")
            override fun <T : ViewModel> create(modelClass: Class<T>): T = owner as T
        }
        assertSame(owner, ViewModelProvider(parent, factory)[VideoPlaybackSessionOwner::class.java])
    }

    private fun parentOwner(navController: NavHostController): VideoPlaybackSessionOwner {
        val parent = navController.getBackStackEntry(AppDestination.DownloadedVideoGraph.route)
        return ViewModelProvider(parent)[VideoPlaybackSessionOwner::class.java]
    }

    private fun owner(
        engine: RecordingEngine,
        downloadedFailure: DownloadedVideoPlaybackFailure? = null,
    ): VideoPlaybackSessionOwner {
        val videoRef = RemoteCatalogRef(RemoteCatalogProvider.Kugou, RemoteCatalogEntityKind.Video, "same-video")
        val rendition = VideoDownloadRenditionIdentity(
            providerFamily = RemoteCatalogProvider.Kugou,
            codecFamily = "AVC_H264",
            providerTier = "hd",
            width = 1920,
            height = 1080,
            bitrate = 2_400_000L,
            declaredFileSize = 12_000_000L,
            providerHash = "provider-hash",
            containerFamily = "mp4",
        )
        return VideoPlaybackSessionOwner(
            engine = engine,
            sourceRepository = { error("Remote source resolution is forbidden") },
            pauseCanonicalAudio = {},
            requestScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate),
            downloadedResolver = DownloadedVideoPlaybackResolver { request ->
                if (downloadedFailure != null) {
                    return@DownloadedVideoPlaybackResolver DownloadedVideoPlaybackResolution.Failure(downloadedFailure)
                }
                val operationId = request.operationId
                DownloadedVideoPlaybackResolution.Ready(
                    VideoPlaybackPreparedSource.Downloaded(
                        operationId = operationId,
                        videoRef = videoRef,
                        contentUri = "content://media/external_primary/video/media/41",
                        mimeType = "video/mp4",
                        presentation = DownloadedVideoPlaybackPresentation(
                            operationId, videoRef, "Offline MV", 123_000L, rendition,
                        ),
                    ),
                )
            },
        )
    }

    @Composable
    private fun host(navController: NavHostController, modifier: Modifier = Modifier) {
        val searchHistory = remember { SearchHistoryStateOwner() }
        val loginOwner = remember { ProductionLoginStateOwner(emptyLoginOperations()) }
        val playerState = remember { FakePlayerController(emptyList()).state }
        val favoriteState = remember { FakeFavoriteUiState() }
        val playlistLibrary = remember { defaultStage1PlaylistLibraryState() }
        val localProjection = remember { emptyLocalProjectionOwner() }
        val downloadLibrary = remember { emptyDownloadLibrary() }
        val videoController = remember { FakeVideoPlaybackController() }
        KcpNavHost(
            navController = navController,
            searchHistoryStateOwner = searchHistory,
            selectedAccountBackend = KugouBackend.STANDARD,
            accountSessionState = AccountSessionState.LoggedOut,
            authState = ProductionAuthState.LoggedOut,
            cloudReadState = com.wenking.samoyedmusic.feature.cloud.provider.CloudReadState.LoginRequired,
            onCloudRefresh = {},
            productionLoginStateOwner = loginOwner,
            playerState = playerState,
            lyricsState = PlayerLyricsLoadState.Idle,
            favoriteState = favoriteState,
            playlistLibrary = playlistLibrary,
            localLibraryProjectionOwner = localProjection,
            downloadLibrary = downloadLibrary,
            videoController = videoController,
            onPauseCanonicalAudio = {},
            onVideoShare = {},
            onPlayerPlayQueue = { _, _ -> },
            onCloudPlayQueue = { _, _ -> },
            onDiscoverPlayQueue = { _, _ -> },
            onCloudQueueNext = {},
            onPlayerQueueNext = {},
            onPlayerPlayQueueEntries = { _, _ -> },
            onPlayerQueueNextEntries = {},
            onLocalPlayQueue = { _, _ -> },
            onLocalQueueNext = {},
            onPlayerPlayPause = {},
            onPlayerPrevious = {},
            onPlayerNext = {},
            onPlayerRepeat = {},
            onPlayerSeek = {},
            onPlayerQueue = {},
            onPlayerMore = { _, _, _ -> },
            onSongActionRequest = {},
            onAddToPlaylist = {},
            onCreatePlaylist = {},
            onCollectionSearchActiveChange = {},
            onDiscoverHeroTarget = {},
            onLoginRequested = {},
            onLoginCancelled = {},
            onLogout = {},
            modifier = modifier,
        )
    }

    private fun emptyLoginOperations(): ProductionLoginOperations = Proxy.newProxyInstance(
        ProductionLoginOperations::class.java.classLoader,
        arrayOf(ProductionLoginOperations::class.java),
    ) { _, method, _ -> error("Unexpected login operation: ${method.name}") } as ProductionLoginOperations

    private fun emptyLocalProjectionOwner(): LocalLibraryProjectionOwner {
        val repository = Proxy.newProxyInstance(
            LocalImportRepository::class.java.classLoader,
            arrayOf(LocalImportRepository::class.java),
        ) { _, method, _ ->
            when (method.name) {
                "listImported" -> emptyList<Any>()
                else -> error("Unexpected local repository access: ${method.name}")
            }
        } as LocalImportRepository
        return LocalLibraryProjectionOwner(
            repository = repository,
            permissionGranted = { true },
            contentLocation = { "content://media/external_primary/audio/media/${it.mediaStoreId}" },
            ioDispatcher = Dispatchers.Unconfined,
            requestScope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined),
        )
    }

    private fun emptyDownloadLibrary(): ProductionDownloadLibrary = Proxy.newProxyInstance(
        ProductionDownloadLibrary::class.java.classLoader,
        arrayOf(ProductionDownloadLibrary::class.java),
    ) { proxy, method, args ->
        when (method.name) {
            "getDownloadedTracks", "getDownloadedVideos", "getActiveDownloads" -> emptyList<Any>()
            "isRootReady" -> true
            "hashCode" -> 0
            "equals" -> proxy === args?.firstOrNull()
            "toString" -> "EmptyProductionDownloadLibrary"
            else -> error("Unexpected download library access: ${method.name}")
        }
    } as ProductionDownloadLibrary

    private class RecordingEngine : VideoPlaybackEngine {
        var prepareCount = 0
        var playCount = 0
        val preparedSources = mutableListOf<VideoPlaybackPreparedSource>()
        override val currentPositionMs: Long = 0L
        override fun prepare(source: VideoPlaybackPreparedSource, startPositionMs: Long, mediaGeneration: VideoPlaybackMediaGeneration) {
            prepareCount++
            preparedSources += source
        }
        override fun play() { playCount++ }
        override fun pause() = Unit
        override fun seekTo(positionMs: Long) = Unit
        override fun clear() = Unit
        override fun release() = Unit
        override fun setListener(listener: VideoPlaybackEngineListener) = Unit
    }

    private class MemoryStateFile : VideoDownloadStateFile {
        var payload: String? = null
        override fun read(): String? = payload
        override fun write(payload: String) { this.payload = payload }
    }
}
