package com.wenking.samoyedmusic.feature.search

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider

class SearchHistoryStateOwner(
    private val repository: SearchHistoryRepository = InMemorySearchHistoryRepository(),
) : ViewModel() {
    var recentSearches by mutableStateOf(repository.load().map(::recentSearch))
        private set

    fun recordSubmittedQuery(rawText: String): Boolean {
        val normalizedQuery = rawText.trim()
        if (normalizedQuery.isEmpty()) return false

        val updated = listOf(recentSearch(normalizedQuery)) + recentSearches.filterNot { recentSearch ->
            recentSearch.text == normalizedQuery
        }
        if (runCatching { repository.replace(updated.map(RecentSearch::text)) }.isFailure) return false
        recentSearches = updated
        return true
    }

    fun clear() {
        if (runCatching(repository::clear).isFailure) return
        recentSearches = emptyList()
    }

    companion object {
        fun factory(applicationContext: Context): ViewModelProvider.Factory {
            val appContext = applicationContext.applicationContext
            return object : ViewModelProvider.Factory {
                @Suppress("UNCHECKED_CAST")
                override fun <T : ViewModel> create(modelClass: Class<T>): T {
                    require(modelClass.isAssignableFrom(SearchHistoryStateOwner::class.java))
                    return SearchHistoryStateOwner(AtomicFileSearchHistoryRepository(appContext)) as T
                }
            }
        }
    }
}

private fun recentSearch(query: String): RecentSearch = RecentSearch(
    id = query,
    text = query,
)
