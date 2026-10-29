package com.wenking.samoyedmusic.data.remote.kugou

import java.util.concurrent.TimeUnit
import java.io.IOException
import java.net.Proxy
import okhttp3.Authenticator
import okhttp3.Interceptor
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request

private const val KUGOU_LITE_SEARCH_USER_AGENT = "Android15-1070-11083-46-0-DiscoveryDRADProtocol-wifi"
private const val KUGOU_LITE_SEARCH_ROUTER = "complexsearch.kugou.com"
private const val KUGOU_LITE_SEARCH_URL = "https://gateway.kugou.com/v2/search/song"
private val DECIMAL_MID = Regex("[0-9]{15,42}")
private val TEN_DIGIT_UNIX_SECONDS = Regex("[0-9]{10}")

/**
 * Frozen first-page anonymous Lite Song Search recipe accepted by
 * R4-DUAL-SEARCH-LITE-SINGLE-CANDIDATE-DECISIVE-PROOF-R1.
 */
internal class KugouLiteSearchRequestFactory(
    private val context: KugouAnonymousContext = KugouAnonymousContext(),
    private val clockSeconds: () -> Long = { System.currentTimeMillis() / 1_000L },
) {
    private val profile = KugouRequestProfiles.ACCEPTED_LITE_SEARCH_3116_11520

    init {
        require(context.userId == "0") { "Lite Search must remain anonymous." }
        require(context.uuid == "-") { "Lite Search must not borrow a registered uuid." }
        require(context.dfid == "-") { "Lite Search must not borrow an account/device dfid." }
        require(context.mid.matches(DECIMAL_MID)) { "Lite Search requires a synthetic decimal MID." }
    }

    fun create(query: String, page: Int = 1): Request {
        require(page in 1..50) { "Production Lite Search page must stay bounded." }
        return createPage(query, page)
    }

    internal fun createDiagnosticsPage(query: String, page: Int): Request {
        require(page in 1..50) { "Diagnostic Lite Search page must stay bounded." }
        return createPage(query, page)
    }

    private fun createPage(query: String, page: Int): Request {
        require(query.isNotBlank()) { "Lite Search query must be nonblank." }

        val clientTime = clockSeconds().toString()
        require(clientTime.matches(TEN_DIGIT_UNIX_SECONDS)) {
            "Lite Search clienttime must be current UNIX seconds."
        }
        val parameters = linkedMapOf(
            "appid" to profile.appId,
            "clientver" to profile.clientVersion,
            "clienttime" to clientTime,
            "dfid" to context.dfid,
            "mid" to context.mid,
            "uuid" to context.uuid,
            "token" to "",
            "userid" to context.userId,
            "keyword" to query,
            "page" to page.toString(),
            "pagesize" to KUGOU_SEARCH_PAGE_SIZE.toString(),
            "platform" to "AndroidFilter",
            "tag" to "em",
            "iscorrection" to "1",
            "privilegefilter" to "0",
            "area_code" to "1",
            "topicfull" to "1",
        )
        parameters["signature"] = profile.sign(parameters)

        val url = KUGOU_LITE_SEARCH_URL
            .toHttpUrl()
            .newBuilder()
            .apply {
                parameters.forEach { (key, value) -> addQueryParameter(key, value) }
            }
            .build()

        return Request.Builder()
            .url(url)
            .get()
            .header("x-router", KUGOU_LITE_SEARCH_ROUTER)
            .header("User-Agent", KUGOU_LITE_SEARCH_USER_AGENT)
            .header("dfid", context.dfid)
            .header("clienttime", clientTime)
            .header("mid", context.mid)
            .build()
    }
}

/**
 * Keep the accepted no-redirect/no-retry transport policy local to Lite Search
 * instead of changing Standard transport behavior.
 */
internal fun newKugouLiteSearchHttpClient(): OkHttpClient = OkHttpClient.Builder()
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
        val exchange = LiteSearchExchange()
        val response = chain.proceed(request.newBuilder().tag(LiteSearchExchange::class.java, exchange).build())
        // Restore the first response's status before the HTTP adapter classifies it.
        // OkHttp's CacheInterceptor has already stripped networkResponse for metadata;
        // restore that nested status too so the internal retry sentinel cannot escape.
        val originalCode = exchange.statusCode ?: response.code
        val networkResponse = response.networkResponse?.newBuilder()?.code(originalCode)?.build()
        response.newBuilder()
            .request(request)
            .code(originalCode)
            .networkResponse(networkResponse)
            .build()
    }
    .addNetworkInterceptor(LiteSearchSingleExchangeInterceptor)
    .build()

private class LiteSearchExchange {
    var started = false
    var statusCode: Int? = null
}

/**
 * OkHttp 5.4.0 retries 503/Retry-After:0 independently of connection recovery,
 * and may follow 421 on a coalesced HTTP/2 connection. Hide only these decisions
 * (and the direct-connection 407 challenge) from its internal follow-up loop.
 * No wire bytes, headers, body, or caller-visible status are changed.
 */
private object LiteSearchSingleExchangeInterceptor : Interceptor {
    override fun intercept(chain: Interceptor.Chain): okhttp3.Response {
        val exchange = requireNotNull(chain.request().tag(LiteSearchExchange::class.java))
        if (exchange.started) throw IOException("Lite Search permits one HTTP exchange")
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
