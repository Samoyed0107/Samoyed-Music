package com.wenking.samoyedmusic.feature.search

import com.wenking.samoyedmusic.core.remote.RemoteDataResult
import com.wenking.samoyedmusic.feature.search.remote.defaultKugouSearchAlbumRepository

fun interface SearchAlbumRepository {
    suspend fun searchAlbums(query: String): RemoteDataResult<SearchAlbumResults>

    suspend fun searchAlbums(query: String, page: Int): RemoteDataResult<SearchAlbumResults> =
        if (page == 1) searchAlbums(query) else RemoteDataResult.Failure(
            com.wenking.samoyedmusic.core.remote.RemoteDataError.InvalidResponse,
        )
}

internal fun defaultSearchAlbumRepository(): SearchAlbumRepository = defaultKugouSearchAlbumRepository()
