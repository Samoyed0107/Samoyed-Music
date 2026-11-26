package com.wenking.samoyedmusic.feature.playlist

import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.View
import android.view.ViewGroup
import androidx.activity.ComponentActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.wenking.samoyedmusic.core.design.KugouConceptTheme
import com.wenking.samoyedmusic.core.model.AudioQuality
import com.wenking.samoyedmusic.core.model.PlaybackAccess
import com.wenking.samoyedmusic.core.model.PlaylistOrigin
import com.wenking.samoyedmusic.core.model.PlaylistSummary
import com.wenking.samoyedmusic.core.model.PlaylistWriteOwnership
import com.wenking.samoyedmusic.core.model.Song
import com.wenking.samoyedmusic.feature.download.DownloadCapabilityResult
import com.wenking.samoyedmusic.feature.download.DownloadQualityCapabilityRepository
import com.wenking.samoyedmusic.feature.songaction.SongActionRequest
import com.wenking.samoyedmusic.playback.FakePlayerController
import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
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
class PlaylistDetailPhoneResponsiveTest {
    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    @Test
    @Config(qualifiers = "w360dp-h780dp")
    fun phone360dp_1_0_headerActionsCreatorAndToolbarDoNotClipOrOverflow() {
        val detail = sampleDetail()
        val widthPx = setPlaylistContent(detail = detail, width = 360.dp, height = 740.dp)

        assertCommonPhoneHeaderAndToolbarBounds(widthPx = widthPx, songCount = detail.tracks.size)
        compose.onNodeWithText("多\n选", useUnmergedTree = true).assertDoesNotExist()
        captureBitmap(File("build/outputs/r1-previews/playlist_phone_360dp_1_0.png"))
    }

    @Test
    @Config(qualifiers = "w393dp-h852dp")
    fun phone393dp_1_0_rendersPhoneCompactRowsInteractionsAndBottomClearance() {
        val detail = sampleDetail()
        val listState = LazyListState()
        var playedIndex = -1
        var capturedRequest: SongActionRequest? = null
        lateinit var scope: CoroutineScope
        val heightDp = 760.dp

        var widthPx = 0f
        var heightPx = 0f
        var ninetySixDpPx = 0f
        compose.setContent {
            scope = rememberCoroutineScope()
            val density = LocalDensity.current
            widthPx = with(density) { 393.dp.toPx() }
            heightPx = with(density) { heightDp.toPx() }
            ninetySixDpPx = with(density) { 96.dp.toPx() }
            KugouConceptTheme {
                Box(
                    modifier = Modifier
                        .size(393.dp, heightDp)
                        .background(Color(0xFFF8FCFF)),
                ) {
                    PlaylistDetailScreen(
                        detail = detail,
                        playerState = FakePlayerController(
                            queue = detail.tracks,
                            initialQueueIndex = 0,
                            initiallyPlaying = true,
                        ).state,
                        onBack = {},
                        onPlayQueue = { _, index -> playedIndex = index },
                        onEnqueueNext = {},
                        onPlayPause = {},
                        onSongActionRequest = { capturedRequest = it },
                        onVideoClick = {},
                        showSaveAction = true,
                        showDeleteAction = true,
                        downloadQualityCapabilityRepository = DownloadQualityCapabilityRepository {
                            DownloadCapabilityResult.Success(emptyList())
                        },
                        listState = listState,
                    )
                }
            }
        }
        compose.waitForIdle()

        // Phone omits Pad table header, ordinal column, and duration column.
        compose.onNodeWithText("#").assertDoesNotExist()
        compose.onNodeWithText("时长").assertDoesNotExist()
        compose.onNodeWithText("操作").assertDoesNotExist()
        compose.onNodeWithText("01", useUnmergedTree = true).assertDoesNotExist()
        compose.onNodeWithText("4:12", useUnmergedTree = true).assertDoesNotExist()

        assertCommonPhoneHeaderAndToolbarBounds(widthPx = widthPx, songCount = detail.tracks.size)

        // Verify PhoneCompact row 2-line hierarchy (title above quality/VIP/artist).
        val title1 = compose.onNodeWithText("Take Me Hand", useUnmergedTree = true).assertIsDisplayed()
        val artist1 = compose.onNodeWithText("DAISHI DANCE", useUnmergedTree = true).assertIsDisplayed()
        val sq1 = compose.onAllNodesWithText("SQ", useUnmergedTree = true)[0].assertIsDisplayed()
        val vip1 = compose.onAllNodesWithText("VIP", useUnmergedTree = true)[0].assertIsDisplayed()
        assertTrue(sq1.boundsTop() >= title1.boundsBottom())
        assertTrue(vip1.boundsTop() >= title1.boundsBottom())
        assertTrue(artist1.boundsTop() >= title1.boundsBottom())

        captureBitmap(File("build/outputs/r1-previews/playlist_phone_393dp_1_0.png"))

        // Row playback + overflow + Play All.
        compose.onNodeWithContentDescription("播放我用什么把你留住").performClick()
        assertEquals(1, playedIndex)

        compose.onNodeWithContentDescription("我用什么把你留住的更多操作").performClick()
        assertNotNull(capturedRequest)
        assertEquals(detail.tracks[1].id, capturedRequest!!.song.id)
        assertNotNull(capturedRequest!!.anchor)

        compose.onNodeWithContentDescription("播放全部歌曲").performClick()
        assertEquals(0, playedIndex)

        // Sort picker opens, selects 歌曲名, and restores 歌单顺序 cleanly.
        compose.onNodeWithContentDescription("排序").performClick()
        compose.waitForIdle()
        compose.onNodeWithText("歌单顺序").assertIsDisplayed()
        compose.onNodeWithText("歌曲名").assertIsDisplayed().performClick()
        compose.waitForIdle()
        compose.onNodeWithContentDescription("排序").performClick()
        compose.waitForIdle()
        compose.onNodeWithText("歌单顺序").assertIsDisplayed().performClick()
        compose.waitForIdle()

        // Search activates, filters, and cancels cleanly.
        compose.onNodeWithContentDescription("搜索").performClick()
        compose.waitForIdle()
        compose.onNodeWithText("搜索歌曲或歌手").assertIsDisplayed()
        compose.onNode(hasSetTextAction()).performTextReplacement("DAISHI")
        compose.waitForIdle()
        compose.onNodeWithText("Take Me Hand", useUnmergedTree = true).assertIsDisplayed()
        compose.onNodeWithText("我用什么把你留住", useUnmergedTree = true).assertDoesNotExist()
        compose.onNodeWithContentDescription("取消集合搜索").performClick()
        compose.waitForIdle()
        compose.onNodeWithText("我用什么把你留住", useUnmergedTree = true).assertExists()

        // Multiselect activates, toggles item, and exits cleanly.
        compose.onNodeWithContentDescription("多选").performClick()
        compose.waitForIdle()
        compose.onNodeWithText("全选").assertIsDisplayed()
        compose.onNodeWithContentDescription("选择我用什么把你留住").performClick()
        compose.waitForIdle()
        compose.onNodeWithText("已选 1 项").assertIsDisplayed()
        compose.onNodeWithText("完成").performClick()
        compose.waitForIdle()

        // Scroll to the very bottom and confirm PhoneBottomContentInset keeps the last song clear of MiniPlayer.
        compose.runOnIdle {
            scope.launch {
                val totalItems = listState.layoutInfo.totalItemsCount
                if (totalItems > 0) {
                    listState.scrollToItem(totalItems - 1, 10_000)
                }
            }
        }
        compose.waitForIdle()
        val lastRow = compose.onNodeWithContentDescription("播放最后一首验证底部留白").assertIsDisplayed()
        assertTrue(
            "Expected last song bottom (${lastRow.boundsBottom()}) <= ${heightPx - ninetySixDpPx}",
            lastRow.boundsBottom() <= heightPx - ninetySixDpPx,
        )
    }

    @Test
    @Config(qualifiers = "w393dp-h852dp")
    fun phone393dp_1_3_largeFontScalePreservesBoundsAndButtons() {
        val detail = sampleDetail()
        val widthPx = setPlaylistContent(detail = detail, width = 393.dp, height = 760.dp, fontScale = 1.3f)

        assertCommonPhoneHeaderAndToolbarBounds(widthPx = widthPx, songCount = detail.tracks.size)
        captureBitmap(File("build/outputs/r1-previews/playlist_phone_393dp_1_3.png"))
    }

    @Test
    @Config(qualifiers = "w393dp-h852dp")
    fun phone393dp_1_6_maxFontScaleWrapsCleanlyWithoutClipping() {
        val detail = sampleDetail()
        val widthPx = setPlaylistContent(detail = detail, width = 393.dp, height = 760.dp, fontScale = 1.6f)

        assertCommonPhoneHeaderAndToolbarBounds(widthPx = widthPx, songCount = detail.tracks.size)
        captureBitmap(File("build/outputs/r1-previews/playlist_phone_393dp_1_6.png"))
    }

    @Test
    @Config(qualifiers = "w430dp-h932dp")
    fun phone430dp_1_0_rendersCleanlyWithoutHorizontalOverflow() {
        val detail = sampleDetail()
        val widthPx = setPlaylistContent(detail = detail, width = 430.dp, height = 840.dp)

        assertCommonPhoneHeaderAndToolbarBounds(widthPx = widthPx, songCount = detail.tracks.size)
        captureBitmap(File("build/outputs/r1-previews/playlist_phone_430dp_1_0.png"))
    }

    @Test
    @Config(qualifiers = "w960dp-h700dp")
    fun pad960dp_preservesPadHeaderTableHeaderAndColumns() {
        val detail = sampleDetail()
        setPlaylistContent(detail = detail, width = 960.dp, height = 700.dp)

        compose.onNodeWithText("#").assertIsDisplayed()
        compose.onNodeWithText("歌曲").assertIsDisplayed()
        compose.onNodeWithText("时长").assertIsDisplayed()
        compose.onNodeWithText("操作").assertIsDisplayed()
        compose.onNodeWithText("02", useUnmergedTree = true).assertIsDisplayed()
        compose.onNodeWithText("3:58", useUnmergedTree = true).assertIsDisplayed()
        compose.onNodeWithText("下载", useUnmergedTree = true).assertIsDisplayed()
        compose.onNodeWithText("分享", useUnmergedTree = true).assertIsDisplayed()
        compose.onNodeWithText("删除", useUnmergedTree = true).assertIsDisplayed()
        compose.onNodeWithText("播放全部", useUnmergedTree = true).assertIsDisplayed()
        compose.onNodeWithText("排序", useUnmergedTree = true).assertIsDisplayed()
        compose.onNodeWithText("多选", useUnmergedTree = true).assertIsDisplayed()

        captureBitmap(File("build/outputs/r1-previews/playlist_pad_960dp.png"))
    }

    private fun setPlaylistContent(
        detail: PlaylistDetail,
        width: Dp,
        height: Dp,
        fontScale: Float = 1.0f,
    ): Float {
        var widthPx = 0f
        compose.setContent {
            val baseDensity = LocalDensity.current
            val scaledDensity = Density(baseDensity.density, fontScale = fontScale)
            widthPx = with(scaledDensity) { width.toPx() }
            CompositionLocalProvider(LocalDensity provides scaledDensity) {
                KugouConceptTheme {
                    Box(
                        modifier = Modifier
                            .size(width, height)
                            .background(Color(0xFFF8FCFF)),
                    ) {
                        PlaylistDetailScreen(
                            detail = detail,
                            playerState = FakePlayerController(
                                queue = detail.tracks,
                                initialQueueIndex = 0,
                                initiallyPlaying = true,
                            ).state,
                            onBack = {},
                            onPlayQueue = { _, _ -> },
                            onEnqueueNext = {},
                            onPlayPause = {},
                            onSongActionRequest = {},
                            onVideoClick = {},
                            showSaveAction = true,
                            showDeleteAction = true,
                            downloadQualityCapabilityRepository = DownloadQualityCapabilityRepository {
                                DownloadCapabilityResult.Success(emptyList())
                            },
                        )
                    }
                }
            }
        }
        compose.waitForIdle()
        return widthPx
    }

    private fun assertCommonPhoneHeaderAndToolbarBounds(widthPx: Float, songCount: Int) {
        compose.onNodeWithContentDescription("返回").assertIsDisplayed().assertWithinWidth(widthPx)
        compose.onNodeWithText("恢复歌单", useUnmergedTree = true).assertIsDisplayed().assertWithinWidth(widthPx)
        compose.onNodeWithText("哈哈哈哈哈哈哈哈哈哈哈哈", useUnmergedTree = true)
            .assertIsDisplayed()
            .assertWithinWidth(widthPx)
        compose.onNodeWithText("✓", useUnmergedTree = true).assertIsDisplayed().assertWithinWidth(widthPx)

        val saveNode = compose.onNodeWithText("收藏", useUnmergedTree = true).assertIsDisplayed().assertWithinWidth(widthPx)
        val downloadNode = compose.onNodeWithText("下载", useUnmergedTree = true).assertIsDisplayed().assertWithinWidth(widthPx)
        val shareNode = compose.onNodeWithText("分享", useUnmergedTree = true).assertIsDisplayed().assertWithinWidth(widthPx)
        compose.onNodeWithText("删除", useUnmergedTree = true).assertIsDisplayed().assertWithinWidth(widthPx)

        assertTrue(
            "Expected 收藏/下载/分享 labels to keep readable non-crushed width",
            shareNode.boundsWidth() >= downloadNode.boundsWidth() * 0.8f &&
                saveNode.boundsWidth() >= downloadNode.boundsWidth() * 0.8f,
        )

        compose.onNodeWithText("播放全部", useUnmergedTree = true).assertIsDisplayed().assertWithinWidth(widthPx)
        compose.onNodeWithText("${songCount}首歌曲", useUnmergedTree = true).assertIsDisplayed().assertWithinWidth(widthPx)
        compose.onNodeWithContentDescription("搜索").assertIsDisplayed().assertWithinWidth(widthPx)
        compose.onNodeWithContentDescription("排序").assertIsDisplayed().assertWithinWidth(widthPx)
        compose.onNodeWithContentDescription("多选").assertIsDisplayed().assertWithinWidth(widthPx)
    }

    private fun SemanticsNodeInteraction.assertWithinWidth(widthPx: Float): SemanticsNodeInteraction {
        val node: SemanticsNode = fetchSemanticsNode()
        assertTrue(
            "Expected left (${node.boundsInRoot.left}) >= 0 for ${node.config}",
            node.boundsInRoot.left >= -1f,
        )
        assertTrue(
            "Expected right (${node.boundsInRoot.right}) <= $widthPx for ${node.config}",
            node.boundsInRoot.right <= widthPx + 1f,
        )
        return this
    }

    private fun SemanticsNodeInteraction.boundsTop(): Float = fetchSemanticsNode().boundsInRoot.top
    private fun SemanticsNodeInteraction.boundsBottom(): Float = fetchSemanticsNode().boundsInRoot.bottom
    private fun SemanticsNodeInteraction.boundsWidth(): Float = fetchSemanticsNode().boundsInRoot.width

    private fun captureBitmap(targetFile: File) {
        targetFile.parentFile?.mkdirs()
        compose.runOnIdle {
            val view = requireNotNull(findComposeView(compose.activity.window.decorView))
            val bitmap = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
            try {
                view.draw(Canvas(bitmap))
                targetFile.outputStream().use { out ->
                    bitmap.compress(Bitmap.CompressFormat.PNG, 100, out)
                }
            } finally {
                bitmap.recycle()
            }
        }
    }

    private fun findComposeView(view: View): View? {
        if (view.javaClass.simpleName == "AndroidComposeView") return view
        if (view is ViewGroup) {
            for (index in 0 until view.childCount) {
                findComposeView(view.getChildAt(index))?.let { return it }
            }
        }
        return null
    }

    private fun sampleDetail(): PlaylistDetail {
        val baseSongs = listOf(
            Song(
                id = "pl-1",
                hash = "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa",
                title = "Take Me Hand",
                artist = "DAISHI DANCE",
                album = "Melodies",
                artworkUrl = null,
                durationMs = 252_000L,
                quality = AudioQuality.SuperQuality,
                playbackAccess = PlaybackAccess.VipRequired,
            ),
            Song(
                id = "pl-2",
                hash = "bbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbb",
                title = "我用什么把你留住",
                artist = "福禄寿FloruitShow",
                album = "我用什么把你留住",
                artworkUrl = null,
                durationMs = 238_000L,
                quality = AudioQuality.HighQuality,
                playbackAccess = PlaybackAccess.Free,
            ),
            Song(
                id = "pl-3",
                hash = "cccccccccccccccccccccccccccccccc",
                title = "Illusionary Daytime (超长标题适配测试不会挤没副标题)",
                artist = "MayPiano / Shirfine",
                album = null,
                artworkUrl = null,
                durationMs = 205_000L,
                quality = AudioQuality.HiRes,
                playbackAccess = PlaybackAccess.VipRequired,
            ),
        )
        val filler = (4..14).map { index ->
            Song(
                id = "pl-$index",
                hash = "ddddddddddddddddddddddddddddddd$index".take(32),
                title = "歌单示例曲目 $index",
                artist = "测试歌手 $index",
                album = null,
                artworkUrl = null,
                durationMs = 180_000L + index * 1_000L,
                quality = if (index % 2 == 0) AudioQuality.SuperQuality else AudioQuality.HiRes,
                playbackAccess = if (index % 3 == 0) PlaybackAccess.VipRequired else PlaybackAccess.Free,
            )
        }
        val last = Song(
            id = "pl-15",
            hash = "eeeeeeeeeeeeeeeeeeeeeeeeeeeeeeee",
            title = "最后一首验证底部留白",
            artist = "Animenz",
            album = null,
            artworkUrl = null,
            durationMs = 341_000L,
            quality = AudioQuality.HiRes,
            playbackAccess = PlaybackAccess.Free,
        )
        val songs = baseSongs + filler + last
        return PlaylistDetail(
            playlist = PlaylistSummary(
                id = "playlist-r1-test",
                title = "恢复歌单",
                songCount = songs.size,
                description = "深夜循环与纯音乐精选集",
                origin = PlaylistOrigin.PersonalLibrary,
                writeOwnership = PlaylistWriteOwnership.OwnedWritable,
            ),
            creator = "哈哈哈哈哈哈哈哈哈哈哈哈",
            description = "深夜循环与纯音乐精选集",
            tags = listOf("华语", "夜晚", "流行"),
            tracks = songs,
            downloadCapabilities = songs.map(::playlistTrackDownloadCapabilityFor),
            creatorVerified = true,
        )
    }
}
