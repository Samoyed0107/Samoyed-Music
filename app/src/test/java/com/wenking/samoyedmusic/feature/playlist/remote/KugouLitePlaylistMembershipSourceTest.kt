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

    private fun rows(begin: Int, count: Int, items: List<Int>): String =
        """{"status":1,"error_code":0,"data":{"begin_idx":$begin,"pagesize":100,"count":$count,"songs":[${items.joinToString(",") { """{"mixsongid":"$it","name":"Offline"}""" }}]}}"""

    private suspend fun exercise(
        responses: List<Pair<Int, String>>,
        expected: LiteMembershipDiagnosticSink.Stage,
        success: Boolean = false,
    ) {
        LocalMembership(responses).use { server ->
            val events = mutableListOf<String>()
            val httpClient = newKugouLitePlaylistDetailHttpClient()
            try {
                val source = KugouLitePlaylistMembershipSource(
                    currentContext = { null },
                    factory = KugouLitePlaylistMembershipRequestFactory(server.endpoint.toHttpUrl()) { 1700000000123L },
                    http = KugouHttpClient(httpClient),
                    anonymousPublic = true,
                    diagnosticSink = LiteMembershipDiagnosticSink(true, events::add),
                )
                val actual = source.load(LitePlaylistDetailTarget(6409645))
                assertEquals(success, actual is RemoteDataResult.Success)
                assertTrue("Missing ${expected.name}: $events", events.any { it.contains("stage=${expected.name}") })
                assertFalse(events.toString().contains("Offline"))
                assertFalse(events.toString().contains("6409645"))
            } finally {
                httpClient.dispatcher.executorService.shutdown()
                httpClient.connectionPool.evictAll()
            }
        }
    }

    @Test fun allIdentitylessNonemptyPageCannotMasqueradeAsEmpty() = runBlocking {
        exercise(listOf(200 to """{"status":1,"error_code":0,"data":{"begin_idx":0,"pagesize":100,"count":1,"songs":[{"name":"Offline"}]}}"""),
            LiteMembershipDiagnosticSink.Stage.NO_USABLE_IDENTITIES)
    }

    private fun partialRows(begin: Int, total: Int, raw: Int, skipped: Int): String {
        val entries = (0 until raw).map { index ->
            if (index < skipped) """{"name":"Offline"}"""
            else """{"mixsongid":"${begin + index + 1}","name":"Offline"}"""
        }
        return """{"status":1,"error_code":0,"data":{"begin_idx":$begin,"pagesize":100,"count":$total,"songs":[${entries.joinToString(",")}]}}"""
    }

    @Test fun oneHundredRawNinetySevenMappedAccepted() = runBlocking {
        exercise(listOf(200 to partialRows(0, 100, 100, 3)),
            LiteMembershipDiagnosticSink.Stage.PARTIAL_ROWS_ACCEPTED, true)
    }

    @Test fun oneHundredRawNinetySixMappedAccepted() = runBlocking {
        exercise(listOf(200 to partialRows(0, 100, 100, 4)),
            LiteMembershipDiagnosticSink.Stage.PARTIAL_ROWS_ACCEPTED, true)
    }

    @Test fun skippedRowsDoNotShiftSubsequentPageOffset() = runBlocking {
        exercise(listOf(200 to partialRows(0, 102, 100, 3),
            200 to partialRows(100, 102, 2, 1)),
            LiteMembershipDiagnosticSink.Stage.PARTIAL_ROWS_ACCEPTED, true)
    }

    @Test fun skippedRowsDoNotRelaxIncompletePageRejection() = runBlocking {
        exercise(listOf(200 to partialRows(0, 102, 99, 3)),
            LiteMembershipDiagnosticSink.Stage.INCOMPLETE_PAGE)
    }

    @Test fun identityBearingMalformedRowRemainsRejected() = runBlocking {
        exercise(listOf(200 to """{"status":1,"error_code":0,"data":{"begin_idx":0,"pagesize":100,"count":1,"songs":[{"mixsongid":"19"}]}}"""),
            LiteMembershipDiagnosticSink.Stage.ROW_MAPPING_REJECTION)
    }

    @Test fun bLikeValidPageAccepted() = runBlocking {
        exercise(listOf(200 to rows(0, 1, listOf(21))), LiteMembershipDiagnosticSink.Stage.SOURCE_ACCEPTED, true)
    }

    @Test fun validZeroAcceptedAsEmpty() = runBlocking {
        exercise(listOf(200 to rows(0, 0, emptyList())), LiteMembershipDiagnosticSink.Stage.VERIFIED_EMPTY, true)
    }

    @Test fun httpFailureIsSeparateFromBusinessFailure() = runBlocking {
        exercise(listOf(503 to "unavailable"), LiteMembershipDiagnosticSink.Stage.HTTP_STATUS)
    }

    @Test fun providerBusinessFailureIsClassified() = runBlocking {
        exercise(listOf(200 to """{"status":0,"error_code":20006,"error_msg":"PRIVATE"}"""),
            LiteMembershipDiagnosticSink.Stage.PROVIDER_FAILURE)
    }

    @Test fun sourceRejectsShortIncompletePage() = runBlocking {
        exercise(listOf(200 to rows(0, 3, listOf(21))), LiteMembershipDiagnosticSink.Stage.INCOMPLETE_PAGE)
    }

    @Test fun sourceRejectsTotalDriftAcrossPages() = runBlocking {
        exercise(listOf(200 to rows(0, 102, (1..100).toList()),
            200 to rows(100, 103, listOf(101, 102))), LiteMembershipDiagnosticSink.Stage.TOTAL_DRIFT)
    }

    @Test fun sourceRejectsDuplicateCanonicalSongAcrossPages() = runBlocking {
        exercise(listOf(200 to rows(0, 101, (1..100).toList()),
            200 to rows(100, 101, listOf(1))), LiteMembershipDiagnosticSink.Stage.DUPLICATE_SONG_ID)
    }

    @Test fun twoPageMembershipSuccessfullyComposes() = runBlocking {
        exercise(listOf(200 to rows(0, 101, (1..100).toList()),
            200 to rows(100, 101, listOf(101))), LiteMembershipDiagnosticSink.Stage.SOURCE_ACCEPTED, true)
    }

    @Test fun mismatchedBeginIndexRejected() = runBlocking {
        exercise(listOf(200 to rows(1, 1, emptyList())), LiteMembershipDiagnosticSink.Stage.BEGIN_SIZE_MISMATCH)
    }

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

    private class LocalMembership(private val responses: List<Pair<Int, String>>) : Closeable {
        constructor(body: String) : this(listOf(200 to body))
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
                    val (status, body) = responses[paths.size.coerceAtMost(responses.size) - 1]
                    val bytes = body.toByteArray(Charsets.UTF_8)
                    socket.getOutputStream().write(
                        "HTTP/1.1 $status ${if (status == 200) "OK" else "Unavailable"}\r\nContent-Type: application/json\r\nContent-Length: ${bytes.size}\r\nConnection: close\r\n\r\n"
                            .toByteArray() + bytes,
                    )
                }
            } catch (_: SocketException) { }
        }
        override fun close() { listener.close(); worker.join(3000); assertFalse(worker.isAlive) }
    }
}
