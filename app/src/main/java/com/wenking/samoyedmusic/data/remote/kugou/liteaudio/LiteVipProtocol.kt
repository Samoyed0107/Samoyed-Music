package com.wenking.samoyedmusic.data.remote.kugou.liteaudio

import com.google.gson.JsonArray
import com.google.gson.JsonElement
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import com.google.gson.stream.JsonReader
import com.google.gson.stream.JsonToken
import com.wenking.samoyedmusic.core.model.AudioQuality
import com.wenking.samoyedmusic.core.model.PlaybackAccess
import com.wenking.samoyedmusic.data.remote.kugou.KugouPrivilegeEvidence
import com.wenking.samoyedmusic.data.remote.kugou.KugouQualityPlaybackAccessEvidence
import com.wenking.samoyedmusic.data.remote.kugou.auth.LiteVipContentGrantWire
import com.wenking.samoyedmusic.data.remote.kugou.kugouAudioQuality
import com.wenking.samoyedmusic.data.remote.kugou.mapPlaybackAccess
import com.wenking.samoyedmusic.data.remote.kugou.normalizedRenditionHash
import com.wenking.samoyedmusic.feature.account.auth.AccountIdentity
import com.wenking.samoyedmusic.feature.account.auth.SessionGeneration
import java.net.URI
import java.io.StringReader
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.ResolverStyle

internal data class LiteVipProductEvidence(
    val busiType: String?,
    val productType: String,
    val isVip: Int,
    val isPaidVip: Int,
    val purchasedType: Int?,
    val vipBeginTime: String?,
    val vipEndTime: String?,
    val paidVipExpireTime: String?,
    val yType: Int?,
    val userId: String?,
)

internal data class LiteAccountEntitlement(
    val accountIdentity: AccountIdentity,
    val sessionGeneration: SessionGeneration,
    val providerVipType: Int,
    val products: List<LiteVipProductEvidence>,
    val evaluatedAtEpochSeconds: Long,
) {
    val activeConceptProductTypes: Set<String>
        get() = products
            .filter { it.isActiveConceptProductAt(evaluatedAtEpochSeconds) }
            .mapTo(linkedSetOf()) { it.productType }

    val hasActiveConceptVip: Boolean
        get() = activeConceptProductTypes.isNotEmpty()

    /**
     * Mirrors the official Concept client account flags used by UserData.isVip() and
     * BusiVip.isDVip/isQVip/isEVip/isWkVip: trust the Provider's current is_vip/vip_type
     * state, but do not promote it to rendition authority by itself.
     */
    val hasProviderReportedConceptVip: Boolean
        get() = products.any {
            it.busiType == "concept" &&
                it.productType in ACTIVE_CONCEPT_PRODUCT_TYPES &&
                it.isVip == 1
        }

    val hasProviderReportedGeneralVip: Boolean
        get() = providerVipType != 0 && providerVipType != 5

    /** Gate-level structural sanity is separate from raw provider-current flags. */
    val hasStructurallyValidVipTimeEvidence: Boolean
        get() = products.filter { it.isVip == 1 }
            .all(LiteVipProductEvidence::hasStructurallyValidVipTimes)

    /**
     * Standard Concept VIP products authorize the ordinary 128/320/FLAC/Hi-Res family.
     * Provider-specific Super-VIP-only qualities are outside AudioQuality and remain closed.
     */
    fun permitsVipRequired(quality: AudioQuality): Boolean =
        quality.isProviderRequestable &&
            products.any(LiteVipProductEvidence::isProviderCurrentConceptVipForAuthorization)
}

internal sealed interface LiteVipEntitlementParseResult {
    data class Success(val entitlement: LiteAccountEntitlement) : LiteVipEntitlementParseResult
    data class ProviderFailure(val errorCode: Int?, val message: String?) : LiteVipEntitlementParseResult
    data object InvalidResponse : LiteVipEntitlementParseResult
}

internal class LiteVipEntitlementParser(
    private val clockSeconds: () -> Long = { System.currentTimeMillis() / 1_000L },
) {
    fun parse(
        body: String,
        expectedAccount: AccountIdentity,
        sessionGeneration: SessionGeneration,
    ): LiteVipEntitlementParseResult = runCatching {
        val root = JsonParser.parseString(body).asObjectOrNull()
            ?: return LiteVipEntitlementParseResult.InvalidResponse
        val status = root.requiredStrictInt("status")
        val errorCode = root.optionalStrictInt("error_code")
        if (status != 1 || (errorCode != null && errorCode != 0)) {
            return LiteVipEntitlementParseResult.ProviderFailure(
                errorCode,
                root.stringOrNull("error_msg") ?: root.stringOrNull("message"),
            )
        }
        val data = root.objectOrNull("data") ?: return LiteVipEntitlementParseResult.InvalidResponse
        val returnedUserId = data.numericTextOrNull("userid")
            ?: return LiteVipEntitlementParseResult.InvalidResponse
        if (returnedUserId != expectedAccount.nativeUserId) {
            return LiteVipEntitlementParseResult.InvalidResponse
        }
        val providerVipType = data.requiredStrictInt("vip_type")
            ?.takeIf { it >= 0 }
            ?: return LiteVipEntitlementParseResult.InvalidResponse
        val products = when {
            !data.has("busi_vip") -> emptyList()
            data.arrayOrNull("busi_vip") == null -> return LiteVipEntitlementParseResult.InvalidResponse
            else -> data.arrayOrNull("busi_vip")!!.mapObjectsStrict { product ->
                val productType = product.stringOrNull("product_type")?.takeIf(String::isNotBlank)
                    ?: return@mapObjectsStrict null
                val isVip = product.requiredStrictInt("is_vip")
                val isPaidVip = product.requiredStrictInt("is_paid_vip")
                LiteVipProductEvidence(
                    busiType = product.stringOrNull("busi_type"),
                    productType = productType,
                    isVip = isVip,
                    isPaidVip = isPaidVip,
                    purchasedType = product.optionalStrictInt("purchased_type"),
                    // Membership time members are advisory for playback. Preserve malformed
                    // present values as invalid time evidence instead of making the whole account
                    // payload unparsable; non-playback consumers may still fail closed through
                    // hasStructurallyValidVipTimeEvidence / permitsVipRequired.
                    vipBeginTime = product.optionalMembershipTimeEvidence("vip_begin_time"),
                    vipEndTime = product.optionalMembershipTimeEvidence("vip_end_time"),
                    paidVipExpireTime = product.optionalMembershipTimeEvidence("paid_vip_expire_time"),
                    yType = product.optionalStrictInt("y_type"),
                    userId = product.numericTextOrNull("userid"),
                )
            } ?: return LiteVipEntitlementParseResult.InvalidResponse
        }
        if (products.any { it.userId != null && it.userId != expectedAccount.nativeUserId }) {
            return LiteVipEntitlementParseResult.InvalidResponse
        }
        LiteVipEntitlementParseResult.Success(
            LiteAccountEntitlement(
                accountIdentity = expectedAccount,
                sessionGeneration = sessionGeneration,
                providerVipType = providerVipType,
                products = products,
                evaluatedAtEpochSeconds = clockSeconds().also { require(it >= 0L) },
            ),
        )
    }.getOrElse { LiteVipEntitlementParseResult.InvalidResponse }
}

internal sealed interface LiteVipContentGrantEvidence {
    data class Auth(
        val auth: String,
        val moduleId: Int,
        val openTime: String,
    ) : LiteVipContentGrantEvidence

    data class Ticket(
        val ticket: String,
        val openTime: String,
    ) : LiteVipContentGrantEvidence

    /** Provider exposed grant fields but not one complete official tuple. */
    data object Incomplete : LiteVipContentGrantEvidence
}

internal fun LiteVipContentGrantEvidence.toWireOrNull(): LiteVipContentGrantWire? = when (this) {
    is LiteVipContentGrantEvidence.Auth -> LiteVipContentGrantWire.Auth(auth, moduleId, openTime)
    is LiteVipContentGrantEvidence.Ticket -> LiteVipContentGrantWire.Ticket(ticket, openTime)
    LiteVipContentGrantEvidence.Incomplete -> null
}

internal data class LitePrivilegeRenditionEvidence(
    val quality: AudioQuality?,
    val level: Int?,
    val hash: String?,
    val status: Int?,
    val privilege: Int?,
    val failProcess: Int?,
    val payType: Int?,
    val albumAudioId: String?,
    val grant: LiteVipContentGrantEvidence?,
) {
    val playbackAccess: PlaybackAccess
        get() = mapPlaybackAccess(status, privilege, failProcess, payType)
}

internal data class LitePrivilegeEvidence(
    val providerStatus: Int,
    val providerErrorCode: Int,
    val providerErrorMessage: String?,
    val top: LitePrivilegeRenditionEvidence,
    val orderedRelateGoods: List<LitePrivilegeRenditionEvidence>,
    val ogg128Hash: String? = null,
    val ogg320Hash: String? = null,
) {
    fun providerNeutral(): KugouPrivilegeEvidence {
        val qualityHashes = linkedMapOf<AudioQuality, String>()
        val children = orderedRelateGoods.mapNotNull { child ->
            val quality = child.quality ?: return@mapNotNull null
            val hash = normalizedRenditionHash(child.hash)
            if (hash != null) qualityHashes.putIfAbsent(quality, hash)
            KugouQualityPlaybackAccessEvidence(quality, child.playbackAccess, hash)
        }
        val topNeutral = top.quality?.let { quality ->
            val hash = normalizedRenditionHash(top.hash)
            if (hash != null) qualityHashes.putIfAbsent(quality, hash)
            KugouQualityPlaybackAccessEvidence(quality, top.playbackAccess, hash)
        }
        return KugouPrivilegeEvidence(top.playbackAccess, qualityHashes, children, topNeutral)
    }

    fun evidenceFor(quality: AudioQuality, hash: String): LitePrivilegeRenditionEvidence? {
        val normalized = normalizedRenditionHash(hash) ?: return null
        orderedRelateGoods.firstOrNull {
            it.quality == quality && normalizedRenditionHash(it.hash) == normalized
        }?.let { return it }
        return top.takeIf { it.quality == quality && normalizedRenditionHash(it.hash) == normalized }
    }

    fun qualityHashes(): Map<AudioQuality, String> = providerNeutral().qualityHashes
}

internal sealed interface LiteVipPrivilegeParseResult {
    data class Success(val evidence: LitePrivilegeEvidence) : LiteVipPrivilegeParseResult
    data class ProviderFailure(val status: Int?, val errorCode: Int?, val message: String?) :
        LiteVipPrivilegeParseResult
    data object InvalidResponse : LiteVipPrivilegeParseResult
}

internal class LiteVipPrivilegeParser {
    /** Structural-only diagnostic; never changes parsing or grants playback rights. */
    internal fun failureReason(body: String): PrivilegeParseFailureReason = runCatching {
        val root = JsonParser.parseString(body).asObjectOrNull()
            ?: return PrivilegeParseFailureReason.ROOT_STRUCTURE
        if (root.strictIntField("status") !is StrictIntField.Value ||
            root.strictIntField("error_code") !is StrictIntField.Value
        ) return PrivilegeParseFailureReason.TOP_STATUS
        val rows = root.arrayOrNull("data") ?: return PrivilegeParseFailureReason.DATA_STRUCTURE
        if (rows.size() != 1) return PrivilegeParseFailureReason.DATA_CARDINALITY
        val row = rows[0].asObjectOrNull() ?: return PrivilegeParseFailureReason.DATA_STRUCTURE
        if (parsePrivilegeRow(row) == null) return classifyRowFailure(row, child = false)
        if (row.has("relate_goods")) {
            val children = row.arrayOrNull("relate_goods") ?: return PrivilegeParseFailureReason.RELATE_GOODS_STRUCTURE
            for (child in children) {
                val item = child.asObjectOrNull() ?: return PrivilegeParseFailureReason.RELATE_GOODS_STRUCTURE
                if (parsePrivilegeRow(item) == null) return classifyRowFailure(item, child = true)
            }
        }
        PrivilegeParseFailureReason.OTHER_STRUCTURE
    }.getOrDefault(PrivilegeParseFailureReason.OTHER_STRUCTURE)

    private fun classifyRowFailure(row: JsonObject, child: Boolean): PrivilegeParseFailureReason {
        // Preserve the first rejection order of parsePrivilegeRow, without exposing values.
        val rawHash = row.stringOrNull("hash")
        if (rawHash != null && rawHash.isNotBlank() &&
            !rawHash.matches(Regex("[0-9a-fA-F]{32}"))
        ) return PrivilegeParseFailureReason.RESOURCE_FIELDS
        val albumAudioId = row.numericTextOrNull("album_audio_id")
        if (albumAudioId != null && !albumAudioId.matches(Regex("[1-9][0-9]*"))) {
            return PrivilegeParseFailureReason.RESOURCE_FIELDS
        }
        val rawQuality = row.stringOrNull("quality")
        val prefix = if (child) "CHILD_ROW_" else "TOP_ROW_"
        fun qualityReason(suffix: String) = PrivilegeParseFailureReason.valueOf(prefix + suffix)
        if (row.has("quality") && row.get("quality")?.let {
                !it.isJsonPrimitive || !it.asJsonPrimitive.isString
            } != false) return qualityReason("INVALID_QUALITY_TYPE")
        if (row.strictIntField("level") == StrictIntField.Invalid) return qualityReason("INVALID_LEVEL_TYPE")
        val level = runCatching { row.optionalStrictInt("level") }.getOrNull()
        if (rawQuality != null && kugouAudioQuality(rawQuality) == null) return qualityReason("UNKNOWN_QUALITY")
        if (level != null && level !in setOf(1, 2, 4, 5, 6)) return qualityReason("UNSUPPORTED_LEVEL")
        if (rawQuality != null && level != null && qualityFromEvidence(rawQuality, level) == null) {
            return qualityReason("QUALITY_LEVEL_CONFLICT")
        }
        return PrivilegeParseFailureReason.RESOURCE_FIELDS
    }

    fun parse(body: String): LiteVipPrivilegeParseResult = runCatching {
        val root = JsonParser.parseString(body).asObjectOrNull()
            ?: return LiteVipPrivilegeParseResult.InvalidResponse
        val status = root.requiredStrictInt("status")
        val errorCode = root.requiredStrictInt("error_code")
        if (status != 1 || errorCode != 0) {
            return LiteVipPrivilegeParseResult.ProviderFailure(
                status,
                errorCode,
                root.stringOrNull("error_msg") ?: root.stringOrNull("message"),
            )
        }
        val rows = root.arrayOrNull("data") ?: return LiteVipPrivilegeParseResult.InvalidResponse
        if (rows.size() != 1) return LiteVipPrivilegeParseResult.InvalidResponse
        val row = rows[0].asObjectOrNull() ?: return LiteVipPrivilegeParseResult.InvalidResponse
        val top = parsePrivilegeRow(row) ?: return LiteVipPrivilegeParseResult.InvalidResponse
        val transParam = when {
            !row.has("trans_param") -> null
            row.get("trans_param")?.isJsonObject == true -> row.getAsJsonObject("trans_param")
            else -> return LiteVipPrivilegeParseResult.InvalidResponse
        }
        fun optionalRenditionHash(name: String): String? {
            if (transParam?.has(name) != true) return null
            val raw = transParam.stringOrNull(name)
                ?: throw IllegalArgumentException("Invalid OGG rendition hash")
            if (!raw.matches(Regex("[0-9a-fA-F]{32}"))) {
                throw IllegalArgumentException("Invalid OGG rendition hash")
            }
            return raw.lowercase()
        }
        val ogg128Hash = optionalRenditionHash("ogg_128_hash")
        val ogg320Hash = optionalRenditionHash("ogg_320_hash")
        val children = mutableListOf<LitePrivilegeRenditionEvidence>()
        if (row.has("relate_goods")) {
            val related = row.arrayOrNull("relate_goods")
                ?: return LiteVipPrivilegeParseResult.InvalidResponse
            for (child in related) {
                val item = child.asObjectOrNull()
                    ?: return LiteVipPrivilegeParseResult.InvalidResponse
                val evidence = parsePrivilegeRow(item)
                if (evidence != null) {
                    children += evidence
                } else if (!isSafeUnknownExtension(item)) {
                    return LiteVipPrivilegeParseResult.InvalidResponse
                }
            }
        }
        LiteVipPrivilegeParseResult.Success(
            LitePrivilegeEvidence(status, errorCode, null, top, children, ogg128Hash, ogg320Hash),
        )
    }.getOrElse { LiteVipPrivilegeParseResult.InvalidResponse }

    /**
     * Ignore only an explicitly non-target extension rendition, never a malformed
     * known quality or a contradictory known quality/level pair. No skipped row can
     * contribute a hash, access decision or Content Grant.
     */
    private fun isSafeUnknownExtension(row: JsonObject): Boolean {
        val rawQuality = row.stringOrNull("quality") ?: return false
        if (kugouAudioQuality(rawQuality) != null) return false
        if (row.get("quality")?.isJsonPrimitive != true ||
            !row.get("quality").asJsonPrimitive.isString
        ) return false
        val levelField = row.strictIntField("level")
        if (levelField == StrictIntField.Invalid) return false
        val level = (levelField as? StrictIntField.Value)?.value
        if (level in setOf(1, 2, 4, 5, 6)) return false
        if (listOf("status", "privilege", "fail_process", "pay_type").any {
                row.strictIntField(it) == StrictIntField.Invalid
            }) return false
        if (row.has("hash") && row.stringOrNull("hash")?.let {
                it.isBlank() || it.matches(Regex("[0-9a-fA-F]{32}"))
            } != true) return false
        if (row.has("album_audio_id") && row.numericTextOrNull("album_audio_id")?.matches(
                Regex("[1-9][0-9]*")
            ) != true) return false
        if (row.has("tracker_info") && row.get("tracker_info")?.isJsonObject != true) return false
        return true
    }

    private fun parsePrivilegeRow(row: JsonObject): LitePrivilegeRenditionEvidence? {
        val rawHash = row.stringOrNull("hash")
        val hash = when {
            rawHash == null || rawHash.isBlank() -> null
            rawHash.matches(Regex("[0-9a-fA-F]{32}")) -> rawHash.lowercase()
            else -> return null
        }
        val albumAudioId = row.numericTextOrNull("album_audio_id")?.let {
            if (it.matches(Regex("[1-9][0-9]*"))) it else return null
        }
        val rawQuality = when {
            !row.has("quality") -> null
            row.get("quality")?.let { it.isJsonPrimitive && it.asJsonPrimitive.isString } == true ->
                row.get("quality").asString
            else -> return null
        }
        val level = row.optionalStrictInt("level")
        val quality = qualityFromEvidence(rawQuality, level)
        if ((row.has("quality") || row.has("level")) && quality == null) return null
        val grant = when {
            !row.has("tracker_info") -> null
            row.get("tracker_info")?.isJsonObject != true -> LiteVipContentGrantEvidence.Incomplete
            else -> parseGrant(row.getAsJsonObject("tracker_info"))
        }
        return LitePrivilegeRenditionEvidence(
            quality = quality,
            level = level,
            hash = hash,
            status = row.optionalStrictInt("status"),
            privilege = row.optionalStrictInt("privilege"),
            failProcess = row.optionalStrictInt("fail_process"),
            payType = row.optionalStrictInt("pay_type"),
            albumAudioId = albumAudioId,
            grant = grant,
        )
    }

    private fun parseGrant(tracker: JsonObject?): LiteVipContentGrantEvidence? {
        tracker ?: return null
        val grantNames = setOf("auth", "module_id", "open_time", "ticket")
        val anyGrantField = tracker.keySet().any(grantNames::contains)
        if (!anyGrantField) return null
        val auth = tracker.strictStringField("auth") ?: if (tracker.has("auth")) {
            return LiteVipContentGrantEvidence.Incomplete
        } else null
        val moduleId = when (val field = tracker.strictIntField("module_id")) {
            StrictIntField.Absent -> null
            StrictIntField.Invalid -> return LiteVipContentGrantEvidence.Incomplete
            is StrictIntField.Value -> field.value
        }
        val openTime = tracker.stringOrNumericTextField("open_time") ?: if (tracker.has("open_time")) {
            return LiteVipContentGrantEvidence.Incomplete
        } else null
        val ticket = tracker.strictStringField("ticket") ?: if (tracker.has("ticket")) {
            return LiteVipContentGrantEvidence.Incomplete
        } else null
        if (!auth.isNullOrBlank() && ticket.isNullOrBlank() &&
            moduleId != null && moduleId != Int.MIN_VALUE && !openTime.isNullOrBlank()
        ) {
            return LiteVipContentGrantEvidence.Auth(auth, moduleId, openTime)
        }
        if (!ticket.isNullOrBlank() && !openTime.isNullOrBlank() &&
            auth.isNullOrBlank() && moduleId == null
        ) {
            return LiteVipContentGrantEvidence.Ticket(ticket, openTime)
        }
        return LiteVipContentGrantEvidence.Incomplete
    }
}

internal enum class PrivilegeParseFailureReason {
    ROOT_STRUCTURE, TOP_STATUS, DATA_STRUCTURE, DATA_CARDINALITY,
    RELATE_GOODS_STRUCTURE, QUALITY_LEVEL, RESOURCE_FIELDS, OTHER_STRUCTURE,
    TOP_ROW_UNKNOWN_QUALITY, TOP_ROW_UNSUPPORTED_LEVEL, TOP_ROW_QUALITY_LEVEL_CONFLICT,
    TOP_ROW_INVALID_QUALITY_TYPE, TOP_ROW_INVALID_LEVEL_TYPE,
    CHILD_ROW_UNKNOWN_QUALITY, CHILD_ROW_UNSUPPORTED_LEVEL, CHILD_ROW_QUALITY_LEVEL_CONFLICT,
    CHILD_ROW_INVALID_QUALITY_TYPE, CHILD_ROW_INVALID_LEVEL_TYPE,
}

private fun qualityFromEvidence(quality: String?, level: Int?): AudioQuality? {
    val qualityValue = quality?.let(::kugouAudioQuality)
    if (quality != null && qualityValue == null) return null
    val levelValue = when (level) {
        1 -> AudioQuality.Standard
        2 -> AudioQuality.Standard
        4 -> AudioQuality.HighQuality
        5 -> AudioQuality.SuperQuality
        6 -> AudioQuality.HiRes
        null -> null
        else -> return null
    }
    if (qualityValue != null && levelValue != null && qualityValue != levelValue) return null
    return qualityValue ?: levelValue
}

internal data class LiteChargedSourceEvidence(
    val status: Int,
    val errcode: Int?,
    val errorCode: Int?,
    val error: String?,
    val urls: List<String>,
    val backupUrls: List<String>,
    val returnedHash: String?,
    val standardHash: String?,
    val extName: String?,
    val timeLengthSeconds: Long?,
    val bitRate: Int?,
    val fileSize: Long?,
    val failProcess: List<String>,
    val hasHashOffset: Boolean,
)

internal sealed interface LiteChargedSourceParseResult {
    data class Success(val evidence: LiteChargedSourceEvidence) : LiteChargedSourceParseResult
    data object InvalidResponse : LiteChargedSourceParseResult
}

internal enum class LiteChargedSourceParseFailureReason {
    JSON_INVALID,
    ROOT_INVALID,
    PROTECTED_DUPLICATE_FIELD,
    STATUS_INVALID,
    URL_FIELD_INVALID,
    BACKUP_URL_FIELD_INVALID,
    URL_CARDINALITY_INVALID,
    HASH_INVALID,
    STANDARD_HASH_INVALID,
    FAIL_PROCESS_INVALID,
    HASH_OFFSET_INVALID,
    OTHER_PARSE_INVALID,
}

internal class LiteChargedSourceParser {
    fun parse(body: String): LiteChargedSourceParseResult = runCatching {
        if (!hasUniqueProtectedRootFields(body, CHARGED_SOURCE_PROTECTED_FIELDS)) {
            return LiteChargedSourceParseResult.InvalidResponse
        }
        val root = JsonParser.parseString(body).asObjectOrNull()
            ?: return LiteChargedSourceParseResult.InvalidResponse
        val status = root.requiredStrictInt("status")
        val errcode = root.optionalStrictInt("errcode")
        val errorCode = root.optionalStrictInt("error_code")
        val urls = when {
            !root.has("url") -> emptyList()
            else -> (root.arrayOrNull("url") ?: return LiteChargedSourceParseResult.InvalidResponse)
                .mapStringsStrict() ?: return LiteChargedSourceParseResult.InvalidResponse
        }
        val backupUrls = buildList {
            if (root.has("backupUrl") && root.arrayOrNull("backupUrl") == null) {
                return LiteChargedSourceParseResult.InvalidResponse
            }
            if (root.has("backup_url") && root.arrayOrNull("backup_url") == null) {
                return LiteChargedSourceParseResult.InvalidResponse
            }
            root.arrayOrNull("backupUrl")?.let { array ->
                addAll(array.mapStringsStrict() ?: return LiteChargedSourceParseResult.InvalidResponse)
            }
            root.arrayOrNull("backup_url")?.let { array ->
                addAll(array.mapStringsStrict() ?: return LiteChargedSourceParseResult.InvalidResponse)
            }
        }
        if (urls.size > 8 || backupUrls.size > 8 || urls.size + backupUrls.size > 12) {
            return LiteChargedSourceParseResult.InvalidResponse
        }
        val returnedHash = (if (root.has("hash")) root.optionalStrictString("hash") else null)?.let {
            if (it.matches(Regex("[0-9a-fA-F]{32}"))) it.lowercase() else return LiteChargedSourceParseResult.InvalidResponse
        }
        val standardHash = (if (root.has("std_hash")) root.optionalStrictString("std_hash") else null)?.let {
            if (it.matches(Regex("[0-9a-fA-F]{32}"))) it.lowercase() else return LiteChargedSourceParseResult.InvalidResponse
        }
        val failProcess = root.arrayOrNull("fail_process")?.mapStringsStrict()
            ?: if (root.has("fail_process")) return LiteChargedSourceParseResult.InvalidResponse else emptyList()
        if (root.has("hash_offset") && root.get("hash_offset")?.isJsonObject != true) {
            return LiteChargedSourceParseResult.InvalidResponse
        }
        LiteChargedSourceParseResult.Success(
            LiteChargedSourceEvidence(
                status = status,
                errcode = errcode,
                errorCode = errorCode,
                error = root.stringOrNull("error") ?: root.stringOrNull("errmsg"),
                urls = urls,
                backupUrls = backupUrls,
                returnedHash = returnedHash,
                standardHash = standardHash,
                extName = root.optionalStrictString("extName"),
                timeLengthSeconds = root.longOrNull("timeLength"),
                bitRate = root.optionalStrictInt("bitRate"),
                fileSize = root.longOrNull("fileSize"),
                failProcess = failProcess,
                hasHashOffset = root.get("hash_offset")?.let { it.isJsonObject && it.asJsonObject.size() > 0 } == true,
            ),
        )
    }.getOrElse { LiteChargedSourceParseResult.InvalidResponse }

    fun failureReason(body: String): LiteChargedSourceParseFailureReason {
        val rootElement = try {
            JsonParser.parseString(body)
        } catch (_: Exception) {
            return LiteChargedSourceParseFailureReason.JSON_INVALID
        }
        val root = rootElement.asObjectOrNull()
            ?: return LiteChargedSourceParseFailureReason.ROOT_INVALID
        if (!hasUniqueProtectedRootFields(body, CHARGED_SOURCE_PROTECTED_FIELDS)) {
            return LiteChargedSourceParseFailureReason.PROTECTED_DUPLICATE_FIELD
        }
        if (root.strictIntField("status") !is StrictIntField.Value) {
            return LiteChargedSourceParseFailureReason.STATUS_INVALID
        }
        if (root.has("url")) {
            val urls = root.arrayOrNull("url")
                ?: return LiteChargedSourceParseFailureReason.URL_FIELD_INVALID
            if (urls.mapStringsStrict() == null) {
                return LiteChargedSourceParseFailureReason.URL_FIELD_INVALID
            }
        }
        val backupUrls = mutableListOf<String>()
        for (field in listOf("backupUrl", "backup_url")) {
            if (!root.has(field)) continue
            val array = root.arrayOrNull(field)
                ?: return LiteChargedSourceParseFailureReason.BACKUP_URL_FIELD_INVALID
            val values = array.mapStringsStrict()
                ?: return LiteChargedSourceParseFailureReason.BACKUP_URL_FIELD_INVALID
            backupUrls += values
        }
        val urls = root.arrayOrNull("url")?.mapStringsStrict().orEmpty()
        if (urls.size > 8 || backupUrls.size > 8 || urls.size + backupUrls.size > 12) {
            return LiteChargedSourceParseFailureReason.URL_CARDINALITY_INVALID
        }
        if (root.has("hash")) {
            val value = runCatching { root.optionalStrictString("hash") }.getOrNull()
            if (value == null || !value.matches(Regex("[0-9a-fA-F]{32}"))) {
                return LiteChargedSourceParseFailureReason.HASH_INVALID
            }
        }
        if (root.has("std_hash")) {
            val value = runCatching { root.optionalStrictString("std_hash") }.getOrNull()
            if (value == null || !value.matches(Regex("[0-9a-fA-F]{32}"))) {
                return LiteChargedSourceParseFailureReason.STANDARD_HASH_INVALID
            }
        }
        if (root.has("fail_process")) {
            val value = root.arrayOrNull("fail_process")
            if (value == null || value.mapStringsStrict() == null) {
                return LiteChargedSourceParseFailureReason.FAIL_PROCESS_INVALID
            }
        }
        if (root.has("hash_offset") && root.get("hash_offset")?.isJsonObject != true) {
            return LiteChargedSourceParseFailureReason.HASH_OFFSET_INVALID
        }
        return LiteChargedSourceParseFailureReason.OTHER_PARSE_INVALID
    }
}

private val CHARGED_SOURCE_PROTECTED_FIELDS = setOf(
    "status",
    "errcode",
    "error_code",
    "url",
    "backupUrl",
    "backup_url",
    "hash",
    "std_hash",
    "extName",
    "hash_offset",
    "fail_process",
)

private fun hasUniqueProtectedRootFields(body: String, protected: Set<String>): Boolean = try {
    JsonReader(StringReader(body)).use { reader ->
        reader.isLenient = false
        if (reader.peek() != JsonToken.BEGIN_OBJECT) return false
        val seen = mutableSetOf<String>()
        reader.beginObject()
        while (reader.hasNext()) {
            val name = reader.nextName()
            if (name in protected && !seen.add(name)) return false
            reader.skipValue()
        }
        reader.endObject()
        reader.peek() == JsonToken.END_DOCUMENT
    }
} catch (_: Exception) {
    false
}

internal enum class LiteVipChargedMediaUriAdmission {
    SAFE,
    FORMAT,
    SCHEME,
    PORT,
    HOST,
    PATH,
    EXTENSION,
}

internal fun String.liteVipChargedMediaUriAdmission(
    @Suppress("UNUSED_PARAMETER") requireKnownExtension: Boolean = false,
): LiteVipChargedMediaUriAdmission {
    if (isBlank() || this != trim() || any { it.isWhitespace() || it.isISOControl() }) {
        return LiteVipChargedMediaUriAdmission.FORMAT
    }
    val uri = runCatching { URI(this) }.getOrElse { return LiteVipChargedMediaUriAdmission.FORMAT }
    val host = uri.host?.lowercase()?.takeIf(String::isNotBlank)
        ?: return LiteVipChargedMediaUriAdmission.FORMAT
    if (!(host == "kugou.com" || host.endsWith(".kugou.com"))) return LiteVipChargedMediaUriAdmission.HOST
    val scheme = uri.scheme?.lowercase()
    if (scheme !in setOf("http", "https")) return LiteVipChargedMediaUriAdmission.SCHEME
    if (scheme == "http" && host !in LITE_VIP_HTTP_MEDIA_HOSTS) return LiteVipChargedMediaUriAdmission.HOST
    if (uri.rawUserInfo != null || uri.rawFragment != null) return LiteVipChargedMediaUriAdmission.FORMAT
    val allowedPorts = if (scheme == "http") setOf(-1, 80) else setOf(-1, 443)
    if (uri.port !in allowedPorts) return LiteVipChargedMediaUriAdmission.PORT
    val rawPath = uri.rawPath ?: return LiteVipChargedMediaUriAdmission.PATH
    if (!rawPath.startsWith("/")) return LiteVipChargedMediaUriAdmission.PATH
    val decodedSegments = uri.path.orEmpty().split('/')
    if (decodedSegments.any { it == ".." || it == "." }) return LiteVipChargedMediaUriAdmission.PATH
    val lastSegment = decodedSegments.lastOrNull().orEmpty()
    val dotIndex = lastSegment.lastIndexOf('.')
    if (dotIndex >= 0) {
        val ext = lastSegment.substring(dotIndex + 1).lowercase()
        if (ext !in ALLOWED_LITE_MEDIA_EXTENSIONS) return LiteVipChargedMediaUriAdmission.EXTENSION
    }
    return LiteVipChargedMediaUriAdmission.SAFE
}

private val ALLOWED_LITE_MEDIA_EXTENSIONS = setOf(
    "mp3", "flac", "m4a", "aac", "ogg", "oga", "opus", "wav", "kgm", "kgg", "mp4",
)

internal fun String.isSafeLiteVipChargedMediaUri(): Boolean =
    liteVipChargedMediaUriAdmission(requireKnownExtension = false) == LiteVipChargedMediaUriAdmission.SAFE

internal fun String.liteVipPlaybackMediaUriAdmission(): LiteVipChargedMediaUriAdmission =
    liteVipChargedMediaUriAdmission(requireKnownExtension = false)

internal fun String.isSafeLiteVipPlaybackMediaUri(): Boolean =
    liteVipPlaybackMediaUriAdmission() == LiteVipChargedMediaUriAdmission.SAFE

private val LITE_VIP_HTTP_MEDIA_HOSTS = setOf(
    "fsandroid.kugou.com",
    "fsandroid.tx.kugou.com",
    "fsmobile.kugou.com",
    "fsmobile.tx.kugou.com",
    "fs.youthandroid2.kugou.com",
    "fs.youthandroid.kugou.com",
)

internal fun String.liteVipShortPathMediaUriAdmission(): LiteVipChargedMediaUriAdmission {
    val admission = liteVipPlaybackMediaUriAdmission()
    if (admission != LiteVipChargedMediaUriAdmission.SAFE) return admission
    val uri = runCatching { URI(this) }.getOrElse { return LiteVipChargedMediaUriAdmission.FORMAT }
    if (uri.scheme.equals("http", ignoreCase = true) &&
        uri.host?.lowercase() !in LITE_VIP_HTTP_MEDIA_HOSTS
    ) return LiteVipChargedMediaUriAdmission.HOST
    return LiteVipChargedMediaUriAdmission.SAFE
}

private fun JsonElement?.asObjectOrNull(): JsonObject? =
    this?.takeIf(JsonElement::isJsonObject)?.asJsonObject

private fun JsonObject.objectOrNull(name: String): JsonObject? = get(name).asObjectOrNull()

private fun JsonObject.arrayOrNull(name: String): JsonArray? =
    get(name)?.takeIf(JsonElement::isJsonArray)?.asJsonArray

private fun JsonObject.stringOrNull(name: String): String? = runCatching {
    get(name)?.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isString }?.asString
}.getOrNull()

private fun JsonObject.numericTextOrNull(name: String): String? = runCatching {
    get(name)?.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isNumber }?.asString
}.getOrNull()

private sealed interface StrictIntField {
    data object Absent : StrictIntField
    data object Invalid : StrictIntField
    data class Value(val value: Int) : StrictIntField
}

private fun JsonObject.strictIntField(name: String): StrictIntField {
    if (!has(name)) return StrictIntField.Absent
    val element = get(name) ?: return StrictIntField.Invalid
    if (!element.isJsonPrimitive) return StrictIntField.Invalid
    val primitive = element.asJsonPrimitive
    if (!primitive.isNumber && !primitive.isString) return StrictIntField.Invalid
    val raw = runCatching { primitive.asString }.getOrNull() ?: return StrictIntField.Invalid
    if (!raw.matches(Regex("-?[0-9]+"))) return StrictIntField.Invalid
    val longValue = raw.toLongOrNull() ?: return StrictIntField.Invalid
    if (longValue !in Int.MIN_VALUE.toLong()..Int.MAX_VALUE.toLong()) return StrictIntField.Invalid
    return StrictIntField.Value(longValue.toInt())
}

private fun JsonObject.requiredStrictInt(name: String): Int =
    (strictIntField(name) as? StrictIntField.Value)?.value
        ?: throw IllegalArgumentException("Missing or invalid integer field: $name")

private fun JsonObject.optionalStrictInt(name: String): Int? = when (val field = strictIntField(name)) {
    StrictIntField.Absent -> null
    StrictIntField.Invalid -> throw IllegalArgumentException("Invalid integer field: $name")
    is StrictIntField.Value -> field.value
}

private fun JsonObject.strictStringField(name: String): String? {
    if (!has(name)) return null
    val element = get(name) ?: return null
    return element.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isString }?.asString
}

private fun JsonObject.optionalStrictString(name: String): String? {
    if (!has(name)) return null
    val element = get(name) ?: throw IllegalArgumentException("Invalid string field: $name")
    if (!element.isJsonPrimitive || !element.asJsonPrimitive.isString) {
        throw IllegalArgumentException("Invalid string field: $name")
    }
    return element.asString
}

private fun JsonObject.optionalMembershipTimeEvidence(name: String): String? {
    if (!has(name)) return null
    val element = get(name)
    if (element != null && element.isJsonPrimitive && element.asJsonPrimitive.isString) {
        return element.asString
    }
    return INVALID_MEMBERSHIP_TIME_EVIDENCE
}

private const val INVALID_MEMBERSHIP_TIME_EVIDENCE = "__invalid_membership_time_evidence__"

private fun JsonObject.stringOrNumericTextField(name: String): String? {
    if (!has(name)) return null
    val element = get(name) ?: return null
    if (!element.isJsonPrimitive) return null
    val primitive = element.asJsonPrimitive
    if (!primitive.isString && !primitive.isNumber) return null
    return runCatching { primitive.asString }.getOrNull()?.takeIf(String::isNotBlank)
}

private fun JsonObject.longOrNull(name: String): Long? = runCatching {
    get(name)?.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isNumber }?.asLong
}.getOrNull()

private inline fun <T> JsonArray.mapObjectsStrict(transform: (JsonObject) -> T?): List<T>? {
    val output = mutableListOf<T>()
    for (element in this) {
        val obj = element.asObjectOrNull() ?: return null
        val transformed = transform(obj) ?: return null
        output += transformed
    }
    return output
}

private fun JsonArray.mapStringsStrict(): List<String>? {
    val values = mutableListOf<String>()
    for (element in this) {
        if (!element.isJsonPrimitive || !element.asJsonPrimitive.isString) return null
        values += element.asString
    }
    return values
}

private val ACTIVE_CONCEPT_PRODUCT_TYPES = setOf("dvip", "qvip", "svip", "wvip", "evip")
private val PROVIDER_DATE_TIME = DateTimeFormatter
    .ofPattern("uuuu-MM-dd HH:mm:ss")
    .withResolverStyle(ResolverStyle.STRICT)
private val PROVIDER_DATE = DateTimeFormatter.ISO_LOCAL_DATE.withResolverStyle(ResolverStyle.STRICT)

private fun LiteVipProductEvidence.isActiveConceptProductAt(nowEpochSeconds: Long): Boolean {
    if (busiType != "concept" || productType !in ACTIVE_CONCEPT_PRODUCT_TYPES || isVip != 1) return false
    when (val begin = parseProviderTime(vipBeginTime, dateIsEndExclusive = false)) {
        ProviderTimeField.Invalid -> return false
        is ProviderTimeField.Value -> if (begin.epochSeconds > nowEpochSeconds) return false
        ProviderTimeField.Absent -> Unit
    }
    val expiryFields = listOf(vipEndTime, paidVipExpireTime).filterNotNull()
    if (expiryFields.isEmpty()) return false
    for (rawEnd in expiryFields) {
        when (val end = parseProviderTime(rawEnd, dateIsEndExclusive = true)) {
            ProviderTimeField.Invalid -> return false
            is ProviderTimeField.Value -> if (end.epochSeconds <= nowEpochSeconds) return false
            ProviderTimeField.Absent -> Unit
        }
    }
    return true
}

private fun LiteVipProductEvidence.isProviderCurrentConceptVipForAuthorization(): Boolean {
    if (busiType != "concept" || productType !in ACTIVE_CONCEPT_PRODUCT_TYPES || isVip != 1) return false
    return hasStructurallyValidVipTimes()
}

/**
 * Current Provider VIP state wins over locally expired *valid* dates, never malformed dates.
 *
 * Provider time members are independently scoped evidence. Do not invent a single interval
 * relation between begin/end/paid-expire fields: real Concept responses can carry individually
 * valid members whose ordering is not monotonic across product/payment scopes.
 */
private fun LiteVipProductEvidence.hasStructurallyValidVipTimes(): Boolean {
    fun parse(raw: String?, endExclusive: Boolean): ProviderTimeField =
        if (raw == null || raw.isBlank()) ProviderTimeField.Absent
        else parseProviderTime(raw, endExclusive)
    val begin = parse(vipBeginTime, false)
    val end = parse(vipEndTime, true)
    val paidEnd = parse(paidVipExpireTime, true)
    return listOf(begin, end, paidEnd).none { it == ProviderTimeField.Invalid }
}

private sealed interface ProviderTimeField {
    data object Absent : ProviderTimeField
    data object Invalid : ProviderTimeField
    data class Value(val epochSeconds: Long) : ProviderTimeField
}

private fun parseProviderTime(raw: String?, dateIsEndExclusive: Boolean): ProviderTimeField {
    if (raw == null) return ProviderTimeField.Absent
    val value = raw.trim()
    if (value.isEmpty()) return ProviderTimeField.Invalid
    val zone = ZoneId.systemDefault()
    runCatching { LocalDateTime.parse(value, PROVIDER_DATE_TIME).atZone(zone).toEpochSecond() }.getOrNull()?.let {
        return ProviderTimeField.Value(it)
    }
    runCatching {
        val date = LocalDate.parse(value, PROVIDER_DATE)
        val boundary = if (dateIsEndExclusive) date.plusDays(1).atStartOfDay() else date.atStartOfDay()
        boundary.atZone(zone).toEpochSecond()
    }.getOrNull()?.let {
        return ProviderTimeField.Value(it)
    }
    return ProviderTimeField.Invalid
}
