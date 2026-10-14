package com.wenking.samoyedmusic.feature.playlist

import android.content.Context
import com.wenking.samoyedmusic.core.remote.RemoteDataResult
import com.wenking.samoyedmusic.feature.playlist.remote.defaultKugouRemotePlaylistRepository
import com.wenking.samoyedmusic.feature.playlist.remote.defaultKugouLitePlaylistDetailRepository

fun interface RemotePlaylistRepository {
    suspend fun loadPlaylist(canonicalPlaylistId: String): RemoteDataResult<PlaylistDetail>
}

internal fun defaultRemotePlaylistRepository(context: Context? = null): RemotePlaylistRepository {
    val standard by lazy { defaultKugouRemotePlaylistRepository() }
    val lite by lazy { defaultKugouLitePlaylistDetailRepository(context) }
    return RemotePlaylistRepository { id ->
        // Namespace is captured in the accepted Search4 ID, never the mutable UI preference.
        if (id.startsWith("lite-public-search-specialid:")) lite.loadMetadataPlaylist(id)
        else standard.loadPlaylist(id)
    }
}
