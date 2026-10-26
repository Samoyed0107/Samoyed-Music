package com.wenking.samoyedmusic.feature.download

import androidx.compose.runtime.*
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import com.wenking.samoyedmusic.core.design.KugouConceptTheme
import com.wenking.samoyedmusic.data.remote.kugou.*
import com.wenking.samoyedmusic.feature.entitydetail.*
import com.wenking.samoyedmusic.playback.emptyPlaybackControllerState
import kotlinx.coroutines.*
import org.junit.*
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Actual native Lite Album production surface, offline recorded album and fake privilege transport. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w1200dp-h1600dp", shadows = [R6DownloadCapabilityShadow::class],
    instrumentedPackages = ["com.wenking.samoyedmusic.data.remote.kugou.download"])
class LiteDownloadD1R2AlbumSurfaceCounterexampleTest {
    @get:Rule val compose = createComposeRule()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    @Before fun reset() { R6DownloadCapabilityShadow.access = DownloadAccess.Free }
    @After fun cleanup() { scope.cancel(); R6DownloadCapabilityShadow.access = DownloadAccess.Free }

    private fun renderAlbum() {
        val id = LiteAlbumId.of(960399)
        fun fixture(name: String) = javaClass.classLoader!!.getResource("lite-album-real/$name")!!.readText()
        val detail = (KugouLiteAlbumRealResponse.detail(id, 200, fixture("detail.json")) as LiteAlbumParsed.Success).value
        val page = (KugouLiteAlbumRealResponse.songs(id, 1, 30, 200, fixture("songlist.json")) as LiteAlbumParsed.Success).value
        val owner = LiteAlbumStateOwner(LiteAlbumRepository {
            LiteAlbumLoad.Content(detail, page.copy(members = page.members.take(1)))
        }, scope)
        compose.setContent { KugouConceptTheme {
            LiteAlbumDetailDestination(id, {}, emptyPlaybackControllerState(), { _, _ -> }, {},
                onDownloadsAdmitted = { error("Review test must not submit a download") }, stateOwner = owner)
        } }
    }

    @Test fun UI02_nativeLiteAlbumOverflowMustOpenSharedSongActions() {
        renderAlbum()
        compose.onAllNodes(hasContentDescription("的更多操作", substring = true)).onFirst().performClick()
        compose.onNodeWithText("下一首播放").assertExists()
        compose.onNodeWithText("歌曲信息").assertExists()
    }

    @Test fun UI02_nativeLiteAlbumVipCapabilityMustReachAdmissionInsteadOfPermanentPickerGate() {
        R6DownloadCapabilityShadow.access = DownloadAccess.VipRequired
        renderAlbum()
        compose.onAllNodes(hasContentDescription("的更多操作", substring = true)).onFirst().performClick()
        compose.onAllNodesWithText("下载").onLast().performClick()
        compose.onNodeWithText("选择下载音质").assertExists()
        compose.onNodeWithText("标准音质").assertIsEnabled()
    }
}
