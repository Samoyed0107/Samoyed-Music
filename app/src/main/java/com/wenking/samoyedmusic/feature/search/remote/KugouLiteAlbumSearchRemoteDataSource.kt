package com.wenking.samoyedmusic.feature.search.remote

import com.google.gson.JsonArray
import com.google.gson.JsonElement
import com.google.gson.JsonNull
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import com.google.gson.JsonPrimitive
import com.google.gson.Strictness
import com.google.gson.stream.JsonReader
import com.google.gson.stream.JsonToken
import com.wenking.samoyedmusic.core.remote.KugouBackend
import com.wenking.samoyedmusic.core.remote.KugouBackendProvenance
import com.wenking.samoyedmusic.core.remote.KugouNativeIdentity
import com.wenking.samoyedmusic.core.remote.KugouNativeIdentityRole
import com.wenking.samoyedmusic.core.remote.KugouRemoteBinding
import com.wenking.samoyedmusic.core.remote.RemoteDataError
import com.wenking.samoyedmusic.core.remote.RemoteDataResult
import com.wenking.samoyedmusic.data.remote.kugou.KugouHttpClient
import com.wenking.samoyedmusic.data.remote.kugou.KugouHttpResponse
import com.wenking.samoyedmusic.data.remote.kugou.KugouLiteAlbumSearchRequestFactory
import com.wenking.samoyedmusic.data.remote.kugou.newKugouLiteAlbumSearchHttpClient
import com.wenking.samoyedmusic.data.remote.kugou.normalizeKugouImageUrl
import com.wenking.samoyedmusic.feature.search.SearchAlbumRepository
import com.wenking.samoyedmusic.feature.search.SearchAlbumResult
import com.wenking.samoyedmusic.feature.search.SearchAlbumResults
import java.io.StringReader
import java.math.BigDecimal
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.Request

internal data class KugouLiteAlbumSearchEnvelopeDto(
    val status: Int,
    val errorCode: Int,
    val errorMessage: String?,
    val data: KugouLiteAlbumSearchDataDto?,
)

internal data class KugouLiteAlbumSearchDataDto(
    val total: Int,
    val lists: List<KugouLiteAlbumSearchAlbumDto>,
)

internal data class KugouLiteAlbumSearchAlbumDto(
    val albumId: String,
    val albumName: String,
    val singer: String?,
    val singerId: String?,
    val singers: List<KugouLiteAlbumSearchSingerDto>,
    val image: String?,
    val publishTime: String?,
    val songCount: Int?,
)

/**
 * The bounded provider proof established only that singers is an array. Its
 * nested identity semantics remain unverified, so this DTO deliberately carries
 * no nested provider id.
 */
internal data class KugouLiteAlbumSearchSingerDto(
    val displayName: String?,
)

internal data class KugouLiteAlbumSearchPage(
    val total: Int,
    val albums: List<KugouLiteAlbumSearchAlbumDto>,
)

internal data class KugouLiteAlbumSearchAdaptedRow(
    val binding: KugouRemoteBinding,
    val album: SearchAlbumResult,
)

internal data class KugouLiteAlbumSearchAdaptedPage(
    val total: Int,
    val rows: List<KugouLiteAlbumSearchAdaptedRow>,
) {
    fun toSearchAlbumResults(): SearchAlbumResults =
        SearchAlbumResults(totalCount = total, albums = rows.map(KugouLiteAlbumSearchAdaptedRow::album))
}

internal class KugouLiteAlbumSearchResponseParser {
    /**
     * Internal, opt-in diagnostic. Contains schema paths and types only, never provider values.
     * A production caller without a sink retains the existing strict parser behaviour.
     */
    internal var rejectionSink: ((LiteAlbumRejection) -> Unit)? = null

    fun parse(body: String): RemoteDataResult<KugouLiteAlbumSearchPage> =
        parse(body, requestedPage = 1, requestedPageSize = 20, requirePageMetadata = false)

    fun parse(
        body: String,
        requestedPage: Int,
        requestedPageSize: Int = 20,
    ): RemoteDataResult<KugouLiteAlbumSearchPage> =
        parse(body, requestedPage, requestedPageSize, requirePageMetadata = true)

    private fun parse(
        body: String,
        requestedPage: Int,
        requestedPageSize: Int,
        requirePageMetadata: Boolean,
    ): RemoteDataResult<KugouLiteAlbumSearchPage> {
        val result = parseStrict(body, requestedPage, requestedPageSize, requirePageMetadata)
        if (result == RemoteDataResult.Failure(RemoteDataError.InvalidResponse)) {
            rejectionSink?.invoke(classifyLiteAlbumRejection(body))
        }
        return result
    }

    private fun parseStrict(
        body: String,
        requestedPage: Int,
        requestedPageSize: Int,
        requirePageMetadata: Boolean,
    ): RemoteDataResult<KugouLiteAlbumSearchPage> {
        val root = try {
            JsonReader(StringReader(body)).use { reader ->
                reader.strictness = Strictness.STRICT
                val value = readLiteAlbumJson(reader)
                require(reader.peek() == JsonToken.END_DOCUMENT)
                require(value.isJsonObject)
                value.asJsonObject
            }
        } catch (_: RuntimeException) {
            return invalid()
        } catch (_: java.io.IOException) {
            return invalid()
        }

        val errorCode = root.requiredExactInt("error_code") ?: return invalid()
        val status = root.requiredExactInt("status") ?: return invalid()
        val errorMessage = root.optionalExactText("error_msg", allowEmpty = true)
            ?: if (root.has("error_msg") && !root.get("error_msg").isJsonNull) return invalid() else null

        if (errorCode != 0) {
            return RemoteDataResult.Failure(
                RemoteDataError.ProviderFailure(
                    code = errorCode,
                    message = errorMessage?.trim()?.takeIf(String::isNotEmpty),
                ),
            )
        }
        if (status != 1) return invalid()

        val dataObject = root.get("data")?.takeIf(JsonElement::isJsonObject)?.asJsonObject
            ?: return invalid()
        val total = dataObject.requiredExactInt("total") ?: return invalid()
        if (total < 0) return invalid()
        val lists = dataObject.get("lists")?.takeIf(JsonElement::isJsonArray)?.asJsonArray
            ?: return invalid()
        if (requirePageMetadata) {
            val page = dataObject.optionalExactInt("page") ?: return invalid()
            val pageSize = dataObject.optionalExactInt("pagesize") ?: return invalid()
            val from = dataObject.optionalExactInt("from") ?: return invalid()
            val size = dataObject.optionalExactInt("size") ?: return invalid()
            if (!validSearchPageWindow(
                    requestedPage,
                    requestedPageSize,
                    page,
                    pageSize,
                    from,
                    size,
                    total,
                    lists.size(),
                )
            ) return invalid()
        } else {
            if (!dataObject.optionalExactIntMatches("page", expected = 1)) return invalid()
            if (!dataObject.optionalExactIntMatches("pagesize", expected = 20)) return invalid()
            if (lists.size() > 20) return invalid()
        }

        val albums = ArrayList<KugouLiteAlbumSearchAlbumDto>(lists.size())
        for (element in lists) {
            val row = element.takeIf(JsonElement::isJsonObject)?.asJsonObject ?: return invalid()
            val albumId = row.requiredPositiveProviderId("albumid") ?: return invalid()
            val albumName = row.requiredExactText("albumname") ?: return invalid()
            val singer = when (val singerValue = row.get("singer")) {
                null, is JsonNull -> null
                else -> {
                    if (!singerValue.isJsonPrimitive || !singerValue.asJsonPrimitive.isString) return invalid()
                    singerValue.asString.trim().takeIf(String::isNotEmpty)
                }
            }
            val singerId = row.optionalProviderIdAllowZero("singerid")
                ?: if (row.hasNonNull("singerid")) return invalid() else null
            val image = row.get("img")?.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isString }?.asString
            val publishTime = row.optionalExactText("publish_time")
                ?: if (row.hasNonNull("publish_time")) return invalid() else null
            val songCount = row.optionalExactInt("songcount")
                ?: if (row.hasNonNull("songcount")) return invalid() else null
            if (songCount != null && songCount < 0) return invalid()

            val singers = when (val nested = row.get("singers")) {
                null, is JsonNull -> emptyList()
                else -> {
                    if (!nested.isJsonArray) return invalid()
                    val parsed = ArrayList<KugouLiteAlbumSearchSingerDto>(nested.asJsonArray.size())
                    for (singerElement in nested.asJsonArray) {
                        val singerObject = singerElement.takeIf(JsonElement::isJsonObject)?.asJsonObject
                            ?: return invalid()
                        // Name is display-only. Unknown/unverified nested identity fields are ignored.
                        val display = singerObject.optionalExactText("name")
                            ?: if (singerObject.hasNonNull("name")) return invalid() else null
                        parsed += KugouLiteAlbumSearchSingerDto(displayName = display)
                    }
                    parsed
                }
            }

            albums += KugouLiteAlbumSearchAlbumDto(
                albumId = albumId,
                albumName = albumName,
                singer = singer,
                singerId = singerId,
                singers = singers,
                image = image,
                publishTime = publishTime,
                songCount = songCount,
            )
        }

        if (total < albums.size) return invalid()
        if (
            albums.isEmpty() &&
            total != 0 &&
            !(requirePageMetadata && (requestedPage - 1) * requestedPageSize >= total)
        ) return invalid()
        if (albums.distinctBy(KugouLiteAlbumSearchAlbumDto::albumId).size != albums.size) return invalid()
        return RemoteDataResult.Success(KugouLiteAlbumSearchPage(total = total, albums = albums))
    }
}

internal class KugouLiteAlbumSearchAdapter {
    fun map(page: KugouLiteAlbumSearchPage): RemoteDataResult<KugouLiteAlbumSearchAdaptedPage> {
        val rows = ArrayList<KugouLiteAlbumSearchAdaptedRow>(page.albums.size)
        for (dto in page.albums) {
            val albumId = dto.albumId.takeIf(LITE_ALBUM_POSITIVE_ID::matches) ?: return invalid()
            val title = dto.albumName.trim().takeIf(String::isNotEmpty) ?: return invalid()
            val artist = dto.singer?.trim()?.takeIf(String::isNotEmpty)
            val binding = KugouRemoteBinding(
                provenance = KugouBackendProvenance.Known(KugouBackend.LITE),
                nativeIdentity = KugouNativeIdentity(
                    role = KugouNativeIdentityRole.ALBUM_ID,
                    value = albumId,
                ),
            )
            rows += KugouLiteAlbumSearchAdaptedRow(
                binding = binding,
                album = SearchAlbumResult(
                    // Keep the accepted native Lite locator rather than manufacturing a
                    // cross-backend RemoteCatalogRef that could route into Standard detail.
                    id = albumId,
                    title = title,
                    artist = artist,
                    artistRef = null,
                    artworkUrl = safeLiteAlbumArtwork(dto.image),
                    releaseLabel = dto.publishTime?.trim()?.takeIf(String::isNotEmpty),
                    songCount = dto.songCount,
                ),
            )
        }
        return RemoteDataResult.Success(KugouLiteAlbumSearchAdaptedPage(total = page.total, rows = rows))
    }
}

internal class KugouLiteAlbumSearchRemoteDataSource(
    private val requestFactory: KugouLiteAlbumSearchRequestFactory = KugouLiteAlbumSearchRequestFactory(),
    private val parser: KugouLiteAlbumSearchResponseParser = KugouLiteAlbumSearchResponseParser(),
    private val adapter: KugouLiteAlbumSearchAdapter = KugouLiteAlbumSearchAdapter(),
    private val executeRequest: suspend (Request) -> RemoteDataResult<KugouHttpResponse> =
        defaultKugouLiteAlbumSearchExecutor(),
) : SearchAlbumRepository {
    override suspend fun searchAlbums(query: String): RemoteDataResult<SearchAlbumResults> = searchAlbums(query, 1)

    override suspend fun searchAlbums(query: String, page: Int): RemoteDataResult<SearchAlbumResults> {
        val request = requestFactory.create(query, page)
        return when (val transport = executeRequest(request)) {
            is RemoteDataResult.Failure -> transport
            is RemoteDataResult.Success -> handleResponse(transport.value, page)
        }
    }

    private fun handleResponse(response: KugouHttpResponse, page: Int): RemoteDataResult<SearchAlbumResults> =
        when (response.statusCode) {
            in 200..299 -> when (val parsed = parser.parse(response.body, page)) {
                is RemoteDataResult.Failure -> parsed
                is RemoteDataResult.Success -> when (val mapped = adapter.map(parsed.value)) {
                    is RemoteDataResult.Failure -> mapped
                    is RemoteDataResult.Success -> RemoteDataResult.Success(mapped.value.toSearchAlbumResults())
                }
            }
            in 300..399 -> RemoteDataResult.Failure(
                RemoteDataError.ProviderFailure(response.statusCode, "Unexpected redirect"),
            )
            401 -> RemoteDataResult.Failure(RemoteDataError.AuthRequired)
            403 -> RemoteDataResult.Failure(RemoteDataError.AccessDenied)
            404 -> RemoteDataResult.Failure(RemoteDataError.NotFound)
            429 -> RemoteDataResult.Failure(RemoteDataError.RateLimited)
            else -> RemoteDataResult.Failure(RemoteDataError.ProviderFailure(response.statusCode, null))
        }
}

internal fun defaultKugouLiteAlbumSearchRepository(): SearchAlbumRepository =
    KugouLiteAlbumSearchRemoteDataSource()

private fun defaultKugouLiteAlbumSearchExecutor(): suspend (Request) -> RemoteDataResult<KugouHttpResponse> {
    val client = KugouHttpClient(newKugouLiteAlbumSearchHttpClient())
    return { request -> client.execute(request) }
}

private fun readLiteAlbumJson(reader: JsonReader, depth: Int = 0): JsonElement {
    require(depth < 128)
    return when (reader.peek()) {
        JsonToken.BEGIN_OBJECT -> JsonObject().apply {
            reader.beginObject()
            while (reader.hasNext()) {
                val name = reader.nextName()
                if (has(name)) throw LiteAlbumDuplicateField(reader.path)
                add(name, readLiteAlbumJson(reader, depth + 1))
            }
            reader.endObject()
        }
        JsonToken.BEGIN_ARRAY -> JsonArray().apply {
            reader.beginArray()
            while (reader.hasNext()) add(readLiteAlbumJson(reader, depth + 1))
            reader.endArray()
        }
        JsonToken.STRING -> JsonPrimitive(reader.nextString())
        JsonToken.NUMBER -> JsonParser.parseString(reader.nextString())
        JsonToken.BOOLEAN -> JsonPrimitive(reader.nextBoolean())
        JsonToken.NULL -> {
            reader.nextNull()
            JsonNull.INSTANCE
        }
        else -> throw IllegalArgumentException("Invalid Lite Album JSON value")
    }
}

private class LiteAlbumDuplicateField(val location: String) : IllegalArgumentException()

internal data class LiteAlbumRejection(
    val path: String,
    val rowIndex: Int?,
    val expectedType: String,
    val observedType: String,
    val presence: String,
    val duplicateKeyCategory: String?,
    val invariant: String,
)

/** Opt-in failure-only schema inspection; never records provider field values. */
private fun classifyLiteAlbumRejection(body: String): LiteAlbumRejection {
    fun problem(path: String, expected: String, actual: JsonElement?, reason: String): LiteAlbumRejection {
        val row = Regex("""lists\[(\d+)]""").find(path)?.groupValues?.get(1)?.toIntOrNull()
        val observed = when {
            actual == null -> "missing"
            actual.isJsonNull -> "null"
            actual.isJsonObject -> "object"
            actual.isJsonArray -> "array"
            actual.asJsonPrimitive.isString -> "string"
            actual.asJsonPrimitive.isNumber -> "number"
            else -> "boolean"
        }
        return LiteAlbumRejection(path, row, expected, observed,
            when (observed) { "missing" -> "missing"; "null" -> "null"; else -> "present" },
            null, reason)
    }
    val json = try {
        JsonReader(StringReader(body)).use { reader ->
            reader.strictness = Strictness.STRICT
            val element = readLiteAlbumJson(reader)
            if (reader.peek() != JsonToken.END_DOCUMENT) return problem("$", "single document", element, "trailing_content")
            element
        }
    } catch (e: LiteAlbumDuplicateField) {
        return LiteAlbumRejection(e.location,
            Regex("""lists\[(\d+)]""").find(e.location)?.groupValues?.get(1)?.toIntOrNull(),
            "unique object member", "duplicate key", "present", "object_member", "duplicate_member")
    } catch (_: Exception) {
        return LiteAlbumRejection("$", null, "strict JSON", "malformed", "unknown", null, "syntax_or_depth")
    }
    if (!json.isJsonObject) return problem("$", "object", json, "root_type")
    val root = json.asJsonObject
    if (root.requiredExactInt("error_code") == null) return problem("$.error_code", "exact integer", root.get("error_code"), "envelope_error_code")
    if (root.requiredExactInt("status") != 1) return problem("$.status", "exact integer 1", root.get("status"), "envelope_status")
    if (root.hasNonNull("error_msg") && root.optionalExactText("error_msg", allowEmpty = true) == null)
        return problem("$.error_msg", "optional string", root.get("error_msg"), "error_message_type")
    val data = root.get("data")
    if (data == null || !data.isJsonObject) return problem("$.data", "object", data, "data_type")
    val d = data.asJsonObject
    val total = d.requiredExactInt("total")
    if (total == null || total < 0) return problem("$.data.total", "nonnegative exact integer", d.get("total"), "total")
    for ((key, number) in listOf("page" to 1, "pagesize" to 20)) {
        if (!d.optionalExactIntMatches(key, number)) return problem("$.data.$key", "optional exact integer $number", d.get(key), "pagination")
    }
    val lists = d.get("lists")
    if (lists == null || !lists.isJsonArray) return problem("$.data.lists", "array", lists, "list_type")
    val rows = lists.asJsonArray
    if (rows.size() > 20) return problem("$.data.lists", "at most 20 rows", lists, "page_bound")
    val ids = HashSet<String>()
    rows.forEachIndexed { index, entry ->
        val path = "$.data.lists[$index]"
        if (!entry.isJsonObject) return problem(path, "object", entry, "row_type")
        val row = entry.asJsonObject
        val id = row.requiredPositiveProviderId("albumid")
        if (id == null) return problem("$path.albumid", "positive provider id", row.get("albumid"), "native_identity")
        if (row.requiredExactText("albumname") == null)
            return problem("$path.albumname", "nonempty string", row.get("albumname"), "album_name")
        val singerValue = row.get("singer")
        if (
            singerValue != null &&
            !singerValue.isJsonNull &&
            (!singerValue.isJsonPrimitive || !singerValue.asJsonPrimitive.isString)
        ) {
            return problem("$path.singer", "optional string; blank means absent", singerValue, "display_text")
        }
        for (key in listOf("publish_time")) {
            if (row.hasNonNull(key) && row.optionalExactText(key) == null)
                return problem("$path.$key", "optional nonempty string", row.get(key), "display_text")
        }
        if (row.hasNonNull("singerid") && row.optionalProviderIdAllowZero("singerid") == null)
            return problem("$path.singerid", "optional provider id including zero", row.get("singerid"), "singer_id")
        val count = row.optionalExactInt("songcount")
        if (row.hasNonNull("songcount") && (count == null || count < 0))
            return problem("$path.songcount", "optional nonnegative exact integer", row.get("songcount"), "song_count")
        val singers = row.get("singers")
        if (singers != null && !singers.isJsonNull) {
            if (!singers.isJsonArray) return problem("$path.singers", "array", singers, "singers_type")
            singers.asJsonArray.forEachIndexed { nestedIndex, nested ->
                val nestedPath = "$path.singers[$nestedIndex]"
                if (!nested.isJsonObject) return problem(nestedPath, "object", nested, "nested_singer_type")
                val singer = nested.asJsonObject
                if (singer.hasNonNull("name") && singer.optionalExactText("name") == null)
                    return problem("$nestedPath.name", "optional nonempty string", singer.get("name"), "nested_singer_name")
            }
        }
        if (!ids.add(id)) return problem("$path.albumid", "unique album id", row.get("albumid"), "duplicate_native_identity")
    }
    if (total < rows.size()) return problem("$.data.total", "at least row count", d.get("total"), "total_less_than_page")
    if (rows.size() == 0 && total != 0) return problem("$.data.lists", "nonempty for positive total", lists, "empty_page")
    return LiteAlbumRejection("$", null, "known accepted schema", "unknown", "unknown", null, "classifier_gap")
}

private val LITE_ALBUM_INTEGER = Regex("-?(0|[1-9][0-9]*)")
private val LITE_ALBUM_POSITIVE_ID = Regex("[1-9][0-9]*")
private val LITE_ALBUM_ID_ALLOW_ZERO = Regex("0|[1-9][0-9]*")

private fun JsonObject.requiredExactInt(name: String): Int? {
    val value = get(name) ?: return null
    if (!value.isJsonPrimitive || !value.asJsonPrimitive.isNumber) return null
    val lexical = value.asJsonPrimitive.asString
    if (!lexical.matches(LITE_ALBUM_INTEGER)) return null
    return try {
        BigDecimal(lexical).intValueExact()
    } catch (_: ArithmeticException) {
        null
    }
}

private fun JsonObject.optionalExactInt(name: String): Int? {
    val value = get(name) ?: return null
    if (value.isJsonNull) return null
    return requiredExactInt(name)
}

/**
 * Frozen Lite Album evidence permits absent optional first-page metadata. Explicit JSON null is
 * treated the same as absence, but any present non-null scalar must be an exact integer and match
 * the accepted first-page value.
 */
private fun JsonObject.optionalExactIntMatches(name: String, expected: Int): Boolean {
    val value = get(name) ?: return true
    if (value.isJsonNull) return true
    return requiredExactInt(name) == expected
}

private fun JsonObject.requiredExactText(name: String): String? {
    val value = get(name) ?: return null
    if (!value.isJsonPrimitive || !value.asJsonPrimitive.isString) return null
    return value.asString.trim().takeIf(String::isNotEmpty)
}

private fun JsonObject.optionalExactText(name: String, allowEmpty: Boolean = false): String? {
    val value = get(name) ?: return null
    if (value.isJsonNull) return null
    if (!value.isJsonPrimitive || !value.asJsonPrimitive.isString) return null
    val text = value.asString
    return if (allowEmpty) text else text.trim().takeIf(String::isNotEmpty)
}

private fun JsonObject.requiredPositiveProviderId(name: String): String? {
    val value = get(name) ?: return null
    if (!value.isJsonPrimitive) return null
    val scalar = value.asJsonPrimitive
    if (!scalar.isString && !scalar.isNumber) return null
    return scalar.asString.trim().takeIf(LITE_ALBUM_POSITIVE_ID::matches)
}

private fun JsonObject.optionalProviderIdAllowZero(name: String): String? {
    val value = get(name) ?: return null
    if (value.isJsonNull || !value.isJsonPrimitive) return null
    val scalar = value.asJsonPrimitive
    if (!scalar.isString && !scalar.isNumber) return null
    return scalar.asString.trim().takeIf(LITE_ALBUM_ID_ALLOW_ZERO::matches)
}

private fun JsonObject.hasNonNull(name: String): Boolean = has(name) && !get(name).isJsonNull

internal fun safeLiteAlbumArtwork(raw: String?): String? {
    val source = raw?.trim()?.takeIf(String::isNotEmpty) ?: return null
    if ((!source.startsWith("https://", ignoreCase = true) && !source.startsWith("http://", ignoreCase = true)) ||
        source.any { it.isWhitespace() || it.isISOControl() || it == '\\' } ||
        '{' in source || '}' in source || Regex("(?i)%7b|%7d").containsMatchIn(source)
    ) return null
    val url = source.toHttpUrlOrNull() ?: return null
    if (!url.isHttps && !(url.scheme == "http" && url.host == "imge.kugou.com" && url.port == 80)) return null
    return normalizeKugouImageUrl(source)
}

private fun <T> invalid(): RemoteDataResult<T> =
    RemoteDataResult.Failure(RemoteDataError.InvalidResponse)
