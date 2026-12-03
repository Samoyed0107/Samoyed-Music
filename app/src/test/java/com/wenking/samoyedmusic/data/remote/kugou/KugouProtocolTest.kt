package com.wenking.samoyedmusic.data.remote.kugou

import com.wenking.samoyedmusic.core.remote.RemoteDataError
import com.wenking.samoyedmusic.core.remote.RemoteDataResult
import java.io.IOException
import java.net.SocketTimeoutException
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.runBlocking
import okhttp3.MediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody
import okio.Buffer
import okio.BufferedSource
import okio.Source
import okio.Timeout
import okio.buffer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class KugouProtocolTest {
    @Test
    fun searchRequest_containsAnonymousRoutingAndDeterministicSignature() {
        val request = fixtureFactory().create("A&B / C? #")

        assertEquals("https", request.url.scheme)
        assertEquals("gateway.kugou.com", request.url.host)
        assertEquals("/v3/search/song", request.url.encodedPath)
        assertEquals("complexsearch.kugou.com", request.header("x-router"))
        assertEquals("0", request.url.queryParameter("userid"))
        assertEquals("1", request.url.queryParameter("page"))
        assertEquals("30", request.url.queryParameter("pagesize"))
        assertEquals("AndroidFilter", request.url.queryParameter("platform"))
        assertEquals("4d2a7b3cb3838b5aacac7f210f0ca6f1", request.url.queryParameter("signature"))
    }

    @Test
    fun searchRequest_roundTripsEnglishChineseAndSpecialCharacterQueries() {
        listOf("hello world", "周杰伦 晴天", "A&B / C? #").forEach { query ->
            val request = fixtureFactory().create(query)

            assertEquals(query, request.url.queryParameter("keyword"))
        }
        assertTrue(fixtureFactory().create("周杰伦").url.encodedQuery.orEmpty().contains("%E5%91%A8"))
        assertTrue(fixtureFactory().create("A&B / C? #").url.encodedQuery.orEmpty().contains("A%26B"))
    }

    @Test
    fun signer_isIndependentOfInputMapIterationOrder() {
        val first = linkedMapOf("z" to "尾", "a" to "A&B", "m" to "middle")
        val second = linkedMapOf("m" to "middle", "z" to "尾", "a" to "A&B")

        assertEquals(KugouRequestSigner.sign(first), KugouRequestSigner.sign(second))
    }

    @Test
    fun standardSigner_usesRawValuesExactBody_andMatchesLegacyFacade() {
        val parameters = linkedMapOf("z" to "last", "a" to "raw value +&/=?")
        val body = "{\"body\":\"x+y&z\"}"

        assertEquals("2a0618bd1484556988f7a801f3a86232", standardAndroidSignature(parameters, body))
        assertEquals(standardAndroidSignature(parameters, body), KugouRequestSigner.sign(parameters, body))
        assertTrue(standardAndroidSignature(parameters, body) != standardAndroidSignature(parameters, body + " "))
    }

    @Test
    fun transport_mapsDeterministicNetworkFailure() = runBlocking {
        val client = OkHttpClient.Builder()
            .addInterceptor { throw IOException("offline") }
            .build()

        val result = KugouHttpClient(client).execute(simpleRequest())

        assertEquals(RemoteDataResult.Failure(RemoteDataError.Network), result)
    }

    @Test
    fun transport_mapsDeterministicTimeout() = runBlocking {
        val client = OkHttpClient.Builder()
            .addInterceptor { throw SocketTimeoutException("timeout") }
            .build()

        val result = KugouHttpClient(client).execute(simpleRequest())

        assertEquals(RemoteDataResult.Failure(RemoteDataError.Timeout, automaticRecoveryAllowed = true), result)
    }

    @Test
    fun transport_mapsResponseBodyReadIOExceptionToNetwork() = runBlocking {
        val bodyReadStarted = AtomicBoolean(false)
        val result = KugouHttpClient(responseClient(IOException("body read failed"), bodyReadStarted))
            .execute(simpleRequest())

        assertTrue(bodyReadStarted.get())
        assertEquals(RemoteDataResult.Failure(RemoteDataError.Network), result)
    }

    @Test
    fun transport_mapsResponseBodyReadTimeoutToTimeout() = runBlocking {
        val bodyReadStarted = AtomicBoolean(false)
        val result = KugouHttpClient(responseClient(SocketTimeoutException("body read timeout"), bodyReadStarted))
            .execute(simpleRequest())

        assertTrue(bodyReadStarted.get())
        assertEquals(RemoteDataResult.Failure(RemoteDataError.Timeout, automaticRecoveryAllowed = true), result)
    }

    private fun fixtureFactory() = KugouSearchRequestFactory(
        context = KugouAnonymousContext(mid = "123456789"),
        clockSeconds = { 1_760_000_000L },
    )

    private fun simpleRequest(): Request = Request.Builder()
        .url("https://example.com/")
        .build()

    private fun responseClient(
        bodyReadFailure: IOException,
        bodyReadStarted: AtomicBoolean,
    ): OkHttpClient = OkHttpClient.Builder()
        .addInterceptor { chain ->
            Response.Builder()
                .request(chain.request())
                .protocol(Protocol.HTTP_1_1)
                .code(200)
                .message("OK")
                .body(throwingResponseBody(bodyReadFailure, bodyReadStarted))
                .build()
        }
        .build()

    private fun throwingResponseBody(
        failure: IOException,
        readStarted: AtomicBoolean,
    ): ResponseBody = object : ResponseBody() {
        override fun contentType(): MediaType? = null

        override fun contentLength(): Long = -1L

        override fun source(): BufferedSource = object : Source {
            override fun read(sink: Buffer, byteCount: Long): Long {
                readStarted.set(true)
                throw failure
            }

            override fun timeout(): Timeout = Timeout.NONE

            override fun close() = Unit
        }.buffer()
    }
}
