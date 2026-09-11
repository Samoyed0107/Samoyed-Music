package com.wenking.samoyedmusic.feature.search

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel

class SearchHistoryStateOwner : ViewModel() {
    var recentSearches by mutableStateOf<List<RecentSearch>>(emptyList())
        private set

    fun recordSubmittedQuery(rawText: String): Boolean {
        val normalizedQuery = rawText.trim()
        if (normalizedQuery.isEmpty()) return false

        recentSearches = listOf(
            RecentSearch(
                id = normalizedQuery,
                text = normalizedQuery,
            ),
        ) + recentSearches.filterNot { recentSearch ->
            recentSearch.text == normalizedQuery
        }
        return true
    }

    fun clear() {
        recentSearches = emptyList()
    }
}
