package com.wenking.samoyedmusic.feature.search

import com.wenking.samoyedmusic.core.remote.RemoteDataResult
import com.wenking.samoyedmusic.feature.search.remote.defaultKugouSearchVideoRepository

fun interface SearchVideoRepository {
    suspend fun searchVideos(query: String): RemoteDataResult<SearchVideoResults>
}

internal fun defaultSearchVideoRepository(): SearchVideoRepository = defaultKugouSearchVideoRepository()
