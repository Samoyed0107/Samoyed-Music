package com.wenking.samoyedmusic.feature.search

import com.wenking.samoyedmusic.core.remote.RemoteDataResult
import com.wenking.samoyedmusic.feature.search.remote.KugouSearchSuggestionRemoteDataSource

fun interface SearchSuggestionRepository {
    suspend fun searchSuggestions(query: String): RemoteDataResult<List<SearchSuggestion>>
}

internal fun defaultSearchSuggestionRepository(): SearchSuggestionRepository =
    KugouSearchSuggestionRemoteDataSource()
