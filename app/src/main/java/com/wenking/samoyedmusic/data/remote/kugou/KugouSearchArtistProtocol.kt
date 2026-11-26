package com.wenking.samoyedmusic.data.remote.kugou

import java.math.BigInteger
import java.util.UUID
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.Request

internal const val KUGOU_SEARCH_ARTIST_PAGE_SIZE = 30

/** Anonymous author search uses the same wire contract for both backend profiles. */
internal class KugouSearchArtistRequestFactory(
    private val profile: KugouRequestProfile,
    mid: String = BigInteger(1, md5Bytes(md5Hex(UUID.randomUUID().toString()))).toString(10),
    private val clockSeconds: () -> Long = { System.currentTimeMillis() / 1_000L },
) {
    private val context = KugouAnonymousContext(mid = mid)

    fun create(query: String, page: Int = 1, pageSize: Int = KUGOU_SEARCH_ARTIST_PAGE_SIZE): Request {
        require(query.isNotBlank())
        require(page >= 1)
        require(pageSize in 1..100)
        val clientTime = clockSeconds().toString()
        val parameters = linkedMapOf(
            "albumhide" to "0",
            "appid" to profile.appId,
            "clienttime" to clientTime,
            "clientver" to profile.clientVersion,
            "dfid" to "-",
            "iscorrection" to "1",
            "keyword" to query,
            "mid" to context.mid,
            "nocollect" to "0",
            "page" to page.toString(),
            "pagesize" to pageSize.toString(),
            "platform" to "AndroidFilter",
            "uuid" to "-",
        )
        parameters["signature"] = profile.sign(parameters)
        return Request.Builder()
            .url("https://gateway.kugou.com/v1/search/author".toHttpUrl().newBuilder().apply {
                parameters.forEach { (key, value) -> addQueryParameter(key, value) }
            }.build())
            .get()
            .kugouAndroidHeaders("complexsearch.kugou.com", context, clientTime)
            .build()
    }
}
