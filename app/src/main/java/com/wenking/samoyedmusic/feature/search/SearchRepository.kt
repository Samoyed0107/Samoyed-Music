package com.wenking.samoyedmusic.feature.search

import com.wenking.samoyedmusic.core.remote.KugouBackend
import com.wenking.samoyedmusic.core.remote.RemoteDataResult

fun interface SearchRepository {
    suspend fun searchSongs(query: String): RemoteDataResult<SearchSongResults>

    suspend fun searchSongs(query: String, page: Int): RemoteDataResult<SearchSongResults> =
        if (page == 1) searchSongs(query) else RemoteDataResult.Failure(
            com.wenking.samoyedmusic.core.remote.RemoteDataError.InvalidResponse,
        )
}

internal fun defaultSearchRepository(
    registry: KugouRepositoryRegistry = KugouRepositoryRegistry(),
): SearchRepository = composeSearchRepository(
    requestedBackend = KugouBackend.STANDARD,
    registry = registry,
).repository
