package com.wenking.samoyedmusic.feature.playlist.remote

import com.wenking.samoyedmusic.core.model.RemoteCatalogEntityKind
import com.wenking.samoyedmusic.core.model.RemoteCatalogProvider
import com.wenking.samoyedmusic.core.model.RemoteCatalogRef
import com.wenking.samoyedmusic.core.model.PlaylistOrigin
import com.wenking.samoyedmusic.core.model.PlaylistSummary
import com.wenking.samoyedmusic.core.model.PlaylistWriteOwnership
import com.wenking.samoyedmusic.core.remote.RemoteDataResult
import com.wenking.samoyedmusic.data.remote.kugou.*
import com.wenking.samoyedmusic.feature.playlist.LitePlaylistSearchSnapshot
import com.wenking.samoyedmusic.feature.search.SearchPlaylistResult
import com.wenking.samoyedmusic.playback.FakePlayerController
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
        inspect: ((LitePlaylistMembership, List<String>, List<String>) -> Unit)? = null,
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
                if (inspect != null) inspect((actual as RemoteDataResult.Success).value, events, server.paths.toList())
            } finally {
                httpClient.dispatcher.executorService.shutdown()
                httpClient.connectionPool.evictAll()
            }
        }
    }

    @Test fun allIdentitylessNonemptyPageCannotMasqueradeAsEmpty() = runBlocking {
        exercise(listOf(200 to """{"status":1,"error_code":0,"data":{"begin_idx":0,"pagesize":100,"count":1,"songs":[{"name":"Offline"}]}}"""),
            LiteMembershipDiagnosticSink.Stage.NO_USABLE_IDENTITIES, true) { membership, _, paths ->
            assertEquals(1, membership.total)
            assertEquals(1, membership.rawRowsLoaded)
            assertTrue(membership.songs.isEmpty())
            assertTrue(membership.pagesComplete)
            assertEquals(listOf("0"), requestOffsets(paths))
        }
    }

    private fun partialRows(begin: Int, total: Int, raw: Int, skipped: Int): String {
        val entries = (0 until raw).map { index ->
            if (index < skipped) """{"name":"Offline"}"""
            else """{"mixsongid":"${begin + index + 1}","name":"Offline"}"""
        }
        return """{"status":1,"error_code":0,"data":{"begin_idx":$begin,"pagesize":100,"count":$total,"songs":[${entries.joinToString(",")}]}}"""
    }

    private fun assertMappedIds(membership: LitePlaylistMembership, expectedNativeIds: List<Int>) {
        assertEquals(expectedNativeIds.size, membership.songs.size)
        val refs = membership.songs.map { song -> requireNotNull(RemoteCatalogRef.parseCanonicalId(song.id)) }
        assertTrue(refs.all { it.provider == RemoteCatalogProvider.Kugou && it.entityKind == RemoteCatalogEntityKind.Song })
        assertEquals(expectedNativeIds.map(Int::toString), refs.map(RemoteCatalogRef::nativeId))
    }

    private fun requestOffsets(paths: List<String>): List<String> = paths.map { request ->
        request.substringAfter("begin_idx=", missingDelimiterValue = "MISSING").substringBefore('&').substringBefore(' ')
    }

    @Test fun oneHundredRawNinetySevenMappedAccepted() = runBlocking {
        exercise(listOf(200 to partialRows(0, 100, 100, 3)),
            LiteMembershipDiagnosticSink.Stage.PARTIAL_ROWS_ACCEPTED, true) { membership, events, paths ->
            assertEquals(100, membership.total)
            assertMappedIds(membership, (4..100).toList())
            assertEquals(listOf("0"), requestOffsets(paths))
            val parsed = events.single { it.contains("stage=PAGE_PARSED") }
            assertTrue(parsed.contains("rawRowCount=100 mappedRowCount=97 skippedRowCount=3"))
            assertFalse(events.toString().contains(membership.songs.first().id))
            assertFalse(events.toString().contains("mixsongid"))
            assertFalse(events.toString().contains("hash"))
        }
    }

    @Test fun oneHundredRawNinetySixMappedAccepted() = runBlocking {
        exercise(listOf(200 to partialRows(0, 100, 100, 4)),
            LiteMembershipDiagnosticSink.Stage.PARTIAL_ROWS_ACCEPTED, true) { membership, events, paths ->
            assertEquals(100, membership.total)
            assertMappedIds(membership, (5..100).toList())
            assertEquals(listOf("0"), requestOffsets(paths))
            assertTrue(events.any { it.contains("rawRowCount=100 mappedRowCount=96 skippedRowCount=4") })
        }
    }

    @Test fun skippedRowsDoNotShiftSubsequentPageOffset() = runBlocking {
        exercise(listOf(200 to partialRows(0, 102, 100, 3),
            200 to partialRows(100, 102, 2, 1)),
            LiteMembershipDiagnosticSink.Stage.PARTIAL_ROWS_ACCEPTED, true) { membership, events, paths ->
            assertEquals(102, membership.total)
            assertMappedIds(membership, (4..100).toList() + 102)
            assertEquals(listOf("0", "100"), requestOffsets(paths))
            assertTrue(events.any { it.contains("beginIndex=100") && it.contains("rawRowCount=2 mappedRowCount=1 skippedRowCount=1") })
        }
    }

    @Test fun skippedRowsDoNotRelaxIncompletePageRejection() = runBlocking {
        exercise(listOf(200 to partialRows(0, 102, 99, 3)),
            LiteMembershipDiagnosticSink.Stage.INCOMPLETE_PAGE)
    }

    @Test fun declaredPageSizeMismatchStillRejects() = runBlocking {
        exercise(listOf(200 to partialRows(0, 1, 1, 0).replace("\"pagesize\":100", "\"pagesize\":99")),
            LiteMembershipDiagnosticSink.Stage.BEGIN_SIZE_MISMATCH)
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

    @Test fun sourceAcceptsSafeTotalGrowthAcrossPages() = runBlocking {
        exercise(listOf(200 to rows(0, 102, (1..100).toList()),
            200 to rows(100, 103, listOf(101, 102, 103))), LiteMembershipDiagnosticSink.Stage.SOURCE_ACCEPTED, true) {
                membership, _, paths ->
            assertEquals(103, membership.total)
            assertEquals(103, membership.rawRowsLoaded)
            assertEquals(listOf("0", "100"), requestOffsets(paths))
        }
    }

    @Test fun shortNonTailPageNeverPublishesPoisonedCursor() = runBlocking {
        LocalMembership(
            listOf(
                200 to rows(0, 250, (1..100).toList()),
                200 to rows(100, 250, (101..150).toList()),
            ),
        ).use { server ->
            val client = newKugouLitePlaylistDetailHttpClient()
            try {
                val source = KugouLitePlaylistMembershipSource(
                    currentContext = { null },
                    factory = KugouLitePlaylistMembershipRequestFactory(server.endpoint.toHttpUrl()) { 1700000000123L },
                    http = KugouHttpClient(client),
                    anonymousPublic = true,
                )
                val published = mutableListOf<Int>()
                val result = source.loadIncrementally(LitePlaylistDetailTarget(6409645)) { partial ->
                    published += partial.rawRowsLoaded
                }
                assertTrue(result is RemoteDataResult.Failure)
                assertEquals(listOf(100), published)
                assertEquals(listOf("0", "100"), requestOffsets(server.paths.toList()))
            } finally {
                client.dispatcher.executorService.shutdown()
                client.connectionPool.evictAll()
            }
        }
    }

    @Test fun sourceRejectsDuplicateCanonicalSongAcrossPages() = runBlocking {
        exercise(listOf(200 to rows(0, 101, (1..100).toList()),
            200 to rows(100, 101, listOf(1))), LiteMembershipDiagnosticSink.Stage.DUPLICATE_SONG_ID)
    }

    @Test fun twoPageMembershipSuccessfullyComposes() = runBlocking {
        exercise(listOf(200 to rows(0, 101, (1..100).toList()),
            200 to rows(100, 101, listOf(101))), LiteMembershipDiagnosticSink.Stage.SOURCE_ACCEPTED, true) { membership, _, paths ->
            assertEquals(101, membership.total)
            assertMappedIds(membership, (1..101).toList())
            assertEquals(listOf("0", "100"), requestOffsets(paths))
        }
    }

    @Test fun twoPageMembershipPublishesFirstHundredBeforeSecondPageCompletes() = runBlocking {
        LocalMembership(
            listOf(
                200 to rows(0, 101, (1..100).toList()),
                200 to rows(100, 101, listOf(101)),
            ),
        ).use { server ->
            val client = newKugouLitePlaylistDetailHttpClient()
            try {
                val source = KugouLitePlaylistMembershipSource(
                    currentContext = { null },
                    factory = KugouLitePlaylistMembershipRequestFactory(server.endpoint.toHttpUrl()) { 1700000000123L },
                    http = KugouHttpClient(client),
                    anonymousPublic = true,
                )
                val published = mutableListOf<Pair<Int, Boolean>>()
                val result = source.loadIncrementally(LitePlaylistDetailTarget(6409645)) { partial ->
                    published += partial.songs.size to partial.pagesComplete
                } as RemoteDataResult.Success

                assertEquals(listOf(100 to false, 101 to true), published)
                assertEquals(101, result.value.songs.size)
                assertTrue(result.value.pagesComplete)
            } finally {
                client.dispatcher.executorService.shutdown()
                client.connectionPool.evictAll()
            }
        }
    }

    @Test fun fourHundredNineteenMembersRequireFiveCompletePagesBeforeQueueSnapshot() = runBlocking {
        val pages = listOf(0, 100, 200, 300, 400).map { start ->
            200 to rows(start, 419, ((start + 1)..minOf(start + 100, 419)).toList())
        }
        exercise(pages, LiteMembershipDiagnosticSink.Stage.SOURCE_ACCEPTED, true) { membership, _, paths ->
            assertEquals(419, membership.total)
            assertMappedIds(membership, (1..419).toList())
            assertEquals(listOf("0", "100", "200", "300", "400"), requestOffsets(paths))
        }
    }

    @Test fun mismatchedBeginIndexRejected() = runBlocking {
        exercise(listOf(200 to rows(1, 1, emptyList())), LiteMembershipDiagnosticSink.Stage.BEGIN_SIZE_MISMATCH)
    }

    @Test fun interleavedIdentitylessRowsReachSelectedDetailAndOnlyValidPlaybackQueues() = runBlocking {
        val body = """{"status":1,"error_code":0,"data":{"begin_idx":0,"pagesize":100,"count":5,"songs":[{"mixsongid":"81","name":"First"},{"name":"No identity"},{"mixsongid":"82","name":"Second"},{"name":"No identity either"},{"mixsongid":"83","name":"Third"}]}}"""
        LocalMembership(body).use { server ->
            val client = newKugouLitePlaylistDetailHttpClient()
            try {
                val source = KugouLitePlaylistMembershipSource(
                    currentContext = { null },
                    factory = KugouLitePlaylistMembershipRequestFactory(server.endpoint.toHttpUrl()) { 1700000000123L },
                    http = KugouHttpClient(client),
                    anonymousPublic = true,
                )
                val search = SearchPlaylistResult(
                    playlist = PlaylistSummary(
                        id = "lite-public-search-specialid:6409645", title = "Partial fixture", songCount = 5,
                        description = "Search4 summary", origin = PlaylistOrigin.RemoteCatalog,
                        writeOwnership = PlaylistWriteOwnership.ReadOnly,
                    ),
                    creator = "Search owner", creatorId = "39", playCount = 1,
                    artworkUrl = null,
                )
                val selection = requireNotNull(LitePlaylistSearchSnapshot.fromQualifiedClick(search, "qualified:6409645", "search"))
                val repo = KugouLitePlaylistDetailRepository(
                    currentContext = { error("metadata route must not be called") },
                    membershipSource = source,
                )
                val detail = (repo.loadSelectedPlaylist(selection.canonicalId, selection) as RemoteDataResult.Success).value
                assertFalse(detail.songListUnavailable)
                assertEquals(3, detail.sourceTrackCount)
                assertEquals(5, detail.searchReportedSongCount)
                assertEquals(listOf("81", "82", "83"), detail.tracks.map {
                    requireNotNull(RemoteCatalogRef.parseCanonicalId(it.id)).nativeId
                })
                assertEquals(listOf("First", "Second", "Third"), detail.tracks.map { it.title })
                assertEquals(listOf("0"), requestOffsets(server.paths.toList()))
                val controller = FakePlayerController(queue = emptyList())
                val all = detail.playAllSelection
                controller.playQueue(all.queue, all.startIndex)
                assertEquals(detail.tracks, controller.state.queue)
                val row = requireNotNull(detail.playbackSelectionForIndex(1))
                controller.playQueue(row.queue, row.startIndex)
                assertEquals(detail.tracks[1], controller.state.currentSong)
                val nextController = FakePlayerController(queue = listOf(detail.tracks[0]), initialQueueIndex = 0)
                nextController.enqueueNext(detail.tracks.drop(1))
                assertEquals(detail.tracks, nextController.state.queue)
                assertNull(detail.playbackSelectionForIndex(3))
            } finally { client.dispatcher.executorService.shutdown(); client.connectionPool.evictAll() }
        }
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
