package com.wenking.samoyedmusic.data.remote.kugou

import com.google.gson.JsonElement
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import com.google.gson.Strictness
import com.google.gson.stream.JsonReader
import com.google.gson.stream.JsonToken
import com.wenking.samoyedmusic.core.model.AudioQuality
import com.wenking.samoyedmusic.core.remote.KugouBackend
import com.wenking.samoyedmusic.core.remote.RemoteDataError
import com.wenking.samoyedmusic.core.remote.RemoteDataResult
import com.wenking.samoyedmusic.feature.account.auth.AuthenticatedRequest
import com.wenking.samoyedmusic.feature.account.auth.AuthenticatedRequestPurpose
import java.math.BigInteger
import java.io.IOException
import java.io.StringReader
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody

internal val KUGOU_AUDIO_IDENTITY_PURPOSE = AuthenticatedRequestPurpose("audio-identity")
internal const val KUGOU_AUDIO_IDENTITY_ENDPOINT = "/kmr/v2/audio"
private const val AUDIO_IDENTITY_FIELDS = "base,audio_info,album_info"
private val POSITIVE_ID = Regex("[1-9][0-9]*")
private val FILE_HASH = Regex("[0-9a-fA-F]{32}")

internal fun positiveKugouIdentity(value: String?): String? = value?.takeIf(POSITIVE_ID::matches)

/** MixSongID is a lookup locator; none of the returned provider identities are derived from it. */
internal data class KugouAudioIdentityLookup(
    val mixSongId: String,
    val expectedStandardHash: String?,
    val knownAlbumId: String?,
    val expectedQualityHashes: Map<AudioQuality, String> = emptyMap(),
)

internal data class KugouAudioIdentity(
    val albumAudioId: String,
    val audioId: String?,
    val albumId: String?,
    val observedQualityHashes: Map<AudioQuality, String> = emptyMap(),
)

internal enum class KugouAudioIdentityInvalidReason {
    RESPONSE_STRUCTURE,
    STATUS,
    PROVIDER_ERROR,
    ALBUM_AUDIO_ID,
    LOCATOR_CONFLICT,
    ALBUM_CONFLICT,
    STANDARD_HASH_CONFLICT,
    QUALITY_HASH_CONFLICT,
    DUPLICATE_KEY,
}

internal sealed interface KugouAudioIdentityParseResult {
    data class Success(val value: KugouAudioIdentity) : KugouAudioIdentityParseResult
    data class Failure(val reason: KugouAudioIdentityInvalidReason) : KugouAudioIdentityParseResult
}

internal fun kugouAudioIdentityRequest(lookup: KugouAudioIdentityLookup): AuthenticatedRequest {
    require(positiveKugouIdentity(lookup.mixSongId) != null)
    return AuthenticatedRequest(
        backend = KugouBackend.STANDARD,
        purpose = KUGOU_AUDIO_IDENTITY_PURPOSE,
        endpoint = KUGOU_AUDIO_IDENTITY_ENDPOINT,
        method = "POST",
        body = audioIdentityBody(lookup.mixSongId),
    )
}

internal fun audioIdentityBody(mixSongId: String): String {
    require(positiveKugouIdentity(mixSongId) != null)
    val row = JsonObject().apply { addProperty("entity_id", BigInteger(mixSongId)) }
    return JsonObject().apply {
        add("data", com.google.gson.JsonArray().apply { add(row) })
        addProperty("fields", AUDIO_IDENTITY_FIELDS)
    }.toString()
}

internal class KugouAudioIdentityRequestFactory(
    private val context: KugouAnonymousContext,
    private val clockSeconds: () -> Long = { System.currentTimeMillis() / 1_000L },
) {
    fun create(mixSongId: String): Request {
        val body = audioIdentityBody(mixSongId)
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
        val url = "https://gateway.kugou.com$KUGOU_AUDIO_IDENTITY_ENDPOINT".toHttpUrl().newBuilder()
            .apply { parameters.forEach { (key, value) -> addQueryParameter(key, value) } }.build()
        return Request.Builder().url(url)
            .post(body.toRequestBody("application/json; charset=utf-8".toMediaType()))
            .kugouAndroidHeaders("openapi.kugou.com", context, clientTime)
            .header("kg-tid", "238")
            .build()
    }
}

internal class KugouAudioIdentityResponseParser {
    fun parse(body: String, lookup: KugouAudioIdentityLookup): RemoteDataResult<KugouAudioIdentity> {
        return when (val result = parseDetailed(body, lookup)) {
            is KugouAudioIdentityParseResult.Success -> RemoteDataResult.Success(result.value)
            is KugouAudioIdentityParseResult.Failure -> RemoteDataResult.Failure(RemoteDataError.InvalidResponse)
        }
    }

    fun parseDetailed(body: String, lookup: KugouAudioIdentityLookup): KugouAudioIdentityParseResult {
        fun invalid(reason: KugouAudioIdentityInvalidReason) = KugouAudioIdentityParseResult.Failure(reason)
        if (positiveKugouIdentity(lookup.mixSongId) == null) {
            return invalid(KugouAudioIdentityInvalidReason.RESPONSE_STRUCTURE)
        }
        return try {
            validateAudioIdentityJson(body)
            val root = JsonParser.parseString(body).takeIf(JsonElement::isJsonObject)?.asJsonObject
                ?: return invalid(KugouAudioIdentityInvalidReason.RESPONSE_STRUCTURE)
            if (root.text("status") != "1") return invalid(KugouAudioIdentityInvalidReason.STATUS)
            for (key in listOf("error_code", "errcode")) {
                if (root.has(key) && root.text(key) != "0") {
                    return invalid(KugouAudioIdentityInvalidReason.PROVIDER_ERROR)
                }
            }
            val row = root.get("data")?.takeIf(JsonElement::isJsonArray)?.asJsonArray?.singleOrNull()
                ?.takeIf(JsonElement::isJsonObject)?.asJsonObject
                ?: return invalid(KugouAudioIdentityInvalidReason.RESPONSE_STRUCTURE)
            val base = row.get("base")?.takeIf(JsonElement::isJsonObject)?.asJsonObject
                ?: return invalid(KugouAudioIdentityInvalidReason.RESPONSE_STRUCTURE)
            val albumAudioId = positiveKugouIdentity(base.text("album_audio_id"))
                ?: return invalid(KugouAudioIdentityInvalidReason.ALBUM_AUDIO_ID)
            val audioId = base.optionalPositiveId("audio_id")
            val albumId = base.optionalPositiveId("album_id")
            // Only explicit locator echoes are comparable to MixSongID. audio_id is independent.
            for (objectWithLocator in listOf(row, base)) {
                for (key in listOf("entity_id", "mixsongid", "mix_song_id", "MixSongID")) {
                    if (objectWithLocator.has(key) && objectWithLocator.text(key) != lookup.mixSongId) {
                        return invalid(KugouAudioIdentityInvalidReason.LOCATOR_CONFLICT)
                    }
                }
            }
            if (lookup.knownAlbumId != null && albumId != null && lookup.knownAlbumId != albumId) {
                return invalid(KugouAudioIdentityInvalidReason.ALBUM_CONFLICT)
            }
            val albumInfo = row.optionalObject("album_info")
            val infoAlbumId = albumInfo?.optionalPositiveId("album_id")
            if (infoAlbumId != null && (albumId != null && infoAlbumId != albumId ||
                    lookup.knownAlbumId != null && infoAlbumId != lookup.knownAlbumId)) {
                return invalid(KugouAudioIdentityInvalidReason.ALBUM_CONFLICT)
            }
            // Standard/base hash remains a canonical identity anchor. Higher-tier hashes are
            // returned as provider observations so callers can qualify only the rendition they
            // are actually about to materialize. Legacy callers that explicitly provide an
            // expectedQualityHashes entry retain their existing same-tier fail-closed check.
            val audioInfo = row.optionalObject("audio_info")
            val hashFields = mapOf(
                "hash" to AudioQuality.Standard,
                "hash_128" to AudioQuality.Standard,
                "hash_320" to AudioQuality.HighQuality,
                "hash_flac" to AudioQuality.SuperQuality,
                "hash_high" to AudioQuality.HiRes,
            )
            val observedQualityHashes = linkedMapOf<AudioQuality, String>()
            for ((key, quality) in hashFields) {
                if (audioInfo?.has(key) != true) continue
                val hash = audioInfo.text(key)?.takeIf(FILE_HASH::matches)
                    ?: return invalid(KugouAudioIdentityInvalidReason.RESPONSE_STRUCTURE)
                val expectedHash = lookup.expectedQualityHashes[quality]
                    ?: lookup.expectedStandardHash?.takeIf { quality == AudioQuality.Standard }
                if (expectedHash != null && !hash.equals(expectedHash, ignoreCase = true)) {
                    return invalid(
                        if (quality == AudioQuality.Standard) {
                            KugouAudioIdentityInvalidReason.STANDARD_HASH_CONFLICT
                        } else {
                            KugouAudioIdentityInvalidReason.QUALITY_HASH_CONFLICT
                        },
                    )
                }
                observedQualityHashes.putIfAbsent(quality, hash.lowercase())
            }
            KugouAudioIdentityParseResult.Success(
                KugouAudioIdentity(
                    albumAudioId = albumAudioId,
                    audioId = audioId,
                    albumId = albumId ?: infoAlbumId,
                    observedQualityHashes = observedQualityHashes,
                ),
            )
        } catch (_: DuplicateAudioIdentityKeyException) {
            invalid(KugouAudioIdentityInvalidReason.DUPLICATE_KEY)
        } catch (_: IOException) {
            invalid(KugouAudioIdentityInvalidReason.RESPONSE_STRUCTURE)
        } catch (_: RuntimeException) {
            invalid(KugouAudioIdentityInvalidReason.RESPONSE_STRUCTURE)
        }
    }
}

/** Reject duplicate keys before the JSON tree can silently discard contradictory identity evidence. */
private fun validateAudioIdentityJson(body: String) {
    fun value(reader: JsonReader, depth: Int) {
        require(depth <= 64)
        when (reader.peek()) {
            JsonToken.BEGIN_OBJECT -> {
                reader.beginObject()
                val names = mutableSetOf<String>()
                while (reader.hasNext()) {
                    if (!names.add(reader.nextName())) throw DuplicateAudioIdentityKeyException()
                    value(reader, depth + 1)
                }
                reader.endObject()
            }
            JsonToken.BEGIN_ARRAY -> {
                reader.beginArray()
                while (reader.hasNext()) value(reader, depth + 1)
                reader.endArray()
            }
            else -> reader.skipValue()
        }
    }
    JsonReader(StringReader(body)).use { reader ->
        reader.strictness = Strictness.STRICT
        value(reader, 0)
        require(reader.peek() == JsonToken.END_DOCUMENT)
    }
}

private class DuplicateAudioIdentityKeyException : IllegalArgumentException()

private fun JsonObject.text(key: String): String? = get(key)?.takeIf {
    it.isJsonPrimitive && !it.asJsonPrimitive.isBoolean
}?.asString

private fun JsonObject.optionalPositiveId(key: String): String? {
    if (!has(key)) return null
    return requireNotNull(positiveKugouIdentity(text(key)))
}

private fun JsonObject.optionalObject(key: String): JsonObject? {
    if (!has(key)) return null
    return requireNotNull(get(key)?.takeIf(JsonElement::isJsonObject)?.asJsonObject)
}
