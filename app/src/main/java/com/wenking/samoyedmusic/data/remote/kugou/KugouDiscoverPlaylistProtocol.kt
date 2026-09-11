package com.wenking.samoyedmusic.data.remote.kugou

import com.google.gson.Gson
import com.google.gson.annotations.SerializedName
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody

internal const val KUGOU_DISCOVER_PLAYLIST_PAGE_SIZE = 10

private const val KUGOU_DISCOVER_PLAYLIST_URL = "https://gateway.kugou.com/v2/special_recommend"
private const val KUGOU_DISCOVER_PLAYLIST_ROUTER = "specialrec.service.kugou.com"
private const val KUGOU_DISCOVER_ANDROID_KEY_SALT = "OIlwieks28dk2k092lksi2UIkp"

internal fun kugouDiscoverPlaylistKey(clientTime: String): String = md5Hex(
    KUGOU_APP_ID + KUGOU_DISCOVER_ANDROID_KEY_SALT + KUGOU_CLIENT_VERSION + clientTime,
)

internal data class KugouDiscoverPlaylistSpecialRecommendBody(
    val withtag: Int = 1,
    val withsong: Int = 1,
    val sort: Int = 1,
    val ugc: Int = 1,
    @SerializedName("is_selected") val isSelected: Int = 0,
    val withrecommend: Int = 1,
    @SerializedName("area_code") val areaCode: Int = 1,
    val categoryid: Int = 0,
)

internal data class KugouDiscoverPlaylistRequestBody(
    val appid: Int,
    val mid: String,
    val clientver: Int,
    val platform: String = "android",
    val clienttime: String,
    val userid: Int = 0,
    @SerializedName("module_id") val moduleId: Int = 1,
    val page: Int,
    val pagesize: Int,
    val key: String,
    @SerializedName("special_recommend") val specialRecommend: KugouDiscoverPlaylistSpecialRecommendBody =
        KugouDiscoverPlaylistSpecialRecommendBody(),
    @SerializedName("req_multi") val reqMulti: Int = 1,
    @SerializedName("retrun_min") val retrunMin: Int = 5,
    @SerializedName("return_special_falg") val returnSpecialFalg: Int = 1,
)

internal class KugouDiscoverPlaylistRequestFactory(
    private val context: KugouAnonymousContext,
    private val clockSeconds: () -> Long = { System.currentTimeMillis() / 1_000L },
    private val gson: Gson = Gson(),
) {
    fun create(
        page: Int = 1,
        pageSize: Int = KUGOU_DISCOVER_PLAYLIST_PAGE_SIZE,
    ): Request {
        require(page > 0) { "Discover Playlist page must be positive." }
        require(pageSize in 1..100) { "Discover Playlist pagesize must stay bounded." }

        val clientTime = clockSeconds().toString()
        val body = gson.toJson(
            KugouDiscoverPlaylistRequestBody(
                appid = KUGOU_APP_ID.toInt(),
                mid = context.mid,
                clientver = KUGOU_CLIENT_VERSION.toInt(),
                clienttime = clientTime,
                page = page,
                pagesize = pageSize,
                key = kugouDiscoverPlaylistKey(clientTime),
            ),
        )
        val parameters = linkedMapOf(
            "appid" to KUGOU_APP_ID,
            "clientver" to KUGOU_CLIENT_VERSION,
            "clienttime" to clientTime,
            "mid" to context.mid,
            "dfid" to context.dfid,
            "uuid" to context.uuid,
            "userid" to context.userId,
        )
        parameters["signature"] = KugouRequestSigner.sign(parameters, body)
        val url = KUGOU_DISCOVER_PLAYLIST_URL.toHttpUrl().newBuilder().apply {
            parameters.forEach { (name, value) -> addQueryParameter(name, value) }
        }.build()

        return Request.Builder()
            .url(url)
            .post(body.toRequestBody("application/json; charset=utf-8".toMediaType()))
            .kugouAndroidHeaders(
                router = KUGOU_DISCOVER_PLAYLIST_ROUTER,
                context = context,
                clientTime = clientTime,
            )
            .build()
    }
}
