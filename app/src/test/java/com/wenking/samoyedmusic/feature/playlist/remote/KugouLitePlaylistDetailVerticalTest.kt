package com.wenking.samoyedmusic.feature.playlist.remote

import com.wenking.samoyedmusic.core.model.*
import com.wenking.samoyedmusic.core.remote.*
import com.wenking.samoyedmusic.data.remote.kugou.*
import com.wenking.samoyedmusic.feature.playlist.*
import kotlinx.coroutines.*
import okhttp3.HttpUrl.Companion.toHttpUrl
import org.junit.Assert.*
import org.junit.Test
import java.io.Closeable
import java.net.InetAddress
import java.net.ServerSocket
import java.net.SocketException
import java.util.concurrent.CopyOnWriteArrayList
import java.util.zip.GZIPOutputStream
import java.util.zip.DeflaterOutputStream
import kotlin.concurrent.thread

/** Production Detail pipeline; the separate Membership endpoint/runtime is explicitly external. */
class KugouLitePlaylistDetailVerticalTest {
    private val id = "lite-public-search-specialid:6409645"
    private val context = LitePlaylistDetailContext.fromOwnedFirstInstall(
        "0123456789abcdef", true, true, "Android15-1070-5290-0-0-PlaylistInfoNewProtocol-wifi", false,
    )!!
    private val success = """{"status":1,"error_code":0,"data":[{"specialid":6409645,"name":"离线歌单","count":1}]}"""
    private val song = Song(
        RemoteCatalogRef(RemoteCatalogProvider.Kugou, RemoteCatalogEntityKind.Song, "123").canonicalId(),
        null, "离线歌曲", "歌手", null, null, 180000, AudioQuality.Unknown, PlaybackAccess.Unresolved,
    )
    private val membership = LitePlaylistMembershipSource { target ->
        RemoteDataResult.Success(LitePlaylistMembership(target.specialId, 1, listOf(song)))
    }

    @Test fun oneRealPostFlowsIntoTheSharedPlaylistStateOwner() = runBlocking {
        Loopback(success).use { server ->
            val client = newKugouLitePlaylistDetailHttpClient()
            try {
                val repository = repository(server, client)
                val owner = RemotePlaylistStateOwner(repository, this)
                owner.ensurePlaylist(id)
                withTimeout(5000) { while (owner.state is RemotePlaylistState.Loading) delay(10) }
                owner.ensurePlaylist(id)
                yield()
                val state = owner.state as RemotePlaylistState.Content
                assertEquals(id, state.detail.id)
                assertEquals(listOf(song.id), state.detail.tracks.map(Song::id))
                assertEquals(PlaylistWriteOwnership.ReadOnly, state.detail.playlist.writeOwnership)
                assertTrue(state.detail.downloadCapabilities.isEmpty())
                assertEquals(1, server.requests.size)
                val wire = server.requests.single()
                assertTrue(wire.line.startsWith("POST /v1/get_list_info/?dfid=-&signature="))
                assertEquals("{\"data\":[{\"userid\":0,\"specialid\":6409645}]}", wire.body)
                assertEquals("gzip, deflate", wire.headers["accept-encoding"])
                assertEquals(context.userAgent, wire.headers["user-agent"])
                assertEquals("0", wire.headers["kg-rfb"])
                assertEquals("application/json;charset=utf-8", wire.headers["content-type"])
                assertEquals(wire.body.toByteArray().size.toString(), wire.headers["content-length"])
                assertEquals("127.0.0.1:${server.port}", wire.headers["host"])
                assertEquals("Keep-Alive", wire.headers["connection"])
                assertNull(wire.headers["cookie"])
                assertNull(wire.headers["x-router"])
            } finally { closeClient(client) }
        }
    }

    @Test fun explicitAcceptEncodingStillDecodesGzipAndDeflate() = runBlocking {
        for (encoding in listOf("gzip", "deflate")) {
            Loopback(success, encoding = encoding).use { server ->
                val client = newKugouLitePlaylistDetailHttpClient()
                try { assertTrue(repository(server, client).loadPlaylist(id) is RemoteDataResult.Success) }
                finally { closeClient(client) }
                assertEquals(1, server.requests.size)
            }
        }
    }

    @Test fun originalSuccessWithoutErrorCodeTraversesActualHttpAndProjection() = runBlocking {
        Loopback(success.replace("\"error_code\":0,", "")).use { server ->
            val client = newKugouLitePlaylistDetailHttpClient()
            try {
                val result = repository(server, client).loadPlaylist(id)
                assertTrue(result is RemoteDataResult.Success)
                assertEquals(listOf(song.id), (result as RemoteDataResult.Success).value.tracks.map(Song::id))
                assertEquals(1, server.requests.size)
            } finally { closeClient(client) }
        }
    }

    @Test fun redirectsRetryStatusesAndDisconnectNeverCauseSecondExchange() = runBlocking {
        for (status in listOf(301, 302, 303, 307, 308, 503, 421, 407, 408, 599)) {
            Loopback(success, status).use { server ->
                val client = newKugouLitePlaylistDetailHttpClient()
                try {
                    assertTrue(repository(server, client).loadPlaylist(id) is RemoteDataResult.Failure)
                    val request = KugouLitePlaylistDetailRequestFactory(server.endpoint.toHttpUrl()) { 1700000000 }
                        .create(LitePlaylistDetailTarget(6409645), context)
                    client.newCall(request).execute().use {
                        assertEquals(status, it.code)
                        assertEquals(status, it.networkResponse?.code)
                        assertNull(it.priorResponse)
                    }
                    assertEquals(2, server.requests.size) // Two explicitly intended operations, one each.
                } finally { closeClient(client) }
            }
        }
        Loopback(success, disconnect = true).use { server ->
            val client = newKugouLitePlaylistDetailHttpClient()
            try { assertTrue(repository(server, client).loadPlaylist(id) is RemoteDataResult.Failure) }
            finally { closeClient(client) }
            assertEquals(1, server.requests.size)
        }
    }

    @Test fun businessFailureAndMalformedDataNeverReachMembershipOrContent() = runBlocking {
        for (body in listOf("""{"status":0,"error_code":20006}""", "{}", success + "{}")) {
            Loopback(body).use { server ->
                val client = newKugouLitePlaylistDetailHttpClient()
                var called = false
                try {
                    val repo = repository(server, client, LitePlaylistMembershipSource { called = true; error("must not run") })
                    val owner = RemotePlaylistStateOwner(repo, this)
                    owner.ensurePlaylist(id)
                    withTimeout(5000) { while (owner.state is RemotePlaylistState.Loading) delay(10) }
                    assertTrue(owner.state is RemotePlaylistState.Error)
                    assertFalse(called)
                    assertEquals(1, server.requests.size)
                } finally { closeClient(client) }
            }
        }
    }

    @Test fun missingIdentityRuntimeOrMembershipStopsBeforeDispatch() = runBlocking {
        Loopback(success).use { server ->
            val client = newKugouLitePlaylistDetailHttpClient()
            try {
                assertTrue(repository(server, client).loadPlaylist("lite-public-search-specialid:0") is RemoteDataResult.Failure)
                val http = KugouHttpClient(client)
                assertTrue(KugouLitePlaylistDetailRepository({ null }, membership, http).loadPlaylist(id) is RemoteDataResult.Failure)
                assertTrue(KugouLitePlaylistDetailRepository({ context }, null, http).loadPlaylist(id) is RemoteDataResult.Failure)
                assertEquals(0, server.requests.size)
            } finally { closeClient(client) }
        }
    }

    @Test fun membershipFailureOrInvalidRowsPreserveVerifiedMetadataInsteadOfErasingThePage() = runBlocking {
        val unavailableSources = listOf<LitePlaylistMembershipSource>(
            LitePlaylistMembershipSource { RemoteDataResult.Failure(RemoteDataError.AccessDenied) },
            LitePlaylistMembershipSource { RemoteDataResult.Success(LitePlaylistMembership(42, 1, listOf(song))) },
            LitePlaylistMembershipSource { RemoteDataResult.Success(LitePlaylistMembership(6409645, 2, listOf(song, song))) },
        )
        for (source in unavailableSources) Loopback(success).use { server ->
            val client = newKugouLitePlaylistDetailHttpClient()
            try {
                val result = repository(server, client, source).loadPlaylist(id) as RemoteDataResult.Success
                assertTrue(result.value.songListUnavailable)
                assertFalse(result.value.tracksComplete)
                assertTrue(result.value.tracks.isEmpty())
            } finally { closeClient(client) }
            assertEquals(1, server.requests.size)
        }

        Loopback(success).use { server ->
            val client = newKugouLitePlaylistDetailHttpClient()
            try {
                val result = repository(
                    server,
                    client,
                    LitePlaylistMembershipSource {
                        RemoteDataResult.Success(LitePlaylistMembership(6409645, 1, emptyList()))
                    },
                ).loadPlaylist(id) as RemoteDataResult.Success
                assertFalse(result.value.songListUnavailable)
                assertFalse(result.value.tracksComplete)
                assertTrue(result.value.providerPagesComplete)
                assertEquals(0, result.value.sourceTrackCount)
                assertEquals(1, result.value.providerReportedSongCount)
                assertEquals(1, result.value.providerRawRowsLoaded)
            } finally { closeClient(client) }
        }
    }

    private fun repository(server: Loopback, client: okhttp3.OkHttpClient, source: LitePlaylistMembershipSource = membership) =
        KugouLitePlaylistDetailRepository({ context }, source, KugouHttpClient(client),
            KugouLitePlaylistDetailRequestFactory(server.endpoint.toHttpUrl()) { 1700000000 })

    private fun closeClient(client: okhttp3.OkHttpClient) {
        client.connectionPool.evictAll()
        client.dispatcher.executorService.shutdown()
    }

    internal data class Wire(val line: String, val headers: Map<String, String>, val body: String)
    internal class Loopback(
        private val body: String, private val status: Int = 200,
        private val encoding: String? = null, private val disconnect: Boolean = false,
    ) : Closeable {
        private val listener = ServerSocket(0, 16, InetAddress.getByName("127.0.0.1"))
        val port = listener.localPort
        val endpoint = "http://127.0.0.1:$port/v1/get_list_info/"
        val requests = CopyOnWriteArrayList<Wire>()
        private val worker = thread(isDaemon = true) {
            try {
                while (!listener.isClosed) listener.accept().use { peer ->
                    peer.soTimeout = 5000
                    val reader = peer.getInputStream().bufferedReader(Charsets.UTF_8)
                    val line = reader.readLine() ?: return@use
                    val headers = linkedMapOf<String, String>()
                    while (true) {
                        val header = reader.readLine() ?: break
                        if (header.isEmpty()) break
                        headers[header.substringBefore(':').lowercase()] = header.substringAfter(':').trim()
                    }
                    val data = CharArray(headers["content-length"]!!.toInt())
                    var offset = 0
                    while (offset < data.size) { val n = reader.read(data, offset, data.size - offset); check(n > 0); offset += n }
                    requests += Wire(line, headers, String(data))
                    if (!disconnect) {
                        val output = java.io.ByteArrayOutputStream()
                        when (encoding) {
                            "gzip" -> GZIPOutputStream(output).use { it.write(body.toByteArray()) }
                            "deflate" -> DeflaterOutputStream(output).use { it.write(body.toByteArray()) }
                            else -> output.write(body.toByteArray())
                        }
                        val bytes = output.toByteArray()
                        val extra = "Location: /unexpected\r\nRetry-After: 0\r\n" +
                            (encoding?.let { "Content-Encoding: $it\r\n" } ?: "")
                        peer.getOutputStream().write(("HTTP/1.1 $status Test\r\n${extra}Content-Type: application/json\r\nContent-Length: ${bytes.size}\r\nConnection: close\r\n\r\n").toByteArray() + bytes)
                    }
                }
            } catch (_: SocketException) { }
        }
        override fun close() { listener.close(); worker.join(3000); assertFalse(worker.isAlive) }
    }
}
