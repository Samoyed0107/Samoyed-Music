package com.wenking.samoyedmusic.feature.playlist.remote

import com.wenking.samoyedmusic.core.model.RemoteCatalogEntityKind
import com.wenking.samoyedmusic.core.model.RemoteCatalogProvider
import com.wenking.samoyedmusic.core.model.RemoteCatalogRef
import com.wenking.samoyedmusic.core.remote.RemoteDataResult
import com.wenking.samoyedmusic.data.remote.kugou.*
import java.io.Closeable
import java.net.InetAddress
import java.net.ServerSocket
import java.net.SocketException
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.concurrent.thread
import kotlinx.coroutines.runBlocking
import okhttp3.HttpUrl.Companion.toHttpUrl
import org.junit.Assert.*
import org.junit.Test

/** Locally supplied candidate data.songs schema, NOT an original Lite Provider response proof. */
class KugouLitePlaylistMembershipSourceTest {
    private val response = """{"status":1,"error_code":0,"data":{"begin_idx":0,"pagesize":100,"count":1,"songs":[{"mixsongid":"782301","hash":"ABCD1234","name":"歌手 - 离线歌","singerinfo":[{"id":"42","name":"歌手"}],"timelen":175000}]}}"""

    @Test fun candidateMembershipResponseBecomesCanonicalSongRowsByRealLoopbackHttp() = runBlocking {
        LocalMembership(response).use { server ->
            val client = newKugouLitePlaylistDetailHttpClient()
            try {
                val source = KugouLitePlaylistMembershipSource(
                    { LitePlaylistMembershipWireContext("MID_R5_TEST", "-", "KG_DEVID_R5_TEST") },
                    KugouLitePlaylistMembershipRequestFactory(server.endpoint.toHttpUrl()) { 1700000000123L },
                    KugouHttpClient(client),
                )
                val result = source.load(LitePlaylistDetailTarget(6409645)) as RemoteDataResult.Success
                assertEquals(6409645, result.value.specialId)
                assertEquals(1, result.value.total)
                assertEquals("离线歌", result.value.songs.single().title)
                assertEquals("歌手", result.value.songs.single().artist)
                val ref = RemoteCatalogRef.parseCanonicalId(result.value.songs.single().id)!!
                assertEquals(RemoteCatalogProvider.Kugou, ref.provider)
                assertEquals(RemoteCatalogEntityKind.Song, ref.entityKind)
                assertEquals("782301", ref.nativeId)
                assertEquals(1, server.paths.size)
                assertTrue(server.paths.single().startsWith("GET /pubsongs/v2/get_other_list_file_nofilt?specialid=6409645"))
            } finally { client.dispatcher.executorService.shutdown(); client.connectionPool.evictAll() }
        }
    }

    @Test fun missingMachineContextCannotIssueAnyMembershipRequest() = runBlocking {
        LocalMembership(response).use { server ->
            val source = KugouLitePlaylistMembershipSource(
                { null },
                KugouLitePlaylistMembershipRequestFactory(server.endpoint.toHttpUrl()),
            )
            assertTrue(source.load(LitePlaylistDetailTarget(6409645)) is RemoteDataResult.Failure)
            assertTrue(server.paths.isEmpty())
        }
    }

    private class LocalMembership(body: String) : Closeable {
        private val listener = ServerSocket(0, 8, InetAddress.getByName("127.0.0.1"))
        val endpoint = "http://127.0.0.1:${listener.localPort}/pubsongs/v2/get_other_list_file_nofilt"
        val paths = CopyOnWriteArrayList<String>()
        private val worker = thread(isDaemon = true) {
            try {
                while (!listener.isClosed) listener.accept().use { socket ->
                    socket.soTimeout = 3000
                    val reader = socket.getInputStream().bufferedReader()
                    val line = reader.readLine() ?: return@use
                    paths.add(line)
                    while (true) if (reader.readLine().isNullOrEmpty()) break
                    val bytes = body.toByteArray(Charsets.UTF_8)
                    socket.getOutputStream().write(
                        "HTTP/1.1 200 OK\r\nContent-Type: application/json\r\nContent-Length: ${bytes.size}\r\nConnection: close\r\n\r\n"
                            .toByteArray() + bytes,
                    )
                }
            } catch (_: SocketException) { }
        }
        override fun close() { listener.close(); worker.join(3000); assertFalse(worker.isAlive) }
    }
}
