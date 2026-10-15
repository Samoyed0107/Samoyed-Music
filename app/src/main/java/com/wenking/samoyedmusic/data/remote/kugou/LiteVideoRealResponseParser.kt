package com.wenking.samoyedmusic.data.remote.kugou

import com.google.gson.JsonArray
import com.google.gson.JsonElement
import com.google.gson.JsonObject
import com.google.gson.JsonParseException
import com.google.gson.JsonParser
import com.wenking.samoyedmusic.core.remote.RemoteDataError
import com.wenking.samoyedmusic.core.remote.RemoteDataResult
import java.net.URI
import java.net.URISyntaxException
import java.util.Locale

/**
 * Real Provider response models proven by the R4 bounded Lite MV evidence.
 *
 * These models intentionally stop at Provider response admission. They do not represent
 * playback authorization, verified-readable media, URL lifetime, codec support or Media3 input.
 */
internal enum class LiteVideoRenditionRole {
    Mp4Ld,
    Mp4Sd,
    Mp4Qhd,
    Mp4Hd,
    Mp4Fhd,
    H265Sd,
    H265Qhd,
    H265Hd,
    H265Fhd,
    MkvSd,
    MkvQhd,
}

/**
 * Parsed Detail rendition identity.
 *
 * This is data, not an authority/provenance token. Privilege and Source admission never accept a
 * caller-supplied instance; they re-derive the expected tuple from the validated Detail response.
 */
internal data class LiteVideoProviderRenditionHash(
    val role: LiteVideoRenditionRole,
    val value: String,
    val qualifiedMvId: String,
) {
    init {
        require(VIDEO_HASH.matches(value)) { "Malformed Provider rendition hash" }
        require(CANONICAL_ID.matches(qualifiedMvId)) { "Malformed qualification MvID" }
    }

    fun sameResource(other: String): Boolean = value.equals(other, ignoreCase = true)
}

internal class LiteVideoRealDetailResponseParser {
    fun parse(
        body: String,
        expectedMvId: LiteSearchMvId,
        expectedSearchMvHash: LiteSearchMvHash? = null,
    ): RemoteDataResult<LiteVideoProviderDetailEvidence> {
        if (expectedMvId.backend != LiteVideoBackend.LITE) return invalid()
        if (expectedSearchMvHash != null &&
            (expectedSearchMvHash.backend != LiteVideoBackend.LITE ||
                !VIDEO_HASH.matches(expectedSearchMvHash.value))
        ) {
            return invalid()
        }

        return providerInputBoundary {
            val root = parseObject(body) ?: return@providerInputBoundary invalid()
            providerFailure(root)?.let { return@providerInputBoundary it }
            if (root.strictInt("status") != 1) return@providerInputBoundary invalid()
            root.get("errcode")?.let { errcode ->
                if (errcode.isJsonNull) return@providerInputBoundary invalid()
                val value = errcode.strictIntElement() ?: return@providerInputBoundary invalid()
                if (value != 0) return@providerInputBoundary invalid()
            }
            val data = root.strictArray("data") ?: return@providerInputBoundary invalid()
            if (data.size() != 1) return@providerInputBoundary invalid()
            val row = data[0].asObjectOrNull() ?: return@providerInputBoundary invalid()
            val mvId = row.strictString("video_id") ?: return@providerInputBoundary invalid()
            if (!CANONICAL_ID.matches(mvId) || mvId != expectedMvId.value) {
                return@providerInputBoundary invalid()
            }

            val renditions = LiteVideoRenditionRole.entries.mapNotNull { role ->
                parseRendition(row, fixedDetailSpec(role), mvId)
            }
            if (renditions.isEmpty()) return@providerInputBoundary invalid()

            if (expectedSearchMvHash != null) {
                val mkvSd = renditions.singleOrNull { it.hash.role == LiteVideoRenditionRole.MkvSd }
                    ?: return@providerInputBoundary invalid()
                if (!mkvSd.hash.sameResource(expectedSearchMvHash.value)) {
                    return@providerInputBoundary invalid()
                }
            }

            RemoteDataResult.Success(
                LiteVideoProviderDetailEvidence(
                    mvId = mvId,
                    name = row.optionalTrimmedString("video_name"),
                    artist = row.optionalTrimmedString("author_name"),
                    durationMs = row.optionalPositiveLong("timelength"),
                    haveMp4 = row.optionalTrimmedString("have_mp4"),
                    renditions = renditions,
                ),
            )
        }
    }

    private fun parseRendition(
        row: JsonObject,
        spec: DetailRenditionSpec,
        qualifiedMvId: String,
    ): LiteVideoProviderRendition? {
        val hashElement = row.get(spec.hashKey) ?: return null
        if (hashElement.isJsonNull) return null
        val hash = hashElement.strictStringElement() ?: throw LiteVideoResponseSchemaException()
        if (hash.isBlank()) return null
        if (!VIDEO_HASH.matches(hash)) throw LiteVideoResponseSchemaException()
        return LiteVideoProviderRendition(
            hash = LiteVideoProviderRenditionHash(spec.role, hash, qualifiedMvId),
            width = spec.widthKey?.let(row::optionalPositiveInt),
            height = spec.heightKey?.let(row::optionalPositiveInt),
            bitrate = spec.bitrateKey?.let(row::optionalPositiveLong),
            fileSizeBytes = spec.fileSizeKey?.let(row::optionalPositiveLong),
        )
    }
}

internal data class LiteVideoProviderRendition(
    val hash: LiteVideoProviderRenditionHash,
    val width: Int?,
    val height: Int?,
    val bitrate: Long?,
    val fileSizeBytes: Long?,
)

internal data class LiteVideoProviderDetailEvidence(
    val mvId: String,
    val name: String?,
    val artist: String?,
    val durationMs: Long?,
    val haveMp4: String?,
    val renditions: List<LiteVideoProviderRendition>,
) {
    fun rendition(role: LiteVideoRenditionRole): LiteVideoProviderRendition? =
        renditions.singleOrNull { it.hash.role == role }
}

internal enum class LiteVideoProviderPrivilegeMeaning {
    Unresolved,
}

internal data class LiteVideoProviderPrivilegeEvidence(
    val renditionHash: LiteVideoProviderRenditionHash,
    val mvId: String,
    val resourceStatus: Int?,
    val privilege: Int,
    val level: Int,
    val payType: Int,
    val saleMode: Int,
    val failProcess: Int,
    val cid: Long,
    val pricesRawJson: String,
    val pricesRgl: Long?,
    val relateGoodsRawJson: String,
    val transParamRawJson: String,
    val prohibitPlayStopscreen: Int?,
    val infoRawJson: String,
    val infoFileSizeBytes: Long?,
    val infoBitrate: Long?,
    val meaning: LiteVideoProviderPrivilegeMeaning = LiteVideoProviderPrivilegeMeaning.Unresolved,
)

internal enum class LiteVideoSourceCandidateKind {
    ProviderSourceCandidate,
    OriginalLite529AnonymousForeground,
}

internal data class LiteVideoProviderSourceUri(
    val uri: URI,
) {
    val scheme: String = uri.scheme.lowercase(Locale.ROOT)
    val host: String = requireNotNull(uri.host)
    val port: Int = uri.port

    // Diagnostics must not accidentally print the complete Provider URL.
    override fun toString(): String = "LiteVideoProviderSourceUri(scheme=$scheme, host=$host, port=$port)"
}

internal data class LiteVideoProviderSourceCandidate(
    val renditionHash: LiteVideoProviderRenditionHash,
    val fileSizeBytes: Long,
    val primary: LiteVideoProviderSourceUri?,
    val backups: List<LiteVideoProviderSourceUri>,
    val rawProviderPrivilege: Int?,
    val privilegeMeaning: LiteVideoProviderPrivilegeMeaning = LiteVideoProviderPrivilegeMeaning.Unresolved,
    val kind: LiteVideoSourceCandidateKind = LiteVideoSourceCandidateKind.ProviderSourceCandidate,
) {
    init {
        require(primary != null || backups.isNotEmpty())
    }
}

/** Sanitized classification only; no provider identifiers or response values. */
internal enum class LiteVideoPrivilegeRejection {
    PARSE_OR_SCHEMA, RESOURCE_HASH_MISMATCH, MV_ID_MISMATCH, RENDITION_CONSISTENCY,
}

/** Fixed labels only. No Provider identifiers, strings or response fragments. */
internal enum class LiteVideoPrivilegeParseStage {
    ROOT_JSON, PROVIDER_BUSINESS_ENVELOPE, ROOT_STATUS, DATA_ARRAY, ROW_OBJECT,
    HASH_FIELD, HASH_RESOURCE_MISMATCH, ID_FIELD, MV_ID_MISMATCH,
    PRICES_FIELD, RELATE_GOODS_FIELD, TRANS_PARAM_FIELD, INFO_FIELD,
    RESOURCE_STATUS_FIELD, PRIVILEGE_FIELD, LEVEL_FIELD, PAY_TYPE_FIELD,
    SALE_MODE_FIELD, FAIL_PROCESS_FIELD, CID_FIELD, DETAIL_RENDITION_CONSISTENCY,
}

internal data class LiteVideoPrivilegeParseDiagnostic(
    val stage: LiteVideoPrivilegeParseStage,
    val providerStatus: Int? = null,
    val providerErrorCode: Int? = null,
)

internal class LiteVideoRealPrivilegeResponseParser {
    fun parse(
        body: String,
        detailBody: String,
        expectedMvId: LiteSearchMvId,
        expectedSearchMvHash: LiteSearchMvHash,
        expectedRole: LiteVideoRenditionRole,
        onRejection: (LiteVideoPrivilegeRejection) -> Unit = {},
        onParseFailure: (LiteVideoPrivilegeParseDiagnostic) -> Unit = {},
    ): RemoteDataResult<LiteVideoProviderPrivilegeEvidence> {
        var stage = LiteVideoPrivilegeParseStage.DETAIL_RENDITION_CONSISTENCY
        var providerStatus: Int? = null
        var providerErrorCode: Int? = null
        fun reject(reason: LiteVideoPrivilegeRejection): RemoteDataResult<LiteVideoProviderPrivilegeEvidence> {
            runCatching { onRejection(reason) }
            runCatching { onParseFailure(LiteVideoPrivilegeParseDiagnostic(stage, providerStatus, providerErrorCode)) }
            return invalid()
        }
        val expectedRendition = deriveDetailRendition(
            detailBody,
            expectedMvId,
            expectedSearchMvHash,
            expectedRole,
        ) ?: return reject(LiteVideoPrivilegeRejection.RENDITION_CONSISTENCY)

        return providerInputBoundary {
            stage = LiteVideoPrivilegeParseStage.ROOT_JSON
            val root = parseObject(body) ?: return@providerInputBoundary reject(LiteVideoPrivilegeRejection.PARSE_OR_SCHEMA)
            stage = LiteVideoPrivilegeParseStage.PROVIDER_BUSINESS_ENVELOPE
            providerStatus = root.strictInt("status")
            providerErrorCode = root.strictInt("error_code")
            if (providerErrorCode == null) return@providerInputBoundary reject(LiteVideoPrivilegeRejection.PARSE_OR_SCHEMA)
            providerFailure(root)?.let {
                reject(LiteVideoPrivilegeRejection.PARSE_OR_SCHEMA)
                return@providerInputBoundary it
            }
            stage = LiteVideoPrivilegeParseStage.ROOT_STATUS
            if (providerStatus != 1) return@providerInputBoundary reject(LiteVideoPrivilegeRejection.PARSE_OR_SCHEMA)
            stage = LiteVideoPrivilegeParseStage.DATA_ARRAY
            val data = root.strictArray("data") ?: return@providerInputBoundary reject(LiteVideoPrivilegeRejection.PARSE_OR_SCHEMA)
            if (data.size() != 1) return@providerInputBoundary reject(LiteVideoPrivilegeRejection.PARSE_OR_SCHEMA)
            stage = LiteVideoPrivilegeParseStage.ROW_OBJECT
            val row = data[0].asObjectOrNull() ?: return@providerInputBoundary reject(LiteVideoPrivilegeRejection.PARSE_OR_SCHEMA)
            stage = LiteVideoPrivilegeParseStage.HASH_FIELD
            val hash = row.strictString("hash") ?: return@providerInputBoundary reject(LiteVideoPrivilegeRejection.PARSE_OR_SCHEMA)
            if (!VIDEO_HASH.matches(hash)) return@providerInputBoundary reject(LiteVideoPrivilegeRejection.PARSE_OR_SCHEMA)
            stage = LiteVideoPrivilegeParseStage.HASH_RESOURCE_MISMATCH
            if (!expectedRendition.sameResource(hash))
                return@providerInputBoundary reject(LiteVideoPrivilegeRejection.RESOURCE_HASH_MISMATCH)

            stage = LiteVideoPrivilegeParseStage.ID_FIELD
            val id = row.strictLongNumber("id") ?: return@providerInputBoundary reject(LiteVideoPrivilegeRejection.PARSE_OR_SCHEMA)
            val expectedId = expectedMvId.value.toLongOrNull() ?: return@providerInputBoundary reject(LiteVideoPrivilegeRejection.PARSE_OR_SCHEMA)
            stage = LiteVideoPrivilegeParseStage.MV_ID_MISMATCH
            if (id != expectedId) return@providerInputBoundary reject(LiteVideoPrivilegeRejection.MV_ID_MISMATCH)

            stage = LiteVideoPrivilegeParseStage.PRICES_FIELD
            val prices = row.strictObject("prices") ?: return@providerInputBoundary reject(LiteVideoPrivilegeRejection.PARSE_OR_SCHEMA)
            stage = LiteVideoPrivilegeParseStage.RELATE_GOODS_FIELD
            val relateGoods = row.strictArray("relate_goods") ?: return@providerInputBoundary reject(LiteVideoPrivilegeRejection.PARSE_OR_SCHEMA)
            stage = LiteVideoPrivilegeParseStage.TRANS_PARAM_FIELD
            val transParam = row.get("trans_param")?.takeIf { it.isJsonObject }?.asJsonObject
            stage = LiteVideoPrivilegeParseStage.INFO_FIELD
            val info = row.strictObject("info") ?: return@providerInputBoundary reject(LiteVideoPrivilegeRejection.PARSE_OR_SCHEMA)

            try {
            stage = LiteVideoPrivilegeParseStage.RESOURCE_STATUS_FIELD
            val resourceStatus = row.strictInt("status")?.takeIf { it >= 0 }
                ?: return@providerInputBoundary reject(LiteVideoPrivilegeRejection.PARSE_OR_SCHEMA)
            stage = LiteVideoPrivilegeParseStage.PRIVILEGE_FIELD
            val privilege = row.strictInt("privilege")
                ?: return@providerInputBoundary reject(LiteVideoPrivilegeRejection.PARSE_OR_SCHEMA)
            stage = LiteVideoPrivilegeParseStage.LEVEL_FIELD
            val level = row.strictInt("level")
                ?: return@providerInputBoundary reject(LiteVideoPrivilegeRejection.PARSE_OR_SCHEMA)
            stage = LiteVideoPrivilegeParseStage.PAY_TYPE_FIELD
            val payType = row.strictInt("pay_type")
                ?: return@providerInputBoundary reject(LiteVideoPrivilegeRejection.PARSE_OR_SCHEMA)
            stage = LiteVideoPrivilegeParseStage.SALE_MODE_FIELD
            val saleMode = row.strictInt("sale_mode")
                ?: return@providerInputBoundary reject(LiteVideoPrivilegeRejection.PARSE_OR_SCHEMA)
            stage = LiteVideoPrivilegeParseStage.FAIL_PROCESS_FIELD
            val failProcess = row.strictInt("fail_process")
                ?: return@providerInputBoundary reject(LiteVideoPrivilegeRejection.PARSE_OR_SCHEMA)
            stage = LiteVideoPrivilegeParseStage.CID_FIELD
            val cid = row.strictLongNumber("cid")
                ?: return@providerInputBoundary reject(LiteVideoPrivilegeRejection.PARSE_OR_SCHEMA)
            stage = LiteVideoPrivilegeParseStage.PRICES_FIELD
            val pricesRgl = prices.optionalNonNegativeLong("rgl")
            stage = LiteVideoPrivilegeParseStage.TRANS_PARAM_FIELD
            val prohibit = transParam?.get("prohibit_play_stopscreen")?.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isNumber }?.asString?.toIntOrNull()
            stage = LiteVideoPrivilegeParseStage.INFO_FIELD
            val fileSize = info.optionalPositiveLong("filesize")
            val bitrate = info.optionalPositiveLong("bitrate")
            RemoteDataResult.Success(
                LiteVideoProviderPrivilegeEvidence(
                    renditionHash = expectedRendition,
                    mvId = expectedMvId.value,
                    resourceStatus = resourceStatus,
                    privilege = privilege,
                    level = level,
                    payType = payType,
                    saleMode = saleMode,
                    failProcess = failProcess,
                    cid = cid,
                    pricesRawJson = prices.toString(),
                    pricesRgl = pricesRgl,
                    relateGoodsRawJson = relateGoods.toString(),
                    transParamRawJson = transParam?.toString() ?: "null",
                    prohibitPlayStopscreen = prohibit,
                    infoRawJson = info.toString(),
                    infoFileSizeBytes = fileSize,
                    infoBitrate = bitrate,
                ),
            )
            } catch (_: LiteVideoResponseSchemaException) {
                reject(LiteVideoPrivilegeRejection.PARSE_OR_SCHEMA)
            }
        }
    }
}

internal class LiteVideoRealSourceResponseParser {
    fun parse(
        body: String,
        detailBody: String,
        expectedMvId: LiteSearchMvId,
        expectedSearchMvHash: LiteSearchMvHash,
        expectedRole: LiteVideoRenditionRole,
        responseProfile: LiteVideoSourceResponseProfile =
            LiteVideoSourceResponseProfile.R6_REGISTERED_SOURCE,
        acceptedPrivilege: LiteVideoProviderPrivilegeEvidence? = null,
    ): RemoteDataResult<LiteVideoProviderSourceCandidate> {
        val expectedRendition = deriveDetailRendition(
            detailBody,
            expectedMvId,
            expectedSearchMvHash,
            expectedRole,
        ) ?: return invalid()

        return providerInputBoundary {
            val root = parseObject(body) ?: return@providerInputBoundary invalid()
            if (root.strictInt("status") != 1) return@providerInputBoundary invalid()
            if (responseProfile == LiteVideoSourceResponseProfile.ORIGINAL_LITE_529_ANONYMOUS_FOREGROUND) {
                val detail = when (
                    val parsed = LiteVideoRealDetailResponseParser().parse(
                        detailBody,
                        expectedMvId,
                        expectedSearchMvHash,
                    )
                ) {
                    is RemoteDataResult.Success -> parsed.value
                    is RemoteDataResult.Failure -> return@providerInputBoundary invalid()
                }
                val rendition = detail.rendition(expectedRole) ?: return@providerInputBoundary invalid()
                val privilege = acceptedPrivilege ?: return@providerInputBoundary invalid()
                if (!privilege.renditionHash.sameResource(rendition.hash.value) ||
                    privilege.mvId != expectedMvId.value ||
                    privilege.renditionHash.role != expectedRole
                ) return@providerInputBoundary invalid()
                val fileSize = rendition.fileSizeBytes ?: privilege.infoFileSizeBytes
                    ?: return@providerInputBoundary invalid()
                if (fileSize <= 0L ||
                    (rendition.fileSizeBytes != null && privilege.infoFileSizeBytes != null &&
                        rendition.fileSizeBytes != privilege.infoFileSizeBytes)
                ) return@providerInputBoundary invalid()
                val primary = when (val element = root.get("url")) {
                    null, is com.google.gson.JsonNull -> null
                    else -> {
                        val value = element.strictStringElement() ?: return@providerInputBoundary invalid()
                        if (value.isBlank()) null else parseSourceUri(value)
                            ?: return@providerInputBoundary invalid()
                    }
                }
                val backups = when (val element = root.get("backupdownurl")) {
                    null, is com.google.gson.JsonNull -> emptyList()
                    else -> {
                        if (!element.isJsonArray) return@providerInputBoundary invalid()
                        val values = ArrayList<LiteVideoProviderSourceUri>(element.asJsonArray.size())
                        element.asJsonArray.forEach { candidate ->
                            val value = candidate.strictStringElement()
                                ?: return@providerInputBoundary invalid()
                            if (value.isBlank()) return@providerInputBoundary invalid()
                            values += parseSourceUri(value) ?: return@providerInputBoundary invalid()
                        }
                        values
                    }
                }
                if (primary == null && backups.isEmpty()) return@providerInputBoundary invalid()
                return@providerInputBoundary RemoteDataResult.Success(
                    LiteVideoProviderSourceCandidate(
                        renditionHash = expectedRendition,
                        fileSizeBytes = fileSize,
                        primary = primary,
                        backups = backups,
                        rawProviderPrivilege = null,
                        kind = LiteVideoSourceCandidateKind.OriginalLite529AnonymousForeground,
                    ),
                )
            }
            val privileges = root.strictObject("privileges") ?: return@providerInputBoundary invalid()
            val data = root.strictObject("data") ?: return@providerInputBoundary invalid()

            // Provider Source keys this resource by lowercase hash. The hash is not caller supplied:
            // it is re-derived from the validated Detail role/MvID/Search-hash chain above.
            val lookupHash = expectedRendition.value.lowercase(Locale.ROOT)
            val rawPrivilege = privileges.get(lookupHash)?.strictIntElement()
                ?: return@providerInputBoundary invalid()
            val entry = data.get(lookupHash)?.asObjectOrNull()
                ?: return@providerInputBoundary invalid()
            val fileSize = entry.strictPositiveStringLong("filesize")
                ?: return@providerInputBoundary invalid()

            val primary = when (val element = entry.get("downurl")) {
                null, is com.google.gson.JsonNull -> null
                else -> {
                    val value = element.strictStringElement() ?: return@providerInputBoundary invalid()
                    if (value.isBlank()) null else parseSourceUri(value)
                        ?: return@providerInputBoundary invalid()
                }
            }

            val backups = when (val element = entry.get("backupdownurl")) {
                null, is com.google.gson.JsonNull -> emptyList()
                else -> {
                    if (!element.isJsonArray) return@providerInputBoundary invalid()
                    val values = ArrayList<LiteVideoProviderSourceUri>(element.asJsonArray.size())
                    element.asJsonArray.forEach { candidate ->
                        val value = candidate.strictStringElement()
                            ?: return@providerInputBoundary invalid()
                        if (value.isBlank()) return@providerInputBoundary invalid()
                        values += parseSourceUri(value) ?: return@providerInputBoundary invalid()
                    }
                    values
                }
            }
            if (primary == null && backups.isEmpty()) return@providerInputBoundary invalid()

            RemoteDataResult.Success(
                LiteVideoProviderSourceCandidate(
                    renditionHash = expectedRendition,
                    fileSizeBytes = fileSize,
                    primary = primary,
                    backups = backups,
                    rawProviderPrivilege = rawPrivilege,
                ),
            )
        }
    }
}

/**
 * F02 consumer admission boundary.
 *
 * A caller can choose the requested role but cannot provide the role/hash/MvID tuple admitted by
 * Privilege or Source. The tuple is selected only from a Detail response that passes schema,
 * expected MvID and Search-MKV correlation checks. This is parser validation, not cryptographic
 * proof that a String body originated from the Provider transport.
 */
private fun deriveDetailRendition(
    detailBody: String,
    expectedMvId: LiteSearchMvId,
    expectedSearchMvHash: LiteSearchMvHash,
    expectedRole: LiteVideoRenditionRole,
): LiteVideoProviderRenditionHash? {
    val detail = when (
        val result = LiteVideoRealDetailResponseParser().parse(
            detailBody,
            expectedMvId,
            expectedSearchMvHash,
        )
    ) {
        is RemoteDataResult.Success -> result.value
        is RemoteDataResult.Failure -> return null
    }
    return detail.rendition(expectedRole)?.hash
}

private data class DetailRenditionSpec(
    val role: LiteVideoRenditionRole,
    val hashKey: String,
    val widthKey: String? = null,
    val heightKey: String? = null,
    val bitrateKey: String? = null,
    val fileSizeKey: String? = null,
)

// The role-to-field authority is executable code, not a shared JVM collection whose
// elements can be replaced by another same-module source file.
private fun fixedDetailSpec(role: LiteVideoRenditionRole): DetailRenditionSpec = when (role) {
    LiteVideoRenditionRole.Mp4Ld -> DetailRenditionSpec(role, "ld_hash", "ld_width", "ld_height", "ld_bitrate", "ld_filesize")
    LiteVideoRenditionRole.Mp4Sd -> DetailRenditionSpec(role, "sd_hash", "sd_width", "sd_height", "sd_bitrate", "sd_filesize")
    LiteVideoRenditionRole.Mp4Qhd -> DetailRenditionSpec(role, "qhd_hash", "qhd_width", "qhd_height", "qhd_bitrate", "qhd_filesize")
    LiteVideoRenditionRole.Mp4Hd -> DetailRenditionSpec(role, "hd_hash", "hd_width", "hd_height", "hd_bitrate", "hd_filesize")
    LiteVideoRenditionRole.Mp4Fhd -> DetailRenditionSpec(role, "fhd_hash", "fhd_width", "fhd_height", "fhd_bitrate", "fhd_filesize")
    LiteVideoRenditionRole.H265Sd -> DetailRenditionSpec(role, "sd_hash_265", bitrateKey = "sd_bitrate_265", fileSizeKey = "sd_filesize_265")
    LiteVideoRenditionRole.H265Qhd -> DetailRenditionSpec(role, "qhd_hash_265", bitrateKey = "qhd_bitrate_265", fileSizeKey = "qhd_filesize_265")
    LiteVideoRenditionRole.H265Hd -> DetailRenditionSpec(role, "hd_hash_265", bitrateKey = "hd_bitrate_265", fileSizeKey = "hd_filesize_265")
    LiteVideoRenditionRole.H265Fhd -> DetailRenditionSpec(role, "fhd_hash_265", bitrateKey = "fhd_bitrate_265", fileSizeKey = "fhd_filesize_265")
    LiteVideoRenditionRole.MkvSd -> DetailRenditionSpec(role, "mkv_sd_hash", "mkv_sd_width", "mkv_sd_height", "mkv_sd_bitrate", "mkv_sd_filesize")
    LiteVideoRenditionRole.MkvQhd -> DetailRenditionSpec(role, "mkv_qhd_hash", "mkv_qhd_width", "mkv_qhd_height", "mkv_qhd_bitrate", "mkv_qhd_filesize")
}


private fun parseSourceUri(raw: String): LiteVideoProviderSourceUri? {
    if (raw != raw.trim()) return null
    val uri = try {
        URI(raw).parseServerAuthority()
    } catch (_: URISyntaxException) {
        return null
    }
    if (!uri.isAbsolute || uri.host.isNullOrBlank()) return null
    val scheme = uri.scheme?.lowercase(Locale.ROOT) ?: return null
    if (scheme != "http" && scheme != "https") return null
    if (uri.rawUserInfo != null) return null
    val port = uri.port
    if (port < -1 || port == 0 || port > 65535) return null
    if (port == -1 && hasExplicitPortDelimiter(uri)) return null
    return LiteVideoProviderSourceUri(uri)
}

private fun hasExplicitPortDelimiter(uri: URI): Boolean {
    val authority = uri.rawAuthority ?: return false
    if (authority.startsWith("[")) {
        val closingBracket = authority.indexOf(']')
        return closingBracket >= 0 &&
            closingBracket + 1 < authority.length &&
            authority[closingBracket + 1] == ':'
    }
    return ':' in authority
}

private fun parseObject(body: String): JsonObject? = try {
    JsonParser.parseString(body).asObjectOrNull()
} catch (_: JsonParseException) {
    null
} catch (_: RuntimeException) {
    null
}

private fun providerFailure(root: JsonObject): RemoteDataResult.Failure? {
    val errorCode = root.strictInt("error_code") ?: return RemoteDataResult.Failure(RemoteDataError.InvalidResponse)
    if (errorCode == 0) return null
    val message = root.optionalTrimmedString("errmsg") ?: root.optionalTrimmedString("message")
    return RemoteDataResult.Failure(RemoteDataError.ProviderFailure(errorCode, message))
}

private fun JsonElement.asObjectOrNull(): JsonObject? = takeIf { it.isJsonObject }?.asJsonObject

private fun JsonObject.strictArray(name: String): JsonArray? =
    get(name)?.takeIf { it.isJsonArray }?.asJsonArray

private fun JsonObject.strictObject(name: String): JsonObject? =
    get(name)?.takeIf { it.isJsonObject }?.asJsonObject

private fun JsonObject.strictString(name: String): String? =
    get(name)?.strictStringElement()

private fun JsonElement.strictStringElement(): String? {
    if (!isJsonPrimitive || !asJsonPrimitive.isString) return null
    return try {
        asString
    } catch (_: RuntimeException) {
        null
    }
}

private fun JsonObject.optionalTrimmedString(name: String): String? {
    val element = get(name) ?: return null
    if (element.isJsonNull) return null
    return element.strictStringElement()?.trim()?.takeIf(String::isNotEmpty)
}

private fun JsonObject.strictInt(name: String): Int? = get(name)?.strictIntElement()

private fun JsonElement.strictIntElement(): Int? {
    if (!isJsonPrimitive || !asJsonPrimitive.isNumber) return null
    return try {
        asBigDecimal.toBigIntegerExact().intValueExact()
    } catch (_: RuntimeException) {
        null
    } catch (_: ArithmeticException) {
        null
    }
}

private fun JsonObject.optionalStrictInt(name: String): Int? {
    val element = get(name) ?: return null
    if (element.isJsonNull) return null
    return element.strictIntElement() ?: throw LiteVideoResponseSchemaException()
}

private fun JsonObject.strictLongNumber(name: String): Long? {
    val element = get(name) ?: return null
    if (!element.isJsonPrimitive || !element.asJsonPrimitive.isNumber) return null
    return try {
        element.asBigDecimal.toBigIntegerExact().longValueExact()
    } catch (_: RuntimeException) {
        null
    } catch (_: ArithmeticException) {
        null
    }
}

private fun JsonObject.optionalPositiveInt(name: String): Int? =
    optionalPositiveLong(name)?.takeIf { it <= Int.MAX_VALUE }?.toInt()
        ?: if (get(name) == null || get(name).isJsonNull) null else throw LiteVideoResponseSchemaException()

private fun JsonObject.optionalPositiveLong(name: String): Long? {
    val element = get(name) ?: return null
    if (element.isJsonNull) return null
    if (!element.isJsonPrimitive) throw LiteVideoResponseSchemaException()
    val primitive = element.asJsonPrimitive
    if (!primitive.isString && !primitive.isNumber) throw LiteVideoResponseSchemaException()
    val raw = try {
        primitive.asString
    } catch (_: RuntimeException) {
        throw LiteVideoResponseSchemaException()
    }
    if (!POSITIVE_DECIMAL.matches(raw)) throw LiteVideoResponseSchemaException()
    return raw.toLongOrNull()?.takeIf { it > 0L } ?: throw LiteVideoResponseSchemaException()
}

private fun JsonObject.optionalNonNegativeLong(name: String): Long? {
    val element = get(name) ?: return null
    if (element.isJsonNull) return null
    if (!element.isJsonPrimitive) throw LiteVideoResponseSchemaException()
    val primitive = element.asJsonPrimitive
    if (!primitive.isString && !primitive.isNumber) throw LiteVideoResponseSchemaException()
    val raw = primitive.asString
    if (!NON_NEGATIVE_DECIMAL.matches(raw)) throw LiteVideoResponseSchemaException()
    return raw.toLongOrNull() ?: throw LiteVideoResponseSchemaException()
}

private fun JsonObject.strictPositiveStringLong(name: String): Long? {
    val element = get(name) ?: return null
    if (!element.isJsonPrimitive || !element.asJsonPrimitive.isString) return null
    val raw = element.asString
    if (!POSITIVE_DECIMAL.matches(raw)) return null
    return raw.toLongOrNull()?.takeIf { it > 0L }
}

private fun <T> invalid(): RemoteDataResult<T> =
    RemoteDataResult.Failure(RemoteDataError.InvalidResponse)

private inline fun <T> providerInputBoundary(
    block: () -> RemoteDataResult<T>,
): RemoteDataResult<T> = try {
    block()
} catch (_: LiteVideoResponseSchemaException) {
    invalid()
}

private class LiteVideoResponseSchemaException : RuntimeException()


private val VIDEO_HASH = Regex("[0-9A-Fa-f]{32}")
private val CANONICAL_ID = Regex("[1-9][0-9]*")
private val POSITIVE_DECIMAL = Regex("[1-9][0-9]*")
private val NON_NEGATIVE_DECIMAL = Regex("0|[1-9][0-9]*")
