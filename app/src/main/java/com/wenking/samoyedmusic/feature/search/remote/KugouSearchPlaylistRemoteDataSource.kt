package com.wenking.samoyedmusic.feature.search.remote

import com.google.gson.Gson
import com.google.gson.JsonParseException
import com.google.gson.annotations.SerializedName
import com.wenking.samoyedmusic.core.model.PlaylistOrigin
import com.wenking.samoyedmusic.core.model.PlaylistSummary
import com.wenking.samoyedmusic.core.model.PlaylistWriteOwnership
import com.wenking.samoyedmusic.core.model.RemoteCatalogEntityKind
import com.wenking.samoyedmusic.core.model.RemoteCatalogProvider
import com.wenking.samoyedmusic.core.model.RemoteCatalogRef
import com.wenking.samoyedmusic.core.remote.RemoteDataError
import com.wenking.samoyedmusic.core.remote.RemoteDataResult
import com.wenking.samoyedmusic.data.remote.kugou.KugouAnonymousContext
import com.wenking.samoyedmusic.data.remote.kugou.KugouHttpClient
import com.wenking.samoyedmusic.data.remote.kugou.KugouHttpResponse
import com.wenking.samoyedmusic.data.remote.kugou.KugouSearchPlaylistRequestFactory
import com.wenking.samoyedmusic.feature.search.SearchPlaylistRepository
import com.wenking.samoyedmusic.feature.search.SearchPlaylistResult
import com.wenking.samoyedmusic.feature.search.SearchPlaylistResults
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.Request

internal data class KugouSearchPlaylistEnvelopeDto(
    val status: Int?,
    @SerializedName("error_code") val errorCode: Int?,
    @SerializedName("error_msg") val errorMessage: String?,
    val data: KugouSearchPlaylistDataDto?,
)

internal data class KugouSearchPlaylistDataDto(
    val page: Int?,
    val pagesize: Int?,
    val from: Int?,
    val size: Int?,
    val total: Int?,
    val lists: List<KugouSearchPlaylistDto>?,
)

internal data class KugouSearchPlaylistDto(
    val gid: String?,
    val specialname: String?,
    val img: String?,
    val intro: String?,
    @SerializedName("song_count") val songCount: Int?,
    @SerializedName("play_count") val playCount: Long?,
    val nickname: String?,
    val suid: String?,
)

internal class KugouSearchPlaylistResponseParser(
    private val gson: Gson = Gson(),
) {
    fun parse(
        body: String,
        requestedPage: Int = 1,
        requestedPageSize: Int = 30,
    ): RemoteDataResult<SearchPlaylistResults> {
        val envelope = try {
            gson.fromJson(body, KugouSearchPlaylistEnvelopeDto::class.java)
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

        val playlists = ArrayList<SearchPlaylistResult>(rows.size)
        val mappedIds = HashSet<String>(rows.size)
        for (row in rows) {
            val playlist = mapPlaylist(row) ?: return invalid()
            if (!mappedIds.add(playlist.playlist.id)) return invalid()
            playlists += playlist
        }
        return RemoteDataResult.Success(SearchPlaylistResults(totalCount = total, playlists = playlists))
    }

    private fun mapPlaylist(dto: KugouSearchPlaylistDto): SearchPlaylistResult? {
        val nativeId = dto.gid?.trim()?.takeIf(String::isNotEmpty) ?: return null
        val title = dto.specialname?.trim()?.takeIf(String::isNotEmpty) ?: return null
        val songCount = dto.songCount?.also { if (it < 0) return null }
        val playCount = dto.playCount?.also { if (it < 0L) return null }
        val canonicalId = RemoteCatalogRef(
            provider = RemoteCatalogProvider.Kugou,
            entityKind = RemoteCatalogEntityKind.Playlist,
            nativeId = nativeId,
        ).canonicalId()
        return SearchPlaylistResult(
            playlist = PlaylistSummary(
                id = canonicalId,
                title = title,
                songCount = songCount,
                description = dto.intro?.trim()?.takeIf(String::isNotEmpty),
                origin = PlaylistOrigin.RemoteCatalog,
                writeOwnership = PlaylistWriteOwnership.ReadOnly,
            ),
            creator = dto.nickname?.trim()?.takeIf(String::isNotEmpty),
            creatorId = dto.suid?.trim()?.takeIf(String::isNotEmpty),
            playCount = playCount,
            artworkUrl = normalizeKugouSearchPlaylistArtwork(dto.img),
            artworkIdentity = null,
        )
    }
}

internal class KugouSearchPlaylistRemoteDataSource(
    private val requestFactory: KugouSearchPlaylistRequestFactory,
    private val executeRequest: suspend (Request) -> RemoteDataResult<KugouHttpResponse>,
    private val parser: KugouSearchPlaylistResponseParser = KugouSearchPlaylistResponseParser(),
) : SearchPlaylistRepository {
    override suspend fun searchPlaylists(query: String): RemoteDataResult<SearchPlaylistResults> = searchPlaylists(query, 1)

    override suspend fun searchPlaylists(query: String, page: Int): RemoteDataResult<SearchPlaylistResults> {
        val request = requestFactory.create(query = query, page = page)
        return when (val transport = executeRequest(request)) {
            is RemoteDataResult.Failure -> transport
            is RemoteDataResult.Success -> mapHttpResponse(transport.value, page)
        }
    }

    private fun mapHttpResponse(response: KugouHttpResponse, page: Int): RemoteDataResult<SearchPlaylistResults> =
        when (response.statusCode) {
            in 200..299 -> parser.parse(response.body, page)
            401 -> RemoteDataResult.Failure(RemoteDataError.AuthRequired)
            403 -> RemoteDataResult.Failure(RemoteDataError.AccessDenied)
            404 -> RemoteDataResult.Failure(RemoteDataError.NotFound)
            429 -> RemoteDataResult.Failure(RemoteDataError.RateLimited)
            else -> RemoteDataResult.Failure(RemoteDataError.Unknown("HTTP ${response.statusCode}"))
        }
}

internal fun defaultKugouSearchPlaylistRepository(): SearchPlaylistRepository {
    val context = KugouAnonymousContext()
    val httpClient = KugouHttpClient()
    return KugouSearchPlaylistRemoteDataSource(
        requestFactory = KugouSearchPlaylistRequestFactory(context),
        executeRequest = httpClient::execute,
    )
}

internal fun normalizeKugouSearchPlaylistArtwork(raw: String?): String? {
    val source = raw?.trim()?.takeIf(String::isNotEmpty) ?: return null
    val sized = source.replace("{size}", "400")
    val url = sized.toHttpUrlOrNull() ?: return null
    return when {
        url.isHttps -> url.toString()
        url.host.equals("imge.kugou.com", ignoreCase = true) ||
            url.host.equals("c1.kgimg.com", ignoreCase = true) ->
            url.newBuilder().scheme("https").build().toString()
        else -> null
    }
}

private fun <T> invalid(): RemoteDataResult<T> = RemoteDataResult.Failure(RemoteDataError.InvalidResponse)
