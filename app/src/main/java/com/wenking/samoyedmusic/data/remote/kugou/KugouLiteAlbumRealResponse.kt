package com.wenking.samoyedmusic.data.remote.kugou

import com.google.gson.JsonArray
import com.google.gson.JsonElement
import com.google.gson.JsonObject
import com.google.gson.JsonParser

/** Provider-native Lite album responses. These do not grant playback rights or Standard identities. */
internal sealed interface LiteAlbumParsed<out T> {
    data class Success<T>(val value: T) : LiteAlbumParsed<T>
    data class HttpError(val statusCode: Int) : LiteAlbumParsed<Nothing>
    data class ProviderBusinessError(val status: Int?, val errorCode: Int?, val message: String?) : LiteAlbumParsed<Nothing>
    data class SchemaMismatch(val reason: String) : LiteAlbumParsed<Nothing>
    data class IdentityMismatch(val expected: LiteAlbumId, val actual: Long) : LiteAlbumParsed<Nothing>
    data class MalformedNativeIdentity(val path: String) : LiteAlbumParsed<Nothing>
    data class TransportError(val reason: String) : LiteAlbumParsed<Nothing>
    data class Unavailable(val reason: String) : LiteAlbumParsed<Nothing>
}

internal data class LiteAlbumAuthor(val nativeAuthorId: String?, val name: String?)
internal data class LiteAlbumDetail(
    val albumId: LiteAlbumId,
    val name: String?,
    val publishDate: String?,
    val cover: String?,
    val sizableCover: String?,
    val intro: String?,
    val language: String?,
    val heat: String?,
    val type: String?,
    val quality: String?,
    val authorName: String?,
    val exclusive: String?,
    val isPublish: String?,
    val authors: List<LiteAlbumAuthor>?,
    val transParam: JsonObject?,
)

/** Raw quality hashes remain Lite Provider-native metadata; none is a Standard FileHash. */
internal data class LiteAlbumAudioHashes(
    val main: String,
    val hash128: String?,
    val hash320: String?,
    val hashFlac: String?,
    val hashHigh: String?,
    val hashSuper: String?,
)
internal data class LiteAlbumSongMember(
    val nativeAudioId: Long,
    val nativeAlbumAudioId: Long,
    val title: String,
    val artist: String?,
    val authors: List<LiteAlbumAuthor>?,
    val durationMs: Long?,
    val hashes: LiteAlbumAudioHashes,
    val bitrate: Long?,
    val filesize: Long?,
    val providerSort: Long?,
    val copyright: JsonObject?,
    val audioInfo: JsonObject,
)
internal data class LiteAlbumSongPage(
    val albumId: LiteAlbumId,
    val requestedPage: Int,
    val requestedPageSize: Int,
    val rootTotal: Long?,
    val dataTotal: Long?,
    val members: List<LiteAlbumSongMember>,
)

internal object KugouLiteAlbumRealResponse {
    private fun JsonObject.element(key: String): JsonElement? = get(key)?.takeUnless { it.isJsonNull }
    private fun JsonObject.obj(key: String): JsonObject? = element(key)?.takeIf { it.isJsonObject }?.asJsonObject
    private fun JsonObject.arr(key: String): JsonArray? = element(key)?.takeIf { it.isJsonArray }?.asJsonArray
    private fun JsonObject.str(key: String): String? =
        element(key)?.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isString }?.asString
    private fun JsonObject.number(key: String): Long? {
        val v = element(key) ?: return null
        if (!v.isJsonPrimitive || !v.asJsonPrimitive.isNumber) return null
        return v.asString.takeIf { it.matches(Regex("0|[1-9][0-9]*")) }?.toLongOrNull()
    }
    private fun JsonObject.intNumber(key: String): Int? = number(key)?.takeIf { it <= Int.MAX_VALUE }?.toInt()
    private fun jsonRoot(body: String?): JsonObject? =
        runCatching { body?.let { JsonParser.parseString(it) }?.takeIf { it.isJsonObject }?.asJsonObject }.getOrNull()
    /** Only the album_id native role is proven to accept canonical string and numeric forms. */
    private fun nativeAlbumId(value: JsonElement?): Long? {
        if (value == null || !value.isJsonPrimitive) return null
        val primitive = value.asJsonPrimitive
        if (!primitive.isString && !primitive.isNumber) return null
        val raw = primitive.asString
        if (!raw.matches(Regex("[1-9][0-9]*"))) return null
        return raw.toLongOrNull()
    }
    /** The real SongList exposed AudioID and AlbumAudioID as JSON numbers, never strings. */
    private fun nativeNumericAudioId(value: JsonElement?): Long? {
        if (value == null || !value.isJsonPrimitive || !value.asJsonPrimitive.isNumber) return null
        val raw = value.asString
        if (!raw.matches(Regex("[1-9][0-9]*"))) return null
        return raw.toLongOrNull()
    }
    private fun authors(obj: JsonObject): List<LiteAlbumAuthor>? {
        if (!obj.has("authors")) return null
        val array = obj.arr("authors") ?: return null
        return array.map { element ->
            val item = element.takeIf { it.isJsonObject }?.asJsonObject ?: return null
            LiteAlbumAuthor(item.str("author_id") ?: item.number("author_id")?.toString(), item.str("author_name"))
        }
    }
    private fun business(root: JsonObject): LiteAlbumParsed<Nothing>? {
        val status = root.intNumber("status")
        val error = root.intNumber("error_code")
        if (status == null || error == null) return LiteAlbumParsed.SchemaMismatch("Missing or nonnumeric Provider status/error_code")
        if (status != 1 || error != 0) return LiteAlbumParsed.ProviderBusinessError(status, error, root.str("errmsg"))
        return null
    }
    private fun <T> response(httpCode: Int, body: String?, block: (JsonObject) -> LiteAlbumParsed<T>): LiteAlbumParsed<T> {
        if (httpCode !in 200..299) return LiteAlbumParsed.HttpError(httpCode)
        val root = jsonRoot(body) ?: return LiteAlbumParsed.SchemaMismatch("Malformed root object")
        business(root)?.let { return it }
        return block(root)
    }

    fun detail(requested: LiteAlbumId, httpCode: Int, body: String?): LiteAlbumParsed<LiteAlbumDetail> =
        response(httpCode, body) { root ->
            val data = root.arr("data") ?: return@response LiteAlbumParsed.SchemaMismatch("Detail data must be array")
            if (data.size() == 0) return@response LiteAlbumParsed.SchemaMismatch("No Detail rows")
            var matched: LiteAlbumDetail? = null
            for (value in data) {
                val row = value.takeIf { it.isJsonObject }?.asJsonObject
                    ?: return@response LiteAlbumParsed.SchemaMismatch("Malformed Detail row")
                val nativeId = nativeAlbumId(row.element("album_id"))
                    ?: return@response LiteAlbumParsed.MalformedNativeIdentity("data[].album_id")
                if (nativeId != requested.value) return@response LiteAlbumParsed.IdentityMismatch(requested, nativeId)
                if (matched != null) return@response LiteAlbumParsed.SchemaMismatch("Ambiguous duplicate album objects")
                if (row.has("authors") && row.arr("authors") == null) return@response LiteAlbumParsed.SchemaMismatch("Malformed authors")
                val parsedAuthors = authors(row)
                if (row.arr("authors") != null && parsedAuthors == null) return@response LiteAlbumParsed.SchemaMismatch("Malformed authors")
                matched = LiteAlbumDetail(requested, row.str("album_name"), row.str("publish_date"), row.str("cover"),
                    row.str("sizable_cover"), row.str("intro"), row.str("language"), row.str("heat"), row.str("type"),
                    row.str("quality"), row.str("author_name"), row.str("exclusive"), row.str("is_publish"),
                    parsedAuthors, row.obj("trans_param"))
            }
            LiteAlbumParsed.Success(requireNotNull(matched))
        }

    fun songs(requested: LiteAlbumId, page: Int, pageSize: Int, httpCode: Int, body: String?): LiteAlbumParsed<LiteAlbumSongPage> =
        response(httpCode, body) { root ->
            if (page <= 0 || pageSize !in 1..LiteAlbumLeafWire.MAX_LOCAL_PAGE_SIZE)
                return@response LiteAlbumParsed.Unavailable("Invalid request pagination")
            val data = root.obj("data") ?: return@response LiteAlbumParsed.SchemaMismatch("SongList data must be object")
            val songs = data.arr("songs") ?: return@response LiteAlbumParsed.SchemaMismatch("Only data.songs is supported")
            val members = mutableListOf<LiteAlbumSongMember>()
            for ((index, element) in songs.withIndex()) {
                val row = element.takeIf { it.isJsonObject }?.asJsonObject
                    ?: return@response LiteAlbumParsed.SchemaMismatch("Malformed songs[$index]")
                val base = row.obj("base") ?: return@response LiteAlbumParsed.SchemaMismatch("Missing base[$index]")
                val rowAlbumId = nativeAlbumId(base.element("album_id"))
                    ?: return@response LiteAlbumParsed.MalformedNativeIdentity("data.songs[$index].base.album_id")
                if (rowAlbumId != requested.value)
                    return@response LiteAlbumParsed.IdentityMismatch(requested, rowAlbumId)
                val audioId = nativeNumericAudioId(base.element("audio_id"))
                    ?: return@response LiteAlbumParsed.MalformedNativeIdentity("data.songs[$index].base.audio_id")
                val albumAudioId = nativeNumericAudioId(base.element("album_audio_id"))
                    ?: return@response LiteAlbumParsed.MalformedNativeIdentity("data.songs[$index].base.album_audio_id")
                val title = base.str("audio_name") ?: return@response LiteAlbumParsed.SchemaMismatch("Missing audio_name")
                val audio = row.obj("audio_info") ?: return@response LiteAlbumParsed.SchemaMismatch("Missing audio_info")
                val hash = audio.str("hash")?.takeIf { it.isNotBlank() }
                    ?: return@response LiteAlbumParsed.SchemaMismatch("Missing main audio hash")
                val durationMs = audio.element("duration")?.let { duration ->
                    if (!duration.isJsonPrimitive || !duration.asJsonPrimitive.isNumber)
                        return@response LiteAlbumParsed.SchemaMismatch("Malformed audio_info.duration")
                    val raw = duration.asString
                    if (!raw.matches(Regex("0|[1-9][0-9]*")))
                        return@response LiteAlbumParsed.SchemaMismatch("Malformed audio_info.duration")
                    raw.toLongOrNull()
                        ?: return@response LiteAlbumParsed.SchemaMismatch("Out-of-range audio_info.duration")
                }
                if (row.has("authors") && (row.arr("authors") == null || authors(row) == null))
                    return@response LiteAlbumParsed.SchemaMismatch("Malformed member authors")
                members += LiteAlbumSongMember(audioId, albumAudioId, title, base.str("author_name"),
                    authors(row), durationMs,
                    LiteAlbumAudioHashes(hash, audio.str("hash_128"), audio.str("hash_320"), audio.str("hash_flac"),
                        audio.str("hash_high"), audio.str("hash_super")),
                    audio.number("bitrate"), audio.number("filesize"), row.obj("extend")?.number("sort"),
                    row.obj("copyright"), audio)
            }
            LiteAlbumParsed.Success(LiteAlbumSongPage(requested, page, pageSize,
                root.number("total"), data.number("total"), members))
        }
}
