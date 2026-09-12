package com.wenking.samoyedmusic.data.remote.kugou

import com.google.gson.Gson
import com.google.gson.annotations.SerializedName
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody

internal const val KUGOU_ALBUM_SONGS_PAGE_SIZE = 30

private const val KUGOU_ALBUM_DETAIL_URL = "https://gateway.kugou.com/kmr/v2/albums"
private const val KUGOU_ALBUM_SONGS_URL = "https://gateway.kugou.com/v1/album_audio/lite"
private const val KUGOU_ALBUM_ROUTER = "openapi.kugou.com"
private const val KUGOU_ALBUM_TID = "255"
private const val KUGOU_ALBUM_FIELDS =
    "album_id,album_name,publish_date,sizable_cover,intro,language,is_publish,heat,type,quality,authors,exclusive,author_name,trans_param"

internal data class KugouAlbumDetailLookup(
    @SerializedName("album_id") val albumId: String,
)

internal data class KugouAlbumDetailRequestBody(
    val data: List<KugouAlbumDetailLookup>,
    @SerializedName("is_buy") val isBuy: Int = 0,
    val fields: String = KUGOU_ALBUM_FIELDS,
)

internal data class KugouAlbumSongsRequestBody(
    @SerializedName("album_id") val albumId: String,
    @SerializedName("is_buy") val isBuy: String = "",
    val page: Int,
    val pagesize: Int,
)

internal class KugouAlbumDetailRequestFactory(
    private val context: KugouAnonymousContext,
    private val clockSeconds: () -> Long = { System.currentTimeMillis() / 1_000L },
    private val gson: Gson = Gson(),
) {
    fun create(nativeAlbumId: String): Request {
        require(nativeAlbumId.isNotBlank()) { "Album album_id must be nonblank." }
        val clientTime = clockSeconds().toString()
        val body = gson.toJson(KugouAlbumDetailRequestBody(data = listOf(KugouAlbumDetailLookup(nativeAlbumId))))
        return signedAlbumPost(KUGOU_ALBUM_DETAIL_URL, body, context, clientTime)
    }
}

internal class KugouAlbumSongsRequestFactory(
    private val context: KugouAnonymousContext,
    private val clockSeconds: () -> Long = { System.currentTimeMillis() / 1_000L },
    private val gson: Gson = Gson(),
) {
    fun create(
        nativeAlbumId: String,
        page: Int,
        pageSize: Int = KUGOU_ALBUM_SONGS_PAGE_SIZE,
    ): Request {
        require(nativeAlbumId.isNotBlank()) { "Album album_id must be nonblank." }
        require(page >= 1) { "Album Song page must be one-based." }
        require(pageSize in 1..100) { "Album Song pagesize must stay bounded." }
        val clientTime = clockSeconds().toString()
        val body = gson.toJson(KugouAlbumSongsRequestBody(nativeAlbumId, page = page, pagesize = pageSize))
        return signedAlbumPost(KUGOU_ALBUM_SONGS_URL, body, context, clientTime)
    }
}

private fun signedAlbumPost(
    endpoint: String,
    body: String,
    context: KugouAnonymousContext,
    clientTime: String,
): Request {
    val parameters = commonAlbumParameters(context, clientTime)
    parameters["signature"] = KugouRequestSigner.sign(parameters, body)
    val url = endpoint.toHttpUrl().newBuilder().apply {
        parameters.forEach { (key, value) -> addQueryParameter(key, value) }
    }.build()
    return Request.Builder()
        .url(url)
        .post(body.toRequestBody("application/json; charset=utf-8".toMediaType()))
        .kugouAndroidHeaders(KUGOU_ALBUM_ROUTER, context, clientTime)
        .header("kg-tid", KUGOU_ALBUM_TID)
        .build()
}

private fun commonAlbumParameters(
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
