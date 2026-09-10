package com.wenking.samoyedmusic.feature.search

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
    initialSelectedResultCategory: SearchResultCategory = SearchResultCategory.Songs,
    initialRecentSearches: List<RecentSearch> = emptyList(),
) {
    var query by mutableStateOf(initialQuery)
        private set

    var recentSearches by mutableStateOf(initialRecentSearches.toList())
        private set

    var submittedQuery by mutableStateOf(initialSubmittedQuery)
        private set

    var selectedResultCategory by mutableStateOf(
        if (
            searchContentStateFor(initialQuery, initialSubmittedQuery) ==
            SearchContentState.Results
        ) {
            initialSelectedResultCategory
        } else {
            SearchResultCategory.Songs
        },
    )
        private set

    val contentState: SearchContentState
        get() = searchContentStateFor(query, submittedQuery)

    val suggestions: List<SearchSuggestion>
        get() = FakeSearchData.suggestionsFor(query)

    fun updateQuery(value: String) {
        if (value != query) {
            submittedQuery = null
            selectedResultCategory = SearchResultCategory.Songs
        }
        query = value
    }

    fun clearQuery() {
        query = ""
        submittedQuery = null
        selectedResultCategory = SearchResultCategory.Songs
    }

    fun clearRecentSearches() {
        recentSearches = emptyList()
    }

    fun submitQuery(value: String = query): Boolean {
        val normalizedQuery = value.trim()
        if (normalizedQuery.isEmpty()) return false

        query = normalizedQuery
        submittedQuery = normalizedQuery
        selectedResultCategory = SearchResultCategory.Songs
        recentSearches = listOf(recentSearch(normalizedQuery)) +
            recentSearches.filterNot { recentSearch -> recentSearch.text == normalizedQuery }
        return true
    }

    fun selectResultCategory(
        category: SearchResultCategory,
        enabledCategories: Set<SearchResultCategory>,
    ): Boolean {
        if (contentState != SearchContentState.Results || category !in enabledCategories) {
            return false
        }

        selectedResultCategory = category
        return true
    }

    companion object {
        val Saver: Saver<SearchUiState, ArrayList<String>> = Saver(
            save = { state ->
                arrayListOf(
                    state.query,
                    state.submittedQuery.orEmpty(),
                    state.selectedResultCategory.name,
                ).apply {
                    addAll(state.recentSearches.map(RecentSearch::text))
                }
            },
            restore = { saved ->
                SearchUiState(
                    initialQuery = saved.firstOrNull().orEmpty(),
                    initialSubmittedQuery = saved.getOrNull(1)?.ifBlank { null },
                    initialSelectedResultCategory = saved.getOrNull(2)
                        ?.let { categoryName ->
                            SearchResultCategory.entries.firstOrNull { it.name == categoryName }
                        }
                        ?: SearchResultCategory.Songs,
                    initialRecentSearches = saved.drop(3).map { query -> recentSearch(query) },
                )
            },
        )

        private fun recentSearch(query: String): RecentSearch = RecentSearch(
            id = query,
            text = query,
        )
    }
}

@Composable
fun rememberSearchUiState(): SearchUiState = rememberSaveable(
    saver = SearchUiState.Saver,
) {
    SearchUiState()
}
