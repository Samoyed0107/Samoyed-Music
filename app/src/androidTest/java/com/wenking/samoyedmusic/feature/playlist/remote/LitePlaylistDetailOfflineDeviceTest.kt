package com.wenking.samoyedmusic.feature.playlist.remote

import android.os.Build
import android.security.NetworkSecurityPolicy
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.wenking.samoyedmusic.core.design.KugouConceptTheme
import com.wenking.samoyedmusic.core.remote.RemoteDataResult
import com.wenking.samoyedmusic.data.remote.kugou.KugouHttpClient
import com.wenking.samoyedmusic.data.remote.kugou.KugouLitePlaylistDetailRequestFactory
import com.wenking.samoyedmusic.data.remote.kugou.LitePlaylistDetailTarget
import com.wenking.samoyedmusic.data.remote.kugou.newKugouLitePlaylistDetailHttpClient
import com.wenking.samoyedmusic.feature.playlist.PlaylistDetailScreen
import com.wenking.samoyedmusic.playback.FakePlayerController
import java.io.Closeable
import java.net.InetAddress
import java.net.ServerSocket
import java.net.SocketException
import java.util.concurrent.atomic.AtomicInteger
import kotlin.concurrent.thread
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import okhttp3.HttpUrl.Companion.toHttpUrl
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Owned Pad: current Samoyed-owned persisted Lite context -> real Detail request factory/
 * OkHttp path -> IPv4 loopback response -> strict Detail parser -> shared Detail metadata UI.
 *
 * Membership is deliberately absent. The only socket is 127.0.0.1; no Provider HTTP,
 * registration, data clear, download, playback, or Membership request is permitted here.
 */
@RunWith(AndroidJUnit4::class)
class LitePlaylistDetailOfflineDeviceTest {
    @get:Rule val compose = createComposeRule()

    @Test
    fun actualOwnedContextLocalDetailMetadataRendersWithoutMembership() {
        assertTrue(
            "Debug test build must explicitly admit IPv4 loopback cleartext",
            NetworkSecurityPolicy.getInstance().isCleartextTrafficPermitted("127.0.0.1"),
        )
        val title = "R9 Owned Context Playlist"
        val creator = "R9 Local Creator"
        val body = """{"status":1,"data":[{"specialid":6409645,"name":"$title","count":1,"intro":"R9 Metadata Only","list_create_username":"$creator","list_create_userid":42}]}"""
        val expectedUserAgent =
            "Android${Build.VERSION.RELEASE.replace(".", "")}-1070-0-201-0-PlaylistInfoNewProtocol"

        DetailOnlyLocalhost(body, expectedUserAgent).use { server ->
            val client = newKugouLitePlaylistDetailHttpClient()
            try {
                val targetContext = InstrumentationRegistry.getInstrumentation().targetContext
                val repo = defaultKugouLitePlaylistDetailRepository(
                    context = targetContext,
                    http = KugouHttpClient(client),
                    factory = KugouLitePlaylistDetailRequestFactory(server.endpoint.toHttpUrl()) { 1700000000L },
                )
                val detail = runBlocking(Dispatchers.IO) {
                    when (val result = repo.loadMetadataPlaylist(LitePlaylistDetailTarget(6409645).searchId)) {
                        is RemoteDataResult.Success -> result.value
                        is RemoteDataResult.Failure -> throw AssertionError("Owned Detail metadata failed: ${result.error}")
                    }
                }

                assertEquals(title, detail.title)
                assertEquals(creator, detail.creator)
                assertEquals(1, detail.sourceTrackCount)
                assertEquals(0, detail.tracks.size)
                assertEquals(1, server.requests.get())
                val fullMembershipResult = runBlocking(Dispatchers.IO) {
                    repo.loadPlaylist(LitePlaylistDetailTarget(6409645).searchId)
                }
                assertTrue(fullMembershipResult is RemoteDataResult.Failure)
                assertEquals(1, server.requests.get())

                compose.setContent {
                    KugouConceptTheme {
                        PlaylistDetailScreen(
                            detail = detail,
                            playerState = FakePlayerController(emptyList()).state,
                            onBack = {},
                            onPlayQueue = { _, _ -> },
                            onEnqueueNext = {},
                            onPlayPause = {},
                            onSongActionRequest = {},
                            onVideoClick = {},
                            canAddToPlaylist = false,
                            canRemoveFromSource = false,
                            showSaveAction = false,
                            catalogActionsEnabled = false,
                        )
                    }
                }
                compose.onNodeWithText(title).assertExists()
                compose.onNodeWithText(creator).assertExists()
            } finally {
                client.connectionPool.evictAll()
                client.dispatcher.executorService.shutdown()
            }
        }
    }

    private class DetailOnlyLocalhost(
        private val body: String,
        private val expectedUserAgent: String,
    ) : Closeable {
        private val socket = ServerSocket(0, 8, InetAddress.getByName("127.0.0.1"))
        val endpoint = "http://127.0.0.1:${socket.localPort}/v1/get_list_info/"
        val requests = AtomicInteger(0)
        private val worker = thread(isDaemon = true) {
            try {
                while (!socket.isClosed) {
                    socket.accept().use { peer ->
                        peer.soTimeout = 5000
                        val input = peer.getInputStream().bufferedReader()
                        val first = input.readLine() ?: return@use
                        val requestTarget = first.substringAfter("POST ", "").substringBefore(" HTTP/1.1", "")
                        require(requestTarget.startsWith("/v1/get_list_info/?"))
                        val query = requestTarget.substringAfter('?', "")
                        val queryKeys = query.split('&').map { it.substringBefore('=') }
                        require(
                            queryKeys == listOf(
                                "dfid",
                                "signature",
                                "appid",
                                "mid",
                                "clientver",
                                "clienttime",
                                "uuid",
                            ),
                        )
                        val parsed = ("http://127.0.0.1" + requestTarget).toHttpUrl()
                        require(parsed.queryParameter("appid") == "1000")
                        require(parsed.queryParameter("clientver") == "5290")
                        require(parsed.queryParameter("uuid") == "-")
                        require(parsed.queryParameter("mid")?.matches(Regex("[0-9]{1,40}")) == true)
                        require(!parsed.queryParameter("dfid").isNullOrBlank())
                        require(parsed.queryParameter("signature")?.matches(Regex("[0-9a-f]{32}")) == true)
                        require(parsed.queryParameter("clienttime") == "1700000000")

                        var bodyLength = 0
                        val headers = linkedMapOf<String, String>()
                        while (true) {
                            val header = input.readLine() ?: return@use
                            if (header.isEmpty()) break
                            val name = header.substringBefore(':', "").trim()
                            if (name.isNotEmpty()) {
                                headers[name.lowercase()] = header.substringAfter(':').trim()
                            }
                            if (header.startsWith("Content-Length:", true)) {
                                bodyLength = header.substringAfter(':').trim().toInt()
                            }
                        }
                        require(headers["user-agent"] == expectedUserAgent)
                        require(headers["kg-rfb"] == "0")
                        require(headers["accept-encoding"] == "gzip, deflate")
                        require(bodyLength in 1..4096)

                        val payload = CharArray(bodyLength)
                        var read = 0
                        while (read < bodyLength) {
                            val n = input.read(payload, read, bodyLength - read)
                            require(n > 0)
                            read += n
                        }
                        require(String(payload) == """{"data":[{"userid":0,"specialid":6409645}]}""")
                        requests.incrementAndGet()

                        val bytes = body.toByteArray(Charsets.UTF_8)
                        peer.getOutputStream().write(
                            (
                                "HTTP/1.1 200 OK\r\n" +
                                    "Content-Type: application/json\r\n" +
                                    "Content-Length: ${bytes.size}\r\n" +
                                    "Connection: close\r\n\r\n"
                            ).toByteArray() + bytes,
                        )
                    }
                }
            } catch (_: SocketException) {
                // Expected when close() terminates the bounded loopback server.
            }
        }

        override fun close() {
            socket.close()
            worker.join(3000)
            assertFalse(worker.isAlive)
        }
    }
}
