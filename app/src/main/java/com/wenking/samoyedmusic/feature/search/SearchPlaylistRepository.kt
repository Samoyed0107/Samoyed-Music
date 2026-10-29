package com.wenking.samoyedmusic.feature.search

import com.wenking.samoyedmusic.core.remote.RemoteDataResult
import com.wenking.samoyedmusic.feature.search.remote.defaultKugouSearchPlaylistRepository

fun interface SearchPlaylistRepository {
    suspend fun searchPlaylists(query: String): RemoteDataResult<SearchPlaylistResults>

    suspend fun searchPlaylists(query: String, page: Int): RemoteDataResult<SearchPlaylistResults> =
        if (page == 1) searchPlaylists(query) else RemoteDataResult.Failure(
            com.wenking.samoyedmusic.core.remote.RemoteDataError.InvalidResponse,
        )
}

internal fun defaultSearchPlaylistRepository(): SearchPlaylistRepository = defaultKugouSearchPlaylistRepository()
