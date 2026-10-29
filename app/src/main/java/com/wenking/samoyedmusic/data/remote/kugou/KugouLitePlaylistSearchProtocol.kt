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

/** Frozen MakcRe MID initialization: MD5(GUID), then unsigned-decimal MD5(first hex). */
internal fun kugouLitePlaylistSearchMidFromGuid(guid: String): String {
    require(guid.isNotBlank()) { "Lite Playlist Search GUID must be nonblank" }
    return BigInteger(1, md5Bytes(md5Hex(guid))).toString(10)
}

internal class KugouLitePlaylistSearchRequestFactory(
    context: KugouAnonymousContext? = null,
    guidSource: () -> String = { UUID.randomUUID().toString() },
    private val clockSeconds: () -> Long = { System.currentTimeMillis() / 1_000L },
) {
    private val context: KugouAnonymousContext =
        context ?: KugouAnonymousContext(mid = kugouLitePlaylistSearchMidFromGuid(guidSource()))
    init {
        require(this.context.userId == "0" && this.context.uuid == "-" && this.context.dfid == "-")
        require(this.context.mid.matches(Regex("[0-9]{15,42}")))
    }

    fun create(query: String, page: Int = 1): Request {
        require(query.isNotBlank())
        require(page in 1..50)
        val now = clockSeconds().toString()
        require(now.matches(Regex("[0-9]{10}")))
        val params = linkedMapOf(
            "dfid" to context.dfid,
            "mid" to context.mid,
            "uuid" to context.uuid,
            "appid" to "3116",
            "clientver" to "11440",
            "clienttime" to now,
            "albumhide" to "0",
            "iscorrection" to "1",
            "keyword" to query,
            "nocollect" to "0",
            "page" to page.toString(),
            "pagesize" to "30",
            "platform" to "AndroidFilter",
        )
        params["signature"] = KugouSigningProfile.LITE_ANDROID.sign(params)
        val url = "https://gateway.kugou.com/v1/search/special".toHttpUrl().newBuilder()
            .apply { params.forEach { (name, value) -> addQueryParameter(name, value) } }.build()
        return Request.Builder().url(url).get()
            .header("x-router", "complexsearch.kugou.com")
            .header("User-Agent", "Android15-1070-11083-46-0-DiscoveryDRADProtocol-wifi")
            .header("clienttime", now)
            .header("dfid", context.dfid)
            .header("mid", context.mid)
            .header("kg-rc", "1")
            .header("kg-rec", "1")
            .header("kg-rf", "B9EDA08A64250DEFFBCADDEE00F8F25F")
            .header("kg-thash", "5d816a0")
            .build()
    }
}

/** Isolated network policy; no redirect, connection retry, proxy auth, or automatic 503 follow-up. */
internal fun newKugouLitePlaylistSearchHttpClient(): OkHttpClient = OkHttpClient.Builder()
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
        val exchange = PlaylistSingleExchange()
        val request = chain.request()
        val response = chain.proceed(request.newBuilder().tag(PlaylistSingleExchange::class.java, exchange).build())
        // Rebuild the already-stripped nested response as well as the outer status.
        // Keep the genuine first body, request and all other response metadata.
        val originalCode = exchange.code ?: response.code
        val networkResponse = response.networkResponse?.newBuilder()?.code(originalCode)?.build()
        response.newBuilder()
            .request(request)
            .code(originalCode)
            .networkResponse(networkResponse)
            .build()
    }
    .addNetworkInterceptor(PlaylistSingleExchangeInterceptor)
    .build()

private class PlaylistSingleExchange {
    var started: Boolean = false
    var code: Int? = null
}

private object PlaylistSingleExchangeInterceptor : Interceptor {
    override fun intercept(chain: Interceptor.Chain): okhttp3.Response {
        val exchange = requireNotNull(chain.request().tag(PlaylistSingleExchange::class.java))
        if (exchange.started) throw IOException("Lite Playlist Search permits one HTTP exchange")
        exchange.started = true
        val response = chain.proceed(chain.request())
        exchange.code = response.code
        return if (response.code in listOf(503, 421, 407))
            response.newBuilder().code(599).build()
        else response
    }
}
