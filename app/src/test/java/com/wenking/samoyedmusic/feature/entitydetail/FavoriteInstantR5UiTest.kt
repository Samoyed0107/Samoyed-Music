package com.wenking.samoyedmusic.feature.entitydetail

import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.mutableStateOf
import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.View
import android.view.ViewGroup
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import com.wenking.samoyedmusic.core.design.KugouConceptTheme
import com.wenking.samoyedmusic.core.model.*
import com.wenking.samoyedmusic.data.remote.kugou.*
import com.wenking.samoyedmusic.feature.account.auth.*
import com.wenking.samoyedmusic.feature.library.components.LibraryIconGraphic
import com.wenking.samoyedmusic.feature.playlist.PlaylistHeader
import com.wenking.samoyedmusic.feature.playlist.FakePlaylistDetailData
import com.wenking.samoyedmusic.feature.video.RemoteVideoMetadataActions
import com.wenking.samoyedmusic.feature.video.VideoFullscreenCircleAction
import com.wenking.samoyedmusic.playback.*
import kotlinx.coroutines.*
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w1200dp-h1600dp-mdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class FavoriteInstantR5UiTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    @Test fun liteUnknownClickProjectsBeforeAccountReadReturnsAndSubmitsOnce() {
        val album = LiteAlbumId.of(789)
        val detail = LiteAlbumDetail(album, "Album", null, null, null, null, null, null, null,
            null, "Singer", null, null, listOf(LiteAlbumAuthor("3520", "Singer")), null)
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val owner = LiteAlbumStateOwner(LiteAlbumRepository {
            LiteAlbumLoad.DetailOnly(detail, LiteAlbumFailure.Transport("no songs"))
        }, scope).also { it.ensureAlbum(album) }
        val readResponse = CompletableDeferred<AuthenticatedResponse>()
        var reads = 0
        var writes = 0
        val auth = AuthenticatedRequestContext(AccountIdentity(AccountProvider.KUGOU, "r5-ui"),
            SessionGeneration(91, KugouSessionNamespace.LITE), AccountProvider.KUGOU,
            AuthenticatedDeviceContext("mid", "uuid", "dfid", "android"),
            AuthenticatedRequestExecutor { reads++; readResponse.await() },
            sessionNamespace = KugouSessionNamespace.LITE)
        val player = PlayerUiState(emptyList(), -1, false, 0, 0, 0, PlaybackMode.Sequential,
            PlaybackPhase.Idle, null, false, false, null)
        try {
            compose.setContent {
                KugouConceptTheme {
                    LiteAlbumDetailDestination(album, {}, player, { _, _ -> }, {},
                        onDownloadsAdmitted = { error("No download") }, accountContext = auth,
                        onCollectAlbum = { writes++ }, stateOwner = owner)
                }
            }
            compose.onNodeWithContentDescription("收藏状态待核对 · 点此收藏").performClick()
            compose.onNode(isSelected()).assertExists().assertHasNoClickAction()
            compose.onNodeWithText("收藏中 · 待确认").assertExists()
            compose.runOnIdle { assertFalse(readResponse.isCompleted); assertEquals(1, writes); assertEquals(1, reads) }
            assertRed(compose.onNode(isSelected()))
        } finally { scope.cancel() }
    }

    @Test fun mvMetadataAndFullscreenKeepRedHeartWhilePendingDisabled() {
        val pending = mutableStateOf(false)
        val video = Video(RemoteCatalogRef(RemoteCatalogProvider.Kugou, RemoteCatalogEntityKind.Video, "3520"), "MV", 1000)
        compose.setContent {
            KugouConceptTheme {
                Column {
                    RemoteVideoMetadataActions(video, pending.value, { pending.value = true },
                        favoriteLabel = if (pending.value) "收藏中" else "收藏", favoriteEnabled = !pending.value,
                        downloadLabel = "下载", downloadEnabled = false, onDownload = {}, onShare = {})
                    VideoFullscreenCircleAction(LibraryIconGraphic.EmptyCollection, "Fullscreen heart", {},
                        selected = pending.value, enabled = !pending.value)
                }
            }
        }
        compose.onNodeWithContentDescription("收藏").performClick()
        compose.onNodeWithContentDescription("收藏中").assertIsNotEnabled()
        assertRed(compose.onNodeWithContentDescription("收藏中"))
        assertRed(compose.onNodeWithContentDescription("Fullscreen heart"))
    }

    @Test fun playlistHeaderKeepsRedSelectionWhilePendingDisabled() {
        val pending = mutableStateOf(false)
        compose.setContent {
            KugouConceptTheme {
                PlaylistHeader(FakePlaylistDetailData.allDetails.first(), {}, {}, {}, {},
                    showSaveAction = true, isSaved = pending.value,
                    saveActionEnabled = !pending.value,
                    saveActionLabel = if (pending.value) "收藏中" else "收藏",
                    onToggleSaved = { pending.value = true }, showDeleteAction = false, onDeletePlaylist = {})
            }
        }
        compose.onNodeWithContentDescription("收藏").performClick()
        val button = compose.onNodeWithContentDescription("收藏中")
        button.assertIsSelected().assertIsNotEnabled()
        assertRed(button)
    }

    private fun assertRed(node: SemanticsNodeInteraction) {
        val bounds = node.fetchSemanticsNode().boundsInRoot
        compose.runOnIdle {
            val view = requireNotNull(findComposeView(compose.activity.window.decorView))
            val bitmap = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
            try {
                view.draw(Canvas(bitmap))
                var count = 0
                for (y in bounds.top.toInt() until bounds.bottom.toInt()) {
                    for (x in bounds.left.toInt() until bounds.right.toInt()) {
                        val color = bitmap.getPixel(x, y)
                        val r = android.graphics.Color.red(color)
                        if (r > 165 && r > android.graphics.Color.green(color) * 1.5f &&
                            r > android.graphics.Color.blue(color) * 1.2f) count++
                    }
                }
                assertTrue("A selected pending heart must remain visibly red", count > 3)
            } finally { bitmap.recycle() }
        }
    }

    private fun findComposeView(view: View): View? {
        if (view.javaClass.simpleName == "AndroidComposeView") return view
        if (view is ViewGroup) for (index in 0 until view.childCount)
            findComposeView(view.getChildAt(index))?.let { return it }
        return null
    }
}
