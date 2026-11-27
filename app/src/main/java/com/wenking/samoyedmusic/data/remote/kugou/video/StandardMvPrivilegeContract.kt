package com.wenking.samoyedmusic.data.remote.kugou.video

import com.google.gson.JsonArray
import com.google.gson.JsonElement
import com.google.gson.JsonObject
import com.google.gson.JsonPrimitive
import com.google.gson.Strictness
import com.google.gson.stream.JsonReader
import com.google.gson.stream.JsonToken
import com.wenking.samoyedmusic.core.remote.KugouBackend
import com.wenking.samoyedmusic.feature.account.auth.AuthenticatedRequest
import com.wenking.samoyedmusic.feature.account.auth.AuthenticatedRequestPurpose
import java.io.StringReader

/** Matched Standard 20.8.2: jl3.g.k -> g21 -> bundled res/c/a6config_compress. */
internal const val STANDARD_MV_PRIVILEGE_ENDPOINT = "https://goodsmstore.kugou.com/v1/get_video_privilege"

internal enum class StandardMvBehavior(val wireValue: String) {
    PLAY("play"), DOWNLOAD("download");

    val purpose: AuthenticatedRequestPurpose
        get() = AuthenticatedRequestPurpose("standard-mv-privilege-$wireValue")
}

internal data class StandardMvClaim(
    val videoId: String,
    val level: Int,
    val hash: String,
    val behavior: StandardMvBehavior,
    val sessionGeneration: Long,
) {
    init {
        require(videoId.matches(Regex("[1-9][0-9]{0,9}")) && videoId.toLong() <= Int.MAX_VALUE)
        require(hash.matches(Regex("[0-9a-f]{32}")))
        require(level in 2..5 && sessionGeneration >= 0)
    }

    override fun toString(): String = "StandardMvClaim(level=$level, behavior=$behavior)"
}

internal enum class StandardMvDecision {
    GRANTED, DENIED, UNKNOWN, INVALID_RESPONSE, STALE_SESSION, DOWNGRADED,
    PROVIDER_REJECTED, TRANSPORT_ERROR, AUTH_REQUIRED, ROUTE_REJECTED,
}

internal enum class StandardMvValidation {
    CLAIM_MISMATCH, DATA_COUNT, PARENT_ID, PARENT_HASH, EXACT_COUNT, EXACT_HASH, MALFORMED,
}

/** No payload, URL, credential, account identity or arbitrary provider message is retained here. */
internal data class StandardMvPrivilegeResult(
    val decision: StandardMvDecision,
    val claim: StandardMvClaim,
    val providerStatus: Int? = null,
    val providerErrorCode: Int? = null,
    val httpStatus: Int? = null,
    val rowStatus: Int? = null,
    val privilege: Int? = null,
    val payType: Int? = null,
    val failProcess: Int? = null,
    val saleMode: Int? = null,
    val fromRelateGoods: Boolean = false,
    val validation: StandardMvValidation? = null,
    val dataRows: Int? = null,
    val parentLevel: Int? = null,
    val relatedExactMatches: Int? = null,
) {
    fun sanitizedSummary(): String =
        "behavior=${claim.behavior.wireValue} level=${claim.level} decision=$decision " +
            "http=$httpStatus status=$providerStatus error=$providerErrorCode " +
            "row_status=$rowStatus privilege=$privilege pay_type=$payType " +
            "fail_process=$failProcess sale_mode=$saleMode relate_goods=$fromRelateGoods " +
            "validation=$validation data_rows=$dataRows parent_level=$parentLevel related_exact_matches=$relatedExactMatches"
}

internal object StandardMvPrivilegeContract {
    /** dl5.e.e -> hl3.p.G/H: native numeric id + hash. No invented type or level. */
    fun resourceJson(claim: StandardMvClaim): String = JsonArray().apply {
        add(JsonObject().apply { addProperty("id", claim.videoId.toInt()); addProperty("hash", claim.hash) })
    }.toString()

    fun logicalForm(claim: StandardMvClaim): Map<String, String> = linkedMapOf(
        "behavior" to claim.behavior.wireValue,
        "area_code" to "1", // oh3.a.o default, not geolocation or account data.
        "relate" to "1",
        "resource" to resourceJson(claim),
    )

    /** Local command only; level is deliberately NOT a provider resource field. */
    fun logicalBody(claim: StandardMvClaim): String = JsonObject().apply {
        addProperty("id", claim.videoId.toInt()); addProperty("level", claim.level); addProperty("hash", claim.hash)
    }.toString()

    fun request(claim: StandardMvClaim): AuthenticatedRequest = AuthenticatedRequest(
        backend = KugouBackend.STANDARD, purpose = claim.behavior.purpose,
        endpoint = STANDARD_MV_PRIVILEGE_ENDPOINT, method = "POST", body = logicalBody(claim),
    )

    fun accept(original: StandardMvClaim, responseFor: StandardMvClaim, currentGeneration: Long, raw: String): StandardMvPrivilegeResult {
        fun result(d: StandardMvDecision, status: Int? = null, error: Int? = null,
            validation: StandardMvValidation? = null, dataRows: Int? = null, parentLevel: Int? = null,
            relatedExactMatches: Int? = null) = StandardMvPrivilegeResult(d, original, status, error,
                validation = validation, dataRows = dataRows, parentLevel = parentLevel, relatedExactMatches = relatedExactMatches)
        if (original.sessionGeneration != currentGeneration) return result(StandardMvDecision.STALE_SESSION)
        if (original != responseFor) return result(StandardMvDecision.INVALID_RESPONSE, validation = StandardMvValidation.CLAIM_MISMATCH)
        return try {
            val root = strictMvObject(raw)
            val status = root.mvInt("status")
            val error = root.mvInt("error_code")
            if (error != 0) return result(StandardMvDecision.PROVIDER_REJECTED, status, error)
            if (status != 1) return result(StandardMvDecision.UNKNOWN, status, error)
            val rows = root.getAsJsonArray("data") ?: error("Missing data")
            if (rows.size() != 1) return result(StandardMvDecision.INVALID_RESPONSE, status, error, StandardMvValidation.DATA_COUNT, rows.size())
            val parent = rows.single().asJsonObject
            // Bounded shape diagnostics only; never retain a row, native ID or hash.
            val parentLevel = runCatching { parent.mvInt("level").takeIf { it in 1..5 } }.getOrNull()
            val relatedExact = runCatching { parent.getAsJsonArray("relate_goods")?.count {
                val obj = it.takeIf(JsonElement::isJsonObject)?.asJsonObject
                obj?.optNonNegMvInt("level") == original.level && obj?.optMvHash() == original.hash
            } }.getOrNull()
            if (parent.mvInt("id").toString() != original.videoId) {
                return result(StandardMvDecision.INVALID_RESPONSE, status, error, StandardMvValidation.PARENT_ID, rows.size(), parentLevel, relatedExact)
            }
            require(parent.mvInt("level") in 1..5)
            val candidates = mutableListOf(parent to false)
            if (parent.has("relate_goods")) {
                val related = parent.get("relate_goods")
                require(related != null && related.isJsonArray && related.asJsonArray.size() <= 5)
                related.asJsonArray.forEach { child ->
                    val row = child.takeIf(JsonElement::isJsonObject)?.asJsonObject ?: return@forEach
                    require(!row.has("relate_goods"))
                    val childId = row.optNonNegMvInt("id")?.toString()
                    require(childId == null || childId == "0" || childId == original.videoId)
                    candidates += row to true
                }
            }
            // Filter to requested rendition level first so malformed/non-target sibling rows
            // never block an exact rendition row (STD-05).
            val exact = candidates.filter { (row, _) -> row.optNonNegMvInt("level") == original.level }
            if (exact.isEmpty()) {
                return result(
                    if (candidates.any { (row, _) -> row.optNonNegMvInt("level")?.let { it < original.level } == true }) {
                        StandardMvDecision.DOWNGRADED
                    } else {
                        StandardMvDecision.UNKNOWN
                    },
                    status,
                    error,
                )
            }
            exact.forEach { (row, _) ->
                require(row.mvInt("level") in 1..5)
                row.mvHash()
                require(row.mvInt("status") >= 0)
                listOf("privilege", "pay_type", "fail_process", "sale_mode").forEach { row.optNonNegMvInt(it) }
            }
            val distinctExact = exact.distinctBy { (row, _) ->
                listOf(
                    row.optNonNegMvInt("id")?.takeIf { it > 0 }?.toString() ?: original.videoId,
                    row.mvHash(),
                    row.mvInt("level"),
                    row.mvInt("status"),
                    row.optNonNegMvInt("privilege") ?: 0,
                    row.optNonNegMvInt("pay_type") ?: 0,
                    row.optNonNegMvInt("fail_process") ?: 0,
                    row.optNonNegMvInt("sale_mode") ?: 0,
                )
            }
            if (distinctExact.size != 1) return result(StandardMvDecision.INVALID_RESPONSE, status, error, StandardMvValidation.EXACT_COUNT, rows.size(), parentLevel, relatedExact)
            if (distinctExact.single().first.mvHash() != original.hash) return result(StandardMvDecision.INVALID_RESPONSE, status, error, StandardMvValidation.EXACT_HASH, rows.size(), parentLevel, relatedExact)
            val (row, related) = exact.firstOrNull { it.second } ?: distinctExact.single()
            val rowStatus = row.mvInt("status")
            val privilegeValue = row.optNonNegMvInt("privilege") ?: 0
            val payTypeValue = row.optNonNegMvInt("pay_type") ?: 0
            val failProcessValue = row.optNonNegMvInt("fail_process") ?: 0
            val saleModeValue = row.optNonNegMvInt("sale_mode") ?: 0
            // Official dl5.f.j -> i1.r0 -> p0/c0 tests bits 1|2|4 of RESOURCE status.
            // Unknown bits / failure processing are kept unresolved, never promoted to a grant.
            val decision = when {
                rowStatus == 0 -> StandardMvDecision.DENIED
                rowStatus > 7 || failProcessValue != 0 -> StandardMvDecision.UNKNOWN
                else -> StandardMvDecision.GRANTED
            }
            StandardMvPrivilegeResult(
                decision, original, status, error, rowStatus = rowStatus,
                privilege = privilegeValue, payType = payTypeValue,
                failProcess = failProcessValue, saleMode = saleModeValue, fromRelateGoods = related,
            )
        } catch (_: Exception) { result(StandardMvDecision.INVALID_RESPONSE, validation = StandardMvValidation.MALFORMED) }
    }
}

/** Strict, duplicate-rejecting and bounded JSON reader; Gson scalar coercion cannot create rights. */
internal fun strictMvObject(body: String): JsonObject {
    require(body.length in 1..262_144)
    JsonReader(StringReader(body)).use { reader ->
        reader.strictness = Strictness.STRICT
        fun read(depth: Int): JsonElement {
            // root/data/resource/relate_goods/child/info/value reaches depth 6 in official rows.
            require(depth <= 8)
            return when (reader.peek()) {
                JsonToken.BEGIN_OBJECT -> JsonObject().apply {
                    reader.beginObject()
                    while (reader.hasNext()) {
                        require(size() < 64)
                        val name = reader.nextName(); require(!has(name)); add(name, read(depth + 1))
                    }
                    reader.endObject()
                }
                JsonToken.BEGIN_ARRAY -> JsonArray().apply {
                    reader.beginArray()
                    while (reader.hasNext()) { require(size() < 32); add(read(depth + 1)) }
                    reader.endArray()
                }
                JsonToken.STRING -> JsonPrimitive(reader.nextString())
                JsonToken.NUMBER -> {
                    val text = reader.nextString(); require(Regex("-?(0|[1-9][0-9]*)").matches(text))
                    JsonPrimitive(text.toLong())
                }
                JsonToken.BOOLEAN -> JsonPrimitive(reader.nextBoolean())
                JsonToken.NULL -> { reader.nextNull(); com.google.gson.JsonNull.INSTANCE }
                else -> error("Invalid JSON")
            }
        }
        val value = read(0).asJsonObject
        require(reader.peek() == JsonToken.END_DOCUMENT)
        return value
    }
}

internal fun JsonObject.mvInt(name: String): Int {
    val value = get(name)?.takeIf { it.isJsonPrimitive }?.asJsonPrimitive ?: error("Missing numeric field")
    require(value.isNumber)
    return value.asLong.also { require(it in Int.MIN_VALUE..Int.MAX_VALUE) }.toInt()
}

private fun JsonObject.optNonNegMvInt(name: String): Int? {
    val element = get(name)
    if (element == null || element.isJsonNull) return null
    val value = mvInt(name)
    require(value >= 0)
    return value
}

private fun JsonObject.mvHash(): String {
    val value = get("hash")?.takeIf { it.isJsonPrimitive }?.asJsonPrimitive ?: error("Missing hash")
    require(value.isString && Regex("[0-9a-fA-F]{32}").matches(value.asString))
    return value.asString.lowercase()
}

private fun JsonObject.optMvHash(): String? = runCatching { mvHash() }.getOrNull()
