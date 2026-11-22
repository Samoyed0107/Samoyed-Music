package com.wenking.samoyedmusic.feature.entitydetail.remote

import com.wenking.samoyedmusic.core.model.RemoteCatalogEntityKind
import com.wenking.samoyedmusic.core.model.RemoteCatalogProvider
import com.wenking.samoyedmusic.core.model.RemoteCatalogRef
import com.wenking.samoyedmusic.core.remote.RemoteDataError
import com.wenking.samoyedmusic.core.remote.RemoteDataResult
import com.wenking.samoyedmusic.data.remote.kugou.KUGOU_ALBUM_SONGS_PAGE_SIZE
import com.wenking.samoyedmusic.data.remote.kugou.KugouAlbumDetailRequestFactory
import com.wenking.samoyedmusic.data.remote.kugou.KugouAlbumSongsRequestFactory
import com.wenking.samoyedmusic.data.remote.kugou.KugouAnonymousContext
import com.wenking.samoyedmusic.data.remote.kugou.KugouHttpClient
import com.wenking.samoyedmusic.data.remote.kugou.KugouHttpResponse
import com.wenking.samoyedmusic.feature.entitydetail.AlbumDetail
import com.wenking.samoyedmusic.feature.entitydetail.RemoteAlbumLoad
import com.wenking.samoyedmusic.feature.entitydetail.RemoteAlbumRepository

internal fun interface KugouAlbumDetailDataSource {
    suspend fun fetch(nativeAlbumId: String): RemoteDataResult<KugouAlbumDetailEvidence?>
}

internal fun interface KugouAlbumSongsDataSource {
    suspend fun fetch(nativeAlbumId: String, page: Int, pageSize: Int): RemoteDataResult<KugouAlbumSongPageEvidence>
}

internal class KugouAlbumDetailRemoteDataSource(
    private val httpClient: KugouHttpClient,
    private val requestFactory: KugouAlbumDetailRequestFactory,
    private val parser: KugouAlbumDetailResponseParser = KugouAlbumDetailResponseParser(),
) : KugouAlbumDetailDataSource {
    override suspend fun fetch(nativeAlbumId: String): RemoteDataResult<KugouAlbumDetailEvidence?> =
        when (val transport = httpClient.execute(requestFactory.create(nativeAlbumId))) {
            is RemoteDataResult.Failure -> transport
            is RemoteDataResult.Success -> mapAlbumHttp(transport.value) { parser.parse(it, nativeAlbumId) }
        }
}

internal class KugouAlbumSongsRemoteDataSource(
    private val httpClient: KugouHttpClient,
    private val requestFactory: KugouAlbumSongsRequestFactory,
    private val parser: KugouAlbumSongsResponseParser = KugouAlbumSongsResponseParser(),
) : KugouAlbumSongsDataSource {
    override suspend fun fetch(
        nativeAlbumId: String,
        page: Int,
        pageSize: Int,
    ): RemoteDataResult<KugouAlbumSongPageEvidence> = when (
        val transport = httpClient.execute(requestFactory.create(nativeAlbumId, page, pageSize))
    ) {
        is RemoteDataResult.Failure -> transport
        is RemoteDataResult.Success -> mapAlbumHttp(transport.value) { parser.parse(it, pageSize) }
    }
}

internal class KugouRemoteAlbumRepository(
    private val detailDataSource: KugouAlbumDetailDataSource,
    private val songsDataSource: KugouAlbumSongsDataSource,
) : RemoteAlbumRepository {
    override suspend fun loadAlbum(canonicalAlbumId: String): RemoteDataResult<RemoteAlbumLoad> {
        val nativeAlbumId = nativeAlbumId(canonicalAlbumId) ?: return invalidAlbum()
        val detail = when (val result = detailDataSource.fetch(nativeAlbumId)) {
            is RemoteDataResult.Failure -> return result
            is RemoteDataResult.Success -> result.value ?: return RemoteDataResult.Success(RemoteAlbumLoad.Empty)
        }
        if (detail.nativeId != nativeAlbumId) return invalidAlbum()

        var page = 1
        var expectedTotal: Int? = null
        var rawLoaded = 0
        val acceptedFingerprints = linkedSetOf<String>()
        val songs = mutableListOf<com.wenking.samoyedmusic.core.model.Song>()
        while (true) {
            val pageEvidence = when (
                val result = songsDataSource.fetch(nativeAlbumId, page, KUGOU_ALBUM_SONGS_PAGE_SIZE)
            ) {
                is RemoteDataResult.Failure -> return result
                is RemoteDataResult.Success -> result.value
            }
            val total = expectedTotal ?: pageEvidence.totalCount.also { expectedTotal = it }
            if (pageEvidence.totalCount != total) return invalidAlbum()
            if (total == 0) {
                if (page != 1 || pageEvidence.rawRowCount != 0 || pageEvidence.songs.isNotEmpty()) return invalidAlbum()
                return RemoteDataResult.Success(RemoteAlbumLoad.Empty)
            }
            if (
                pageEvidence.rawRowCount <= 0 ||
                pageEvidence.rawPageFingerprint.isBlank() ||
                rawLoaded + pageEvidence.rawRowCount > total ||
                pageEvidence.rawPageFingerprint in acceptedFingerprints
            ) {
                return invalidAlbum()
            }
            acceptedFingerprints += pageEvidence.rawPageFingerprint
            songs += pageEvidence.songs.map { evidence ->
                evidence.song.copy(
                    providerAlbumId = nativeAlbumId,
                    artworkUrl = evidence.song.artworkUrl ?: detail.artworkUrl,
                )
            }
            rawLoaded += pageEvidence.rawRowCount
            if (rawLoaded == total) break
            page++
        }

        val album = AlbumDetail(
            id = canonicalAlbumId,
            title = detail.title,
            artist = detail.artistDisplay,
            year = detail.publishDate,
            genre = null,
            songs = songs.toList(),
            artistRef = detail.artistRefs.singleOrNull(),
            artistRefs = detail.artistRefs,
            artworkUrl = detail.artworkUrl,
            introduction = detail.introduction,
            language = detail.language,
            providerSongTotal = expectedTotal,
        )
        return RemoteDataResult.Success(RemoteAlbumLoad.Content(album))
    }

    private fun nativeAlbumId(canonicalAlbumId: String): String? =
        RemoteCatalogRef.parseCanonicalId(canonicalAlbumId)
            ?.takeIf { it.provider == RemoteCatalogProvider.Kugou && it.entityKind == RemoteCatalogEntityKind.Album }
            ?.nativeId
}

internal fun defaultKugouRemoteAlbumRepository(): RemoteAlbumRepository {
    val context = KugouAnonymousContext()
    val httpClient = KugouHttpClient()
    return KugouRemoteAlbumRepository(
        detailDataSource = KugouAlbumDetailRemoteDataSource(httpClient, KugouAlbumDetailRequestFactory(context)),
        songsDataSource = KugouAlbumSongsRemoteDataSource(httpClient, KugouAlbumSongsRequestFactory(context)),
    )
}

private inline fun <T> mapAlbumHttp(
    response: KugouHttpResponse,
    parser: (String) -> RemoteDataResult<T>,
): RemoteDataResult<T> = when (response.statusCode) {
    in 200..299 -> parser(response.body)
    401 -> RemoteDataResult.Failure(RemoteDataError.AuthRequired)
    403 -> RemoteDataResult.Failure(RemoteDataError.AccessDenied)
    404 -> RemoteDataResult.Failure(RemoteDataError.NotFound)
    429 -> RemoteDataResult.Failure(RemoteDataError.RateLimited)
    else -> RemoteDataResult.Failure(RemoteDataError.Unknown("HTTP ${response.statusCode}"))
}

private fun <T> invalidAlbum(): RemoteDataResult<T> = RemoteDataResult.Failure(RemoteDataError.InvalidResponse)
