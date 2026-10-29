package com.wenking.samoyedmusic.data.remote.kugou

import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.Request

internal const val KUGOU_SEARCH_PLAYLIST_PAGE_SIZE = 30

internal class KugouSearchPlaylistRequestFactory(
    private val context: KugouAnonymousContext = KugouAnonymousContext(),
    private val clockSeconds: () -> Long = { System.currentTimeMillis() / 1_000L },
) {
    fun create(
        query: String,
        page: Int = 1,
        pageSize: Int = KUGOU_SEARCH_PLAYLIST_PAGE_SIZE,
    ): Request {
        require(query.isNotBlank()) { "Playlist search query must be nonblank." }
        require(page in 1..50) { "Playlist search page must stay bounded." }
        require(pageSize in 1..100) { "Playlist search pagesize must stay bounded." }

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

        val url = "https://gateway.kugou.com/v1/search/special"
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
