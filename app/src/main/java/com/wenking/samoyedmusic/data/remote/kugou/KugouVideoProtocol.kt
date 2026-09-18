package com.wenking.samoyedmusic.data.remote.kugou

import com.google.gson.Gson
import com.google.gson.annotations.SerializedName
import com.wenking.samoyedmusic.core.model.RemoteCatalogEntityKind
import com.wenking.samoyedmusic.core.model.RemoteCatalogProvider
import com.wenking.samoyedmusic.core.model.RemoteCatalogRef
import com.wenking.samoyedmusic.core.model.VideoRendition
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody

private const val KUGOU_VIDEO_RELATION_URL = "https://gateway.kugou.com/kmr/v1/audio/mv"
private const val KUGOU_VIDEO_RELATION_ROUTER = "openapi.kugou.com"
private const val KUGOU_VIDEO_RELATION_TID = "38"
private const val KUGOU_VIDEO_SOURCE_URL = "https://gateway.kugou.com/v2/interface/index"
private const val KUGOU_VIDEO_SOURCE_ROUTER = "trackermv.kugou.com"

private data class KugouVideoRelationLookup(
    @SerializedName("album_audio_id") val albumAudioId: String,
)

private data class KugouVideoRelationBody(
    val data: List<KugouVideoRelationLookup>,
    val fields: String = "h264,h265",
)

internal class KugouVideoRelationRequestFactory(
    private val context: KugouAnonymousContext = KugouAnonymousContext(),
    private val clockSeconds: () -> Long = { System.currentTimeMillis() / 1_000L },
    private val gson: Gson = Gson(),
) {
    fun create(songRefs: List<RemoteCatalogRef>): Request {
        require(songRefs.isNotEmpty()) { "Video relation batch must not be empty." }
        require(songRefs.size <= 100) { "Video relation batch must stay bounded." }
        require(songRefs.distinct().size == songRefs.size) { "Video relation batch must not duplicate Song identities." }
        songRefs.forEach { ref ->
            require(ref.provider == RemoteCatalogProvider.Kugou && ref.entityKind == RemoteCatalogEntityKind.Song) {
                "Video relation lookup requires canonical Kugou Song references."
            }
        }

        val clientTime = clockSeconds().toString()
        val body = gson.toJson(KugouVideoRelationBody(songRefs.map { KugouVideoRelationLookup(it.nativeId) }))
        val parameters = commonVideoParameters(context, clientTime)
        parameters["signature"] = KugouRequestSigner.sign(parameters, body)
        val url = KUGOU_VIDEO_RELATION_URL.toHttpUrl().newBuilder().apply {
            parameters.forEach { (key, value) -> addQueryParameter(key, value) }
        }.build()

        return Request.Builder()
            .url(url)
            .post(body.toRequestBody("application/json; charset=utf-8".toMediaType()))
            .kugouAndroidHeaders(KUGOU_VIDEO_RELATION_ROUTER, context, clientTime)
            .header("KG-TID", KUGOU_VIDEO_RELATION_TID)
            .build()
    }
}

internal class KugouVideoSourceRequestFactory(
    private val context: KugouAnonymousContext = KugouAnonymousContext(),
    private val clockSeconds: () -> Long = { System.currentTimeMillis() / 1_000L },
) {
    fun create(rendition: VideoRendition): Request {
        require(rendition.videoRef.provider == RemoteCatalogProvider.Kugou) { "Video source requires a Kugou Video." }
        require(rendition.videoRef.entityKind == RemoteCatalogEntityKind.Video) { "Video source requires canonical Video identity." }
        require(rendition.providerFamily == RemoteCatalogProvider.Kugou) { "Rendition provider must be Kugou." }
        val providerHash = rendition.providerHash?.trim()?.takeIf(String::isNotEmpty)
            ?: throw IllegalArgumentException("Video source requires a provider rendition hash.")
        val clientTime = clockSeconds().toString()
        val parameters = commonVideoParameters(context, clientTime).apply {
            put("backupdomain", "1")
            put("cmd", "123")
            put("ext", "mp4")
            put("hash", providerHash)
            put("ismp3", "0")
            put("pid", "1")
            put("type", "1")
        }
        parameters["key"] = KugouSourceKeySigner.sign(
            fileHash = providerHash,
            mid = context.mid,
            appId = KUGOU_APP_ID,
            userId = context.userId,
        )
        parameters["signature"] = KugouRequestSigner.sign(parameters)
        val url = KUGOU_VIDEO_SOURCE_URL.toHttpUrl().newBuilder().apply {
            parameters.forEach { (key, value) -> addQueryParameter(key, value) }
        }.build()

        return Request.Builder()
            .url(url)
            .get()
            .kugouAndroidHeaders(KUGOU_VIDEO_SOURCE_ROUTER, context, clientTime)
            .build()
    }
}

private fun commonVideoParameters(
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
