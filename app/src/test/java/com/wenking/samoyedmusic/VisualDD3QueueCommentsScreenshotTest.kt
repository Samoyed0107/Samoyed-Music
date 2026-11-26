package com.wenking.samoyedmusic

import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color as AndroidColor
import android.graphics.Paint
import android.graphics.Rect as AndroidRect
import android.view.View
import androidx.activity.ComponentActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import com.wenking.samoyedmusic.core.design.KugouConceptTheme
import com.wenking.samoyedmusic.core.model.AudioQuality
import com.wenking.samoyedmusic.core.model.PlaybackAccess
import com.wenking.samoyedmusic.core.model.Song
import com.wenking.samoyedmusic.core.remote.KugouBackend
import com.wenking.samoyedmusic.feature.comments.CommentAuthor
import com.wenking.samoyedmusic.feature.comments.CommentKey
import com.wenking.samoyedmusic.feature.comments.CommentReply
import com.wenking.samoyedmusic.feature.comments.CommentResourceRef
import com.wenking.samoyedmusic.feature.comments.CommentSongLocator
import com.wenking.samoyedmusic.feature.comments.CommentSortMode
import com.wenking.samoyedmusic.feature.comments.CommentThreadKey
import com.wenking.samoyedmusic.feature.comments.CommentsPage
import com.wenking.samoyedmusic.feature.comments.CommentsTarget
import com.wenking.samoyedmusic.feature.comments.PlayerComment
import com.wenking.samoyedmusic.feature.comments.PlayerCommentsOverlay
import com.wenking.samoyedmusic.feature.comments.PlayerCommentsState
import com.wenking.samoyedmusic.feature.comments.PlayerRepliesState
import com.wenking.samoyedmusic.feature.comments.RepliesPage
import com.wenking.samoyedmusic.feature.comments.key
import com.wenking.samoyedmusic.feature.player.PlayerAppearance
import com.wenking.samoyedmusic.feature.player.queue.PlaybackQueueOverlay
import com.wenking.samoyedmusic.playback.PlaybackMode
import com.wenking.samoyedmusic.playback.PlaybackPhase
import com.wenking.samoyedmusic.playback.PlaybackQueueEntry
import com.wenking.samoyedmusic.playback.PlaybackQueueEntryId
import com.wenking.samoyedmusic.playback.PlaybackQueueSource
import com.wenking.samoyedmusic.playback.PlayerUiState
import java.io.File
import kotlin.math.roundToInt
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w393dp-h852dp")
class VisualDD3QueueCommentsScreenshotTest {
    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    @Test
    @Config(qualifiers = "w360dp-h800dp")
    fun d3Queue_phone360dp_native_fontScale1_0() {
        runQueueCase(
            widthDp = 360,
            heightDp = 800,
            fontScale = 1.0f,
            appearance = PlayerAppearance.Native,
            fileName = "d3_queue_phone_360dp_1_0.png",
        )
    }

    @Test
    @Config(qualifiers = "w393dp-h852dp")
    fun d3Queue_phone393dp_native_fontScale1_0() {
        runQueueCase(
            widthDp = 393,
            heightDp = 852,
            fontScale = 1.0f,
            appearance = PlayerAppearance.Native,
            fileName = "d3_queue_phone_393dp_1_0.png",
        )
    }

    @Test
    @Config(qualifiers = "w393dp-h852dp")
    fun d3Queue_phone393dp_native_fontScale1_3() {
        runQueueCase(
            widthDp = 393,
            heightDp = 852,
            fontScale = 1.3f,
            appearance = PlayerAppearance.Native,
            fileName = "d3_queue_phone_393dp_1_3.png",
        )
    }

    @Test
    @Config(qualifiers = "w393dp-h852dp")
    fun d3Queue_phone393dp_native_fontScale1_6() {
        runQueueCase(
            widthDp = 393,
            heightDp = 852,
            fontScale = 1.6f,
            appearance = PlayerAppearance.Native,
            fileName = "d3_queue_phone_393dp_1_6.png",
        )
    }

    @Test
    @Config(qualifiers = "w430dp-h932dp")
    fun d3Comments_phone430dp_apple_fontScale1_0() {
        runCommentsCase(
            widthDp = 430,
            heightDp = 932,
            fontScale = 1.0f,
            applePlayerAppearance = true,
            fileName = "d3_comments_phone_430dp_1_0.png",
        )
    }

    @Test
    @Config(qualifiers = "w1200dp-h800dp")
    fun d3QueueAndComments_pad1200dp_fontScale1_0() {
        var showComments by mutableStateOf(false)
        var queueState by mutableStateOf(sampleQueueState())
        val selectedModes = mutableListOf<PlaybackMode>()
        val playedIndices = mutableListOf<Int>()
        val removedIndices = mutableListOf<Int>()
        var clearedCount = 0

        val (hotComments, latestComments, sampleReplies) = sampleCommentsData()
        var activeSort by mutableStateOf(CommentSortMode.Hot)
        var repliesState by mutableStateOf<PlayerRepliesState>(PlayerRepliesState.Closed)
        val sortRequests = mutableListOf<CommentSortMode>()
        val openedReplyParents = mutableListOf<PlayerComment>()
        var closedReplies = 0

        setOverlayHost(
            widthDp = 1200,
            heightDp = 800,
            fontScale = 1.0f,
            darkBackdrop = false,
        ) {
            if (!showComments) {
                PlaybackQueueOverlay(
                    isOpen = true,
                    state = queueState,
                    onDismiss = {},
                    onPlayIndex = { playedIndices += it },
                    onRemoveIndex = { removedIndices += it },
                    onClearQueue = { clearedCount++ },
                    onPlaybackModeSelected = { mode ->
                        selectedModes += mode
                        queueState = queueState.copy(playbackMode = mode)
                    },
                    appearance = PlayerAppearance.Native,
                )
            } else {
                PlayerCommentsOverlay(
                    isOpen = true,
                    applePlayerAppearance = false,
                    title = "蓝色时刻 (Blue Hour)",
                    state = if (activeSort == CommentSortMode.Hot) hotComments else latestComments,
                    repliesState = repliesState,
                    onDismiss = {},
                    onRetry = {},
                    onSort = { sort ->
                        sortRequests += sort
                        activeSort = sort
                    },
                    onAppend = {},
                    onOpenReplies = { parent ->
                        openedReplyParents += parent
                        repliesState = sampleReplies
                    },
                    onCloseReplies = {
                        closedReplies++
                        repliesState = PlayerRepliesState.Closed
                    },
                    onRetryReplies = {},
                    onAppendReplies = {},
                    stateForSort = { sort ->
                        if (sort == CommentSortMode.Hot) hotComments else latestComments
                    },
                )
            }
        }

        val bitmap = captureComposeBitmap()
        saveAndMaybeCompare("D3_QUEUE_COMMENTS", "d3_queue_pad_1200dp_1_0.png", bitmap)
        bitmap.recycle()
        verifyQueueInteractions(selectedModes, playedIndices, removedIndices) { clearedCount }

        showComments = true
        compose.waitForIdle()
        verifyCommentsInteractions(sortRequests, openedReplyParents) { closedReplies }
    }

    @Test
    @Config(qualifiers = "w393dp-h852dp")
    fun d3QueueComments_variants_contact_sheet() {
        var variant by mutableIntStateOf(0)
        val queueState = sampleQueueState()
        val (hotComments, latestComments, sampleReplies) = sampleCommentsData()

        setOverlayHost(widthDp = 393, heightDp = 852, fontScale = 1.0f, darkBackdrop = false) {
            when (variant) {
                0 -> PlaybackQueueOverlay(
                    isOpen = true,
                    state = queueState,
                    onDismiss = {},
                    onPlayIndex = {},
                    onRemoveIndex = {},
                    onClearQueue = {},
                    onPlaybackModeSelected = {},
                    appearance = PlayerAppearance.Native,
                )
                1 -> PlaybackQueueOverlay(
                    isOpen = true,
                    state = queueState,
                    onDismiss = {},
                    onPlayIndex = {},
                    onRemoveIndex = {},
                    onClearQueue = {},
                    onPlaybackModeSelected = {},
                    appearance = PlayerAppearance.AppleMusic,
                )
                2 -> PlayerCommentsOverlay(
                    isOpen = true,
                    applePlayerAppearance = false,
                    title = "蓝色时刻 (Blue Hour)",
                    state = hotComments,
                    repliesState = PlayerRepliesState.Closed,
                    onDismiss = {},
                    onRetry = {},
                    onSort = {},
                    onAppend = {},
                    onOpenReplies = {},
                    onCloseReplies = {},
                    onRetryReplies = {},
                    onAppendReplies = {},
                    stateForSort = { sort ->
                        if (sort == CommentSortMode.Hot) hotComments else latestComments
                    },
                )
                else -> PlayerCommentsOverlay(
                    isOpen = true,
                    applePlayerAppearance = true,
                    title = "蓝色时刻 (Blue Hour)",
                    state = hotComments,
                    repliesState = PlayerRepliesState.Closed,
                    onDismiss = {},
                    onRetry = {},
                    onSort = {},
                    onAppend = {},
                    onOpenReplies = {},
                    onCloseReplies = {},
                    onRetryReplies = {},
                    onAppendReplies = {},
                    stateForSort = { sort ->
                        if (sort == CommentSortMode.Hot) hotComments else latestComments
                    },
                )
            }
        }

        val nativeQueueCrop = captureBottomSheetCrop()

        variant = 1
        compose.waitForIdle()
        val appleQueueCrop = captureBottomSheetCrop()

        variant = 2
        compose.waitForIdle()
        val nativeCommentsCrop = captureBottomSheetCrop()

        variant = 3
        compose.waitForIdle()
        val appleCommentsCrop = captureBottomSheetCrop()

        assertTrue(sampleReplies.page.replies.isNotEmpty())

        val sheet = stackLabeledCrops(
            listOf(
                "1. Phone Native Queue Bottom Sheet (393dp)" to nativeQueueCrop,
                "2. Phone Apple Dark Queue Bottom Sheet (393dp)" to appleQueueCrop,
                "3. Phone Native Comments Bottom Sheet (393dp)" to nativeCommentsCrop,
                "4. Phone Apple Dark Comments Bottom Sheet (393dp)" to appleCommentsCrop,
            ),
        )
        nativeQueueCrop.recycle()
        appleQueueCrop.recycle()
        nativeCommentsCrop.recycle()
        appleCommentsCrop.recycle()
        saveAndMaybeCompare("D3_QUEUE_COMMENTS", "d3_queue_comments_crop.png", sheet)
        sheet.recycle()
    }

    // -------------------------------------------------------------------------
    // Case runners & behavioral assertions
    // -------------------------------------------------------------------------

    private fun runQueueCase(
        widthDp: Int,
        heightDp: Int,
        fontScale: Float,
        appearance: PlayerAppearance,
        fileName: String?,
    ) {
        var queueState by mutableStateOf(sampleQueueState())
        val selectedModes = mutableListOf<PlaybackMode>()
        val playedIndices = mutableListOf<Int>()
        val removedIndices = mutableListOf<Int>()
        var clearedCount = 0

        setOverlayHost(
            widthDp = widthDp,
            heightDp = heightDp,
            fontScale = fontScale,
            darkBackdrop = appearance == PlayerAppearance.AppleMusic,
        ) {
            PlaybackQueueOverlay(
                isOpen = true,
                state = queueState,
                onDismiss = {},
                onPlayIndex = { playedIndices += it },
                onRemoveIndex = { removedIndices += it },
                onClearQueue = { clearedCount++ },
                onPlaybackModeSelected = { mode ->
                    selectedModes += mode
                    queueState = queueState.copy(playbackMode = mode)
                },
                appearance = appearance,
            )
        }

        if (fileName != null) {
            val bitmap = captureComposeBitmap()
            saveAndMaybeCompare("D3_QUEUE_COMMENTS", fileName, bitmap)
            bitmap.recycle()
        }

        verifyQueueInteractions(selectedModes, playedIndices, removedIndices) { clearedCount }
    }

    private fun verifyQueueInteractions(
        selectedModes: List<PlaybackMode>,
        playedIndices: List<Int>,
        removedIndices: List<Int>,
        clearedCountProvider: () -> Int,
    ) {
        // Verify all 3 mode tabs are displayed and dispatch exact PlaybackMode.
        listOf(
            "列表随机" to PlaybackMode.Shuffle,
            "单曲循环" to PlaybackMode.SingleRepeat,
            "顺序播放" to PlaybackMode.Sequential,
        ).forEach { (label, expectedMode) ->
            compose.onNodeWithText(label).assertIsDisplayed().performClick()
            compose.waitForIdle()
            assertEquals(expectedMode, selectedModes.lastOrNull())
        }

        // Duplicate song IDs with distinct occurrenceIds must dispatch exact index-based play & remove.
        val dupTitle = "夜航电台 · 超长版本副标题测试 (Extended Studio Session Mix)"
        compose.onAllNodesWithText(dupTitle)[0].performClick()
        compose.onAllNodesWithText(dupTitle)[1].performClick()
        compose.waitForIdle()
        assertEquals(listOf(0, 2), playedIndices)

        compose.onAllNodesWithContentDescription("$dupTitle 的队列操作")[1].performClick()
        compose.waitForIdle()
        compose.onNodeWithText("从队列移除").assertIsDisplayed().performClick()
        compose.waitForIdle()
        assertEquals(listOf(2), removedIndices)

        // Verify clear queue button opens confirmation and invokes onClearQueue on confirm.
        compose.onNodeWithContentDescription("清空播放队列").assertIsDisplayed().performClick()
        compose.waitForIdle()
        compose.onNodeWithText("清空").assertIsDisplayed().performClick()
        compose.waitForIdle()
        assertEquals(1, clearedCountProvider())
    }

    private fun runCommentsCase(
        widthDp: Int,
        heightDp: Int,
        fontScale: Float,
        applePlayerAppearance: Boolean,
        fileName: String?,
    ) {
        val (hotComments, latestComments, sampleReplies) = sampleCommentsData()
        var activeSort by mutableStateOf(CommentSortMode.Hot)
        var repliesState by mutableStateOf<PlayerRepliesState>(PlayerRepliesState.Closed)
        val sortRequests = mutableListOf<CommentSortMode>()
        val openedReplyParents = mutableListOf<PlayerComment>()
        var closedReplies = 0

        setOverlayHost(
            widthDp = widthDp,
            heightDp = heightDp,
            fontScale = fontScale,
            darkBackdrop = applePlayerAppearance,
        ) {
            PlayerCommentsOverlay(
                isOpen = true,
                applePlayerAppearance = applePlayerAppearance,
                title = "蓝色时刻 (Blue Hour)",
                state = if (activeSort == CommentSortMode.Hot) hotComments else latestComments,
                repliesState = repliesState,
                onDismiss = {},
                onRetry = {},
                onSort = { sort ->
                    sortRequests += sort
                    activeSort = sort
                },
                onAppend = {},
                onOpenReplies = { parent ->
                    openedReplyParents += parent
                    repliesState = sampleReplies
                },
                onCloseReplies = {
                    closedReplies++
                    repliesState = PlayerRepliesState.Closed
                },
                onRetryReplies = {},
                onAppendReplies = {},
                stateForSort = { sort ->
                    if (sort == CommentSortMode.Hot) hotComments else latestComments
                },
            )
        }

        if (fileName != null) {
            val bitmap = captureComposeBitmap()
            saveAndMaybeCompare("D3_QUEUE_COMMENTS", fileName, bitmap)
            bitmap.recycle()
        }

        verifyCommentsInteractions(sortRequests, openedReplyParents) { closedReplies }
    }

    private fun verifyCommentsInteractions(
        sortRequests: List<CommentSortMode>,
        openedReplyParents: List<PlayerComment>,
        closedRepliesProvider: () -> Int,
    ) {
        // Verify Hot/Latest segmented control triggers settled-page onSort callback.
        compose.onNodeWithText("热门").assertIsDisplayed()
        compose.onNodeWithText("最新").assertIsDisplayed().performClick()
        compose.waitForIdle()
        assertTrue("Expected onSort(Latest) after settling pager, got $sortRequests", CommentSortMode.Latest in sortRequests)
        compose.onNodeWithText("最新的微风吹过海岸线，听完心情都安静了下来。").assertIsDisplayed()

        // Switch back to Hot and open/close replies thread.
        compose.onNodeWithText("热门").performClick()
        compose.waitForIdle()
        compose.onNodeWithText("回复 12").assertIsDisplayed().performClick()
        compose.waitForIdle()
        assertEquals(1, openedReplyParents.size)
        compose.onNodeWithText("回复").assertIsDisplayed()
        compose.onNodeWithText("同感，这一段的和声铺底非常通透。").assertIsDisplayed()
        compose.onNodeWithText("返回").assertIsDisplayed().performClick()
        compose.waitForIdle()
        assertEquals(1, closedRepliesProvider())
    }

    // -------------------------------------------------------------------------
    // Sample models & harness helpers
    // -------------------------------------------------------------------------

    private fun sampleQueueState(): PlayerUiState {
        val dupSong = Song(
            id = "song-dup-1",
            hash = "hash-1",
            title = "夜航电台 · 超长版本副标题测试 (Extended Studio Session Mix)",
            artist = "林屿 / 北纬二十二度联合乐团",
            album = "蓝色时刻",
            artworkUrl = null,
            durationMs = 248_000L,
            quality = AudioQuality.HighQuality,
            playbackAccess = PlaybackAccess.Free,
        )
        val secondSong = Song(
            id = "song-2",
            hash = "hash-2",
            title = "海风与玻璃琴",
            artist = "陈奕迅",
            album = "夜晚的回响",
            artworkUrl = null,
            durationMs = 215_000L,
            quality = AudioQuality.SuperQuality,
            playbackAccess = PlaybackAccess.Free,
        )
        val thirdSong = Song(
            id = "song-3",
            hash = "hash-3",
            title = "凌晨三点的便利店灯光",
            artist = "苏打绿 / 独立室内乐编曲组",
            album = "城市微光",
            artworkUrl = null,
            durationMs = 294_000L,
            quality = AudioQuality.Standard,
            playbackAccess = PlaybackAccess.Free,
        )
        val entries = listOf(
            PlaybackQueueEntry(
                occurrenceId = PlaybackQueueEntryId("occ-1"),
                song = dupSong,
                source = PlaybackQueueSource.RemoteCatalog,
            ),
            PlaybackQueueEntry(
                occurrenceId = PlaybackQueueEntryId("occ-2"),
                song = secondSong,
                source = PlaybackQueueSource.RemoteCatalog,
            ),
            PlaybackQueueEntry(
                occurrenceId = PlaybackQueueEntryId("occ-3"),
                song = dupSong,
                source = PlaybackQueueSource.RemoteCatalog,
            ),
            PlaybackQueueEntry(
                occurrenceId = PlaybackQueueEntryId("occ-4"),
                song = thirdSong,
                source = PlaybackQueueSource.RemoteCatalog,
            ),
        )
        return PlayerUiState(
            queueEntries = entries,
            currentQueueIndex = 0,
            isPlaying = false,
            positionMs = 45_000L,
            durationMs = 248_000L,
            bufferedPositionMs = 120_000L,
            playbackMode = PlaybackMode.Sequential,
            playbackPhase = PlaybackPhase.Ready,
            playbackError = null,
            hasPrevious = false,
            hasNext = true,
            qualityInfo = null,
        )
    }

    private fun sampleCommentsData(): Triple<PlayerCommentsState.Content, PlayerCommentsState.Content, PlayerRepliesState.Content> {
        val target = CommentsTarget(
            backend = KugouBackend.STANDARD,
            locator = CommentSongLocator.MixSongId("10001"),
            occurrenceId = PlaybackQueueEntryId("occ-1"),
        )
        val resource = CommentResourceRef("10001", KugouBackend.STANDARD)
        val hotParent = PlayerComment(
            key = CommentKey(resource, "c-hot-1"),
            author = CommentAuthor("u-1", "白夜旅人", null),
            body = "前奏刚落下来的时候就像站在清晨的海边，整首歌的空气感特别温柔。",
            providerTimestamp = "2026-11-20 22:14",
            likeCount = 1284,
            replyCount = 12,
        )
        val hotSecond = PlayerComment(
            key = CommentKey(resource, "c-hot-2"),
            author = CommentAuthor("u-2", "SamoyedListener", null),
            body = "副歌的人声和弦乐分层很清楚，Pad 横屏开着歌词看很有氛围。",
            providerTimestamp = "2026-11-19 18:03",
            likeCount = 432,
            replyCount = 0,
        )
        val latestFirst = PlayerComment(
            key = CommentKey(resource, "c-lat-1"),
            author = CommentAuthor("u-3", "南风知意", null),
            body = "最新的微风吹过海岸线，听完心情都安静了下来。",
            providerTimestamp = "刚刚",
            likeCount = 18,
            replyCount = 2,
        )
        val hotState = PlayerCommentsState.Content(
            target = target,
            sort = CommentSortMode.Hot,
            page = CommentsPage(
                resource = resource,
                comments = listOf(hotParent, hotSecond),
                totalCount = 286,
                cacheTimeSeconds = 60,
                endReached = false,
            ),
        )
        val latestState = PlayerCommentsState.Content(
            target = target,
            sort = CommentSortMode.Latest,
            page = CommentsPage(
                resource = resource,
                comments = listOf(latestFirst, hotSecond),
                totalCount = 286,
                cacheTimeSeconds = 60,
                endReached = true,
            ),
        )
        val repliesState = PlayerRepliesState.Content(
            thread = CommentThreadKey(target.key(), resource, hotParent.key.providerCommentId),
            parent = hotParent,
            page = RepliesPage(
                resource = resource,
                parentCommentId = hotParent.key.providerCommentId,
                replies = listOf(
                    CommentReply(
                        key = CommentKey(resource, "r-1"),
                        author = CommentAuthor("u-4", "星野回声", null),
                        body = "同感，这一段的和声铺底非常通透。",
                        providerTimestamp = "2026-11-21 09:10",
                        likeCount = 64,
                        repliedToUserId = "u-1",
                        repliedToUserName = "白夜旅人",
                        repliedToContent = hotParent.body,
                    ),
                ),
                totalCount = 12,
                cacheTimeSeconds = 60,
                endReached = true,
            ),
        )
        return Triple(hotState, latestState, repliesState)
    }

    private fun setOverlayHost(
        widthDp: Int,
        heightDp: Int,
        fontScale: Float,
        darkBackdrop: Boolean,
        content: @Composable () -> Unit,
    ) {
        compose.setContent {
            val baseDensity = LocalDensity.current
            val baseConfig = LocalConfiguration.current
            val overriddenConfig = Configuration(baseConfig).apply {
                screenWidthDp = widthDp
                screenHeightDp = heightDp
                this.fontScale = fontScale
            }
            CompositionLocalProvider(
                LocalConfiguration provides overriddenConfig,
                LocalDensity provides Density(baseDensity.density, fontScale = fontScale),
            ) {
                KugouConceptTheme {
                    Box(
                        modifier = Modifier
                            .size(widthDp.dp, heightDp.dp)
                            .background(
                                Brush.verticalGradient(
                                    if (darkBackdrop) {
                                        listOf(Color(0xFF151824), Color(0xFF221E2E))
                                    } else {
                                        listOf(Color(0xFFF3F8FE), Color(0xFFE5F1FF))
                                    },
                                ),
                            ),
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxSize()
                                .padding(horizontal = 24.dp, vertical = 28.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Text(
                                text = "Samoyed Player Backdrop",
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.SemiBold,
                                color = if (darkBackdrop) Color.White else Color(0xFF0F172A),
                            )
                            Text(
                                text = "${widthDp}x${heightDp}dp · fontScale=$fontScale",
                                style = MaterialTheme.typography.bodyMedium,
                                color = if (darkBackdrop) Color.White.copy(alpha = 0.7f) else Color(0xFF64748B),
                            )
                        }
                        content()
                    }
                }
            }
        }
        compose.waitForIdle()
    }

    private fun captureComposeBitmap(): Bitmap {
        return compose.runOnIdle {
            val decorView = compose.activity.window.decorView
            val width = decorView.width.coerceAtLeast(1)
            val height = decorView.height.coerceAtLeast(1)
            Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888).also { bitmap ->
                val canvas = Canvas(bitmap)
                decorView.draw(canvas)
                windowRootViews().forEach { rootView ->
                    if (rootView !== decorView && rootView.isShown && rootView.width > 0 && rootView.height > 0) {
                        if (rootView.width < bitmap.width || rootView.height < bitmap.height) {
                            canvas.drawColor(AndroidColor.argb(82, 15, 23, 42))
                        }
                        canvas.save()
                        val dx = ((bitmap.width - rootView.width) / 2f).coerceAtLeast(0f)
                        val dy = ((bitmap.height - rootView.height) / 2f).coerceAtLeast(0f)
                        canvas.translate(dx, dy)
                        rootView.draw(canvas)
                        canvas.restore()
                    }
                }
            }
        }
    }

    private fun captureBottomSheetCrop(): Bitmap {
        val full = captureComposeBitmap()
        val startY = (full.height * 0.13f).roundToInt().coerceIn(0, full.height - 1)
        val cropped = Bitmap.createBitmap(full, 0, startY, full.width, (full.height - startY).coerceAtLeast(1))
        full.recycle()
        return cropped
    }

    private fun windowRootViews(): List<View> {
        val wmgClass = Class.forName("android.view.WindowManagerGlobal")
        val wmg = wmgClass.getMethod("getInstance").invoke(null)
        val viewsField = wmgClass.getDeclaredField("mViews").apply { isAccessible = true }
        @Suppress("UNCHECKED_CAST")
        return (viewsField.get(wmg) as? List<View>).orEmpty()
    }

    private fun saveAndMaybeCompare(phaseFolder: String, fileName: String, bitmap: Bitmap) {
        val dir = File(HANDOFF_ROOT, "$phaseFolder/$STAGE")
        dir.mkdirs()
        val outFile = File(dir, fileName)
        outFile.outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
        assertTrue("Screenshot missing or empty: ${outFile.absolutePath}", outFile.exists() && outFile.length() > 0L)

        if (STAGE == "AFTER") {
            val beforeFile = File(HANDOFF_ROOT, "$phaseFolder/BEFORE/$fileName")
            if (beforeFile.exists()) {
                val beforeBmp = BitmapFactory.decodeFile(beforeFile.absolutePath)
                if (beforeBmp != null) {
                    val cmp = sideBySide(beforeBmp, bitmap)
                    beforeBmp.recycle()
                    val cmpName = if (fileName.contains("contact_sheet") || fileName.contains("crop")) {
                        "before_vs_after_comparison.png"
                    } else {
                        "cmp_${fileName}"
                    }
                    File(dir, cmpName).outputStream().use { cmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
                    cmp.recycle()
                }
            }
        }
    }

    private fun stackLabeledCrops(items: List<Pair<String, Bitmap>>): Bitmap {
        val margin = 24
        val headerHeight = 34
        val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = AndroidColor.rgb(15, 23, 42)
            textSize = 22f
            isFakeBoldText = true
        }
        val maxTextWidth = items.maxOfOrNull { kotlin.math.ceil(textPaint.measureText(it.first)).toInt() } ?: 0
        val width = maxOf(items.maxOfOrNull { it.second.width } ?: 600, maxTextWidth) + margin * 2
        val height = items.sumOf { it.second.height + headerHeight + margin } + margin
        val out = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(out)
        canvas.drawColor(AndroidColor.rgb(244, 248, 253))
        val borderPaint = Paint().apply {
            color = AndroidColor.rgb(203, 213, 225)
            style = Paint.Style.STROKE
            strokeWidth = 2f
        }
        var y = margin
        items.forEach { (label, bmp) ->
            canvas.drawText(label, margin.toFloat(), (y + 24).toFloat(), textPaint)
            y += headerHeight
            canvas.drawBitmap(bmp, margin.toFloat(), y.toFloat(), null)
            canvas.drawRect(
                AndroidRect(margin, y, margin + bmp.width, y + bmp.height),
                borderPaint,
            )
            y += bmp.height + margin
        }
        return out
    }

    private fun sideBySide(before: Bitmap, after: Bitmap): Bitmap {
        val gap = 24
        val header = 36
        val width = before.width + after.width + gap * 3
        val height = maxOf(before.height, after.height) + header + gap * 2
        val out = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(out)
        canvas.drawColor(AndroidColor.rgb(241, 245, 249))
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = AndroidColor.rgb(15, 23, 42)
            textSize = 24f
            isFakeBoldText = true
        }
        canvas.drawText("BEFORE", gap.toFloat(), gap + 24f, paint)
        canvas.drawText("AFTER", (gap * 2 + before.width).toFloat(), gap + 24f, paint)
        canvas.drawBitmap(before, gap.toFloat(), (gap + header).toFloat(), null)
        canvas.drawBitmap(after, (gap * 2 + before.width).toFloat(), (gap + header).toFloat(), null)
        return out
    }

    private companion object {
        val HANDOFF_ROOT = System.getenv("SAMOYED_VISUAL_D_OUTPUT_ROOT")
            ?: "build/outputs/third-batch-visual-d"
        const val STAGE = "AFTER"
    }
}
