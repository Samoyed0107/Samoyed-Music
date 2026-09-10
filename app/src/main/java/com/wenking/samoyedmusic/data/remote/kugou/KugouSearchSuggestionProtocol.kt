package com.wenking.samoyedmusic.data.remote.kugou

import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.Request

internal const val KUGOU_SEARCH_SUGGESTION_TIP_COUNT = 10

internal class KugouSearchSuggestionRequestFactory(
    private val context: KugouAnonymousContext = KugouAnonymousContext(),
    private val clockSeconds: () -> Long = { System.currentTimeMillis() / 1_000L },
) {
    fun create(query: String): Request {
        require(query.isNotBlank()) { "Search suggestion query must be nonblank." }

        val clientTime = clockSeconds().toString()
        val parameters = linkedMapOf(
            "AlbumTipCount" to KUGOU_SEARCH_SUGGESTION_TIP_COUNT.toString(),
            "CorrectTipCount" to KUGOU_SEARCH_SUGGESTION_TIP_COUNT.toString(),
            "MVTipCount" to KUGOU_SEARCH_SUGGESTION_TIP_COUNT.toString(),
            "MusicTipCount" to KUGOU_SEARCH_SUGGESTION_TIP_COUNT.toString(),
            "appid" to KUGOU_APP_ID,
            "clienttime" to clientTime,
            "clientver" to KUGOU_CLIENT_VERSION,
            "dfid" to context.dfid,
            "keyword" to query,
            "mid" to context.mid,
            "radiotip" to "1",
            "uuid" to context.uuid,
        )
        parameters["signature"] = KugouRequestSigner.sign(parameters)

        val url = "https://gateway.kugou.com/v2/getSearchTip"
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
                router = "searchtip.kugou.com",
                context = context,
                clientTime = clientTime,
            )
            .build()
    }
}
