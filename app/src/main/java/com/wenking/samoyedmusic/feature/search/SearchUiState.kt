package com.wenking.samoyedmusic.feature.search

import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import com.wenking.samoyedmusic.core.remote.KugouBackend
import com.wenking.samoyedmusic.core.remote.KugouBackendPreferenceState

internal data class SearchSubmittedOperation(
    val query: String,
    val requestedBackend: KugouBackend,
    val preferenceRevision: Long,
) {
    init {
        require(query.isNotBlank())
        require(preferenceRevision >= 0L)
    }
}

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
internal class SearchUiState(
    initialQuery: String = "",
    initialSubmittedQuery: String? = null,
    initialSelectedResultCategory: SearchResultCategory = SearchResultCategory.Songs,
    initialSubmittedOperation: SearchSubmittedOperation? = initialSubmittedQuery
        ?.takeIf(String::isNotBlank)
        ?.let { SearchSubmittedOperation(it, KugouBackend.STANDARD, 0L) },
) {
    var query by mutableStateOf(initialQuery)
        private set

    var submittedOperation by mutableStateOf(initialSubmittedOperation)
        private set

    val submittedQuery: String?
        get() = submittedOperation?.query

    var selectedResultCategory by mutableStateOf(
        if (
            searchContentStateFor(initialQuery, initialSubmittedOperation?.query) ==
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

    fun updateQuery(value: String) {
        if (value != query) {
            submittedOperation = null
            selectedResultCategory = SearchResultCategory.Songs
        }
        query = value
    }

    fun clearQuery() {
        query = ""
        submittedOperation = null
        selectedResultCategory = SearchResultCategory.Songs
    }

    fun submitQuery(
        value: String = query,
        preference: KugouBackendPreferenceState = KugouBackendPreferenceState(),
    ): Boolean {
        val normalizedQuery = value.trim()
        if (normalizedQuery.isEmpty()) return false

        query = normalizedQuery
        submittedOperation = SearchSubmittedOperation(
            query = normalizedQuery,
            requestedBackend = preference.backend,
            preferenceRevision = preference.preferenceRevision,
        )
        selectedResultCategory = SearchResultCategory.Songs
        return true
    }

    fun rebindSubmittedQuery(preference: KugouBackendPreferenceState): Boolean {
        val current = submittedOperation ?: return false
        if (
            current.requestedBackend == preference.backend &&
            current.preferenceRevision == preference.preferenceRevision
        ) {
            return false
        }
        submittedOperation = current.copy(
            requestedBackend = preference.backend,
            preferenceRevision = preference.preferenceRevision,
        )
        selectedResultCategory = SearchResultCategory.Songs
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
                    "v2",
                    state.query,
                    state.submittedQuery.orEmpty(),
                    state.selectedResultCategory.name,
                    state.submittedOperation?.requestedBackend?.name.orEmpty(),
                    state.submittedOperation?.preferenceRevision?.toString().orEmpty(),
                )
            },
            restore = { saved ->
                if (saved.firstOrNull() == "v2") {
                    val submitted = saved.getOrNull(2)?.ifBlank { null }
                    val backend = saved.getOrNull(4)
                        ?.let { name -> KugouBackend.entries.firstOrNull { it.name == name } }
                    val revision = saved.getOrNull(5)?.toLongOrNull()?.takeIf { it >= 0L }
                    val operation = if (submitted != null && backend != null && revision != null) {
                        SearchSubmittedOperation(submitted, backend, revision)
                    } else {
                        null
                    }
                    SearchUiState(
                        initialQuery = saved.getOrNull(1).orEmpty(),
                        initialSelectedResultCategory = saved.getOrNull(3)
                            ?.let { categoryName ->
                                SearchResultCategory.entries.firstOrNull { it.name == categoryName }
                            }
                            ?: SearchResultCategory.Songs,
                        initialSubmittedOperation = operation,
                    )
                } else {
                    // Historical production Search was Standard-only. This is the sole
                    // compatibility bridge from the old three-string saveable payload.
                    SearchUiState(
                        initialQuery = saved.firstOrNull().orEmpty(),
                        initialSubmittedQuery = saved.getOrNull(1)?.ifBlank { null },
                        initialSelectedResultCategory = saved.getOrNull(2)
                            ?.let { categoryName ->
                                SearchResultCategory.entries.firstOrNull { it.name == categoryName }
                            }
                            ?: SearchResultCategory.Songs,
                    )
                }
            },
        )
    }
}

@Composable
internal fun rememberSearchUiState(): SearchUiState = rememberSaveable(
    saver = SearchUiState.Saver,
) {
    SearchUiState()
}
