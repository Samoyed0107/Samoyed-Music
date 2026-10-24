package com.wenking.samoyedmusic.data.remote.kugou.liteaudio

import com.google.gson.Strictness
import com.google.gson.stream.JsonReader
import com.google.gson.stream.JsonToken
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

    data object Paywall : KugouLiteAudioSourceOutcome
    data object VerificationRequired : KugouLiteAudioSourceOutcome
    data object Unauthorized : KugouLiteAudioSourceOutcome
    data object SourceMissing : KugouLiteAudioSourceOutcome
    data object InvalidResponse : KugouLiteAudioSourceOutcome
    data object Unavailable : KugouLiteAudioSourceOutcome
}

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
    ): KugouLiteAudioSourceOutcome {
        if (httpStatus == 401 || httpStatus == 403) return KugouLiteAudioSourceOutcome.Unauthorized
        if (httpStatus != 200 || body.isEmpty() || body.size > RESPONSE_CAP_BYTES) {
            return if (httpStatus in 200..299) KugouLiteAudioSourceOutcome.InvalidResponse
            else KugouLiteAudioSourceOutcome.Unavailable
        }
        if (!expectedHash.matches(Regex("[0-9a-fA-F]{32}"))) return KugouLiteAudioSourceOutcome.InvalidResponse
        val decoded = try {
            Charsets.UTF_8.newDecoder()
                .onMalformedInput(CodingErrorAction.REPORT)
                .onUnmappableCharacter(CodingErrorAction.REPORT)
                .decode(ByteBuffer.wrap(body))
                .toString()
        } catch (_: Exception) {
            return KugouLiteAudioSourceOutcome.InvalidResponse
        }
        val root = runCatching { parseStrictRoot(decoded) }.getOrNull()
            ?: return KugouLiteAudioSourceOutcome.InvalidResponse
        val status = root.strictInt("status") ?: return KugouLiteAudioSourceOutcome.InvalidResponse
        val errorCodes = listOf("errcode", "error_code", "err_code").mapNotNull(root::strictInt)

        if (status == 0 && errorCodes.any { it == 20028 }) {
            return KugouLiteAudioSourceOutcome.VerificationRequired
        }
        if (status == 2) {
            if (errorCodes.any { it != 0 }) return KugouLiteAudioSourceOutcome.InvalidResponse
            val urls = root.array("url")
            if (urls != null && urls.values.isNotEmpty()) return KugouLiteAudioSourceOutcome.InvalidResponse
            val fail = root.array("fail_process")?.values?.mapNotNull { (it as? LiteJson.StringValue)?.value }
                ?: return KugouLiteAudioSourceOutcome.InvalidResponse
            return if (fail.size == 2 && fail.toSet() == setOf("pkg", "buy")) {
                KugouLiteAudioSourceOutcome.Paywall
            } else {
                KugouLiteAudioSourceOutcome.InvalidResponse
            }
        }
        if (status != 1) return KugouLiteAudioSourceOutcome.Unavailable
        if (errorCodes.any { it != 0 }) return KugouLiteAudioSourceOutcome.InvalidResponse

        val urlValues = root.array("url")?.values ?: return KugouLiteAudioSourceOutcome.SourceMissing
        if (urlValues.isEmpty()) return KugouLiteAudioSourceOutcome.SourceMissing
        if (urlValues.size > 4) return KugouLiteAudioSourceOutcome.InvalidResponse
        val urls = urlValues.map {
            (it as? LiteJson.StringValue)?.value ?: return KugouLiteAudioSourceOutcome.InvalidResponse
        }
        if (urls.any { !uriPolicy(it) }) {
            return KugouLiteAudioSourceOutcome.InvalidResponse
        }
        val returnedHash = root.string("hash")
        val standardHash = root.string("std_hash")
        val extName = root.string("extName")?.lowercase()
        val renditionIdentityMatches = when (extName) {
            "mp3" -> returnedHash.equals(expectedHash, ignoreCase = true) &&
                standardHash.equals(expectedHash, ignoreCase = true)
            "ogg" -> returnedHash?.matches(Regex("[0-9a-fA-F]{32}")) == true &&
                standardHash.equals(expectedHash, ignoreCase = true)
            else -> false
        }
        if (root.strictInt("priv_status") != 1 ||
            root.strictInt("bitRate") != 128_000 ||
            root.strictInt("timeLength")?.let { it > 0 && it <= 24 * 60 * 60 } != true ||
            root.strictLong("fileSize")?.let { it > 0L && it <= 4L * 1024 * 1024 * 1024 } != true ||
            !renditionIdentityMatches
        ) {
            return KugouLiteAudioSourceOutcome.InvalidResponse
        }
        root.array("auth_through")?.let {
            if (it.values.isNotEmpty()) return KugouLiteAudioSourceOutcome.InvalidResponse
        }
        if (root.fields.containsKey("fail_process")) return KugouLiteAudioSourceOutcome.InvalidResponse

        return KugouLiteAudioSourceOutcome.Playable(
            uri = urls.first(),
            bitRate = 128_000,
            timeLengthSeconds = root.strictInt("timeLength")!!,
            fileSizeBytes = root.strictLong("fileSize")!!,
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
