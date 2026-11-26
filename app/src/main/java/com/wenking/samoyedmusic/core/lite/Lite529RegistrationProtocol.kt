package com.wenking.samoyedmusic.core.lite

import com.google.gson.stream.JsonReader
import com.google.gson.stream.JsonToken
import com.google.gson.Strictness
import java.io.StringReader
import java.math.BigInteger
import java.nio.ByteBuffer
import java.nio.charset.CodingErrorAction
import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import java.util.Base64
import java.util.Collections

/** Source-backed fixed profile for Lite 5.2.9 / versionCode 11590 initial DFID registration. */
object Lite529RegistrationProfile {
    const val METHOD = "POST"
    const val HOST = "userservice.kugou.com"
    const val PATH = "/risk/v2/r_register_dev"
    const val DFID_ABSENT = "-"
    const val PLATID = "1"
    const val APPID = "3116"
    const val PART = "0"
    const val CLIENTVER = "11590"
    const val USERID = "0"
    const val SIGNING_SALT = "LnT6xpN3khm36zse0QzvmgTZ3waWdRSA"
    const val CONTENT_TYPE = "application/json;charset=utf-8"
    val QUERY_ORDER: List<String> = Collections.unmodifiableList(listOf(
        "p", "dfid", "platid", "signature", "appid",
        "part", "mid", "clientver", "clienttime", "userid",
    ))
}

/**
 * Original source path: SystemUtils.A1(context) -> e4.P(SystemUtils.c1(context)),
 * c1 -> es.b.i. In the accepted privacy-denied/cold branch the source string is empty.
 * e4.P invokes m2.e (MD5) then converts the unsigned hexadecimal digest to decimal.
 */
object Lite529MidDeriver {
    fun privacyDenied(): String = fromOriginalDeviceString("")

    internal fun fromOriginalDeviceString(source: String): String {
        val digest = MessageDigest.getInstance("MD5")
            .digest(source.toByteArray(StandardCharsets.UTF_8))
        val lowerHex = digest.joinToString(separator = "") { "%02x".format(it.toInt() and 0xff) }
        return BigInteger(lowerHex, 16).toString(10)
    }
}

/**
 * Request-local result of the original Lite 5.2.9 native generation path.
 * p is the actual 128-byte RSA ciphertext encoded as 256 lower-case hexadecimal characters.
 * decryptResponse must remain bound to the key cache entry created by this same generation.
 */
data class Lite529NativeMaterial(
    val p: String,
    val encryptedDescriptorHex: String,
    val nativeHeaders: Map<String, String> = emptyMap(),
    val decryptResponse: (ByteArray) -> ByteArray?,
)

fun interface Lite529NativeRuntime {
    fun generate(descriptorUtf8: ByteArray): Lite529NativeMaterial
}

data class Lite529PreparedRequest(
    val attempt: LiteAttempt,
    val p: String,
    val clientTimeSeconds: Long,
    val body: String,
    val signature: String,
    val orderedQuery: List<Pair<String, String>>,
    val headers: List<Pair<String, String>>,
    val canonicalUnsignedQuery: String,
    val bodySha256: String,
    val pSha256: String,
    val descriptorSha256: String,
    val material: Lite529NativeMaterial,
) {
    val method: String get() = Lite529RegistrationProfile.METHOD
    val path: String get() = Lite529RegistrationProfile.PATH
    val host: String get() = Lite529RegistrationProfile.HOST
    val redirectsAllowed: Boolean get() = false
}

object Lite529RequestBuilder {
    private val pRegex = Regex("^[0-9a-f]{256}$")
    private val hexRegex = Regex("^(?:[0-9a-f]{2})+$")

    fun build(
        attempt: LiteAttempt,
        descriptorJson: String,
        nativeRuntime: Lite529NativeRuntime,
        clientTimeMillis: Long,
    ): Lite529PreparedRequest {
        require(clientTimeMillis > 0) { "clientTimeMillis must be positive" }
        val descriptorBytes = descriptorJson.toByteArray(StandardCharsets.UTF_8)
        val material = nativeRuntime.generate(descriptorBytes)
        require(pRegex.matches(material.p)) { "Lite 5.2.9 p must be 256 lower-case hex characters" }
        require(hexRegex.matches(material.encryptedDescriptorHex)) {
            "Native encrypted descriptor must be non-empty lower-case hexadecimal"
        }
        val body = Base64.getEncoder().encodeToString(material.encryptedDescriptorHex.hexToBytes())
        val seconds = clientTimeMillis / 1000L
        val unsigned = linkedMapOf(
            "appid" to Lite529RegistrationProfile.APPID,
            "platid" to Lite529RegistrationProfile.PLATID,
            "clientver" to Lite529RegistrationProfile.CLIENTVER,
            "clienttime" to seconds.toString(),
            "mid" to attempt.protocolMid,
            "userid" to Lite529RegistrationProfile.USERID,
            "part" to Lite529RegistrationProfile.PART,
            "p" to material.p,
            "dfid" to Lite529RegistrationProfile.DFID_ABSENT,
        )
        val canonical = unsigned.keys.sorted().joinToString(separator = "") {
            it + "=" + unsigned.getValue(it)
        }
        val signature = md5Hex(
            (Lite529RegistrationProfile.SIGNING_SALT + canonical + body +
                Lite529RegistrationProfile.SIGNING_SALT).toByteArray(StandardCharsets.UTF_8)
        )
        val finalMap = unsigned.toMutableMap().also { it["signature"] = signature }
        val ordered = Lite529RegistrationProfile.QUERY_ORDER.map { it to finalMap.getValue(it) }
        val headers = buildList {
            material.nativeHeaders["KG-DEVID"]?.let { add("KG-DEVID" to it) }
            add("signature" to signature)
            material.nativeHeaders["KG-CLIENTTIMEMS"]?.let { add("KG-CLIENTTIMEMS" to it) }
            material.nativeHeaders["clienttime"]?.let { add("clienttime" to it) }
            add("Content-Type" to Lite529RegistrationProfile.CONTENT_TYPE)
        }
        return Lite529PreparedRequest(
            attempt = attempt,
            p = material.p,
            clientTimeSeconds = seconds,
            body = body,
            signature = signature,
            orderedQuery = Collections.unmodifiableList(ArrayList(ordered)),
            headers = Collections.unmodifiableList(ArrayList(headers)),
            canonicalUnsignedQuery = canonical,
            bodySha256 = sha256Hex(body.toByteArray(StandardCharsets.UTF_8)),
            pSha256 = sha256Hex(material.p.toByteArray(StandardCharsets.US_ASCII)),
            descriptorSha256 = sha256Hex(descriptorBytes),
            material = material,
        )
    }
}

sealed interface Lite529Admission {
    data class Accepted(
        val dfid: String,
        val provenance: String = "SYNTHETIC_SOURCE_BACKED_NOT_PROVIDER_ISSUED",
    ) : Lite529Admission

    data class Rejected(
        val reason: Reason,
        internal val diagnostic: Diagnostic = when (reason) {
            Reason.NO_ACTIVE_EXCHANGE, Reason.STALE_ATTEMPT -> Diagnostic.REQUEST_BINDING_FAILED
            Reason.HTTP_NOT_200 -> Diagnostic.HTTP_NOT_200
            Reason.DECRYPT_FAILED -> Diagnostic.DECRYPT_FAILED
            Reason.MALFORMED_RESPONSE -> Diagnostic.JSON_SYNTAX_INVALID
            Reason.BUSINESS_REJECTED -> Diagnostic.BUSINESS_STATUS_REJECTED
            Reason.INVALID_DFID -> Diagnostic.DFID_INVALID
            Reason.PERSISTENCE_REJECTED -> Diagnostic.PERSISTENCE_REJECTED
        },
    ) : Lite529Admission

    /** Fixed codes only. Never attach field names/values, parser paths or exception messages. */
    enum class Diagnostic {
        DECRYPT_FAILED, UTF8_INVALID, JSON_SYNTAX_INVALID, DUPLICATE_MEMBER,
        ROOT_SHAPE_INVALID, KNOWN_FIELD_MISSING, KNOWN_FIELD_TYPE_INVALID,
        KNOWN_FIELD_NUMBER_UNSUPPORTED, BUSINESS_STATUS_REJECTED, SCHEME_UNSUPPORTED,
        DFID_INVALID, REQUEST_BINDING_FAILED, HTTP_NOT_200, PERSISTENCE_REJECTED,
    }

    enum class Reason {
        NO_ACTIVE_EXCHANGE,
        STALE_ATTEMPT,
        HTTP_NOT_200,
        DECRYPT_FAILED,
        MALFORMED_RESPONSE,
        BUSINESS_REJECTED,
        INVALID_DFID,
        PERSISTENCE_REJECTED,
    }
}

/**
 * Single-process one-shot owner. It exposes no network dispatch operation: R7 terminates at a
 * fully prepared preconnection request. A response is admissible only for the exact in-memory
 * exchange that still owns the matching request-local decrypt relationship.
 */
class Lite529RegistrationOwner @JvmOverloads constructor(
    private val store: SamoyedLiteRegistrationStore,
    private val nativeRuntime: Lite529NativeRuntime = SamoyedLite529JceNativeRuntime(),
) {
    private val ownerLock = Any()
    private var active: Lite529PreparedRequest? = null
    private var dispatchClaimed = false

    /** Production entry: collect own public context and build the descriptor before crypto. */
    fun prepareFromContext(context: android.content.Context, clientTimeMillis: Long = System.currentTimeMillis()): Lite529PreparedRequest {
        val descriptor = Lite529RegistrationDescriptorBuilder.build(LitePublicEnvironmentCollector.collect(context))
        return prepareOffline(Lite529RegistrationDescriptorBuilder.serialize(descriptor), clientTimeMillis)
    }

    fun prepareOffline(
        descriptorJson: String,
        clientTimeMillis: Long,
        mid: String = Lite529MidDeriver.privacyDenied(),
    ): Lite529PreparedRequest = synchronized(ownerLock) {
        // A credential reset advances durable authority while this application owner survives.
        // Retire only a provably stale exchange; a current exchange still excludes concurrency.
        if (active?.let { !store.isCurrent(it.attempt) } == true) active = null
        check(active == null) { "Lite registration owner already has an active exchange" }
        val attempt = store.beginOneShot(mid)
        val prepared = Lite529RequestBuilder.build(attempt, descriptorJson, nativeRuntime, clientTimeMillis)
        check(store.bindPreparedRequest(attempt, prepared.pSha256, prepared.signature, prepared.bodySha256)) {
            "Unable to bind prepared Lite request to spent attempt"
        }
        active = prepared
        dispatchClaimed = false
        prepared
    }

    /** Reserve transport once for this exact active exchange; durable spend already precedes crypto. */
    internal fun claimDispatch(prepared: Lite529PreparedRequest) = synchronized(ownerLock) {
        check(active === prepared && !dispatchClaimed && store.isCurrent(prepared.attempt)) {
            "No current undispatched Lite exchange"
        }
        check(store.preparedBinding(prepared.attempt) ==
            LitePreparedBinding(prepared.pSha256, prepared.signature, prepared.bodySha256))
        check(store.claimTransport(prepared.attempt)) { "Registration dispatch was not durably claimed" }
        dispatchClaimed = true
    }

    fun admitLocalResponse(
        prepared: Lite529PreparedRequest,
        httpStatus: Int,
        encryptedResponse: ByteArray,
    ): Lite529Admission = admitResponse(prepared, httpStatus, encryptedResponse, "SYNTHETIC_SOURCE_BACKED_NOT_PROVIDER_ISSUED")

    internal fun admitProviderResponse(prepared: Lite529PreparedRequest, httpStatus: Int, encryptedResponse: ByteArray): Lite529Admission =
        admitResponse(prepared, httpStatus, encryptedResponse, "PROVIDER_ISSUED")

    private fun admitResponse(
        prepared: Lite529PreparedRequest,
        httpStatus: Int,
        encryptedResponse: ByteArray,
        provenance: String,
    ): Lite529Admission = synchronized(ownerLock) {
        val current = active
        if (current !== prepared) {
            return@synchronized Lite529Admission.Rejected(Lite529Admission.Reason.NO_ACTIVE_EXCHANGE)
        }
        // One response callback consumes the in-memory exchange regardless of outcome.
        // This prevents malformed/business-failed/HTTP-failed callbacks from being followed
        // by a second admission attempt for the same durable one-shot request.
        active = null
        if (!store.isCurrent(prepared.attempt) ||
            store.preparedBinding(prepared.attempt) !=
            LitePreparedBinding(prepared.pSha256, prepared.signature, prepared.bodySha256)
        ) {
            return@synchronized Lite529Admission.Rejected(Lite529Admission.Reason.STALE_ATTEMPT)
        }
        if (httpStatus != 200) {
            return@synchronized Lite529Admission.Rejected(Lite529Admission.Reason.HTTP_NOT_200)
        }
        val plaintext = runCatching { prepared.material.decryptResponse(encryptedResponse) }.getOrNull()
            ?: return@synchronized Lite529Admission.Rejected(Lite529Admission.Reason.DECRYPT_FAILED)
        val parsed = when (val result = Lite529StrictResponseParser.parse(plaintext)) {
            is Lite529ParseResult.Success -> result.response
            is Lite529ParseResult.Failure -> {
                val reason = when (result.diagnostic) {
                    Lite529Admission.Diagnostic.BUSINESS_STATUS_REJECTED,
                    Lite529Admission.Diagnostic.SCHEME_UNSUPPORTED -> Lite529Admission.Reason.BUSINESS_REJECTED
                    else -> Lite529Admission.Reason.MALFORMED_RESPONSE
                }
                return@synchronized Lite529Admission.Rejected(reason, result.diagnostic)
            }
        }
        if (!LiteDfidRules.isValid(parsed.dfid)) {
            return@synchronized Lite529Admission.Rejected(Lite529Admission.Reason.INVALID_DFID)
        }
        if (!store.persistValidatedDfid(prepared.attempt, parsed.dfid)) {
            return@synchronized Lite529Admission.Rejected(Lite529Admission.Reason.PERSISTENCE_REJECTED)
        }
        Lite529Admission.Accepted(parsed.dfid, provenance)
    }

    /** Unknown or failed transport intentionally leaves the durable attempt spent. */
    fun abandonInMemoryExchange() = synchronized(ownerLock) {
        active = null
    }
}

private data class ParsedLite529Response(
    val status: Int,
    val errorCode: Int,
    val errcode: Int?,
    val dfid: String,
    val scheme: Int,
)

private sealed interface Lite529ParseResult {
    data class Success(val response: ParsedLite529Response) : Lite529ParseResult
    data class Failure(val diagnostic: Lite529Admission.Diagnostic) : Lite529ParseResult
}

private object Lite529StrictResponseParser {
    private class Rejection(val diagnostic: Lite529Admission.Diagnostic) : RuntimeException()
    private fun reject(diagnostic: Lite529Admission.Diagnostic): Nothing = throw Rejection(diagnostic)

    fun parse(bytes: ByteArray): Lite529ParseResult {
        val decoded = try { StandardCharsets.UTF_8.newDecoder()
            .onMalformedInput(CodingErrorAction.REPORT)
            .onUnmappableCharacter(CodingErrorAction.REPORT)
            .decode(ByteBuffer.wrap(bytes))
            .toString()
        } catch (_: java.nio.charset.CharacterCodingException) {
            return Lite529ParseResult.Failure(Lite529Admission.Diagnostic.UTF8_INVALID)
        }
        return try {
            // Validate the entire envelope BEFORE interpreting fields or business status.
            // A missing/type-invalid field cannot hide a duplicate or invalid unknown subtree.
            JsonReader(StringReader(decoded)).use { reader ->
                reader.strictness = Strictness.STRICT
                reader.consumeUnknownStrictValue()
                if (reader.peek() != JsonToken.END_DOCUMENT) reject(Lite529Admission.Diagnostic.JSON_SYNTAX_INVALID)
            }
            Lite529ParseResult.Success(readFields(decoded))
        } catch (failure: Rejection) {
            Lite529ParseResult.Failure(failure.diagnostic)
        } catch (_: Exception) {
            Lite529ParseResult.Failure(Lite529Admission.Diagnostic.JSON_SYNTAX_INVALID)
        }
    }

    private fun readFields(decoded: String): ParsedLite529Response =
        StringReader(decoded).use { input ->
            JsonReader(input).use { reader ->
                reader.strictness = Strictness.STRICT
                if (reader.peek() != JsonToken.BEGIN_OBJECT) reject(Lite529Admission.Diagnostic.ROOT_SHAPE_INVALID)
                reader.beginObject()
                var status: Int? = null
                // Original UpdateDfidResult primitive fields default to zero when absent.
                // Explicit null and noncanonical numeric tokens remain locally rejected.
                var errorCode = 0
                var errcode: Int? = null
                var dfid: String? = null
                var scheme = 0
                var dataPresent = false
                var dataNull = false
                while (reader.hasNext()) {
                    val name = reader.nextName()
                    when (name) {
                        "status" -> status = reader.strictInt()
                        "error_code" -> errorCode = reader.strictInt()
                        "errcode" -> errcode = reader.strictInt()
                        "data" -> {
                            dataPresent = true
                            if (reader.peek() == JsonToken.NULL) {
                                reader.nextNull()
                                dataNull = true
                                continue
                            }
                            if (reader.peek() != JsonToken.BEGIN_OBJECT) reject(Lite529Admission.Diagnostic.KNOWN_FIELD_TYPE_INVALID)
                            reader.beginObject()
                            while (reader.hasNext()) {
                                val dataName = reader.nextName()
                                when (dataName) {
                                    "dfid" -> {
                                        if (reader.peek() != JsonToken.STRING) reject(Lite529Admission.Diagnostic.KNOWN_FIELD_TYPE_INVALID)
                                        dfid = reader.nextString()
                                    }
                                    "scheme" -> scheme = reader.strictInt()
                                    else -> reader.consumeUnknownStrictValue()
                                }
                            }
                            reader.endObject()
                        }
                        else -> reader.consumeUnknownStrictValue()
                    }
                }
                reader.endObject()
                val requiredStatus = status ?: reject(Lite529Admission.Diagnostic.KNOWN_FIELD_MISSING)
                if (requiredStatus != 1 || errorCode != 0 || (errcode != null && errcode != 0)) {
                    reject(Lite529Admission.Diagnostic.BUSINESS_STATUS_REJECTED)
                }
                if (!dataPresent) reject(Lite529Admission.Diagnostic.KNOWN_FIELD_MISSING)
                if (dataNull) reject(Lite529Admission.Diagnostic.KNOWN_FIELD_TYPE_INVALID)
                val requiredDfid = dfid ?: reject(Lite529Admission.Diagnostic.KNOWN_FIELD_MISSING)
                if (scheme != 0) reject(Lite529Admission.Diagnostic.SCHEME_UNSUPPORTED)
                ParsedLite529Response(
                    status = requiredStatus,
                    errorCode = errorCode,
                    errcode = errcode,
                    dfid = requiredDfid,
                    scheme = scheme,
                )
            }
        }

    /** Consume every unknown token instead of skipping parser checks in nested subtrees. */
    private fun JsonReader.consumeUnknownStrictValue() {
        when (peek()) {
            JsonToken.BEGIN_OBJECT -> {
                beginObject()
                val names = mutableSetOf<String>()
                while (hasNext()) {
                    if (!names.add(nextName())) reject(Lite529Admission.Diagnostic.DUPLICATE_MEMBER)
                    consumeUnknownStrictValue()
                }
                endObject()
            }
            JsonToken.BEGIN_ARRAY -> {
                beginArray()
                while (hasNext()) consumeUnknownStrictValue()
                endArray()
            }
            JsonToken.STRING, JsonToken.NUMBER -> nextString()
            JsonToken.BOOLEAN -> nextBoolean()
            JsonToken.NULL -> nextNull()
            else -> reject(Lite529Admission.Diagnostic.JSON_SYNTAX_INVALID)
        }
    }

    private fun JsonReader.strictInt(): Int {
        if (peek() != JsonToken.NUMBER) reject(Lite529Admission.Diagnostic.KNOWN_FIELD_TYPE_INVALID)
        val raw = nextString()
        if (!INTEGER_REGEX.matches(raw)) reject(Lite529Admission.Diagnostic.KNOWN_FIELD_NUMBER_UNSUPPORTED)
        return raw.toIntOrNull() ?: reject(Lite529Admission.Diagnostic.KNOWN_FIELD_NUMBER_UNSUPPORTED)
    }

    private val INTEGER_REGEX = Regex("^-?(?:0|[1-9][0-9]*)$")
}

internal fun sha256Hex(bytes: ByteArray): String =
    MessageDigest.getInstance("SHA-256").digest(bytes)
        .joinToString(separator = "") { "%02x".format(it.toInt() and 0xff) }

private fun md5Hex(bytes: ByteArray): String =
    MessageDigest.getInstance("MD5").digest(bytes)
        .joinToString(separator = "") { "%02x".format(it.toInt() and 0xff) }

private fun String.hexToBytes(): ByteArray {
    require(length % 2 == 0)
    return ByteArray(length / 2) { i -> substring(i * 2, i * 2 + 2).toInt(16).toByte() }
}
