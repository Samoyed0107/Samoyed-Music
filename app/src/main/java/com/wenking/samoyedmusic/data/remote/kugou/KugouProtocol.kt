package com.wenking.samoyedmusic.data.remote.kugou

import com.wenking.samoyedmusic.core.remote.RemoteDataError
import com.wenking.samoyedmusic.core.remote.RemoteDataResult
import java.io.IOException
import java.io.InterruptedIOException
import java.math.BigInteger
import java.net.SocketTimeoutException
import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import java.util.UUID
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.suspendCancellableCoroutine
import okhttp3.Call
import okhttp3.Callback
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response

internal const val KUGOU_SEARCH_PAGE_SIZE = 30

internal object KugouRequestSigner {
    private const val ANDROID_SIGNATURE_SALT = "OIlwieks28dk2k092lksi2UIkp"

    fun sign(parameters: Map<String, String>): String {
        require("signature" !in parameters) { "Signature input must not already contain signature." }
        val canonical = parameters.entries
            .sortedBy(Map.Entry<String, String>::key)
            .joinToString(separator = "") { (key, value) -> "$key=$value" }
        return md5Hex("$ANDROID_SIGNATURE_SALT$canonical$ANDROID_SIGNATURE_SALT")
    }
}

internal class KugouSearchRequestFactory(
    private val mid: String = createAnonymousMid(),
    private val clockSeconds: () -> Long = { System.currentTimeMillis() / 1_000L },
) {
    fun create(query: String, pageSize: Int = KUGOU_SEARCH_PAGE_SIZE): Request {
        require(query.isNotBlank()) { "Search query must be nonblank." }
        require(pageSize in 1..100) { "Search page size must stay bounded." }

        val clientTime = clockSeconds().toString()
        val parameters = linkedMapOf(
            "albumhide" to "0",
            "appid" to "1005",
            "clienttime" to clientTime,
            "clientver" to "20489",
            "dfid" to "-",
            "iscorrection" to "1",
            "keyword" to query,
            "mid" to mid,
            "nocollect" to "0",
            "page" to "1",
            "pagesize" to pageSize.toString(),
            "platform" to "AndroidFilter",
            "userid" to "0",
            "uuid" to "-",
        )
        parameters["signature"] = KugouRequestSigner.sign(parameters)

        val url = "https://gateway.kugou.com/v3/search/song"
            .toHttpUrl()
            .newBuilder()
            .apply {
                parameters.forEach { (key, value) -> addQueryParameter(key, value) }
            }
            .build()

        return Request.Builder()
            .url(url)
            .get()
            .header("x-router", "complexsearch.kugou.com")
            .header("User-Agent", "Android15-1070-11083-46-0-DiscoveryDRADProtocol-wifi")
            .header("dfid", "-")
            .header("clienttime", clientTime)
            .header("mid", mid)
            .header("kg-rc", "1")
            .header("kg-thash", "5d816a0")
            .header("kg-rec", "1")
            .header("kg-rf", "B9EDA08A64250DEFFBCADDEE00F8F25F")
            .build()
    }
}

internal data class KugouHttpResponse(
    val statusCode: Int,
    val body: String,
)

internal class KugouHttpClient(
    private val client: OkHttpClient = defaultClient(),
) {
    suspend fun execute(request: Request): RemoteDataResult<KugouHttpResponse> =
        suspendCancellableCoroutine { continuation ->
            val call = client.newCall(request)
            val completionClaimed = AtomicBoolean(false)
            continuation.invokeOnCancellation {
                completionClaimed.set(true)
                call.cancel()
            }

            fun complete(result: RemoteDataResult<KugouHttpResponse>) {
                if (!completionClaimed.compareAndSet(false, true)) return
                continuation.resume(result) { _, _, _ -> }
            }

            call.enqueue(
                object : Callback {
                    override fun onFailure(call: Call, e: IOException) {
                        complete(RemoteDataResult.Failure(e.toRemoteDataError()))
                    }

                    override fun onResponse(call: Call, response: Response) {
                        val result = try {
                            response.use {
                                if (!continuation.isActive) return
                                RemoteDataResult.Success(
                                    KugouHttpResponse(
                                        statusCode = response.code,
                                        body = response.body.string(),
                                    ),
                                )
                            }
                        } catch (e: IOException) {
                            RemoteDataResult.Failure(e.toRemoteDataError())
                        }
                        complete(result)
                    }
                },
            )
        }

    companion object {
        private fun defaultClient(): OkHttpClient = OkHttpClient.Builder()
            .connectTimeout(10, TimeUnit.SECONDS)
            .readTimeout(15, TimeUnit.SECONDS)
            .callTimeout(20, TimeUnit.SECONDS)
            .build()
    }
}

private fun IOException.toRemoteDataError(): RemoteDataError = when {
    this is SocketTimeoutException -> RemoteDataError.Timeout
    this is InterruptedIOException && message?.contains("timeout", ignoreCase = true) == true -> RemoteDataError.Timeout
    else -> RemoteDataError.Network
}

private fun md5Bytes(value: String): ByteArray = MessageDigest.getInstance("MD5")
    .digest(value.toByteArray(StandardCharsets.UTF_8))

private fun md5Hex(value: String): String = md5Bytes(value)
    .joinToString(separator = "") { byte -> "%02x".format(byte.toInt() and 0xff) }

private fun createAnonymousMid(): String = BigInteger(1, md5Bytes(UUID.randomUUID().toString())).toString(10)
