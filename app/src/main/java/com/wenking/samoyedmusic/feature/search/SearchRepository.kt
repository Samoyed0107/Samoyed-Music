package com.wenking.samoyedmusic.feature.search

import com.wenking.samoyedmusic.core.remote.RemoteDataResult
import com.wenking.samoyedmusic.feature.search.remote.KugouSearchRemoteDataSource

fun interface SearchRepository {
    suspend fun searchSongs(query: String): RemoteDataResult<SearchSongResults>
}

internal fun defaultSearchRepository(): SearchRepository = KugouSearchRemoteDataSource()
