package com.wenking.samoyedmusic.data.remote.kugou

import com.google.gson.Gson
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody

internal const val KUGOU_DISCOVER_ALBUM_PAGE_SIZE = 30
private const val KUGOU_DISCOVER_ALBUM_URL = "https://gateway.kugou.com/musicadservice/v1/mobile_newalbum_sp"
private const val KUGOU_DISCOVER_ALBUM_API_VERSION = 20

internal data class KugouDiscoverAlbumRequestBody(
    val apiver: Int = KUGOU_DISCOVER_ALBUM_API_VERSION,
    val token: String = "",
    val page: Int,
    val pagesize: Int,
    val withpriv: Int = 1,
)

internal class KugouDiscoverAlbumRequestFactory(
    private val context: KugouAnonymousContext = KugouAnonymousContext(),
    private val clockSeconds: () -> Long = { System.currentTimeMillis() / 1_000L },
    private val gson: Gson = Gson(),
) {
    fun create(
        page: Int = 1,
        pageSize: Int = KUGOU_DISCOVER_ALBUM_PAGE_SIZE,
    ): Request {
        require(page > 0) { "Discover Album page must be positive." }
        require(pageSize in 1..100) { "Discover Album pagesize must stay bounded." }

        val clientTime = clockSeconds().toString()
        val body = gson.toJson(KugouDiscoverAlbumRequestBody(page = page, pagesize = pageSize))
        val parameters = commonDiscoverParameters(context, clientTime)
        parameters["signature"] = KugouRequestSigner.sign(parameters, body)
        val url = KUGOU_DISCOVER_ALBUM_URL.toHttpUrl().newBuilder().apply {
            parameters.forEach { (name, value) -> addQueryParameter(name, value) }
        }.build()

        return Request.Builder()
            .url(url)
            .post(body.toRequestBody("application/json; charset=utf-8".toMediaType()))
            .kugouAndroidHeaders(context = context, clientTime = clientTime)
            .build()
    }
}

internal fun commonDiscoverParameters(
    context: KugouAnonymousContext,
    clientTime: String,
): LinkedHashMap<String, String> = linkedMapOf(
    "appid" to KUGOU_APP_ID,
    "clientver" to KUGOU_CLIENT_VERSION,
    "clienttime" to clientTime,
    "mid" to context.mid,
    "dfid" to context.dfid,
    "uuid" to context.uuid,
    "userid" to context.userId,
)
