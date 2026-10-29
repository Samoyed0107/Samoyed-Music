package com.wenking.samoyedmusic.feature.search

import com.wenking.samoyedmusic.core.remote.RemoteDataResult
import com.wenking.samoyedmusic.feature.search.remote.defaultKugouSearchVideoRepository

fun interface SearchVideoRepository {
    suspend fun searchVideos(query: String): RemoteDataResult<SearchVideoResults>

    suspend fun searchVideos(query: String, page: Int): RemoteDataResult<SearchVideoResults> =
        if (page == 1) searchVideos(query) else RemoteDataResult.Failure(
            com.wenking.samoyedmusic.core.remote.RemoteDataError.InvalidResponse,
        )
}

internal fun defaultSearchVideoRepository(): SearchVideoRepository = defaultKugouSearchVideoRepository()
