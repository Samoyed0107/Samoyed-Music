package com.wenking.samoyedmusic.data.remote.kugou

import java.io.IOException
import java.math.BigInteger
import java.net.Proxy
import java.util.UUID
import java.util.concurrent.TimeUnit
import okhttp3.Authenticator
import okhttp3.Interceptor
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request

internal object KugouLiteAlbumSearchProfile {
    const val APP_ID = "3116"
    const val CLIENT_VERSION = "201"
    const val PAGE = "1"
    const val PAGE_SIZE = "20"
    const val ENDPOINT = "https://gateway.kugou.com/v1/search/album"
    const val ROUTER = "complexsearch.kugou.com"
    const val USER_AGENT = "Android15-1070-11083-46-0-DiscoveryDRADProtocol-wifi"
}

private val LITE_ALBUM_DECIMAL_MID = Regex("[0-9]+")
private val LITE_ALBUM_UNIX_SECONDS = Regex("[0-9]{10}")

internal fun kugouLiteAlbumSearchMidFromGuid(guid: String): String {
    require(guid.isNotBlank()) { "Lite Album Search GUID seed must be nonblank." }
    val sourceGuid = md5Hex(guid)
    return BigInteger(1, md5Bytes(sourceGuid)).toString(10)
}

private fun createKugouLiteAlbumSearchMid(): String =
    kugouLiteAlbumSearchMidFromGuid(UUID.randomUUID().toString())

/**
 * Frozen anonymous first-page Lite Album Search contract accepted by
 * R4-DUAL-SEARCH234-LITE-THREE-ENDPOINT-BOUNDED-PROOF-R1.
 *
 * The signing seam is intentionally injectable so tests can prove that the exact
 * values signed are the exact values serialized onto the wire.
 */
internal class KugouLiteAlbumSearchRequestFactory(
    private val context: KugouAnonymousContext =
        KugouAnonymousContext(mid = createKugouLiteAlbumSearchMid()),
    private val clockSeconds: () -> Long = { System.currentTimeMillis() / 1_000L },
    private val signParameters: (Map<String, String>) -> String = { parameters ->
        KugouSigningProfile.LITE_ANDROID.sign(parameters)
    },
) {
    init {
        require(context.userId == "0") { "Lite Album Search must remain anonymous." }
        require(context.uuid == "-") { "Lite Album Search must not borrow a registered uuid." }
        require(context.dfid == "-") { "Lite Album Search must not borrow an account/device dfid." }
        require(context.mid.matches(LITE_ALBUM_DECIMAL_MID)) {
            "Lite Album Search requires a synthetic decimal MID."
        }
    }

    fun create(query: String, page: Int = 1): Request {
        require(query.isNotBlank()) { "Lite Album Search query must be nonblank." }
        require(page in 1..50) { "Lite Album Search page must stay bounded." }
        val clientTime = clockSeconds().toString()
        require(clientTime.matches(LITE_ALBUM_UNIX_SECONDS)) {
            "Lite Album Search clienttime must be current UNIX seconds."
        }

        // Preserve the source/frozen request-key order. Signature generation itself
        // sorts keys, but transmitted order is kept deterministic for parity checks.
        val parameters = linkedMapOf(
            "dfid" to context.dfid,
            "mid" to context.mid,
            "uuid" to context.uuid,
            "appid" to KugouLiteAlbumSearchProfile.APP_ID,
            "clientver" to KugouLiteAlbumSearchProfile.CLIENT_VERSION,
            "clienttime" to clientTime,
            "keyword" to query,
            "page" to page.toString(),
            "pagesize" to KugouLiteAlbumSearchProfile.PAGE_SIZE,
            "platform" to "AndroidFilter",
            "iscorrection" to "1",
            "category" to "1",
            "sorttype" to "0",
            "searchsong" to "0",
        )
        parameters["signature"] = signParameters(parameters.toMap())

        val url = KugouLiteAlbumSearchProfile.ENDPOINT
            .toHttpUrl()
            .newBuilder()
            .apply { parameters.forEach { (key, value) -> addQueryParameter(key, value) } }
            .build()

        return Request.Builder()
            .url(url)
            .get()
            .header("x-router", KugouLiteAlbumSearchProfile.ROUTER)
            .header("User-Agent", KugouLiteAlbumSearchProfile.USER_AGENT)
            .header("clienttime", clientTime)
            .header("dfid", context.dfid)
            .header("kg-rc", "1")
            .header("kg-rec", "1")
            .header("kg-rf", "B9EDA08A64250DEFFBCADDEE00F8F25F")
            .header("kg-thash", "5d816a0")
            .header("mid", context.mid)
            .build()
    }
}

/**
 * Category-local transport policy matching the accepted one-dispatch/no-follow-up
 * proof boundary without changing shared Standard transport behavior.
 */
internal fun newKugouLiteAlbumSearchHttpClient(): OkHttpClient = OkHttpClient.Builder()
    .connectTimeout(10, TimeUnit.SECONDS)
    .readTimeout(10, TimeUnit.SECONDS)
    .writeTimeout(10, TimeUnit.SECONDS)
    .callTimeout(10, TimeUnit.SECONDS)
    .followRedirects(false)
    .followSslRedirects(false)
    .retryOnConnectionFailure(false)
    .proxy(Proxy.NO_PROXY)
    .authenticator(Authenticator.NONE)
    .proxyAuthenticator(Authenticator.NONE)
    .addInterceptor { chain ->
        val request = chain.request()
        val exchange = LiteAlbumSearchExchange()
        val response = chain.proceed(
            request.newBuilder().tag(LiteAlbumSearchExchange::class.java, exchange).build(),
        )
        // Restore the first genuine wire status in both the outer response and
        // OkHttp's already-stripped networkResponse metadata.
        val originalCode = exchange.statusCode ?: response.code
        val networkResponse = response.networkResponse?.newBuilder()?.code(originalCode)?.build()
        response.newBuilder()
            .request(request)
            .code(originalCode)
            .networkResponse(networkResponse)
            .build()
    }
    .addNetworkInterceptor(LiteAlbumSearchSingleExchangeInterceptor)
    .build()

private class LiteAlbumSearchExchange {
    var started = false
    var statusCode: Int? = null
}

/**
 * OkHttp 5 may internally follow up selected 503/421/407 responses even with
 * redirect and connection retries disabled. Mask only those internal decisions
 * while preserving the first caller-visible status.
 */
private object LiteAlbumSearchSingleExchangeInterceptor : Interceptor {
    override fun intercept(chain: Interceptor.Chain): okhttp3.Response {
        val exchange = requireNotNull(chain.request().tag(LiteAlbumSearchExchange::class.java))
        if (exchange.started) throw IOException("Lite Album Search permits one HTTP exchange")
        exchange.started = true
        val response = chain.proceed(chain.request())
        exchange.statusCode = response.code
        return if (response.code == 503 || response.code == 421 || response.code == 407) {
            response.newBuilder().code(599).build()
        } else {
            response
        }
    }
}
