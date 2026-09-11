package com.wenking.samoyedmusic.feature.playlist

import com.wenking.samoyedmusic.core.remote.RemoteDataResult
import com.wenking.samoyedmusic.feature.playlist.remote.defaultKugouRemotePlaylistRepository

fun interface RemotePlaylistRepository {
    suspend fun loadPlaylist(canonicalPlaylistId: String): RemoteDataResult<PlaylistDetail>
}

internal fun defaultRemotePlaylistRepository(): RemotePlaylistRepository =
    defaultKugouRemotePlaylistRepository()
