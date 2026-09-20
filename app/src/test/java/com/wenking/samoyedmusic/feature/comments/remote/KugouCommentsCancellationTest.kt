package com.wenking.samoyedmusic.feature.comments.remote

import com.wenking.samoyedmusic.core.model.AudioQuality
import com.wenking.samoyedmusic.core.model.PlaybackAccess
import com.wenking.samoyedmusic.core.model.RemoteCatalogEntityKind
import com.wenking.samoyedmusic.core.model.RemoteCatalogProvider
import com.wenking.samoyedmusic.core.model.RemoteCatalogRef
import com.wenking.samoyedmusic.core.model.Song
import com.wenking.samoyedmusic.data.remote.kugou.KugouAnonymousContext
import com.wenking.samoyedmusic.data.remote.kugou.KugouHttpClient
import com.wenking.samoyedmusic.feature.comments.CommentSortMode
import com.wenking.samoyedmusic.feature.comments.PlayerCommentsState
import com.wenking.samoyedmusic.feature.comments.PlayerCommentsStateOwner
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class KugouCommentsCancellationTest {
    @Test fun switchingSongsCancelsRealHttpCallAndKeepsBAuthoritativeWhenACompletesLate() = runBlocking {
        val aStarted = CountDownLatch(1)
        val aCancelled = CountDownLatch(1)
        val http = KugouHttpClient(
            OkHttpClient.Builder().addInterceptor { chain ->
                val request = chain.request()
                when (request.bodyText()["mixsongid"]) {
                    "a" -> {
                        aStarted.countDown()
                        while (!chain.call().isCanceled()) Thread.sleep(5)
                        aCancelled.countDown()
                        response(request, """{"status":1,"err_code":0,"childrenid":"child-a","list":[{"id":"stale"}]}""")
                    }
                    "b" -> response(request, """{"status":1,"err_code":0,"childrenid":"child-b","list":[]}""")
                    else -> response(request, """{"status":1,"err_code":0,"childrenid":"child-b","list":[{"id":"current","user_name":"B"}]}""")
                }
            }.build(),
        )
        val repository = KugouSongCommentsRepository(
            KugouSongCommentsRemoteSource(
                httpClient = http,
                factory = KugouSongCommentsRequestFactory(KugouAnonymousContext(mid = "mid", dfid = "dfid", uuid = "uuid"), clockSeconds = { 100L }),
            ),
        )
        val scope = CoroutineScope(Dispatchers.Default)
        try {
            val owner = PlayerCommentsStateOwner(repository, scope)
            owner.acceptCurrentSong(remoteSong("a"))
            assertTrue(withContext(Dispatchers.IO) { aStarted.await(5, TimeUnit.SECONDS) })

            owner.acceptCurrentSong(remoteSong("b"))

            assertTrue(withContext(Dispatchers.IO) { aCancelled.await(5, TimeUnit.SECONDS) })
            withTimeout(5_000L) {
                while (owner.state !is PlayerCommentsState.Content) delay(5)
            }
            val state = owner.state as PlayerCommentsState.Content
            assertEquals(remoteSong("b").id, state.songId)
            assertEquals(CommentSortMode.Hot, state.sort)
            assertEquals(listOf("current"), state.page.comments.map { it.key.providerCommentId })
        } finally {
            scope.cancel()
        }
    }

    private fun response(request: okhttp3.Request, body: String): Response = Response.Builder()
        .request(request)
        .protocol(Protocol.HTTP_1_1)
        .code(200)
        .message("fixture")
        .body(body.toResponseBody(null))
        .build()

    private fun remoteSong(nativeId: String) = Song(
        id = RemoteCatalogRef(RemoteCatalogProvider.Kugou, RemoteCatalogEntityKind.Song, nativeId).canonicalId(),
        hash = null,
        title = nativeId,
        artist = "artist",
        album = null,
        artworkUrl = null,
        durationMs = null,
        quality = AudioQuality.Standard,
        playbackAccess = PlaybackAccess.Free,
    )
}
