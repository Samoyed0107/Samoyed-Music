package com.wenking.samoyedmusic.feature.playlist.remote

import com.wenking.samoyedmusic.core.model.PlaylistOrigin
import com.wenking.samoyedmusic.core.model.PlaylistSummary
import com.wenking.samoyedmusic.core.model.PlaylistWriteOwnership
import com.wenking.samoyedmusic.core.model.RemoteCatalogEntityKind
import com.wenking.samoyedmusic.core.model.RemoteCatalogProvider
import com.wenking.samoyedmusic.core.model.RemoteCatalogRef
import com.wenking.samoyedmusic.core.remote.RemoteDataError
import com.wenking.samoyedmusic.core.remote.RemoteDataResult
import com.wenking.samoyedmusic.data.remote.kugou.KUGOU_PLAYLIST_PAGE_SIZE
import com.wenking.samoyedmusic.data.remote.kugou.KugouAnonymousContext
import com.wenking.samoyedmusic.data.remote.kugou.KugouHttpClient
import com.wenking.samoyedmusic.data.remote.kugou.KugouHttpResponse
import com.wenking.samoyedmusic.data.remote.kugou.KugouPlaylistDetailRequestFactory
import com.wenking.samoyedmusic.data.remote.kugou.KugouPlaylistTracksRequestFactory
import com.wenking.samoyedmusic.feature.playlist.PlaylistDetail
import com.wenking.samoyedmusic.feature.playlist.RemotePlaylistRepository
import com.wenking.samoyedmusic.feature.playlist.playlistTrackDownloadCapabilityFor

internal fun interface KugouPlaylistDetailDataSource {
    suspend fun fetch(nativePlaylistId: String): RemoteDataResult<KugouPlaylistDetailEvidence>
}

internal fun interface KugouPlaylistTracksDataSource {
    suspend fun fetch(
        nativePlaylistId: String,
        beginIndex: Int,
        pageSize: Int,
    ): RemoteDataResult<KugouPlaylistTrackPage>
}

internal class KugouPlaylistDetailRemoteDataSource(
    private val httpClient: KugouHttpClient,
    private val requestFactory: KugouPlaylistDetailRequestFactory,
    private val parser: KugouPlaylistDetailResponseParser = KugouPlaylistDetailResponseParser(),
) : KugouPlaylistDetailDataSource {
    override suspend fun fetch(nativePlaylistId: String): RemoteDataResult<KugouPlaylistDetailEvidence> =
        when (val transport = httpClient.execute(requestFactory.create(nativePlaylistId))) {
            is RemoteDataResult.Failure -> transport
            is RemoteDataResult.Success -> mapHttp(transport.value) { body -> parser.parse(body, nativePlaylistId) }
        }
}

internal class KugouPlaylistTracksRemoteDataSource(
    private val httpClient: KugouHttpClient,
    private val requestFactory: KugouPlaylistTracksRequestFactory,
    private val parser: KugouPlaylistTracksResponseParser = KugouPlaylistTracksResponseParser(),
) : KugouPlaylistTracksDataSource {
    override suspend fun fetch(
        nativePlaylistId: String,
        beginIndex: Int,
        pageSize: Int,
    ): RemoteDataResult<KugouPlaylistTrackPage> = when (
        val transport = httpClient.execute(requestFactory.create(nativePlaylistId, beginIndex, pageSize))
    ) {
        is RemoteDataResult.Failure -> transport
        is RemoteDataResult.Success -> mapHttp(transport.value, parser::parse)
    }
}

internal class KugouRemotePlaylistRepository(
    private val detailDataSource: KugouPlaylistDetailDataSource,
    private val tracksDataSource: KugouPlaylistTracksDataSource,
) : RemotePlaylistRepository {
    override suspend fun loadPlaylist(canonicalPlaylistId: String): RemoteDataResult<PlaylistDetail> =
        loadPlaylistIncrementally(canonicalPlaylistId, onPartial = {})

    override suspend fun loadPlaylistIncrementally(
        canonicalPlaylistId: String,
        onPartial: (PlaylistDetail) -> Unit,
    ): RemoteDataResult<PlaylistDetail> {
        val catalogRef = RemoteCatalogRef.parseCanonicalId(canonicalPlaylistId)
            ?.takeIf { ref ->
                ref.provider == RemoteCatalogProvider.Kugou &&
                    ref.entityKind == RemoteCatalogEntityKind.Playlist
            }
            ?: return invalid()
        val nativePlaylistId = catalogRef.nativeId
        val detail = when (val result = detailDataSource.fetch(nativePlaylistId)) {
            is RemoteDataResult.Failure -> return result
            is RemoteDataResult.Success -> result.value
        }
        if (detail.nativeId != nativePlaylistId) return invalid()

        val playlist = PlaylistSummary(
            id = canonicalPlaylistId,
            title = detail.title,
            songCount = detail.detailCount,
            description = detail.description,
            origin = PlaylistOrigin.RemoteCatalog,
            writeOwnership = PlaylistWriteOwnership.ReadOnly,
        )
        val tracks = mutableListOf<com.wenking.samoyedmusic.core.model.Song>()
        val seenBeginIndexes = hashSetOf<Int>()
        val seenPageFingerprints = hashSetOf<String>()
        var beginIndex = 0
        var expectedTotal: Int? = null
        var rawAccounted = 0

        fun snapshot(sourceTrackCount: Int, complete: Boolean): PlaylistDetail = PlaylistDetail(
            playlist = playlist,
            creator = detail.creatorName,
            description = detail.description,
            tags = detail.tags,
            tracks = tracks.toList(),
            downloadCapabilities = tracks.map(::playlistTrackDownloadCapabilityFor),
            artworkUrl = detail.artworkUrl,
            creatorArtworkUrl = detail.creatorArtworkUrl,
            creatorId = detail.creatorId,
            sourceTrackCount = sourceTrackCount,
            creatorVerified = false,
            tracksComplete = complete,
        )

        while (true) {
            if (!seenBeginIndexes.add(beginIndex)) return invalid()
            val page = when (
                val result = tracksDataSource.fetch(nativePlaylistId, beginIndex, KUGOU_PLAYLIST_PAGE_SIZE)
            ) {
                is RemoteDataResult.Failure -> return result
                is RemoteDataResult.Success -> result.value
            }
            if (page.beginIndex != beginIndex || page.pageSize != KUGOU_PLAYLIST_PAGE_SIZE) return invalid()
            val total = expectedTotal ?: page.totalCount.also { expectedTotal = it }
            if (page.totalCount != total) return invalid()
            if (total == 0) {
                if (detail.detailCount > 0 || page.rawRowCount != 0 || beginIndex != 0) return invalid()
                return RemoteDataResult.Success(snapshot(sourceTrackCount = 0, complete = true))
            }
            if (page.rawRowCount <= 0) return invalid()
            if (!seenPageFingerprints.add(page.rawPageFingerprint)) return invalid()
            val nextAccounted = rawAccounted + page.rawRowCount
            if (nextAccounted <= rawAccounted || nextAccounted > total) return invalid()
            tracks += page.songs
            rawAccounted = nextAccounted

            val complete = rawAccounted == total
            val partial = snapshot(sourceTrackCount = total, complete = complete)
            onPartial(partial)
            if (complete) return RemoteDataResult.Success(partial)

            if (page.rawRowCount < page.pageSize) return invalid()
            val nextBeginIndex = page.beginIndex + page.rawRowCount
            if (nextBeginIndex <= beginIndex) return invalid()
            beginIndex = nextBeginIndex
        }
    }
}

internal fun defaultKugouRemotePlaylistRepository(): RemotePlaylistRepository {
    val context = KugouAnonymousContext()
    val httpClient = KugouHttpClient()
    return KugouRemotePlaylistRepository(
        detailDataSource = KugouPlaylistDetailRemoteDataSource(
            httpClient = httpClient,
            requestFactory = KugouPlaylistDetailRequestFactory(context),
        ),
        tracksDataSource = KugouPlaylistTracksRemoteDataSource(
            httpClient = httpClient,
            requestFactory = KugouPlaylistTracksRequestFactory(context),
        ),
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
