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
    Results,
}

fun searchContentStateFor(
    query: String,
    submittedQuery: String? = null,
): SearchContentState = when {
    query.isBlank() -> SearchContentState.Initial
    submittedQuery != null && query == submittedQuery -> SearchContentState.Results
    else -> SearchContentState.Suggestions
}

@Stable
class SearchUiState(
    initialQuery: String = "",
    initialSubmittedQuery: String? = null,
    initialRecentSearches: List<RecentSearch> = FakeSearchData.recentSearches,
) {
    var query by mutableStateOf(initialQuery)
        private set

    var recentSearches by mutableStateOf(initialRecentSearches.toList())
        private set

    var submittedQuery by mutableStateOf(initialSubmittedQuery)
        private set

    val contentState: SearchContentState
        get() = searchContentStateFor(query, submittedQuery)

    val suggestions: List<SearchSuggestion>
        get() = FakeSearchData.suggestionsFor(query)

    val songResults: SearchSongResults
        get() = FakeSearchResultsData.resolve(submittedQuery.orEmpty())

    fun updateQuery(value: String) {
        if (value != query) submittedQuery = null
        query = value
    }

    fun clearQuery() {
        query = ""
        submittedQuery = null
    }

    fun clearRecentSearches() {
        recentSearches = emptyList()
    }

    fun selectSearchText(value: String) {
        query = value
        submittedQuery = null
    }

    fun submitQuery(value: String = query): Boolean {
        val normalizedQuery = value.trim()
        if (normalizedQuery.isEmpty()) return false

        query = normalizedQuery
        submittedQuery = normalizedQuery
        return true
    }

    companion object {
        val Saver: Saver<SearchUiState, ArrayList<String>> = Saver(
            save = { state ->
                arrayListOf(state.query, state.submittedQuery.orEmpty()).apply {
                    addAll(state.recentSearches.map(RecentSearch::id))
                }
            },
            restore = { saved ->
                SearchUiState(
                    initialQuery = saved.firstOrNull().orEmpty(),
                    initialSubmittedQuery = saved.getOrNull(1)?.ifBlank { null },
                    initialRecentSearches = saved.drop(2).mapNotNull(FakeSearchData::recentSearch),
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
