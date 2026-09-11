package com.wenking.samoyedmusic.feature.entitydetail

import com.wenking.samoyedmusic.core.model.Song
import com.wenking.samoyedmusic.core.remote.RemoteDataResult
import com.wenking.samoyedmusic.feature.entitydetail.remote.defaultKugouRemoteArtistRepository

sealed interface RemoteArtistInitialLoad {
    data object Empty : RemoteArtistInitialLoad

    data class Content(
        val artist: ArtistDetail,
        val songTotal: Int,
        val songRawLoaded: Int,
        val songRawPageFingerprint: String,
        val albumTotal: Int,
        val albumRawLoaded: Int,
        val albumRawPageFingerprint: String,
    ) : RemoteArtistInitialLoad
}

data class RemoteArtistSongPage(
    val page: Int,
    val totalCount: Int,
    val rawRowCount: Int,
    val rawPageFingerprint: String,
    val songs: List<Song>,
)

data class RemoteArtistAlbumPage(
    val page: Int,
    val totalCount: Int,
    val rawRowCount: Int,
    val rawPageFingerprint: String,
    val albums: List<ArtistAlbumSummary>,
)

interface RemoteArtistRepository {
    suspend fun loadInitialArtist(canonicalArtistId: String): RemoteDataResult<RemoteArtistInitialLoad>
    suspend fun loadSongsPage(canonicalArtistId: String, page: Int): RemoteDataResult<RemoteArtistSongPage>
    suspend fun loadAlbumsPage(canonicalArtistId: String, page: Int): RemoteDataResult<RemoteArtistAlbumPage>
}

internal fun defaultRemoteArtistRepository(): RemoteArtistRepository = defaultKugouRemoteArtistRepository()
