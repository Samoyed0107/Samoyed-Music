package com.wenking.samoyedmusic.feature.video

import android.net.Uri
import androidx.media3.datasource.DataSpec
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import kotlin.concurrent.thread
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class LiteZeroRedirectHttpDataSourceTest {
    private lateinit var server: LocalHttpServer

    @Before
    fun setUp() {
        server = LocalHttpServer()
    }

    @After
    fun tearDown() {
        server.close()
    }

    @Test
    fun sameProtocolRedirectIsRejectedBeforeTargetIsFollowed() {
        val source = LiteZeroRedirectHttpDataSourceFactory().createDataSource()
        val error = runCatching {
            source.open(DataSpec(Uri.parse(server.url("/redirect"))))
        }.exceptionOrNull()
        runCatching { source.close() }
        Thread.sleep(100)

        assertTrue(error is java.io.IOException)
        assertEquals(1, server.redirectHits.get())
        assertEquals(0, server.targetHits.get())
    }

    @Test
    fun directLocalHttpBodyRemainsReadableWithoutRedirect() {
        val source = LiteZeroRedirectHttpDataSourceFactory().createDataSource()
        val length = source.open(DataSpec(Uri.parse(server.url("/direct"))))
        val buffer = ByteArray(64)
        val count = source.read(buffer, 0, buffer.size)
        source.close()

        assertEquals("local-direct-body".length.toLong(), length)
        assertEquals("local-direct-body", buffer.copyOf(count).decodeToString())
    }

    @Test
    fun callerHeadersAreRejectedBeforeAnyHttpDispatch() {
        val source = LiteZeroRedirectHttpDataSourceFactory().createDataSource()
        val spec = DataSpec.Builder()
            .setUri(Uri.parse(server.url("/target")))
            .setHttpRequestHeaders(mapOf("Authorization" to "Bearer forbidden"))
            .build()

        val error = runCatching { source.open(spec) }.exceptionOrNull()
        runCatching { source.close() }
        Thread.sleep(100)

        assertTrue(error is java.io.IOException)
        assertEquals(0, server.targetHits.get())
        assertEquals(0, server.connectionCount.get())
    }

    @Test
    fun media3IcyMetadataMarkerIsAcceptedButNeverForwarded() {
        val source = LiteZeroRedirectHttpDataSourceFactory().createDataSource()
        val spec = DataSpec.Builder()
            .setUri(Uri.parse(server.url("/direct")))
            .setHttpRequestHeaders(mapOf("Icy-MetaData" to "1"))
            .build()

        source.open(spec)
        val buffer = ByteArray(64)
        val count = source.read(buffer, 0, buffer.size)
        source.close()

        assertEquals("local-direct-body", buffer.copyOf(count).decodeToString())
        assertEquals(1, server.connectionCount.get())
        assertFalse(server.icyHeaderSeen.get())
    }

    @Test
    fun arbitraryNonCredentialHeaderStillFailsClosed() {
        val source = LiteZeroRedirectHttpDataSourceFactory().createDataSource()
        val spec = DataSpec.Builder()
            .setUri(Uri.parse(server.url("/target")))
            .setHttpRequestHeaders(mapOf("X-Not-Allowed" to "value"))
            .build()

        val error = runCatching { source.open(spec) }.exceptionOrNull()
        runCatching { source.close() }

        assertTrue(error is LiteVideoTransportException)
        assertEquals(0, server.connectionCount.get())
    }

    private class LocalHttpServer : AutoCloseable {
        private val closed = AtomicBoolean(false)
        private val server = ServerSocket(0, 8, InetAddress.getByName("127.0.0.1"))
        val connectionCount = AtomicInteger()
        val redirectHits = AtomicInteger()
        val targetHits = AtomicInteger()
        val icyHeaderSeen = AtomicBoolean(false)

        private val worker = thread(
            start = true,
            isDaemon = true,
            name = "lite-zero-redirect-test-server",
        ) {
            while (!closed.get()) {
                val socket = try {
                    server.accept()
                } catch (_: java.io.IOException) {
                    break
                }
                socket.use(::handle)
            }
        }

        fun url(path: String): String = "http://127.0.0.1:${server.localPort}$path"

        private fun handle(socket: Socket) {
            connectionCount.incrementAndGet()
            val reader = BufferedReader(InputStreamReader(socket.getInputStream(), Charsets.US_ASCII))
            val requestLine = reader.readLine().orEmpty()
            var line: String?
            do {
                line = reader.readLine()
                if (line?.startsWith("Icy-MetaData:", ignoreCase = true) == true) {
                    icyHeaderSeen.set(true)
                }
            } while (!line.isNullOrEmpty())
            val path = requestLine.split(' ').getOrNull(1).orEmpty()
            val output = socket.getOutputStream()
            when (path) {
                "/redirect" -> {
                    redirectHits.incrementAndGet()
                    val response = buildString {
                        append("HTTP/1.1 302 Found\r\n")
                        append("Location: ${url("/target")}\r\n")
                        append("Content-Length: 0\r\n")
                        append("Connection: close\r\n\r\n")
                    }
                    output.write(response.toByteArray(Charsets.US_ASCII))
                }
                "/target" -> {
                    targetHits.incrementAndGet()
                    writeBody(output, "should-never-be-followed")
                }
                "/direct" -> writeBody(output, "local-direct-body")
                else -> {
                    val response = "HTTP/1.1 404 Not Found\r\nContent-Length: 0\r\nConnection: close\r\n\r\n"
                    output.write(response.toByteArray(Charsets.US_ASCII))
                }
            }
            output.flush()
        }

        private fun writeBody(output: java.io.OutputStream, text: String) {
            val body = text.toByteArray(Charsets.UTF_8)
            val headers = "HTTP/1.1 200 OK\r\nContent-Length: ${body.size}\r\nConnection: close\r\n\r\n"
            output.write(headers.toByteArray(Charsets.US_ASCII))
            output.write(body)
        }

        override fun close() {
            closed.set(true)
            runCatching { server.close() }
            worker.join(500)
        }
    }
}
