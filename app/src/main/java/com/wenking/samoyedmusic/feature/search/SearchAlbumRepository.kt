package com.wenking.samoyedmusic.feature.search

import com.wenking.samoyedmusic.core.remote.RemoteDataResult
import com.wenking.samoyedmusic.feature.search.remote.defaultKugouSearchAlbumRepository

fun interface SearchAlbumRepository {
    suspend fun searchAlbums(query: String): RemoteDataResult<SearchAlbumResults>
}

internal fun defaultSearchAlbumRepository(): SearchAlbumRepository = defaultKugouSearchAlbumRepository()
