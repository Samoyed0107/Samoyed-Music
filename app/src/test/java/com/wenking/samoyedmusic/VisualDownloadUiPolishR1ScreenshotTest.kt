package com.wenking.samoyedmusic

import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color as AndroidColor
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Shader
import androidx.activity.ComponentActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import com.wenking.samoyedmusic.core.design.KugouConceptTheme
import com.wenking.samoyedmusic.core.model.AudioQuality
import com.wenking.samoyedmusic.core.model.RemoteCatalogEntityKind
import com.wenking.samoyedmusic.core.model.RemoteCatalogProvider
import com.wenking.samoyedmusic.core.model.RemoteCatalogRef
import com.wenking.samoyedmusic.core.model.Song
import com.wenking.samoyedmusic.core.model.VideoEntity
import com.wenking.samoyedmusic.feature.download.ActiveManagedDownload
import com.wenking.samoyedmusic.feature.download.LiteAlbumDownloadBatchResult
import com.wenking.samoyedmusic.feature.download.LiteAlbumDownloadCandidate
import com.wenking.samoyedmusic.feature.download.ManagedDownloadActiveAction
import com.wenking.samoyedmusic.feature.download.ManagedDownloadActivePhase
import com.wenking.samoyedmusic.feature.download.ManagedDownloadBatchResult
import com.wenking.samoyedmusic.feature.download.ManagedDownloadDeleteSummary
import com.wenking.samoyedmusic.feature.download.ManagedDownloadPlan
import com.wenking.samoyedmusic.feature.download.ManagedLocalPlaybackPreparation
import com.wenking.samoyedmusic.feature.download.ProductionDownloadLibrary
import com.wenking.samoyedmusic.feature.localmusic.DownloadedKugouTrack
import com.wenking.samoyedmusic.feature.localmusic.FakeLocalDownloadData
import com.wenking.samoyedmusic.feature.localmusic.LocalDownloadScreen
import com.wenking.samoyedmusic.feature.localmusic.LocalVideoThumbnailCache
import com.wenking.samoyedmusic.feature.localmusic.LocalVideoThumbnailCacheProvider
import com.wenking.samoyedmusic.feature.localmusic.LocalVideoThumbnailLoader
import com.wenking.samoyedmusic.feature.localmusic.LocalVideoThumbnailLoaderProvider
import com.wenking.samoyedmusic.feature.localmusic.Stage1ExternalLocalLibraryState
import com.wenking.samoyedmusic.feature.songaction.SongActionRequest
import com.wenking.samoyedmusic.feature.video.download.VideoDownloadAttemptPhase
import com.wenking.samoyedmusic.feature.video.download.VideoDownloadOperationId
import com.wenking.samoyedmusic.feature.video.download.VideoDownloadRenditionIdentity
import com.wenking.samoyedmusic.feature.video.download.VideoPublishedAsset
import com.wenking.samoyedmusic.feature.video.download.library.DownloadedVideoLibraryItem
import com.wenking.samoyedmusic.feature.video.download.library.VideoDownloadActiveItem
import com.wenking.samoyedmusic.feature.video.download.library.VideoDownloadAssetAvailability
import com.wenking.samoyedmusic.feature.video.download.library.VideoDownloadCurrentAssetMetadata
import com.wenking.samoyedmusic.feature.video.download.library.VideoDownloadLibraryState
import com.wenking.samoyedmusic.playback.FakePlayerController
import com.wenking.samoyedmusic.playback.PlaybackQueueEntry
import java.io.File
import java.util.concurrent.atomic.AtomicInteger
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w360dp-h800dp")
class VisualDownloadUiPolishR1ScreenshotTest {
    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    @Test
    @Config(qualifiers = "w360dp-h800dp")
    fun phone360dp_songsActive_fontScale1_0() {
        renderDownloadScreen(widthDp = 360, heightDp = 800, fontScale = 1.0f, selectVideos = false)
        saveScreenshot("phone_360dp_songs_active_1_0.png")
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp")
    fun phone360dp_songsActive_fontScale1_5() {
        renderDownloadScreen(widthDp = 360, heightDp = 800, fontScale = 1.5f, selectVideos = false)
        saveScreenshot("phone_360dp_songs_active_1_5.png")
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp")
    fun phone360dp_mvActiveAndGrid_fontScale1_3() {
        renderDownloadScreen(widthDp = 360, heightDp = 800, fontScale = 1.3f, selectVideos = true)
        saveScreenshot("phone_360dp_mv_1_3.png")
    }

    @Test
    @Config(qualifiers = "w800dp-h360dp")
    fun phoneLandscape800x360_mvActiveAndGrid_fontScale1_0() {
        renderDownloadScreen(widthDp = 800, heightDp = 360, fontScale = 1.0f, selectVideos = true)
        saveScreenshot("phone_800x360_mv_landscape_1_0.png")
    }

    @Test
    @Config(qualifiers = "w1280dp-h800dp")
    fun padLandscape1280x800_songsActive_fontScale1_0() {
        renderDownloadScreen(widthDp = 1280, heightDp = 800, fontScale = 1.0f, selectVideos = false)
        saveScreenshot("pad_1280x800_songs_1_0.png")
    }

    @Test
    @Config(qualifiers = "w1280dp-h800dp")
    fun padLandscape1280x800_mvActiveAndGrid_fontScale1_0() {
        renderDownloadScreen(widthDp = 1280, heightDp = 800, fontScale = 1.0f, selectVideos = true)
        saveScreenshot("pad_1280x800_mv_1_0.png")
    }

    @Test
    @Config(qualifiers = "w800dp-h1280dp")
    fun padPortrait800x1280_mvActiveAndGrid_fontScale1_2() {
        renderDownloadScreen(widthDp = 800, heightDp = 1280, fontScale = 1.2f, selectVideos = true)
        saveScreenshot("pad_800x1280_mv_portrait_1_2.png")
    }

    private fun renderDownloadScreen(
        widthDp: Int,
        heightDp: Int,
        fontScale: Float,
        selectVideos: Boolean,
    ) {
        val cache = LocalVideoThumbnailCache(maxEntries = 16)
        val loadedCount = AtomicInteger(0)
        val loader = LocalVideoThumbnailLoader { uri, _, _, _ ->
            when {
                uri.endsWith("/101") -> createSampleThumbnailBitmap(
                    AndroidColor.rgb(30, 64, 175),
                    AndroidColor.rgb(56, 189, 248),
                ).asImageBitmap().also { loadedCount.incrementAndGet() }
                uri.endsWith("/102") -> createSampleThumbnailBitmap(
                    AndroidColor.rgb(124, 45, 18),
                    AndroidColor.rgb(251, 146, 60),
                ).asImageBitmap().also { loadedCount.incrementAndGet() }
                else -> null // Intentionally exercise fallback dark placeholder card!
            }
        }
        val library = sampleDownloadLibrary()
        val videoState = sampleVideoState()

        setHost(widthDp = widthDp, heightDp = heightDp, fontScale = fontScale) {
            CompositionLocalProvider(
                LocalVideoThumbnailCacheProvider provides cache,
                LocalVideoThumbnailLoaderProvider provides loader,
            ) {
                LocalDownloadScreen(
                    playerState = FakePlayerController(emptyList()).state,
                    onBack = {},
                    onPlayQueue = { _, _ -> },
                    onQueueNext = {},
                    onPlayPause = {},
                    onSongActionRequest = {},
                    externalLibrary = Stage1ExternalLocalLibraryState(initialTracks = FakeLocalDownloadData.localTracks),
                    downloadLibrary = library,
                    downloadedVideoLibraryState = videoState,
                    mediaPermissionGranted = true,
                )
            }
        }

        compose.onNodeWithText("下载").performClick()
        compose.waitForIdle()
        if (selectVideos) {
            compose.onNodeWithText("视频").performClick()
            if (heightDp >= 600) {
                compose.waitUntil(5_000) { loadedCount.get() >= 2 }
            }
            compose.waitForIdle()
        }
    }

    private fun setHost(
        widthDp: Int,
        heightDp: Int,
        fontScale: Float,
        content: @Composable () -> Unit,
    ) {
        compose.setContent {
            val baseDensity = LocalDensity.current
            val baseConfig = LocalConfiguration.current
            val config = Configuration(baseConfig).apply {
                screenWidthDp = widthDp
                screenHeightDp = heightDp
                this.fontScale = fontScale
            }
            CompositionLocalProvider(
                LocalConfiguration provides config,
                LocalDensity provides Density(baseDensity.density, fontScale = fontScale),
            ) {
                KugouConceptTheme {
                    Box(
                        modifier = Modifier
                            .size(widthDp.dp, heightDp.dp)
                            .background(Brush.verticalGradient(listOf(Color(0xFFF6FAFF), Color(0xFFEAF4FF)))),
                    ) {
                        content()
                    }
                }
            }
        }
        compose.waitForIdle()
    }

    private fun saveScreenshot(fileName: String) {
        val bitmap = compose.runOnIdle {
            val decorView = compose.activity.window.decorView
            val width = decorView.width.coerceAtLeast(1)
            val height = decorView.height.coerceAtLeast(1)
            Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888).also { bmp ->
                decorView.draw(Canvas(bmp))
            }
        }
        val outDir = File("build/outputs/download_ui_polish_r1_screenshots")
        outDir.mkdirs()
        val outFile = File(outDir, fileName)
        outFile.outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
        bitmap.recycle()
        assertTrue("Screenshot missing: ${outFile.absolutePath}", outFile.exists() && outFile.length() > 0L)
    }

    private fun createSampleThumbnailBitmap(startColor: Int, endColor: Int): Bitmap {
        val width = 320
        val height = 180
        val bmp = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = LinearGradient(0f, 0f, width.toFloat(), height.toFloat(), startColor, endColor, Shader.TileMode.CLAMP)
        }
        canvas.drawRect(0f, 0f, width.toFloat(), height.toFloat(), paint)
        val circlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = AndroidColor.argb(72, 255, 255, 255)
        }
        canvas.drawCircle(width * 0.72f, height * 0.35f, 44f, circlePaint)
        return bmp
    }

    private fun sampleDownloadLibrary(): ProductionDownloadLibrary = object : ProductionDownloadLibrary {
        override val downloadedTracks: List<DownloadedKugouTrack> = FakeLocalDownloadData.downloadedTracks
        override val downloadedVideos: List<VideoEntity> = emptyList()
        override val activeDownloads: List<ActiveManagedDownload> = listOf(
            ActiveManagedDownload(
                managedDownloadId = "dl-active-1",
                songId = "song-1",
                title = "晴天 (Live 版)",
                artist = "周杰伦",
                album = "叶惠美",
                artworkUrl = null,
                durationMs = 269_000L,
                requestedQuality = AudioQuality.HighQuality,
                resolvedQuality = AudioQuality.HighQuality,
                phase = ManagedDownloadActivePhase.Transferring,
                bytesTransferred = 810L,
                expectedBytes = 1000L,
                progressFraction = 0.81,
            ),
            ActiveManagedDownload(
                managedDownloadId = "dl-active-2",
                songId = "song-2",
                title = "搁浅 · 1080P Hi-Res 母带测试超长标题截断检查",
                artist = "周杰伦 · 精选合唱团",
                album = "七里香",
                artworkUrl = null,
                durationMs = 238_000L,
                requestedQuality = AudioQuality.SuperQuality,
                resolvedQuality = AudioQuality.SuperQuality,
                phase = ManagedDownloadActivePhase.Paused,
                bytesTransferred = 420L,
                expectedBytes = 1000L,
                progressFraction = 0.42,
            ),
            ActiveManagedDownload(
                managedDownloadId = "dl-active-3",
                songId = "song-3",
                title = "以父之名",
                artist = "周杰伦",
                album = "叶惠美",
                artworkUrl = null,
                durationMs = 342_000L,
                requestedQuality = AudioQuality.SuperQuality,
                resolvedQuality = AudioQuality.SuperQuality,
                phase = ManagedDownloadActivePhase.FailedTransfer,
                bytesTransferred = 350L,
                expectedBytes = 1000L,
                progressFraction = 0.35,
                failureDetail = "ResumeAuthorization:AccessDenied",
            ),
        )
        override val isRootReady: Boolean = true
        override fun resolve(request: SongActionRequest): SongActionRequest = request
        override fun planDownloads(songs: Collection<Song>): ManagedDownloadPlan = error("Unused")
        override suspend fun confirmDownloads(plan: ManagedDownloadPlan, quality: AudioQuality): ManagedDownloadBatchResult = error("Unused")
        override suspend fun admitDownloads(songs: Collection<Song>, quality: AudioQuality?): ManagedDownloadBatchResult = error("Unused")
        override suspend fun admitLiteDownloads(songs: Collection<Song>, quality: AudioQuality?): ManagedDownloadBatchResult = error("Unused")
        override suspend fun admitLiteAlbumDownloads(candidates: Collection<LiteAlbumDownloadCandidate>): LiteAlbumDownloadBatchResult = error("Unused")
        override fun admit(song: Song, quality: AudioQuality): Boolean = false
        override fun performActiveDownloadAction(managedDownloadId: String, action: ManagedDownloadActiveAction): Boolean = true
        override suspend fun prepareLocalPlayback(entries: List<PlaybackQueueEntry>, startIndex: Int): ManagedLocalPlaybackPreparation =
            ManagedLocalPlaybackPreparation.Ready(entries, startIndex)
        override suspend fun deleteTracks(trackIds: Collection<String>): ManagedDownloadDeleteSummary = error("Unused")
    }

    private fun sampleVideoState(): VideoDownloadLibraryState.Content {
        val rendition = VideoDownloadRenditionIdentity(
            providerFamily = RemoteCatalogProvider.Kugou,
            codecFamily = "AVC_H264",
            providerTier = "hd",
            width = 1920,
            height = 1080,
            bitrate = 2_400_000L,
            declaredFileSize = 45_193_625L,
            providerHash = "hash",
            containerFamily = "mp4",
        )
        return VideoDownloadLibraryState.Content(
            activeRows = listOf(
                VideoDownloadActiveItem(
                    operationId = VideoDownloadOperationId("vdo_shot_active_0001"),
                    title = "夜曲 · 官方完整版 MV",
                    rendition = rendition,
                    phase = VideoDownloadAttemptPhase.TransferInProgress,
                    bytesStored = 5_347_738L,
                    totalBytes = 45_193_625L,
                    updatedAtEpochMillis = 1L,
                    failureDetail = null,
                ),
                VideoDownloadActiveItem(
                    operationId = VideoDownloadOperationId("vdo_shot_active_0002"),
                    title = "七里香 (2024 修复版 MV)",
                    rendition = rendition,
                    phase = VideoDownloadAttemptPhase.Paused,
                    bytesStored = 22_000_000L,
                    totalBytes = 45_193_625L,
                    updatedAtEpochMillis = 2L,
                    failureDetail = null,
                ),
            ),
            rows = listOf(
                DownloadedVideoLibraryItem(
                    operationId = VideoDownloadOperationId("vdo_shot_done_0001"),
                    videoRef = RemoteCatalogRef(RemoteCatalogProvider.Kugou, RemoteCatalogEntityKind.Video, "v1"),
                    title = "枫 · 官方高清 MV",
                    durationMs = 269_000L,
                    rendition = rendition,
                    expectedTotalBytes = 45_193_625L,
                    publishedAsset = VideoPublishedAsset("external_primary", 101L, "content://media/external_primary/video/media/101", 45_193_625L),
                    completedAtEpochMillis = 1_790_000_000_000L,
                    assetAvailability = VideoDownloadAssetAvailability.Available(VideoDownloadCurrentAssetMetadata(101L, 45_193_625L, "video/mp4", "1.mp4")),
                ),
                DownloadedVideoLibraryItem(
                    operationId = VideoDownloadOperationId("vdo_shot_done_0002"),
                    videoRef = RemoteCatalogRef(RemoteCatalogProvider.Kugou, RemoteCatalogEntityKind.Video, "v2"),
                    title = "珊瑚海 (Live 现场版)",
                    durationMs = 254_000L,
                    rendition = rendition,
                    expectedTotalBytes = 38_000_000L,
                    publishedAsset = VideoPublishedAsset("external_primary", 102L, "content://media/external_primary/video/media/102", 38_000_000L),
                    completedAtEpochMillis = 1_790_000_000_000L,
                    assetAvailability = VideoDownloadAssetAvailability.Available(VideoDownloadCurrentAssetMetadata(102L, 38_000_000L, "video/mp4", "2.mp4")),
                ),
                DownloadedVideoLibraryItem(
                    operationId = VideoDownloadOperationId("vdo_shot_done_0003"),
                    videoRef = RemoteCatalogRef(RemoteCatalogProvider.Kugou, RemoteCatalogEntityKind.Video, "v3"),
                    title = "一路向北 (缩略图回退占位示例)",
                    durationMs = 295_000L,
                    rendition = rendition,
                    expectedTotalBytes = 41_000_000L,
                    publishedAsset = VideoPublishedAsset("external_primary", 103L, "content://media/external_primary/video/media/103", 41_000_000L),
                    completedAtEpochMillis = 1_790_000_000_000L,
                    assetAvailability = VideoDownloadAssetAvailability.Available(VideoDownloadCurrentAssetMetadata(103L, 41_000_000L, "video/mp4", "3.mp4")),
                ),
                DownloadedVideoLibraryItem(
                    operationId = VideoDownloadOperationId("vdo_shot_done_0004"),
                    videoRef = RemoteCatalogRef(RemoteCatalogProvider.Kugou, RemoteCatalogEntityKind.Video, "v4"),
                    title = "晴天 (已失效本地视频)",
                    durationMs = 271_000L,
                    rendition = rendition,
                    expectedTotalBytes = 32_000_000L,
                    publishedAsset = VideoPublishedAsset("external_primary", 104L, "content://media/external_primary/video/media/104", 32_000_000L),
                    completedAtEpochMillis = 1_790_000_000_000L,
                    assetAvailability = VideoDownloadAssetAvailability.Missing,
                ),
            ),
        )
    }
}
