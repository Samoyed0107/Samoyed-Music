package com.wenking.samoyedmusic.playback

import android.net.Uri
import androidx.media3.common.C
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSpec
import com.wenking.samoyedmusic.core.remote.RemotePlaybackSourceGuard
import com.wenking.samoyedmusic.diagnostics.LiteAudioPlaybackDiagnostics
import com.wenking.samoyedmusic.diagnostics.PlaybackDiagnosticAttempt
import com.wenking.samoyedmusic.diagnostics.PlaybackVipRankDiagnostics
import java.io.BufferedReader
import java.io.IOException
import java.io.InputStreamReader
import java.net.ConnectException
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.SocketException
import java.nio.charset.StandardCharsets
import java.util.Locale
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference
import kotlin.concurrent.thread
import okhttp3.Interceptor
import okhttp3.OkHttpClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(manifest = Config.NONE, sdk = [33])
@UnstableApi
class LiteAudioMediaDataSourceRepairTest {
    @Test
    fun d01CurrentGuardActivatesAndOpensWithoutChangingSuccessSemantics() {
        TestServer { socket, _, _ -> reply(socket, 200, "", "abc") }.use { server ->
            val guard = CurrentGuard(server.uri)
            assertTrue(guard.activateForPlayback())
            val lines = captureDiagnostics { attempt ->
                val source = LiteAudioMediaDataSource(guard, attempt)
                assertEquals(3L, source.open(spec(server.uri)))
                assertEquals(1, source.read(ByteArray(1), 0, 1))
                source.close()
            }
            assertTrue(lines.any { it.contains("stage=GUARD_OPEN_CHECK_CURRENT") })
            assertTrue(lines.any { it.contains("stage=SOURCE_OPEN_SUCCESS") })
            assertTrue(lines.any { it.contains("stage=FIRST_BYTE_SUCCESS") })
        }
    }

    @Test
    fun d02GuardRetiredAfterAttachBeforeOpenIsTypedStaleBeforeOpen() {
        val current = AtomicBoolean(true)
        TestServer { socket, _, _ -> reply(socket, 200, "", "abc") }.use { server ->
            val guard = CurrentGuard(server.uri, current)
            assertTrue(guard.activateForPlayback())
            guard.retire()
            val lines = captureDiagnostics { attempt ->
                val source = LiteAudioMediaDataSource(guard, attempt)
                val failure = runCatching { source.open(spec(server.uri)) }.exceptionOrNull()
                assertTrue(failure is IOException)
                source.close()
            }
            assertTrue(lines.any { it.contains("stage=GUARD_OPEN_CHECK_STALE") })
            assertTrue(lines.any { it.contains("stage=GUARD_STALE_BEFORE_OPEN") })
            assertEquals(0, server.hits)
        }
    }

    @Test
    fun d03Http403IsTypedWithoutChangingRejection() {
        TestServer { socket, _, _ -> reply(socket, 403, "", "denied") }.use { server ->
            val lines = captureDiagnostics { attempt ->
                val source = LiteAudioMediaDataSource(CurrentGuard(server.uri), attempt)
                val failure = runCatching { source.open(spec(server.uri)) }.exceptionOrNull()
                assertTrue(failure is IOException)
                source.close()
            }
            assertTrue(lines.any { it.contains("stage=HTTP_403") && it.contains("http_status=403") })
        }
    }

    @Test
    fun d04Http302IsTypedWithoutFollowingRedirect() {
        TestServer { socket, _, _ -> reply(socket, 302, "Location: https://example.invalid/next\r\n", "") }.use { server ->
            val lines = captureDiagnostics { attempt ->
                val source = LiteAudioMediaDataSource(CurrentGuard(server.uri), attempt)
                val failure = runCatching { source.open(spec(server.uri)) }.exceptionOrNull()
                assertTrue(failure is IOException)
                source.close()
            }
            assertTrue(lines.any { it.contains("stage=HTTP_3XX") && it.contains("http_status=302") })
            assertEquals(1, server.hits)
        }
    }

    @Test
    fun d05ConnectFailureIsTypedNetworkConnect() {
        val uri = "https://fsandroid.kugou.com/synthetic.mp3"
        val client = OkHttpClient.Builder()
            .addInterceptor(Interceptor { throw ConnectException("synthetic") })
            .build()
        val lines = captureDiagnostics { attempt ->
            val source = LiteAudioMediaDataSource(CurrentGuard(uri), attempt, client)
            val failure = runCatching { source.open(spec(uri)) }.exceptionOrNull()
            assertTrue(failure is ConnectException)
            source.close()
        }
        assertTrue(lines.any { it.contains("stage=NETWORK_CONNECT") })
        assertFalse(lines.joinToString("\n").contains(uri))
    }

    @Test
    fun d06Valid200BodyEmitsOpenAndFirstByteSuccess() {
        TestServer { socket, _, _ -> reply(socket, 200, "", "abcdef") }.use { server ->
            val lines = captureDiagnostics { attempt ->
                val source = LiteAudioMediaDataSource(CurrentGuard(server.uri), attempt)
                assertEquals(6L, source.open(spec(server.uri)))
                val bytes = ByteArray(6)
                assertEquals(6, source.read(bytes, 0, bytes.size))
                assertEquals("abcdef", String(bytes, StandardCharsets.US_ASCII))
                source.close()
            }
            assertTrue(lines.any { it.contains("stage=HTTP_200") })
            assertTrue(lines.any { it.contains("stage=SOURCE_OPEN_SUCCESS") })
            assertTrue(lines.any { it.contains("stage=FIRST_BYTE_SUCCESS") })
        }
    }

    @Test
    fun sourceRelationIsAttemptScopedEqualityOnlyAndNeverLogsUri() {
        val first = PlaybackDiagnosticAttempt(9101)
        val second = PlaybackDiagnosticAttempt(9102)
        val third = PlaybackDiagnosticAttempt(9103)
        val lines = mutableListOf<String>()
        LiteAudioPlaybackDiagnostics.clearEphemeralSourceRelationsForTesting()
        PlaybackVipRankDiagnostics.setObserverForTesting { lines += it.render() }
        try {
            val uriA = "https://fsandroid.kugou.com/private-a.mp3?secret=one"
            val uriB = "https://fsandroid.kugou.com/private-b.mp3?secret=two"
            LiteAudioPlaybackDiagnostics.emitSourceRelation(first, "occurrence", uriA)
            LiteAudioPlaybackDiagnostics.emitSourceRelation(second, "occurrence", uriA)
            LiteAudioPlaybackDiagnostics.emitSourceRelation(third, "occurrence", uriB)
            assertTrue(lines.any { it.contains("same_as_previous_for_song=TRUE") })
            assertTrue(lines.any { it.contains("same_as_previous_for_song=FALSE") })
            val rendered = lines.joinToString("\n")
            assertFalse(rendered.contains(uriA))
            assertFalse(rendered.contains(uriB))
            assertFalse(rendered.contains("secret="))
        } finally {
            PlaybackVipRankDiagnostics.setObserverForTesting(null)
            LiteAudioPlaybackDiagnostics.clearEphemeralSourceRelationsForTesting()
        }
    }

    @Test
    fun healthyProgressiveStreamSurvivesTwentySecondBoundary() {
        TestServer { socket, _, _ ->
            val output = socket.getOutputStream()
            output.write(
                "HTTP/1.1 200 OK\r\nContent-Length: 21\r\nConnection: close\r\n\r\n"
                    .toByteArray(StandardCharsets.US_ASCII),
            )
            output.flush()
            repeat(21) {
                output.write('x'.code)
                output.flush()
                Thread.sleep(1_000)
            }
        }.use { server ->
            val source = LiteAudioMediaDataSource(CurrentGuard(server.uri))
            val started = System.nanoTime()
            assertEquals(21L, source.open(spec(server.uri)))
            val buffer = ByteArray(1)
            var count = 0
            while (count < 21) {
                val read = source.read(buffer, 0, 1)
                if (read == C.RESULT_END_OF_INPUT) break
                count += read
            }
            val elapsedMs = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - started)
            assertEquals(21, count)
            assertTrue("stream must cross former 20s callTimeout", elapsedMs >= 20_000)
            assertEquals(C.RESULT_END_OF_INPUT, source.read(buffer, 0, 1))
            source.close()
        }
    }

    @Test
    fun idleReadStillTimesOutAndCloseCancelsBlockedRead() {
        TestServer { socket, _, _ ->
            val output = socket.getOutputStream()
            output.write(
                "HTTP/1.1 200 OK\r\nContent-Length: 1\r\nConnection: close\r\n\r\n"
                    .toByteArray(StandardCharsets.US_ASCII),
            )
            output.flush()
            Thread.sleep(30_000)
        }.use { server ->
            val source = LiteAudioMediaDataSource(CurrentGuard(server.uri))
            source.open(spec(server.uri))
            val failure = runCatching { source.read(ByteArray(1), 0, 1) }.exceptionOrNull()
            assertTrue(failure is IOException)
            source.close()
        }

        val handlerStarted = CountDownLatch(1)
        TestServer { socket, _, _ ->
            val output = socket.getOutputStream()
            output.write(
                "HTTP/1.1 200 OK\r\nContent-Length: 1\r\nConnection: close\r\n\r\n"
                    .toByteArray(StandardCharsets.US_ASCII),
            )
            output.flush()
            handlerStarted.countDown()
            Thread.sleep(30_000)
        }.use { server ->
            val source = LiteAudioMediaDataSource(CurrentGuard(server.uri))
            source.open(spec(server.uri))
            assertTrue(handlerStarted.await(2, TimeUnit.SECONDS))
            val readFailure = AtomicReference<Throwable?>()
            val done = CountDownLatch(1)
            thread(isDaemon = true) {
                try {
                    source.read(ByteArray(1), 0, 1)
                } catch (t: Throwable) {
                    readFailure.set(t)
                } finally {
                    done.countDown()
                }
            }
            Thread.sleep(200)
            source.close()
            assertTrue("close must cancel a blocked read", done.await(2, TimeUnit.SECONDS))
            assertTrue(readFailure.get() is IOException)
        }
    }

    @Test
    fun rangeAdmissionRejectsMissingWrongAndIgnoredRanges() {
        val cases = listOf(
            ResponseCase(206, "", "efgh"),
            ResponseCase(206, "Content-Range: bytes 0-3/8\r\n", "abcd"),
            ResponseCase(206, "Content-Range: bytes 4-7/7\r\n", "efgh"),
            ResponseCase(200, "", "abcdefgh"),
        )
        cases.forEach { response ->
            TestServer { socket, _, _ -> reply(socket, response.status, response.extra, response.body) }.use { server ->
                val source = LiteAudioMediaDataSource(CurrentGuard(server.uri))
                val failure = runCatching { source.open(spec(server.uri, position = 4)) }.exceptionOrNull()
                assertTrue("case=$response", failure is IOException)
                source.close()
            }
        }
    }

    @Test
    fun validRangeReopenEofAndLengthStayAligned() {
        TestServer { socket, _, headers ->
            if (headers["range"] == "bytes=4-") {
                reply(socket, 206, "Content-Range: bytes 4-7/8\r\n", "efgh")
            } else {
                reply(socket, 200, "", "abcdefgh")
            }
        }.use { server ->
            val source = LiteAudioMediaDataSource(CurrentGuard(server.uri))
            assertEquals(8L, source.open(spec(server.uri)))
            val all = ByteArray(8)
            assertEquals(8, source.read(all, 0, all.size))
            assertEquals(C.RESULT_END_OF_INPUT, source.read(all, 0, all.size))
            source.close()

            assertEquals(4L, source.open(spec(server.uri, position = 4)))
            val tail = ByteArray(8)
            assertEquals(4, source.read(tail, 0, tail.size))
            assertEquals("efgh", String(tail, 0, 4, StandardCharsets.US_ASCII))
            assertEquals(C.RESULT_END_OF_INPUT, source.read(tail, 0, tail.size))
            source.close()
        }
    }


    @Test
    fun declaredRangePrematureEofFailsClosed() {
        TestServer { socket, _, _ ->
            val output = socket.getOutputStream()
            output.write("HTTP/1.1 206 Partial Content\r\nContent-Range: bytes 4-7/8\r\nConnection: close\r\n\r\nefg".toByteArray(StandardCharsets.US_ASCII))
            output.flush()
        }.use { server ->
            val source = LiteAudioMediaDataSource(CurrentGuard(server.uri))
            assertEquals(4L, source.open(spec(server.uri, 4, 4)))
            val bytes = ByteArray(4)
            assertEquals(3, source.read(bytes, 0, 4))
            val failure = runCatching { source.read(bytes, 0, 4) }.exceptionOrNull()
            assertTrue("truncated declared 206 must fail", failure is IOException)
            assertEquals(null, source.getUri())
            source.close()
        }
    }

    @Test
    fun legalSmaller206AndUnknownTotalAreAccepted() {
        listOf("Content-Range: bytes 4-6/8\r\n" to "efg", "Content-Range: bytes 4-7/*\r\n" to "efgh").forEach { (range, body) ->
            TestServer { socket, _, _ -> reply(socket, 206, range, body) }.use { server ->
                val source = LiteAudioMediaDataSource(CurrentGuard(server.uri))
                assertEquals(body.length.toLong(), source.open(spec(server.uri, 4, 4)))
                val bytes = ByteArray(4)
                assertEquals(body.length, source.read(bytes, 0, 4))
                assertEquals(C.RESULT_END_OF_INPUT, source.read(bytes, 0, 4))
                source.close()
            }
        }
    }

    @Test
    fun trulyUnknownResponseLengthCanEndNormally() {
        TestServer { socket, _, _ ->
            val output = socket.getOutputStream()
            output.write("HTTP/1.1 200 OK\r\nConnection: close\r\n\r\nabc".toByteArray(StandardCharsets.US_ASCII))
            output.flush()
        }.use { server ->
            val source = LiteAudioMediaDataSource(CurrentGuard(server.uri))
            assertEquals(C.LENGTH_UNSET.toLong(), source.open(spec(server.uri)))
            assertEquals(3, source.read(ByteArray(8), 0, 8))
            assertEquals(C.RESULT_END_OF_INPUT, source.read(ByteArray(8), 0, 8))
            source.close()
        }
    }

    @Test
    fun exactUriAndCallerCredentialsFailBeforeDispatch() {
        TestServer { socket, _, _ -> reply(socket, 200, "", "abcd") }.use { server ->
            val source = LiteAudioMediaDataSource(CurrentGuard(server.uri))
            val headerFailure = runCatching {
                source.open(
                    DataSpec.Builder()
                        .setUri(Uri.parse(server.uri))
                        .setHttpRequestHeaders(mapOf("Authorization" to "forbidden"))
                        .build(),
                )
            }.exceptionOrNull()
            assertTrue(headerFailure is IOException)

            val uriFailure = runCatching {
                source.open(spec(server.uri + "?different=1"))
            }.exceptionOrNull()
            assertTrue(uriFailure is IOException)
            assertEquals(0, server.hits)
            source.close()
        }
    }

    @Test
    fun sessionRevocationStopsSubsequentRead() {
        val current = AtomicBoolean(true)
        TestServer { socket, _, _ -> reply(socket, 200, "", "abcdefgh") }.use { server ->
            val source = LiteAudioMediaDataSource(CurrentGuard(server.uri, current))
            source.open(spec(server.uri))
            assertEquals(1, source.read(ByteArray(1), 0, 1))
            current.set(false)
            val failure = runCatching { source.read(ByteArray(1), 0, 1) }.exceptionOrNull()
            assertTrue(failure is IOException)
            assertFalse(source.getUri() != null)
            source.close()
        }
    }

    @Test
    fun preResponseHeaderEofReportsExactlyOneTypedFreshSourceFailure() {
        TestServer { socket, _, _ ->
            // Accept the request and close before writing any HTTP status line or response header.
            socket.shutdownOutput()
        }.use { server ->
            val events = mutableListOf<RemoteSourceOpenFailureEvent>()
            val context = RemoteSourceOpenAttemptContext(
                occurrenceId = PlaybackQueueEntryId("pre-response-eof"),
                sourceAttemptId = 7L,
                deferredGeneration = 3L,
            )
            val lines = captureDiagnostics { attempt ->
                val source = LiteAudioMediaDataSource(
                    guard = CurrentGuard(server.uri),
                    diagnosticAttempt = attempt,
                    sourceOpenFailureContext = context,
                    sourceOpenFailureReporter = events::add,
                )
                assertTrue(runCatching { source.open(spec(server.uri)) }.exceptionOrNull() is IOException)
                source.close()
            }
            assertEquals(listOf(RemoteSourceOpenFailureEvent(context, RemoteSourceOpenFailureKind.PRE_RESPONSE_HEADER_EOF)), events)
            assertTrue(lines.any { it.contains("stage=PRE_RESPONSE_HEADER_EOF") })
        }
    }

    @Test
    fun httpAndPolicyFailuresNeverReportFreshSourceFailure() {
        listOf(403, 404, 429, 500).forEach { status ->
            TestServer { socket, _, _ -> reply(socket, status, "", "rejected") }.use { server ->
                val events = mutableListOf<RemoteSourceOpenFailureEvent>()
                val context = RemoteSourceOpenAttemptContext(PlaybackQueueEntryId("http-$status"), 1L, 0L)
                val source = LiteAudioMediaDataSource(
                    guard = CurrentGuard(server.uri),
                    sourceOpenFailureContext = context,
                    sourceOpenFailureReporter = events::add,
                )
                assertTrue(runCatching { source.open(spec(server.uri)) }.exceptionOrNull() is IOException)
                source.close()
                assertTrue("HTTP $status must not request a fresh source", events.isEmpty())
            }
        }

        TestServer { socket, _, _ -> reply(socket, 200, "", "ok") }.use { server ->
            val events = mutableListOf<RemoteSourceOpenFailureEvent>()
            val context = RemoteSourceOpenAttemptContext(PlaybackQueueEntryId("policy"), 1L, 0L)
            val source = LiteAudioMediaDataSource(
                guard = CurrentGuard(server.uri),
                sourceOpenFailureContext = context,
                sourceOpenFailureReporter = events::add,
            )
            val badSpec = DataSpec.Builder()
                .setUri(Uri.parse(server.uri))
                .setHttpRequestHeaders(mapOf("Authorization" to "forbidden"))
                .build()
            assertTrue(runCatching { source.open(badSpec) }.exceptionOrNull() is IOException)
            source.close()
            assertEquals(0, server.hits)
            assertTrue(events.isEmpty())
        }
    }

    @Test
    fun staleGuardConnectFailureAndPost200EofNeverReportFreshSourceFailure() {
        val staleEvents = mutableListOf<RemoteSourceOpenFailureEvent>()
        val staleContext = RemoteSourceOpenAttemptContext(PlaybackQueueEntryId("stale"), 1L, 0L)
        val staleSource = LiteAudioMediaDataSource(
            guard = CurrentGuard("https://fsandroid.kugou.com/stale.mp3", AtomicBoolean(false)),
            sourceOpenFailureContext = staleContext,
            sourceOpenFailureReporter = staleEvents::add,
        )
        assertTrue(runCatching { staleSource.open(spec("https://fsandroid.kugou.com/stale.mp3")) }.exceptionOrNull() is IOException)
        assertTrue(staleEvents.isEmpty())

        val connectEvents = mutableListOf<RemoteSourceOpenFailureEvent>()
        val connectUri = "https://fsandroid.kugou.com/connect.mp3"
        val connectSource = LiteAudioMediaDataSource(
            guard = CurrentGuard(connectUri),
            client = OkHttpClient.Builder().addInterceptor(Interceptor { throw ConnectException("synthetic") }).build(),
            sourceOpenFailureContext = RemoteSourceOpenAttemptContext(PlaybackQueueEntryId("connect"), 1L, 0L),
            sourceOpenFailureReporter = connectEvents::add,
        )
        assertTrue(runCatching { connectSource.open(spec(connectUri)) }.exceptionOrNull() is ConnectException)
        assertTrue(connectEvents.isEmpty())

        TestServer { socket, _, _ ->
            val output = socket.getOutputStream()
            output.write(
                "HTTP/1.1 206 Partial Content\r\nContent-Range: bytes 4-7/8\r\nConnection: close\r\n\r\nefg"
                    .toByteArray(StandardCharsets.US_ASCII),
            )
            output.flush()
        }.use { server ->
            val events = mutableListOf<RemoteSourceOpenFailureEvent>()
            val source = LiteAudioMediaDataSource(
                guard = CurrentGuard(server.uri),
                sourceOpenFailureContext = RemoteSourceOpenAttemptContext(PlaybackQueueEntryId("post-200"), 1L, 0L),
                sourceOpenFailureReporter = events::add,
            )
            assertEquals(4L, source.open(spec(server.uri, 4, 4)))
            assertEquals(3, source.read(ByteArray(4), 0, 4))
            assertTrue(runCatching { source.read(ByteArray(4), 0, 4) }.exceptionOrNull() is IOException)
            source.close()
            assertTrue(events.isEmpty())
        }
    }

    private fun spec(uri: String, position: Long = 0L, length: Long = C.LENGTH_UNSET.toLong()): DataSpec =
        DataSpec.Builder()
            .setUri(Uri.parse(uri))
            .setPosition(position)
            .setLength(length)
            .build()

    private fun captureDiagnostics(block: (PlaybackDiagnosticAttempt) -> Unit): List<String> {
        val lines = mutableListOf<String>()
        LiteAudioPlaybackDiagnostics.clearEphemeralSourceRelationsForTesting()
        PlaybackVipRankDiagnostics.setObserverForTesting { lines += it.render() }
        try {
            block(PlaybackDiagnosticAttempt(9001))
        } finally {
            PlaybackVipRankDiagnostics.setObserverForTesting(null)
            LiteAudioPlaybackDiagnostics.clearEphemeralSourceRelationsForTesting()
        }
        return lines
    }

    private class CurrentGuard(
        override val exactUri: String,
        private val current: AtomicBoolean = AtomicBoolean(true),
    ) : RemotePlaybackSourceGuard {
        override fun isCurrent(): Boolean = current.get()
        override fun retire() {
            current.set(false)
        }
    }

    private data class ResponseCase(val status: Int, val extra: String, val body: String)

    private class TestServer(
        private val handler: (Socket, String, Map<String, String>) -> Unit,
    ) : AutoCloseable {
        private val socket = ServerSocket(0, 8, InetAddress.getByName("127.0.0.1"))
        private val closed = AtomicBoolean(false)
        @Volatile var hits: Int = 0
            private set
        val uri: String = "http://127.0.0.1:${socket.localPort}/synthetic.mp3"
        private val worker = thread(isDaemon = true, name = "lite-audio-repair-server") {
            while (!closed.get()) {
                try {
                    socket.accept().use { client ->
                        hits += 1
                        val reader = BufferedReader(InputStreamReader(client.getInputStream(), StandardCharsets.US_ASCII))
                        val first = reader.readLine().orEmpty()
                        val headers = linkedMapOf<String, String>()
                        while (true) {
                            val line = reader.readLine() ?: break
                            if (line.isEmpty()) break
                            val colon = line.indexOf(':')
                            if (colon > 0) {
                                headers[line.substring(0, colon).lowercase(Locale.ROOT)] =
                                    line.substring(colon + 1).trim()
                            }
                        }
                        handler(client, first, headers)
                    }
                } catch (e: Exception) {
                    if (!closed.get() && e !is SocketException) {
                        throw e
                    }
                }
            }
        }

        override fun close() {
            closed.set(true)
            runCatching { socket.close() }
            worker.interrupt()
            worker.join(1_000)
        }
    }

    private fun reply(socket: Socket, status: Int, extra: String, body: String) {
        val bytes = body.toByteArray(StandardCharsets.US_ASCII)
        val output = socket.getOutputStream()
        output.write(
            ("HTTP/1.1 $status Synthetic\r\n" +
                "Content-Length: ${bytes.size}\r\n" +
                "Connection: close\r\n" +
                extra +
                "\r\n").toByteArray(StandardCharsets.US_ASCII),
        )
        output.write(bytes)
        output.flush()
    }
}
