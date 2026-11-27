package com.wenking.samoyedmusic.feature.video

import android.net.Uri
import androidx.media3.common.C
import androidx.media3.common.PlaybackException
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import java.io.BufferedReader
import java.io.IOException
import java.io.InputStreamReader
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.URI
import java.util.Collections
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import kotlin.concurrent.thread
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class BoundedVideoTransportMatrixTest {
    private lateinit var server: MatrixProxyServer

    @Before
    fun setUp() {
        server = MatrixProxyServer()
    }

    @After
    fun tearDown() {
        server.close()
    }

    @Test
    fun defaultAcceptedHostsIncludeCurrentLiveLiteCdnPair() {
        assertTrue(
            BoundedVideoTransportMeter.DEFAULT_ACCEPTED_HOSTS.containsAll(
                setOf("fsmvandroid.kugou.com", "fsmvandroid.tx.kugou.com"),
            ),
        )
    }

    @Test
    fun fullLoopbackHttpMatrixProducesSanitizedCausesAndFinalSnapshots() {
        successCase("/initial-200", expectedCode = 200)
        successCase("/range-206", position = 17L, expectedCode = 206)
        failureCase(
            path = "/range-200",
            position = 17L,
            expectedClassification = "HTTP_STATUS",
            expectedInvariant = "LITE_NONZERO_RANGE_REQUIRES_206",
            expectedCode = 200,
        )
        listOf(301, 302, 307, 308).forEach { code ->
            val beforeTarget = server.targetHits.get()
            successCase("/redirect-$code", expectedCodes = listOf(code, 200))
            assertEquals("safe CDN redirect $code should reach target", beforeTarget + 1, server.targetHits.get())
        }
        val beforeUnsafeTarget = server.targetHits.get()
        failureCase(
            path = "/redirect-unsafe",
            expectedClassification = "HTTP_STATUS",
            expectedInvariant = "LITE_REDIRECT_REJECTED",
            expectedCode = 302,
        )
        assertEquals("unsafe redirect must never reach target", beforeUnsafeTarget, server.targetHits.get())
        failureCase(
            path = "/redirect-excessive",
            expectedClassification = "HTTP_STATUS",
            expectedInvariant = "LITE_REDIRECT_REJECTED",
            expectedCode = 302,
            expectedCodes = listOf(302, 302, 302, 302),
        )
        listOf(403, 404, 416).forEach { code ->
            failureCase(
                path = "/status-$code",
                expectedClassification = "HTTP_STATUS",
                expectedInvariant = "LITE_HTTP_STATUS_REJECTED",
                expectedCode = code,
            )
        }
        failureCase(
            path = "/disconnect",
            expectedClassification = "IO",
            expectedInvariant = null,
            expectedCode = null,
        )
        failureCase(
            path = "/truncated",
            expectedClassification = "LITE_TRANSPORT",
            expectedInvariant = "LITE_TRUNCATED_BODY",
            expectedCode = 200,
            readBody = true,
        )
        requestCapCase()
        byteCapCase()
        headerInjectionCase()
        wrongHostCase()
    }

    @Test
    fun finalSnapshotIsImmutableAndEmittedExactlyOnce() {
        val meter = BoundedVideoTransportMeter()
        val emissions = mutableListOf<BoundedVideoTransportSnapshot>()
        meter.onOpen(position = 0L, length = C.LENGTH_UNSET.toLong())

        val first = meter.emitFinalSnapshotExactlyOnce(
            "ASSERTION_FAILURE",
            emit = emissions::add,
        )
        val second = meter.emitFinalSnapshotExactlyOnce(
            "SHOULD_NOT_REPLACE",
            emit = emissions::add,
        )

        assertEquals(1, emissions.size)
        assertEquals(first, second)
        assertEquals("ASSERTION_FAILURE", second.terminalInvariant)
        assertEquals(1L, second.dataSourceOpenCount)
    }

    private fun successCase(
        path: String,
        position: Long = 0L,
        expectedCode: Int = 200,
        expectedCodes: List<Int> = listOf(expectedCode),
    ) {
        val meter = BoundedVideoTransportMeter()
        val source = meter.createFactory(server.port).createDataSource()
        val terminal = try {
            source.open(spec(path, position = position))
            drain(source)
            "SUCCESS"
        } finally {
            runCatching { source.close() }
        }
        val snapshot = meter.emitFinalSnapshotExactlyOnce(terminal) {}
        assertEquals(expectedCodes, snapshot.statusCodes)
        assertEquals(expectedCodes.size.toLong(), snapshot.cdnNetworkRequests)
        assertEquals(1L, snapshot.dataSourceOpenCount)
        assertEquals(if (position > 0L) 1L else 0L, snapshot.nonzeroRangeRequests)
        assertEquals("SUCCESS", snapshot.terminalInvariant)
        assertEquals(listOf("fsmvpc.kugou.com"), snapshot.acceptedHostNames)
    }

    private fun failureCase(
        path: String,
        position: Long = 0L,
        expectedClassification: String,
        expectedInvariant: String?,
        expectedCode: Int?,
        readBody: Boolean = false,
        expectedCodes: List<Int> = listOfNotNull(expectedCode),
    ) {
        val meter = BoundedVideoTransportMeter()
        val source = meter.createFactory(server.port).createDataSource()
        var error: Throwable? = null
        val snapshot = try {
            try {
                source.open(spec(path, position = position))
                if (readBody) drain(source)
            } catch (failure: Throwable) {
                error = failure
            }
            val observed = requireNotNull(error)
            val diagnostic = diagnostic(observed)
            assertEquals(expectedClassification, diagnostic.classification)
            assertEquals(expectedInvariant, diagnostic.invariant)
            assertEquals(expectedCode, diagnostic.httpResponseCode)
            assertFalse(diagnostic.toString().contains("token="))
            meter.emitFinalSnapshotExactlyOnce(
                terminalInvariant = expectedInvariant ?: expectedClassification,
            ) {}
        } finally {
            runCatching { source.close() }
        }
        assertEquals(1L, snapshot.dataSourceOpenCount)
        if (expectedCodes.isNotEmpty()) {
            assertEquals(expectedCodes, snapshot.statusCodes)
        }
    }

    private fun requestCapCase() {
        val meter = BoundedVideoTransportMeter(requestCap = 4)
        repeat(4) {
            val source = meter.createFactory(server.port).createDataSource()
            source.open(spec("/tiny"))
            drain(source)
            source.close()
        }
        val fifth = meter.createFactory(server.port).createDataSource()
        val error = runCatching { fifth.open(spec("/tiny")) }.exceptionOrNull()
        runCatching { fifth.close() }
        val diagnostic = diagnostic(requireNotNull(error))
        assertEquals("LITE_TRANSPORT", diagnostic.classification)
        assertEquals("BOUNDED_MEDIA_REQUEST_CAP_EXCEEDED", diagnostic.invariant)
        val snapshot = meter.emitFinalSnapshotExactlyOnce("REQUEST_CAP_FAILURE") {}
        assertEquals(5L, snapshot.cdnNetworkRequests)
        assertEquals(5L, snapshot.dataSourceOpenCount)
        assertEquals(4, snapshot.statusCodes.size)
    }

    private fun byteCapCase() {
        val meter = BoundedVideoTransportMeter(byteCap = BoundedVideoTransportMeter.DEFAULT_BYTE_CAP)
        val source = meter.createFactory(server.port).createDataSource()
        source.open(spec("/over-byte-cap"))
        val error = runCatching { drain(source) }.exceptionOrNull()
        runCatching { source.close() }
        val diagnostic = diagnostic(requireNotNull(error))
        assertEquals("LITE_TRANSPORT", diagnostic.classification)
        assertEquals("BOUNDED_MEDIA_BYTE_CAP_EXCEEDED", diagnostic.invariant)
        val snapshot = meter.emitFinalSnapshotExactlyOnce("BYTE_CAP_FAILURE") {}
        assertEquals(BoundedVideoTransportMeter.DEFAULT_BYTE_CAP, snapshot.appReadBytes)
        assertEquals(1L, snapshot.cdnNetworkRequests)
    }

    private fun headerInjectionCase() {
        val beforeConnections = server.connectionCount.get()
        val meter = BoundedVideoTransportMeter()
        val source = meter.createFactory(server.port).createDataSource()
        val error = runCatching {
            source.open(
                DataSpec.Builder()
                    .setUri(Uri.parse(providerUrl("/tiny")))
                    .setHttpRequestHeaders(mapOf("Authorization" to "Bearer never-retain"))
                    .build(),
            )
        }.exceptionOrNull()
        runCatching { source.close() }
        val diagnostic = diagnostic(requireNotNull(error))
        assertEquals("LITE_TRANSPORT", diagnostic.classification)
        assertEquals("LITE_CALLER_HEADERS_REJECTED", diagnostic.invariant)
        val snapshot = meter.emitFinalSnapshotExactlyOnce("HEADER_REJECTION") {}
        assertEquals(0L, snapshot.cdnNetworkRequests)
        assertEquals(1L, snapshot.credentialHeaderRejectionCount)
        assertEquals(beforeConnections, server.connectionCount.get())
        assertFalse(diagnostic.toString().contains("never-retain"))
    }

    private fun wrongHostCase() {
        val beforeConnections = server.connectionCount.get()
        val meter = BoundedVideoTransportMeter()
        val source = meter.createFactory(server.port).createDataSource()
        val error = runCatching {
            source.open(DataSpec(Uri.parse("http://wrong.example.invalid/tiny")))
        }.exceptionOrNull()
        runCatching { source.close() }
        val diagnostic = diagnostic(requireNotNull(error))
        assertEquals("LITE_TRANSPORT", diagnostic.classification)
        assertEquals("BOUNDED_MEDIA_HOST_REJECTED", diagnostic.invariant)
        val snapshot = meter.emitFinalSnapshotExactlyOnce("HOST_REJECTION") {}
        assertEquals(1L, snapshot.cdnNetworkRequests)
        assertTrue(snapshot.acceptedHostNames.isEmpty())
        assertEquals(beforeConnections, server.connectionCount.get())
    }

    private fun diagnostic(failure: Throwable): Media3FailureDiagnostic =
        classifyMedia3Failure(
            PlaybackException(
                "Source error",
                failure,
                PlaybackException.ERROR_CODE_IO_UNSPECIFIED,
            ),
        )

    private fun spec(path: String, position: Long = 0L): DataSpec =
        DataSpec.Builder()
            .setUri(Uri.parse(providerUrl(path)))
            .setPosition(position)
            .build()

    private fun providerUrl(path: String): String = "http://fsmvpc.kugou.com$path"

    private fun drain(source: DataSource) {
        val buffer = ByteArray(32 * 1024)
        while (true) {
            val count = source.read(buffer, 0, buffer.size)
            if (count == C.RESULT_END_OF_INPUT) return
        }
    }

    private class MatrixProxyServer : AutoCloseable {
        private val closed = AtomicBoolean(false)
        private val server = ServerSocket(0, 16, InetAddress.getByName("127.0.0.1"))
        val connectionCount = AtomicInteger()
        val targetHits = AtomicInteger()
        val requests = Collections.synchronizedList(mutableListOf<String>())
        val port: Int get() = server.localPort

        private val worker = thread(
            start = true,
            isDaemon = true,
            name = "video1-r4-matrix-proxy",
        ) {
            while (!closed.get()) {
                val socket = try {
                    server.accept()
                } catch (_: IOException) {
                    break
                }
                connectionCount.incrementAndGet()
                thread(isDaemon = true) { socket.use(::handle) }
            }
        }

        private fun handle(socket: Socket) {
            val reader = BufferedReader(InputStreamReader(socket.getInputStream(), Charsets.ISO_8859_1))
            val requestLine = reader.readLine() ?: return
            val headers = linkedMapOf<String, String>()
            while (true) {
                val line = reader.readLine() ?: return
                if (line.isEmpty()) break
                val split = line.indexOf(':')
                if (split > 0) {
                    headers[line.substring(0, split).trim().lowercase()] =
                        line.substring(split + 1).trim()
                }
            }
            requests += requestLine
            val rawTarget = requestLine.split(' ').getOrNull(1) ?: "/"
            val path = runCatching { URI(rawTarget).path }.getOrNull()
                ?.takeIf(String::isNotBlank)
                ?: rawTarget
            if (path == "/target") targetHits.incrementAndGet()

            when {
                path == "/disconnect" -> return
                path == "/truncated" -> writeResponse(socket, 200, declaredLength = 64, body = byteArrayOf(1, 2, 3, 4))
                path == "/over-byte-cap" -> writeLargeResponse(socket, BoundedVideoTransportMeter.DEFAULT_BYTE_CAP + 1)
                path == "/range-206" -> {
                    assertTrue(headers["range"]?.startsWith("bytes=17-") == true)
                    writeResponse(socket, 206, body = "range".toByteArray())
                }
                path == "/range-200" -> {
                    assertTrue(headers["range"]?.startsWith("bytes=17-") == true)
                    writeResponse(socket, 200, body = "wrong-range".toByteArray())
                }
                path == "/redirect-unsafe" -> writeResponse(
                    socket,
                    302,
                    extraHeaders = listOf("Location: https://example.invalid/target"),
                )
                path == "/redirect-excessive" -> writeResponse(
                    socket,
                    302,
                    extraHeaders = listOf("Location: http://fsmvpc.kugou.com/redirect-excessive"),
                )
                path.startsWith("/redirect-") -> {
                    val code = path.substringAfterLast('-').toInt()
                    writeResponse(
                        socket,
                        code,
                        extraHeaders = listOf("Location: http://fsmvpc.kugou.com/target"),
                    )
                }
                path.startsWith("/status-") -> writeResponse(
                    socket,
                    path.substringAfterLast('-').toInt(),
                )
                else -> writeResponse(socket, 200, body = "ok".toByteArray())
            }
        }

        private fun writeResponse(
            socket: Socket,
            code: Int,
            declaredLength: Long? = null,
            body: ByteArray = ByteArray(0),
            extraHeaders: List<String> = emptyList(),
        ) {
            val out = socket.getOutputStream()
            val reason = when (code) {
                200 -> "OK"
                206 -> "Partial Content"
                301 -> "Moved Permanently"
                302 -> "Found"
                307 -> "Temporary Redirect"
                308 -> "Permanent Redirect"
                403 -> "Forbidden"
                404 -> "Not Found"
                416 -> "Range Not Satisfiable"
                else -> "Status"
            }
            val headers = buildString {
                append("HTTP/1.1 $code $reason\r\n")
                append("Connection: close\r\n")
                append("Content-Length: ${declaredLength ?: body.size.toLong()}\r\n")
                extraHeaders.forEach { append(it).append("\r\n") }
                append("\r\n")
            }
            out.write(headers.toByteArray(Charsets.ISO_8859_1))
            out.write(body)
            out.flush()
        }

        private fun writeLargeResponse(socket: Socket, size: Long) {
            val out = socket.getOutputStream()
            val headers = (
                "HTTP/1.1 200 OK\r\n" +
                    "Connection: close\r\n" +
                    "Content-Length: $size\r\n\r\n"
                ).toByteArray(Charsets.ISO_8859_1)
            out.write(headers)
            val chunk = ByteArray(64 * 1024)
            var remaining = size
            while (remaining > 0) {
                val count = minOf(chunk.size.toLong(), remaining).toInt()
                try {
                    out.write(chunk, 0, count)
                } catch (_: IOException) {
                    break
                }
                remaining -= count
            }
            runCatching { out.flush() }
        }

        override fun close() {
            if (!closed.compareAndSet(false, true)) return
            runCatching { server.close() }
            worker.join(2_000)
        }
    }
}
