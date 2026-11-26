package com.wenking.samoyedmusic.feature.playlist

import android.content.Context
import com.wenking.samoyedmusic.core.remote.RemoteDataResult
import com.wenking.samoyedmusic.feature.playlist.remote.defaultKugouRemotePlaylistRepository
import com.wenking.samoyedmusic.feature.playlist.remote.defaultKugouLitePlaylistDetailRepository

fun interface RemotePlaylistRepository {
    suspend fun loadPlaylist(canonicalPlaylistId: String): RemoteDataResult<PlaylistDetail>

    suspend fun loadPlaylistIncrementally(
        canonicalPlaylistId: String,
        onPartial: (PlaylistDetail) -> Unit,
    ): RemoteDataResult<PlaylistDetail> = loadPlaylist(canonicalPlaylistId)

    suspend fun loadSelectedPlaylist(
        canonicalPlaylistId: String,
        snapshot: LitePlaylistSearchSnapshot?,
    ): RemoteDataResult<PlaylistDetail> = loadPlaylist(canonicalPlaylistId)

    suspend fun loadSelectedPlaylistIncrementally(
        canonicalPlaylistId: String,
        snapshot: LitePlaylistSearchSnapshot?,
        onPartial: (PlaylistDetail) -> Unit,
    ): RemoteDataResult<PlaylistDetail> = loadSelectedPlaylist(canonicalPlaylistId, snapshot)

    suspend fun resumePlaylistIncrementally(
        canonicalPlaylistId: String,
        partial: PlaylistDetail,
        snapshot: LitePlaylistSearchSnapshot?,
        onPartial: (PlaylistDetail) -> Unit,
    ): RemoteDataResult<PlaylistDetail> =
        if (snapshot == null) loadPlaylistIncrementally(canonicalPlaylistId, onPartial)
        else loadSelectedPlaylistIncrementally(canonicalPlaylistId, snapshot, onPartial)
}

internal fun defaultRemotePlaylistRepository(context: Context? = null): RemotePlaylistRepository {
    val standard by lazy { defaultKugouRemotePlaylistRepository() }
    val lite by lazy { defaultKugouLitePlaylistDetailRepository(context) }
    return object : RemotePlaylistRepository {
        override suspend fun loadPlaylist(canonicalPlaylistId: String): RemoteDataResult<PlaylistDetail> =
            if (canonicalPlaylistId.startsWith("lite-public-search-specialid:")) lite.loadPlaylist(canonicalPlaylistId)
            else standard.loadPlaylist(canonicalPlaylistId)

        override suspend fun loadPlaylistIncrementally(
            canonicalPlaylistId: String,
            onPartial: (PlaylistDetail) -> Unit,
        ): RemoteDataResult<PlaylistDetail> =
            if (canonicalPlaylistId.startsWith("lite-public-search-specialid:")) {
                lite.loadPlaylistIncrementally(canonicalPlaylistId, onPartial)
            } else {
                standard.loadPlaylistIncrementally(canonicalPlaylistId, onPartial)
            }

        override suspend fun loadSelectedPlaylist(canonicalPlaylistId: String, snapshot: LitePlaylistSearchSnapshot?): RemoteDataResult<PlaylistDetail> =
            if (canonicalPlaylistId.startsWith("lite-public-search-specialid:")) {
                lite.loadSelectedPlaylist(canonicalPlaylistId, snapshot)
            } else {
                standard.loadPlaylist(canonicalPlaylistId)
            }

        override suspend fun loadSelectedPlaylistIncrementally(
            canonicalPlaylistId: String,
            snapshot: LitePlaylistSearchSnapshot?,
            onPartial: (PlaylistDetail) -> Unit,
        ): RemoteDataResult<PlaylistDetail> =
            if (canonicalPlaylistId.startsWith("lite-public-search-specialid:")) {
                lite.loadSelectedPlaylistIncrementally(canonicalPlaylistId, snapshot, onPartial)
            } else {
                standard.loadPlaylistIncrementally(canonicalPlaylistId, onPartial)
            }

        override suspend fun resumePlaylistIncrementally(
            canonicalPlaylistId: String,
            partial: PlaylistDetail,
            snapshot: LitePlaylistSearchSnapshot?,
            onPartial: (PlaylistDetail) -> Unit,
        ): RemoteDataResult<PlaylistDetail> =
            if (canonicalPlaylistId.startsWith("lite-public-search-specialid:")) {
                lite.resumePlaylistIncrementally(canonicalPlaylistId, partial, snapshot, onPartial)
            } else {
                standard.resumePlaylistIncrementally(canonicalPlaylistId, partial, null, onPartial)
            }
    }
}
