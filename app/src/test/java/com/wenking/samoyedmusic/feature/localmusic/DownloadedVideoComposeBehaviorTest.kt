package com.wenking.samoyedmusic.feature.localmusic

import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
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
import com.wenking.samoyedmusic.feature.video.download.VideoDownloadAttemptPhase
import com.wenking.samoyedmusic.feature.video.download.VideoDownloadRenditionIdentity
import com.wenking.samoyedmusic.feature.video.download.VideoPublishedAsset
import com.wenking.samoyedmusic.feature.video.download.library.DownloadedVideoLibraryItem
import com.wenking.samoyedmusic.feature.video.download.library.VideoDownloadActiveItem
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
    @Test
    fun activeToCompletedTransitionKeepsSameO1AndOnlyCompletedRowNavigates() {
        val operationId = VideoDownloadOperationId("vdo_manager_compose_transition_0001")
        var state by mutableStateOf<VideoDownloadLibraryState>(VideoDownloadLibraryState.Content(
            rows = emptyList(),
            activeRows = listOf(activeItem(operationId, VideoDownloadAttemptPhase.TransferInProgress)),
        ))
        val clicks = mutableListOf<VideoDownloadOperationId>()
        composeRule.setContent { screen(state, onVideoClick = { clicks += it }) }
        openDownloadedVideos()
        composeRule.onNodeWithText("Active MV").assertExists()
        assertEquals(emptyList<VideoDownloadOperationId>(), clicks)

        composeRule.runOnIdle {
            state = VideoDownloadLibraryState.Content(rows = listOf(item(operationId, available())))
        }
        composeRule.onNodeWithText("Active MV").assertDoesNotExist()
        composeRule.onNodeWithTag("downloaded_video_card:${operationId.value}").performClick()
        assertEquals(listOf(operationId), clicks)
    }

    @get:Rule val composeRule = createComposeRule()
    private val playerState = FakePlayerController(emptyList()).state
    private val externalLibrary = Stage1ExternalLocalLibraryState()
    private val downloadLibrary = emptyDownloadLibrary()

    @Test
    fun changingFromThreeLocalPagesToTwoDownloadPagesDoesNotReuseStalePagerKeyIndex() {
        composeRule.setContent {
            screen(VideoDownloadLibraryState.Empty, onVideoClick = {})
        }

        // Regression for the real Pad crash: a cached 3-page local pager
        // previously requested index 2 against Downloaded's 2-page key list.
        composeRule.onNodeWithText("下载").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithText("视频").assertExists()
        composeRule.onNodeWithText("本地").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithText("专辑").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithText("下载").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithText("视频").assertExists()
        composeRule.onNodeWithText("本地").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithText("专辑").assertExists()
    }

    @Test
    fun activeOnlyManagerIsNotEmptyAndDispatchesExactPauseResumeCancelO1() {
        val operationId = VideoDownloadOperationId("vdo_manager_compose_active_0001")
        var state by mutableStateOf<VideoDownloadLibraryState>(VideoDownloadLibraryState.Content(
            rows = emptyList(),
            activeRows = listOf(activeItem(operationId, VideoDownloadAttemptPhase.TransferInProgress)),
        ))
        val pauses = mutableListOf<VideoDownloadOperationId>()
        val resumes = mutableListOf<VideoDownloadOperationId>()
        val cancels = mutableListOf<VideoDownloadOperationId>()
        composeRule.setContent {
            screen(
                state = state,
                onVideoClick = {},
                onPause = { pauses += it },
                onResume = { resumes += it },
                onCancel = { cancels += it },
            )
        }
        openDownloadedVideos()
        composeRule.onNodeWithText("正在下载").assertExists()
        composeRule.onNodeWithText("暂无已下载视频").assertDoesNotExist()
        composeRule.onNodeWithText("3 B / 8 B").assertExists()
        composeRule.onNode(hasText(operationId.value, substring = true)).assertDoesNotExist()
        composeRule.onNode(hasText("O1", substring = true)).assertDoesNotExist()
        composeRule.onNode(hasText("AVC_H264", substring = true)).assertDoesNotExist()
        composeRule.onNode(hasText("1280×720", substring = true)).assertDoesNotExist()
        composeRule.onNodeWithContentDescription("暂停").performClick()
        assertEquals(listOf(operationId), pauses)
        composeRule.runOnIdle {
            state = VideoDownloadLibraryState.Content(
                rows = emptyList(),
                activeRows = listOf(activeItem(operationId, VideoDownloadAttemptPhase.Paused)),
            )
        }
        composeRule.onNodeWithContentDescription("继续").performClick()
        composeRule.onNodeWithContentDescription("取消").performClick()
        assertEquals(listOf(operationId), resumes)
        assertEquals(listOf(operationId), cancels)
    }

    @Test
    fun availableRowTapDispatchesItsExactOperationOnce() {
        val operationId = VideoDownloadOperationId("vdo_r43_compose_available_0001")
        val clicks = mutableListOf<VideoDownloadOperationId>()
        render(listOf(item(operationId, available()))) { clicks += it }

        openDownloadedVideos()
        composeRule.onNode(hasText(operationId.value, substring = true)).assertDoesNotExist()
        composeRule.onNode(hasText("O1", substring = true)).assertDoesNotExist()
        composeRule.onNode(hasText("AVC_H264", substring = true)).assertDoesNotExist()
        composeRule.onNode(hasText("1920×1080", substring = true)).assertDoesNotExist()
        composeRule.onNodeWithTag("downloaded_video_card:${operationId.value}")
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
            val tag = "downloaded_video_card:${row.operationId.value}"
            // The screen now has a horizontal pager and a vertical video list.
            composeRule.onNode(
                hasScrollAction() and SemanticsMatcher.keyIsDefined(SemanticsProperties.VerticalScrollAxisRange),
            )
                .performScrollToNode(hasTestTag(tag))
            composeRule.onNodeWithTag(tag)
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
        composeRule.onNodeWithTag("downloaded_video_card:${first.value}").performClick()
        composeRule.onNodeWithTag("downloaded_video_card:${second.value}").performClick()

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
        onPause: (VideoDownloadOperationId) -> Unit = {},
        onResume: (VideoDownloadOperationId) -> Unit = {},
        onCancel: (VideoDownloadOperationId) -> Unit = {},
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
            onVideoDownloadPause = onPause,
            onVideoDownloadResume = onResume,
            onVideoDownloadCancel = onCancel,
        )
    }

    private fun activeItem(operationId: VideoDownloadOperationId, phase: VideoDownloadAttemptPhase) =
        VideoDownloadActiveItem(
            operationId = operationId,
            title = "Active MV",
            rendition = VideoDownloadRenditionIdentity(
                providerFamily = RemoteCatalogProvider.Kugou,
                codecFamily = "AVC_H264",
                providerTier = "hd",
                width = 1280,
                height = 720,
                bitrate = 1_000_000L,
                declaredFileSize = 8L,
                providerHash = "compose-active-hash",
                containerFamily = "mp4",
            ),
            phase = phase,
            bytesStored = 3L,
            totalBytes = 8L,
            updatedAtEpochMillis = 1L,
            failureDetail = null,
        )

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
