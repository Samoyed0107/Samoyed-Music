package com.wenking.samoyedmusic.feature.localmusic

import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.Color as AndroidColor
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertHasNoClickAction
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import com.wenking.samoyedmusic.core.design.KugouConceptTheme
import com.wenking.samoyedmusic.core.model.AudioQuality
import com.wenking.samoyedmusic.core.model.RemoteCatalogEntityKind
import com.wenking.samoyedmusic.core.model.RemoteCatalogProvider
import com.wenking.samoyedmusic.core.model.RemoteCatalogRef
import com.wenking.samoyedmusic.core.model.Song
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
import java.io.IOException
import java.util.concurrent.atomic.AtomicInteger
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w360dp-h800dp")
class DownloadUiPolishR1Test {
    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun songsActiveRow_phone360dpFontScale1_5_keepsPercentageSingleLineAndDispatchesActions() {
        var phase by mutableStateOf(ManagedDownloadActivePhase.Transferring)
        val actions = mutableListOf<ManagedDownloadActiveAction>()
        val library = fakeDownloadLibrary(
            activeProvider = {
                listOf(
                    ActiveManagedDownload(
                        managedDownloadId = "dl-song-1",
                        songId = "song-1",
                        title = "这是一首名字较长的测试下载歌曲标题",
                        artist = "周杰伦 / 测试歌手",
                        album = "十一月的萧邦",
                        artworkUrl = null,
                        durationMs = 240_000L,
                        requestedQuality = AudioQuality.HighQuality,
                        resolvedQuality = AudioQuality.HighQuality,
                        phase = phase,
                        bytesTransferred = 81L,
                        expectedBytes = 100L,
                        progressFraction = 0.81,
                    ),
                )
            },
            onAction = { _, action ->
                actions += action
                true
            },
        )

        composeRule.setContent {
            val baseDensity = LocalDensity.current
            val baseConfig = LocalConfiguration.current
            val config = Configuration(baseConfig).apply {
                screenWidthDp = 360
                screenHeightDp = 800
                fontScale = 1.5f
            }
            CompositionLocalProvider(
                LocalConfiguration provides config,
                LocalDensity provides Density(baseDensity.density, fontScale = 1.5f),
            ) {
                KugouConceptTheme {
                    Box(Modifier.size(360.dp, 800.dp)) {
                        LocalDownloadScreen(
                            playerState = FakePlayerController(emptyList()).state,
                            onBack = {},
                            onPlayQueue = { _, _ -> },
                            onQueueNext = {},
                            onPlayPause = {},
                            onSongActionRequest = {},
                            externalLibrary = Stage1ExternalLocalLibraryState(),
                            downloadLibrary = library,
                            mediaPermissionGranted = true,
                        )
                    }
                }
            }
        }

        composeRule.onNodeWithText("下载").performClick()
        composeRule.onNodeWithText("下载中 1 首").assertIsDisplayed()
        composeRule.onNodeWithText("这是一首名字较长的测试下载歌曲标题").assertIsDisplayed()
        composeRule.onNodeWithText("周杰伦 / 测试歌手").assertIsDisplayed()
        composeRule.onNodeWithText("下载中").assertIsDisplayed()

        val percentNode = composeRule.onNodeWithText("81%").assertIsDisplayed()
        val layouts = mutableListOf<TextLayoutResult>()
        percentNode.fetchSemanticsNode().config[SemanticsActions.GetTextLayoutResult].action?.invoke(layouts)
        assertEquals(1, layouts.size)
        assertEquals(1, layouts.single().lineCount)

        composeRule.onNodeWithContentDescription("暂停").performClick()
        composeRule.runOnIdle { phase = ManagedDownloadActivePhase.Paused }
        composeRule.onNodeWithContentDescription("继续").performClick()
        composeRule.runOnIdle { phase = ManagedDownloadActivePhase.FailedTransfer }
        composeRule.onNodeWithContentDescription("重试").performClick()
        composeRule.onNodeWithContentDescription("取消").performClick()

        assertEquals(
            listOf(
                ManagedDownloadActiveAction.Pause,
                ManagedDownloadActiveAction.Resume,
                ManagedDownloadActiveAction.Retry,
                ManagedDownloadActiveAction.Cancel,
            ),
            actions,
        )
    }

    @Test
    fun mvActiveRow_hidesDebugMetadataDispatchesActionsAndRespectsScheduledResumeDisabled() {
        val opId = VideoDownloadOperationId("vdo_polish_mv_active_0001")
        var phase by mutableStateOf(VideoDownloadAttemptPhase.TransferInProgress)
        var commandNotice by mutableStateOf<String?>(null)
        val pauses = mutableListOf<VideoDownloadOperationId>()
        val resumes = mutableListOf<VideoDownloadOperationId>()
        val cancels = mutableListOf<VideoDownloadOperationId>()

        composeRule.setContent {
            KugouConceptTheme {
                LocalDownloadScreen(
                    playerState = FakePlayerController(emptyList()).state,
                    onBack = {},
                    onPlayQueue = { _, _ -> },
                    onQueueNext = {},
                    onPlayPause = {},
                    onSongActionRequest = {},
                    externalLibrary = Stage1ExternalLocalLibraryState(),
                    downloadLibrary = fakeDownloadLibrary(activeProvider = { emptyList() }),
                    downloadedVideoLibraryState = VideoDownloadLibraryState.Content(
                        rows = emptyList(),
                        activeRows = listOf(
                            VideoDownloadActiveItem(
                                operationId = opId,
                                title = "夜的第七章 MV",
                                rendition = VideoDownloadRenditionIdentity(
                                    providerFamily = RemoteCatalogProvider.Kugou,
                                    codecFamily = "AVC_H264",
                                    providerTier = "hd",
                                    width = 960,
                                    height = 540,
                                    bitrate = 1_500_000L,
                                    declaredFileSize = 45_193_625L,
                                    providerHash = "hash",
                                    containerFamily = "mp4",
                                ),
                                phase = phase,
                                bytesStored = 5_347_738L,
                                totalBytes = 45_193_625L,
                                updatedAtEpochMillis = 1L,
                                failureDetail = null,
                                commandNotice = commandNotice,
                            ),
                        ),
                    ),
                    mediaPermissionGranted = true,
                    onVideoDownloadPause = { pauses += it },
                    onVideoDownloadResume = { resumes += it },
                    onVideoDownloadCancel = { cancels += it },
                )
            }
        }

        composeRule.onNodeWithText("下载").performClick()
        composeRule.onNodeWithText("视频").performClick()
        composeRule.onNodeWithText("夜的第七章 MV").assertIsDisplayed()
        composeRule.onNodeWithText("5.1 MB / 43.1 MB").assertIsDisplayed()
        composeRule.onNodeWithText("12%").assertIsDisplayed()
        composeRule.onNode(hasText("O1", substring = true)).assertDoesNotExist()
        composeRule.onNode(hasText("vdo_", substring = true)).assertDoesNotExist()
        composeRule.onNode(hasText("AVC_H264", substring = true)).assertDoesNotExist()
        composeRule.onNode(hasText("960×540", substring = true)).assertDoesNotExist()

        composeRule.onNodeWithContentDescription("暂停").performClick()
        composeRule.runOnIdle { phase = VideoDownloadAttemptPhase.Paused }
        composeRule.onNodeWithContentDescription("继续").assertIsEnabled().performClick()

        composeRule.runOnIdle { commandNotice = "已安排恢复" }
        composeRule.onNodeWithContentDescription("继续").assertIsNotEnabled()

        composeRule.runOnIdle {
            commandNotice = null
            phase = VideoDownloadAttemptPhase.FailedTransfer
        }
        composeRule.onNodeWithContentDescription("重试").assertIsEnabled().performClick()
        composeRule.onNodeWithContentDescription("取消").performClick()

        assertEquals(listOf(opId), pauses)
        assertEquals(listOf(opId, opId), resumes)
        assertEquals(listOf(opId), cancels)
    }

    @Test
    fun mvGridThumbnailCache_hitsCacheOnRecompositionAndFallsBackOnFailure() {
        val cache = LocalVideoThumbnailCache(maxEntries = 16)
        val loadCount = AtomicInteger(0)
        val sampleBitmap = Bitmap.createBitmap(16, 9, Bitmap.Config.ARGB_8888).apply {
            eraseColor(AndroidColor.rgb(56, 189, 248))
        }
        val loader = LocalVideoThumbnailLoader { uri, _, _, _ ->
            loadCount.incrementAndGet()
            if (uri.contains("fail")) throw SecurityException("denied")
            sampleBitmap.asImageBitmap()
        }

        val availableOp = VideoDownloadOperationId("vdo_thumb_available_0001")
        val missingOp = VideoDownloadOperationId("vdo_thumb_missing_0002")
        val failingOp = VideoDownloadOperationId("vdo_thumb_failing_0003")
        val rows = listOf(
            downloadedVideoItem(availableOp, "content://media/external_primary/video/media/101", available = true, durationMs = 269_000L),
            downloadedVideoItem(failingOp, "content://media/external_primary/video/media/fail_102", available = true, durationMs = 185_000L),
            downloadedVideoItem(missingOp, "content://media/external_primary/video/media/103", available = false, durationMs = 120_000L),
        )
        var recomposeTrigger by mutableIntStateOf(0)
        val clicked = mutableListOf<VideoDownloadOperationId>()

        composeRule.setContent {
            CompositionLocalProvider(
                LocalVideoThumbnailCacheProvider provides cache,
                LocalVideoThumbnailLoaderProvider provides loader,
            ) {
                KugouConceptTheme {
                    // Read state to force a recomposition pass.
                    @Suppress("UNUSED_VARIABLE")
                    val tick = recomposeTrigger
                    LocalDownloadScreen(
                        playerState = FakePlayerController(emptyList()).state,
                        onBack = {},
                        onPlayQueue = { _, _ -> },
                        onQueueNext = {},
                        onPlayPause = {},
                        onSongActionRequest = {},
                        externalLibrary = Stage1ExternalLocalLibraryState(),
                        downloadLibrary = fakeDownloadLibrary(activeProvider = { emptyList() }),
                        downloadedVideoLibraryState = VideoDownloadLibraryState.Content(rows = rows),
                        mediaPermissionGranted = true,
                        onDownloadedVideoClick = { clicked += it },
                    )
                }
            }
        }

        composeRule.onNodeWithText("下载").performClick()
        composeRule.onNodeWithText("视频").performClick()
        composeRule.waitUntil(5_000) { loadCount.get() == 2 }
        composeRule.waitForIdle()

        composeRule.runOnIdle { recomposeTrigger++ }
        composeRule.waitForIdle()
        // Cached entry must NOT reload on recomposition; failing URI is not cached so only 1 extra or 0 if not keyed.
        assertEquals(2, loadCount.get())

        composeRule.onNodeWithText("04:29").assertIsDisplayed()
        composeRule.onNodeWithText("本地下载文件已不存在").assertIsDisplayed()
        composeRule.onNode(hasText("O1", substring = true)).assertDoesNotExist()
        composeRule.onNode(hasText("vdo_thumb_", substring = true)).assertDoesNotExist()

        composeRule.onNodeWithTag("downloaded_video_card:${availableOp.value}").performClick()
        composeRule.onNodeWithTag("downloaded_video_card:${missingOp.value}").assertHasNoClickAction()
        assertEquals(listOf(availableOp), clicked)
    }

    @Test
    fun loadThumbnailSafely_swallowsExpectedExceptionsAndReturnsNull() {
        assertNull(loadThumbnailSafely({ _, _, _, _ -> throw SecurityException("nope") }, "content://x", 160, 90))
        assertNull(loadThumbnailSafely({ _, _, _, _ -> throw IOException("io") }, "content://x", 160, 90))
        assertNull(loadThumbnailSafely({ _, _, _, _ -> throw IllegalArgumentException("bad") }, "content://x", 160, 90))
        assertNull(loadThumbnailSafely({ _, _, _, _ -> throw RuntimeException("rt") }, "content://x", 160, 90))
    }

    private fun downloadedVideoItem(
        operationId: VideoDownloadOperationId,
        contentUri: String,
        available: Boolean,
        durationMs: Long,
    ) = DownloadedVideoLibraryItem(
        operationId = operationId,
        videoRef = RemoteCatalogRef(RemoteCatalogProvider.Kugou, RemoteCatalogEntityKind.Video, operationId.value),
        title = "MV ${operationId.value.takeLast(4)}",
        durationMs = durationMs,
        rendition = VideoDownloadRenditionIdentity(
            providerFamily = RemoteCatalogProvider.Kugou,
            codecFamily = "AVC_H264",
            providerTier = "hd",
            width = 1920,
            height = 1080,
            bitrate = 2_400_000L,
            declaredFileSize = 12_000_000L,
            providerHash = "hash",
            containerFamily = "mp4",
        ),
        expectedTotalBytes = 12_000_000L,
        publishedAsset = VideoPublishedAsset(
            volumeName = "external_primary",
            mediaStoreId = 41L,
            contentUri = contentUri,
            byteSize = 12_000_000L,
        ),
        completedAtEpochMillis = 1_790_000_000_000L,
        assetAvailability = if (available) {
            VideoDownloadAssetAvailability.Available(
                VideoDownloadCurrentAssetMetadata(41L, 12_000_000L, "video/mp4", "video.mp4"),
            )
        } else {
            VideoDownloadAssetAvailability.Missing
        },
    )

    private fun fakeDownloadLibrary(
        activeProvider: () -> List<ActiveManagedDownload>,
        onAction: (String, ManagedDownloadActiveAction) -> Boolean = { _, _ -> false },
    ): ProductionDownloadLibrary = object : ProductionDownloadLibrary {
        override val downloadedTracks: List<DownloadedKugouTrack> = emptyList()
        override val downloadedVideos: List<com.wenking.samoyedmusic.core.model.VideoEntity> = emptyList()
        override val activeDownloads: List<ActiveManagedDownload> get() = activeProvider()
        override val isRootReady: Boolean = true
        override fun resolve(request: SongActionRequest): SongActionRequest = request
        override fun planDownloads(songs: Collection<Song>): ManagedDownloadPlan = error("Unused")
        override suspend fun confirmDownloads(plan: ManagedDownloadPlan, quality: AudioQuality): ManagedDownloadBatchResult = error("Unused")
        override suspend fun admitDownloads(songs: Collection<Song>, quality: AudioQuality?): ManagedDownloadBatchResult = error("Unused")
        override suspend fun admitLiteDownloads(songs: Collection<Song>, quality: AudioQuality?): ManagedDownloadBatchResult = error("Unused")
        override suspend fun admitLiteAlbumDownloads(candidates: Collection<LiteAlbumDownloadCandidate>): LiteAlbumDownloadBatchResult = error("Unused")
        override fun admit(song: Song, quality: AudioQuality): Boolean = false
        override fun performActiveDownloadAction(managedDownloadId: String, action: ManagedDownloadActiveAction): Boolean =
            onAction(managedDownloadId, action)
        override suspend fun prepareLocalPlayback(entries: List<PlaybackQueueEntry>, startIndex: Int): ManagedLocalPlaybackPreparation =
            ManagedLocalPlaybackPreparation.Ready(entries, startIndex)
        override suspend fun deleteTracks(trackIds: Collection<String>): ManagedDownloadDeleteSummary = error("Unused")
    }
}
