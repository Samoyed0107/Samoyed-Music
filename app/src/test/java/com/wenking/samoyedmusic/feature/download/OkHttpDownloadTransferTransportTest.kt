package com.wenking.samoyedmusic.feature.download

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

class OkHttpDownloadTransferTransportTest {
    @Test
    fun resumeRequest_sendsRangeAndParses206ContentRange() {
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
                    .body("efgh".toResponseBody("audio/mpeg".toMediaType()))
                    .build()
            }
            .build()

        OkHttpDownloadTransferTransport(client).open("https://cdn.example/file.mp3", 4L).use { response ->
            assertEquals("bytes=4-", seen.get().header("Range"))
            assertEquals("identity", seen.get().header("Accept-Encoding"))
            assertEquals(206, response.statusCode)
            assertEquals(4L, response.contentRangeStart)
            assertEquals(7L, response.contentRangeEnd)
            assertEquals(8L, response.contentRangeTotal)
            assertEquals("efgh", response.input.readBytes().decodeToString())
        }
    }

    @Test
    fun freshRequest_doesNotSendRange() {
        val seen = AtomicReference<Request>()
        val client = OkHttpClient.Builder()
            .addInterceptor { chain ->
                seen.set(chain.request())
                Response.Builder()
                    .request(chain.request())
                    .protocol(Protocol.HTTP_1_1)
                    .code(200)
                    .message("OK")
                    .body("abcd".toResponseBody(null))
                    .build()
            }
            .build()

        OkHttpDownloadTransferTransport(client).open("https://cdn.example/file.mp3", 0L).use {
            assertNull(seen.get().header("Range"))
        }
    }

    @Test
    fun activeOkHttpCall_isCancelledByTransferControl() {
        val entered = java.util.concurrent.CountDownLatch(1)
        val client = OkHttpClient.Builder()
            .addInterceptor { chain ->
                entered.countDown()
                while (!chain.call().isCanceled()) {
                    Thread.sleep(5)
                }
                throw java.io.IOException("cancelled")
            }
            .build()
        val transport = OkHttpDownloadTransferTransport(client)
        val control = DownloadTransferControl()
        val executor = java.util.concurrent.Executors.newSingleThreadExecutor()
        try {
            val future = executor.submit<Boolean> {
                try {
                    transport.openCancellable("https://cdn.example/file.mp3", 0L, control)
                    false
                } catch (_: java.io.IOException) {
                    true
                }
            }
            assertTrue(entered.await(2, java.util.concurrent.TimeUnit.SECONDS))

            control.request(DownloadTransferCommand.Cancel)

            assertTrue(future.get(2, java.util.concurrent.TimeUnit.SECONDS))
        } finally {
            executor.shutdownNow()
        }
    }

    @Test
    fun non2xxPreservesConcreteAudioHttpExceptionIdentityStatusAndMessage() {
        val client = OkHttpClient.Builder()
            .addInterceptor { chain ->
                Response.Builder()
                    .request(chain.request())
                    .protocol(Protocol.HTTP_1_1)
                    .code(503)
                    .message("Service Unavailable")
                    .body("unavailable".toResponseBody(null))
                    .build()
            }
            .build()

        val failure = try {
            OkHttpDownloadTransferTransport(client).open("https://cdn.example/file.mp3", 0L)
            error("expected HTTP failure")
        } catch (failure: java.io.IOException) {
            failure
        }

        assertEquals(
            "com.wenking.samoyedmusic.feature.download.DownloadTransferHttpException",
            failure.javaClass.name,
        )
        assertTrue(failure is DownloadTransferHttpException)
        failure as DownloadTransferHttpException
        assertEquals(503, failure.statusCode)
        assertEquals("Download source HTTP 503", failure.message)
    }
}
