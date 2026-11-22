package com.wenking.samoyedmusic.feature.search.remote

import com.google.gson.JsonArray
import com.google.gson.JsonElement
import com.google.gson.JsonNull
import com.google.gson.JsonObject
import com.google.gson.JsonParseException
import com.google.gson.JsonParser
import com.google.gson.JsonPrimitive
import com.google.gson.Strictness
import com.google.gson.stream.JsonReader
import com.google.gson.stream.JsonToken
import com.wenking.samoyedmusic.core.remote.RemoteDataError
import com.wenking.samoyedmusic.core.remote.RemoteDataResult
import java.io.StringReader

/** Typed, deliberately minimal projection of the independently observed Lite MV payload. */
internal data class KugouLiteVideoSearchPageDto(
    val total: Int,
    val rows: List<KugouLiteVideoSearchRowDto>,
)

internal data class KugouLiteVideoSearchRowDto(
    val mvId: String,
    val mvName: String,
    val singerName: String?,
    val durationSeconds: Long?,
    val picFilename: String?,
    val mvHash: String?,
)

/** Fail closed on malformed JSON, duplicate keys (even nested), scalar coercions and missing lists. */
internal class KugouLiteVideoSearchResponseParser {
    fun parse(body: String): RemoteDataResult<KugouLiteVideoSearchPageDto> =
        parseInternal(body, requestedPage = 1, requestedPageSize = 30, requirePageMetadata = false)

    fun parse(
        body: String,
        requestedPage: Int,
        requestedPageSize: Int = 30,
    ): RemoteDataResult<KugouLiteVideoSearchPageDto> =
        parseInternal(body, requestedPage, requestedPageSize, requirePageMetadata = true)

    private fun parseInternal(
        body: String,
        requestedPage: Int,
        requestedPageSize: Int,
        requirePageMetadata: Boolean,
    ): RemoteDataResult<KugouLiteVideoSearchPageDto> = try {
        require(body.length <= 2_000_000)
        val root = JsonReader(StringReader(body)).use { reader ->
            reader.strictness = Strictness.STRICT
            val root = readStrictVideoJson(reader)
            require(reader.peek() == JsonToken.END_DOCUMENT && root.isJsonObject)
            root.asJsonObject
        }
        val status = root.requireNumberInt("status")
        val errorCode = root.requireNumberInt("error_code")
        require(status == 0 || status == 1)
        require(errorCode >= 0)
        val message = root.optionalString("error_msg")?.trim()?.takeIf { it.isNotEmpty() }
        if (status != 1 || errorCode != 0) {
            RemoteDataResult.Failure(RemoteDataError.ProviderFailure(errorCode, message))
        } else {
            val data = root.get("data")?.takeIf { it.isJsonObject }?.asJsonObject
                ?: throw IllegalArgumentException("Lite Video response missing data")
            val total = data.requireNumberInt("total")
            require(total >= 0)
            val page = data.optionalNumberInt("page")
            val pageSize = data.optionalNumberInt("pagesize")
            val from = data.optionalNumberInt("from")
            val size = data.optionalNumberInt("size")
            val lists = data.get("lists")?.takeIf { it.isJsonArray }?.asJsonArray
                ?: throw IllegalArgumentException("Lite Video response missing lists")
            if (requirePageMetadata) {
                require(
                    validSearchPageWindow(
                        requestedPage,
                        requestedPageSize,
                        requireNotNull(page),
                        requireNotNull(pageSize),
                        requireNotNull(from),
                        requireNotNull(size),
                        total,
                        lists.size(),
                    ),
                )
            } else {
                page?.let { require(it == 1) }
                pageSize?.let { require(it == 30) }
                from?.let { require(it >= 0) }
                size?.let { require(it >= 0) }
                require(lists.size() <= 30 && total >= lists.size())
                require(lists.size() > 0 || total == 0)
            }
            val rows = lists.map { element ->
                require(element.isJsonObject)
                val row = element.asJsonObject
                val id = row.requireDecimalId("MvID")
                val title = row.requireString("MvName").trim().also { require(it.isNotBlank()) }
                val seconds = row.optionalNumberLong("Duration")?.also { require(it >= 0L) }
                val singer = row.optionalString("SingerName")?.trim()?.takeIf { it.isNotEmpty() }
                // Artwork is optional display metadata; an unknown type must not discard valid MVs.
                val pic = row.get("Pic")?.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isString }
                    ?.asString?.trim()?.takeIf { it.isNotEmpty() }
                val hash = row.optionalString("MvHash")?.trim()?.takeIf { it.isNotEmpty() }
                // No MixSongID/AudioID/AlbumID mapping: these do not prove a Song-MV relation.
                KugouLiteVideoSearchRowDto(id, title, singer, seconds, pic, hash)
            }
            require(rows.map { it.mvId }.distinct().size == rows.size)
            RemoteDataResult.Success(KugouLiteVideoSearchPageDto(total, rows))
        }
    } catch (_: JsonParseException) {
        RemoteDataResult.Failure(RemoteDataError.InvalidResponse)
    } catch (_: RuntimeException) {
        RemoteDataResult.Failure(RemoteDataError.InvalidResponse)
    } catch (_: java.io.IOException) {
        RemoteDataResult.Failure(RemoteDataError.InvalidResponse)
    }
}

private fun readStrictVideoJson(reader: JsonReader, depth: Int = 0): JsonElement {
    require(depth < 64)
    return when (reader.peek()) {
        JsonToken.BEGIN_OBJECT -> JsonObject().apply {
            reader.beginObject()
            while (reader.hasNext()) {
                val name = reader.nextName()
                require(!has(name)) { "Duplicate Lite Video JSON key" }
                add(name, readStrictVideoJson(reader, depth + 1))
            }
            reader.endObject()
        }
        JsonToken.BEGIN_ARRAY -> JsonArray().apply {
            reader.beginArray()
            while (reader.hasNext()) add(readStrictVideoJson(reader, depth + 1))
            reader.endArray()
        }
        JsonToken.STRING -> JsonPrimitive(reader.nextString())
        JsonToken.NUMBER -> JsonParser.parseString(reader.nextString())
        JsonToken.BOOLEAN -> JsonPrimitive(reader.nextBoolean())
        JsonToken.NULL -> { reader.nextNull(); JsonNull.INSTANCE }
        else -> throw IllegalArgumentException("Invalid Lite Video JSON token")
    }
}

private fun JsonObject.requireString(name: String): String =
    get(name)?.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isString }?.asString
        ?: throw IllegalArgumentException("Invalid string $name")

private fun JsonObject.optionalString(name: String): String? = get(name)?.let { value ->
    if (value.isJsonNull) null else requireString(name)
}

private fun JsonObject.requireNumberInt(name: String): Int = get(name).numberToken().toInt()
private fun JsonObject.optionalNumberInt(name: String): Int? =
    get(name)?.takeUnless { it.isJsonNull }?.numberToken()?.toInt()
private fun JsonObject.optionalNumberLong(name: String): Long? =
    get(name)?.takeUnless { it.isJsonNull }?.numberToken()?.toLong()

private fun JsonElement?.numberToken(): String {
    require(this != null && isJsonPrimitive && asJsonPrimitive.isNumber)
    return asString.also { require(it.matches(Regex("-?(0|[1-9][0-9]*)"))) }
}

private fun JsonObject.requireDecimalId(name: String): String {
    val value = get(name)
    require(value != null && value.isJsonPrimitive)
    val primitive = value.asJsonPrimitive
    require(primitive.isString || primitive.isNumber)
    val id = primitive.asString
    require(id.matches(Regex("[1-9][0-9]*")) && id.length <= 20)
    return id
}
