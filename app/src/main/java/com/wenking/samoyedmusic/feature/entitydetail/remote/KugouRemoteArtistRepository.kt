package com.wenking.samoyedmusic.feature.entitydetail.remote

import com.wenking.samoyedmusic.core.model.RemoteCatalogEntityKind
import com.wenking.samoyedmusic.core.model.RemoteCatalogProvider
import com.wenking.samoyedmusic.core.model.RemoteCatalogRef
import com.wenking.samoyedmusic.core.remote.RemoteDataError
import com.wenking.samoyedmusic.core.remote.RemoteDataResult
import com.wenking.samoyedmusic.data.remote.kugou.KUGOU_ARTIST_ALBUMS_PAGE_SIZE
import com.wenking.samoyedmusic.data.remote.kugou.KUGOU_ARTIST_SONGS_PAGE_SIZE
import com.wenking.samoyedmusic.data.remote.kugou.KugouAnonymousContext
import com.wenking.samoyedmusic.data.remote.kugou.KugouArtistAlbumsRequestFactory
import com.wenking.samoyedmusic.data.remote.kugou.KugouArtistDetailRequestFactory
import com.wenking.samoyedmusic.data.remote.kugou.KugouArtistSongsRequestFactory
import com.wenking.samoyedmusic.data.remote.kugou.KugouHttpClient
import com.wenking.samoyedmusic.data.remote.kugou.KugouHttpResponse
import com.wenking.samoyedmusic.feature.entitydetail.ArtistDetail
import com.wenking.samoyedmusic.feature.entitydetail.RemoteArtistAlbumPage
import com.wenking.samoyedmusic.feature.entitydetail.RemoteArtistInitialLoad
import com.wenking.samoyedmusic.feature.entitydetail.RemoteArtistRepository
import com.wenking.samoyedmusic.feature.entitydetail.RemoteArtistSongPage

internal fun interface KugouArtistDetailDataSource {
    suspend fun fetch(nativeArtistId: String): RemoteDataResult<KugouArtistDetailEvidence?>
}

internal fun interface KugouArtistSongsDataSource {
    suspend fun fetch(nativeArtistId: String, page: Int, pageSize: Int): RemoteDataResult<KugouArtistSongPageEvidence>
}

internal fun interface KugouArtistAlbumsDataSource {
    suspend fun fetch(nativeArtistId: String, page: Int, pageSize: Int): RemoteDataResult<KugouArtistAlbumPageEvidence>
}

internal class KugouArtistDetailRemoteDataSource(
    private val httpClient: KugouHttpClient,
    private val requestFactory: KugouArtistDetailRequestFactory,
    private val parser: KugouArtistDetailResponseParser = KugouArtistDetailResponseParser(),
) : KugouArtistDetailDataSource {
    override suspend fun fetch(nativeArtistId: String): RemoteDataResult<KugouArtistDetailEvidence?> =
        when (val transport = httpClient.execute(requestFactory.create(nativeArtistId))) {
            is RemoteDataResult.Failure -> transport
            is RemoteDataResult.Success -> mapHttp(transport.value) { parser.parse(it, nativeArtistId) }
        }
}

internal class KugouArtistSongsRemoteDataSource(
    private val httpClient: KugouHttpClient,
    private val requestFactory: KugouArtistSongsRequestFactory,
    private val parser: KugouArtistSongsResponseParser = KugouArtistSongsResponseParser(),
) : KugouArtistSongsDataSource {
    override suspend fun fetch(
        nativeArtistId: String,
        page: Int,
        pageSize: Int,
    ): RemoteDataResult<KugouArtistSongPageEvidence> = when (
        val transport = httpClient.execute(requestFactory.create(nativeArtistId, page, pageSize))
    ) {
        is RemoteDataResult.Failure -> transport
        is RemoteDataResult.Success -> mapHttp(transport.value) { parser.parse(it, pageSize) }
    }
}

internal class KugouArtistAlbumsRemoteDataSource(
    private val httpClient: KugouHttpClient,
    private val requestFactory: KugouArtistAlbumsRequestFactory,
    private val parser: KugouArtistAlbumsResponseParser = KugouArtistAlbumsResponseParser(),
) : KugouArtistAlbumsDataSource {
    override suspend fun fetch(
        nativeArtistId: String,
        page: Int,
        pageSize: Int,
    ): RemoteDataResult<KugouArtistAlbumPageEvidence> = when (
        val transport = httpClient.execute(requestFactory.create(nativeArtistId, page, pageSize))
    ) {
        is RemoteDataResult.Failure -> transport
        is RemoteDataResult.Success -> mapHttp(transport.value) { parser.parse(it, pageSize) }
    }
}

internal class KugouRemoteArtistRepository(
    private val detailDataSource: KugouArtistDetailDataSource,
    private val songsDataSource: KugouArtistSongsDataSource,
    private val albumsDataSource: KugouArtistAlbumsDataSource,
) : RemoteArtistRepository {
    override suspend fun loadInitialArtist(canonicalArtistId: String): RemoteDataResult<RemoteArtistInitialLoad> {
        val nativeArtistId = nativeArtistId(canonicalArtistId) ?: return invalid()
        val detail = when (val result = detailDataSource.fetch(nativeArtistId)) {
            is RemoteDataResult.Failure -> return result
            is RemoteDataResult.Success -> result.value ?: return RemoteDataResult.Success(RemoteArtistInitialLoad.Empty)
        }
        if (detail.nativeId != nativeArtistId) return invalid()
        val songs = when (val result = songsDataSource.fetch(nativeArtistId, 1, KUGOU_ARTIST_SONGS_PAGE_SIZE)) {
            is RemoteDataResult.Failure -> return result
            is RemoteDataResult.Success -> result.value
        }
        if (songs.totalCount > 0 && songs.rawRowCount == 0) return invalid()
        val albums = when (val result = albumsDataSource.fetch(nativeArtistId, 1, KUGOU_ARTIST_ALBUMS_PAGE_SIZE)) {
            is RemoteDataResult.Failure -> return result
            is RemoteDataResult.Success -> result.value
        }
        if (albums.totalCount > 0 && albums.rawRowCount == 0) return invalid()
        val artist = ArtistDetail(
            id = canonicalArtistId,
            name = detail.name,
            followerLabel = null,
            descriptor = null,
            songs = songs.songs.map(KugouArtistSongEvidence::song),
            albums = albums.albums,
            videos = emptyList(),
            introduction = detail.introduction,
            artworkIdentity = canonicalArtistId,
            artworkUrl = detail.artworkUrl,
            followerCount = detail.followerCount,
            sourceSongCount = detail.songCount,
            sourceAlbumCount = detail.albumCount,
            sourceMvCount = detail.mvCount,
            videosDeferred = true,
            introductionDisclosure = null,
        )
        return RemoteDataResult.Success(
            RemoteArtistInitialLoad.Content(
                artist = artist,
                songTotal = songs.totalCount,
                songRawLoaded = songs.rawRowCount,
                songRawPageFingerprint = songs.rawPageFingerprint,
                albumTotal = albums.totalCount,
                albumRawLoaded = albums.rawRowCount,
                albumRawPageFingerprint = albums.rawPageFingerprint,
            ),
        )
    }

    override suspend fun loadSongsPage(
        canonicalArtistId: String,
        page: Int,
    ): RemoteDataResult<RemoteArtistSongPage> {
        val nativeArtistId = nativeArtistId(canonicalArtistId) ?: return invalid()
        if (page < 1) return invalid()
        return when (val result = songsDataSource.fetch(nativeArtistId, page, KUGOU_ARTIST_SONGS_PAGE_SIZE)) {
            is RemoteDataResult.Failure -> result
            is RemoteDataResult.Success -> RemoteDataResult.Success(
                RemoteArtistSongPage(
                    page = page,
                    totalCount = result.value.totalCount,
                    rawRowCount = result.value.rawRowCount,
                    rawPageFingerprint = result.value.rawPageFingerprint,
                    songs = result.value.songs.map(KugouArtistSongEvidence::song),
                ),
            )
        }
    }

    override suspend fun loadAlbumsPage(
        canonicalArtistId: String,
        page: Int,
    ): RemoteDataResult<RemoteArtistAlbumPage> {
        val nativeArtistId = nativeArtistId(canonicalArtistId) ?: return invalid()
        if (page < 1) return invalid()
        return when (val result = albumsDataSource.fetch(nativeArtistId, page, KUGOU_ARTIST_ALBUMS_PAGE_SIZE)) {
            is RemoteDataResult.Failure -> result
            is RemoteDataResult.Success -> RemoteDataResult.Success(
                RemoteArtistAlbumPage(
                    page = page,
                    totalCount = result.value.totalCount,
                    rawRowCount = result.value.rawRowCount,
                    rawPageFingerprint = result.value.rawPageFingerprint,
                    albums = result.value.albums,
                ),
            )
        }
    }

    private fun nativeArtistId(canonicalArtistId: String): String? =
        RemoteCatalogRef.parseCanonicalId(canonicalArtistId)
            ?.takeIf { it.provider == RemoteCatalogProvider.Kugou && it.entityKind == RemoteCatalogEntityKind.Artist }
            ?.nativeId
}

internal fun defaultKugouRemoteArtistRepository(): RemoteArtistRepository {
    val context = KugouAnonymousContext()
    val httpClient = KugouHttpClient()
    return KugouRemoteArtistRepository(
        detailDataSource = KugouArtistDetailRemoteDataSource(httpClient, KugouArtistDetailRequestFactory(context)),
        songsDataSource = KugouArtistSongsRemoteDataSource(httpClient, KugouArtistSongsRequestFactory(context)),
        albumsDataSource = KugouArtistAlbumsRemoteDataSource(httpClient, KugouArtistAlbumsRequestFactory(context)),
    )
}

private inline fun <T> mapHttp(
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

private fun <T> invalid(): RemoteDataResult<T> = RemoteDataResult.Failure(RemoteDataError.InvalidResponse)
