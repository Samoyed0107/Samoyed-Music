package com.wenking.samoyedmusic.data.remote.kugou

import java.io.Closeable
import java.net.InetAddress
import java.net.ServerSocket
import java.net.SocketException
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger
import kotlin.concurrent.thread
import kotlinx.coroutines.runBlocking
import com.wenking.samoyedmusic.core.remote.RemoteDataError
import com.wenking.samoyedmusic.core.remote.RemoteDataResult
import com.wenking.samoyedmusic.feature.search.remote.KugouLiteSearchRemoteDataSource
import okhttp3.Request
import okhttp3.OkHttpClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class KugouLiteSearchExchangeTest {
    @Test fun unguardedOkHttp540_repeats503ZeroDespiteDisabledConnectionRecovery() {
        LoopbackServer(503, "Retry-After: 0\r\n").use { server ->
            val client = OkHttpClient.Builder().followRedirects(false).followSslRedirects(false)
                .retryOnConnectionFailure(false).build()
            client.newCall(Request.Builder().url(server.url).build()).execute().use {
                assertEquals(200, it.code)
                assertEquals(503, it.priorResponse?.code)
            }
            server.finish()
            assertEquals(2, server.requests.size)
            client.connectionPool.evictAll()
        }
    }

    @Test fun singleExchangePolicy_preservesFirstStatusHeadersBodyAndGetRequest() {
        LoopbackServer(503, "Retry-After: 0\r\n").use { server ->
            val client = newKugouLiteSearchHttpClient()
            val request = Request.Builder().url(server.url).build()
            client.newCall(request).execute().use { response ->
                assertEquals(503, response.code)
                assertEquals("0", response.header("Retry-After"))
                assertEquals("Test", response.message)
                assertEquals(request, response.request)
                assertEquals(null, response.priorResponse)
                assertEquals("""{"status":1,"error_code":0,"data":{"total":0,"lists":[]}}""", response.body.string())
            }
            server.finish()
            assertEquals(1, server.requests.size)
            client.connectionPool.evictAll()
        }
    }
    @Test fun http200_hasOneExchange() = checkExchange(200)
    @Test fun responseMetadataMatchesActualWireStatus() {
        listOf(503, 421, 407, 408, 200, 599).forEach { status ->
            val headers = if (status == 503) "Retry-After: 0\r\n" else "X-Lite-First: yes\r\n"
            LoopbackServer(status, headers).use { server ->
                val client = newKugouLiteSearchHttpClient()
                val request = Request.Builder().url(server.url).build()
                client.newCall(request).execute().use { response ->
                    assertEquals("outer $status", status, response.code)
                    assertEquals("nested $status", status, response.networkResponse?.code)
                    assertEquals("Test", response.message)
                    assertEquals(request, response.request)
                    assertEquals(null, response.priorResponse)
                    assertEquals("""{"status":1,"error_code":0,"data":{"total":0,"lists":[]}}""", response.body.string())
                    assertEquals(if (status == 503) "0" else "yes", response.header(if (status == 503) "Retry-After" else "X-Lite-First"))
                }
                server.finish()
                assertEquals("wire requests $status", 1, server.requests.size)
                client.connectionPool.evictAll()
            }
        }
    }
    @Test fun http503RetryAfterZero_hasOneExchangeAndPreservesFirstFailure() = checkExchange(503, "Retry-After: 0\r\n")
    @Test fun http503WithoutRetryAfter_hasOneExchange() = checkExchange(503)
    @Test fun http408_hasOneExchange() = checkExchange(408, "Retry-After: 0\r\n")
    @Test fun redirects_haveOneExchange() {
        listOf(301, 302, 303, 307, 308).forEach { checkExchange(it, "Location: /second\r\n") }
    }
    @Test fun challengesAndMisdirection_haveOneExchange() {
        listOf(401, 407, 421).forEach { checkExchange(it, "WWW-Authenticate: Basic realm=\"test\"\r\n") }
    }
    @Test fun connectionFailure_doesNotReconnect() = runBlocking {
        LoopbackServer(disconnect = true).use { server ->
            val client = newKugouLiteSearchHttpClient()
            val result = KugouHttpClient(client).execute(Request.Builder().url(server.url).build())
            assertEquals(RemoteDataResult.Failure(RemoteDataError.Network), result)
            server.finish()
            assertEquals(1, server.connections.get())
            assertEquals(1, server.requests.size)
            client.connectionPool.evictAll()
        }
    }

    private fun checkExchange(code: Int, headers: String = "") = runBlocking {
        LoopbackServer(code, headers).use { server ->
            val client = newKugouLiteSearchHttpClient()
            val http = KugouHttpClient(client)
            val repository = KugouLiteSearchRemoteDataSource(executeRequest = { request ->
                http.execute(request.newBuilder().url(server.url).build())
            })
            val result = repository.searchSongs("Q")
            server.finish()
            assertEquals("HTTP $code exchange count", 1, server.requests.size)
            assertEquals("HTTP $code connection count", 1, server.connections.get())
            when (code) {
                200 -> assertTrue(result is RemoteDataResult.Success)
                401 -> assertEquals(RemoteDataResult.Failure(RemoteDataError.AuthRequired), result)
                in 300..399 -> assertEquals(RemoteDataResult.Failure(RemoteDataError.ProviderFailure(code, "Unexpected redirect")), result)
                else -> assertEquals(RemoteDataResult.Failure(RemoteDataError.ProviderFailure(code, null)), result)
            }
            assertTrue(server.requests.single().startsWith("GET /"))
            client.connectionPool.evictAll()
        }
    }

    private class LoopbackServer(
        private val code: Int = 200,
        private val headers: String = "",
        private val disconnect: Boolean = false,
    ) : Closeable {
        private val socket = ServerSocket(0, 10, InetAddress.getByName("127.0.0.1"))
        val url = "http://127.0.0.1:${socket.localPort}/search"
        val requests = CopyOnWriteArrayList<String>()
        val connections = AtomicInteger()
        private val worker = thread(isDaemon = true) {
            try {
                while (!socket.isClosed) {
                    socket.accept().use { peer ->
                        connections.incrementAndGet()
                        peer.soTimeout = 2000
                        val input = peer.getInputStream().bufferedReader()
                        val firstLine = input.readLine() ?: return@use
                        requests += firstLine
                        while (!input.readLine().isNullOrEmpty()) { /* consume headers */ }
                        if (!disconnect) {
                            // A second exchange receives success, exposing hidden follow-ups.
                            val responseCode = if (requests.size == 1) code else 200
                            val body = """{"status":1,"error_code":0,"data":{"total":0,"lists":[]}}"""
                            val bytes = body.toByteArray()
                            val response = "HTTP/1.1 $responseCode Test\r\n${if (requests.size == 1) headers else ""}Content-Length: ${bytes.size}\r\nConnection: close\r\n\r\n"
                            peer.getOutputStream().write(response.toByteArray() + bytes)
                        }
                    }
                }
            } catch (_: SocketException) { /* closed after synchronous call completed */ }
        }
        fun finish() { socket.close(); worker.join(3000); assertTrue(!worker.isAlive) }
        override fun close() { finish() }
    }
}
