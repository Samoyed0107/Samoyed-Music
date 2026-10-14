package com.wenking.samoyedmusic.feature.playlist

import android.content.Context
import com.wenking.samoyedmusic.core.remote.RemoteDataResult
import com.wenking.samoyedmusic.feature.playlist.remote.defaultKugouRemotePlaylistRepository
import com.wenking.samoyedmusic.feature.playlist.remote.defaultKugouLitePlaylistDetailRepository

fun interface RemotePlaylistRepository {
    suspend fun loadPlaylist(canonicalPlaylistId: String): RemoteDataResult<PlaylistDetail>

    suspend fun loadSelectedPlaylist(
        canonicalPlaylistId: String,
        snapshot: LitePlaylistSearchSnapshot?,
    ): RemoteDataResult<PlaylistDetail> = loadPlaylist(canonicalPlaylistId)
}

internal fun defaultRemotePlaylistRepository(context: Context? = null): RemotePlaylistRepository {
    val standard by lazy { defaultKugouRemotePlaylistRepository() }
    val lite by lazy { defaultKugouLitePlaylistDetailRepository(context) }
    return object : RemotePlaylistRepository {
        override suspend fun loadPlaylist(canonicalPlaylistId: String): RemoteDataResult<PlaylistDetail> =
            if (canonicalPlaylistId.startsWith("lite-public-search-specialid:")) lite.loadPlaylist(canonicalPlaylistId)
            else standard.loadPlaylist(canonicalPlaylistId)

        override suspend fun loadSelectedPlaylist(canonicalPlaylistId: String, snapshot: LitePlaylistSearchSnapshot?): RemoteDataResult<PlaylistDetail> =
            if (canonicalPlaylistId.startsWith("lite-public-search-specialid:")) {
                lite.loadSelectedPlaylist(canonicalPlaylistId, snapshot)
            } else {
                standard.loadPlaylist(canonicalPlaylistId)
            }
    }
}
