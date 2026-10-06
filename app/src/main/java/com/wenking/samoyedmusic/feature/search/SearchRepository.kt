package com.wenking.samoyedmusic.feature.search

import com.wenking.samoyedmusic.core.remote.KugouBackend
import com.wenking.samoyedmusic.core.remote.RemoteDataResult

fun interface SearchRepository {
    suspend fun searchSongs(query: String): RemoteDataResult<SearchSongResults>
}

internal fun defaultSearchRepository(
    registry: KugouRepositoryRegistry = KugouRepositoryRegistry(),
): SearchRepository = composeSearchRepository(
    requestedBackend = KugouBackend.STANDARD,
    registry = registry,
).repository
