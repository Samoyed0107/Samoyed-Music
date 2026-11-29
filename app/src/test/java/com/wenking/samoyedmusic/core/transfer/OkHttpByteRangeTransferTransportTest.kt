package com.wenking.samoyedmusic.core.transfer

import java.io.IOException
import java.net.InetAddress
import java.net.UnknownHostException
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference
import okhttp3.Dns
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class OkHttpByteRangeTransferTransportTest {
    @Test
    fun nonZeroStartSendsRangeAndParses206Metadata() {
        val seen = AtomicReference<Request>()
        val client = OkHttpClient.Builder()
            .addInterceptor { chain ->
                seen.set(chain.request())
                Response.Builder()
                    .request(chain.request())
                    .protocol(Protocol.HTTP_1_1)
                    .code(206)
                    .message("Partial Content")
                    .header("Content-Range", "bytes 4-7/8")
                    .body("efgh".toResponseBody("application/octet-stream".toMediaType()))
                    .build()
            }
            .build()

        OkHttpByteRangeTransferTransport(client).open("https://cdn.example/media.bin", 4L).use { response ->
            assertEquals("bytes=4-", seen.get().header("Range"))
            assertEquals("identity", seen.get().header("Accept-Encoding"))
            assertEquals(206, response.statusCode)
            assertEquals(4L, response.contentRangeStart)
            assertEquals(7L, response.contentRangeEnd)
            assertEquals(8L, response.contentRangeTotal)
        }
    }

    @Test
    fun zeroStartDoesNotSendRangeAndMalformedContentRangeParsesAsAbsent() {
        val seen = AtomicReference<Request>()
        val client = OkHttpClient.Builder()
            .addInterceptor { chain ->
                seen.set(chain.request())
                Response.Builder()
                    .request(chain.request())
                    .protocol(Protocol.HTTP_1_1)
                    .code(206)
                    .message("Partial Content")
                    .header("Content-Range", "not-a-range")
                    .body("abcd".toResponseBody(null))
                    .build()
            }
            .build()

        OkHttpByteRangeTransferTransport(client).open("https://cdn.example/media.bin", 0L).use { response ->
            assertNull(seen.get().header("Range"))
            assertNull(response.contentRangeStart)
            assertNull(response.contentRangeEnd)
            assertNull(response.contentRangeTotal)
        }
    }

    @Test
    fun registeredControlCancelsBlockedHttpCall() {
        val entered = java.util.concurrent.CountDownLatch(1)
        val client = OkHttpClient.Builder()
            .addInterceptor { chain ->
                entered.countDown()
                while (!chain.call().isCanceled()) Thread.sleep(5)
                throw java.io.IOException("cancelled")
            }
            .build()
        val transport = OkHttpByteRangeTransferTransport(client)
        val control = ByteTransferControl()
        val executor = java.util.concurrent.Executors.newSingleThreadExecutor()
        try {
            val future = executor.submit<Boolean> {
                try {
                    transport.openCancellable("https://cdn.example/media.bin", 0L, control)
                    false
                } catch (_: java.io.IOException) {
                    true
                }
            }
            assertTrue(entered.await(2, java.util.concurrent.TimeUnit.SECONDS))

            control.request(ByteTransferCommand.Cancel)

            assertTrue(future.get(2, java.util.concurrent.TimeUnit.SECONDS))
        } finally {
            executor.shutdownNow()
        }
    }

    @Test
    fun initialUriPolicyRejectsUnsafeAndTrailingDotUrlsBeforeDispatchWhileAllowingPublicHttp() {
        val dispatchAttempts = AtomicInteger(0)
        val client = OkHttpClient.Builder()
            .addInterceptor { chain ->
                dispatchAttempts.incrementAndGet()
                val req = chain.request()
                val body = "ok".toResponseBody("application/octet-stream".toMediaType())
                Response.Builder()
                    .request(req)
                    .protocol(Protocol.HTTP_1_1)
                    .code(200)
                    .message("OK")
                    .header("Content-Length", "2")
                    .body(body)
                    .build()
            }
            .build()
        val transport = OkHttpByteRangeTransferTransport(client)

        val rejectedInitialUris = listOf(
            "http://127.0.0.1/media.mp4",
            "https://127.0.0.1/media.mp4",
            "http://localhost/media.mp4",
            "http://localhost./media.mp4",
            "https://localhost./media.mp4",
            "http://sub.localhost./media.mp4",
            "http://service.internal./media.mp4",
            "http://evil.invalid./media.mp4",
            "http://cdn.example:8080/media.mp4",
            "https://user:pass@cdn.example/media.mp4",
            "http://cdn.example/media.mp4#frag",
            "file:///sdcard/media.mp4",
        )
        for (badUrl in rejectedInitialUris) {
            assertThrows(IOException::class.java) {
                transport.open(badUrl, 0L)
            }
        }
        assertEquals(0, dispatchAttempts.get())

        transport.open("http://thirdparty-cdn.example.test/legacy.mp3", 0L).use { resp ->
            assertEquals(200, resp.statusCode)
            assertEquals("ok", resp.input.readBytes().toString(Charsets.UTF_8))
        }
        assertEquals(1, dispatchAttempts.get())
    }

    @Test
    fun redirectPolicyRejectsTrailingDotLocalhost() {
        val client = OkHttpClient.Builder()
            .followRedirects(false)
            .followSslRedirects(false)
            .addInterceptor { chain ->
                Response.Builder()
                    .request(chain.request())
                    .protocol(Protocol.HTTP_1_1)
                    .code(302)
                    .message("Found")
                    .header("Location", "http://localhost./secret")
                    .body("".toResponseBody(null))
                    .build()
            }
            .build()
        val ex = assertThrows(ByteRangeTransferHttpException::class.java) {
            OkHttpByteRangeTransferTransport(client).open("https://cdn.example/start", 0L)
        }
        assertEquals(302, ex.statusCode)
    }

    @Test
    fun publicOnlyDnsRejectsNonPublicAndPrivateIpsWhileAllowingPublicRoutableAddresses() {
        val disallowedIps = listOf(
            byteArrayOf(127, 0, 0, 1),
            byteArrayOf(10, 0, 0, 1),
            byteArrayOf(172.toByte(), 16, 0, 1),
            byteArrayOf(192.toByte(), 168.toByte(), 1, 1),
            byteArrayOf(169.toByte(), 254.toByte(), 169.toByte(), 254.toByte()),
            byteArrayOf(100, 64, 0, 1),
            byteArrayOf(0, 0, 0, 0),
            // ::1
            byteArrayOf(0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 1),
            // fc00::1 (IPv6 ULA)
            byteArrayOf(0xfc.toByte(), 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 1),
            // fe80::1 (IPv6 link-local)
            byteArrayOf(0xfe.toByte(), 0x80.toByte(), 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 1),
        )
        for (raw in disallowedIps) {
            val addr = InetAddress.getByAddress("rebind.example.test", raw)
            assertFalse("Expected non-public rejection for ${addr.hostAddress}", SafeMediaRedirectSupport.isPublicRoutableAddress(addr))
            val dns = SafeMediaRedirectSupport.publicOnlyDns(Dns { listOf(addr) })
            assertThrows(UnknownHostException::class.java) {
                dns.lookup("rebind.example.test")
            }
        }
        assertThrows(UnknownHostException::class.java) {
            SafeMediaRedirectSupport.publicOnlyDns(Dns { emptyList() }).lookup("empty.example.test")
        }

        val publicV4 = InetAddress.getByAddress("cdn.example.test", byteArrayOf(1, 1, 1, 1))
        val publicV6 = InetAddress.getByAddress(
            "cdn.example.test",
            byteArrayOf(0x26, 0x06, 0x47, 0x00, 0x47, 0x00, 0, 0, 0, 0, 0, 0, 0, 0, 0x11, 0x11),
        )
        assertTrue(SafeMediaRedirectSupport.isPublicRoutableAddress(publicV4))
        assertTrue(SafeMediaRedirectSupport.isPublicRoutableAddress(publicV6))
        val publicDns = SafeMediaRedirectSupport.publicOnlyDns(Dns { listOf(publicV4, publicV6) })
        assertEquals(listOf(publicV4, publicV6), publicDns.lookup("cdn.example.test"))

        // End-to-end OkHttpByteRangeTransferTransport with PUBLIC_ONLY_DNS rejects private-resolved hostname before TCP connect.
        val dnsBlockedClient = SafeMediaRedirectSupport.defaultTransferClient().newBuilder()
            .dns(SafeMediaRedirectSupport.publicOnlyDns(Dns { listOf(InetAddress.getByAddress(byteArrayOf(127, 0, 0, 1))) }))
            .build()
        assertThrows(UnknownHostException::class.java) {
            OkHttpByteRangeTransferTransport(dnsBlockedClient).open("http://rebind.example.test/legacy.mp3", 0L)
        }
    }
}
