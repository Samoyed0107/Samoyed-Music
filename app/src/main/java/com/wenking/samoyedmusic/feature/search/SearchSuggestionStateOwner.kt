package com.wenking.samoyedmusic.feature.search

import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.wenking.samoyedmusic.core.remote.RemoteDataError
import com.wenking.samoyedmusic.core.remote.RemoteDataResult
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

internal const val SEARCH_SUGGESTION_DEBOUNCE_MS = 275L

sealed interface SearchSuggestionRemoteState {
    val query: String?

    data object Idle : SearchSuggestionRemoteState {
        override val query: String? = null
    }

    data class Debouncing(override val query: String) : SearchSuggestionRemoteState
    data class Loading(override val query: String) : SearchSuggestionRemoteState
    data class Content(
        override val query: String,
        val suggestions: List<SearchSuggestion>,
    ) : SearchSuggestionRemoteState
    data class Empty(override val query: String) : SearchSuggestionRemoteState
    data class Failure(
        override val query: String,
        val error: RemoteDataError,
    ) : SearchSuggestionRemoteState
}

@Stable
class SearchSuggestionStateOwner(
    private val repository: SearchSuggestionRepository = defaultSearchSuggestionRepository(),
    private val requestScope: CoroutineScope? = null,
    private val debounceMillis: Long = SEARCH_SUGGESTION_DEBOUNCE_MS,
) : ViewModel() {
    private val generation = AtomicLong(0L)
    private var requestJob: Job? = null

    var state: SearchSuggestionRemoteState by mutableStateOf(SearchSuggestionRemoteState.Idle)
        private set

    init {
        require(debounceMillis >= 0L) { "Search suggestion debounce must be non-negative." }
    }

    fun updateInput(query: String, submittedQuery: String?) {
        val normalized = query.trim()
        val normalizedSubmitted = submittedQuery?.trim()?.takeIf(String::isNotEmpty)
        if (normalized.isEmpty() || normalizedSubmitted == normalized) {
            clearRemoteState()
            return
        }
        if (state.query == normalized) return

        startDebounce(normalized)
    }

    private fun startDebounce(normalized: String) {
        requestJob?.cancel()
        val requestGeneration = generation.incrementAndGet()
        state = SearchSuggestionRemoteState.Debouncing(normalized)
        requestJob = (requestScope ?: viewModelScope).launch {
            try {
                delay(debounceMillis)
                if (generation.get() != requestGeneration) return@launch
                state = SearchSuggestionRemoteState.Loading(normalized)

                val result = repository.searchSuggestions(normalized)
                if (generation.get() != requestGeneration) return@launch
                state = when (result) {
                    is RemoteDataResult.Failure -> SearchSuggestionRemoteState.Failure(normalized, result.error)
                    is RemoteDataResult.Success -> {
                        if (result.value.isEmpty()) {
                            SearchSuggestionRemoteState.Empty(normalized)
                        } else {
                            SearchSuggestionRemoteState.Content(normalized, result.value)
                        }
                    }
                }
            } finally {
                if (generation.get() == requestGeneration) requestJob = null
            }
        }
    }

    private fun clearRemoteState() {
        if (requestJob == null && state === SearchSuggestionRemoteState.Idle) return
        generation.incrementAndGet()
        requestJob?.cancel()
        requestJob = null
        state = SearchSuggestionRemoteState.Idle
    }
}
