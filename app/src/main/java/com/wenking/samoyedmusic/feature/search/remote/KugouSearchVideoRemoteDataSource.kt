package com.wenking.samoyedmusic.feature.search.remote

import com.google.gson.Gson
import com.google.gson.JsonParseException
import com.google.gson.annotations.SerializedName
import com.wenking.samoyedmusic.core.model.ArtistRef
import com.wenking.samoyedmusic.core.model.RemoteCatalogEntityKind
import com.wenking.samoyedmusic.core.model.RemoteCatalogProvider
import com.wenking.samoyedmusic.core.model.RemoteCatalogRef
import com.wenking.samoyedmusic.core.model.Video
import com.wenking.samoyedmusic.core.remote.RemoteDataError
import com.wenking.samoyedmusic.core.remote.RemoteDataResult
import com.wenking.samoyedmusic.data.remote.kugou.KugouAnonymousContext
import com.wenking.samoyedmusic.data.remote.kugou.KugouHttpClient
import com.wenking.samoyedmusic.data.remote.kugou.KugouHttpResponse
import com.wenking.samoyedmusic.data.remote.kugou.KugouSearchVideoRequestFactory
import com.wenking.samoyedmusic.feature.search.SearchVideoRepository
import com.wenking.samoyedmusic.feature.search.SearchVideoResult
import com.wenking.samoyedmusic.feature.search.SearchVideoResults
import okhttp3.Request

internal data class KugouSearchVideoEnvelopeDto(
    val status: Int?,
    @SerializedName("error_code") val errorCode: Int?,
    @SerializedName("error_msg") val errorMessage: String?,
    val data: KugouSearchVideoDataDto?,
)

internal data class KugouSearchVideoDataDto(
    val page: Int?,
    val pagesize: Int?,
    val from: Int?,
    val size: Int?,
    val total: Int?,
    val lists: List<KugouSearchVideoDto>?,
)

internal data class KugouSearchVideoDto(
    @SerializedName("MvID") val mvId: String?,
    @SerializedName("MvName") val mvName: String?,
    @SerializedName("SingerName") val singerName: String?,
    @SerializedName("Singers") val singers: List<KugouSearchVideoSingerDto>?,
    @SerializedName("Duration") val durationSeconds: Long?,
    @SerializedName("Pic") val pic: String?,
    @SerializedName("MvHash") val mvHash: String?,
    @SerializedName("MixSongID") val mixSongId: String?,
)

internal data class KugouSearchVideoSingerDto(
    val name: String?,
    val id: String?,
)

internal class KugouSearchVideoResponseParser(private val gson: Gson = Gson()) {
    fun parse(
        body: String,
        requestedPage: Int = 1,
        requestedPageSize: Int = 30,
    ): RemoteDataResult<SearchVideoResults> {
        val envelope = try {
            gson.fromJson(body, KugouSearchVideoEnvelopeDto::class.java)
        } catch (_: JsonParseException) {
            return invalid()
        } catch (_: RuntimeException) {
            return invalid()
        } ?: return invalid()
        val errorCode = envelope.errorCode ?: return invalid()
        if (errorCode != 0) {
            return RemoteDataResult.Failure(
                RemoteDataError.ProviderFailure(errorCode, envelope.errorMessage?.trim()?.takeIf(String::isNotEmpty)),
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
        if (!validSearchPageWindow(requestedPage, requestedPageSize, page, pageSize, from, size, total, rows.size)) return invalid()

        val videos = ArrayList<SearchVideoResult>(rows.size)
        val ids = HashSet<String>(rows.size)
        for (row in rows) {
            val video = mapVideo(row) ?: return invalid()
            if (!ids.add(video.video.id)) return invalid()
            videos += video
        }
        return RemoteDataResult.Success(SearchVideoResults(totalCount = maxOf(total, videos.size), videos = videos))
    }

    private fun mapVideo(dto: KugouSearchVideoDto): SearchVideoResult? {
        val nativeId = dto.mvId?.trim()?.takeIf(String::isNotEmpty) ?: return null
        val title = dto.mvName?.trim()?.takeIf(String::isNotEmpty) ?: return null
        val videoRef = RemoteCatalogRef(RemoteCatalogProvider.Kugou, RemoteCatalogEntityKind.Video, nativeId)
        val structuredArtists = dto.singers.orEmpty().mapNotNull { singer ->
            val id = singer.id?.trim()?.takeIf(String::isNotEmpty) ?: return@mapNotNull null
            val name = singer.name?.trim()?.takeIf(String::isNotEmpty) ?: return@mapNotNull null
            ArtistRef(RemoteCatalogRef(RemoteCatalogProvider.Kugou, RemoteCatalogEntityKind.Artist, id).canonicalId(), name)
        }.distinctBy(ArtistRef::id)
        val artistNames = structuredArtists.map(ArtistRef::name).ifEmpty {
            dto.singerName?.trim()?.takeIf(String::isNotEmpty)?.let(::listOf).orEmpty()
        }
        val durationMs = dto.durationSeconds?.takeIf { it >= 0L }?.let { seconds ->
            runCatching { Math.multiplyExact(seconds, 1_000L) }.getOrNull()
        }
        val relatedSongRef = dto.mixSongId?.trim()?.takeIf(String::isNotEmpty)?.let {
            RemoteCatalogRef(RemoteCatalogProvider.Kugou, RemoteCatalogEntityKind.Song, it)
        }
        return SearchVideoResult(
            video = Video(videoRef, title, durationMs, structuredArtists, artistNames),
            relatedSongRef = relatedSongRef,
            artworkToken = dto.pic?.trim()?.takeIf(String::isNotEmpty),
            relationArtworkUrl = normalizeKugouArtwork(dto.pic),
            searchMvHash = dto.mvHash?.trim()?.takeIf(String::isNotEmpty),
        )
    }
}

internal class KugouSearchVideoRemoteDataSource(
    private val requestFactory: KugouSearchVideoRequestFactory,
    private val executeRequest: suspend (Request) -> RemoteDataResult<KugouHttpResponse>,
    private val parser: KugouSearchVideoResponseParser = KugouSearchVideoResponseParser(),
) : SearchVideoRepository {
    override suspend fun searchVideos(query: String): RemoteDataResult<SearchVideoResults> = searchVideos(query, 1)

    override suspend fun searchVideos(query: String, page: Int): RemoteDataResult<SearchVideoResults> {
        val request = requestFactory.create(query = query, page = page)
        return when (val transport = executeRequest(request)) {
            is RemoteDataResult.Failure -> transport
            is RemoteDataResult.Success -> when (transport.value.statusCode) {
                in 200..299 -> parser.parse(transport.value.body, page)
                401 -> RemoteDataResult.Failure(RemoteDataError.AuthRequired)
                403 -> RemoteDataResult.Failure(RemoteDataError.AccessDenied)
                404 -> RemoteDataResult.Failure(RemoteDataError.NotFound)
                429 -> RemoteDataResult.Failure(RemoteDataError.RateLimited)
                else -> RemoteDataResult.Failure(RemoteDataError.Unknown("HTTP ${transport.value.statusCode}"))
            }
        }
    }
}

internal fun defaultKugouSearchVideoRepository(): SearchVideoRepository {
    val context = KugouAnonymousContext()
    val httpClient = KugouHttpClient()
    return KugouSearchVideoRemoteDataSource(KugouSearchVideoRequestFactory(context), httpClient::execute)
}

private fun <T> invalid(): RemoteDataResult<T> = RemoteDataResult.Failure(RemoteDataError.InvalidResponse)
