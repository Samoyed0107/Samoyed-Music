package com.wenking.samoyedmusic.data.remote.kugou.auth

import com.wenking.samoyedmusic.data.remote.kugou.liteCloudPlaybackRequest
import com.wenking.samoyedmusic.feature.account.auth.*
import com.wenking.samoyedmusic.playback.CloudPlaybackSourceRef
import java.io.Closeable
import java.net.InetAddress
import java.net.Proxy
import java.net.ServerSocket
import java.net.SocketException
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.Request
import org.junit.Assert.*
import org.junit.Test

class LiteCloudAuthTransportRecoveryR2Test {
    private val credential = AccountCredentialEnvelope(AccountIdentity(AccountProvider.KUGOU, "17"), "fixture-token",
        protocolProfile = LITE_CREDENTIAL_PROFILE, credentialVersion = 1)
    private val device = InstallDeviceIdentity("install", "seed", "mid", "uuid", "device", "-")
    private fun logical() = liteCloudPlaybackRequest(CloudPlaybackSourceRef("ab".repeat(16)))
    private fun wire() = KugouLiteCloudPlaybackAuthenticatedPolicy { 123L }.prepare(logical(), credential, device).request

    @Test fun onlyLiteCloudReadDropsReplayGateAndKeepsSignedClosedWire() {
        val request = wire()
        assertNull(request.tag(KugouNoAutomaticReplay::class.java))
        assertNotNull(request.tag(KugouNoRedirects::class.java))
        assertEquals("GET", request.method)
        assertNull(request.body)
        assertEquals("https", request.url.scheme)
        assertEquals("gateway.kugou.com", request.url.host)
        assertEquals("/bsstrackercdngz/v2/query_musicclound_url", request.url.encodedPath)
        val params = request.url.queryParameterNames.associateWith { request.url.queryParameter(it)!! }
        assertEquals(credential.token, params["token"])
        assertEquals("17", params["userid"])
        assertEquals("-", params["dfid"])
        assertEquals(com.wenking.samoyedmusic.data.remote.kugou.KugouSigningProfile.LITE_ANDROID.sign(params - "signature"), params["signature"])
        assertNotNull(request.tag(KugouAuthResponseLimit::class.java))
        for (bad in listOf(logical().copy(endpoint = "https://evil.test/"), logical().copy(method = "POST"),
            logical().copy(query = logical().query + ("token" to "injected")))) {
            assertThrows(IllegalArgumentException::class.java) { KugouLiteCloudPlaybackAuthenticatedPolicy().prepare(bad, credential, device) }
        }
        assertThrows(IllegalArgumentException::class.java) {
            KugouLiteCloudPlaybackAuthenticatedPolicy().prepare(logical(), credential.copy(protocolProfile = "wrong"), device)
        }
    }

    @Test fun readRecoversBrokenPooledConnectionButWriteReplayGateStillStopsIt() = runBlocking {
        for (write in listOf(false, true)) {
            Loopback(disconnectSecond = true).use { server ->
                val client = OkHttpClient.Builder().proxy(Proxy.NO_PROXY)
                    .connectTimeout(300, TimeUnit.MILLISECONDS).callTimeout(3, TimeUnit.SECONDS).build()
                try {
                    // Prime a successful pooled connection; the server drops its next exchange.
                    client.newCall(Request.Builder().url("http://127.0.0.1:${server.port}/warmup").build()).execute().use {
                        assertEquals("{}", it.body.string())
                    }
                    val builder = wire().newBuilder().url("http://127.0.0.1:${server.port}/resolve?token=fixture")
                    if (write) builder.tag(KugouNoAutomaticReplay::class.java, KugouNoAutomaticReplay)
                    val result = OkHttpKugouAuthTransport(client).execute(builder.build())
                    if (write) {
                        assertTrue(result is AuthGatewayResult.Failure)
                        assertEquals(2, server.requests.size)
                    } else {
                        assertEquals(200, (result as AuthGatewayResult.Success).value.statusCode)
                        assertEquals(3, server.requests.size)
                    }
                } finally { client.connectionPool.evictAll(); client.dispatcher.executorService.shutdown() }
            }
        }
    }

    @Test fun redirectsNeverReplaySignedQueryOrFollowCrossOrigin() = runBlocking {
        for (code in listOf(301, 302, 303, 307, 308)) {
            Loopback().use { target ->
                Loopback(code, "Location: http://localhost:${target.port}/leak?token=fixture\r\n").use { origin ->
                    val client = OkHttpClient.Builder().proxy(Proxy.NO_PROXY).callTimeout(3, TimeUnit.SECONDS).build()
                    try {
                        val result = OkHttpKugouAuthTransport(client).execute(wire().newBuilder()
                            .url("http://127.0.0.1:${origin.port}/resolve?token=fixture").build())
                        assertEquals(code, (result as AuthGatewayResult.Success).value.statusCode)
                        assertEquals(1, origin.requests.size)
                        assertTrue(target.requests.isEmpty())
                    } finally { client.connectionPool.evictAll(); client.dispatcher.executorService.shutdown() }
                }
            }
        }
    }

    @Test fun standardUntaggedTransportBehaviorRemainsAvailable() = runBlocking {
        Loopback(302, "Location: /next\r\n").use { server ->
            val client = OkHttpClient.Builder().proxy(Proxy.NO_PROXY).callTimeout(3, TimeUnit.SECONDS).build()
            try {
                val result = OkHttpKugouAuthTransport(client).execute(Request.Builder()
                    .url("http://127.0.0.1:${server.port}/resolve").build())
                assertEquals(200, (result as AuthGatewayResult.Success).value.statusCode)
                assertEquals(2, server.requests.size)
            } finally { client.connectionPool.evictAll(); client.dispatcher.executorService.shutdown() }
        }
    }

    private class Loopback(private val status: Int = 200, private val headers: String = "", private val disconnectSecond: Boolean = false) : Closeable {
        private val socket = ServerSocket(0, 10, InetAddress.getByName("127.0.0.1"))
        val port get() = socket.localPort
        val requests = CopyOnWriteArrayList<String>()
        private val worker = thread(isDaemon = true) {
            try {
                while (!socket.isClosed) socket.accept().use { peer ->
                    peer.soTimeout = 2000
                    val reader = peer.getInputStream().bufferedReader()
                    while (true) {
                        val first = reader.readLine() ?: break
                        requests += first
                        while (!reader.readLine().isNullOrEmpty()) { }
                        if (disconnectSecond && requests.size == 2) break
                        val code = if (requests.size == 1) status else 200
                        val extra = if (requests.size == 1) headers else ""
                        val connection = if (disconnectSecond && requests.size == 1) "keep-alive" else "close"
                        peer.getOutputStream().write("HTTP/1.1 $code Test\r\n${extra}Content-Length: 2\r\nConnection: $connection\r\n\r\n{}".toByteArray())
                        if (connection == "close") break
                    }
                }
            } catch (_: SocketException) { }
        }
        override fun close() { socket.close(); worker.join(3000); assertFalse(worker.isAlive) }
    }
}
