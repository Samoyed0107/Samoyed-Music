package com.wenking.samoyedmusic.feature

import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color as AndroidColor
import android.view.View
import androidx.activity.ComponentActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.junit4.createAndroidComposeRule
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
import com.wenking.samoyedmusic.feature.account.write.AccountFavoriteMembership
import com.wenking.samoyedmusic.feature.player.LyricsDisplayCapabilities
import com.wenking.samoyedmusic.feature.player.LyricsDisplayMode
import com.wenking.samoyedmusic.feature.player.PlayerAppearance
import com.wenking.samoyedmusic.feature.player.PlayerLyricsLoadState
import com.wenking.samoyedmusic.feature.player.PlayerSurface
import com.wenking.samoyedmusic.feature.player.apple.ApplePalette
import com.wenking.samoyedmusic.feature.player.phone.apple.PhoneAppleLandscapePresentation
import com.wenking.samoyedmusic.feature.player.phone.nativeui.PhoneNativeLandscapePresentation
import com.wenking.samoyedmusic.feature.player.queue.PlaybackQueueOverlay
import com.wenking.samoyedmusic.feature.settings.LyricFontChoice
import com.wenking.samoyedmusic.feature.settings.LyricSizeLevel
import com.wenking.samoyedmusic.feature.settings.PageLyricsTypographyPreference
import com.wenking.samoyedmusic.feature.video.RemoteFullscreenVideoPlaybackScreen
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
import com.wenking.samoyedmusic.playback.PlaybackMode
import com.wenking.samoyedmusic.playback.PlaybackPhase
import com.wenking.samoyedmusic.playback.PlaybackQueueEntry
import com.wenking.samoyedmusic.playback.PlaybackQueueEntryId
import com.wenking.samoyedmusic.playback.PlaybackQueueSource
import com.wenking.samoyedmusic.playback.PlayerUiState
import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import org.junit.After
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w852dp-h393dp-land")
class Beta2ResponsiveUiPolishVisualTest {
    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private val testScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    @After
    fun tearDown() {
        testScope.cancel()
    }

    @Test
    @Config(qualifiers = "w852dp-h393dp-land")
    fun a01_phoneNativeLandscapeQueue() {
        val state = sampleQueueState()
        setHost(
            widthDp = 852,
            heightDp = 393,
            smallestWidthDp = 393,
            orientation = Configuration.ORIENTATION_LANDSCAPE,
            fontScale = 1.0f,
        ) {
            Box(Modifier.fillMaxSize()) {
                PhoneNativeLandscapePresentation(
                    playerState = state,
                    lyricsState = PlayerLyricsLoadState.Idle,
                    lyricsDisplayCapabilities = LyricsDisplayCapabilities(),
                    lyricsDisplayMode = LyricsDisplayMode.ORIGINAL,
                    onToggleLyricsDisplayMode = {},
                    favoriteMembership = { AccountFavoriteMembership.NotFavorite },
                    isFavoriteActionEnabled = { true },
                    onFavorite = {},
                    lyricTypography = PageLyricsTypographyPreference(
                        font = LyricFontChoice.entries.first(),
                        size = LyricSizeLevel.entries.first(),
                    ),
                    onBack = {},
                    onDismissPlayer = {},
                    onMore = {},
                    onArtistClick = {},
                    commentsEnabled = true,
                    onComments = {},
                    onPlayPause = {},
                    onPrevious = {},
                    onNext = {},
                    onRepeat = {},
                    onSeek = {},
                    onQueue = {},
                    surface = PlayerSurface.ImmersiveLyrics,
                )
                PlaybackQueueOverlay(
                    isOpen = true,
                    state = state,
                    onDismiss = {},
                    onPlayIndex = {},
                    onRemoveIndex = {},
                    onClearQueue = {},
                    onPlaybackModeSelected = {},
                    appearance = PlayerAppearance.Native,
                    phoneLandscapePlayerContext = true,
                )
            }
        }
        saveScreenshot("A_Queue", "A01_phone_native_landscape_queue.png")
    }

    @Test
    @Config(qualifiers = "w852dp-h393dp-land")
    fun a02_phoneAppleLandscapeQueue() {
        val state = sampleQueueState()
        setHost(
            widthDp = 852,
            heightDp = 393,
            smallestWidthDp = 393,
            orientation = Configuration.ORIENTATION_LANDSCAPE,
            fontScale = 1.0f,
        ) {
            Box(Modifier.fillMaxSize()) {
                PhoneAppleLandscapePresentation(
                    playerState = state,
                    palette = ApplePalette.Default,
                    lyricsState = PlayerLyricsLoadState.Idle,
                    lyricsDisplayCapabilities = LyricsDisplayCapabilities(),
                    lyricsDisplayMode = LyricsDisplayMode.ORIGINAL,
                    onToggleLyricsDisplayMode = {},
                    favoriteMembership = { AccountFavoriteMembership.NotFavorite },
                    isFavoriteActionEnabled = { true },
                    onFavorite = {},
                    lyricTypography = PageLyricsTypographyPreference(
                        font = LyricFontChoice.entries.first(),
                        size = LyricSizeLevel.entries.first(),
                    ),
                    onBack = {},
                    onDismissPlayer = {},
                    onMore = {},
                    onArtistClick = {},
                    commentsEnabled = true,
                    onComments = {},
                    onPlayPause = {},
                    onPrevious = {},
                    onNext = {},
                    onRepeat = {},
                    onSeek = {},
                    onLyricPlay = {},
                    onQueue = {},
                    surface = PlayerSurface.ImmersiveLyrics,
                )
                PlaybackQueueOverlay(
                    isOpen = true,
                    state = state,
                    onDismiss = {},
                    onPlayIndex = {},
                    onRemoveIndex = {},
                    onClearQueue = {},
                    onPlaybackModeSelected = {},
                    appearance = PlayerAppearance.AppleMusic,
                    phoneLandscapePlayerContext = true,
                )
            }
        }
        saveScreenshot("A_Queue", "A02_phone_apple_landscape_queue.png")
    }

    @Test
    @Config(qualifiers = "w852dp-h393dp-land")
    fun a03_phoneLandscapeQueueLargeFont() {
        val state = sampleQueueState()
        setHost(
            widthDp = 852,
            heightDp = 393,
            smallestWidthDp = 393,
            orientation = Configuration.ORIENTATION_LANDSCAPE,
            fontScale = 1.35f,
        ) {
            Box(Modifier.fillMaxSize()) {
                PhoneNativeLandscapePresentation(
                    playerState = state,
                    lyricsState = PlayerLyricsLoadState.Idle,
                    lyricsDisplayCapabilities = LyricsDisplayCapabilities(),
                    lyricsDisplayMode = LyricsDisplayMode.ORIGINAL,
                    onToggleLyricsDisplayMode = {},
                    favoriteMembership = { AccountFavoriteMembership.NotFavorite },
                    isFavoriteActionEnabled = { true },
                    onFavorite = {},
                    lyricTypography = PageLyricsTypographyPreference(
                        font = LyricFontChoice.entries.first(),
                        size = LyricSizeLevel.entries.first(),
                    ),
                    onBack = {},
                    onDismissPlayer = {},
                    onMore = {},
                    onArtistClick = {},
                    commentsEnabled = true,
                    onComments = {},
                    onPlayPause = {},
                    onPrevious = {},
                    onNext = {},
                    onRepeat = {},
                    onSeek = {},
                    onQueue = {},
                    surface = PlayerSurface.ImmersiveLyrics,
                )
                PlaybackQueueOverlay(
                    isOpen = true,
                    state = state,
                    onDismiss = {},
                    onPlayIndex = {},
                    onRemoveIndex = {},
                    onClearQueue = {},
                    onPlaybackModeSelected = {},
                    appearance = PlayerAppearance.Native,
                    phoneLandscapePlayerContext = true,
                )
            }
        }
        saveScreenshot("A_Queue", "A03_phone_landscape_queue_large_font.png")
    }

    @Test
    @Config(qualifiers = "w393dp-h852dp-port")
    fun a04_phonePortraitQueuePreservation() {
        val state = sampleQueueState()
        setHost(
            widthDp = 393,
            heightDp = 852,
            smallestWidthDp = 393,
            orientation = Configuration.ORIENTATION_PORTRAIT,
            fontScale = 1.0f,
        ) {
            Box(
                Modifier
                    .fillMaxSize()
                    .background(Brush.verticalGradient(listOf(Color(0xFFF3F8FE), Color(0xFFE5F1FF)))),
            ) {
                PlaybackQueueOverlay(
                    isOpen = true,
                    state = state,
                    onDismiss = {},
                    onPlayIndex = {},
                    onRemoveIndex = {},
                    onClearQueue = {},
                    onPlaybackModeSelected = {},
                    appearance = PlayerAppearance.Native,
                    phoneLandscapePlayerContext = true,
                )
            }
        }
        saveScreenshot("A_Queue", "A04_phone_portrait_queue_preservation.png")
    }

    @Test
    @Config(qualifiers = "w1200dp-h800dp-land")
    fun a05_padLandscapeQueuePreservation() {
        val state = sampleQueueState()
        setHost(
            widthDp = 1200,
            heightDp = 800,
            smallestWidthDp = 800,
            orientation = Configuration.ORIENTATION_LANDSCAPE,
            fontScale = 1.0f,
        ) {
            Box(
                Modifier
                    .fillMaxSize()
                    .background(Brush.verticalGradient(listOf(Color(0xFFF3F8FE), Color(0xFFE5F1FF)))),
            ) {
                PlaybackQueueOverlay(
                    isOpen = true,
                    state = state,
                    onDismiss = {},
                    onPlayIndex = {},
                    onRemoveIndex = {},
                    onClearQueue = {},
                    onPlaybackModeSelected = {},
                    appearance = PlayerAppearance.Native,
                    phoneLandscapePlayerContext = true,
                )
            }
        }
        saveScreenshot("A_Queue", "A05_pad_landscape_queue_preservation.png")
    }

    @Test
    @Config(qualifiers = "w800dp-h1200dp-port")
    fun a05b_padPortraitQueuePreservation() {
        val state = sampleQueueState()
        setHost(
            widthDp = 800,
            heightDp = 1200,
            smallestWidthDp = 800,
            orientation = Configuration.ORIENTATION_PORTRAIT,
            fontScale = 1.0f,
        ) {
            Box(
                Modifier
                    .fillMaxSize()
                    .background(Brush.verticalGradient(listOf(Color(0xFFF3F8FE), Color(0xFFE5F1FF)))),
            ) {
                PlaybackQueueOverlay(
                    isOpen = true,
                    state = state,
                    onDismiss = {},
                    onPlayIndex = {},
                    onRemoveIndex = {},
                    onClearQueue = {},
                    onPlaybackModeSelected = {},
                    appearance = PlayerAppearance.Native,
                    phoneLandscapePlayerContext = true,
                )
            }
        }
        saveScreenshot("A_Queue", "A05b_pad_portrait_queue_preservation.png")
    }

    @Test
    @Config(qualifiers = "w393dp-h852dp-port")
    fun b01_phoneStandardVideo() {
        val (owner, downloads, video, rendition) = createVideoFixture()
        setHost(
            widthDp = 393,
            heightDp = 852,
            smallestWidthDp = 393,
            orientation = Configuration.ORIENTATION_PORTRAIT,
            fontScale = 1.0f,
        ) {
            RemoteSingleVideoPlaybackScreen(
                request = RemoteVideoRouteRequest(video.remoteRef, null),
                owner = owner,
                downloadOwner = downloads,
                relationRepository = VideoRelationRepository { error("Unused") },
                entryResolutionOverride = RemoteVideoEntryResolution.Ready(video, listOf(rendition)),
                onBack = {},
                onFullscreen = {},
                isFavorite = false,
                onFavoriteToggle = {},
                favoriteLabel = "收藏",
                favoriteEnabled = true,
                onShare = {},
                onVideoDownloadScheduled = {},
            )
        }
        compose.waitUntil(5_000) { downloads.state.phase == VideoDownloadProductPhase.Available }
        compose.waitForIdle()
        saveScreenshot("B_Video", "B01_phone_standard_video.png")
    }

    @Test
    @Config(qualifiers = "w393dp-h852dp-port")
    fun b02_phoneStandardVideoLargeFont() {
        val (owner, downloads, video, rendition) = createVideoFixture()
        setHost(
            widthDp = 393,
            heightDp = 852,
            smallestWidthDp = 393,
            orientation = Configuration.ORIENTATION_PORTRAIT,
            fontScale = 1.4f,
        ) {
            RemoteSingleVideoPlaybackScreen(
                request = RemoteVideoRouteRequest(video.remoteRef, null),
                owner = owner,
                downloadOwner = downloads,
                relationRepository = VideoRelationRepository { error("Unused") },
                entryResolutionOverride = RemoteVideoEntryResolution.Ready(video, listOf(rendition)),
                onBack = {},
                onFullscreen = {},
                isFavorite = true,
                onFavoriteToggle = {},
                favoriteLabel = "已收藏",
                favoriteEnabled = true,
                onShare = {},
                onVideoDownloadScheduled = {},
            )
        }
        compose.waitUntil(5_000) { downloads.state.phase == VideoDownloadProductPhase.Available }
        compose.waitForIdle()
        saveScreenshot("B_Video", "B02_phone_standard_video_large_font.png")
    }

    @Test
    @Config(qualifiers = "w1200dp-h800dp-land")
    fun b03_padStandardVideoPreservation() {
        val (owner, downloads, video, rendition) = createVideoFixture()
        setHost(
            widthDp = 1200,
            heightDp = 800,
            smallestWidthDp = 800,
            orientation = Configuration.ORIENTATION_LANDSCAPE,
            fontScale = 1.0f,
        ) {
            RemoteSingleVideoPlaybackScreen(
                request = RemoteVideoRouteRequest(video.remoteRef, null),
                owner = owner,
                downloadOwner = downloads,
                relationRepository = VideoRelationRepository { error("Unused") },
                entryResolutionOverride = RemoteVideoEntryResolution.Ready(video, listOf(rendition)),
                onBack = {},
                onFullscreen = {},
                isFavorite = false,
                onFavoriteToggle = {},
                favoriteLabel = "收藏",
                favoriteEnabled = true,
                onShare = {},
                onVideoDownloadScheduled = {},
            )
        }
        compose.waitUntil(5_000) { downloads.state.phase == VideoDownloadProductPhase.Available }
        compose.waitForIdle()
        saveScreenshot("B_Video", "B03_pad_standard_video_preservation.png")
    }

    @Test
    @Config(qualifiers = "w768dp-h1024dp-port")
    fun b03b_padPortraitStandardVideoPreservation() {
        val (owner, downloads, video, rendition) = createVideoFixture()
        setHost(
            widthDp = 768,
            heightDp = 1024,
            smallestWidthDp = 768,
            orientation = Configuration.ORIENTATION_PORTRAIT,
            fontScale = 1.0f,
        ) {
            RemoteSingleVideoPlaybackScreen(
                request = RemoteVideoRouteRequest(video.remoteRef, null),
                owner = owner,
                downloadOwner = downloads,
                relationRepository = VideoRelationRepository { error("Unused") },
                entryResolutionOverride = RemoteVideoEntryResolution.Ready(video, listOf(rendition)),
                onBack = {},
                onFullscreen = {},
                isFavorite = false,
                onFavoriteToggle = {},
                favoriteLabel = "收藏",
                favoriteEnabled = true,
                onShare = {},
                onVideoDownloadScheduled = {},
            )
        }
        compose.waitUntil(5_000) { downloads.state.phase == VideoDownloadProductPhase.Available }
        compose.waitForIdle()
        saveScreenshot("B_Video", "B03b_pad_portrait_standard_video_preservation.png")
    }

    @Test
    @Config(qualifiers = "w852dp-h393dp-land")
    fun b04_fullscreenVideoPreservation() {
        val (owner, _, _, _) = createVideoFixture()
        setHost(
            widthDp = 852,
            heightDp = 393,
            smallestWidthDp = 393,
            orientation = Configuration.ORIENTATION_LANDSCAPE,
            fontScale = 1.0f,
        ) {
            RemoteFullscreenVideoPlaybackScreen(
                owner = owner,
                onBack = {},
                isFavorite = false,
                onFavoriteToggle = {},
                favoriteLabel = "收藏",
                favoriteEnabled = true,
            )
        }
        compose.waitForIdle()
        saveScreenshot("B_Video", "B04_fullscreen_video_preservation.png")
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

    private fun saveScreenshot(stageFolder: String, fileName: String) {
        val bitmap = compose.runOnIdle {
            val decorView = compose.activity.window.decorView
            val width = decorView.width.coerceAtLeast(1)
            val height = decorView.height.coerceAtLeast(1)
            Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888).also { bmp ->
                val canvas = Canvas(bmp)
                decorView.draw(canvas)
                windowRootViews().forEach { rootView ->
                    if (rootView !== decorView && rootView.isShown && rootView.width > 0 && rootView.height > 0) {
                        if (rootView.width < bmp.width || rootView.height < bmp.height) {
                            canvas.drawColor(AndroidColor.argb(82, 15, 23, 42))
                        }
                        canvas.save()
                        val dx = ((bmp.width - rootView.width) / 2f).coerceAtLeast(0f)
                        val dy = ((bmp.height - rootView.height) / 2f).coerceAtLeast(0f)
                        canvas.translate(dx, dy)
                        rootView.draw(canvas)
                        canvas.restore()
                    }
                }
            }
        }
        val dir = File(OUTPUT_ROOT, "$stageFolder/$STAGE")
        dir.mkdirs()
        val outFile = File(dir, fileName)
        outFile.outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
        bitmap.recycle()
        assertTrue("Screenshot missing: ${outFile.absolutePath}", outFile.exists() && outFile.length() > 0L)
    }

    private fun windowRootViews(): List<View> {
        val wmgClass = Class.forName("android.view.WindowManagerGlobal")
        val wmg = wmgClass.getMethod("getInstance").invoke(null)
        val viewsField = wmgClass.getDeclaredField("mViews").apply { isAccessible = true }
        @Suppress("UNCHECKED_CAST")
        return (viewsField.get(wmg) as? List<View>).orEmpty()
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
            override fun seekTo(positionMs: Long) { currentPositionMs = positionMs }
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

    private fun sampleQueueState(): PlayerUiState {
        val titles = listOf(
            Triple("蓝色时刻 (Blue Hour)", "Samoyed Orchestra", 248_000L),
            Triple("星海微光", "林屿", 214_000L),
            Triple("雨落海岸线", "陈默 · 沈星河", 263_000L),
            Triple("清晨七点的风", "白夜旅人", 198_000L),
            Triple("玻璃岛屿", "苏晚晴", 231_000L),
            Triple("冬日极光", "南风知意", 275_000L),
            Triple("月光漫步", "北极星乐队", 206_000L),
        )
        val entries = titles.mapIndexed { idx, (title, artist, duration) ->
            val song = Song(
                id = "song-b2-$idx",
                hash = "hash-b2-$idx",
                title = title,
                artist = artist,
                album = "Samoyed Beta 2",
                artworkUrl = null,
                durationMs = duration,
                quality = AudioQuality.HighQuality,
                playbackAccess = PlaybackAccess.Free,
            )
            PlaybackQueueEntry(
                occurrenceId = PlaybackQueueEntryId("occ-b2-$idx"),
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
            hasNext = true,
            qualityInfo = null,
        )
    }

    private companion object {
        val OUTPUT_ROOT = System.getenv("SAMOYED_BETA2_OUTPUT_ROOT")
            ?: "D:\\Code-2\\KugouConceptPad-Figma-Handoff\\BETA_2_RESPONSIVE_UI_POLISH_R1"
        val STAGE = System.getenv("SAMOYED_BETA2_STAGE") ?: "after"
    }
}
