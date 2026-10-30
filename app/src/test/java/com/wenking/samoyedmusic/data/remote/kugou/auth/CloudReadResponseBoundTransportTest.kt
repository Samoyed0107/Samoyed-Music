package com.wenking.samoyedmusic.data.remote.kugou.auth

import com.wenking.samoyedmusic.feature.account.auth.AuthFailure
import com.wenking.samoyedmusic.feature.account.auth.AuthGatewayResult
import kotlin.reflect.KClass
import kotlinx.coroutines.runBlocking
import okhttp3.Call
import okhttp3.Callback
import okhttp3.EventListener
import okhttp3.MediaType
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import okio.BufferedSource
import okio.Timeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class CloudReadResponseBoundTransportTest {
    @Test
    fun knownLengthOverLimitIsRejectedAsInvalidResponse() = runBlocking {
        val result = execute(ByteArray(33) { 1 }.toResponseBody(), limit = 32L)

        assertTrue(result is AuthGatewayResult.Failure)
        assertEquals(AuthFailure.InvalidResponse, (result as AuthGatewayResult.Failure).error)
    }

    @Test
    fun unknownLengthOverLimitIsRejectedAsInvalidResponse() = runBlocking {
        val result = execute(UnknownLengthBody(ByteArray(33) { 2 }), limit = 32L)

        assertTrue(result is AuthGatewayResult.Failure)
        assertEquals(AuthFailure.InvalidResponse, (result as AuthGatewayResult.Failure).error)
    }

    @Test
    fun responseAtLimitRemainsReadable() = runBlocking {
        val bytes = ByteArray(32) { it.toByte() }
        val result = execute(bytes.toResponseBody(), limit = 32L)

        assertTrue(result is AuthGatewayResult.Success)
        assertTrue(bytes.contentEquals((result as AuthGatewayResult.Success).value.bodyBytes))
    }

    private suspend fun execute(
        body: ResponseBody,
        limit: Long,
    ): AuthGatewayResult<KugouAuthHttpResponse> {
        val transport = OkHttpKugouAuthTransport(ImmediateResponseCallFactory(body))
        val request = Request.Builder()
            .url("https://example.invalid/cloud-read-bound")
            .tag(KugouAuthResponseLimit::class.java, KugouAuthResponseLimit(limit))
            .build()
        return transport.execute(request)
    }

    private class UnknownLengthBody(bytes: ByteArray) : ResponseBody() {
        private val buffer = Buffer().write(bytes)

        override fun contentType(): MediaType? = null
        override fun contentLength(): Long = -1L
        override fun source(): BufferedSource = buffer
    }

    private class ImmediateResponseCallFactory(
        private val body: ResponseBody,
    ) : Call.Factory {
        override fun newCall(request: Request): Call = ImmediateResponseCall(request, body)
    }

    private class ImmediateResponseCall(
        private val providerRequest: Request,
        private val body: ResponseBody,
    ) : Call {
        private var executed = false
        private var cancelled = false

        override fun request(): Request = providerRequest
        override fun execute(): Response = error("Synchronous execution is forbidden")
        override fun enqueue(responseCallback: Callback) {
            executed = true
            responseCallback.onResponse(
                this,
                Response.Builder()
                    .request(providerRequest)
                    .protocol(Protocol.HTTP_1_1)
                    .code(200)
                    .message("OK")
                    .body(body)
                    .build(),
            )
        }

        override fun cancel() {
            cancelled = true
        }

        override fun isExecuted(): Boolean = executed
        override fun isCanceled(): Boolean = cancelled
        override fun timeout(): Timeout = Timeout.NONE
        override fun addEventListener(eventListener: EventListener) = Unit
        override fun <T : Any> tag(type: KClass<T>): T? = null
        override fun <T> tag(type: Class<out T>): T? = null
        override fun <T : Any> tag(type: KClass<T>, computeIfAbsent: () -> T): T = computeIfAbsent()
        override fun <T : Any> tag(type: Class<T>, computeIfAbsent: () -> T): T = computeIfAbsent()
        public override fun clone(): Call = ImmediateResponseCall(providerRequest, body)
    }
}
