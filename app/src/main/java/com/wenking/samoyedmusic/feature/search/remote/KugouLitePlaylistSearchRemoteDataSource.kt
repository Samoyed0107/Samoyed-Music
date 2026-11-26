package com.wenking.samoyedmusic.feature.search.remote

import com.google.gson.*
import com.google.gson.stream.JsonReader
import com.google.gson.stream.JsonToken
import com.wenking.samoyedmusic.core.model.*
import com.wenking.samoyedmusic.core.remote.*
import com.wenking.samoyedmusic.data.remote.kugou.*
import com.wenking.samoyedmusic.feature.search.*
import java.io.StringReader
import java.math.BigDecimal
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.Request

internal data class LitePublicPlaylistRow(
    val specialId: String, val specialName: String,
    val srid: String?, val gid: String?, val nickname: String?, val suid: String?,
    val img: String?, val intro: String?, val songCount: Int?,
    val totalPlayCount: Long?, val playCount: Long?,
)
internal data class LitePublicPlaylistPage(val total: Int, val rows: List<LitePublicPlaylistRow>)

internal class KugouLitePlaylistSearchResponseParser {
    fun parse(body: String): RemoteDataResult<LitePublicPlaylistPage> =
        parse(body, requestedPage = 1, requestedPageSize = 30, requirePageMetadata = false)

    fun parse(
        body: String,
        requestedPage: Int,
        requestedPageSize: Int = 30,
    ): RemoteDataResult<LitePublicPlaylistPage> =
        parse(body, requestedPage, requestedPageSize, requirePageMetadata = true)

    private fun parse(
        body: String,
        requestedPage: Int,
        requestedPageSize: Int,
        requirePageMetadata: Boolean,
    ): RemoteDataResult<LitePublicPlaylistPage> {
        val result = try {
            val root = JsonReader(StringReader(body)).use { reader ->
                reader.strictness = Strictness.STRICT
                val value = readUniquePlaylistJson(reader)
                require(reader.peek() == JsonToken.END_DOCUMENT && value.isJsonObject)
                value.asJsonObject
            }
            val status = root.intField("status", false)!!.intValueExact()
            val code = root.intField("error_code", false)!!.intValueExact()
            require((status == 0 || status == 1) && code >= 0)
            val message = root.textField("error_msg")
            if (status != 1 || code != 0)
                return RemoteDataResult.Failure(RemoteDataError.ProviderFailure(code, message))
            val data = root.get("data")?.takeIf { it.isJsonObject }?.asJsonObject
                ?: return invalidLitePlaylist()
            val total = data.intField("total")?.intValueExact() ?: return invalidLitePlaylist()
            require(total >= 0)
            val items = data.get("lists")?.takeIf { it.isJsonArray }?.asJsonArray
                ?: return invalidLitePlaylist()
            if (requirePageMetadata) {
                require(
                    validSearchPageWindow(
                        requestedPage,
                        requestedPageSize,
                        data.intField("page", false)?.intValueExact() ?: error("page"),
                        data.intField("pagesize", false)?.intValueExact() ?: error("pagesize"),
                        data.intField("from", false)?.intValueExact() ?: error("from"),
                        data.intField("size", false)?.intValueExact() ?: error("size"),
                        total,
                        items.size(),
                    ),
                )
            } else {
                data.intField("page", false)?.intValueExact()?.let { require(it == 1) }
                data.intField("pagesize", false)?.intValueExact()?.let { require(it == 30) }
                require(items.size() <= 30 && total >= items.size())
            }
            val rows = items.map { element ->
                require(element.isJsonObject)
                val row = element.asJsonObject
                val specialId = row.intField("specialid")?.toPlainString() ?: error("specialid")
                require(specialId.matches(Regex("(0|[1-9][0-9]*)")))
                val title = row.textField("specialname")?.trim() ?: error("specialname")
                require(title.isNotBlank())
                val gid = row.textField("gid")?.takeIf { it.length <= 256 }
                require(specialId != "0" || gid != null)
                LitePublicPlaylistRow(
                    specialId, title, row.scalarId("srid"), gid,
                    row.textField("nickname"), row.scalarId("suid"),
                    row.rawArtworkField("img"), row.textField("intro"),
                    row.intField("song_count")?.intValueExact()?.also { require(it >= 0) },
                    row.intField("total_play_count")?.longValueExact()?.also { require(it >= 0) },
                    row.intField("play_count")?.longValueExact()?.also { require(it >= 0) },
                )
            }
            require(
                rows.isNotEmpty() ||
                    total == 0 ||
                    (requirePageMetadata && (requestedPage - 1) * requestedPageSize >= total),
            )
            require(rows.distinctBy { row -> row.displayIdentity() }.size == rows.size)
            LitePublicPlaylistPage(total, rows)
        } catch (_: RuntimeException) {
            return invalidLitePlaylist()
        } catch (_: java.io.IOException) {
            return invalidLitePlaylist()
        }
        return RemoteDataResult.Success(result)
    }
}

private fun readUniquePlaylistJson(reader: JsonReader, depth: Int = 0): JsonElement {
    require(depth < 128)
    return when (reader.peek()) {
        JsonToken.BEGIN_OBJECT -> JsonObject().apply {
            reader.beginObject()
            while (reader.hasNext()) {
                val name = reader.nextName()
                require(!has(name))
                add(name, readUniquePlaylistJson(reader, depth + 1))
            }
            reader.endObject()
        }
        JsonToken.BEGIN_ARRAY -> JsonArray().apply {
            reader.beginArray()
            while (reader.hasNext()) add(readUniquePlaylistJson(reader, depth + 1))
            reader.endArray()
        }
        JsonToken.STRING -> JsonPrimitive(reader.nextString())
        JsonToken.NUMBER -> JsonParser.parseString(reader.nextString())
        JsonToken.BOOLEAN -> JsonPrimitive(reader.nextBoolean())
        JsonToken.NULL -> { reader.nextNull(); JsonNull.INSTANCE }
        else -> error("Unexpected JSON token")
    }
}

private fun JsonObject.textField(key: String): String? =
    get(key)?.takeUnless { it.isJsonNull }?.let {
        require(it.isJsonPrimitive && it.asJsonPrimitive.isString)
        it.asString.trim().ifEmpty { null }
    }
/** Do not trim image URL whitespace before applying the artwork security filter. */
private fun JsonObject.rawArtworkField(key: String): String? =
    get(key)?.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isString }?.asString

private fun JsonObject.scalarId(key: String): String? =
    get(key)?.takeUnless { it.isJsonNull }?.let {
        require(it.isJsonPrimitive && (it.asJsonPrimitive.isString || it.asJsonPrimitive.isNumber))
        it.asString.trim()
    }
private fun JsonObject.intField(key: String, allowString: Boolean = true): BigDecimal? =
    get(key)?.takeUnless { it.isJsonNull }?.let {
        require(it.isJsonPrimitive)
        val p = it.asJsonPrimitive
        require(p.isNumber || (allowString && p.isString))
        require(p.asString.matches(Regex("-?(0|[1-9][0-9]*)")))
        BigDecimal(p.asString)
    }

internal class KugouLitePlaylistSearchAdapter {
    fun map(page: LitePublicPlaylistPage): SearchPlaylistResults = SearchPlaylistResults(
        totalCount = page.total,
        playlists = page.rows.map { row ->
            val detailActionEnabled = row.specialId != "0"
            val id = if (detailActionEnabled) {
                "lite-public-search-specialid:" + row.specialId
            } else {
                "lite-public-search-gid:" + requireNotNull(row.gid)
            }
            SearchPlaylistResult(
                playlist = PlaylistSummary(
                    id = id, title = row.specialName, songCount = row.songCount,
                    description = row.intro, origin = PlaylistOrigin.RemoteCatalog,
                    writeOwnership = PlaylistWriteOwnership.ReadOnly,
                ),
                creator = row.nickname, creatorId = row.suid,
                sourceGlobalId = row.gid, playCount = row.playCount,
                artworkUrl = safeLitePlaylistArtwork(row.img),
                artworkIdentity = id,
                detailActionEnabled = detailActionEnabled,
            )
        },
    )
}

/** Intact HTTPS URLs, plus runtime-verified provider HTTP hosts upgraded through the shared helper. */
internal fun safeLitePlaylistArtwork(candidate: String?): String? {
    if (candidate.isNullOrEmpty() ||
        !Regex("(?i)^https?://[^/]").containsMatchIn(candidate) ||
        candidate.any { it.isWhitespace() || it.isISOControl() || it == '\\' } ||
        '{' in candidate || '}' in candidate ||
        Regex("(?i)%7b|%7d").containsMatchIn(candidate)
    ) return null
    // OkHttp may preserve malformed percent escapes even when its URL roundtrip is exact.
    fun isAsciiHex(char: Char): Boolean =
        char in '0'..'9' || char in 'a'..'f' || char in 'A'..'F'
    for (index in candidate.indices) {
        if (candidate[index] == '%' &&
            (index + 2 >= candidate.length ||
                !isAsciiHex(candidate[index + 1]) || !isAsciiHex(candidate[index + 2]))
        ) return null
    }
    val parsed = candidate.toHttpUrlOrNull() ?: return null
    if (parsed.username.isNotEmpty() || parsed.password.isNotEmpty()) return null
    // Preserve existing HTTPS bytes; safe HTTP upgrades may canonicalize host case and default :80.
    if (parsed.isHttps) return candidate.takeIf { parsed.toString() == it }
    if (parsed.scheme != "http" || parsed.host !in setOf("imge.kugou.com", "c1.kgimg.com") || parsed.port != 80) return null
    return normalizeKugouImageUrl(candidate)
}

/** Deliberately injectable: no shared transport/registry files are touched. */
internal class KugouLitePlaylistSearchRemoteDataSource(
    private val requestFactory: KugouLitePlaylistSearchRequestFactory = KugouLitePlaylistSearchRequestFactory(),
    private val executeRequest: suspend (Request) -> RemoteDataResult<KugouHttpResponse>,
    private val parser: KugouLitePlaylistSearchResponseParser = KugouLitePlaylistSearchResponseParser(),
    private val adapter: KugouLitePlaylistSearchAdapter = KugouLitePlaylistSearchAdapter(),
) : SearchPlaylistRepository {
    override suspend fun searchPlaylists(query: String): RemoteDataResult<SearchPlaylistResults> = searchPlaylists(query, 1)

    override suspend fun searchPlaylists(query: String, page: Int): RemoteDataResult<SearchPlaylistResults> =
        when (val response = executeRequest(requestFactory.create(query, page))) {
            is RemoteDataResult.Failure -> response
            is RemoteDataResult.Success -> when (response.value.statusCode) {
                in 200..299 -> when (val parsed = parser.parse(response.value.body, page)) {
                    is RemoteDataResult.Failure -> parsed
                    is RemoteDataResult.Success -> RemoteDataResult.Success(adapter.map(parsed.value))
                }
                401 -> RemoteDataResult.Failure(RemoteDataError.AuthRequired)
                403 -> RemoteDataResult.Failure(RemoteDataError.AccessDenied)
                404 -> RemoteDataResult.Failure(RemoteDataError.NotFound)
                429 -> RemoteDataResult.Failure(RemoteDataError.RateLimited)
                else -> RemoteDataResult.Failure(RemoteDataError.ProviderFailure(response.value.statusCode, null))
            }
        }
}

internal fun defaultKugouLitePlaylistSearchRepository(): SearchPlaylistRepository {
    val client = KugouHttpClient(newKugouLitePlaylistSearchHttpClient())
    return KugouLitePlaylistSearchRemoteDataSource(executeRequest = client::execute)
}

private fun <T> invalidLitePlaylist(): RemoteDataResult<T> =
    RemoteDataResult.Failure(RemoteDataError.InvalidResponse)

private fun LitePublicPlaylistRow.displayIdentity(): String =
    if (specialId != "0") "specialid:$specialId" else "gid:${requireNotNull(gid)}"
