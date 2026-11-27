package com.wenking.samoyedmusic.data.remote.kugou.liteaudio

import com.google.gson.Strictness
import com.google.gson.stream.JsonReader
import com.google.gson.stream.JsonToken
import com.wenking.samoyedmusic.diagnostics.LiteCdCampaignDiagnostics
import java.io.StringReader
import java.nio.ByteBuffer
import java.nio.charset.CodingErrorAction

internal sealed interface KugouLiteAudioSourceOutcome {
    data class Playable(
        val uri: String,
        val bitRate: Int,
        val timeLengthSeconds: Int,
        val fileSizeBytes: Long,
    ) : KugouLiteAudioSourceOutcome

    data object ResourceRedirect : KugouLiteAudioSourceOutcome
    data object Paywall : KugouLiteAudioSourceOutcome
    data object VerificationRequired : KugouLiteAudioSourceOutcome
    data object Unauthorized : KugouLiteAudioSourceOutcome
    data object RateLimited : KugouLiteAudioSourceOutcome
    data class ProviderHttpFailure(val statusCode: Int) : KugouLiteAudioSourceOutcome
    data object SourceMissing : KugouLiteAudioSourceOutcome
    data object AuthenticatedFreeListenRequired : KugouLiteAudioSourceOutcome
    data object InvalidResponse : KugouLiteAudioSourceOutcome
    data object Unavailable : KugouLiteAudioSourceOutcome
}

internal enum class KugouLiteFreeAdmissionClass {
    HTTP_200, HTTP_AUTH_DENIED, HTTP_OTHER_2XX, HTTP_OTHER,
    JSON_ROOT_VALID, JSON_ROOT_INVALID,
    STATUS_0, STATUS_1, STATUS_2, STATUS_OTHER, STATUS_MISSING, STATUS_INVALID_TYPE,
    ERROR_NONE, ERROR_ZERO, ERROR_NONZERO, ERROR_CONFLICTING, ERROR_INVALID_TYPE,
    URL_MISSING, URL_ARRAY, URL_INVALID_TYPE,
    URL_ZERO, URL_ONE_TO_FOUR, URL_MANY, URL_CARDINALITY_NOT_ARRAY,
    FAIL_PROCESS_MISSING, FAIL_PROCESS_ARRAY, FAIL_PROCESS_INVALID_TYPE,
    FAIL_PROCESS_NONE, FAIL_PROCESS_PKG_BUY, FAIL_PROCESS_OTHER, FAIL_PROCESS_INVALID_MEMBERS,
    PRIV_STATUS_ONE, PRIV_STATUS_ZERO, PRIV_STATUS_OTHER, PRIV_STATUS_MISSING, PRIV_STATUS_INVALID_TYPE,
    HASH_PRESENT, HASH_MISSING, HASH_INVALID_TYPE,
    HASH_MATCH, HASH_MISMATCH, HASH_NOT_COMPARABLE,
    STD_HASH_PRESENT, STD_HASH_MISSING, STD_HASH_INVALID_TYPE,
    STD_HASH_MATCH, STD_HASH_MISMATCH, STD_HASH_NOT_COMPARABLE,
    EXT_MP3, EXT_OGG, EXT_OTHER, EXT_MISSING, EXT_INVALID_TYPE,
    BITRATE_128, BITRATE_OTHER, BITRATE_MISSING, BITRATE_INVALID_TYPE,
    RIGHTS_FREE, RIGHTS_VIP, RIGHTS_VERIFICATION, RIGHTS_UNAUTHORIZED, RIGHTS_SOURCE_MISSING, RIGHTS_UNKNOWN,
    FINAL_PLAYABLE, FINAL_PAYWALL, FINAL_VERIFICATION_REQUIRED, FINAL_UNAUTHORIZED,
    FINAL_HTTP_INVALID, FINAL_EXPECTED_HASH_INVALID, FINAL_UTF8_INVALID, FINAL_JSON_INVALID,
    FINAL_STATUS_INVALID, FINAL_STATUS_UNAVAILABLE, FINAL_BUSINESS_ERROR,
    FINAL_URL_SHAPE_INVALID, FINAL_URL_CARDINALITY_INVALID, FINAL_URL_ITEM_INVALID,
    FINAL_FAIL_PROCESS_INVALID, FINAL_SOURCE_MISSING, FINAL_URI_REJECTED,
    FINAL_RESOURCE_FIELDS_INVALID, FINAL_RESOURCE_REDIRECT, FINAL_AUTH_THROUGH_INVALID, FINAL_UNEXPECTED_FAIL_PROCESS,
}

internal data class KugouLiteAudioAdmissionInspection(
    val outcome: KugouLiteAudioSourceOutcome,
    val httpStatusClass: KugouLiteFreeAdmissionClass,
    val jsonRootValidity: KugouLiteFreeAdmissionClass,
    val statusClass: KugouLiteFreeAdmissionClass,
    val errorCodeClass: KugouLiteFreeAdmissionClass,
    val urlFieldShape: KugouLiteFreeAdmissionClass,
    val urlCardinality: KugouLiteFreeAdmissionClass,
    val failProcessShape: KugouLiteFreeAdmissionClass,
    val failProcessCategory: KugouLiteFreeAdmissionClass,
    val privStatusClass: KugouLiteFreeAdmissionClass,
    val hashPresence: KugouLiteFreeAdmissionClass,
    val hashMatchClass: KugouLiteFreeAdmissionClass,
    val standardHashPresence: KugouLiteFreeAdmissionClass,
    val standardHashMatchClass: KugouLiteFreeAdmissionClass,
    val extClass: KugouLiteFreeAdmissionClass,
    val bitRateClass: KugouLiteFreeAdmissionClass,
    val resourceRightsCategory: KugouLiteFreeAdmissionClass,
    val finalAdmissionReason: KugouLiteFreeAdmissionClass,
    internal val returnedHashForCorrelation: String?,
    internal val returnedStandardHashForCorrelation: String?,
)

/**
 * Strict R16 admission for the independently proven Lite /v5/url full128 response family.
 * Unknown metadata is tolerated, but duplicate keys, malformed UTF-8/JSON, non-canonical
 * numerics, identity mismatches and unqualified source URLs fail closed.
 */
internal object KugouLiteAudioSourceAdmission {
    const val RESPONSE_CAP_BYTES = 65_536

    fun admit(
        httpStatus: Int,
        body: ByteArray,
        expectedHash: String,
        uriPolicy: (String) -> Boolean = String::isRestrictedLiteAudioUri,
    ): KugouLiteAudioSourceOutcome = inspect(httpStatus, body, expectedHash, uriPolicy).outcome

    fun inspect(
        httpStatus: Int,
        body: ByteArray,
        expectedHash: String,
        uriPolicy: (String) -> Boolean = String::isRestrictedLiteAudioUri,
    ): KugouLiteAudioAdmissionInspection {
        val httpClass = when (httpStatus) {
            200 -> KugouLiteFreeAdmissionClass.HTTP_200
            401, 403 -> KugouLiteFreeAdmissionClass.HTTP_AUTH_DENIED
            in 201..299 -> KugouLiteFreeAdmissionClass.HTTP_OTHER_2XX
            else -> KugouLiteFreeAdmissionClass.HTTP_OTHER
        }
        var jsonClass = KugouLiteFreeAdmissionClass.JSON_ROOT_INVALID
        var statusClass = KugouLiteFreeAdmissionClass.STATUS_MISSING
        var errorClass = KugouLiteFreeAdmissionClass.ERROR_NONE
        var urlShape = KugouLiteFreeAdmissionClass.URL_MISSING
        var urlCardinality = KugouLiteFreeAdmissionClass.URL_CARDINALITY_NOT_ARRAY
        var failShape = KugouLiteFreeAdmissionClass.FAIL_PROCESS_MISSING
        var failCategory = KugouLiteFreeAdmissionClass.FAIL_PROCESS_NONE
        var privClass = KugouLiteFreeAdmissionClass.PRIV_STATUS_MISSING
        var hashPresence = KugouLiteFreeAdmissionClass.HASH_MISSING
        var hashMatch = KugouLiteFreeAdmissionClass.HASH_NOT_COMPARABLE
        var standardHashPresence = KugouLiteFreeAdmissionClass.STD_HASH_MISSING
        var standardHashMatch = KugouLiteFreeAdmissionClass.STD_HASH_NOT_COMPARABLE
        var extClass = KugouLiteFreeAdmissionClass.EXT_MISSING
        var bitRateClass = KugouLiteFreeAdmissionClass.BITRATE_MISSING
        var returnedHashForCorrelation: String? = null
        var returnedStandardHashForCorrelation: String? = null

        fun finish(
            outcome: KugouLiteAudioSourceOutcome,
            finalReason: KugouLiteFreeAdmissionClass,
            rights: KugouLiteFreeAdmissionClass = KugouLiteFreeAdmissionClass.RIGHTS_UNKNOWN,
        ) = KugouLiteAudioAdmissionInspection(
            outcome = outcome,
            httpStatusClass = httpClass,
            jsonRootValidity = jsonClass,
            statusClass = statusClass,
            errorCodeClass = errorClass,
            urlFieldShape = urlShape,
            urlCardinality = urlCardinality,
            failProcessShape = failShape,
            failProcessCategory = failCategory,
            privStatusClass = privClass,
            hashPresence = hashPresence,
            hashMatchClass = hashMatch,
            standardHashPresence = standardHashPresence,
            standardHashMatchClass = standardHashMatch,
            extClass = extClass,
            bitRateClass = bitRateClass,
            resourceRightsCategory = rights,
            finalAdmissionReason = finalReason,
            returnedHashForCorrelation = returnedHashForCorrelation,
            returnedStandardHashForCorrelation = returnedStandardHashForCorrelation,
        )

        if (httpStatus == 401 || httpStatus == 403) {
            return finish(
                KugouLiteAudioSourceOutcome.Unauthorized,
                KugouLiteFreeAdmissionClass.FINAL_UNAUTHORIZED,
                KugouLiteFreeAdmissionClass.RIGHTS_UNAUTHORIZED,
            )
        }
        if (httpStatus == 429) {
            return finish(
                KugouLiteAudioSourceOutcome.RateLimited,
                KugouLiteFreeAdmissionClass.FINAL_HTTP_INVALID,
            )
        }
        if (httpStatus !in 200..299) {
            return finish(
                KugouLiteAudioSourceOutcome.ProviderHttpFailure(httpStatus),
                KugouLiteFreeAdmissionClass.FINAL_HTTP_INVALID,
            )
        }
        if (httpStatus != 200 || body.isEmpty() || body.size > RESPONSE_CAP_BYTES) {
            return finish(
                KugouLiteAudioSourceOutcome.InvalidResponse,
                KugouLiteFreeAdmissionClass.FINAL_HTTP_INVALID,
            )
        }
        if (!expectedHash.matches(Regex("[0-9a-fA-F]{32}"))) {
            return finish(
                KugouLiteAudioSourceOutcome.InvalidResponse,
                KugouLiteFreeAdmissionClass.FINAL_EXPECTED_HASH_INVALID,
            )
        }
        val decoded = try {
            Charsets.UTF_8.newDecoder()
                .onMalformedInput(CodingErrorAction.REPORT)
                .onUnmappableCharacter(CodingErrorAction.REPORT)
                .decode(ByteBuffer.wrap(body))
                .toString()
        } catch (_: Exception) {
            return finish(KugouLiteAudioSourceOutcome.InvalidResponse, KugouLiteFreeAdmissionClass.FINAL_UTF8_INVALID)
        }
        val root = runCatching { parseStrictRoot(decoded) }.getOrNull()
            ?: return finish(KugouLiteAudioSourceOutcome.InvalidResponse, KugouLiteFreeAdmissionClass.FINAL_JSON_INVALID)
        jsonClass = KugouLiteFreeAdmissionClass.JSON_ROOT_VALID

        statusClass = root.classifyInt(
            "status",
            zero = KugouLiteFreeAdmissionClass.STATUS_0,
            one = KugouLiteFreeAdmissionClass.STATUS_1,
            two = KugouLiteFreeAdmissionClass.STATUS_2,
            other = KugouLiteFreeAdmissionClass.STATUS_OTHER,
            missing = KugouLiteFreeAdmissionClass.STATUS_MISSING,
            invalid = KugouLiteFreeAdmissionClass.STATUS_INVALID_TYPE,
        )
        errorClass = root.classifyBusinessErrors()
        urlShape = root.classifyArrayShape("url", KugouLiteFreeAdmissionClass.URL_MISSING, KugouLiteFreeAdmissionClass.URL_ARRAY, KugouLiteFreeAdmissionClass.URL_INVALID_TYPE)
        urlCardinality = root.classifyArrayCardinality("url")
        failShape = root.classifyArrayShape(
            "fail_process",
            KugouLiteFreeAdmissionClass.FAIL_PROCESS_MISSING,
            KugouLiteFreeAdmissionClass.FAIL_PROCESS_ARRAY,
            KugouLiteFreeAdmissionClass.FAIL_PROCESS_INVALID_TYPE,
        )
        failCategory = root.classifyFailProcess()
        privClass = root.classifyInt(
            "priv_status",
            zero = KugouLiteFreeAdmissionClass.PRIV_STATUS_ZERO,
            one = KugouLiteFreeAdmissionClass.PRIV_STATUS_ONE,
            two = KugouLiteFreeAdmissionClass.PRIV_STATUS_OTHER,
            other = KugouLiteFreeAdmissionClass.PRIV_STATUS_OTHER,
            missing = KugouLiteFreeAdmissionClass.PRIV_STATUS_MISSING,
            invalid = KugouLiteFreeAdmissionClass.PRIV_STATUS_INVALID_TYPE,
        )
        hashPresence = when (val hash = root.fields["hash"]) {
            null -> KugouLiteFreeAdmissionClass.HASH_MISSING
            is LiteJson.StringValue -> KugouLiteFreeAdmissionClass.HASH_PRESENT
            else -> KugouLiteFreeAdmissionClass.HASH_INVALID_TYPE
        }
        hashMatch = when (val hash = root.fields["hash"]) {
            is LiteJson.StringValue -> if (hash.value.equals(expectedHash, ignoreCase = true)) {
                KugouLiteFreeAdmissionClass.HASH_MATCH
            } else {
                KugouLiteFreeAdmissionClass.HASH_MISMATCH
            }
            else -> KugouLiteFreeAdmissionClass.HASH_NOT_COMPARABLE
        }
        returnedHashForCorrelation = (root.fields["hash"] as? LiteJson.StringValue)
            ?.value
            ?.takeIf { it.matches(Regex("[0-9a-fA-F]{32}")) }
            ?.lowercase()
        standardHashPresence = when (val standardHash = root.fields["std_hash"]) {
            null -> KugouLiteFreeAdmissionClass.STD_HASH_MISSING
            is LiteJson.StringValue -> if (standardHash.value.matches(Regex("[0-9a-fA-F]{32}"))) {
                KugouLiteFreeAdmissionClass.STD_HASH_PRESENT
            } else {
                KugouLiteFreeAdmissionClass.STD_HASH_INVALID_TYPE
            }
            else -> KugouLiteFreeAdmissionClass.STD_HASH_INVALID_TYPE
        }
        standardHashMatch = when (val standardHash = root.fields["std_hash"]) {
            is LiteJson.StringValue -> when {
                !standardHash.value.matches(Regex("[0-9a-fA-F]{32}")) ->
                    KugouLiteFreeAdmissionClass.STD_HASH_NOT_COMPARABLE
                standardHash.value.equals(expectedHash, ignoreCase = true) ->
                    KugouLiteFreeAdmissionClass.STD_HASH_MATCH
                else -> KugouLiteFreeAdmissionClass.STD_HASH_MISMATCH
            }
            else -> KugouLiteFreeAdmissionClass.STD_HASH_NOT_COMPARABLE
        }
        returnedStandardHashForCorrelation = (root.fields["std_hash"] as? LiteJson.StringValue)
            ?.value
            ?.takeIf { it.matches(Regex("[0-9a-fA-F]{32}")) }
            ?.lowercase()
        extClass = when (val ext = root.fields["extName"]) {
            null -> KugouLiteFreeAdmissionClass.EXT_MISSING
            is LiteJson.StringValue -> when (ext.value.lowercase()) {
                "mp3" -> KugouLiteFreeAdmissionClass.EXT_MP3
                "ogg" -> KugouLiteFreeAdmissionClass.EXT_OGG
                else -> KugouLiteFreeAdmissionClass.EXT_OTHER
            }
            else -> KugouLiteFreeAdmissionClass.EXT_INVALID_TYPE
        }
        bitRateClass = when (val bitRate = root.fields["bitRate"]) {
            null -> KugouLiteFreeAdmissionClass.BITRATE_MISSING
            !is LiteJson.NumberValue -> KugouLiteFreeAdmissionClass.BITRATE_INVALID_TYPE
            else -> when (
                bitRate.raw
                    .takeIf { it.matches(Regex("-?(0|[1-9][0-9]*)")) }
                    ?.toIntOrNull()
            ) {
                null -> KugouLiteFreeAdmissionClass.BITRATE_INVALID_TYPE
                128_000 -> KugouLiteFreeAdmissionClass.BITRATE_128
                else -> KugouLiteFreeAdmissionClass.BITRATE_OTHER
            }
        }

        val status = root.strictInt("status")
            ?: return finish(KugouLiteAudioSourceOutcome.InvalidResponse, KugouLiteFreeAdmissionClass.FINAL_STATUS_INVALID)
        if (errorClass == KugouLiteFreeAdmissionClass.ERROR_INVALID_TYPE ||
            errorClass == KugouLiteFreeAdmissionClass.ERROR_CONFLICTING
        ) {
            return finish(KugouLiteAudioSourceOutcome.InvalidResponse, KugouLiteFreeAdmissionClass.FINAL_BUSINESS_ERROR)
        }
        val errorCodes = listOf("errcode", "error_code", "err_code").mapNotNull(root::strictInt)

        if (status == 0 && errorCodes.any { it == 20028 }) {
            return finish(
                KugouLiteAudioSourceOutcome.VerificationRequired,
                KugouLiteFreeAdmissionClass.FINAL_VERIFICATION_REQUIRED,
                KugouLiteFreeAdmissionClass.RIGHTS_VERIFICATION,
            )
        }
        if (status == 2) {
            if (errorCodes.any { it != 0 }) {
                return finish(KugouLiteAudioSourceOutcome.InvalidResponse, KugouLiteFreeAdmissionClass.FINAL_BUSINESS_ERROR)
            }
            if (urlShape == KugouLiteFreeAdmissionClass.URL_INVALID_TYPE) {
                return finish(KugouLiteAudioSourceOutcome.InvalidResponse, KugouLiteFreeAdmissionClass.FINAL_URL_SHAPE_INVALID)
            }
            val urls = root.array("url")
            if (urls != null && urls.values.isNotEmpty()) {
                return finish(KugouLiteAudioSourceOutcome.InvalidResponse, KugouLiteFreeAdmissionClass.FINAL_URL_CARDINALITY_INVALID)
            }
            if (failShape != KugouLiteFreeAdmissionClass.FAIL_PROCESS_ARRAY ||
                failCategory == KugouLiteFreeAdmissionClass.FAIL_PROCESS_INVALID_MEMBERS
            ) {
                return finish(KugouLiteAudioSourceOutcome.InvalidResponse, KugouLiteFreeAdmissionClass.FINAL_FAIL_PROCESS_INVALID)
            }
            val fail = root.array("fail_process")!!.values.map { (it as LiteJson.StringValue).value }
            val knownPurchaseRestriction =
                "buy" in fail && fail.all { it == "pkg" || it == "buy" }
            return if (knownPurchaseRestriction) {
                finish(
                    KugouLiteAudioSourceOutcome.Paywall,
                    KugouLiteFreeAdmissionClass.FINAL_PAYWALL,
                    KugouLiteFreeAdmissionClass.RIGHTS_VIP,
                )
            } else {
                finish(KugouLiteAudioSourceOutcome.InvalidResponse, KugouLiteFreeAdmissionClass.FINAL_FAIL_PROCESS_INVALID)
            }
        }
        if (status == 3 && errorCodes.none { it != 0 }) {
            if (urlShape == KugouLiteFreeAdmissionClass.URL_INVALID_TYPE) {
                return finish(KugouLiteAudioSourceOutcome.InvalidResponse, KugouLiteFreeAdmissionClass.FINAL_URL_SHAPE_INVALID)
            }
            val statusThreeUrls = root.array("url")?.values
            if (statusThreeUrls != null && statusThreeUrls.any { it !is LiteJson.StringValue }) {
                return finish(KugouLiteAudioSourceOutcome.InvalidResponse, KugouLiteFreeAdmissionClass.FINAL_URL_ITEM_INVALID)
            }
            fun malformedProtectedHash(name: String): Boolean = when (val field = root.fields[name]) {
                null -> false
                is LiteJson.StringValue -> !field.value.matches(Regex("[0-9a-fA-F]{32}"))
                else -> true
            }
            if (malformedProtectedHash("hash") || malformedProtectedHash("std_hash")) {
                return finish(KugouLiteAudioSourceOutcome.InvalidResponse, KugouLiteFreeAdmissionClass.FINAL_RESOURCE_FIELDS_INVALID)
            }
            if (root.fields.containsKey("fail_process") &&
                (failShape != KugouLiteFreeAdmissionClass.FAIL_PROCESS_ARRAY ||
                    failCategory == KugouLiteFreeAdmissionClass.FAIL_PROCESS_INVALID_MEMBERS)
            ) {
                return finish(KugouLiteAudioSourceOutcome.InvalidResponse, KugouLiteFreeAdmissionClass.FINAL_FAIL_PROCESS_INVALID)
            }
            LiteCdCampaignDiagnostics.freeUnavailableStatus(status, errorCodes)
            return finish(
                KugouLiteAudioSourceOutcome.AuthenticatedFreeListenRequired,
                KugouLiteFreeAdmissionClass.FINAL_STATUS_UNAVAILABLE,
            )
        }
        if (status != 1) {
            LiteCdCampaignDiagnostics.freeUnavailableStatus(status, errorCodes)
            return finish(KugouLiteAudioSourceOutcome.Unavailable, KugouLiteFreeAdmissionClass.FINAL_STATUS_UNAVAILABLE)
        }
        if (errorCodes.any { it != 0 }) {
            return finish(KugouLiteAudioSourceOutcome.InvalidResponse, KugouLiteFreeAdmissionClass.FINAL_BUSINESS_ERROR)
        }

        if (urlShape == KugouLiteFreeAdmissionClass.URL_INVALID_TYPE) {
            return finish(KugouLiteAudioSourceOutcome.InvalidResponse, KugouLiteFreeAdmissionClass.FINAL_URL_SHAPE_INVALID)
        }
        val urlValues = root.array("url")?.values ?: return finish(
            KugouLiteAudioSourceOutcome.SourceMissing,
            KugouLiteFreeAdmissionClass.FINAL_SOURCE_MISSING,
            KugouLiteFreeAdmissionClass.RIGHTS_SOURCE_MISSING,
        )
        if (urlValues.isEmpty()) return finish(
            KugouLiteAudioSourceOutcome.SourceMissing,
            KugouLiteFreeAdmissionClass.FINAL_SOURCE_MISSING,
            KugouLiteFreeAdmissionClass.RIGHTS_SOURCE_MISSING,
        )
        val stringUrls = urlValues.map {
            (it as? LiteJson.StringValue)?.value
                ?: return finish(KugouLiteAudioSourceOutcome.InvalidResponse, KugouLiteFreeAdmissionClass.FINAL_URL_ITEM_INVALID)
        }
        val urls = stringUrls.filter(uriPolicy)
        if (urls.isEmpty()) {
            return finish(KugouLiteAudioSourceOutcome.InvalidResponse, KugouLiteFreeAdmissionClass.FINAL_URI_REJECTED)
        }
        // Bitrate and extName are format hints, not authorization or song identity.
        // Reject invalid rights/negative duration or size, while allowing optional metadata
        // and letting the media extractor determine playability of authorized bytes.
        val rawTimeLength = root.fields["timeLength"]
        val parsedTimeLength = when (rawTimeLength) {
            null, LiteJson.NullValue -> 0
            else -> root.strictInt("timeLength")?.takeIf { it > 0 }
                ?: return finish(KugouLiteAudioSourceOutcome.InvalidResponse, KugouLiteFreeAdmissionClass.FINAL_RESOURCE_FIELDS_INVALID)
        }
        val rawFileSize = root.fields["fileSize"]
        val parsedFileSize = when (rawFileSize) {
            null, LiteJson.NullValue -> 0L
            else -> root.strictLong("fileSize")?.takeIf { it > 0L }
                ?: return finish(KugouLiteAudioSourceOutcome.InvalidResponse, KugouLiteFreeAdmissionClass.FINAL_RESOURCE_FIELDS_INVALID)
        }
        if (root.strictInt("priv_status") != 1) {
            return finish(KugouLiteAudioSourceOutcome.InvalidResponse, KugouLiteFreeAdmissionClass.FINAL_RESOURCE_FIELDS_INVALID)
        }
        root.array("auth_through")?.let {
            if (it.values.isNotEmpty()) {
                return finish(KugouLiteAudioSourceOutcome.InvalidResponse, KugouLiteFreeAdmissionClass.FINAL_AUTH_THROUGH_INVALID)
            }
        }
        if (root.fields.containsKey("fail_process")) {
            if (failShape != KugouLiteFreeAdmissionClass.FAIL_PROCESS_ARRAY ||
                failCategory == KugouLiteFreeAdmissionClass.FAIL_PROCESS_INVALID_MEMBERS
            ) {
                return finish(KugouLiteAudioSourceOutcome.InvalidResponse, KugouLiteFreeAdmissionClass.FINAL_FAIL_PROCESS_INVALID)
            }
            val fail = root.array("fail_process")!!.values.map { (it as LiteJson.StringValue).value }
            if (fail.isNotEmpty()) {
                return if ("buy" in fail && fail.all { it == "pkg" || it == "buy" }) {
                    finish(
                        KugouLiteAudioSourceOutcome.Paywall,
                        KugouLiteFreeAdmissionClass.FINAL_PAYWALL,
                        KugouLiteFreeAdmissionClass.RIGHTS_VIP,
                    )
                } else {
                    finish(KugouLiteAudioSourceOutcome.InvalidResponse, KugouLiteFreeAdmissionClass.FINAL_UNEXPECTED_FAIL_PROCESS)
                }
            }
        }

        val returnedHash = root.string("hash")
        val returnedStandardHash = root.string("std_hash")
        val hasValidReturnedHash = returnedHash.equals(expectedHash, ignoreCase = true)
        val hasConflictingStandardHash =
            returnedStandardHash != null && !returnedStandardHash.equals(expectedHash, ignoreCase = true)
        val exactHashEcho = hasValidReturnedHash && !hasConflictingStandardHash
        if (!exactHashEcho) {
            val redirectShape =
                returnedHash?.matches(Regex("[0-9a-fA-F]{32}")) == true &&
                    !returnedHash.equals(expectedHash, ignoreCase = true) &&
                    (returnedStandardHash == null || returnedStandardHash.equals(returnedHash, ignoreCase = true)) &&
                    !root.fields.containsKey("hash_offset")
            return if (redirectShape) {
                finish(
                    KugouLiteAudioSourceOutcome.ResourceRedirect,
                    KugouLiteFreeAdmissionClass.FINAL_RESOURCE_REDIRECT,
                )
            } else {
                finish(
                    KugouLiteAudioSourceOutcome.InvalidResponse,
                    KugouLiteFreeAdmissionClass.FINAL_RESOURCE_FIELDS_INVALID,
                )
            }
        }

        return finish(
            KugouLiteAudioSourceOutcome.Playable(
                uri = urls.first(),
                bitRate = root.strictInt("bitRate")?.takeIf { it > 0 } ?: 128_000,
                timeLengthSeconds = parsedTimeLength,
                fileSizeBytes = parsedFileSize,
            ),
            KugouLiteFreeAdmissionClass.FINAL_PLAYABLE,
            KugouLiteFreeAdmissionClass.RIGHTS_FREE,
        )
    }
}

private sealed interface LiteJson {
    data class ObjectValue(val fields: Map<String, LiteJson>) : LiteJson
    data class ArrayValue(val values: List<LiteJson>) : LiteJson
    data class StringValue(val value: String) : LiteJson
    data class NumberValue(val raw: String) : LiteJson
    data class BooleanValue(val value: Boolean) : LiteJson
    data object NullValue : LiteJson
}

private fun parseStrictRoot(text: String): LiteJson.ObjectValue {
    var nodes = 0
    fun read(reader: JsonReader, depth: Int): LiteJson {
        require(++nodes <= 4096 && depth <= 32)
        return when (reader.peek()) {
            JsonToken.BEGIN_OBJECT -> {
                reader.beginObject()
                val fields = linkedMapOf<String, LiteJson>()
                while (reader.hasNext()) {
                    val name = reader.nextName()
                    require(!fields.containsKey(name)) { "Duplicate key" }
                    fields[name] = read(reader, depth + 1)
                }
                reader.endObject()
                LiteJson.ObjectValue(fields)
            }
            JsonToken.BEGIN_ARRAY -> {
                reader.beginArray()
                val values = mutableListOf<LiteJson>()
                while (reader.hasNext()) values += read(reader, depth + 1)
                reader.endArray()
                LiteJson.ArrayValue(values)
            }
            JsonToken.STRING -> LiteJson.StringValue(reader.nextString())
            JsonToken.NUMBER -> LiteJson.NumberValue(reader.nextString())
            JsonToken.BOOLEAN -> LiteJson.BooleanValue(reader.nextBoolean())
            JsonToken.NULL -> { reader.nextNull(); LiteJson.NullValue }
            else -> error("Unsupported JSON token")
        }
    }
    return JsonReader(StringReader(text)).use { reader ->
        reader.strictness = Strictness.STRICT
        val parsed = read(reader, 0)
        require(reader.peek() == JsonToken.END_DOCUMENT)
        parsed as? LiteJson.ObjectValue ?: error("Root must be an object")
    }
}

private fun LiteJson.ObjectValue.strictInt(name: String): Int? =
    (fields[name] as? LiteJson.NumberValue)?.raw
        ?.takeIf { it.matches(Regex("-?(0|[1-9][0-9]*)")) }
        ?.toIntOrNull()

private fun LiteJson.ObjectValue.strictLong(name: String): Long? =
    (fields[name] as? LiteJson.NumberValue)?.raw
        ?.takeIf { it.matches(Regex("-?(0|[1-9][0-9]*)")) }
        ?.toLongOrNull()

private fun LiteJson.ObjectValue.string(name: String): String? =
    (fields[name] as? LiteJson.StringValue)?.value

private fun LiteJson.ObjectValue.array(name: String): LiteJson.ArrayValue? =
    fields[name] as? LiteJson.ArrayValue

private fun LiteJson.ObjectValue.classifyInt(
    name: String,
    zero: KugouLiteFreeAdmissionClass,
    one: KugouLiteFreeAdmissionClass,
    two: KugouLiteFreeAdmissionClass,
    other: KugouLiteFreeAdmissionClass,
    missing: KugouLiteFreeAdmissionClass,
    invalid: KugouLiteFreeAdmissionClass,
): KugouLiteFreeAdmissionClass = when (val value = fields[name]) {
    null -> missing
    !is LiteJson.NumberValue -> invalid
    else -> when (value.raw.takeIf { it.matches(Regex("-?(0|[1-9][0-9]*)")) }?.toIntOrNull()) {
        null -> invalid
        0 -> zero
        1 -> one
        2 -> two
        else -> other
    }
}

private fun LiteJson.ObjectValue.classifyBusinessErrors(): KugouLiteFreeAdmissionClass {
    val names = listOf("errcode", "error_code", "err_code")
    val present = names.filter(fields::containsKey)
    if (present.isEmpty()) return KugouLiteFreeAdmissionClass.ERROR_NONE
    val values = present.map { name ->
        val node = fields.getValue(name)
        if (node !is LiteJson.NumberValue) return KugouLiteFreeAdmissionClass.ERROR_INVALID_TYPE
        node.raw.takeIf { it.matches(Regex("-?(0|[1-9][0-9]*)")) }?.toIntOrNull()
            ?: return KugouLiteFreeAdmissionClass.ERROR_INVALID_TYPE
    }
    if (values.toSet().size > 1) return KugouLiteFreeAdmissionClass.ERROR_CONFLICTING
    return if (values.all { it == 0 }) KugouLiteFreeAdmissionClass.ERROR_ZERO
    else KugouLiteFreeAdmissionClass.ERROR_NONZERO
}

private fun LiteJson.ObjectValue.classifyArrayShape(
    name: String,
    missing: KugouLiteFreeAdmissionClass,
    array: KugouLiteFreeAdmissionClass,
    invalid: KugouLiteFreeAdmissionClass,
): KugouLiteFreeAdmissionClass = when (fields[name]) {
    null -> missing
    is LiteJson.ArrayValue -> array
    else -> invalid
}

private fun LiteJson.ObjectValue.classifyArrayCardinality(name: String): KugouLiteFreeAdmissionClass =
    when (val value = fields[name]) {
        !is LiteJson.ArrayValue -> KugouLiteFreeAdmissionClass.URL_CARDINALITY_NOT_ARRAY
        else -> when (value.values.size) {
            0 -> KugouLiteFreeAdmissionClass.URL_ZERO
            in 1..4 -> KugouLiteFreeAdmissionClass.URL_ONE_TO_FOUR
            else -> KugouLiteFreeAdmissionClass.URL_MANY
        }
    }

private fun LiteJson.ObjectValue.classifyFailProcess(): KugouLiteFreeAdmissionClass {
    val value = fields["fail_process"] ?: return KugouLiteFreeAdmissionClass.FAIL_PROCESS_NONE
    if (value !is LiteJson.ArrayValue) return KugouLiteFreeAdmissionClass.FAIL_PROCESS_INVALID_MEMBERS
    if (value.values.any { it !is LiteJson.StringValue }) {
        return KugouLiteFreeAdmissionClass.FAIL_PROCESS_INVALID_MEMBERS
    }
    val strings = value.values.map { (it as LiteJson.StringValue).value }
    if (strings.isEmpty()) return KugouLiteFreeAdmissionClass.FAIL_PROCESS_NONE
    return if (strings.size == 2 && strings.toSet() == setOf("pkg", "buy")) {
        KugouLiteFreeAdmissionClass.FAIL_PROCESS_PKG_BUY
    } else {
        KugouLiteFreeAdmissionClass.FAIL_PROCESS_OTHER
    }
}
