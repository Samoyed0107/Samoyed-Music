package com.wenking.samoyedmusic.feature.search

import com.wenking.samoyedmusic.core.remote.RemoteDataResult
import com.wenking.samoyedmusic.feature.search.remote.defaultKugouSearchPlaylistRepository

fun interface SearchPlaylistRepository {
    suspend fun searchPlaylists(query: String): RemoteDataResult<SearchPlaylistResults>
}

internal fun defaultSearchPlaylistRepository(): SearchPlaylistRepository = defaultKugouSearchPlaylistRepository()
