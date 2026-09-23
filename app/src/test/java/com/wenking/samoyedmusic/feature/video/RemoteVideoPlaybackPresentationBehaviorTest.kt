package com.wenking.samoyedmusic.feature.video

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.click
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTouchInput
import com.wenking.samoyedmusic.core.model.RemoteCatalogEntityKind
import com.wenking.samoyedmusic.core.model.RemoteCatalogProvider
import com.wenking.samoyedmusic.core.model.RemoteCatalogRef
import com.wenking.samoyedmusic.core.model.Video
import com.wenking.samoyedmusic.core.model.VideoRendition
import com.wenking.samoyedmusic.core.navigation.remoteVideoSharePayload
import com.wenking.samoyedmusic.feature.player.FakeFavoriteUiState
import com.wenking.samoyedmusic.feature.video.download.VideoDownloadOperationId
import com.wenking.samoyedmusic.feature.video.download.VideoDownloadProductPhase
import com.wenking.samoyedmusic.feature.video.download.VideoDownloadProductProgress
import com.wenking.samoyedmusic.feature.video.download.VideoDownloadProductState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.yield
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w1280dp-h800dp")
class RemoteVideoPlaybackPresentationBehaviorTest {
    @get:Rule val composeRule = createComposeRule()

    @Test
    fun metadataActionsKeepFavoriteDownloadShareOrderAndDispatchCanonicalActions() {
        val video = video()
        var favorite = 0
        var download = 0
        var share = 0
        composeRule.setContent {
            RemoteVideoMetadataActions(
                video = video,
                isFavorite = false,
                onFavoriteToggle = { favorite++ },
                downloadLabel = "下载",
                downloadEnabled = true,
                onDownload = { download++ },
                onShare = { share++ },
                modifier = Modifier.fillMaxSize(),
            )
        }

        composeRule.onNodeWithText("Canonical MV").assertExists()
        composeRule.onNodeWithText("Canonical Artist").assertExists()
        val favoriteBounds = composeRule.onNodeWithContentDescription("收藏视频").fetchSemanticsNode().boundsInRoot
        val downloadBounds = composeRule.onNodeWithContentDescription("下载视频").fetchSemanticsNode().boundsInRoot
        val shareBounds = composeRule.onNodeWithContentDescription("分享视频").fetchSemanticsNode().boundsInRoot
        assertTrue(favoriteBounds.left < downloadBounds.left)
        assertTrue(downloadBounds.left < shareBounds.left)

        composeRule.onNodeWithContentDescription("收藏视频").performClick()
        composeRule.onNodeWithContentDescription("下载视频").performClick()
        composeRule.onNodeWithContentDescription("分享视频").performClick()
        composeRule.runOnIdle {
            assertEquals(1, favorite)
            assertEquals(1, download)
            assertEquals(1, share)
        }
    }

    @Test
    fun timelineDragStateShieldsActiveThumbFromOwnerTicks_thenReturnsToOwnerTruth() {
        val drag = RemoteVideoTimelineDragState()

        assertEquals(10_000L, drag.displayedPosition(ownerPositionMs = 10_000L))
        drag.onDragValue(60_000L)
        assertEquals(60_000L, drag.displayedPosition(ownerPositionMs = 10_000L))
        assertEquals(60_000L, drag.displayedPosition(ownerPositionMs = 35_000L))

        drag.finishDrag()
        assertEquals(35_000L, drag.displayedPosition(ownerPositionMs = 35_000L))
    }

    @Test
    fun p5DownloadStatusSurfaceMapsProductStatesToOnlyValidControls() {
        var state by mutableStateOf(
            VideoDownloadProductState(
                phase = VideoDownloadProductPhase.Downloading,
                operationId = VideoDownloadOperationId("vdo_1234567890123456"),
                progress = VideoDownloadProductProgress(
                    bytesStored = 25L,
                    expectedTotalBytes = 100L,
                    fraction = 0.25f,
                ),
            ),
        )
        var pause = 0
        var resume = 0
        var retryStart = 0
        var cancel = 0
        composeRule.setContent {
            RemoteVideoDownloadStatusSurface(
                state = state,
                onPause = { pause++ },
                onResume = { resume++ },
                onRetryStart = { retryStart++ },
                onCancel = { cancel++ },
                modifier = Modifier.fillMaxSize(),
            )
        }

        composeRule.onNodeWithText("正在下载").assertExists()
        composeRule.onNodeWithText("25 B / 100 B").assertExists()
        composeRule.onNodeWithText("暂停").performClick()
        composeRule.onNodeWithText("取消").performClick()
        composeRule.runOnIdle {
            assertEquals(1, pause)
            assertEquals(1, cancel)
            state = state.copy(phase = VideoDownloadProductPhase.Paused)
        }

        composeRule.onNodeWithText("下载已暂停").assertExists()
        composeRule.onNodeWithText("继续").performClick()
        composeRule.runOnIdle {
            assertEquals(1, resume)
            state = state.copy(phase = VideoDownloadProductPhase.ResumeScheduled)
        }
        composeRule.onNodeWithText("正在恢复下载…").assertExists()
        composeRule.onNodeWithText("继续").assertDoesNotExist()
        composeRule.onNodeWithText("取消").assertExists()
        composeRule.runOnIdle {
            state = state.copy(phase = VideoDownloadProductPhase.StartRejected, detail = "系统暂时无法启动下载，请重试。")
        }

        composeRule.onNodeWithText("重试").performClick()
        composeRule.runOnIdle {
            assertEquals(1, retryStart)
            state = state.copy(phase = VideoDownloadProductPhase.ResumeRejected, detail = "系统暂时无法恢复下载，请重试。")
        }
        composeRule.onNodeWithText("继续").performClick()
        composeRule.runOnIdle {
            assertEquals(2, resume)
            state = state.copy(phase = VideoDownloadProductPhase.CleanupRequired, detail = "下载清理尚未完成。")
        }
        composeRule.onNodeWithText("下载需要清理").assertExists()
        composeRule.onNodeWithText("继续").assertDoesNotExist()
        composeRule.onNodeWithText("取消").assertDoesNotExist()
        composeRule.runOnIdle {
            state = state.copy(phase = VideoDownloadProductPhase.Error, detail = "视频下载遇到错误。")
        }
        composeRule.onNodeWithText("下载遇到问题").assertExists()
        composeRule.onNodeWithText("取消").assertDoesNotExist()
        composeRule.runOnIdle {
            state = state.copy(phase = VideoDownloadProductPhase.Ambiguous, detail = "发现多个当前视频下载操作，已停止自动选择。")
        }

        composeRule.onNodeWithText("下载状态不可用").assertExists()
        composeRule.onNodeWithText("暂停").assertDoesNotExist()
        composeRule.onNodeWithText("继续").assertDoesNotExist()
        composeRule.onNodeWithText("取消").assertDoesNotExist()

        composeRule.runOnIdle {
            state = state.copy(phase = VideoDownloadProductPhase.Downloaded, detail = null)
        }
        composeRule.onNodeWithText("已下载").assertExists()
        composeRule.onNodeWithText("离线播放").assertDoesNotExist()
        composeRule.onNodeWithText("25 B / 100 B").assertDoesNotExist()
        composeRule.runOnIdle {
            state = state.copy(phase = VideoDownloadProductPhase.Available, progress = null)
        }
        composeRule.onNodeWithText("已下载").assertDoesNotExist()
    }

    @Test
    fun p5DownloadStatusSurfaceKeepsPendingAndUnknownProgressTruthful() {
        var state by mutableStateOf(VideoDownloadProductState(phase = VideoDownloadProductPhase.Ready))
        composeRule.setContent {
            RemoteVideoDownloadStatusSurface(
                state = state,
                onPause = {},
                onResume = {},
                onRetryStart = {},
                onCancel = {},
                modifier = Modifier.fillMaxSize(),
            )
        }

        composeRule.onNodeWithText("等待下载").assertExists()
        composeRule.runOnIdle {
            state = state.copy(phase = VideoDownloadProductPhase.Resolving)
        }
        composeRule.onNodeWithText("正在准备下载…").assertExists()
        composeRule.runOnIdle {
            state = state.copy(
                phase = VideoDownloadProductPhase.Downloading,
                progress = VideoDownloadProductProgress(bytesStored = 2_048L),
            )
        }
        composeRule.onNodeWithText("2 KB").assertExists()
        composeRule.onNodeWithText("%", substring = true).assertDoesNotExist()
    }

    @Test
    fun inFrameControlsDispatchPlaySeekAndFullscreenWithTruthfulTimeline() {
        val video = video(durationMs = 120_000L)
        val selected = rendition(video.remoteRef, 720, "hash-prepared")
        var play = 0
        var pause = 0
        var seekTarget = -1L
        var fullscreen = 0
        var playIntent by mutableStateOf(false)
        composeRule.setContent {
            Box(Modifier.fillMaxSize()) {
                RemoteVideoFrameControls(
                    state = VideoPlaybackSessionState(
                        video = video,
                        availableRenditions = listOf(selected),
                        selectedRendition = selected,
                        preparedSource = VideoPlaybackPreparedSource.Remote(
                            ResolvedVideoSource(
                                videoRef = video.remoteRef,
                                rendition = selected,
                                primaryUrl = "https://example.invalid/video.mp4",
                                backupUrls = emptyList(),
                                expectedFileSize = null,
                                containerFamily = "mp4",
                            ),
                        ),
                        positionMs = 30_000L,
                        userPlayIntent = playIntent,
                        phase = VideoPlaybackPhase.Paused,
                    ),
                    onPlay = {
                        play++
                        playIntent = true
                    },
                    onPause = {
                        pause++
                        playIntent = false
                    },
                    onSeek = { seekTarget = it },
                    onFullscreen = { fullscreen++ },
                    modifier = Modifier.fillMaxSize(),
                )
            }
        }

        composeRule.onNodeWithContentDescription("播放视频").performClick()
        composeRule.onNodeWithContentDescription("暂停视频").performClick()
        composeRule.onNodeWithContentDescription("视频播放进度")
            .performSemanticsAction(SemanticsActions.SetProgress) { setProgress -> setProgress(60_000f) }
        composeRule.onNodeWithContentDescription("进入全屏").performClick()
        composeRule.runOnIdle {
            assertEquals(1, play)
            assertEquals(1, pause)
            assertEquals(60_000L, seekTarget)
            assertEquals(1, fullscreen)
        }
        composeRule.onNodeWithText("0:30").assertExists()
        composeRule.onNodeWithText("2:00").assertExists()
    }

    @Test
    fun singleFrameAutoHidesAndBareTapRevealsForAFreshInterval() {
        runBlocking {
            val fixture = fullscreenFixture(this)
            yield()
            composeRule.mainClock.autoAdvance = false
            showSingleFrame(fixture)
            composeRule.onNodeWithContentDescription("暂停视频").assertExists()

            composeRule.mainClock.advanceTimeBy(2_900L)
            composeRule.waitForIdle()
            composeRule.onNodeWithContentDescription("暂停视频").assertDoesNotExist()
            val before = fixture.owner.state
            tapSingleBarePlaybackArea()
            settleComposeFrame()
            composeRule.onNodeWithContentDescription("暂停视频").assertExists()
            assertPlaybackAuthorityUnchanged(before, fixture.owner.state)

            composeRule.mainClock.advanceTimeBy(2_700L)
            composeRule.waitForIdle()
            composeRule.onNodeWithContentDescription("暂停视频").assertExists()
            composeRule.mainClock.advanceTimeBy(200L)
            composeRule.waitForIdle()
            composeRule.onNodeWithContentDescription("暂停视频").assertDoesNotExist()
        }
    }

    @Test
    fun singleFrameVisibleBareTapHidesWithoutChangingPlaybackAuthority() {
        runBlocking {
            val fixture = fullscreenFixture(this)
            yield()
            composeRule.mainClock.autoAdvance = false
            showSingleFrame(fixture)
            val before = fixture.owner.state
            tapSingleBarePlaybackArea()
            settleComposeFrame()
            composeRule.onNodeWithContentDescription("暂停视频").assertDoesNotExist()
            assertPlaybackAuthorityUnchanged(before, fixture.owner.state)
        }
    }

    @Test
    fun singleFramePausedControlsStayVisibleAcrossBareTapAndInactivity() {
        runBlocking {
            val fixture = fullscreenFixture(this)
            yield()
            fixture.owner.pause()
            composeRule.mainClock.autoAdvance = false
            showSingleFrame(fixture)
            composeRule.onNodeWithContentDescription("播放视频").assertExists()
            composeRule.mainClock.advanceTimeBy(4_000L)
            composeRule.waitForIdle()
            composeRule.onNodeWithContentDescription("播放视频").assertExists()
            tapSingleBarePlaybackArea()
            settleComposeFrame()
            composeRule.mainClock.advanceTimeBy(4_000L)
            composeRule.waitForIdle()
            composeRule.onNodeWithContentDescription("播放视频").assertExists()
            assertEquals(VideoPlaybackPhase.Paused, fixture.owner.state.phase)
            assertFalse(fixture.owner.state.userPlayIntent)
        }
    }

    @Test
    fun singleFramePlayPauseChildrenDispatchOnceAndRestartVisibleInterval() {
        runBlocking {
            val fixture = fullscreenFixture(this)
            yield()
            composeRule.mainClock.autoAdvance = false
            showSingleFrame(fixture)
            val pauseBefore = fixture.engine.pauseCalls
            composeRule.onNodeWithContentDescription("暂停视频").performClick()
            settleComposeFrame()
            assertEquals(pauseBefore + 1, fixture.engine.pauseCalls)
            composeRule.onNodeWithContentDescription("播放视频").assertExists()
            composeRule.mainClock.advanceTimeBy(4_000L)
            composeRule.waitForIdle()
            composeRule.onNodeWithContentDescription("播放视频").assertExists()

            val playBefore = fixture.engine.playCalls
            composeRule.onNodeWithContentDescription("播放视频").performClick()
            settleComposeFrame()
            assertEquals(playBefore + 1, fixture.engine.playCalls)
            composeRule.onNodeWithContentDescription("暂停视频").assertExists()
            composeRule.mainClock.advanceTimeBy(2_700L)
            composeRule.waitForIdle()
            composeRule.onNodeWithContentDescription("暂停视频").assertExists()
            composeRule.mainClock.advanceTimeBy(200L)
            composeRule.waitForIdle()
            composeRule.onNodeWithContentDescription("暂停视频").assertDoesNotExist()
        }
    }

    @Test
    fun singleFrameSliderSeekKeepsOwnerTruthAndRestartsInactivity() {
        runBlocking {
            val fixture = fullscreenFixture(this)
            yield()
            composeRule.mainClock.autoAdvance = false
            showSingleFrame(fixture)
            val preparedBefore = fixture.owner.state.preparedSource
            composeRule.mainClock.advanceTimeBy(2_600L)
            composeRule.onNodeWithContentDescription("视频播放进度")
                .performSemanticsAction(SemanticsActions.SetProgress) { it(60_000f) }
            settleComposeFrame()
            assertEquals(60_000L, fixture.owner.state.positionMs)
            assertEquals(60_000L, fixture.engine.currentPositionMs)
            assertEquals(preparedBefore, fixture.owner.state.preparedSource)
            composeRule.onNodeWithText("1:00").assertExists()
            composeRule.onNodeWithContentDescription("暂停视频").assertExists()
            composeRule.mainClock.advanceTimeBy(400L)
            composeRule.waitForIdle()
            composeRule.onNodeWithContentDescription("暂停视频").assertExists()
            composeRule.mainClock.advanceTimeBy(2_500L)
            composeRule.waitForIdle()
            composeRule.onNodeWithContentDescription("暂停视频").assertDoesNotExist()
        }
    }

    @Test
    fun singleFrameFullscreenChildDispatchesOnceWithoutBareToggle() {
        runBlocking {
            val fixture = fullscreenFixture(this)
            yield()
            var fullscreen = 0
            composeRule.mainClock.autoAdvance = false
            showSingleFrame(fixture) { fullscreen++ }
            composeRule.onNodeWithContentDescription("进入全屏").performClick()
            settleComposeFrame()
            assertEquals(1, fullscreen)
            composeRule.onNodeWithContentDescription("暂停视频").assertExists()
            composeRule.mainClock.advanceTimeBy(2_900L)
            composeRule.waitForIdle()
            composeRule.onNodeWithContentDescription("暂停视频").assertDoesNotExist()
        }
    }

    @Test
    fun p5EndedPlayIsDisabledWhilePausedPlayRemainsActionable() {
        val video = video(durationMs = 120_000L)
        val selected = rendition(video.remoteRef, 720, "hash-ended-p5")
        val prepared = VideoPlaybackPreparedSource.Remote(
            ResolvedVideoSource(
                videoRef = video.remoteRef,
                rendition = selected,
                primaryUrl = "https://example.invalid/video.mp4",
                backupUrls = emptyList(),
                expectedFileSize = null,
                containerFamily = "mp4",
            ),
        )
        var phase by mutableStateOf(VideoPlaybackPhase.Ended)
        var play = 0
        composeRule.setContent {
            RemoteVideoFrameControls(
                state = VideoPlaybackSessionState(
                    video = video,
                    availableRenditions = listOf(selected),
                    selectedRendition = selected,
                    preparedSource = prepared,
                    userPlayIntent = false,
                    phase = phase,
                ),
                onPlay = { play++ },
                onPause = {},
                onSeek = {},
                onFullscreen = {},
                modifier = Modifier.fillMaxSize(),
            )
        }

        composeRule.onNodeWithContentDescription("播放视频").assertIsNotEnabled().performTouchInput { click() }
        composeRule.runOnIdle {
            assertEquals(0, play)
            phase = VideoPlaybackPhase.Paused
        }
        composeRule.onNodeWithContentDescription("播放视频").assertIsEnabled().performClick()
        composeRule.runOnIdle { assertEquals(1, play) }
    }

    @Test
    fun fullscreenChromeUsesRealFavoriteAndRenditionSelectionAuthority() {
        val video = video()
        val low = rendition(video.remoteRef, 720, "hash-720")
        val high = rendition(video.remoteRef, 1080, "hash-1080")
        val favoriteState = FakeFavoriteUiState().apply { toggleVideo(video) }
        var back = 0
        var playPause = 0
        var selected: VideoRendition? = null
        composeRule.setContent {
            RemoteFullscreenChrome(
                video = video,
                state = VideoPlaybackSessionState(
                    video = video,
                    availableRenditions = listOf(low, high),
                    selectedRendition = low,
                    preparedSource = VideoPlaybackPreparedSource.Remote(
                        ResolvedVideoSource(
                            videoRef = video.remoteRef,
                            rendition = low,
                            primaryUrl = "https://fsmvpc.kugou.com/${low.providerHash}.mp4",
                            backupUrls = emptyList(),
                            expectedFileSize = null,
                            containerFamily = "mp4",
                        ),
                    ),
                    positionMs = 15_000L,
                    userPlayIntent = true,
                    phase = VideoPlaybackPhase.Playing,
                ),
                isFavorite = favoriteState.isVideoFavorite(video),
                onBack = { back++ },
                onFavoriteToggle = { favoriteState.toggleVideo(video) },
                onPlayPause = { playPause++ },
                onSeek = {},
                onQualitySelected = { selected = it },
                modifier = Modifier.fillMaxSize(),
            )
        }

        composeRule.onNodeWithText("Canonical MV").assertExists()
        composeRule.onNodeWithText("Canonical Artist").assertExists()
        composeRule.onNodeWithText("0:15").assertExists()
        composeRule.onNodeWithText("3:04").assertExists()
        composeRule.onNodeWithContentDescription("退出全屏").performClick()
        composeRule.onNodeWithContentDescription("暂停视频").performClick()
        composeRule.onNodeWithContentDescription("已收藏视频").performClick()
        composeRule.onNodeWithText("720P").performClick()
        composeRule.onNodeWithText("1080P").performClick()
        composeRule.runOnIdle {
            assertEquals(1, back)
            assertEquals(1, playPause)
            assertFalse(favoriteState.isVideoFavorite(video))
            assertEquals(high, selected)
        }
    }

    @Test
    fun p6EndedPlayIsDisabledWhilePausedPlayRemainsActionable() {
        val video = video()
        val selected = rendition(video.remoteRef, 720, "hash-ended-p6")
        val prepared = VideoPlaybackPreparedSource.Remote(
            ResolvedVideoSource(
                videoRef = video.remoteRef,
                rendition = selected,
                primaryUrl = "https://example.invalid/video.mp4",
                backupUrls = emptyList(),
                expectedFileSize = null,
                containerFamily = "mp4",
            ),
        )
        var phase by mutableStateOf(VideoPlaybackPhase.Ended)
        var playPause = 0
        composeRule.setContent {
            RemoteFullscreenChrome(
                video = video,
                state = VideoPlaybackSessionState(
                    video = video,
                    availableRenditions = listOf(selected),
                    selectedRendition = selected,
                    preparedSource = prepared,
                    userPlayIntent = false,
                    phase = phase,
                ),
                isFavorite = false,
                onBack = {},
                onFavoriteToggle = {},
                onPlayPause = { playPause++ },
                onSeek = {},
                onQualitySelected = {},
                modifier = Modifier.fillMaxSize(),
            )
        }

        composeRule.onNodeWithContentDescription("播放视频").assertIsNotEnabled().performTouchInput { click() }
        composeRule.runOnIdle {
            assertEquals(0, playPause)
            phase = VideoPlaybackPhase.Paused
        }
        composeRule.onNodeWithContentDescription("播放视频").assertIsEnabled().performClick()
        composeRule.runOnIdle { assertEquals(1, playPause) }
    }

    @Test
    fun p5PlayerFrameShowsExplicitLoadingAndEntryErrorStates() {
        val owner = VideoPlaybackSessionOwner(
            engine = PresentationEngine(),
            sourceRepository = VideoSourceRepository { error("not used") },
            pauseCanonicalAudio = {},
        )
        var resolution by mutableStateOf<RemoteVideoEntryResolution?>(null)
        composeRule.setContent {
            RemoteVideoPlayerFrame(
                owner = owner,
                resolution = resolution,
                displayVideo = null,
                onFullscreen = {},
                modifier = Modifier.fillMaxSize(),
            )
        }

        composeRule.onNodeWithText("正在加载视频…").assertExists()
        composeRule.runOnIdle { resolution = RemoteVideoEntryResolution.Unavailable }
        composeRule.onNodeWithText("该视频暂时无法播放。").assertExists()
    }

    @Test
    fun playbackFailuresHaveExplicitTruthfulPresentationLabels() {
        assertEquals(
            "视频源暂时不可用。",
            remoteVideoFailureLabel(
                VideoPlaybackFailure.SourceResolution(
                    VideoSourceResolutionFailure.SourceUnavailable(providerCode = null, providerMessage = null),
                ),
            ),
        )
        assertEquals("没有可播放的视频清晰度。", remoteVideoFailureLabel(VideoPlaybackFailure.NoSupportedRendition))
        assertEquals("视频源未通过播放安全检查。", remoteVideoFailureLabel(VideoPlaybackFailure.TransportPolicyRejected))
        assertEquals("视频播放失败。", remoteVideoFailureLabel(VideoPlaybackFailure.PlayerFailure("boom")))
    }

    @Test
    fun canonicalFavoriteMembershipUsesVideoRefIdentityWithoutLegacyConversion() {
        val video = video()
        val sameIdentity = video.copy(title = "Same canonical identity")
        val favoriteState = FakeFavoriteUiState()

        favoriteState.toggleVideo(video)
        assertTrue(favoriteState.isVideoFavorite(video))
        assertTrue(favoriteState.isVideoFavorite(sameIdentity))

        favoriteState.toggleVideo(sameIdentity)
        assertFalse(favoriteState.isVideoFavorite(video))
    }

    @Test
    fun fullscreenControlsAutoHideWhilePlayingAndTapRevealsThem() {
        runBlocking {
            val fixture = fullscreenFixture(this)
            yield()
            assertEquals(VideoPlaybackPhase.Playing, fixture.owner.state.phase)

            composeRule.mainClock.autoAdvance = false
            composeRule.setContent {
                RemoteFullscreenVideoPlaybackScreen(
                    owner = fixture.owner,
                    onBack = {},
                    isFavorite = false,
                    onFavoriteToggle = {},
                )
            }
            composeRule.onNodeWithContentDescription("暂停视频").assertExists()

            composeRule.mainClock.advanceTimeBy(2_900L)
            composeRule.waitForIdle()
            composeRule.onNodeWithContentDescription("暂停视频").assertDoesNotExist()

            composeRule.onNodeWithContentDescription("视频播放区域").performClick()
            composeRule.waitForIdle()
            composeRule.mainClock.advanceTimeByFrame()
            composeRule.waitForIdle()
            composeRule.onNodeWithContentDescription("暂停视频").assertExists()
            assertEquals(VideoPlaybackPhase.Playing, fixture.owner.state.phase)

            composeRule.mainClock.advanceTimeBy(2_700L)
            composeRule.waitForIdle()
            composeRule.onNodeWithContentDescription("暂停视频").assertExists()
            composeRule.mainClock.advanceTimeBy(200L)
            composeRule.waitForIdle()
            composeRule.onNodeWithContentDescription("暂停视频").assertDoesNotExist()
        }
    }

    @Test
    fun fullscreenVisibleBareTapHidesImmediatelyWithoutMutatingPlaybackAuthority() {
        runBlocking {
            val fixture = fullscreenFixture(this)
            yield()
            composeRule.mainClock.autoAdvance = false
            composeRule.setContent {
                RemoteFullscreenVideoPlaybackScreen(
                    owner = fixture.owner,
                    onBack = {},
                    isFavorite = false,
                    onFavoriteToggle = {},
                )
            }
            composeRule.waitForIdle()
            val before = fixture.owner.state

            tapFullscreenBarePlaybackArea()
            settleComposeFrame()
            composeRule.onNodeWithContentDescription("暂停视频").assertDoesNotExist()
            assertEquals(before.phase, fixture.owner.state.phase)
            assertEquals(before.userPlayIntent, fixture.owner.state.userPlayIntent)
            assertEquals(before.positionMs, fixture.owner.state.positionMs)
            assertEquals(before.selectedRendition, fixture.owner.state.selectedRendition)
            assertEquals(before.preparedSource, fixture.owner.state.preparedSource)

            composeRule.onNodeWithContentDescription("视频播放区域").performClick()
            settleComposeFrame()
            composeRule.onNodeWithContentDescription("暂停视频").assertExists()
            assertEquals(before.phase, fixture.owner.state.phase)
            assertEquals(before.userPlayIntent, fixture.owner.state.userPlayIntent)
            assertEquals(before.positionMs, fixture.owner.state.positionMs)
            assertEquals(before.selectedRendition, fixture.owner.state.selectedRendition)
            assertEquals(before.preparedSource, fixture.owner.state.preparedSource)
        }
    }

    @Test
    fun fullscreenPausedControlsStayAvailableAndBareTapDoesNotCreateAutoHide() {
        runBlocking {
            val fixture = fullscreenFixture(this)
            yield()
            fixture.owner.pause()
            assertEquals(VideoPlaybackPhase.Paused, fixture.owner.state.phase)

            composeRule.mainClock.autoAdvance = false
            composeRule.setContent {
                RemoteFullscreenVideoPlaybackScreen(
                    owner = fixture.owner,
                    onBack = {},
                    isFavorite = false,
                    onFavoriteToggle = {},
                )
            }
            composeRule.onNodeWithContentDescription("播放视频").assertExists()
            composeRule.mainClock.advanceTimeBy(4_000L)
            composeRule.waitForIdle()
            composeRule.onNodeWithContentDescription("播放视频").assertExists()

            tapFullscreenBarePlaybackArea()
            settleComposeFrame()
            composeRule.onNodeWithContentDescription("播放视频").assertExists()
            composeRule.mainClock.advanceTimeBy(4_000L)
            composeRule.waitForIdle()
            composeRule.onNodeWithContentDescription("播放视频").assertExists()
            assertEquals(VideoPlaybackPhase.Paused, fixture.owner.state.phase)
            assertFalse(fixture.owner.state.userPlayIntent)
        }
    }

    @Test
    fun fullscreenPlayPauseInteractionDispatchesOnceAndPauseKeepsChromeAvailable() {
        runBlocking {
            val fixture = fullscreenFixture(this)
            yield()
            composeRule.mainClock.autoAdvance = false
            composeRule.setContent {
                RemoteFullscreenVideoPlaybackScreen(
                    owner = fixture.owner,
                    onBack = {},
                    isFavorite = false,
                    onFavoriteToggle = {},
                )
            }
            val pauseCallsBefore = fixture.engine.pauseCalls

            composeRule.onNodeWithContentDescription("暂停视频").performClick()
            settleComposeFrame()
            assertEquals(pauseCallsBefore + 1, fixture.engine.pauseCalls)
            assertEquals(VideoPlaybackPhase.Paused, fixture.owner.state.phase)
            assertFalse(fixture.owner.state.userPlayIntent)
            composeRule.onNodeWithContentDescription("播放视频").assertExists()

            composeRule.mainClock.advanceTimeBy(4_000L)
            composeRule.waitForIdle()
            composeRule.onNodeWithContentDescription("播放视频").assertExists()
        }
    }

    @Test
    fun fullscreenHiddenPlayingPauseThenPlayStartsFreshVisibleInactivityInterval() {
        runBlocking {
            val fixture = fullscreenFixture(this)
            yield()
            composeRule.mainClock.autoAdvance = false
            composeRule.setContent {
                RemoteFullscreenVideoPlaybackScreen(
                    owner = fixture.owner,
                    onBack = {},
                    isFavorite = false,
                    onFavoriteToggle = {},
                )
            }

            composeRule.mainClock.advanceTimeBy(2_900L)
            composeRule.waitForIdle()
            composeRule.onNodeWithContentDescription("暂停视频").assertDoesNotExist()

            composeRule.runOnIdle { fixture.owner.pause() }
            settleComposeFrame()
            composeRule.onNodeWithContentDescription("播放视频").assertExists()
            val playCallsBefore = fixture.engine.playCalls
            composeRule.onNodeWithContentDescription("播放视频").performClick()
            settleComposeFrame()
            assertEquals(playCallsBefore + 1, fixture.engine.playCalls)
            assertEquals(VideoPlaybackPhase.Playing, fixture.owner.state.phase)
            assertTrue(fixture.owner.state.userPlayIntent)
            composeRule.onNodeWithContentDescription("暂停视频").assertExists()

            composeRule.mainClock.advanceTimeBy(2_700L)
            composeRule.waitForIdle()
            composeRule.onNodeWithContentDescription("暂停视频").assertExists()
            composeRule.mainClock.advanceTimeBy(200L)
            composeRule.waitForIdle()
            composeRule.onNodeWithContentDescription("暂停视频").assertDoesNotExist()
        }
    }

    @Test
    fun fullscreenFavoriteInteractionDispatchesOnceAndRestartsPlayingInactivityTimer() {
        runBlocking {
            val fixture = fullscreenFixture(this)
            yield()
            var favorite by mutableStateOf(false)
            var favoriteToggles = 0
            composeRule.mainClock.autoAdvance = false
            composeRule.setContent {
                RemoteFullscreenVideoPlaybackScreen(
                    owner = fixture.owner,
                    onBack = {},
                    isFavorite = favorite,
                    onFavoriteToggle = {
                        favoriteToggles++
                        favorite = !favorite
                    },
                )
            }

            composeRule.mainClock.advanceTimeBy(2_600L)
            composeRule.onNodeWithContentDescription("收藏视频").performClick()
            settleComposeFrame()
            assertEquals(1, favoriteToggles)
            composeRule.onNodeWithContentDescription("已收藏视频").assertExists()
            composeRule.onNodeWithContentDescription("暂停视频").assertExists()

            composeRule.mainClock.advanceTimeBy(400L)
            composeRule.waitForIdle()
            composeRule.onNodeWithContentDescription("暂停视频").assertExists()
            composeRule.mainClock.advanceTimeBy(2_500L)
            composeRule.waitForIdle()
            composeRule.onNodeWithContentDescription("暂停视频").assertDoesNotExist()
        }
    }

    @Test
    fun fullscreenSliderSeekKeepsOwnerPositionTruthAndRestartsPlayingInactivityTimer() {
        runBlocking {
            val fixture = fullscreenFixture(this)
            yield()
            val preparedBefore = fixture.owner.state.preparedSource
            composeRule.mainClock.autoAdvance = false
            composeRule.setContent {
                RemoteFullscreenVideoPlaybackScreen(
                    owner = fixture.owner,
                    onBack = {},
                    isFavorite = false,
                    onFavoriteToggle = {},
                )
            }

            composeRule.mainClock.advanceTimeBy(2_600L)
            composeRule.onNodeWithContentDescription("视频播放进度")
                .performSemanticsAction(SemanticsActions.SetProgress) { setProgress -> setProgress(60_000f) }
            settleComposeFrame()
            assertEquals(60_000L, fixture.owner.state.positionMs)
            assertEquals(60_000L, fixture.engine.currentPositionMs)
            assertEquals(preparedBefore, fixture.owner.state.preparedSource)
            composeRule.onNodeWithText("1:00").assertExists()
            composeRule.onNodeWithContentDescription("暂停视频").assertExists()

            composeRule.mainClock.advanceTimeBy(400L)
            composeRule.waitForIdle()
            composeRule.onNodeWithContentDescription("暂停视频").assertExists()
            composeRule.mainClock.advanceTimeBy(2_500L)
            composeRule.waitForIdle()
            composeRule.onNodeWithContentDescription("暂停视频").assertDoesNotExist()
        }
    }

    @Test
    fun fullscreenQualityOpenAndSelectionRestartTimerWithoutBackgroundToggle() {
        runBlocking {
            val fixture = fullscreenFixture(this, includeLowRendition = true)
            yield()
            assertEquals(fixture.high, fixture.owner.state.selectedRendition)
            composeRule.mainClock.autoAdvance = false
            composeRule.setContent {
                RemoteFullscreenVideoPlaybackScreen(
                    owner = fixture.owner,
                    onBack = {},
                    isFavorite = false,
                    onFavoriteToggle = {},
                )
            }

            composeRule.mainClock.advanceTimeBy(2_600L)
            composeRule.onNodeWithText("1080P").performClick()
            settleComposeFrame()
            composeRule.onNodeWithText("720P").assertExists()
            composeRule.onNodeWithContentDescription("暂停视频").assertExists()
            composeRule.mainClock.advanceTimeBy(400L)
            composeRule.waitForIdle()
            composeRule.onNodeWithText("720P").assertExists()
            composeRule.onNodeWithContentDescription("暂停视频").assertExists()

            composeRule.onNodeWithText("720P").performClick()
            yield()
            settleComposeFrame()
            assertEquals(fixture.low, fixture.owner.state.selectedRendition)
            assertEquals(
                fixture.low,
                (fixture.owner.state.preparedSource as VideoPlaybackPreparedSource.Remote).resolvedSource.rendition,
            )
            assertEquals(VideoPlaybackPhase.Playing, fixture.owner.state.phase)
            composeRule.onNodeWithContentDescription("暂停视频").assertExists()

            composeRule.mainClock.advanceTimeBy(2_700L)
            composeRule.waitForIdle()
            composeRule.onNodeWithContentDescription("暂停视频").assertExists()
            composeRule.mainClock.advanceTimeBy(200L)
            composeRule.waitForIdle()
            composeRule.onNodeWithContentDescription("暂停视频").assertDoesNotExist()
        }
    }

    @Test
    fun presentationHelpersNeverFabricateUnknownDurationOrQuality() {
        assertEquals(null, remoteVideoDurationLabel(null))
        assertEquals("Canonical Artist", remoteVideoArtistLabel(video()))
        assertEquals("720P", remoteVideoRenditionLabel(rendition(video().remoteRef, 720, "hash")))
        assertEquals(null, remoteVideoRenditionLabel(rendition(video().remoteRef, null, "hash", tier = null)))
        assertTrue(shouldAutoHideRemoteVideoControls(VideoPlaybackPhase.Playing, userPlayIntent = true))
        assertTrue(!shouldAutoHideRemoteVideoControls(VideoPlaybackPhase.Buffering, userPlayIntent = true))
        assertTrue(
            shouldRunRemoteVideoControlsAutoHideTimer(
                phase = VideoPlaybackPhase.Playing,
                userPlayIntent = true,
                controlsVisible = true,
                timelineInteractionActive = false,
            ),
        )
        assertFalse(
            shouldRunRemoteVideoControlsAutoHideTimer(
                phase = VideoPlaybackPhase.Playing,
                userPlayIntent = true,
                controlsVisible = true,
                timelineInteractionActive = true,
            ),
        )
    }

    @Test
    fun canonicalSharePayloadUsesOnlyRealVideoMetadataAndNoFabricatedUrl() {
        val payload = remoteVideoSharePayload(video())

        assertEquals("Canonical MV", payload.subject)
        assertEquals("Canonical MV · Canonical Artist", payload.text)
        assertEquals("分享视频", payload.chooserTitle)
        assertTrue(!payload.text.contains("http://") && !payload.text.contains("https://"))
    }

    private fun settleComposeFrame() {
        composeRule.waitForIdle()
        composeRule.mainClock.advanceTimeByFrame()
        composeRule.waitForIdle()
    }

    private fun showSingleFrame(fixture: FullscreenFixture, onFullscreen: () -> Unit = {}) {
        composeRule.setContent {
            RemoteVideoPlayerFrame(
                owner = fixture.owner,
                resolution = RemoteVideoEntryResolution.Ready(fixture.video, listOf(fixture.high)),
                displayVideo = fixture.video,
                onFullscreen = onFullscreen,
                modifier = Modifier.fillMaxSize(),
            )
        }
    }

    private fun tapSingleBarePlaybackArea() {
        val playbackArea = composeRule.onNodeWithContentDescription("视频播放区域")
        val bounds = playbackArea.fetchSemanticsNode().boundsInRoot
        playbackArea.performTouchInput { click(Offset(bounds.width * 0.18f, bounds.height * 0.35f)) }
    }

    private fun assertPlaybackAuthorityUnchanged(before: VideoPlaybackSessionState, after: VideoPlaybackSessionState) {
        assertEquals(before.phase, after.phase)
        assertEquals(before.userPlayIntent, after.userPlayIntent)
        assertEquals(before.positionMs, after.positionMs)
        assertEquals(before.preparedSource, after.preparedSource)
        assertEquals(before.selectedRendition, after.selectedRendition)
    }

    private fun tapFullscreenBarePlaybackArea() {
        val playbackArea = composeRule.onNodeWithContentDescription("视频播放区域")
        val bounds = playbackArea.fetchSemanticsNode().boundsInRoot
        val uncoveredPoint = Offset(
            x = bounds.width * 0.18f,
            y = bounds.height * 0.35f,
        )
        playbackArea.performTouchInput { click(uncoveredPoint) }
    }

    private fun video(durationMs: Long? = 184_000L) = Video(
        remoteRef = RemoteCatalogRef(RemoteCatalogProvider.Kugou, RemoteCatalogEntityKind.Video, "canonical-video"),
        title = "Canonical MV",
        durationMs = durationMs,
        artistDisplayNames = listOf("Canonical Artist"),
    )

    private fun rendition(
        videoRef: RemoteCatalogRef,
        height: Int?,
        hash: String,
        tier: String? = "hd",
    ) = VideoRendition(
        videoRef = videoRef,
        providerFamily = RemoteCatalogProvider.Kugou,
        codecFamily = "AVC_H264",
        providerTier = tier,
        width = height?.let { it * 16 / 9 },
        height = height,
        providerHash = hash,
        containerFamily = "mp4",
    )

    private data class FullscreenFixture(
        val owner: VideoPlaybackSessionOwner,
        val engine: PresentationEngine,
        val video: Video,
        val low: VideoRendition,
        val high: VideoRendition,
    )

    private fun fullscreenFixture(
        scope: CoroutineScope,
        includeLowRendition: Boolean = false,
    ): FullscreenFixture {
        val video = video()
        val low = rendition(video.remoteRef, 720, "hash-fullscreen-720")
        val high = rendition(video.remoteRef, 1080, "hash-fullscreen-1080")
        val engine = PresentationEngine()
        val owner = VideoPlaybackSessionOwner(
            engine = engine,
            sourceRepository = VideoSourceRepository { rendition ->
                VideoSourceResolutionResult.Success(
                    ResolvedVideoSource(
                        videoRef = rendition.videoRef,
                        rendition = rendition,
                        primaryUrl = "https://fsmvpc.kugou.com/${rendition.providerHash}.mp4",
                        backupUrls = emptyList(),
                        expectedFileSize = null,
                        containerFamily = "mp4",
                    ),
                )
            },
            pauseCanonicalAudio = {},
            requestScope = scope,
        )
        owner.open(
            video,
            if (includeLowRendition) listOf(low, high) else listOf(high),
            autoPlay = true,
        )
        return FullscreenFixture(owner = owner, engine = engine, video = video, low = low, high = high)
    }

    private class PresentationEngine : VideoPlaybackEngine {
        override var currentPositionMs: Long = 0L
            private set

        var prepareCalls = 0
            private set
        var playCalls = 0
            private set
        var pauseCalls = 0
            private set
        var seekCalls = 0
            private set

        override fun prepare(
            source: VideoPlaybackPreparedSource,
            startPositionMs: Long,
            mediaGeneration: VideoPlaybackMediaGeneration,
        ) {
            prepareCalls++
            currentPositionMs = startPositionMs
        }

        override fun play() {
            playCalls++
        }
        override fun pause() {
            pauseCalls++
        }
        override fun seekTo(positionMs: Long) {
            seekCalls++
            currentPositionMs = positionMs
        }
        override fun release() = Unit
    }
}
