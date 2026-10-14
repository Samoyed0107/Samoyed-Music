package com.wenking.samoyedmusic.feature.playlist.remote

import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.assertIsNotEnabled
import com.wenking.samoyedmusic.core.design.KugouConceptTheme
import com.wenking.samoyedmusic.core.model.*
import com.wenking.samoyedmusic.core.remote.*
import com.wenking.samoyedmusic.data.remote.kugou.*
import com.wenking.samoyedmusic.feature.playlist.*
import com.wenking.samoyedmusic.playback.FakePlayerController
import kotlinx.coroutines.*
import okhttp3.HttpUrl.Companion.toHttpUrl
import org.junit.Assert.*
import org.junit.*
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w1200dp-h1600dp")
class KugouLitePlaylistDetailUiTest {
    @get:Rule val compose = createComposeRule()

    @Test fun search4SummaryAndExternalMembershipRenderInExistingSharedUiWithoutDetailHttp() {
        val body = """{"status":1,"error_code":0,"data":[{"specialid":6409645,"name":"本地详情测试","count":1}]}"""
        KugouLitePlaylistDetailVerticalTest.Loopback(body).use { server ->
            val client = newKugouLitePlaylistDetailHttpClient()
            val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
            try {
                val context = LitePlaylistDetailContext.fromOwnedFirstInstall(
                    "0123456789abcdef", true, true, "Android15-1070-5290-0-0-PlaylistInfoNewProtocol", false,
                )!!
                val song = Song(RemoteCatalogRef(RemoteCatalogProvider.Kugou, RemoteCatalogEntityKind.Song, "123").canonicalId(),
                    null, "本地歌曲测试", "离线歌手", null, null, 180000, AudioQuality.Unknown, PlaybackAccess.Unresolved)
                val repo = KugouLitePlaylistDetailRepository({ context }, LitePlaylistMembershipSource {
                    RemoteDataResult.Success(LitePlaylistMembership(it.specialId, 1, listOf(song)))
                }, KugouHttpClient(client), KugouLitePlaylistDetailRequestFactory(server.endpoint.toHttpUrl()) { 1700000000 })
                val owner = RemotePlaylistStateOwner(repo, scope)
                compose.setContent {
                    KugouConceptTheme {
                        RemotePlaylistDetailDestination(
                            "lite-public-search-specialid:6409645", {},
                            liteSearchSnapshot = LitePlaylistSearchSnapshot(
                                "lite-public-search-specialid:6409645", 6409645,
                                "qualified-row", "离线测试", "搜索歌单", null, null, null, null, 1, null,
                            ),
                            stateOwner = owner,
                        ) { detail ->
                            PlaylistDetailScreen(detail, FakePlayerController(emptyList()).state, {}, { _, _ -> }, {}, {}, {}, {},
                                canAddToPlaylist = false, canRemoveFromSource = false, showSaveAction = false,
                                catalogActionsEnabled = false)
                        }
                    }
                }
                compose.waitUntil(10000) { owner.state is RemotePlaylistState.Content }
                compose.onNodeWithText("搜索歌单").assertExists()
                compose.onNodeWithText("本地歌曲测试").assertExists()
                compose.onNodeWithContentDescription("本地歌曲测试 不可播放").assertIsNotEnabled()
                compose.onNodeWithText("下载").assertDoesNotExist()
                compose.onNodeWithText("收藏").assertDoesNotExist()
                assertEquals(0, server.requests.size)
            } finally {
                scope.cancel()
                client.connectionPool.evictAll()
                client.dispatcher.executorService.shutdown()
            }
        }
    }
}
