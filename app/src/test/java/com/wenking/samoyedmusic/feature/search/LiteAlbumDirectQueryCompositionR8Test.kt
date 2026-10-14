package com.wenking.samoyedmusic.feature.search

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.wenking.samoyedmusic.core.remote.KugouBackend
import com.wenking.samoyedmusic.core.remote.KugouNativeIdentityRole
import com.wenking.samoyedmusic.core.remote.RemoteDataResult
import com.wenking.samoyedmusic.data.remote.kugou.KugouAnonymousContext
import com.wenking.samoyedmusic.data.remote.kugou.KugouCapability
import com.wenking.samoyedmusic.data.remote.kugou.KugouCapabilityRouter
import com.wenking.samoyedmusic.data.remote.kugou.KugouHttpClient
import com.wenking.samoyedmusic.data.remote.kugou.KugouHttpResponse
import com.wenking.samoyedmusic.data.remote.kugou.KugouLiteAlbumSearchRequestFactory
import com.wenking.samoyedmusic.data.remote.kugou.KugouRouteOutcome
import com.wenking.samoyedmusic.feature.entitydetail.AlbumDetailRouteSource
import com.wenking.samoyedmusic.feature.entitydetail.KugouLiteAlbumRepository
import com.wenking.samoyedmusic.feature.entitydetail.LiteAlbumLoad
import com.wenking.samoyedmusic.feature.entitydetail.liteAlbumHeaderActions
import com.wenking.samoyedmusic.feature.entitydetail.resolveAlbumDetailRouteSource
import com.wenking.samoyedmusic.feature.search.remote.KugouLiteAlbumSearchRemoteDataSource
import java.io.BufferedInputStream
import java.net.InetAddress
import java.net.Proxy
import java.net.ServerSocket
import java.net.URI
import java.nio.charset.StandardCharsets
import java.util.Collections
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.Request
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w1200dp-h1600dp")
class LiteAlbumDirectQueryCompositionR8Test {
    @get:Rule val compose = createComposeRule()

    @Test
    fun localhostDirectSearch_clicksNativeLiteRoute_loadsElevenTracks_andKeepsAudioUnavailable() {
        val searchFixture = fixture("lite-album-search/complete-page-18.json")
        val detailFixture = fixture("lite-album-real/detail.json")
        val songListFixture = fixture("lite-album-real/songlist.json")

        LocalFixtureServer(
            mapOf(
                "/v1/search/album" to searchFixture,
                "/kmr/v2/albums" to detailFixture,
                "/v1/album_audio/lite" to songListFixture,
            ),
            expectedRequests = 3,
        ).use { server ->
            val http = KugouHttpClient(
                OkHttpClient.Builder()
                    .proxy(Proxy.NO_PROXY)
                    .build(),
            )
            val executeLocal: suspend (Request) -> RemoteDataResult<KugouHttpResponse> = { request ->
                http.execute(server.rewrite(request))
            }

            val searchResults = runBlocking {
                val repository = KugouLiteAlbumSearchRemoteDataSource(
                    requestFactory = KugouLiteAlbumSearchRequestFactory(
                        context = KugouAnonymousContext(mid = "12345678901234567890"),
                        clockSeconds = { 1_760_000_000L },
                    ),
                    executeRequest = executeLocal,
                )
                val result = repository.searchAlbums("魔杰座")
                assertTrue(result is RemoteDataResult.Success)
                (result as RemoteDataResult.Success).value
            }
            assertEquals(18, searchResults.totalCount)
            assertEquals(18, searchResults.albums.size)

            val router = KugouCapabilityRouter(KugouRepositoryRegistry())
            val binding = (
                router.route(KugouCapability.SEARCH_ALBUMS, KugouBackend.LITE)
                    as KugouRouteOutcome.Ready
                ).binding
            val routed = qualifySearchAlbumResults(searchResults, binding)
            val target = routed.albums.single { it.result.id == "960399" }
            assertEquals(KugouNativeIdentityRole.ALBUM_ID, target.remoteBinding.nativeIdentity.role)
            assertEquals("960399", target.remoteBinding.nativeIdentity.value)

            val expectedRoute = "lite_kugou_album_960399"
            assertEquals(expectedRoute, routed.albumDetailRouteIdFor(target.result))

            var clickedRoute: String? = null
            compose.setContent {
                SearchResultsAlbums(
                    submittedQuery = "魔杰座",
                    results = searchResults,
                    onAlbumClick = { clicked ->
                        clickedRoute = routed.albumDetailRouteIdFor(clicked)
                    },
                    qualifiedRowKeys = routed.albums.associate { row ->
                        row.result.id to row.qualifiedRowKey
                    },
                    modifier = Modifier.fillMaxSize(),
                )
            }
            compose.onNodeWithText("魔杰座").performClick()
            compose.runOnIdle {
                assertEquals(expectedRoute, clickedRoute)
            }

            val source = resolveAlbumDetailRouteSource(clickedRoute) as AlbumDetailRouteSource.Lite
            assertEquals(960399L, source.albumId.value)

            val content = runBlocking {
                val detailRepository = KugouLiteAlbumRepository(
                    execute = executeLocal,
                    guidSeed = { "fixed-r8-localhost-guid" },
                )
                detailRepository.loadAlbum(source.albumId) as LiteAlbumLoad.Content
            }
            assertEquals("魔杰座", content.detail.name)
            assertEquals(11, content.songPage.members.size)
            assertEquals(
                listOf(
                    "龙战骑士", "给我一首歌的时间", "蛇舞", "花海", "魔术先生", "说好的幸福呢",
                    "兰亭序", "流浪诗人", "时光机", "乔克叔叔", "稻香",
                ),
                content.songPage.members.map { it.title },
            )
            assertTrue(content.songPage.members.all { it.nativeAudioId > 0L })
            assertTrue(content.songPage.members.all { it.nativeAlbumAudioId > 0L })

            val actions = liteAlbumHeaderActions(onShare = {})
            assertNull(actions.single { it.label == "播放全部" }.onClick)
            assertNull(actions.single { it.label == "下载" }.onClick)
            assertNotNull(actions.single { it.label == "分享" }.onClick)
            assertNull(actions.single { it.label == "收藏" }.onClick)

            server.awaitAndAssert()
            assertEquals(
                listOf(
                    "GET /v1/search/album",
                    "POST /kmr/v2/albums",
                    "POST /v1/album_audio/lite",
                ),
                server.requests,
            )
        }
    }

    private fun fixture(path: String): String =
        requireNotNull(javaClass.classLoader?.getResource(path)).readText()

    private class LocalFixtureServer(
        private val routes: Map<String, String>,
        private val expectedRequests: Int,
    ) : AutoCloseable {
        private val socket = ServerSocket(0, 50, InetAddress.getByName("127.0.0.1"))
        private val requestLog = Collections.synchronizedList(mutableListOf<String>())
        @Volatile private var failure: Throwable? = null
        private val worker = Thread({
            try {
                repeat(expectedRequests) {
                    socket.accept().use { connection ->
                        val input = BufferedInputStream(connection.getInputStream())
                        val requestLine = readAsciiLine(input) ?: error("Missing request line")
                        val parts = requestLine.split(' ')
                        require(parts.size >= 2) { "Malformed request line" }
                        var contentLength = 0
                        while (true) {
                            val line = readAsciiLine(input) ?: error("Unexpected EOF in headers")
                            if (line.isEmpty()) break
                            if (line.startsWith("Content-Length:", ignoreCase = true)) {
                                contentLength = line.substringAfter(':').trim().toInt()
                            }
                        }
                        if (contentLength > 0) {
                            val body = input.readNBytes(contentLength)
                            require(body.size == contentLength) { "Truncated request body" }
                        }

                        val method = parts[0]
                        val path = URI(parts[1]).path
                        requestLog += "$method $path"
                        val body = routes[path]
                        val status = if (body == null) 404 else 200
                        val statusText = if (status == 200) "OK" else "Not Found"
                        val response = body ?: """{"error":"missing fixture"}"""
                        val bytes = response.toByteArray(StandardCharsets.UTF_8)
                        val headers =
                            "HTTP/1.1 " + status + " " + statusText + "\r\n" +
                                "Content-Type: application/json; charset=utf-8\r\n" +
                                "Content-Length: " + bytes.size + "\r\n" +
                                "Connection: close\r\n\r\n"
                        connection.getOutputStream().use { output ->
                            output.write(headers.toByteArray(StandardCharsets.US_ASCII))
                            output.write(bytes)
                            output.flush()
                        }
                    }
                }
            } catch (t: Throwable) {
                if (!socket.isClosed) failure = t
            }
        }, "lite-album-r8-local-fixture").apply {
            isDaemon = true
            start()
        }

        val requests: List<String>
            get() = synchronized(requestLog) { requestLog.toList() }

        fun rewrite(request: Request): Request =
            request.newBuilder()
                .url(
                    request.url.newBuilder()
                        .scheme("http")
                        .host("127.0.0.1")
                        .port(socket.localPort)
                        .build(),
                )
                .build()

        fun awaitAndAssert() {
            worker.join(5_000)
            check(!worker.isAlive) { "Local fixture server did not receive all requests" }
            failure?.let { throw AssertionError("Local fixture server failed", it) }
        }

        override fun close() {
            socket.close()
            worker.join(1_000)
        }

        private fun readAsciiLine(input: BufferedInputStream): String? {
            val bytes = ArrayList<Byte>()
            while (true) {
                val next = input.read()
                if (next == -1) {
                    return if (bytes.isEmpty()) null
                    else String(bytes.toByteArray(), StandardCharsets.US_ASCII)
                }
                if (next == '\n'.code) {
                    if (bytes.lastOrNull() == '\r'.code.toByte()) bytes.removeAt(bytes.lastIndex)
                    return String(bytes.toByteArray(), StandardCharsets.US_ASCII)
                }
                bytes += next.toByte()
            }
        }
    }
}
