package com.wenking.samoyedmusic.data.remote.kugou

import com.wenking.samoyedmusic.core.remote.isTransientRemoteTransportFailure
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
import okhttp3.ConnectionSpec
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response

internal const val KUGOU_SEARCH_PAGE_SIZE = 30
internal val KUGOU_APP_ID: String = KugouRequestProfiles.STANDARD_MAIN_1005_20489.appId
internal val KUGOU_CLIENT_VERSION: String = KugouRequestProfiles.STANDARD_MAIN_1005_20489.clientVersion
internal val KUGOU_SOURCE_CLIENT_VERSION: String = KugouRequestProfiles.STANDARD_SOURCE_1005_11430.clientVersion

private const val KUGOU_USER_AGENT = "Android15-1070-11083-46-0-DiscoveryDRADProtocol-wifi"
private const val KUGOU_KG_RF = "B9EDA08A64250DEFFBCADDEE00F8F25F"
internal data class KugouAnonymousContext(
    val mid: String = createAnonymousMid(),
    val uuid: String = "-",
    val dfid: String = "-",
    val userId: String = "0",
) {
    init {
        require(mid.isNotBlank()) { "Anonymous Kugou mid must be nonblank." }
    }
}

internal object KugouRequestSigner {
    fun sign(parameters: Map<String, String>, body: String = ""): String {
        return KugouRequestProfiles.STANDARD_MAIN_1005_20489.sign(parameters, body)
    }
}

internal fun standardAndroidSignature(params: Map<String, String>, body: String = ""): String =
    KugouRequestProfiles.STANDARD_MAIN_1005_20489.sign(params, body)

internal class KugouSearchRequestFactory(
    private val context: KugouAnonymousContext = KugouAnonymousContext(),
    private val clockSeconds: () -> Long = { System.currentTimeMillis() / 1_000L },
) {
    fun create(
        query: String,
        pageSize: Int = KUGOU_SEARCH_PAGE_SIZE,
        page: Int = 1,
    ): Request {
        require(query.isNotBlank()) { "Search query must be nonblank." }
        require(pageSize in 1..100) { "Search page size must stay bounded." }
        require(page in 1..50) { "Search page must stay bounded." }

        val clientTime = clockSeconds().toString()
        val parameters = linkedMapOf(
            "albumhide" to "0",
            "appid" to KUGOU_APP_ID,
            "clienttime" to clientTime,
            "clientver" to KUGOU_CLIENT_VERSION,
            "dfid" to context.dfid,
            "iscorrection" to "1",
            "keyword" to query,
            "mid" to context.mid,
            "nocollect" to "0",
            "page" to page.toString(),
            "pagesize" to pageSize.toString(),
            "platform" to "AndroidFilter",
            "userid" to context.userId,
            "uuid" to context.uuid,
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
            .kugouAndroidHeaders(
                router = "complexsearch.kugou.com",
                context = context,
                clientTime = clientTime,
            )
            .build()
    }
}

internal fun Request.Builder.kugouAndroidHeaders(
    router: String? = null,
    context: KugouAnonymousContext,
    clientTime: String,
): Request.Builder = apply {
    if (router != null) header("x-router", router)
    header("User-Agent", KUGOU_USER_AGENT)
    header("dfid", context.dfid)
    header("clienttime", clientTime)
    header("mid", context.mid)
    header("kg-rc", "1")
    header("kg-thash", "5d816a0")
    header("kg-rec", "1")
    header("kg-rf", KUGOU_KG_RF)
}

internal data class KugouHttpResponse(
    val statusCode: Int,
    val body: String,
    val providerVerificationRequired: Boolean = false,
)

internal class KugouHttpClient(
    private val callFactory: Call.Factory = defaultClient(),
) {
    suspend fun execute(
        request: Request,
        onNetworkStarted: () -> Unit = {},
    ): RemoteDataResult<KugouHttpResponse> =
        suspendCancellableCoroutine { continuation ->
            val call = callFactory.newCall(request)
            val callStartedNanos = System.nanoTime()
            val completionClaimed = AtomicBoolean(false)
            continuation.invokeOnCancellation {
                completionClaimed.set(true)
                call.cancel()
            }

            fun complete(result: RemoteDataResult<KugouHttpResponse>) {
                if (!completionClaimed.compareAndSet(false, true)) return
                continuation.resume(result) { _, _, _ -> }
            }

            onNetworkStarted()
            call.enqueue(
                object : Callback {
                    override fun onFailure(call: Call, e: IOException) {
                        complete(RemoteDataResult.Failure(e.toRemoteDataError(),
                            automaticRecoveryAllowed = e.isTransientRemoteTransportFailure(call.timeout().timeoutNanos(), System.nanoTime() - callStartedNanos)))
                    }

                    override fun onResponse(call: Call, response: Response) {
                        val result = try {
                            response.use {
                                if (!continuation.isActive) return
                                RemoteDataResult.Success(
                                    KugouHttpResponse(
                                        statusCode = response.code,
                                        body = response.body.string(),
                                        providerVerificationRequired = response.header("ssa-code") != null,
                                    ),
                                )
                            }
                        } catch (e: IOException) {
                            RemoteDataResult.Failure(e.toRemoteDataError(),
                            automaticRecoveryAllowed = e.isTransientRemoteTransportFailure(call.timeout().timeoutNanos(), System.nanoTime() - callStartedNanos))
                        }
                        complete(result)
                    }
                },
            )
        }

    companion object {
        private fun defaultClient(): OkHttpClient = OkHttpClient.Builder()
            .followSslRedirects(false)
            .connectionSpecs(listOf(ConnectionSpec.MODERN_TLS, ConnectionSpec.COMPATIBLE_TLS))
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

internal fun md5Bytes(value: String): ByteArray = MessageDigest.getInstance("MD5")
    .digest(value.toByteArray(StandardCharsets.UTF_8))

internal fun md5Hex(value: String): String = md5Bytes(value)
    .joinToString(separator = "") { byte -> "%02x".format(byte.toInt() and 0xff) }

internal fun createAnonymousMid(): String = BigInteger(1, md5Bytes(UUID.randomUUID().toString())).toString(10)
