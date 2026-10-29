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

/** R4 SEARCH2: isolated MakcRe ba3645f Lite /v1/search/mv first-page contract. */
internal object KugouLiteVideoSearchProfile {
    const val APP_ID = "3116"
    const val CLIENT_VERSION = "11440"
    const val PAGE_SIZE = 30
    const val URL = "https://gateway.kugou.com/v1/search/mv"
    const val ROUTER = "complexsearch.kugou.com"
    const val USER_AGENT = "Android15-1070-11083-46-0-DiscoveryDRADProtocol-wifi"

    fun sign(parameters: Map<String, String>): String =
        KugouSigningProfile.LITE_ANDROID.sign(parameters)
}

/** Frozen MakcRe initialization: MD5(GUID) then unsigned-decimal MD5(first hex). */
internal fun kugouLiteVideoSearchMidFromGuid(guid: String): String {
    require(guid.isNotBlank()) { "Lite Video Search GUID must be nonblank" }
    return BigInteger(1, md5Bytes(md5Hex(guid))).toString(10)
}

internal class KugouLiteVideoSearchRequestFactory(
    context: KugouAnonymousContext? = null,
    guidSource: () -> String = { UUID.randomUUID().toString() },
    private val clockSeconds: () -> Long = { System.currentTimeMillis() / 1_000L },
) {
    // Null selects the real production default path; test GUID injection does not inject a MID.
    private val context: KugouAnonymousContext =
        context ?: KugouAnonymousContext(mid = kugouLiteVideoSearchMidFromGuid(guidSource()))

    init {
        require(this.context.userId == "0" && this.context.uuid == "-" && this.context.dfid == "-") {
            "Lite Video Search must not borrow login or registered-device context"
        }
        require(this.context.mid.matches(Regex("[0-9]{15,42}"))) {
            "Lite Video Search requires a synthetic decimal MID"
        }
    }

    fun create(query: String, page: Int = 1): Request {
        require(query.isNotBlank()) { "Lite Video Search keyword is required" }
        require(page in 1..50) { "Lite Video Search page must stay bounded" }
        val clientTime = clockSeconds().toString()
        require(clientTime.matches(Regex("[0-9]{10}"))) { "Invalid UNIX seconds" }
        // Frozen request's exact authority key set: no token, userid, topicfull or Song clientver.
        val params = linkedMapOf(
            "dfid" to context.dfid,
            "mid" to context.mid,
            "uuid" to context.uuid,
            "appid" to KugouLiteVideoSearchProfile.APP_ID,
            "clientver" to KugouLiteVideoSearchProfile.CLIENT_VERSION,
            "clienttime" to clientTime,
            "albumhide" to "0",
            "iscorrection" to "1",
            "keyword" to query,
            "nocollect" to "0",
            "page" to page.toString(),
            "pagesize" to KugouLiteVideoSearchProfile.PAGE_SIZE.toString(),
            "platform" to "AndroidFilter",
        )
        params["signature"] = KugouLiteVideoSearchProfile.sign(params)
        val url = KugouLiteVideoSearchProfile.URL.toHttpUrl().newBuilder()
            .apply { params.forEach { (key, value) -> addQueryParameter(key, value) } }
            .build()
        return Request.Builder().url(url).get()
            .header("x-router", KugouLiteVideoSearchProfile.ROUTER)
            .header("User-Agent", KugouLiteVideoSearchProfile.USER_AGENT)
            .header("clienttime", clientTime)
            .header("dfid", context.dfid)
            .header("mid", context.mid)
            .header("kg-rc", "1")
            .header("kg-rec", "1")
            .header("kg-thash", "5d816a0")
            .header("kg-rf", "B9EDA08A64250DEFFBCADDEE00F8F25F")
            .build()
    }
}

/** Opt-in isolated transport; not wired into the shared Search registry in SEARCH2. */
internal fun newKugouLiteVideoSearchHttpClient(): KugouHttpClient = KugouHttpClient(
    OkHttpClient.Builder()
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(10, TimeUnit.SECONDS)
        .callTimeout(10, TimeUnit.SECONDS)
        .followRedirects(false)
        .followSslRedirects(false)
        .retryOnConnectionFailure(false)
        .proxy(Proxy.NO_PROXY)
        .authenticator(Authenticator.NONE)
        .proxyAuthenticator(Authenticator.NONE)
        .addInterceptor { chain ->
            val original = chain.request()
            val exchange = LiteVideoSingleExchange()
            val response = chain.proceed(original.newBuilder().tag(LiteVideoSingleExchange::class.java, exchange).build())
            // OkHttp caches a stripped networkResponse before the outer interceptor resumes.
            // Restore both public status fields without touching the first body or metadata.
            val originalCode = exchange.statusCode ?: response.code
            val networkResponse = response.networkResponse?.newBuilder()?.code(originalCode)?.build()
            response.newBuilder()
                .request(original)
                .code(originalCode)
                .networkResponse(networkResponse)
                .build()
        }
        .addNetworkInterceptor(LiteVideoSingleExchangeInterceptor)
        .build(),
)

private class LiteVideoSingleExchange {
    var started = false
    var statusCode: Int? = null
}

/** OkHttp may follow 421 and 503/Retry-After:0 even with retryOnConnectionFailure=false. */
private object LiteVideoSingleExchangeInterceptor : Interceptor {
    override fun intercept(chain: Interceptor.Chain): okhttp3.Response {
        val exchange = requireNotNull(chain.request().tag(LiteVideoSingleExchange::class.java))
        if (exchange.started) throw IOException("Lite Video Search permits only one exchange")
        exchange.started = true
        val response = chain.proceed(chain.request())
        exchange.statusCode = response.code
        // Suppress internal follow-ups, then restore the original status for callers.
        return if (response.code in setOf(407, 421, 503)) {
            response.newBuilder().code(599).build()
        } else {
            response
        }
    }
}
