package com.wenking.samoyedmusic.data.remote.kugou

import com.google.gson.Gson
import com.google.gson.annotations.SerializedName
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody

internal const val KUGOU_PLAYLIST_PAGE_SIZE = 30

private const val KUGOU_PLAYLIST_DETAIL_URL = "https://gateway.kugou.com/v3/get_list_info"
private const val KUGOU_PLAYLIST_TRACKS_URL = "https://gateway.kugou.com/pubsongs/v2/get_other_list_file_nofilt"
private const val KUGOU_PLAYLIST_DETAIL_ROUTER = "pubsongs.kugou.com"
private const val KUGOU_PLAYLIST_EXTEND_FIELDS = "abtags,hot_cmt,popularization"

internal data class KugouPlaylistDetailRequestBody(
    val data: List<KugouPlaylistDetailRequestItem>,
    val userid: Int = 0,
    val token: String = "",
)

internal data class KugouPlaylistDetailRequestItem(
    @SerializedName("global_collection_id") val globalCollectionId: String,
)

internal class KugouPlaylistDetailRequestFactory(
    private val context: KugouAnonymousContext,
    private val clockSeconds: () -> Long = { System.currentTimeMillis() / 1_000L },
    private val gson: Gson = Gson(),
) {
    fun create(globalCollectionId: String): Request {
        require(globalCollectionId.isNotBlank()) { "Playlist global_collection_id must be nonblank." }
        val clientTime = clockSeconds().toString()
        val body = gson.toJson(
            KugouPlaylistDetailRequestBody(
                data = listOf(KugouPlaylistDetailRequestItem(globalCollectionId)),
            ),
        )
        val parameters = commonPlaylistParameters(context, clientTime)
        parameters["signature"] = KugouRequestSigner.sign(parameters, body)
        val url = KUGOU_PLAYLIST_DETAIL_URL.toHttpUrl().newBuilder().apply {
            parameters.forEach { (key, value) -> addQueryParameter(key, value) }
        }.build()

        return Request.Builder()
            .url(url)
            .post(body.toRequestBody("application/json; charset=utf-8".toMediaType()))
            .kugouAndroidHeaders(
                router = KUGOU_PLAYLIST_DETAIL_ROUTER,
                context = context,
                clientTime = clientTime,
            )
            .build()
    }
}

internal class KugouPlaylistTracksRequestFactory(
    private val context: KugouAnonymousContext,
    private val clockSeconds: () -> Long = { System.currentTimeMillis() / 1_000L },
) {
    fun create(
        globalCollectionId: String,
        beginIndex: Int,
        pageSize: Int = KUGOU_PLAYLIST_PAGE_SIZE,
    ): Request {
        require(globalCollectionId.isNotBlank()) { "Playlist global_collection_id must be nonblank." }
        require(beginIndex >= 0) { "Playlist begin_idx must be non-negative." }
        require(pageSize in 1..100) { "Playlist pagesize must stay bounded." }
        val clientTime = clockSeconds().toString()
        val parameters = commonPlaylistParameters(context, clientTime).apply {
            put("global_collection_id", globalCollectionId)
            put("begin_idx", beginIndex.toString())
            put("pagesize", pageSize.toString())
            put("area_code", "1")
            put("plat", "1")
            put("type", "1")
            put("mode", "1")
            put("personal_switch", "1")
            put("extend_fields", KUGOU_PLAYLIST_EXTEND_FIELDS)
        }
        parameters["signature"] = KugouRequestSigner.sign(parameters)
        val url = KUGOU_PLAYLIST_TRACKS_URL.toHttpUrl().newBuilder().apply {
            parameters.forEach { (key, value) -> addQueryParameter(key, value) }
        }.build()

        return Request.Builder()
            .url(url)
            .get()
            .kugouAndroidHeaders(
                context = context,
                clientTime = clientTime,
            )
            .build()
    }
}

private fun commonPlaylistParameters(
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
