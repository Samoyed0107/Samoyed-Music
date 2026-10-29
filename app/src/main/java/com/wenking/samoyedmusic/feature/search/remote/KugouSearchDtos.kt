package com.wenking.samoyedmusic.feature.search.remote

import com.google.gson.Gson
import com.google.gson.JsonElement
import com.google.gson.JsonParseException
import com.google.gson.annotations.SerializedName
import com.wenking.samoyedmusic.core.model.ArtistRef
import com.wenking.samoyedmusic.core.model.AudioQuality
import com.wenking.samoyedmusic.core.model.PlaybackAccess
import com.wenking.samoyedmusic.core.model.RemoteCatalogEntityKind
import com.wenking.samoyedmusic.core.model.RemoteCatalogProvider
import com.wenking.samoyedmusic.core.model.RemoteCatalogRef
import com.wenking.samoyedmusic.core.model.Song
import com.wenking.samoyedmusic.core.remote.RemoteDataError
import com.wenking.samoyedmusic.core.remote.RemoteDataResult
import com.wenking.samoyedmusic.feature.search.SearchSongResult
import com.wenking.samoyedmusic.feature.search.SearchSongResults
import com.wenking.samoyedmusic.diagnostics.LiteHashIdentityCorrelationDiagnostics

internal data class KugouSearchEnvelopeDto(
    val status: Int?,
    @SerializedName("error_code") val errorCode: Int?,
    @SerializedName("error_msg") val errorMessage: String?,
    val data: KugouSearchDataDto?,
)

internal data class KugouSearchDataDto(
    val page: Int?,
    val pagesize: Int?,
    val from: Int?,
    val size: Int?,
    val total: Int?,
    val lists: List<KugouSearchSongDto>?,
)

internal data class KugouSearchSongDto(
    @SerializedName("MixSongID") val mixSongId: String?,
    @SerializedName("SongID") val songId: String?,
    @SerializedName("FileHash") val fileHash: String?,
    @SerializedName("OriSongName") val originalSongName: String?,
    @SerializedName("FileName") val fileName: String?,
    @SerializedName("SingerName") val singerName: String?,
    @SerializedName("Singers") val singers: List<KugouSingerDto>?,
    @SerializedName("AlbumID") val albumId: String?,
    @SerializedName("AlbumName") val albumName: String?,
    @SerializedName("AlbumImage") val albumImage: String?,
    @SerializedName("Image") val image: String?,
    @SerializedName("Duration") val durationSeconds: Long?,
    @SerializedName("Bitrate") val bitrate: Int?,
    @SerializedName("HQ") val hq: JsonElement?,
    @SerializedName("SQ") val sq: JsonElement?,
    @SerializedName("Res") val res: JsonElement?,
    @SerializedName("trans_param") val transParam: KugouTransParamDto?,
)

internal data class KugouSingerDto(
    val id: String?,
    val name: String?,
)

internal data class KugouTransParamDto(
    @SerializedName("union_cover") val unionCover: String?,
)

internal class KugouSearchResponseParser(
    private val gson: Gson = Gson(),
) {
    fun parse(
        body: String,
        requestedPage: Int = 1,
        requestedPageSize: Int = com.wenking.samoyedmusic.data.remote.kugou.KUGOU_SEARCH_PAGE_SIZE,
    ): RemoteDataResult<SearchSongResults> {
        val envelope = try {
            gson.fromJson(body, KugouSearchEnvelopeDto::class.java)
        } catch (_: JsonParseException) {
            return RemoteDataResult.Failure(RemoteDataError.InvalidResponse)
        } catch (_: RuntimeException) {
            return RemoteDataResult.Failure(RemoteDataError.InvalidResponse)
        } ?: return RemoteDataResult.Failure(RemoteDataError.InvalidResponse)

        val errorCode = envelope.errorCode
            ?: return RemoteDataResult.Failure(RemoteDataError.InvalidResponse)
        if (errorCode != 0) {
            return RemoteDataResult.Failure(
                RemoteDataError.ProviderFailure(
                    code = errorCode,
                    message = envelope.errorMessage?.takeIf(String::isNotBlank),
                ),
            )
        }
        if (envelope.status != 1) {
            return RemoteDataResult.Failure(RemoteDataError.InvalidResponse)
        }

        val data = envelope.data ?: return RemoteDataResult.Failure(RemoteDataError.InvalidResponse)
        val page = data.page ?: return RemoteDataResult.Failure(RemoteDataError.InvalidResponse)
        val pageSize = data.pagesize ?: return RemoteDataResult.Failure(RemoteDataError.InvalidResponse)
        val from = data.from ?: return RemoteDataResult.Failure(RemoteDataError.InvalidResponse)
        val size = data.size ?: return RemoteDataResult.Failure(RemoteDataError.InvalidResponse)
        val total = data.total ?: return RemoteDataResult.Failure(RemoteDataError.InvalidResponse)
        val songs = data.lists ?: return RemoteDataResult.Failure(RemoteDataError.InvalidResponse)
        if (!validSearchPageWindow(
                requestedPage,
                requestedPageSize,
                page,
                pageSize,
                from,
                size,
                total,
                songs.size,
            )
        ) {
            return RemoteDataResult.Failure(RemoteDataError.InvalidResponse)
        }

        val mappedSongs = ArrayList<SearchSongResult>(songs.size)
        for (songDto in songs) {
            val mapped = mapSong(songDto)
                ?: return RemoteDataResult.Failure(RemoteDataError.InvalidResponse)
            mappedSongs += mapped
        }
        if (mappedSongs.distinctBy(SearchSongResult::id).size != mappedSongs.size) {
            return RemoteDataResult.Failure(RemoteDataError.InvalidResponse)
        }
        return RemoteDataResult.Success(
            SearchSongResults(
                totalCount = total,
                songs = mappedSongs,
            ),
        )
    }

    private fun mapSong(dto: KugouSearchSongDto): SearchSongResult? {
        val mixSongId = dto.mixSongId
            ?.trim()
            ?.toLongOrNull()
            ?.takeIf { it > 0L }
            ?.toString()
            ?: return null
        val title = dto.originalSongName?.takeIf(String::isNotBlank) ?: return null
        val artist = dto.singerName?.takeIf(String::isNotBlank) ?: return null
        val durationMs = dto.durationSeconds?.let { seconds ->
            if (seconds < 0 || seconds > Long.MAX_VALUE / 1_000L) return null
            seconds * 1_000L
        }
        val songRef = RemoteCatalogRef(
            provider = RemoteCatalogProvider.Kugou,
            entityKind = RemoteCatalogEntityKind.Song,
            nativeId = mixSongId,
        )
        val artworkUrl = normalizeKugouArtwork(
            dto.albumImage?.takeIf(String::isNotBlank)
                ?: dto.image?.takeIf(String::isNotBlank)
                ?: dto.transParam?.unionCover?.takeIf(String::isNotBlank),
        )
        val (quality, qualityLabel) = qualityProjection(dto)
        val artistRef = dto.singers
            ?.singleOrNull()
            ?.let { singer ->
                val nativeId = singer.id?.takeIf(String::isNotBlank) ?: return@let null
                val name = singer.name?.takeIf(String::isNotBlank) ?: return@let null
                ArtistRef(
                    id = RemoteCatalogRef(
                        provider = RemoteCatalogProvider.Kugou,
                        entityKind = RemoteCatalogEntityKind.Artist,
                        nativeId = nativeId,
                    ).canonicalId(),
                    name = name,
                )
            }
        val song = Song(
            id = songRef.canonicalId(),
            hash = dto.fileHash?.takeIf(String::isNotBlank),
            title = title,
            artist = artist,
            album = dto.albumName?.takeIf(String::isNotBlank),
            artworkUrl = artworkUrl,
            durationMs = durationMs,
            quality = quality,
            playbackAccess = PlaybackAccess.Unresolved,
            artistRef = artistRef,
            providerAlbumId = dto.albumId?.trim()?.takeIf { it.matches(Regex("[1-9][0-9]*")) },
        )
        LiteHashIdentityCorrelationDiagnostics.registerSearch(mixSongId, song.hash)
        return SearchSongResult(
            id = song.id,
            song = song,
            albumTitle = song.album,
            qualityLabel = qualityLabel,
            artworkIdentity = artworkUrl ?: song.id,
        )
    }
}

internal fun normalizeKugouArtwork(raw: String?): String? {
    val source = raw?.trim()?.takeIf(String::isNotEmpty) ?: return null
    val sized = source.replace("{size}", "400")
    return if (sized.startsWith("http://imge.kugou.com/", ignoreCase = true)) {
        "https://${sized.substringAfter("://")}"
    } else {
        sized
    }
}

private fun qualityProjection(dto: KugouSearchSongDto): Pair<AudioQuality, String?> = when {
    dto.res.isPresentObject() -> AudioQuality.HiRes to "Hi-Res"
    dto.sq.isPresentObject() -> AudioQuality.SuperQuality to "SQ"
    dto.hq.isPresentObject() -> AudioQuality.HighQuality to "HQ"
    else -> AudioQuality.Standard to null
}

private fun JsonElement?.isPresentObject(): Boolean = this != null && !isJsonNull
