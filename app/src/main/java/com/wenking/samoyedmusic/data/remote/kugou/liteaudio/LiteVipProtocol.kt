package com.wenking.samoyedmusic.data.remote.kugou.liteaudio

import com.google.gson.JsonArray
import com.google.gson.JsonElement
import com.google.gson.JsonObject
import com.google.gson.JsonParser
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
) {
    val hasActiveConceptVip: Boolean
        get() = products.any { it.busiType == "concept" && it.isVip == 1 }
}

internal sealed interface LiteVipEntitlementParseResult {
    data class Success(val entitlement: LiteAccountEntitlement) : LiteVipEntitlementParseResult
    data class ProviderFailure(val errorCode: Int?, val message: String?) : LiteVipEntitlementParseResult
    data object InvalidResponse : LiteVipEntitlementParseResult
}

internal class LiteVipEntitlementParser {
    fun parse(
        body: String,
        expectedAccount: AccountIdentity,
        sessionGeneration: SessionGeneration,
    ): LiteVipEntitlementParseResult = runCatching {
        val root = JsonParser.parseString(body).asObjectOrNull()
            ?: return LiteVipEntitlementParseResult.InvalidResponse
        val status = root.intOrNull("status") ?: return LiteVipEntitlementParseResult.InvalidResponse
        val errorCode = root.intOrNull("error_code")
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
        val providerVipType = data.intOrNull("vip_type")
            ?.takeIf { it >= 0 }
            ?: return LiteVipEntitlementParseResult.InvalidResponse
        val products = when {
            !data.has("busi_vip") -> emptyList()
            data.arrayOrNull("busi_vip") == null -> return LiteVipEntitlementParseResult.InvalidResponse
            else -> data.arrayOrNull("busi_vip")!!.mapObjectsStrict { product ->
                val productType = product.stringOrNull("product_type")?.takeIf(String::isNotBlank)
                    ?: return@mapObjectsStrict null
                val isVip = product.intOrNull("is_vip") ?: return@mapObjectsStrict null
                val isPaidVip = product.intOrNull("is_paid_vip") ?: return@mapObjectsStrict null
                LiteVipProductEvidence(
                    busiType = product.stringOrNull("busi_type"),
                    productType = productType,
                    isVip = isVip,
                    isPaidVip = isPaidVip,
                    purchasedType = product.intOrNull("purchased_type"),
                    vipBeginTime = product.stringOrNull("vip_begin_time"),
                    vipEndTime = product.stringOrNull("vip_end_time"),
                    paidVipExpireTime = product.stringOrNull("paid_vip_expire_time"),
                    yType = product.intOrNull("y_type"),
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
    fun parse(body: String): LiteVipPrivilegeParseResult = runCatching {
        val root = JsonParser.parseString(body).asObjectOrNull()
            ?: return LiteVipPrivilegeParseResult.InvalidResponse
        val status = root.intOrNull("status") ?: return LiteVipPrivilegeParseResult.InvalidResponse
        val errorCode = root.intOrNull("error_code") ?: return LiteVipPrivilegeParseResult.InvalidResponse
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
        val children = when {
            !row.has("relate_goods") -> emptyList()
            row.arrayOrNull("relate_goods") == null -> return LiteVipPrivilegeParseResult.InvalidResponse
            else -> row.arrayOrNull("relate_goods")!!.mapObjectsStrict(::parsePrivilegeRow)
                ?: return LiteVipPrivilegeParseResult.InvalidResponse
        }
        LiteVipPrivilegeParseResult.Success(
            LitePrivilegeEvidence(status, errorCode, null, top, children),
        )
    }.getOrElse { LiteVipPrivilegeParseResult.InvalidResponse }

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
        val grant = parseGrant(row.objectOrNull("tracker_info"))
        return LitePrivilegeRenditionEvidence(
            quality = qualityFromEvidence(row.stringOrNull("quality"), row.intOrNull("level")),
            level = row.intOrNull("level"),
            hash = hash,
            status = row.intOrNull("status"),
            privilege = row.intOrNull("privilege"),
            failProcess = row.intOrNull("fail_process"),
            payType = row.intOrNull("pay_type"),
            albumAudioId = albumAudioId,
            grant = grant,
        )
    }

    private fun parseGrant(tracker: JsonObject?): LiteVipContentGrantEvidence? {
        tracker ?: return null
        val auth = tracker.stringOrNull("auth")
        val moduleId = tracker.intOrNull("module_id")
        val openTime = tracker.stringOrNull("open_time")
        val ticket = tracker.stringOrNull("ticket")
        val anyGrantField = auth != null || moduleId != null || openTime != null || ticket != null
        if (!anyGrantField) return null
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

private fun qualityFromEvidence(quality: String?, level: Int?): AudioQuality? =
    kugouAudioQuality(quality) ?: when (level) {
        2 -> AudioQuality.Standard
        4 -> AudioQuality.HighQuality
        5 -> AudioQuality.SuperQuality
        6 -> AudioQuality.HiRes
        else -> null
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

internal class LiteChargedSourceParser {
    fun parse(body: String): LiteChargedSourceParseResult = runCatching {
        val root = JsonParser.parseString(body).asObjectOrNull()
            ?: return LiteChargedSourceParseResult.InvalidResponse
        val status = root.intOrNull("status") ?: return LiteChargedSourceParseResult.InvalidResponse
        val urls = when (val array = root.arrayOrNull("url")) {
            null -> emptyList()
            else -> array.mapStringsStrict() ?: return LiteChargedSourceParseResult.InvalidResponse
        }
        val backupUrls = buildList {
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
        val returnedHash = root.stringOrNull("hash")?.let {
            if (it.matches(Regex("[0-9a-fA-F]{32}"))) it.lowercase() else return LiteChargedSourceParseResult.InvalidResponse
        }
        val standardHash = root.stringOrNull("std_hash")?.let {
            if (it.matches(Regex("[0-9a-fA-F]{32}"))) it.lowercase() else return LiteChargedSourceParseResult.InvalidResponse
        }
        val failProcess = root.arrayOrNull("fail_process")?.mapStringsStrict()
            ?: if (root.has("fail_process")) return LiteChargedSourceParseResult.InvalidResponse else emptyList()
        LiteChargedSourceParseResult.Success(
            LiteChargedSourceEvidence(
                status = status,
                errcode = root.intOrNull("errcode"),
                errorCode = root.intOrNull("error_code"),
                error = root.stringOrNull("error") ?: root.stringOrNull("errmsg"),
                urls = urls,
                backupUrls = backupUrls,
                returnedHash = returnedHash,
                standardHash = standardHash,
                extName = root.stringOrNull("extName"),
                timeLengthSeconds = root.longOrNull("timeLength"),
                bitRate = root.intOrNull("bitRate"),
                fileSize = root.longOrNull("fileSize"),
                failProcess = failProcess,
                hasHashOffset = root.get("hash_offset")?.let { it.isJsonObject && it.asJsonObject.size() > 0 } == true,
            ),
        )
    }.getOrElse { LiteChargedSourceParseResult.InvalidResponse }
}

internal fun String.isSafeLiteVipChargedMediaUri(): Boolean = runCatching {
    if (isBlank() || this != trim() || any { it.isWhitespace() || it.isISOControl() }) return false
    val uri = URI(this)
    val host = uri.host?.lowercase()?.takeIf(String::isNotBlank) ?: return false
    if (uri.scheme?.lowercase() != "https" || uri.rawUserInfo != null || uri.rawFragment != null) return false
    if (uri.port !in setOf(-1, 443)) return false
    if (!(host == "kugou.com" || host.endsWith(".kugou.com"))) return false
    if (uri.rawPath != uri.path || !uri.path.startsWith("/")) return false
    val extension = uri.path.substringAfterLast('.', "").lowercase()
    extension in setOf("mp3", "flac")
}.getOrDefault(false)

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

private fun JsonObject.intOrNull(name: String): Int? = runCatching {
    get(name)?.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isNumber }?.asInt
}.getOrNull()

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
