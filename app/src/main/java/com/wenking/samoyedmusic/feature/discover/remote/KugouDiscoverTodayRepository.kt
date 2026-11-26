package com.wenking.samoyedmusic.feature.discover.remote

import com.google.gson.Gson
import com.google.gson.JsonElement
import com.google.gson.JsonObject
import com.google.gson.JsonParseException
import com.google.gson.JsonParser
import com.google.gson.annotations.SerializedName
import com.wenking.samoyedmusic.core.model.Song
import com.wenking.samoyedmusic.core.remote.RemoteDataResult
import com.wenking.samoyedmusic.data.remote.kugou.KugouAnonymousContext
import com.wenking.samoyedmusic.data.remote.kugou.KugouDiscoverTodayRequestFactory
import com.wenking.samoyedmusic.data.remote.kugou.KugouHttpClient
import com.wenking.samoyedmusic.data.remote.kugou.KugouHttpResponse
import com.wenking.samoyedmusic.feature.discover.DiscoverTodayRepository
import okhttp3.Request

private data class KugouDiscoverTodayRowDto(
    val mixsongid: JsonElement?,
    @SerializedName("album_audio_id") val albumAudioId: JsonElement?,
    val songname: String?,
    @SerializedName("author_name") val authorName: String?,
    val singerinfo: List<KugouDiscoverTodaySingerDto>?,
    @SerializedName("album_name") val albumName: String?,
    val hash: String?,
    @SerializedName("sizable_cover") val sizableCover: String?,
    @SerializedName("time_length") val timeLengthSeconds: Long?,
)

private data class KugouDiscoverTodaySingerDto(
    val id: JsonElement?,
    val name: String?,
)

internal class KugouDiscoverTodayResponseParser(
    private val gson: Gson = Gson(),
) {
    fun parse(body: String): RemoteDataResult<List<Song>> {
        val root = parseTodayRoot(body) ?: return discoverProviderInvalid()
        providerFailure(root)?.let { return it }
        if (root.intValue("status") != 1) return discoverProviderInvalid()
        val rows = root.get("data")
            ?.takeIf(JsonElement::isJsonObject)
            ?.asJsonObject
            ?.firstArray("song_list")
            ?: root.firstArray("song_list")
            ?: return discoverProviderInvalid()

        val mapped = ArrayList<Song>(rows.size())
        for (element in rows) {
            val row = try {
                gson.fromJson(element, KugouDiscoverTodayRowDto::class.java)
            } catch (_: RuntimeException) {
                null
            } ?: return discoverProviderInvalid()
            val mixId = row.mixsongid.opaqueId()
            val albumAudioId = row.albumAudioId.opaqueId()
            if (mixId != null && albumAudioId != null && mixId != albumAudioId) return discoverProviderInvalid()
            val nativeId = mixId ?: albumAudioId ?: return discoverProviderInvalid()
            val title = row.songname?.trim()?.takeIf(String::isNotEmpty) ?: return discoverProviderInvalid()
            val durationMs = row.timeLengthSeconds?.let { seconds ->
                if (seconds < 0L || seconds > Long.MAX_VALUE / 1_000L) return discoverProviderInvalid()
                seconds * 1_000L
            }
            val singleSinger = row.singerinfo.orEmpty().singleOrNull()
            val artistRef = singleSinger?.let { kugouDiscoverArtistRef(it.id.opaqueId(), it.name) }
            val artist = row.authorName?.trim()?.takeIf(String::isNotEmpty)
                ?: row.singerinfo.orEmpty().mapNotNull { it.name?.trim()?.takeIf(String::isNotEmpty) }
                    .joinToString(separator = "、")
                    .takeIf(String::isNotEmpty)
            mapped += mapKugouDiscoverSong(
                KugouDiscoverSongMappingInput(
                    nativeId = nativeId,
                    albumAudioId = albumAudioId,
                    title = title,
                    artist = artist,
                    album = row.albumName,
                    hash = row.hash,
                    artworkUrl = row.sizableCover,
                    durationMs = durationMs,
                    artistRef = artistRef,
                ),
            ) ?: return discoverProviderInvalid()
        }
        return RemoteDataResult.Success(mapped)
    }
}

internal class KugouDiscoverTodayRepository(
    private val requestFactory: KugouDiscoverTodayRequestFactory,
    private val executeRequest: suspend (Request) -> RemoteDataResult<KugouHttpResponse>,
    private val parser: KugouDiscoverTodayResponseParser = KugouDiscoverTodayResponseParser(),
) : DiscoverTodayRepository {
    override suspend fun loadTodaySongs(): RemoteDataResult<List<Song>> =
        when (val transport = executeRequest(requestFactory.create())) {
            is RemoteDataResult.Failure -> transport
            is RemoteDataResult.Success -> mapDiscoverHttpResponse(transport.value, parser::parse)
        }
}

internal fun defaultKugouDiscoverTodayRepository(): DiscoverTodayRepository {
    val context = KugouAnonymousContext()
    val httpClient = KugouHttpClient()
    return KugouDiscoverTodayRepository(KugouDiscoverTodayRequestFactory(context), httpClient::execute)
}

private fun parseTodayRoot(body: String): JsonObject? = try {
    JsonParser.parseString(body).takeIf(JsonElement::isJsonObject)?.asJsonObject
} catch (_: JsonParseException) {
    null
} catch (_: RuntimeException) {
    null
}
