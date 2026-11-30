package com.wenking.samoyedmusic.feature

import android.content.res.Configuration
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasScrollToIndexAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import com.wenking.samoyedmusic.core.design.KugouConceptTheme
import com.wenking.samoyedmusic.core.model.AudioQuality
import com.wenking.samoyedmusic.core.model.PlaybackAccess
import com.wenking.samoyedmusic.core.model.RemoteCatalogProvider
import com.wenking.samoyedmusic.core.model.Song
import com.wenking.samoyedmusic.core.model.Video
import com.wenking.samoyedmusic.core.model.VideoRendition
import com.wenking.samoyedmusic.core.remote.KugouBackend
import com.wenking.samoyedmusic.feature.player.PlayerAppearance
import com.wenking.samoyedmusic.feature.player.queue.PlaybackQueueOverlay
import com.wenking.samoyedmusic.feature.player.queue.isPhoneLandscapeImmersiveQueue
import com.wenking.samoyedmusic.feature.player.queue.phoneLandscapeQueueDrawerWidth
import com.wenking.samoyedmusic.feature.video.RemoteSingleVideoPlaybackScreen
import com.wenking.samoyedmusic.feature.video.RemoteVideoEntryResolution
import com.wenking.samoyedmusic.feature.video.RemoteVideoRouteRequest
import com.wenking.samoyedmusic.feature.video.ResolvedVideoSource
import com.wenking.samoyedmusic.feature.video.VideoPlaybackEngine
import com.wenking.samoyedmusic.feature.video.VideoPlaybackMediaGeneration
import com.wenking.samoyedmusic.feature.video.VideoPlaybackPreparedSource
import com.wenking.samoyedmusic.feature.video.VideoPlaybackSessionOwner
import com.wenking.samoyedmusic.feature.video.VideoRelationRepository
import com.wenking.samoyedmusic.feature.video.VideoSourceRepository
import com.wenking.samoyedmusic.feature.video.VideoSourceResolutionResult
import com.wenking.samoyedmusic.feature.video.download.AtomicFileVideoDownloadRepository
import com.wenking.samoyedmusic.feature.video.download.LiteVideoDownloadProductionTest
import com.wenking.samoyedmusic.feature.video.download.MemoryVideoDownloadStateFile
import com.wenking.samoyedmusic.feature.video.download.VideoDownloadProductOwner
import com.wenking.samoyedmusic.feature.video.download.VideoDownloadProductPhase
import com.wenking.samoyedmusic.feature.video.isPhoneStandardVideoLayout
import com.wenking.samoyedmusic.playback.PlaybackMode
import com.wenking.samoyedmusic.playback.PlaybackPhase
import com.wenking.samoyedmusic.playback.PlaybackQueueEntry
import com.wenking.samoyedmusic.playback.PlaybackQueueEntryId
import com.wenking.samoyedmusic.playback.PlaybackQueueSource
import com.wenking.samoyedmusic.playback.PlayerUiState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w852dp-h393dp-land")
class Beta2ResponsiveUiPolishBehaviorTest {
    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private val testScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    @After
    fun tearDown() {
        testScope.cancel()
    }

    @Test
    fun stageA_isPhoneLandscapeImmersiveQueue_protectionMatrix() {
        // Phone Landscape full-player = true
        assertTrue(
            isPhoneLandscapeImmersiveQueue(
                phoneLandscapePlayerContext = true,
                smallestScreenWidthDp = 393,
                orientation = Configuration.ORIENTATION_LANDSCAPE,
                windowWidth = 852.dp,
                windowHeight = 393.dp,
                bottomSheet = false,
            ),
        )
        // Phone Landscape fallback when orientation is undefined but aspect is wide enough
        assertTrue(
            isPhoneLandscapeImmersiveQueue(
                phoneLandscapePlayerContext = true,
                smallestScreenWidthDp = 360,
                orientation = Configuration.ORIENTATION_UNDEFINED,
                windowWidth = 740.dp,
                windowHeight = 360.dp,
                bottomSheet = false,
            ),
        )
        // Phone Portrait = false (both bottomSheet true and false)
        assertFalse(
            isPhoneLandscapeImmersiveQueue(
                phoneLandscapePlayerContext = true,
                smallestScreenWidthDp = 393,
                orientation = Configuration.ORIENTATION_PORTRAIT,
                windowWidth = 393.dp,
                windowHeight = 852.dp,
                bottomSheet = true,
            ),
        )
        assertFalse(
            isPhoneLandscapeImmersiveQueue(
                phoneLandscapePlayerContext = true,
                smallestScreenWidthDp = 393,
                orientation = Configuration.ORIENTATION_PORTRAIT,
                windowWidth = 393.dp,
                windowHeight = 852.dp,
                bottomSheet = false,
            ),
        )
        // Pad Portrait = false
        assertFalse(
            isPhoneLandscapeImmersiveQueue(
                phoneLandscapePlayerContext = true,
                smallestScreenWidthDp = 768,
                orientation = Configuration.ORIENTATION_PORTRAIT,
                windowWidth = 768.dp,
                windowHeight = 1024.dp,
                bottomSheet = false,
            ),
        )
        // Pad Landscape = false (and exact 600dp boundary = false)
        assertFalse(
            isPhoneLandscapeImmersiveQueue(
                phoneLandscapePlayerContext = true,
                smallestScreenWidthDp = 800,
                orientation = Configuration.ORIENTATION_LANDSCAPE,
                windowWidth = 1200.dp,
                windowHeight = 800.dp,
                bottomSheet = false,
            ),
        )
        assertFalse(
            isPhoneLandscapeImmersiveQueue(
                phoneLandscapePlayerContext = true,
                smallestScreenWidthDp = 600,
                orientation = Configuration.ORIENTATION_LANDSCAPE,
                windowWidth = 960.dp,
                windowHeight = 600.dp,
                bottomSheet = false,
            ),
        )
        // Mini Player route (phoneLandscapePlayerContext = false) = false
        assertFalse(
            isPhoneLandscapeImmersiveQueue(
                phoneLandscapePlayerContext = false,
                smallestScreenWidthDp = 393,
                orientation = Configuration.ORIENTATION_LANDSCAPE,
                windowWidth = 852.dp,
                windowHeight = 393.dp,
                bottomSheet = false,
            ),
        )
        // bottomSheet = true = false even in phone landscape context
        assertFalse(
            isPhoneLandscapeImmersiveQueue(
                phoneLandscapePlayerContext = true,
                smallestScreenWidthDp = 393,
                orientation = Configuration.ORIENTATION_LANDSCAPE,
                windowWidth = 852.dp,
                windowHeight = 393.dp,
                bottomSheet = true,
            ),
        )
    }

    @Test
    fun stageA_phoneLandscapeQueueDrawerWidth_compactAndLeavesBackdrop() {
        val expectedNormal = mapOf(
            640 to 320f,
            740 to 333f,
            852 to 383.4f,
            915 to 396f,
        )
        val expectedLargeFont = mapOf(
            640 to 320f,
            740 to 355.2f,
            852 to 408.96f,
            915 to 416f,
        )

        for ((widthDp, expected) in expectedNormal) {
            val actual = phoneLandscapeQueueDrawerWidth(widthDp.dp, fontScale = 1.0f).value
            assertEquals("width=$widthDp fontScale=1.0", expected, actual, 0.01f)
            val leftBackdropRatio = (widthDp - actual) / widthDp
            assertTrue("Left backdrop too narrow at $widthDp dp: $leftBackdropRatio", leftBackdropRatio >= 0.44f)
            assertTrue("Drawer width not bounded <= 396dp at $widthDp dp: $actual", actual <= 396f)
        }

        for ((widthDp, expected) in expectedLargeFont) {
            val actual = phoneLandscapeQueueDrawerWidth(widthDp.dp, fontScale = 1.35f).value
            assertEquals("width=$widthDp fontScale=1.35", expected, actual, 0.01f)
            val leftBackdropRatio = (widthDp - actual) / widthDp
            assertTrue("Left backdrop too narrow at $widthDp dp (1.35x): $leftBackdropRatio", leftBackdropRatio >= 0.44f)
            assertTrue("Drawer width not bounded <= 416dp at $widthDp dp (1.35x): $actual", actual <= 416f)
        }
    }

    @Test
    fun stageB_isPhoneStandardVideoLayout_breakpoint() {
        assertTrue(isPhoneStandardVideoLayout(320))
        assertTrue(isPhoneStandardVideoLayout(393))
        assertTrue(isPhoneStandardVideoLayout(599))
        assertFalse(isPhoneStandardVideoLayout(600))
        assertFalse(isPhoneStandardVideoLayout(768))
        assertFalse(isPhoneStandardVideoLayout(800))
        assertFalse(isPhoneStandardVideoLayout(1200))
    }

    @Test
    @Config(qualifiers = "w852dp-h393dp-land")
    fun stageA_phoneLandscapeQueue_geometryModesActionsAndDialogs() {
        var state by mutableStateOf(sampleQueueState(count = 5))
        val selectedModes = mutableListOf<PlaybackMode>()
        val playedIndices = mutableListOf<Int>()
        val removedIndices = mutableListOf<Int>()
        var clearedCount = 0
        var dismissedCount = 0
        var densityPx = 1f

        setHost(
            widthDp = 852,
            heightDp = 393,
            smallestWidthDp = 393,
            orientation = Configuration.ORIENTATION_LANDSCAPE,
            fontScale = 1.0f,
        ) {
            densityPx = LocalDensity.current.density
            Box(Modifier.fillMaxSize()) {
                PlaybackQueueOverlay(
                    isOpen = true,
                    state = state,
                    onDismiss = { dismissedCount++ },
                    onPlayIndex = { playedIndices += it },
                    onRemoveIndex = { removedIndices += it },
                    onClearQueue = { clearedCount++ },
                    onPlaybackModeSelected = { mode ->
                        selectedModes += mode
                        state = state.copy(playbackMode = mode)
                    },
                    appearance = PlayerAppearance.Native,
                    phoneLandscapePlayerContext = true,
                )
            }
        }

        val drawerBounds = compose.onNodeWithTag("playback_queue_drawer_surface")
            .fetchSemanticsNode()
            .boundsInRoot
        val drawerWidthDp = drawerBounds.width / densityPx
        val drawerLeftDp = drawerBounds.left / densityPx
        val drawerRightDp = drawerBounds.right / densityPx
        assertTrue("Drawer width ($drawerWidthDp dp) must be < 50% of 852dp", drawerWidthDp < 426f)
        assertTrue("Drawer must be right-aligned (left=$drawerLeftDp dp)", drawerLeftDp >= 426f)
        assertTrue("Drawer right edge ($drawerRightDp dp) should hug right side", drawerRightDp >= 820f)

        for (label in listOf("顺序播放", "列表随机", "单曲循环")) {
            compose.onNodeWithText(label).assertIsDisplayed()
        }
        compose.onNodeWithText("列表随机").performClick()
        compose.onNodeWithText("单曲循环").performClick()
        assertEquals(listOf(PlaybackMode.Shuffle, PlaybackMode.SingleRepeat), selectedModes)

        compose.onNodeWithText("星海微光").performClick()
        assertEquals(listOf(1), playedIndices)

        compose.onNodeWithContentDescription("星海微光 的队列操作").performClick()
        compose.onNodeWithText("从队列移除").performClick()
        assertEquals(listOf(1), removedIndices)

        compose.onNodeWithContentDescription("清空播放队列").performClick()
        compose.onNodeWithText("确定要清空当前的播放队列吗？清空后将停止播放。").assertIsDisplayed()
        compose.onNodeWithText("清空").performClick()
        assertEquals(1, clearedCount)

        // Both the scrim and the header close icon use "关闭播放队列"; click the header close button inside the drawer.
        val dismissNodes = compose.onAllNodesWithContentDescription("关闭播放队列").fetchSemanticsNodes()
        assertEquals(2, dismissNodes.size)
        val closeButtonIndex = dismissNodes.indexOfFirst { it.boundsInRoot.left >= drawerBounds.left }
        assertTrue("Header close button not found inside drawer bounds", closeButtonIndex >= 0)
        compose.onAllNodesWithContentDescription("关闭播放队列")[closeButtonIndex].performClick()
        assertEquals(1, dismissedCount)
    }

    @Test
    @Config(qualifiers = "w800dp-h340dp-land")
    fun stageA_phoneLandscapeQueue_shortHeightScrollsToTenthSong() {
        val state = sampleQueueState(count = 10)
        val playedIndices = mutableListOf<Int>()

        setHost(
            widthDp = 800,
            heightDp = 340,
            smallestWidthDp = 393,
            orientation = Configuration.ORIENTATION_LANDSCAPE,
            fontScale = 1.0f,
        ) {
            Box(Modifier.fillMaxSize()) {
                PlaybackQueueOverlay(
                    isOpen = true,
                    state = state,
                    onDismiss = {},
                    onPlayIndex = { playedIndices += it },
                    onRemoveIndex = {},
                    onClearQueue = {},
                    onPlaybackModeSelected = {},
                    appearance = PlayerAppearance.Native,
                    phoneLandscapePlayerContext = true,
                )
            }
        }

        val tenthSongTitle = requireNotNull(state.queueEntries.last().song).title
        compose.onNode(hasScrollToIndexAction())
            .performScrollToNode(hasText(tenthSongTitle))
        compose.onNodeWithText(tenthSongTitle)
            .assertIsDisplayed()
            .performClick()
        assertEquals(listOf(9), playedIndices)
    }

    @Test
    @Config(qualifiers = "w393dp-h852dp-port")
    fun stageB_phoneStandardVideo_defaultMarginAndActions() {
        verifyPhoneStandardVideoLayout(
            widthDp = 393,
            heightDp = 852,
            fontScale = 1.0f,
        )
    }

    @Test
    @Config(qualifiers = "w393dp-h540dp-port")
    fun stageB_phoneStandardVideo_shortWindowKeepsActionsReachable() {
        verifyPhoneStandardVideoLayout(
            widthDp = 393,
            heightDp = 540,
            fontScale = 1.0f,
        )
    }

    @Test
    @Config(qualifiers = "w393dp-h852dp-port")
    fun stageB_phoneStandardVideo_largeFontKeepsActionsReachable() {
        verifyPhoneStandardVideoLayout(
            widthDp = 393,
            heightDp = 852,
            fontScale = 1.5f,
        )
    }

    @Test
    @Config(qualifiers = "w768dp-h1024dp-port")
    fun stageB_padPortraitStandardVideo_preservesPadLane() {
        val (owner, downloads, video, rendition) = createVideoFixture()
        var favoriteToggles = 0
        var shares = 0
        var densityPx = 1f

        setHost(
            widthDp = 768,
            heightDp = 1024,
            smallestWidthDp = 768,
            orientation = Configuration.ORIENTATION_PORTRAIT,
            fontScale = 1.0f,
        ) {
            densityPx = LocalDensity.current.density
            RemoteSingleVideoPlaybackScreen(
                request = RemoteVideoRouteRequest(video.remoteRef, null),
                owner = owner,
                downloadOwner = downloads,
                relationRepository = VideoRelationRepository { error("Unused") },
                entryResolutionOverride = RemoteVideoEntryResolution.Ready(video, listOf(rendition)),
                onBack = {},
                onFullscreen = {},
                isFavorite = false,
                onFavoriteToggle = { favoriteToggles++ },
                favoriteLabel = "收藏",
                favoriteEnabled = true,
                onShare = { shares++ },
                onVideoDownloadScheduled = {},
            )
        }

        compose.waitUntil(5_000) { downloads.state.phase == VideoDownloadProductPhase.Available }
        compose.waitForIdle()

        val frameWidthDp = compose.onNodeWithTag("remote_single_video_frame")
            .fetchSemanticsNode()
            .boundsInRoot
            .width / densityPx
        assertTrue("Pad Portrait video frame ($frameWidthDp dp) must be < 680dp", frameWidthDp < 680f)

        compose.onNodeWithText("收藏").assertIsDisplayed().performClick()
        compose.onNodeWithText("分享").assertIsDisplayed().performClick()
        compose.onNodeWithText("下载").assertIsDisplayed()
        assertEquals(1, favoriteToggles)
        assertEquals(1, shares)
    }

    private fun verifyPhoneStandardVideoLayout(
        widthDp: Int,
        heightDp: Int,
        fontScale: Float,
    ) {
        val (owner, downloads, video, rendition) = createVideoFixture()
        var favoriteToggles by mutableIntStateOf(0)
        var shares by mutableIntStateOf(0)
        var downloadScheduled by mutableIntStateOf(0)
        var densityPx = 1f

        setHost(
            widthDp = widthDp,
            heightDp = heightDp,
            smallestWidthDp = 393,
            orientation = Configuration.ORIENTATION_PORTRAIT,
            fontScale = fontScale,
        ) {
            densityPx = LocalDensity.current.density
            RemoteSingleVideoPlaybackScreen(
                request = RemoteVideoRouteRequest(video.remoteRef, null),
                owner = owner,
                downloadOwner = downloads,
                relationRepository = VideoRelationRepository { error("Unused") },
                entryResolutionOverride = RemoteVideoEntryResolution.Ready(video, listOf(rendition)),
                onBack = {},
                onFullscreen = {},
                isFavorite = false,
                onFavoriteToggle = { favoriteToggles++ },
                favoriteLabel = "收藏",
                favoriteEnabled = true,
                onShare = { shares++ },
                onVideoDownloadScheduled = { downloadScheduled++ },
            )
        }

        compose.waitUntil(5_000) { downloads.state.phase == VideoDownloadProductPhase.Available }
        compose.waitForIdle()

        val frameWidthDp = compose.onNodeWithTag("remote_single_video_frame")
            .fetchSemanticsNode()
            .boundsInRoot
            .width / densityPx
        assertTrue(
            "Phone video frame ($frameWidthDp dp) must be > 340dp at ${widthDp}x${heightDp} (${fontScale}x)",
            frameWidthDp > 340f,
        )

        compose.onNodeWithText("收藏").performScrollTo().assertIsDisplayed().performClick()
        compose.onNodeWithText("分享").performScrollTo().assertIsDisplayed().performClick()
        assertEquals(1, favoriteToggles)
        assertEquals(1, shares)

        compose.onNodeWithText("下载").performScrollTo().assertIsDisplayed().performClick()
        compose.waitUntil(5_000) { downloads.state.phase == VideoDownloadProductPhase.ChoosingRendition }
        compose.waitForIdle()

        val enabledOptionLabel = downloads.state.options.single { it.enabled }.label
        compose.onNodeWithText(enabledOptionLabel).performScrollTo().performClick()
        compose.onNodeWithText(enabledOptionLabel).assertIsSelected()
        compose.onNode(hasText("下载") and hasAnyAncestor(isDialog()))
            .performScrollTo()
            .assertIsEnabled()
            .performClick()
        compose.waitUntil(5_000) { downloads.state.phase != VideoDownloadProductPhase.ChoosingRendition }
        compose.waitForIdle()
        assertEquals(
            "Expected download scheduled, phase=${downloads.state.phase}, detail=${downloads.state.detail}, diag=${downloads.state.diagnostic}",
            1,
            downloadScheduled,
        )
        compose.onNode(isDialog()).assertDoesNotExist()
    }

    private fun setHost(
        widthDp: Int,
        heightDp: Int,
        smallestWidthDp: Int,
        orientation: Int,
        fontScale: Float,
        content: @Composable () -> Unit,
    ) {
        compose.setContent {
            val baseDensity = LocalDensity.current
            val baseConfig = LocalConfiguration.current
            val overriddenConfig = Configuration(baseConfig).apply {
                screenWidthDp = widthDp
                screenHeightDp = heightDp
                smallestScreenWidthDp = smallestWidthDp
                this.orientation = orientation
                this.fontScale = fontScale
            }
            CompositionLocalProvider(
                LocalConfiguration provides overriddenConfig,
                LocalDensity provides Density(baseDensity.density, fontScale = fontScale),
            ) {
                KugouConceptTheme {
                    Box(modifier = Modifier.size(widthDp.dp, heightDp.dp)) {
                        content()
                    }
                }
            }
        }
        compose.waitForIdle()
    }

    private data class VideoFixture(
        val owner: VideoPlaybackSessionOwner,
        val downloads: VideoDownloadProductOwner,
        val video: Video,
        val rendition: VideoRendition,
    )

    private fun createVideoFixture(): VideoFixture {
        val video = LiteVideoDownloadProductionTest.VIDEO.copy(
            title = "蓝色时刻 (Blue Hour) Official MV",
            artistDisplayNames = listOf("Samoyed Orchestra"),
            durationMs = 248_000L,
        )
        val rendition = VideoRendition(
            videoRef = video.remoteRef,
            providerFamily = RemoteCatalogProvider.Kugou,
            codecFamily = "AVC_H264",
            providerTier = "hd",
            width = 1920,
            height = 1080,
            providerHash = "hash-beta2-1080",
            containerFamily = "mp4",
        )
        val engine = object : VideoPlaybackEngine {
            override var currentPositionMs: Long = 42_000L
            override fun prepare(
                source: VideoPlaybackPreparedSource,
                startPositionMs: Long,
                mediaGeneration: VideoPlaybackMediaGeneration,
            ) {
                currentPositionMs = 42_000L
            }

            override fun play() = Unit
            override fun pause() = Unit
            override fun seekTo(positionMs: Long) {
                currentPositionMs = positionMs
            }

            override fun release() = Unit
        }
        val owner = VideoPlaybackSessionOwner(
            engine = engine,
            sourceRepository = VideoSourceRepository { r ->
                VideoSourceResolutionResult.Success(
                    ResolvedVideoSource(
                        videoRef = r.videoRef,
                        rendition = r,
                        primaryUrl = "https://fsmvpc.kugou.com/${r.providerHash}.mp4",
                        backupUrls = emptyList(),
                        expectedFileSize = null,
                        containerFamily = "mp4",
                    ),
                )
            },
            pauseCanonicalAudio = {},
            requestScope = testScope,
            positionProjectionScope = testScope,
        )
        owner.open(video, listOf(rendition), autoPlay = false)
        owner.seekTo(42_000L)

        val repo = AtomicFileVideoDownloadRepository(MemoryVideoDownloadStateFile())
        val wire = LiteVideoDownloadProductionTest.Wire()
        val adapter = wire.adapter(Dispatchers.Unconfined)
        val runtime = LiteVideoDownloadProductionTest.Runtime(repo, adapter)
        val downloads = VideoDownloadProductOwner(
            VideoRelationRepository { error("Unused") },
            runtime,
            requestScope = testScope,
            pollingIntervalMillis = null,
            backend = KugouBackend.LITE,
            liteDownloads = adapter,
            liteSearchMvHash = LiteVideoDownloadProductionTest.SEARCH_HASH,
        )
        return VideoFixture(owner, downloads, video, rendition)
    }

    private fun sampleQueueState(count: Int): PlayerUiState {
        val baseTitles = listOf(
            Triple("蓝色时刻 (Blue Hour)", "Samoyed Orchestra", 248_000L),
            Triple("星海微光", "林屿", 214_000L),
            Triple("雨落海岸线", "陈默 · 沈星河", 263_000L),
            Triple("清晨七点的风", "白夜旅人", 198_000L),
            Triple("玻璃岛屿", "苏晚晴", 231_000L),
            Triple("冬日极光", "南风知意", 275_000L),
            Triple("月光漫步", "北极星乐队", 206_000L),
            Triple("海风与书信", "许知夏", 222_000L),
            Triple("仲夏星轨", "零点航线", 239_000L),
            Triple("第 10 首歌曲", "压轴合唱团", 254_000L),
        )
        val entries = (0 until count).map { idx ->
            val (title, artist, duration) = baseTitles.getOrElse(idx) {
                Triple("第 ${idx + 1} 首歌曲", "测试歌手 ${idx + 1}", 210_000L)
            }
            val song = Song(
                id = "song-b2-behav-$idx",
                hash = "hash-b2-behav-$idx",
                title = title,
                artist = artist,
                album = "Samoyed Beta 2",
                artworkUrl = null,
                durationMs = duration,
                quality = AudioQuality.HighQuality,
                playbackAccess = PlaybackAccess.Free,
            )
            PlaybackQueueEntry(
                occurrenceId = PlaybackQueueEntryId("occ-b2-behav-$idx"),
                song = song,
                source = PlaybackQueueSource.RemoteCatalog,
            )
        }
        return PlayerUiState(
            queueEntries = entries,
            currentQueueIndex = 0,
            isPlaying = false,
            positionMs = 83_000L,
            durationMs = 248_000L,
            bufferedPositionMs = 150_000L,
            playbackMode = PlaybackMode.Sequential,
            playbackPhase = PlaybackPhase.Ready,
            playbackError = null,
            hasPrevious = false,
            hasNext = count > 1,
            qualityInfo = null,
        )
    }
}
