package com.wenking.samoyedmusic.feature.video.download

import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.wenking.samoyedmusic.core.remote.KugouBackend
import com.wenking.samoyedmusic.feature.video.*
import com.wenking.samoyedmusic.feature.video.download.LiteVideoDownloadProductionTest.Runtime
import com.wenking.samoyedmusic.feature.video.download.LiteVideoDownloadProductionTest.Wire
import kotlinx.coroutines.*
import org.junit.After
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class LiteVideoDownloadUiTest {
    @get:Rule val compose = createComposeRule()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    @After fun close() { scope.cancel() }

    @Test
    fun sharedLiteScreenDownloadAndHdChooserClickAdmitThroughSharedCoordinator() {
        val repository = AtomicFileVideoDownloadRepository(MemoryVideoDownloadStateFile())
        val wire = Wire()
        val adapter = wire.adapter(Dispatchers.Unconfined)
        val runtime = Runtime(repository, adapter)
        val owner = downloadOwner(runtime, adapter)
        screen(owner)
        compose.waitUntil(5_000) { owner.state.phase == VideoDownloadProductPhase.Available }
        compose.onNodeWithText("下载").performClick()
        compose.onNodeWithText("标清").assertIsNotEnabled()
        compose.onNodeWithText("高清").assertIsNotEnabled()
        compose.onNodeWithText("蓝光").assertIsNotEnabled()
        compose.onNodeWithText("下载").assertIsNotEnabled()
        compose.onNodeWithText("超清").performClick()
        compose.onNodeWithText("超清").assertIsSelected()
        compose.onNodeWithText("下载").assertIsEnabled().performScrollTo().performClick()
        compose.runOnIdle {
            assertEquals("phase=${owner.state.phase}; diagnostic=${owner.state.diagnostic}; requests=${wire.requests.size}", 1, runtime.scheduled.size)
            val attempt = repository.loadState().activeAttemptsById.values.single()
            assertEquals(KugouBackend.LITE, attempt.identity.rendition.backend)
            assertEquals(LiteVideoDownloadProductionTest.HASH, attempt.identity.rendition.providerHash)
            assertEquals(listOf(attempt.operationId), runtime.scheduled)
        }
    }

    @Test
    fun deniedHdRemainsVisibleAndCannotSubmit() {
        val repository = AtomicFileVideoDownloadRepository(MemoryVideoDownloadStateFile())
        val adapter = Wire().apply { denied = true }.adapter(Dispatchers.Unconfined)
        val runtime = Runtime(repository, adapter)
        val owner = downloadOwner(runtime, adapter)
        screen(owner)
        compose.waitUntil(5_000) { owner.state.phase == VideoDownloadProductPhase.Available }
        compose.onNodeWithText("下载").performClick()
        compose.onNodeWithText("超清").assertIsNotEnabled()
        compose.onNodeWithText("版权限制，无法下载").assertExists()
        compose.onNodeWithText("下载").assertIsNotEnabled()
        compose.runOnIdle {
            assertTrue(runtime.scheduled.isEmpty())
            assertTrue(repository.loadState().activeAttemptsById.isEmpty())
        }
    }

    @Test
    fun initialAndSubmissionTransportFailuresCanRetryOnTheSameSharedScreen() {
        val repository = AtomicFileVideoDownloadRepository(MemoryVideoDownloadStateFile())
        val wire = Wire().apply { failTransport = true }
        val adapter = wire.adapter(Dispatchers.Unconfined)
        val runtime = Runtime(repository, adapter)
        val owner = downloadOwner(runtime, adapter)
        screen(owner)
        compose.waitUntil(5_000) { owner.state.phase == VideoDownloadProductPhase.Error }
        wire.failTransport = false
        compose.onNodeWithText("重试下载").performClick()
        compose.waitUntil(5_000) { owner.state.phase == VideoDownloadProductPhase.Available }
        compose.onNodeWithText("下载").performClick()
        compose.onNodeWithText("超清").performClick()
        wire.failTransport = true
        compose.onNodeWithText("下载").assertIsEnabled().performScrollTo().performClick()
        compose.waitUntil(5_000) { owner.state.phase == VideoDownloadProductPhase.Error }
        assertTrue(runtime.scheduled.isEmpty())
        wire.failTransport = false
        compose.onNodeWithText("重试下载").performClick()
        compose.waitUntil(5_000) { owner.state.phase == VideoDownloadProductPhase.Available }
        compose.onNodeWithText("下载").performClick()
        compose.onNodeWithText("超清").performClick()
        compose.onNodeWithText("下载").assertIsEnabled().performScrollTo().performClick()
        compose.waitUntil(5_000) { runtime.scheduled.size == 1 || owner.state.phase == VideoDownloadProductPhase.Error }
        compose.runOnIdle { assertEquals(owner.state.diagnostic, 1, runtime.scheduled.size) }
    }

    private fun downloadOwner(runtime: Runtime, adapter: LiteVideoDownloadRepository) = VideoDownloadProductOwner(
        VideoRelationRepository { error("Lite UI cannot load Standard relations") }, runtime,
        requestScope = scope, pollingIntervalMillis = null, backend = KugouBackend.LITE,
        liteDownloads = adapter, liteSearchMvHash = LiteVideoDownloadProductionTest.SEARCH_HASH,
    )

    private fun screen(downloads: VideoDownloadProductOwner) {
        val video = LiteVideoDownloadProductionTest.VIDEO
        val playback = VideoPlaybackSessionOwner(
            engine = object : VideoPlaybackEngine {
                override val currentPositionMs = 0L
                override fun prepare(source: VideoPlaybackPreparedSource, startPositionMs: Long, mediaGeneration: VideoPlaybackMediaGeneration) = error("No media is prepared in this UI test")
                override fun play() = Unit
                override fun pause() = Unit
                override fun seekTo(positionMs: Long) = Unit
                override fun release() = Unit
            },
            sourceRepository = VideoSourceRepository { VideoSourceResolutionResult.Failure(VideoSourceResolutionFailure.InvalidResponse) },
            pauseCanonicalAudio = {}, requestScope = scope, positionProjectionScope = scope,
        )
        compose.setContent {
            RemoteSingleVideoPlaybackScreen(
                request = RemoteVideoRouteRequest(video.remoteRef, null), owner = playback,
                downloadOwner = downloads, relationRepository = VideoRelationRepository { error("No Standard lookup") },
                entryResolutionOverride = RemoteVideoEntryResolution.Ready(video, emptyList()),
                onBack = {}, onFullscreen = {}, isFavorite = false, onFavoriteToggle = {}, onShare = {}, onVideoDownloadScheduled = {},
            )
        }
    }
}
