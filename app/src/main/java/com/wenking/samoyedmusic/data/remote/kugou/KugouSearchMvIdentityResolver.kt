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

private const val SEARCH_MV_IDENTITY_FIELDS = "base,audio_info"
private val SEARCH_MV_POSITIVE_ID = Regex("[1-9][0-9]*")
private val SEARCH_MV_HASH = Regex("[0-9a-f]{32}")

internal fun interface KugouSearchMvIdentityDataSource {
    suspend fun resolveAlbumAudioIds(
        lookups: List<KugouAudioIdentityLookup>,
    ): RemoteDataResult<Map<String, String>>
}

internal class KugouSearchMvIdentityRequestFactory(
    private val context: KugouAnonymousContext = KugouAnonymousContext(),
    private val clockSeconds: () -> Long = { System.currentTimeMillis() / 1_000L },
) {
    fun create(lookups: List<KugouAudioIdentityLookup>): Request {
        val ids = lookups.map { lookup ->
            lookup.mixSongId.trim().takeIf(SEARCH_MV_POSITIVE_ID::matches)
                ?: throw IllegalArgumentException("Search MV identity requires positive MixSongID.")
        }
        require(ids.isNotEmpty() && ids.size <= 50 && ids.distinct().size == ids.size) {
            "Search MV identity batch must contain 1..50 distinct MixSongIDs."
        }
        val body = JsonObject().apply {
            add("data", JsonArray().apply {
                ids.forEach { id ->
                    add(JsonObject().apply { addProperty("entity_id", BigInteger(id)) })
                }
            })
            addProperty("fields", SEARCH_MV_IDENTITY_FIELDS)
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
            .kugouAndroidHeaders("openapi.kugou.com", context, clientTime)
            .header("kg-tid", "238")
            .build()
    }
}

internal class KugouSearchMvIdentityResponseParser {
    fun parse(
        body: String,
        lookups: List<KugouAudioIdentityLookup>,
    ): RemoteDataResult<Map<String, String>> {
        val normalized = lookups.distinctBy(KugouAudioIdentityLookup::mixSongId)
        if (
            normalized.isEmpty() ||
            normalized.size > 50 ||
            normalized.size != lookups.size ||
            normalized.any { !it.mixSongId.matches(SEARCH_MV_POSITIVE_ID) }
        ) return invalid()

        val root = runCatching { JsonParser.parseString(body) }.getOrNull()
            ?.takeIf(JsonElement::isJsonObject)?.asJsonObject ?: return invalid()
        if (root.strictIntegerText("status") != "1") return invalid()
        for (key in listOf("error_code", "errcode")) {
            if (root.has(key) && root.strictIntegerText(key) != "0") return invalid()
        }
        val rows = root.get("data")?.takeIf(JsonElement::isJsonArray)?.asJsonArray ?: return invalid()
        if (rows.size() > normalized.size) return invalid()

        val resolved = linkedMapOf<String, String>()
        rows.forEach { element ->
            val row = element.takeIf(JsonElement::isJsonObject)?.asJsonObject ?: return invalid()
            val base = row.get("base")?.takeIf(JsonElement::isJsonObject)?.asJsonObject ?: return invalid()
            val albumAudioId = base.strictPositiveId("album_audio_id") ?: return invalid()

            val locatorValues = buildList {
                for (holder in listOf(row, base)) {
                    for (key in listOf("entity_id", "mixsongid", "mix_song_id", "MixSongID")) {
                        if (holder.has(key)) {
                            holder.strictPositiveId(key)?.let(::add) ?: return invalid()
                        }
                    }
                }
            }.distinct()
            if (locatorValues.size > 1) return invalid()
            val explicitLocator = locatorValues.singleOrNull()

            val audioInfo = when {
                !row.has("audio_info") -> null
                row.get("audio_info")?.isJsonObject == true -> row.getAsJsonObject("audio_info")
                else -> return invalid()
            }
            val standardHashes = buildList {
                for (key in listOf("hash", "hash_128")) {
                    if (audioInfo?.has(key) == true) {
                        audioInfo.strictHash(key)?.let(::add) ?: return invalid()
                    }
                }
            }.distinct()
            if (standardHashes.size > 1) return invalid()
            val standardHash = standardHashes.singleOrNull()

            val candidates = normalized.filter { lookup ->
                val locatorMatches = explicitLocator == null || lookup.mixSongId == explicitLocator
                val expectedHash = lookup.expectedStandardHash?.trim()?.lowercase()
                    ?.takeIf(SEARCH_MV_HASH::matches)
                val hashMatches = expectedHash == null || standardHash == null || expectedHash == standardHash
                locatorMatches && hashMatches &&
                    (explicitLocator != null || expectedHash != null && standardHash != null)
            }
            if (candidates.size != 1) return invalid()

            val mixSongId = candidates.single().mixSongId
            if (resolved.putIfAbsent(mixSongId, albumAudioId) != null) return invalid()
        }
        return RemoteDataResult.Success(resolved)
    }

    private fun <T> invalid(): RemoteDataResult<T> =
        RemoteDataResult.Failure(RemoteDataError.InvalidResponse)
}

internal class KugouSearchMvIdentityRemoteDataSource(
    private val requestFactory: KugouSearchMvIdentityRequestFactory = KugouSearchMvIdentityRequestFactory(),
    private val httpClient: KugouHttpClient = KugouHttpClient(),
    private val parser: KugouSearchMvIdentityResponseParser = KugouSearchMvIdentityResponseParser(),
) : KugouSearchMvIdentityDataSource {
    override suspend fun resolveAlbumAudioIds(
        lookups: List<KugouAudioIdentityLookup>,
    ): RemoteDataResult<Map<String, String>> {
        if (lookups.isEmpty()) return RemoteDataResult.Success(emptyMap())
        val resolved = linkedMapOf<String, String>()
        for (batch in lookups.chunked(50)) {
            val transport = httpClient.execute(requestFactory.create(batch))
            when (transport) {
                is RemoteDataResult.Failure -> return transport
                is RemoteDataResult.Success -> {
                    if (transport.value.statusCode !in 200..299) {
                        return RemoteDataResult.Failure(
                            when (transport.value.statusCode) {
                                401 -> RemoteDataError.AuthRequired
                                403 -> RemoteDataError.AccessDenied
                                404 -> RemoteDataError.NotFound
                                429 -> RemoteDataError.RateLimited
                                else -> RemoteDataError.ProviderFailure(transport.value.statusCode, null)
                            },
                        )
                    }
                    when (val parsed = parser.parse(transport.value.body, batch)) {
                        is RemoteDataResult.Failure -> return parsed
                        is RemoteDataResult.Success -> resolved.putAll(parsed.value)
                    }
                }
            }
        }
        return RemoteDataResult.Success(resolved)
    }
}

private fun JsonObject.strictIntegerText(key: String): String? {
    val element = get(key) ?: return null
    if (element.isJsonNull || !element.isJsonPrimitive || element.asJsonPrimitive.isBoolean) return null
    val text = runCatching { element.asString }.getOrNull() ?: return null
    return text.takeIf { it.matches(Regex("-?(0|[1-9][0-9]*)")) }
}

private fun JsonObject.strictPositiveId(key: String): String? =
    strictIntegerText(key)?.takeIf(SEARCH_MV_POSITIVE_ID::matches)

private fun JsonObject.strictHash(key: String): String? {
    val element = get(key) ?: return null
    if (element.isJsonNull || !element.isJsonPrimitive || element.asJsonPrimitive.isBoolean) return null
    return runCatching { element.asString }.getOrNull()
        ?.trim()?.lowercase()?.takeIf(SEARCH_MV_HASH::matches)
}
