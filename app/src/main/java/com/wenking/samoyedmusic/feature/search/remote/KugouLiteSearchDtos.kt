package com.wenking.samoyedmusic.feature.search.remote

import com.google.gson.Gson
import com.google.gson.JsonParseException
import com.google.gson.JsonArray
import com.google.gson.JsonElement
import com.google.gson.JsonNull
import com.google.gson.JsonObject
import com.google.gson.JsonPrimitive
import com.google.gson.JsonParser
import com.google.gson.Strictness
import com.google.gson.annotations.SerializedName
import com.google.gson.stream.JsonReader
import com.google.gson.stream.JsonToken
import java.io.StringReader
import java.math.BigDecimal
import com.wenking.samoyedmusic.core.model.AudioQuality
import com.wenking.samoyedmusic.core.model.PlaybackAccess
import com.wenking.samoyedmusic.core.model.RemoteCatalogEntityKind
import com.wenking.samoyedmusic.core.model.RemoteCatalogProvider
import com.wenking.samoyedmusic.core.model.RemoteCatalogRef
import com.wenking.samoyedmusic.core.model.Song
import com.wenking.samoyedmusic.core.remote.RemoteDataError
import com.wenking.samoyedmusic.core.remote.RemoteDataResult
import com.wenking.samoyedmusic.feature.search.SearchSongProviderMetadata
import com.wenking.samoyedmusic.feature.search.SearchSongResult
import com.wenking.samoyedmusic.feature.search.SearchSongResults
import com.wenking.samoyedmusic.diagnostics.LiteHashIdentityCorrelationDiagnostics

internal data class KugouLiteSearchEnvelopeDto(
    val status: Int?,
    @SerializedName("error_code") val errorCode: Int?,
    @SerializedName("error_msg") val errorMessage: String?,
    val data: KugouLiteSearchDataDto?,
)

internal data class KugouLiteSearchDataDto(
    val page: Int?,
    val pagesize: Int?,
    val from: Int?,
    val size: Int?,
    val total: Int?,
    val lists: List<KugouLiteSearchSongDto?>?,
)

internal data class KugouLiteSearchSongDto(
    @SerializedName("MixSongID") val mixSongId: String?,
    @SerializedName("ID") val providerSongId: String?,
    @SerializedName("AlbumID") val albumId: String?,
    @SerializedName("FileHash") val fileHash: String?,
    @SerializedName("HQFileHash") val highQualityFileHash: String?,
    @SerializedName("SQFileHash") val superQualityFileHash: String?,
    @SerializedName("AlbumImage") val albumImage: String?,
    @SerializedName("Image") val image: String?,
    @SerializedName("SongName") val songName: String?,
    @SerializedName("OriSongName") val originalSongName: String?,
    @SerializedName("SingerName") val singerName: String?,
    @SerializedName("Duration") val durationSeconds: Long?,
    @SerializedName("Privilege") val privilege: Int?,
    @SerializedName("trans_param") val transParam: KugouTransParamDto?,
)

internal data class KugouLiteSearchPage(
    val total: Int,
    val songs: List<KugouLiteSearchSongDto>,
)

internal class KugouLiteSearchResponseParser(
    private val gson: Gson = Gson(),
) {
    fun parse(body: String): RemoteDataResult<KugouLiteSearchPage> =
        parseInternal(body, requestedPage = 1, requestedPageSize = 30, requirePageMetadata = false)

    fun parse(
        body: String,
        requestedPage: Int,
        requestedPageSize: Int = 30,
    ): RemoteDataResult<KugouLiteSearchPage> =
        parseInternal(body, requestedPage, requestedPageSize, requirePageMetadata = true)

    private fun parseInternal(
        body: String,
        requestedPage: Int,
        requestedPageSize: Int,
        requirePageMetadata: Boolean,
    ): RemoteDataResult<KugouLiteSearchPage> {
        val envelope = try {
            val root = JsonReader(StringReader(body)).use { reader ->
                reader.strictness = Strictness.STRICT
                val value = readLiteJson(reader)
                require(reader.peek() == JsonToken.END_DOCUMENT)
                require(value.isJsonObject)
                value.asJsonObject
            }
            validateLiteEnvelope(root)
            gson.fromJson(root, KugouLiteSearchEnvelopeDto::class.java)
        } catch (_: JsonParseException) {
            return RemoteDataResult.Failure(RemoteDataError.InvalidResponse)
        } catch (_: RuntimeException) {
            return RemoteDataResult.Failure(RemoteDataError.InvalidResponse)
        } catch (_: java.io.IOException) {
            return RemoteDataResult.Failure(RemoteDataError.InvalidResponse)
        } ?: return RemoteDataResult.Failure(RemoteDataError.InvalidResponse)

        val status = envelope.status ?: return RemoteDataResult.Failure(RemoteDataError.InvalidResponse)
        val errorCode = envelope.errorCode ?: return RemoteDataResult.Failure(RemoteDataError.InvalidResponse)
        if (status != 1 || errorCode != 0) {
            val message = envelope.errorMessage?.trim()?.takeIf(String::isNotEmpty)
            return if (errorCode == 20028 || message.isAuthOrRiskChallenge()) {
                RemoteDataResult.Failure(RemoteDataError.AuthRequired)
            } else {
                RemoteDataResult.Failure(RemoteDataError.ProviderFailure(errorCode, message))
            }
        }

        val data = envelope.data ?: return RemoteDataResult.Failure(RemoteDataError.InvalidResponse)
        val total = data.total ?: return RemoteDataResult.Failure(RemoteDataError.InvalidResponse)
        val rows = data.lists ?: return RemoteDataResult.Failure(RemoteDataError.InvalidResponse)
        val pageWindowValid = if (requirePageMetadata) {
            val page = data.page ?: return RemoteDataResult.Failure(RemoteDataError.InvalidResponse)
            val pageSize = data.pagesize ?: return RemoteDataResult.Failure(RemoteDataError.InvalidResponse)
            val from = data.from ?: return RemoteDataResult.Failure(RemoteDataError.InvalidResponse)
            val size = data.size ?: return RemoteDataResult.Failure(RemoteDataError.InvalidResponse)
            validSearchPageWindow(requestedPage, requestedPageSize, page, pageSize, from, size, total, rows.size)
        } else {
            total >= rows.size
        }
        if (!pageWindowValid || rows.any { it == null }) {
            return RemoteDataResult.Failure(RemoteDataError.InvalidResponse)
        }

        return RemoteDataResult.Success(
            KugouLiteSearchPage(
                total = total,
                songs = rows.filterNotNull(),
            ),
        )
    }
}

/** Read before Gson reconstruction: strict syntax and duplicate detection retain raw authority. */
private fun readLiteJson(reader: JsonReader, depth: Int = 0): JsonElement {
    require(depth < 128)
    return when (reader.peek()) {
        JsonToken.BEGIN_OBJECT -> JsonObject().apply {
            reader.beginObject()
            while (reader.hasNext()) {
                val name = reader.nextName()
                require(!has(name)) { "Duplicate Lite response field" }
                add(name, readLiteJson(reader, depth + 1))
            }
            reader.endObject()
        }
        JsonToken.BEGIN_ARRAY -> JsonArray().apply {
            reader.beginArray()
            while (reader.hasNext()) add(readLiteJson(reader, depth + 1))
            reader.endArray()
        }
        JsonToken.STRING -> JsonPrimitive(reader.nextString())
        // Strict reader has already validated the numeric token; retain its lexical form.
        JsonToken.NUMBER -> JsonParser.parseString(reader.nextString())
        JsonToken.BOOLEAN -> JsonPrimitive(reader.nextBoolean())
        JsonToken.NULL -> { reader.nextNull(); JsonNull.INSTANCE }
        else -> throw IllegalArgumentException("Invalid Lite JSON value")
    }
}

private fun validateLiteEnvelope(root: JsonObject) {
    val status = root.get("status").liteInteger(allowString = false).intValueExact()
    val errorCode = root.get("error_code").liteInteger(allowString = false).intValueExact()
    require(status == 0 || status == 1)
    require(errorCode >= 0)
    root.validateLiteText("error_msg")
    val data = root.get("data")
    require(data == null || data.isJsonNull || data.isJsonObject)
    val isSuccess = status == 1 && errorCode == 0
    // Failed operations may omit data/rows, but present raw fields must be valid
    // before Gson reconstructs any part of the envelope, including failure rows.
    if (data == null || data.isJsonNull) {
        require(!isSuccess)
        return
    }
    val page = data.asJsonObject
    val total = page.get("total")
    if (isSuccess) require(total != null && !total.isJsonNull)
    total?.takeUnless(JsonElement::isJsonNull)?.liteInteger()?.intValueExact()
    listOf("page", "pagesize", "from", "size").forEach { name ->
        page.get(name)?.takeUnless(JsonElement::isJsonNull)?.liteInteger(allowString = false)?.intValueExact()
    }
    val lists = page.get("lists")
    if (lists == null) {
        require(!isSuccess)
        return
    }
    require(lists.isJsonArray)
    lists.asJsonArray.forEach { item ->
        require(item.isJsonObject)
        val row = item.asJsonObject
        val mixId = row.get("MixSongID")
        require(mixId != null && mixId.isJsonPrimitive)
        require(mixId.asJsonPrimitive.isString || mixId.asJsonPrimitive.isNumber)
        require(mixId.asString.positiveDecimalOrNull() != null)
        listOf(
            "SongName",
            "OriSongName",
            "SingerName",
            "FileHash",
            "HQFileHash",
            "SQFileHash",
            "AlbumImage",
            "Image",
        )
            .forEach(row::validateLiteText)
        listOf("ID", "AlbumID").forEach { name ->
            row.get(name)?.takeUnless(JsonElement::isJsonNull)?.let { value ->
                require(value.isJsonPrimitive && (value.asJsonPrimitive.isString || value.asJsonPrimitive.isNumber))
            }
        }
        row.get("Duration")?.takeUnless(JsonElement::isJsonNull)?.liteInteger()?.longValueExact()
        row.get("Privilege")?.takeUnless(JsonElement::isJsonNull)?.liteInteger()?.intValueExact()
        row.get("trans_param")?.takeUnless(JsonElement::isJsonNull)?.let { transParam ->
            require(transParam.isJsonObject)
            transParam.asJsonObject.validateLiteText("union_cover")
        }
    }
}

private fun JsonObject.validateLiteText(name: String) {
    get(name)?.takeUnless(JsonElement::isJsonNull)?.let { value ->
        require(value.isJsonPrimitive && value.asJsonPrimitive.isString)
    }
}

private fun JsonElement?.liteInteger(allowString: Boolean = true): BigDecimal {
    require(this != null && isJsonPrimitive)
    val scalar = asJsonPrimitive
    require(scalar.isNumber || (allowString && scalar.isString))
    if (!allowString) require(scalar.asString.matches(Regex("-?(0|[1-9][0-9]*)")))
    return BigDecimal(scalar.asString)
}

internal class KugouLiteSearchAdapter {
    fun map(page: KugouLiteSearchPage): RemoteDataResult<SearchSongResults> {
        val mapped = ArrayList<SearchSongResult>(page.songs.size)
        page.songs.forEach { row ->
            val result = mapSong(row)
                ?: return RemoteDataResult.Failure(RemoteDataError.InvalidResponse)
            mapped += result
        }
        if (mapped.distinctBy(SearchSongResult::id).size != mapped.size) {
            return RemoteDataResult.Failure(RemoteDataError.InvalidResponse)
        }
        return RemoteDataResult.Success(
            SearchSongResults(
                totalCount = page.total,
                songs = mapped,
            ),
        )
    }

    private fun mapSong(dto: KugouLiteSearchSongDto): SearchSongResult? {
        val mixSongId = dto.mixSongId.positiveDecimalOrNull() ?: return null
        val title = stripLiteSearchEm(dto.originalSongName)
            ?: stripLiteSearchEm(dto.songName)
            ?: return null
        val artist = stripLiteSearchEm(dto.singerName) ?: return null
        val durationMs = dto.durationSeconds?.let { seconds ->
            if (seconds < 0L || seconds > Long.MAX_VALUE / 1_000L) return null
            seconds * 1_000L
        }
        val providerSongId = dto.providerSongId.positiveDecimalOrNull()
        val albumId = dto.albumId.positiveDecimalOrNull()
        val fileHash = dto.fileHash.providerHashOrNull()
        val highQualityFileHash = dto.highQualityFileHash.providerHashOrNull()
        val superQualityFileHash = dto.superQualityFileHash.providerHashOrNull()
        val artworkUrl = normalizeKugouArtwork(
            dto.albumImage?.takeIf(String::isNotBlank)
                ?: dto.image?.takeIf(String::isNotBlank)
                ?: dto.transParam?.unionCover?.takeIf(String::isNotBlank),
        )
        val quality = when {
            superQualityFileHash != null -> AudioQuality.SuperQuality
            highQualityFileHash != null -> AudioQuality.HighQuality
            else -> AudioQuality.Unknown
        }
        val qualityLabel = when (quality) {
            AudioQuality.SuperQuality -> "SQ"
            AudioQuality.HighQuality -> "HQ"
            else -> null
        }
        val songRef = RemoteCatalogRef(
            provider = RemoteCatalogProvider.Kugou,
            entityKind = RemoteCatalogEntityKind.Song,
            nativeId = mixSongId,
        )
        val song = Song(
            id = songRef.canonicalId(),
            hash = fileHash,
            title = title,
            artist = artist,
            album = null,
            artworkUrl = artworkUrl,
            durationMs = durationMs,
            quality = quality,
            playbackAccess = PlaybackAccess.Unresolved,
            providerAlbumId = albumId,
        )
        LiteHashIdentityCorrelationDiagnostics.registerSearch(mixSongId, fileHash)
        return SearchSongResult(
            id = song.id,
            song = song,
            albumTitle = null,
            qualityLabel = qualityLabel,
            artworkIdentity = artworkUrl ?: song.id,
            providerMetadata = SearchSongProviderMetadata(
                mixSongId = mixSongId,
                providerSongId = providerSongId,
                albumId = albumId,
                fileHash = fileHash,
                highQualityFileHash = highQualityFileHash,
                superQualityFileHash = superQualityFileHash,
                privilege = dto.privilege,
            ),
        )
    }
}

private val POSITIVE_DECIMAL = Regex("[1-9][0-9]*")
private val PROVIDER_HASH = Regex("(?i)[0-9a-f]{32}")
private val EM_TAG = Regex("(?i)</?em[^>]*>")
private val AUTH_OR_RISK = Regex("(?i)login|auth|captcha|challenge|risk|20028|验证|登录")

private fun String?.positiveDecimalOrNull(): String? =
    this?.trim()?.takeIf { it.matches(POSITIVE_DECIMAL) }

private fun String?.providerHashOrNull(): String? =
    this?.trim()?.takeIf { it.matches(PROVIDER_HASH) }

private fun stripLiteSearchEm(value: String?): String? =
    value?.replace(EM_TAG, "")?.trim()?.takeIf(String::isNotEmpty)

private fun String?.isAuthOrRiskChallenge(): Boolean =
    this != null && AUTH_OR_RISK.containsMatchIn(this)
