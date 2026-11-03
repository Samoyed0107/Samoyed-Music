package com.wenking.samoyedmusic.data.remote.kugou

import com.google.gson.JsonArray
import com.google.gson.JsonElement
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import com.wenking.samoyedmusic.core.remote.RemoteDataError
import com.wenking.samoyedmusic.core.remote.RemoteDataResult
import java.math.BigInteger
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody

private const val KUGOU_AUDIO_METADATA_FIELDS = "base,audio_info"
private const val KUGOU_AUDIO_METADATA_ROUTER = "openapi.kugou.com"
private const val KUGOU_AUDIO_METADATA_TID = "238"
private val AUDIO_METADATA_ID = Regex("[1-9][0-9]*")
private val NON_NEGATIVE_INTEGER = Regex("0|[1-9][0-9]*")

internal fun interface KugouAudioMetadataDataSource {
    suspend fun fetchBatch(providerSongIds: List<String>): RemoteDataResult<Map<String, Long>>
}

internal class KugouAudioMetadataRequestFactory(
    private val context: KugouAnonymousContext = KugouAnonymousContext(),
    private val clockSeconds: () -> Long = { System.currentTimeMillis() / 1_000L },
) {
    fun create(providerSongIds: List<String>): Request {
        val ids = providerSongIds.map { id ->
            id.trim().takeIf(AUDIO_METADATA_ID::matches)
                ?: throw IllegalArgumentException("Audio metadata lookup requires positive provider ids.")
        }
        require(ids.isNotEmpty() && ids.size <= 50 && ids.distinct().size == ids.size) {
            "Audio metadata batch must contain 1..50 distinct provider ids."
        }
        val body = JsonObject().apply {
            add("data", JsonArray().apply {
                ids.forEach { id ->
                    add(JsonObject().apply { addProperty("entity_id", BigInteger(id)) })
                }
            })
            addProperty("fields", KUGOU_AUDIO_METADATA_FIELDS)
        }.toString()
        val clientTime = clockSeconds().toString()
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
        val url = "https://gateway.kugou.com$KUGOU_AUDIO_IDENTITY_ENDPOINT"
            .toHttpUrl()
            .newBuilder()
            .apply { parameters.forEach { (key, value) -> addQueryParameter(key, value) } }
            .build()
        return Request.Builder()
            .url(url)
            .post(body.toRequestBody("application/json; charset=utf-8".toMediaType()))
            .kugouAndroidHeaders(KUGOU_AUDIO_METADATA_ROUTER, context, clientTime)
            .header("KG-TID", KUGOU_AUDIO_METADATA_TID)
            .build()
    }
}

internal class KugouAudioMetadataResponseParser {
    fun parse(
        body: String,
        requestedProviderSongIds: List<String>,
    ): RemoteDataResult<Map<String, Long>> {
        val requested = requestedProviderSongIds.mapNotNull { it.trim().takeIf(AUDIO_METADATA_ID::matches) }
        if (requested.isEmpty() || requested.size != requestedProviderSongIds.size || requested.distinct().size != requested.size) {
            return invalidAudioMetadata()
        }
        val root = parseObject(body) ?: return invalidAudioMetadata()
        if (root.strictIntegerText("status") != "1") return invalidAudioMetadata()
        for (key in listOf("error_code", "errcode")) {
            if (root.has(key) && root.strictIntegerText(key) != "0") return invalidAudioMetadata()
        }
        val data = root.get("data")?.takeIf(JsonElement::isJsonArray)?.asJsonArray ?: return invalidAudioMetadata()
        if (data.size() > requested.size) return invalidAudioMetadata()
        val requestedSet = requested.toSet()
        val durations = linkedMapOf<String, Long>()
        val seen = mutableSetOf<String>()
        data.forEach { element ->
            val row = element.takeIf(JsonElement::isJsonObject)?.asJsonObject ?: return invalidAudioMetadata()
            val base = row.get("base")?.takeIf(JsonElement::isJsonObject)?.asJsonObject ?: return invalidAudioMetadata()
            val providerId = base.strictPositiveId("album_audio_id") ?: return invalidAudioMetadata()
            if (providerId !in requestedSet || !seen.add(providerId)) return invalidAudioMetadata()

            val audioInfo = when {
                !row.has("audio_info") -> null
                row.get("audio_info")?.isJsonObject == true -> row.getAsJsonObject("audio_info")
                else -> return invalidAudioMetadata()
            }
            val rawDuration = when {
                audioInfo?.has("timelength") != true -> null
                else -> audioInfo.strictNonNegativeLong("timelength") ?: return invalidAudioMetadata()
            }
            if (rawDuration != null && rawDuration > 0L) durations[providerId] = rawDuration
        }
        return RemoteDataResult.Success(durations)
    }
}

internal class KugouAudioMetadataRemoteDataSource(
    private val requestFactory: KugouAudioMetadataRequestFactory,
    private val httpClient: KugouHttpClient = KugouHttpClient(),
    private val parser: KugouAudioMetadataResponseParser = KugouAudioMetadataResponseParser(),
) : KugouAudioMetadataDataSource {
    override suspend fun fetchBatch(providerSongIds: List<String>): RemoteDataResult<Map<String, Long>> =
        when (val transport = httpClient.execute(requestFactory.create(providerSongIds))) {
            is RemoteDataResult.Failure -> transport
            is RemoteDataResult.Success -> when (transport.value.statusCode) {
                in 200..299 -> parser.parse(transport.value.body, providerSongIds)
                401 -> RemoteDataResult.Failure(RemoteDataError.AuthRequired)
                403 -> RemoteDataResult.Failure(RemoteDataError.AccessDenied)
                404 -> RemoteDataResult.Failure(RemoteDataError.NotFound)
                429 -> RemoteDataResult.Failure(RemoteDataError.RateLimited)
                else -> RemoteDataResult.Failure(RemoteDataError.ProviderFailure(transport.value.statusCode, null))
            }
        }
}

internal fun defaultKugouAudioMetadataDataSource(): KugouAudioMetadataDataSource {
    val context = KugouAnonymousContext()
    return KugouAudioMetadataRemoteDataSource(KugouAudioMetadataRequestFactory(context))
}

private fun parseObject(body: String): JsonObject? = try {
    JsonParser.parseString(body).takeIf(JsonElement::isJsonObject)?.asJsonObject
} catch (_: RuntimeException) {
    null
}

private fun JsonObject.strictIntegerText(key: String): String? {
    val element = get(key) ?: return null
    if (element.isJsonNull || !element.isJsonPrimitive || element.asJsonPrimitive.isBoolean) return null
    val text = runCatching { element.asString }.getOrNull() ?: return null
    return text.takeIf { it.matches(Regex("-?(0|[1-9][0-9]*)")) }
}

private fun JsonObject.strictPositiveId(key: String): String? =
    strictIntegerText(key)?.takeIf(AUDIO_METADATA_ID::matches)

private fun JsonObject.strictNonNegativeLong(key: String): Long? {
    if (!has(key)) return null
    val text = strictIntegerText(key) ?: return null
    if (!NON_NEGATIVE_INTEGER.matches(text)) return null
    return text.toLongOrNull()
}

private fun <T> invalidAudioMetadata(): RemoteDataResult<T> =
    RemoteDataResult.Failure(RemoteDataError.InvalidResponse)
