package com.wenking.samoyedmusic.feature.search.remote

import com.google.gson.Gson
import com.google.gson.JsonParseException
import com.google.gson.annotations.SerializedName
import com.wenking.samoyedmusic.core.model.ArtistRef
import com.wenking.samoyedmusic.core.model.RemoteCatalogEntityKind
import com.wenking.samoyedmusic.core.model.RemoteCatalogProvider
import com.wenking.samoyedmusic.core.model.RemoteCatalogRef
import com.wenking.samoyedmusic.core.remote.RemoteDataError
import com.wenking.samoyedmusic.core.remote.RemoteDataResult
import com.wenking.samoyedmusic.data.remote.kugou.KugouAnonymousContext
import com.wenking.samoyedmusic.data.remote.kugou.KugouHttpClient
import com.wenking.samoyedmusic.data.remote.kugou.KugouHttpResponse
import com.wenking.samoyedmusic.data.remote.kugou.KugouSearchAlbumRequestFactory
import com.wenking.samoyedmusic.feature.search.SearchAlbumRepository
import com.wenking.samoyedmusic.feature.search.SearchAlbumResult
import com.wenking.samoyedmusic.feature.search.SearchAlbumResults
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.Request

internal data class KugouSearchAlbumEnvelopeDto(
    val status: Int?,
    @SerializedName("error_code") val errorCode: Int?,
    @SerializedName("error_msg") val errorMessage: String?,
    val data: KugouSearchAlbumDataDto?,
)

internal data class KugouSearchAlbumDataDto(
    val page: Int?,
    val pagesize: Int?,
    val from: Int?,
    val size: Int?,
    val total: Int?,
    val lists: List<KugouSearchAlbumDto>?,
)

internal data class KugouSearchAlbumDto(
    val albumid: String?,
    val albumname: String?,
    val singer: String?,
    val singerid: String?,
    val singers: List<KugouSearchAlbumSingerDto>?,
    val singerids: List<String>?,
    val img: String?,
    @SerializedName("publish_time") val publishTime: String?,
    val songcount: Int?,
)

internal data class KugouSearchAlbumSingerDto(
    val id: String?,
    val name: String?,
)

internal class KugouSearchAlbumResponseParser(
    private val gson: Gson = Gson(),
) {
    fun parse(
        body: String,
        requestedPage: Int = 1,
        requestedPageSize: Int = 30,
    ): RemoteDataResult<SearchAlbumResults> {
        val envelope = try {
            gson.fromJson(body, KugouSearchAlbumEnvelopeDto::class.java)
        } catch (_: JsonParseException) {
            return invalid()
        } catch (_: RuntimeException) {
            return invalid()
        } ?: return invalid()

        val errorCode = envelope.errorCode ?: return invalid()
        if (errorCode != 0) {
            return RemoteDataResult.Failure(
                RemoteDataError.ProviderFailure(
                    code = errorCode,
                    message = envelope.errorMessage?.trim()?.takeIf(String::isNotEmpty),
                ),
            )
        }
        if (envelope.status != 1) return invalid()

        val data = envelope.data ?: return invalid()
        val page = data.page ?: return invalid()
        val pageSize = data.pagesize ?: return invalid()
        val from = data.from ?: return invalid()
        val size = data.size ?: return invalid()
        val total = data.total ?: return invalid()
        val rows = data.lists ?: return invalid()
        if (
            !validSearchPageWindow(
                requestedPage,
                requestedPageSize,
                page,
                pageSize,
                from,
                size,
                total,
                rows.size,
            )
        ) return invalid()

        val albums = ArrayList<SearchAlbumResult>(rows.size)
        val mappedIds = HashSet<String>(rows.size)
        for (row in rows) {
            val album = mapAlbum(row) ?: return invalid()
            if (!mappedIds.add(album.id)) return invalid()
            albums += album
        }
        return RemoteDataResult.Success(SearchAlbumResults(totalCount = total, albums = albums))
    }

    private fun mapAlbum(dto: KugouSearchAlbumDto): SearchAlbumResult? {
        val nativeId = dto.albumid?.trim()?.takeIf(String::isNotEmpty) ?: return null
        val title = dto.albumname?.trim()?.takeIf(String::isNotEmpty) ?: return null
        val songCount = dto.songcount?.also { if (it < 0) return null }
        val validStructuredSingers = dto.singers.orEmpty().mapNotNull { singer ->
            val singerId = singer.id?.trim()?.takeIf(String::isNotEmpty) ?: return@mapNotNull null
            val singerName = singer.name?.trim()?.takeIf(String::isNotEmpty) ?: return@mapNotNull null
            singerId to singerName
        }
        val artistRef = validStructuredSingers.singleOrNull()?.let { (singerId, singerName) ->
            ArtistRef(
                id = RemoteCatalogRef(
                    provider = RemoteCatalogProvider.Kugou,
                    entityKind = RemoteCatalogEntityKind.Artist,
                    nativeId = singerId,
                ).canonicalId(),
                name = singerName,
            )
        }
        val artistDisplay = dto.singer?.trim()?.takeIf(String::isNotEmpty)
            ?: dto.singers.orEmpty().mapNotNull { it.name?.trim()?.takeIf(String::isNotEmpty) }
                .takeIf(List<String>::isNotEmpty)
                ?.joinToString(separator = "、")
        val albumId = RemoteCatalogRef(
            provider = RemoteCatalogProvider.Kugou,
            entityKind = RemoteCatalogEntityKind.Album,
            nativeId = nativeId,
        ).canonicalId()
        return SearchAlbumResult(
            id = albumId,
            title = title,
            artist = artistDisplay,
            artistRef = artistRef,
            artworkUrl = normalizeKugouSearchAlbumArtwork(dto.img),
            releaseLabel = dto.publishTime?.trim()?.takeIf(String::isNotEmpty),
            songCount = songCount,
        )
    }
}

internal class KugouSearchAlbumRemoteDataSource(
    private val requestFactory: KugouSearchAlbumRequestFactory,
    private val executeRequest: suspend (Request) -> RemoteDataResult<KugouHttpResponse>,
    private val parser: KugouSearchAlbumResponseParser = KugouSearchAlbumResponseParser(),
) : SearchAlbumRepository {
    override suspend fun searchAlbums(query: String): RemoteDataResult<SearchAlbumResults> = searchAlbums(query, 1)

    override suspend fun searchAlbums(query: String, page: Int): RemoteDataResult<SearchAlbumResults> {
        val request = requestFactory.create(query = query, page = page)
        return when (val transport = executeRequest(request)) {
            is RemoteDataResult.Failure -> transport
            is RemoteDataResult.Success -> mapHttpResponse(transport.value, page)
        }
    }

    private fun mapHttpResponse(response: KugouHttpResponse, page: Int): RemoteDataResult<SearchAlbumResults> =
        when (response.statusCode) {
            in 200..299 -> parser.parse(response.body, page)
            401 -> RemoteDataResult.Failure(RemoteDataError.AuthRequired)
            403 -> RemoteDataResult.Failure(RemoteDataError.AccessDenied)
            404 -> RemoteDataResult.Failure(RemoteDataError.NotFound)
            429 -> RemoteDataResult.Failure(RemoteDataError.RateLimited)
            else -> RemoteDataResult.Failure(RemoteDataError.Unknown("HTTP ${response.statusCode}"))
        }
}

internal fun defaultKugouSearchAlbumRepository(): SearchAlbumRepository {
    val context = KugouAnonymousContext()
    val httpClient = KugouHttpClient()
    return KugouSearchAlbumRemoteDataSource(
        requestFactory = KugouSearchAlbumRequestFactory(context),
        executeRequest = httpClient::execute,
    )
}

internal fun normalizeKugouSearchAlbumArtwork(raw: String?): String? {
    val source = raw?.trim()?.takeIf(String::isNotEmpty) ?: return null
    val sized = source.replace("{size}", "400")
    val url = sized.toHttpUrlOrNull() ?: return null
    return when {
        url.isHttps -> url.toString()
        url.host.equals("imge.kugou.com", ignoreCase = true) ->
            url.newBuilder().scheme("https").build().toString()
        else -> null
    }
}

private fun <T> invalid(): RemoteDataResult<T> = RemoteDataResult.Failure(RemoteDataError.InvalidResponse)
