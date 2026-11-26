package com.wenking.samoyedmusic.feature.discover.remote

import com.google.gson.Gson
import com.google.gson.JsonElement
import com.google.gson.JsonObject
import com.google.gson.JsonParseException
import com.google.gson.JsonParser
import com.google.gson.annotations.SerializedName
import com.wenking.samoyedmusic.core.remote.RemoteDataError
import com.wenking.samoyedmusic.core.remote.RemoteDataResult
import com.wenking.samoyedmusic.data.remote.kugou.KugouAnonymousContext
import com.wenking.samoyedmusic.data.remote.kugou.KugouDiscoverNewSongRequestFactory
import com.wenking.samoyedmusic.data.remote.kugou.KugouHttpClient
import com.wenking.samoyedmusic.data.remote.kugou.KugouHttpResponse
import com.wenking.samoyedmusic.feature.discover.DiscoverNewSongProviderItem
import com.wenking.samoyedmusic.feature.discover.DiscoverNewSongRepository
import okhttp3.Request

private data class KugouDiscoverNewSongRowDto(
    @SerializedName("album_audio_id") val albumAudioId: JsonElement?,
    @SerializedName("audio_id") val audioId: JsonElement?,
    val songname: String?,
    @SerializedName("author_name") val authorName: String?,
    val authors: List<KugouDiscoverNewSongAuthorDto>?,
    @SerializedName("album_id") val albumId: JsonElement?,
    @SerializedName("album_name") val albumName: String?,
    @SerializedName("album_sizable_cover") val albumSizableCover: String?,
    @SerializedName("timelength_128") val timeLength128: Long?,
    val hash: String?,
    @SerializedName("publish_date") val publishDate: String?,
)

private data class KugouDiscoverNewSongAuthorDto(
    @SerializedName("author_id") val authorId: JsonElement?,
    @SerializedName("author_name") val authorName: String?,
)

internal class KugouDiscoverNewSongResponseParser(
    private val gson: Gson = Gson(),
) {
    fun parse(body: String): RemoteDataResult<List<DiscoverNewSongProviderItem>> {
        val root = parseRoot(body) ?: return discoverProviderInvalid()
        providerFailure(root)?.let { return it }
        if (root.intValue("status") != 1) return discoverProviderInvalid()
        val data = root.get("data") ?: return discoverProviderInvalid()
        val rows = when {
            data.isJsonArray -> data.asJsonArray
            data.isJsonObject -> data.asJsonObject.firstArray("info", "data", "songs", "lists")
            else -> null
        } ?: return discoverProviderInvalid()
        val total = if (data.isJsonArray) {
            root.intValue("total") ?: return discoverProviderInvalid()
        } else {
            data.asJsonObject.intValue("total")
        }
        total?.let { if (it < 0 || it < rows.size()) return discoverProviderInvalid() }

        val mapped = ArrayList<DiscoverNewSongProviderItem>(rows.size())
        for (element in rows) {
            val row = try {
                gson.fromJson(element, KugouDiscoverNewSongRowDto::class.java)
            } catch (_: RuntimeException) {
                null
            } ?: return discoverProviderInvalid()
            val nativeId = row.albumAudioId.opaqueId() ?: return discoverProviderInvalid()
            val title = row.songname?.trim()?.takeIf(String::isNotEmpty) ?: return discoverProviderInvalid()
            val durationMs = row.timeLength128?.also { if (it < 0L) return discoverProviderInvalid() }
            val singleAuthor = row.authors.orEmpty().singleOrNull()
            val artistRef = singleAuthor?.let {
                kugouDiscoverArtistRef(it.authorId.opaqueId(), it.authorName)
            }
            val song = mapKugouDiscoverSong(
                KugouDiscoverSongMappingInput(
                    nativeId = nativeId,
                    albumAudioId = nativeId,
                    title = title,
                    artist = row.authorName,
                    album = row.albumName,
                    hash = row.hash,
                    artworkUrl = row.albumSizableCover,
                    durationMs = durationMs,
                    artistRef = artistRef,
                ),
            ) ?: return discoverProviderInvalid()
            mapped += DiscoverNewSongProviderItem(
                song = song,
                releaseLabel = row.publishDate?.trim()?.takeIf(String::isNotEmpty),
            )
        }
        return RemoteDataResult.Success(mapped)
    }
}

internal class KugouDiscoverNewSongRepository(
    private val requestFactory: KugouDiscoverNewSongRequestFactory,
    private val executeRequest: suspend (Request) -> RemoteDataResult<KugouHttpResponse>,
    private val parser: KugouDiscoverNewSongResponseParser = KugouDiscoverNewSongResponseParser(),
) : DiscoverNewSongRepository {
    override suspend fun loadNewSongs(): RemoteDataResult<List<DiscoverNewSongProviderItem>> =
        when (val transport = executeRequest(requestFactory.create())) {
            is RemoteDataResult.Failure -> transport
            is RemoteDataResult.Success -> mapDiscoverHttpResponse(transport.value, parser::parse)
        }
}

internal fun defaultKugouDiscoverNewSongRepository(): DiscoverNewSongRepository {
    val context = KugouAnonymousContext()
    val httpClient = KugouHttpClient()
    return KugouDiscoverNewSongRepository(KugouDiscoverNewSongRequestFactory(context), httpClient::execute)
}

private fun parseRoot(body: String): JsonObject? = try {
    JsonParser.parseString(body).takeIf(JsonElement::isJsonObject)?.asJsonObject
} catch (_: JsonParseException) {
    null
} catch (_: RuntimeException) {
    null
}

internal fun JsonObject.intValue(name: String): Int? = try {
    get(name)?.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isNumber }?.asInt
} catch (_: RuntimeException) {
    null
}

internal fun JsonObject.firstArray(vararg names: String) = names.firstNotNullOfOrNull { name ->
    get(name)?.takeIf(JsonElement::isJsonArray)?.asJsonArray
}

internal fun providerFailure(root: JsonObject): RemoteDataResult.Failure? {
    val code = root.intValue("error_code") ?: return null
    if (code == 0) return null
    val message = runCatching { root.get("error_msg")?.asString }.getOrNull()?.trim()?.takeIf(String::isNotEmpty)
    return RemoteDataResult.Failure(RemoteDataError.ProviderFailure(code, message))
}
