package com.wenking.samoyedmusic.core.transfer

import java.util.concurrent.atomic.AtomicReference
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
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
}
