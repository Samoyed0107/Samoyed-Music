package com.wenking.samoyedmusic.data.remote.kugou

import java.io.Closeable
import java.io.IOException
import java.net.InetAddress
import java.net.ServerSocket
import java.net.SocketException
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlin.concurrent.thread
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

/** Uses the real production VIDEO wrapper and its unmodified internal OkHttp client. */
class KugouLiteVideoSearchExchangeTest {
    private fun productionClient(): OkHttpClient {
        val wrapper = newKugouLiteVideoSearchHttpClient()
        val field = KugouHttpClient::class.java.getDeclaredField("callFactory")
        field.isAccessible = true
        return field.get(wrapper) as OkHttpClient
    }

    @Test fun genuineWireOuterAndNestedStatusesMatchAndBodiesClose() {
        val client = productionClient()
        try {
            listOf(503, 421, 407, 408, 200, 599).forEach { status ->
                Loopback(status, if (status == 503) "Retry-After: 0\r\n" else "").use { server ->
                    val request = Request.Builder().url(server.url).tag(String::class.java, "original-$status").build()
                    val response = client.newCall(request).execute()
                    val bodySource = response.body.source()
                    response.use {
                        assertEquals("outer $status", status, it.code)
                        assertEquals("nested $status", status, it.networkResponse?.code)
                        assertSame(request, it.request)
                        assertEquals(request.url, it.networkResponse?.request?.url)
                        assertEquals("Test", it.message)
                        assertEquals(Protocol.HTTP_1_1, it.protocol)
                        assertEquals(listOf("alpha", "beta"), it.headers.values("X-Multi"))
                        assertEquals(it.headers, it.networkResponse?.headers)
                        assertNull(it.priorResponse)
                        assertNull(it.networkResponse?.priorResponse)
                        assertEquals("wire-$status", it.body.string())
                    }
                    assertTrue("body must close after use", runCatching { bodySource.request(1) }.isFailure)
                    server.finish()
                    assertEquals("wire requests $status", 1, server.requests.size)
                    assertEquals("wire connections $status", 1, server.connections.get())
                }
            }
        } finally { shutdown(client) }
    }

    @Test fun redirectNeverFollowsAndFailureNeverRetries() {
        val client = productionClient()
        try {
            listOf(301, 302, 303, 307, 308).forEach { status ->
                Loopback(status, "Location: /second\r\n").use { server ->
                    client.newCall(Request.Builder().url(server.url).build()).execute().use {
                        assertEquals(status, it.code)
                        assertEquals(status, it.networkResponse?.code)
                        assertNull(it.priorResponse)
                        assertEquals("wire-$status", it.body.string())
                    }
                    server.finish()
                    assertEquals(1, server.requests.size)
                }
            }
            Loopback(200, disconnect = true).use { server ->
                assertTrue(runCatching {
                    client.newCall(Request.Builder().url(server.url).build()).execute().close()
                }.exceptionOrNull() is IOException)
                server.finish()
                assertEquals(1, server.requests.size)
                assertEquals(1, server.connections.get())
            }
        } finally { shutdown(client) }
    }

    @Test fun overlappingCallsRetainPerCallWireTruth() {
        val client = productionClient()
        val statuses = listOf(503, 421, 407, 408, 200, 599)
        val barrier = CountDownLatch(statuses.size)
        val servers = statuses.map { Loopback(it, if (it == 503) "Retry-After: 0\r\n" else "", barrier) }
        val executor = Executors.newFixedThreadPool(statuses.size)
        try {
            val futures = statuses.indices.map { index ->
                executor.submit {
                    val request = Request.Builder().url(servers[index].url).build()
                    client.newCall(request).execute().use {
                        assertEquals(statuses[index], it.code)
                        assertEquals(statuses[index], it.networkResponse?.code)
                        assertSame(request, it.request)
                        assertEquals("wire-${statuses[index]}", it.body.string())
                    }
                }
            }
            futures.forEach { it.get(15, TimeUnit.SECONDS) }
            servers.forEach { server ->
                server.finish()
                assertEquals(1, server.requests.size)
            }
        } finally {
            executor.shutdownNow()
            servers.forEach { it.close() }
            shutdown(client)
        }
    }

    private fun shutdown(client: OkHttpClient) {
        client.connectionPool.evictAll()
        client.dispatcher.executorService.shutdown()
    }

    private class Loopback(
        private val status: Int,
        private val extraHeaders: String = "",
        private val arrival: CountDownLatch? = null,
        private val disconnect: Boolean = false,
    ) : Closeable {
        private val listener = ServerSocket(0, 16, InetAddress.getByName("127.0.0.1"))
        val url = "http://127.0.0.1:${listener.localPort}/video"
        val requests = CopyOnWriteArrayList<String>()
        val connections = AtomicInteger()
        private val worker = thread(isDaemon = true) {
            try {
                while (!listener.isClosed) {
                    listener.accept().use { peer ->
                        connections.incrementAndGet()
                        peer.soTimeout = 5000
                        val reader = peer.getInputStream().bufferedReader()
                        val line = reader.readLine() ?: return@use
                        requests += line
                        while (!reader.readLine().isNullOrEmpty()) { }
                        arrival?.countDown()
                        arrival?.await(10, TimeUnit.SECONDS)
                        if (!disconnect) {
                            val wireStatus = if (requests.size == 1) status else 200
                            val bytes = "wire-$wireStatus".toByteArray()
                            val headers = if (requests.size == 1) extraHeaders else ""
                            val head = "HTTP/1.1 $wireStatus Test\r\n${headers}X-Multi: alpha\r\nX-Multi: beta\r\nContent-Length: ${bytes.size}\r\nConnection: close\r\n\r\n"
                            peer.getOutputStream().write(head.toByteArray() + bytes)
                        }
                    }
                }
            } catch (_: SocketException) { }
        }
        fun finish() {
            listener.close()
            worker.join(3000)
            assertTrue("loopback worker must terminate", !worker.isAlive)
        }
        override fun close() { finish() }
    }
}
