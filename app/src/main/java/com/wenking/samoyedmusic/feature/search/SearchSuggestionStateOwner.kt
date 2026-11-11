package com.wenking.samoyedmusic.feature.search

import android.content.Context
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.wenking.samoyedmusic.core.remote.KugouBackend
import com.wenking.samoyedmusic.core.remote.RemoteDataError
import com.wenking.samoyedmusic.core.remote.RemoteDataResult
import com.wenking.samoyedmusic.feature.search.remote.KugouLiteSearchSuggestionV3RemoteDataSource
import com.wenking.samoyedmusic.feature.search.remote.LITE_SUGGESTIONS_IDENTITY_MISSING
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
    data class IdentityNotReady(override val query: String) : SearchSuggestionRemoteState
    data class Failure(
        override val query: String,
        val error: RemoteDataError,
    ) : SearchSuggestionRemoteState
}

@Stable
class SearchSuggestionStateOwner(
    private val repository: SearchSuggestionRepository = defaultSearchSuggestionRepository(),
    private val liteRepository: SearchSuggestionRepository? = null,
    private val requestScope: CoroutineScope? = null,
    private val debounceMillis: Long = SEARCH_SUGGESTION_DEBOUNCE_MS,
) : ViewModel() {
    private val generation = AtomicLong(0L)
    private var requestJob: Job? = null

    var state: SearchSuggestionRemoteState by mutableStateOf(SearchSuggestionRemoteState.Idle)
        private set
    var activeBackend: KugouBackend? by mutableStateOf(null)
        private set

    init {
        require(debounceMillis >= 0L) { "Search suggestion debounce must be non-negative." }
    }

    fun updateInput(
        query: String,
        submittedQuery: String?,
        backend: KugouBackend = KugouBackend.STANDARD,
    ) {
        val normalized = query.trim()
        val normalizedSubmitted = submittedQuery?.trim()?.takeIf(String::isNotEmpty)
        if (normalized.isEmpty() || normalizedSubmitted == normalized) {
            clearRemoteState()
            return
        }
        if (state.query == normalized && activeBackend == backend) return

        startDebounce(normalized, backend)
    }

    /** Explicit retry after a recoverable read failure or confirmed device initialization. */
    fun retryCurrentQuery() {
        val query = state.query?.takeIf(String::isNotBlank) ?: return
        startDebounce(query, activeBackend ?: return)
    }

    private fun startDebounce(normalized: String, backend: KugouBackend) {
        requestJob?.cancel()
        val requestGeneration = generation.incrementAndGet()
        activeBackend = backend
        state = SearchSuggestionRemoteState.Debouncing(normalized)
        requestJob = (requestScope ?: viewModelScope).launch {
            try {
                delay(debounceMillis)
                if (generation.get() != requestGeneration) return@launch
                state = SearchSuggestionRemoteState.Loading(normalized)

                val selectedRepository = when (backend) {
                    KugouBackend.STANDARD -> repository
                    KugouBackend.LITE -> liteRepository
                }
                val result = selectedRepository?.searchSuggestions(normalized)
                    ?: RemoteDataResult.Failure(
                        RemoteDataError.Unknown("Lite Suggestions repository unavailable"),
                    )
                if (generation.get() != requestGeneration) return@launch
                state = when (result) {
                    is RemoteDataResult.Failure ->
                        if ((result.error as? RemoteDataError.Unknown)?.detail == LITE_SUGGESTIONS_IDENTITY_MISSING) {
                            SearchSuggestionRemoteState.IdentityNotReady(normalized)
                        } else {
                            SearchSuggestionRemoteState.Failure(normalized, result.error)
                        }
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
        activeBackend = null
        state = SearchSuggestionRemoteState.Idle
    }

    companion object {
        fun factory(applicationContext: Context): ViewModelProvider.Factory {
            val appContext = applicationContext.applicationContext
            return object : ViewModelProvider.Factory {
                @Suppress("UNCHECKED_CAST")
                override fun <T : ViewModel> create(modelClass: Class<T>): T {
                    require(modelClass.isAssignableFrom(SearchSuggestionStateOwner::class.java))
                    return SearchSuggestionStateOwner(
                        repository = defaultSearchSuggestionRepository(),
                        liteRepository = KugouLiteSearchSuggestionV3RemoteDataSource(appContext),
                    ) as T
                }
            }
        }
    }
}
