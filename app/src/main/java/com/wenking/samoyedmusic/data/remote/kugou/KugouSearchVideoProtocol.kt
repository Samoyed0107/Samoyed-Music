package com.wenking.samoyedmusic.data.remote.kugou

import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.Request

internal const val KUGOU_SEARCH_VIDEO_PAGE_SIZE = 30

internal class KugouSearchVideoRequestFactory(
    private val context: KugouAnonymousContext = KugouAnonymousContext(),
    private val clockSeconds: () -> Long = { System.currentTimeMillis() / 1_000L },
) {
    fun create(
        query: String,
        page: Int = 1,
        pageSize: Int = KUGOU_SEARCH_VIDEO_PAGE_SIZE,
    ): Request {
        require(query.isNotBlank()) { "Video search query must be nonblank." }
        require(page in 1..50) { "Video search page must stay bounded." }
        require(pageSize in 1..100) { "Video search pagesize must stay bounded." }

        val clientTime = clockSeconds().toString()
        val parameters = linkedMapOf(
            "appid" to KUGOU_APP_ID,
            "clienttime" to clientTime,
            "clientver" to KUGOU_CLIENT_VERSION,
            "dfid" to context.dfid,
            "iscorrection" to "1",
            "keyword" to query,
            "mid" to context.mid,
            "page" to page.toString(),
            "pagesize" to pageSize.toString(),
            "platform" to "AndroidFilter",
            "userid" to context.userId,
            "uuid" to context.uuid,
        )
        parameters["signature"] = KugouRequestSigner.sign(parameters)
        val url = "https://gateway.kugou.com/v1/search/mv"
            .toHttpUrl()
            .newBuilder()
            .apply { parameters.forEach { (key, value) -> addQueryParameter(key, value) } }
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
