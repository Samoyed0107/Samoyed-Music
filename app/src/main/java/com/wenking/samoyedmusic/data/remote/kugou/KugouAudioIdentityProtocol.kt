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
    val strictQualityHashes: Boolean = false,
    val requiredQuality: AudioQuality? = null,
)

internal data class KugouAudioIdentity(
    val albumAudioId: String,
    val audioId: String?,
    val albumId: String?,
    val observedQualityHashes: Map<AudioQuality, String> = emptyMap(),
    val malformedQualityHashes: Set<AudioQuality> = emptySet(),
    val mismatchedQualityHashes: Set<AudioQuality> = emptySet(),
)

internal enum class KugouAudioIdentityObservationCategory {
    LOCATOR_ABSENT,
    LOCATOR_MATCH,
    LOCATOR_CONFLICT,
    LOCATOR_FIELDS_CONFLICT,
    BASE_ALBUM_ID_ABSENT,
    BASE_ALBUM_ID_MATCH,
    BASE_ALBUM_ID_CONFLICT,
    ALBUM_INFO_ABSENT,
    ALBUM_INFO_MATCH,
    ALBUM_INFO_CONFLICT,
    STANDARD_HASH_ABSENT,
    STANDARD_HASH_MATCH,
    STANDARD_HASH_CONFLICT,
    HQ_HASH_ABSENT,
    HQ_HASH_MATCH,
    HQ_HASH_CONFLICT,
    HQ_HASH_INVALID,
    SQ_HASH_ABSENT,
    SQ_HASH_MATCH,
    SQ_HASH_CONFLICT,
    SQ_HASH_INVALID,
    HIRES_HASH_ABSENT,
    HIRES_HASH_MATCH,
    HIRES_HASH_CONFLICT,
    HIRES_HASH_INVALID,
}

internal enum class KugouAudioIdentityInvalidReason {
    LOOKUP_INVALID,
    ROOT_INVALID,
    STATUS_INVALID,
    PROVIDER_ERROR,
    DATA_MISSING,
    DATA_NOT_ARRAY,
    DATA_ZERO_ROWS,
    DATA_MULTIPLE_ROWS,
    DATA_ROW_INVALID,
    BASE_MISSING,
    BASE_AUDIO_ID_INVALID,
    ALBUM_AUDIO_ID_MISSING,
    ALBUM_AUDIO_ID_INVALID_TYPE,
    ALBUM_AUDIO_ID_INVALID_VALUE,
    LOCATOR_CONFLICT,
    LOCATOR_FIELDS_CONFLICT,
    BASE_ALBUM_ID_INVALID,
    BASE_ALBUM_ID_CONFLICT,
    ALBUM_INFO_INVALID,
    ALBUM_INFO_CONFLICT,
    AUDIO_INFO_INVALID,
    STANDARD_HASH_INVALID,
    STANDARD_HASH_CONFLICT,
    HQ_HASH_INVALID,
    HQ_HASH_CONFLICT,
    SQ_HASH_INVALID,
    SQ_HASH_CONFLICT,
    HIRES_HASH_INVALID,
    HIRES_HASH_CONFLICT,
    DUPLICATE_KEY,
    DEPTH_INVALID,
    JSON_PARSE_INVALID,
}

internal sealed interface KugouAudioIdentityParseResult {
    val observations: List<KugouAudioIdentityObservationCategory>

    data class Success(
        val value: KugouAudioIdentity,
        override val observations: List<KugouAudioIdentityObservationCategory> = emptyList(),
    ) : KugouAudioIdentityParseResult

    data class Failure(
        val reason: KugouAudioIdentityInvalidReason,
        override val observations: List<KugouAudioIdentityObservationCategory> = emptyList(),
    ) : KugouAudioIdentityParseResult
}

internal enum class KugouIdentityRelationCategory { SAME, DIFFERENT, MISSING, UNKNOWN }
internal enum class KugouIdentityPresenceCategory { TRUE, FALSE, UNKNOWN }

internal data class KugouAudioIdentityRelationInspection(
    val hydratedAlbumAudioIdPresent: KugouIdentityPresenceCategory,
    val selectedPrivilegeAlbumAudioIdVsHydrated: KugouIdentityRelationCategory,
    val standardHashVsBase: KugouIdentityRelationCategory,
    val requestedAlbumVsHydrated: KugouIdentityRelationCategory,
    val requestedQualityHashPresent: KugouIdentityPresenceCategory,
    val requestedQualityHashVsSelectedPrivilege: KugouIdentityRelationCategory,
)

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
        val observations = mutableListOf<KugouAudioIdentityObservationCategory>()
        fun observe(category: KugouAudioIdentityObservationCategory) {
            observations += category
        }
        fun invalid(reason: KugouAudioIdentityInvalidReason) =
            KugouAudioIdentityParseResult.Failure(reason, observations.distinct())
        if (positiveKugouIdentity(lookup.mixSongId) == null) {
            return invalid(KugouAudioIdentityInvalidReason.LOOKUP_INVALID)
        }
        return try {
            validateAudioIdentityJson(body)
            val root = JsonParser.parseString(body).takeIf(JsonElement::isJsonObject)?.asJsonObject
                ?: return invalid(KugouAudioIdentityInvalidReason.ROOT_INVALID)
            if (root.text("status") != "1") return invalid(KugouAudioIdentityInvalidReason.STATUS_INVALID)
            for (key in listOf("error_code", "errcode")) {
                if (root.has(key) && root.text(key) != "0") {
                    return invalid(KugouAudioIdentityInvalidReason.PROVIDER_ERROR)
                }
            }
            val data = root.get("data") ?: return invalid(KugouAudioIdentityInvalidReason.DATA_MISSING)
            if (!data.isJsonArray) return invalid(KugouAudioIdentityInvalidReason.DATA_NOT_ARRAY)
            val rows = data.asJsonArray
            if (rows.size() == 0) return invalid(KugouAudioIdentityInvalidReason.DATA_ZERO_ROWS)
            if (rows.size() != 1) return invalid(KugouAudioIdentityInvalidReason.DATA_MULTIPLE_ROWS)
            val row = rows[0].takeIf(JsonElement::isJsonObject)?.asJsonObject
                ?: return invalid(KugouAudioIdentityInvalidReason.DATA_ROW_INVALID)
            val base = row.get("base")?.takeIf(JsonElement::isJsonObject)?.asJsonObject
                ?: return invalid(KugouAudioIdentityInvalidReason.BASE_MISSING)
            if (!base.has("album_audio_id")) {
                return invalid(KugouAudioIdentityInvalidReason.ALBUM_AUDIO_ID_MISSING)
            }
            val albumAudioElement = base.get("album_audio_id")
            if (albumAudioElement == null || albumAudioElement.isJsonNull ||
                !albumAudioElement.isJsonPrimitive || albumAudioElement.asJsonPrimitive.isBoolean
            ) {
                return invalid(KugouAudioIdentityInvalidReason.ALBUM_AUDIO_ID_INVALID_TYPE)
            }
            val albumAudioId = positiveKugouIdentity(base.text("album_audio_id"))
                ?: return invalid(KugouAudioIdentityInvalidReason.ALBUM_AUDIO_ID_INVALID_VALUE)
            val audioId = if (base.has("audio_id")) {
                positiveKugouIdentity(base.text("audio_id"))
                    ?: return invalid(KugouAudioIdentityInvalidReason.BASE_AUDIO_ID_INVALID)
            } else null
            val albumId = if (base.has("album_id")) {
                positiveKugouIdentity(base.text("album_id"))
                    ?: return invalid(KugouAudioIdentityInvalidReason.BASE_ALBUM_ID_INVALID)
            } else null
            // Only explicit locator echoes are comparable to MixSongID. audio_id is independent.
            val locatorValues = buildList<String?> {
                for (objectWithLocator in listOf(row, base)) {
                    for (key in listOf("entity_id", "mixsongid", "mix_song_id", "MixSongID")) {
                        if (objectWithLocator.has(key)) add(objectWithLocator.text(key))
                    }
                }
            }
            if (locatorValues.isEmpty()) {
                observe(KugouAudioIdentityObservationCategory.LOCATOR_ABSENT)
            } else if (locatorValues.distinct().size > 1) {
                observe(KugouAudioIdentityObservationCategory.LOCATOR_FIELDS_CONFLICT)
                return invalid(KugouAudioIdentityInvalidReason.LOCATOR_FIELDS_CONFLICT)
            } else if (locatorValues.any { it != lookup.mixSongId }) {
                observe(KugouAudioIdentityObservationCategory.LOCATOR_CONFLICT)
                return invalid(KugouAudioIdentityInvalidReason.LOCATOR_CONFLICT)
            } else {
                observe(KugouAudioIdentityObservationCategory.LOCATOR_MATCH)
            }
            if (lookup.knownAlbumId != null && albumId != null && lookup.knownAlbumId != albumId) {
                observe(KugouAudioIdentityObservationCategory.BASE_ALBUM_ID_CONFLICT)
                return invalid(KugouAudioIdentityInvalidReason.BASE_ALBUM_ID_CONFLICT)
            }
            if (albumId == null) {
                observe(KugouAudioIdentityObservationCategory.BASE_ALBUM_ID_ABSENT)
            } else {
                observe(KugouAudioIdentityObservationCategory.BASE_ALBUM_ID_MATCH)
            }
            val albumInfo = when {
                !row.has("album_info") -> null
                row.get("album_info")?.isJsonObject == true -> row.getAsJsonObject("album_info")
                else -> return invalid(KugouAudioIdentityInvalidReason.ALBUM_INFO_INVALID)
            }
            val infoAlbumId = when {
                albumInfo?.has("album_id") != true -> null
                else -> positiveKugouIdentity(albumInfo.text("album_id"))
                    ?: return invalid(KugouAudioIdentityInvalidReason.ALBUM_INFO_INVALID)
            }
            if (infoAlbumId != null && (albumId != null && infoAlbumId != albumId ||
                    lookup.knownAlbumId != null && infoAlbumId != lookup.knownAlbumId)) {
                observe(KugouAudioIdentityObservationCategory.ALBUM_INFO_CONFLICT)
                return invalid(KugouAudioIdentityInvalidReason.ALBUM_INFO_CONFLICT)
            }
            if (infoAlbumId == null) {
                observe(KugouAudioIdentityObservationCategory.ALBUM_INFO_ABSENT)
            } else {
                observe(KugouAudioIdentityObservationCategory.ALBUM_INFO_MATCH)
            }
            // Standard/base hash remains a canonical identity anchor. Higher-tier hashes are
            // returned as provider observations so callers can qualify only the rendition they
            // are actually about to materialize. Legacy callers that explicitly provide an
            // expectedQualityHashes entry retain their existing same-tier fail-closed check.
            val audioInfo = when {
                !row.has("audio_info") -> null
                row.get("audio_info")?.isJsonObject == true -> row.getAsJsonObject("audio_info")
                else -> return invalid(KugouAudioIdentityInvalidReason.AUDIO_INFO_INVALID)
            }
            val hashFields = linkedMapOf(
                AudioQuality.Standard to listOf("hash", "hash_128"),
                AudioQuality.HighQuality to listOf("hash_320"),
                AudioQuality.SuperQuality to listOf("hash_flac"),
                AudioQuality.HiRes to listOf("hash_high"),
            )
            val observedQualityHashes = linkedMapOf<AudioQuality, String>()
            val malformedQualityHashes = mutableSetOf<AudioQuality>()
            val mismatchedQualityHashes = mutableSetOf<AudioQuality>()
            for ((quality, fields) in hashFields) {
                val presentFields = fields.filter { audioInfo?.has(it) == true }
                if (presentFields.isEmpty()) {
                    observe(hashObservation(quality, conflict = false, absent = true))
                    continue
                }
                for (key in presentFields) {
                    val hash = audioInfo?.text(key)?.takeIf(FILE_HASH::matches)
                    if (hash == null) {
                        if (quality == AudioQuality.Standard ||
                            (lookup.strictQualityHashes && quality in lookup.expectedQualityHashes) || quality == lookup.requiredQuality
                        ) return invalid(hashInvalidReason(quality))
                        malformedQualityHashes += quality
                        observe(hashInvalidObservation(quality))
                        continue
                    }
                    val expectedHash = lookup.expectedQualityHashes[quality]
                        ?: lookup.expectedStandardHash?.takeIf { quality == AudioQuality.Standard }
                    if (expectedHash != null && !hash.equals(expectedHash, ignoreCase = true)) {
                        observe(hashObservation(quality, conflict = true, absent = false))
                        if (quality == AudioQuality.Standard || lookup.strictQualityHashes || quality == lookup.requiredQuality) {
                            return invalid(hashConflictReason(quality))
                        }
                        mismatchedQualityHashes += quality
                    }
                    observedQualityHashes.putIfAbsent(quality, hash.lowercase())
                }
                if (quality !in malformedQualityHashes && quality !in mismatchedQualityHashes) {
                    observe(hashObservation(quality, conflict = false, absent = false))
                }
            }
            KugouAudioIdentityParseResult.Success(
                KugouAudioIdentity(
                    albumAudioId = albumAudioId,
                    audioId = audioId,
                    albumId = albumId ?: infoAlbumId,
                    observedQualityHashes = observedQualityHashes,
                    malformedQualityHashes = malformedQualityHashes,
                    mismatchedQualityHashes = mismatchedQualityHashes,
                ),
                observations.distinct(),
            )
        } catch (_: DuplicateAudioIdentityKeyException) {
            invalid(KugouAudioIdentityInvalidReason.DUPLICATE_KEY)
        } catch (_: AudioIdentityDepthException) {
            invalid(KugouAudioIdentityInvalidReason.DEPTH_INVALID)
        } catch (_: IOException) {
            invalid(KugouAudioIdentityInvalidReason.JSON_PARSE_INVALID)
        } catch (_: RuntimeException) {
            invalid(KugouAudioIdentityInvalidReason.JSON_PARSE_INVALID)
        }
    }

    /**
     * Debug evidence inspection for the already-received KMR response. It is deliberately
     * non-admitting: no value from this result is returned as a playable identity and the normal
     * parser's expectedStandardHash rejection remains authoritative.
     */
    internal fun inspectRelations(
        body: String,
        expectedStandardHash: String?,
        selectedPrivilegeAlbumAudioId: String?,
        requestedAlbumId: String?,
        requestedQuality: AudioQuality? = null,
        selectedPrivilegeRenditionHash: String? = null,
    ): KugouAudioIdentityRelationInspection {
        val unknown = KugouAudioIdentityRelationInspection(
            hydratedAlbumAudioIdPresent = KugouIdentityPresenceCategory.UNKNOWN,
            selectedPrivilegeAlbumAudioIdVsHydrated = KugouIdentityRelationCategory.UNKNOWN,
            standardHashVsBase = KugouIdentityRelationCategory.UNKNOWN,
            requestedAlbumVsHydrated = KugouIdentityRelationCategory.UNKNOWN,
            requestedQualityHashPresent = KugouIdentityPresenceCategory.UNKNOWN,
            requestedQualityHashVsSelectedPrivilege = KugouIdentityRelationCategory.UNKNOWN,
        )
        if (body.isEmpty() || body.length > MAX_RELATION_INSPECTION_CHARS) return unknown
        return runCatching {
            validateAudioIdentityJson(body)
            val root = JsonParser.parseString(body).takeIf(JsonElement::isJsonObject)?.asJsonObject
                ?: return@runCatching unknown
            if (root.text("status") != "1") return@runCatching unknown
            val rows = root.get("data")?.takeIf(JsonElement::isJsonArray)?.asJsonArray
                ?: return@runCatching unknown
            if (rows.size() != 1) return@runCatching unknown
            val row = rows[0].takeIf(JsonElement::isJsonObject)?.asJsonObject
                ?: return@runCatching unknown
            val base = row.get("base")?.takeIf(JsonElement::isJsonObject)?.asJsonObject
                ?: return@runCatching unknown
            val hydratedAlbumAudioId = base.closedPositiveId("album_audio_id")
            val baseAlbumId = base.closedPositiveId("album_id")
            val albumInfo = when {
                !row.has("album_info") -> null
                row.get("album_info")?.isJsonObject == true -> row.getAsJsonObject("album_info")
                else -> return@runCatching unknown
            }
            val infoAlbumId = albumInfo?.closedPositiveId("album_id") ?: ClosedStructuralValue.Missing
            val hydratedAlbumId = mergeConsistent(baseAlbumId, infoAlbumId)
            val audioInfo = when {
                !row.has("audio_info") -> null
                row.get("audio_info")?.isJsonObject == true -> row.getAsJsonObject("audio_info")
                else -> return@runCatching unknown
            }
            val standardHash = audioInfo?.closedHash("hash", "hash_128") ?: ClosedStructuralValue.Missing
            val requestedQualityHash = when (requestedQuality) {
                AudioQuality.Standard -> standardHash
                AudioQuality.HighQuality -> audioInfo?.closedHash("hash_320") ?: ClosedStructuralValue.Missing
                AudioQuality.SuperQuality -> audioInfo?.closedHash("hash_flac") ?: ClosedStructuralValue.Missing
                AudioQuality.HiRes -> audioInfo?.closedHash("hash_high") ?: ClosedStructuralValue.Missing
                AudioQuality.Unknown, null -> ClosedStructuralValue.Missing
            }
            KugouAudioIdentityRelationInspection(
                hydratedAlbumAudioIdPresent = hydratedAlbumAudioId.toPresence(),
                selectedPrivilegeAlbumAudioIdVsHydrated = compareClosed(
                    selectedPrivilegeAlbumAudioId.asExpectedPositiveId(), hydratedAlbumAudioId,
                ),
                standardHashVsBase = compareClosed(expectedStandardHash.asExpectedHash(), standardHash),
                requestedAlbumVsHydrated = compareClosed(
                    requestedAlbumId.asExpectedPositiveId(), hydratedAlbumId,
                ),
                requestedQualityHashPresent = requestedQualityHash.toPresence(),
                requestedQualityHashVsSelectedPrivilege = compareClosed(
                    selectedPrivilegeRenditionHash.asExpectedHash(), requestedQualityHash,
                ),
            )
        }.getOrElse { unknown }
    }

    private fun hashObservation(
        quality: AudioQuality,
        conflict: Boolean,
        absent: Boolean,
    ): KugouAudioIdentityObservationCategory = when (quality) {
        AudioQuality.Standard -> when {
            absent -> KugouAudioIdentityObservationCategory.STANDARD_HASH_ABSENT
            conflict -> KugouAudioIdentityObservationCategory.STANDARD_HASH_CONFLICT
            else -> KugouAudioIdentityObservationCategory.STANDARD_HASH_MATCH
        }
        AudioQuality.HighQuality -> when {
            absent -> KugouAudioIdentityObservationCategory.HQ_HASH_ABSENT
            conflict -> KugouAudioIdentityObservationCategory.HQ_HASH_CONFLICT
            else -> KugouAudioIdentityObservationCategory.HQ_HASH_MATCH
        }
        AudioQuality.SuperQuality -> when {
            absent -> KugouAudioIdentityObservationCategory.SQ_HASH_ABSENT
            conflict -> KugouAudioIdentityObservationCategory.SQ_HASH_CONFLICT
            else -> KugouAudioIdentityObservationCategory.SQ_HASH_MATCH
        }
        AudioQuality.HiRes -> when {
            absent -> KugouAudioIdentityObservationCategory.HIRES_HASH_ABSENT
            conflict -> KugouAudioIdentityObservationCategory.HIRES_HASH_CONFLICT
            else -> KugouAudioIdentityObservationCategory.HIRES_HASH_MATCH
        }
        AudioQuality.Unknown -> error("Unknown quality is not an identity hash tier.")
    }

    private fun hashInvalidObservation(quality: AudioQuality): KugouAudioIdentityObservationCategory = when (quality) {
        AudioQuality.HighQuality -> KugouAudioIdentityObservationCategory.HQ_HASH_INVALID
        AudioQuality.SuperQuality -> KugouAudioIdentityObservationCategory.SQ_HASH_INVALID
        AudioQuality.HiRes -> KugouAudioIdentityObservationCategory.HIRES_HASH_INVALID
        else -> error("Only high-tier malformed hashes are rendition-local.")
    }

    private fun hashInvalidReason(quality: AudioQuality): KugouAudioIdentityInvalidReason = when (quality) {
        AudioQuality.Standard -> KugouAudioIdentityInvalidReason.STANDARD_HASH_INVALID
        AudioQuality.HighQuality -> KugouAudioIdentityInvalidReason.HQ_HASH_INVALID
        AudioQuality.SuperQuality -> KugouAudioIdentityInvalidReason.SQ_HASH_INVALID
        AudioQuality.HiRes -> KugouAudioIdentityInvalidReason.HIRES_HASH_INVALID
        AudioQuality.Unknown -> error("Unknown quality is not an identity hash tier.")
    }

    private fun hashConflictReason(quality: AudioQuality): KugouAudioIdentityInvalidReason = when (quality) {
        AudioQuality.Standard -> KugouAudioIdentityInvalidReason.STANDARD_HASH_CONFLICT
        AudioQuality.HighQuality -> KugouAudioIdentityInvalidReason.HQ_HASH_CONFLICT
        AudioQuality.SuperQuality -> KugouAudioIdentityInvalidReason.SQ_HASH_CONFLICT
        AudioQuality.HiRes -> KugouAudioIdentityInvalidReason.HIRES_HASH_CONFLICT
        AudioQuality.Unknown -> error("Unknown quality is not an identity hash tier.")
    }

    private companion object {
        const val MAX_RELATION_INSPECTION_CHARS = 262_144
    }
}

private sealed interface ClosedStructuralValue {
    data object Missing : ClosedStructuralValue
    data object Invalid : ClosedStructuralValue
    data class Value(val value: String) : ClosedStructuralValue
}

private fun JsonObject.closedPositiveId(key: String): ClosedStructuralValue = when {
    !has(key) -> ClosedStructuralValue.Missing
    else -> text(key)?.takeIf(POSITIVE_ID::matches)
        ?.let(ClosedStructuralValue::Value)
        ?: ClosedStructuralValue.Invalid
}

private fun JsonObject.closedHash(vararg keys: String): ClosedStructuralValue {
    val present = keys.filter(::has)
    if (present.isEmpty()) return ClosedStructuralValue.Missing
    val values = present.map { key ->
        text(key)?.takeIf(FILE_HASH::matches)?.lowercase() ?: return ClosedStructuralValue.Invalid
    }
    return if (values.distinct().size == 1) {
        ClosedStructuralValue.Value(values.first())
    } else {
        ClosedStructuralValue.Invalid
    }
}

private fun String?.asExpectedPositiveId(): ClosedStructuralValue = when {
    this == null -> ClosedStructuralValue.Missing
    POSITIVE_ID.matches(this) -> ClosedStructuralValue.Value(this)
    else -> ClosedStructuralValue.Invalid
}

private fun String?.asExpectedHash(): ClosedStructuralValue = when {
    this == null -> ClosedStructuralValue.Missing
    FILE_HASH.matches(this) -> ClosedStructuralValue.Value(lowercase())
    else -> ClosedStructuralValue.Invalid
}

private fun compareClosed(
    expected: ClosedStructuralValue,
    actual: ClosedStructuralValue,
): KugouIdentityRelationCategory = when {
    expected is ClosedStructuralValue.Invalid || actual is ClosedStructuralValue.Invalid ->
        KugouIdentityRelationCategory.UNKNOWN
    expected is ClosedStructuralValue.Missing || actual is ClosedStructuralValue.Missing ->
        KugouIdentityRelationCategory.MISSING
    (expected as ClosedStructuralValue.Value).value == (actual as ClosedStructuralValue.Value).value ->
        KugouIdentityRelationCategory.SAME
    else -> KugouIdentityRelationCategory.DIFFERENT
}

private fun ClosedStructuralValue.toPresence(): KugouIdentityPresenceCategory = when (this) {
    is ClosedStructuralValue.Value -> KugouIdentityPresenceCategory.TRUE
    ClosedStructuralValue.Missing -> KugouIdentityPresenceCategory.FALSE
    ClosedStructuralValue.Invalid -> KugouIdentityPresenceCategory.UNKNOWN
}

private fun mergeConsistent(
    first: ClosedStructuralValue,
    second: ClosedStructuralValue,
): ClosedStructuralValue = when {
    first is ClosedStructuralValue.Invalid || second is ClosedStructuralValue.Invalid -> ClosedStructuralValue.Invalid
    first is ClosedStructuralValue.Missing -> second
    second is ClosedStructuralValue.Missing -> first
    (first as ClosedStructuralValue.Value).value == (second as ClosedStructuralValue.Value).value -> first
    else -> ClosedStructuralValue.Invalid
}

/** Reject duplicate keys before the JSON tree can silently discard contradictory identity evidence. */
private fun validateAudioIdentityJson(body: String) {
    fun value(reader: JsonReader, depth: Int) {
        if (depth > 64) throw AudioIdentityDepthException()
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
private class AudioIdentityDepthException : IllegalArgumentException()

private fun JsonObject.text(key: String): String? = get(key)?.takeIf {
    it.isJsonPrimitive && !it.asJsonPrimitive.isBoolean
}?.asString
