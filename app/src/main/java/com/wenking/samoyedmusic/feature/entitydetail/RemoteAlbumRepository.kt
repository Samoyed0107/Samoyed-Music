package com.wenking.samoyedmusic.feature.entitydetail

import com.wenking.samoyedmusic.core.remote.RemoteDataResult
import com.wenking.samoyedmusic.feature.entitydetail.remote.defaultKugouRemoteAlbumRepository

sealed interface RemoteAlbumLoad {
    data object Empty : RemoteAlbumLoad
    data class Content(val album: AlbumDetail) : RemoteAlbumLoad
}

interface RemoteAlbumRepository {
    suspend fun loadAlbum(canonicalAlbumId: String): RemoteDataResult<RemoteAlbumLoad>
}

internal fun defaultRemoteAlbumRepository(): RemoteAlbumRepository = defaultKugouRemoteAlbumRepository()
