package com.wenking.samoyedmusic.feature.favorite

import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.View
import android.view.ViewGroup
import androidx.activity.ComponentActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import com.wenking.samoyedmusic.core.design.KugouConceptTheme
import com.wenking.samoyedmusic.core.model.AudioQuality
import com.wenking.samoyedmusic.core.model.PlaybackAccess
import com.wenking.samoyedmusic.core.model.Song
import com.wenking.samoyedmusic.feature.download.ManagedDownloadPlan
import com.wenking.samoyedmusic.feature.download.ProductionDownloadLibrary
import com.wenking.samoyedmusic.feature.songaction.SongActionRequest
import com.wenking.samoyedmusic.playback.FakePlayerController
import java.io.File
import java.lang.reflect.Proxy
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
class PadFavoritesSongsViewPhoneTest {
    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    @Test
    @Config(qualifiers = "w393dp-h852dp")
    fun phoneFavorites_rendersPhoneCompactRowsAndPreservesPlayOverflowAndSelection() {
        val songs = sampleSongs()
        var playedIndex = -1
        var capturedRequest: SongActionRequest? = null

        compose.setContent {
            KugouConceptTheme {
                Box(
                    modifier = Modifier
                        .size(393.dp, 760.dp)
                        .background(Color(0xFFF8FCFF)),
                ) {
                    PadFavoritesSongsView(
                        songs = songs,
                        playerState = FakePlayerController(
                            queue = songs,
                            initialQueueIndex = 0,
                            initiallyPlaying = true,
                        ).state,
                        onPlayQueue = { _, index -> playedIndex = index },
                        onQueueNext = {},
                        onPlayPause = {},
                        onSongActionRequest = { capturedRequest = it },
                        downloadLibrary = testDownloadLibrary(),
                        onAddToPlaylist = {},
                    )
                }
            }
        }
        compose.waitForIdle()

        // Phone omits Pad table header, ordinal column, and duration column.
        compose.onNodeWithText("时长").assertDoesNotExist()
        compose.onNodeWithText("01").assertDoesNotExist()
        compose.onNodeWithText("4:12").assertDoesNotExist()
        compose.onNodeWithText("3:58").assertDoesNotExist()

        // Verify factual song metadata, badges, and 2-line hierarchy.
        val title1 = compose.onNodeWithText("Take Me Hand", useUnmergedTree = true)
        val artist1 = compose.onNodeWithText("DAISHI DANCE", useUnmergedTree = true)
        val sq1 = compose.onNodeWithText("SQ", useUnmergedTree = true)
        val vipNodes = compose.onAllNodesWithText("VIP", useUnmergedTree = true)
        val vip1 = vipNodes[0]
        title1.assertIsDisplayed()
        artist1.assertIsDisplayed()
        sq1.assertIsDisplayed()
        vip1.assertIsDisplayed()
        assertEquals(2, vipNodes.fetchSemanticsNodes().size)
        assertTrue(sq1.fetchSemanticsNode().boundsInRoot.top >= title1.fetchSemanticsNode().boundsInRoot.bottom)
        assertTrue(vip1.fetchSemanticsNode().boundsInRoot.top >= title1.fetchSemanticsNode().boundsInRoot.bottom)
        assertTrue(artist1.fetchSemanticsNode().boundsInRoot.top >= title1.fetchSemanticsNode().boundsInRoot.bottom)

        // Capture real Phone Favorites PNG for visual audit.
        captureBitmap(File("build/outputs/songrow-previews/favorites_phone_393dp.png"))

        // Clicking row 2 dispatches real playback queue index.
        compose.onNodeWithContentDescription("播放我用什么把你留住").performClick()
        assertEquals(1, playedIndex)

        // Clicking row 2 overflow dispatches SongActionRequest with real window anchor.
        compose.onNodeWithContentDescription("我用什么把你留住的更多操作").performClick()
        assertNotNull(capturedRequest)
        assertEquals(songs[1].id, capturedRequest!!.song.id)
        assertNotNull(capturedRequest!!.anchor)

        // Entering Manage switches rows into batch-selection mode cleanly.
        compose.onNodeWithContentDescription("管理").performClick()
        compose.waitForIdle()
        compose.onNodeWithText("全选").assertIsDisplayed()
        compose.onNodeWithContentDescription("我用什么把你留住的更多操作").assertDoesNotExist()
        compose.onNodeWithContentDescription("选择我用什么把你留住").performClick()
        compose.waitForIdle()
        compose.onNodeWithText("已选 1 项").assertIsDisplayed()
        assertEquals(1, playedIndex)
        captureBitmap(File("build/outputs/songrow-previews/favorites_phone_393dp_selection.png"))
    }

    @Test
    @Config(qualifiers = "w960dp-h700dp")
    fun padFavorites_preservesTableHeaderAndColumns() {
        val songs = sampleSongs()
        compose.setContent {
            KugouConceptTheme {
                Box(
                    modifier = Modifier
                        .size(960.dp, 700.dp)
                        .background(Color(0xFFF8FCFF)),
                ) {
                    PadFavoritesSongsView(
                        songs = songs,
                        playerState = FakePlayerController(
                            queue = songs,
                            initialQueueIndex = 0,
                            initiallyPlaying = true,
                        ).state,
                        onPlayQueue = { _, _ -> },
                        onQueueNext = {},
                        onPlayPause = {},
                        onSongActionRequest = {},
                        downloadLibrary = testDownloadLibrary(),
                        onAddToPlaylist = {},
                    )
                }
            }
        }
        compose.waitForIdle()

        compose.onNodeWithText("#").assertIsDisplayed()
        compose.onNodeWithText("歌曲").assertIsDisplayed()
        compose.onNodeWithText("时长").assertIsDisplayed()
        compose.onNodeWithText("操作").assertIsDisplayed()
        compose.onNodeWithText("02", useUnmergedTree = true).assertIsDisplayed()
        compose.onNodeWithText("3:58", useUnmergedTree = true).assertIsDisplayed()

        captureBitmap(File("build/outputs/songrow-previews/favorites_pad_960dp.png"))
    }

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

    private fun sampleSongs(): List<Song> = listOf(
        Song(
            id = "fav-1",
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
            id = "fav-2",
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
            id = "fav-3",
            hash = "cccccccccccccccccccccccccccccccc",
            title = "这是一首超长歌名用来验证收藏页面真实手机宽度的布局表现",
            artist = "超长歌手名称组合测试不会把高品质和会员标签挤没",
            album = null,
            artworkUrl = null,
            durationMs = 205_000L,
            quality = AudioQuality.HiRes,
            playbackAccess = PlaybackAccess.VipRequired,
        ),
    )

    private fun testDownloadLibrary(): ProductionDownloadLibrary {
        return Proxy.newProxyInstance(
            ProductionDownloadLibrary::class.java.classLoader,
            arrayOf(ProductionDownloadLibrary::class.java),
        ) { proxy, method, args ->
            when (method.name) {
                "getDownloadedTracks", "getDownloadedVideos", "getActiveDownloads" -> emptyList<Any>()
                "isRootReady" -> true
                "planDownloads" -> {
                    @Suppress("UNCHECKED_CAST")
                    val selected = (args?.firstOrNull() as? Collection<Song>)?.toList().orEmpty()
                    ManagedDownloadPlan(
                        selectedSongs = selected,
                        alreadyDownloadedSongs = emptyList(),
                        activeSongs = emptyList(),
                        deletingSongs = emptyList(),
                        pausedSongs = emptyList(),
                        failedSongs = emptyList(),
                        deleteFailedSongs = emptyList(),
                        missingSongs = selected,
                        unverifiedSongs = emptyList(),
                        eligibleMissingSongs = selected,
                        unavailableSongs = emptyList(),
                        isRootReady = true,
                    )
                }
                "hashCode" -> 0
                "equals" -> proxy === args?.firstOrNull()
                "toString" -> "TestFavoritesDownloadLibrary"
                else -> error("Unexpected download library access: ${method.name}")
            }
        } as ProductionDownloadLibrary
    }
}
