package com.wenking.samoyedmusic.feature.localmusic

import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.click
import com.wenking.samoyedmusic.core.model.RemoteCatalogEntityKind
import com.wenking.samoyedmusic.core.model.RemoteCatalogProvider
import com.wenking.samoyedmusic.core.model.RemoteCatalogRef
import com.wenking.samoyedmusic.feature.download.ProductionDownloadLibrary
import com.wenking.samoyedmusic.feature.video.download.VideoDownloadOperationId
import com.wenking.samoyedmusic.feature.video.download.VideoDownloadRenditionIdentity
import com.wenking.samoyedmusic.feature.video.download.VideoPublishedAsset
import com.wenking.samoyedmusic.feature.video.download.library.DownloadedVideoLibraryItem
import com.wenking.samoyedmusic.feature.video.download.library.VideoDownloadAssetAvailability
import com.wenking.samoyedmusic.feature.video.download.library.VideoDownloadCurrentAssetMetadata
import com.wenking.samoyedmusic.feature.video.download.library.VideoDownloadLibraryState
import com.wenking.samoyedmusic.playback.FakePlayerController
import java.lang.reflect.Proxy
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class DownloadedVideoComposeBehaviorTest {
    @get:Rule val composeRule = createComposeRule()
    private val playerState = FakePlayerController(emptyList()).state
    private val externalLibrary = Stage1ExternalLocalLibraryState()
    private val downloadLibrary = emptyDownloadLibrary()

    @Test
    fun availableRowTapDispatchesItsExactOperationOnce() {
        val operationId = VideoDownloadOperationId("vdo_r43_compose_available_0001")
        val clicks = mutableListOf<VideoDownloadOperationId>()
        render(listOf(item(operationId, available()))) { clicks += it }

        openDownloadedVideos()
        composeRule.onNode(hasText(operationId.value, substring = true) and hasClickAction())
            .performClick()

        assertEquals(listOf(operationId), clicks)
    }

    @Test
    fun unavailableRowsReceiveTouchButNeverDispatchPlayback() {
        val unavailable = listOf(
            VideoDownloadAssetAvailability.Missing,
            VideoDownloadAssetAvailability.Unreadable(metadata(), "denied"),
            VideoDownloadAssetAvailability.Inconsistent("size mismatch"),
            VideoDownloadAssetAvailability.InspectionError("query failed"),
        )
        val rows = unavailable.mapIndexed { index, availability ->
            item(VideoDownloadOperationId("vdo_r43_compose_unavailable_000$index"), availability)
        }
        val clicks = mutableListOf<VideoDownloadOperationId>()
        render(rows) { clicks += it }

        openDownloadedVideos()
        rows.forEach { row ->
            composeRule.onNode(hasScrollAction())
                .performScrollToNode(hasText(row.operationId.value, substring = true))
            composeRule.onNodeWithText(row.operationId.value, substring = true)
                .performTouchInput { click() }
        }

        assertEquals(emptyList<VideoDownloadOperationId>(), clicks)
    }

    @Test
    fun twoRowsForOneVideoRefDispatchTheirOwnExactOperations() {
        val first = VideoDownloadOperationId("vdo_r43_compose_same_ref_0001")
        val second = VideoDownloadOperationId("vdo_r43_compose_same_ref_0002")
        val clicks = mutableListOf<VideoDownloadOperationId>()
        render(listOf(item(first, available()), item(second, available()))) { clicks += it }

        openDownloadedVideos()
        composeRule.onNode(hasText(first.value, substring = true) and hasClickAction()).performClick()
        composeRule.onNode(hasText(second.value, substring = true) and hasClickAction()).performClick()

        assertEquals(listOf(first, second), clicks)
    }

    @Test
    fun videoCategoryEntryAndReturnRefreshOnceWithoutRecompositionLoopOrPolling() {
        val row = item(VideoDownloadOperationId("vdo_r43_compose_refresh_0001"), available())
        val state = mutableStateOf<VideoDownloadLibraryState>(VideoDownloadLibraryState.Content(listOf(row)))
        var refreshes = 0
        composeRule.setContent {
            screen(state.value, onVideoClick = {}, onVisible = { refreshes++ })
        }

        openDownloadedVideos()
        composeRule.runOnIdle { assertEquals(1, refreshes) }

        composeRule.runOnIdle {
            state.value = VideoDownloadLibraryState.Content(listOf(row.copy(title = "Updated title")))
        }
        composeRule.onNodeWithText("Updated title").assertExists()
        composeRule.runOnIdle { assertEquals(1, refreshes) }

        composeRule.onNodeWithText("歌曲").performClick()
        composeRule.onNodeWithText("视频").performClick()
        composeRule.runOnIdle { assertEquals(2, refreshes) }

        composeRule.mainClock.advanceTimeBy(60_000L)
        composeRule.runOnIdle { assertEquals(2, refreshes) }
    }

    private fun render(
        rows: List<DownloadedVideoLibraryItem>,
        onVideoClick: (VideoDownloadOperationId) -> Unit,
    ) {
        composeRule.setContent {
            screen(VideoDownloadLibraryState.Content(rows), onVideoClick = onVideoClick)
        }
    }

    @androidx.compose.runtime.Composable
    private fun screen(
        state: VideoDownloadLibraryState,
        onVideoClick: (VideoDownloadOperationId) -> Unit,
        onVisible: () -> Unit = {},
    ) {
        LocalDownloadScreen(
            playerState = playerState,
            onBack = {},
            onPlayQueue = { _, _ -> },
            onQueueNext = {},
            onPlayPause = {},
            onSongActionRequest = {},
            externalLibrary = externalLibrary,
            downloadLibrary = downloadLibrary,
            downloadedVideoLibraryState = state,
            mediaPermissionGranted = true,
            onDownloadedVideoClick = onVideoClick,
            onDownloadedVideosVisible = onVisible,
        )
    }

    private fun openDownloadedVideos() {
        composeRule.onNodeWithText("下载").performClick()
        composeRule.onNodeWithText("视频").performClick()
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

    private fun item(
        operationId: VideoDownloadOperationId,
        availability: VideoDownloadAssetAvailability,
    ) = DownloadedVideoLibraryItem(
        operationId = operationId,
        videoRef = RemoteCatalogRef(RemoteCatalogProvider.Kugou, RemoteCatalogEntityKind.Video, "same-video"),
        title = "Downloaded MV",
        durationMs = 123_000L,
        rendition = VideoDownloadRenditionIdentity(
            providerFamily = RemoteCatalogProvider.Kugou,
            codecFamily = "AVC_H264",
            providerTier = "hd",
            width = 1920,
            height = 1080,
            bitrate = 2_400_000L,
            declaredFileSize = 12_000_000L,
            providerHash = "provider-hash",
            containerFamily = "mp4",
        ),
        expectedTotalBytes = 12_000_000L,
        publishedAsset = VideoPublishedAsset(
            volumeName = "external_primary",
            mediaStoreId = 41L,
            contentUri = "content://media/external_primary/video/media/41",
            byteSize = 12_000_000L,
        ),
        completedAtEpochMillis = 1_790_000_000_000L,
        assetAvailability = availability,
    )

    private fun metadata() = VideoDownloadCurrentAssetMetadata(
        mediaStoreId = 41L,
        byteSize = 12_000_000L,
        mimeType = "video/mp4",
        displayName = "video.mp4",
    )

    private fun available() = VideoDownloadAssetAvailability.Available(metadata())
}
