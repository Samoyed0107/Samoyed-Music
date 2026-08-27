package com.kugouconcept.pad.feature.search

import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue

enum class SearchContentState {
    Initial,
    Suggestions,
}

fun searchContentStateFor(query: String): SearchContentState = if (query.isBlank()) {
    SearchContentState.Initial
} else {
    SearchContentState.Suggestions
}

@Stable
class SearchUiState(
    initialQuery: String = "",
    initialRecentSearches: List<RecentSearch> = FakeSearchData.recentSearches,
) {
    var query by mutableStateOf(initialQuery)
        private set

    var recentSearches by mutableStateOf(initialRecentSearches.toList())
        private set

    val contentState: SearchContentState
        get() = searchContentStateFor(query)

    val suggestions: List<SearchSuggestion>
        get() = FakeSearchData.suggestionsFor(query)

    fun updateQuery(value: String) {
        query = value
    }

    fun clearQuery() {
        query = ""
    }

    fun clearRecentSearches() {
        recentSearches = emptyList()
    }

    fun selectSearchText(value: String) {
        query = value
    }

    companion object {
        val Saver: Saver<SearchUiState, ArrayList<String>> = Saver(
            save = { state ->
                arrayListOf(state.query).apply {
                    addAll(state.recentSearches.map(RecentSearch::id))
                }
            },
            restore = { saved ->
                SearchUiState(
                    initialQuery = saved.firstOrNull().orEmpty(),
                    initialRecentSearches = saved.drop(1).mapNotNull(FakeSearchData::recentSearch),
                )
            },
        )
    }
}

@Composable
fun rememberSearchUiState(): SearchUiState = rememberSaveable(
    saver = SearchUiState.Saver,
) {
    SearchUiState()
}
