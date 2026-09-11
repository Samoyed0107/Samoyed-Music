package com.wenking.samoyedmusic.data.remote.kugou

import com.google.gson.Gson
import com.google.gson.annotations.SerializedName
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody

internal const val KUGOU_ARTIST_SONGS_PAGE_SIZE = 100
internal const val KUGOU_ARTIST_ALBUMS_PAGE_SIZE = 30

private const val KUGOU_ARTIST_DETAIL_URL = "https://gateway.kugou.com/kmr/v3/author"
private const val KUGOU_ARTIST_SONGS_URL = "https://gateway.kugou.com/openapi/kmr/v2/audio_group/author"
private const val KUGOU_ARTIST_ALBUMS_URL = "https://gateway.kugou.com/kmr/v1/author/albums"
private const val KUGOU_ARTIST_ROUTER = "openapi.kugou.com"
private const val KUGOU_ARTIST_TID = "36"

internal data class KugouArtistDetailRequestBody(
    @SerializedName("author_id") val authorId: String,
)

internal data class KugouArtistAlbumsRequestBody(
    @SerializedName("author_id") val authorId: String,
    val pagesize: Int,
    val page: Int,
    val sort: Int = 3,
    val category: Int = 1,
    @SerializedName("area_code") val areaCode: String = "all",
)

internal class KugouArtistDetailRequestFactory(
    private val context: KugouAnonymousContext,
    private val clockSeconds: () -> Long = { System.currentTimeMillis() / 1_000L },
    private val gson: Gson = Gson(),
) {
    fun create(nativeArtistId: String): Request {
        require(nativeArtistId.isNotBlank()) { "Artist author_id must be nonblank." }
        val clientTime = clockSeconds().toString()
        val body = gson.toJson(KugouArtistDetailRequestBody(nativeArtistId))
        val parameters = commonArtistParameters(context, clientTime)
        parameters["signature"] = KugouRequestSigner.sign(parameters, body)
        val url = KUGOU_ARTIST_DETAIL_URL.toHttpUrl().newBuilder().apply {
            parameters.forEach { (key, value) -> addQueryParameter(key, value) }
        }.build()

        return Request.Builder()
            .url(url)
            .post(body.toRequestBody("application/json; charset=utf-8".toMediaType()))
            .kugouAndroidHeaders(KUGOU_ARTIST_ROUTER, context, clientTime)
            .header("kg-tid", KUGOU_ARTIST_TID)
            .build()
    }
}

internal class KugouArtistSongsRequestFactory(
    private val context: KugouAnonymousContext,
    private val clockSeconds: () -> Long = { System.currentTimeMillis() / 1_000L },
) {
    fun create(
        nativeArtistId: String,
        page: Int,
        pageSize: Int = KUGOU_ARTIST_SONGS_PAGE_SIZE,
    ): Request {
        require(nativeArtistId.isNotBlank()) { "Artist author_id must be nonblank." }
        require(page >= 1) { "Artist Song page must be one-based." }
        require(pageSize in 1..KUGOU_ARTIST_SONGS_PAGE_SIZE) { "Artist Song pagesize must not exceed 100." }
        val clientTime = clockSeconds().toString()
        val parameters = commonArtistParameters(context, clientTime).apply {
            put("author_id", nativeArtistId)
            put("area_code", "all")
            put("sort", "1")
            put("page", page.toString())
            put("pagesize", pageSize.toString())
            put("replace_api_version", "1")
            put("mvdata_need", "1")
            put("show_audio_honor", "1")
            put("show_audio_tag", "1")
            put("replace_need", "1")
        }
        parameters["signature"] = KugouRequestSigner.sign(parameters)
        val url = KUGOU_ARTIST_SONGS_URL.toHttpUrl().newBuilder().apply {
            parameters.forEach { (key, value) -> addQueryParameter(key, value) }
        }.build()

        return Request.Builder()
            .url(url)
            .get()
            .kugouAndroidHeaders(context = context, clientTime = clientTime)
            .header("kg-tid", KUGOU_ARTIST_TID)
            .build()
    }
}

internal class KugouArtistAlbumsRequestFactory(
    private val context: KugouAnonymousContext,
    private val clockSeconds: () -> Long = { System.currentTimeMillis() / 1_000L },
    private val gson: Gson = Gson(),
) {
    fun create(
        nativeArtistId: String,
        page: Int,
        pageSize: Int = KUGOU_ARTIST_ALBUMS_PAGE_SIZE,
    ): Request {
        require(nativeArtistId.isNotBlank()) { "Artist author_id must be nonblank." }
        require(page >= 1) { "Artist Album page must be one-based." }
        require(pageSize in 1..100) { "Artist Album pagesize must stay bounded." }
        val clientTime = clockSeconds().toString()
        val body = gson.toJson(KugouArtistAlbumsRequestBody(nativeArtistId, pageSize, page))
        val parameters = commonArtistParameters(context, clientTime)
        parameters["signature"] = KugouRequestSigner.sign(parameters, body)
        val url = KUGOU_ARTIST_ALBUMS_URL.toHttpUrl().newBuilder().apply {
            parameters.forEach { (key, value) -> addQueryParameter(key, value) }
        }.build()

        return Request.Builder()
            .url(url)
            .post(body.toRequestBody("application/json; charset=utf-8".toMediaType()))
            .kugouAndroidHeaders(KUGOU_ARTIST_ROUTER, context, clientTime)
            .header("kg-tid", KUGOU_ARTIST_TID)
            .build()
    }
}

private fun commonArtistParameters(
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
