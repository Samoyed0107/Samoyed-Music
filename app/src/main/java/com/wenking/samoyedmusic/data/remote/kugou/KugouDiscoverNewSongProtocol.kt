package com.wenking.samoyedmusic.data.remote.kugou

import com.google.gson.Gson
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody

internal const val KUGOU_DISCOVER_NEW_SONG_PAGE_SIZE = 30
private const val KUGOU_DISCOVER_NEW_SONG_URL = "https://gateway.kugou.com/musicadservice/container/v1/newsong_publish"
private const val KUGOU_DISCOVER_NEW_SONG_RANK_ID = 21608

internal data class KugouDiscoverNewSongRequestBody(
    val rank_id: Int = KUGOU_DISCOVER_NEW_SONG_RANK_ID,
    val userid: Long,
    val page: Int,
    val pagesize: Int,
    val tags: List<String> = emptyList(),
)

internal class KugouDiscoverNewSongRequestFactory(
    private val context: KugouAnonymousContext = KugouAnonymousContext(),
    private val clockSeconds: () -> Long = { System.currentTimeMillis() / 1_000L },
    private val gson: Gson = Gson(),
) {
    fun create(
        page: Int = 1,
        pageSize: Int = KUGOU_DISCOVER_NEW_SONG_PAGE_SIZE,
    ): Request {
        require(page > 0) { "Discover New Song page must be positive." }
        require(pageSize in 1..100) { "Discover New Song pagesize must stay bounded." }

        val clientTime = clockSeconds().toString()
        val providerUserId = context.userId.toLongOrNull()?.takeIf { it >= 0L } ?: 0L
        val body = gson.toJson(
            KugouDiscoverNewSongRequestBody(
                userid = providerUserId,
                page = page,
                pagesize = pageSize,
            ),
        )
        val parameters = commonDiscoverParameters(context, clientTime)
        parameters["signature"] = KugouRequestSigner.sign(parameters, body)
        val url = KUGOU_DISCOVER_NEW_SONG_URL.toHttpUrl().newBuilder().apply {
            parameters.forEach { (name, value) -> addQueryParameter(name, value) }
        }.build()

        return Request.Builder()
            .url(url)
            .post(body.toRequestBody("application/json; charset=utf-8".toMediaType()))
            .kugouAndroidHeaders(context = context, clientTime = clientTime)
            .build()
    }
}
