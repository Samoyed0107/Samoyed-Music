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
import kotlinx.coroutines.launch

sealed interface SearchSongRemoteState {
    val query: String?

    data object Idle : SearchSongRemoteState {
        override val query: String? = null
    }

    data class Loading(override val query: String) : SearchSongRemoteState
    data class Content(
        override val query: String,
        val results: SearchSongResults,
    ) : SearchSongRemoteState
    data class Empty(override val query: String) : SearchSongRemoteState
    data class Error(
        override val query: String,
        val error: RemoteDataError,
    ) : SearchSongRemoteState
}

@Stable
class SearchSongStateOwner(
    private val repository: SearchRepository = defaultSearchRepository(),
    private val requestScope: CoroutineScope? = null,
) : ViewModel() {
    private val generation = AtomicLong(0L)

    var state: SearchSongRemoteState by mutableStateOf(SearchSongRemoteState.Idle)
        private set

    fun ensureSubmittedQuery(query: String) {
        val normalized = query.trim()
        if (normalized.isEmpty() || state.query == normalized) return

        startRequest(normalized)
    }

    fun retrySubmittedQuery(query: String) {
        val normalized = query.trim()
        val current = state
        if (normalized.isEmpty() || current !is SearchSongRemoteState.Error || current.query != normalized) return

        startRequest(normalized)
    }

    private fun startRequest(normalized: String) {
        val requestGeneration = generation.incrementAndGet()
        state = SearchSongRemoteState.Loading(normalized)
        (requestScope ?: viewModelScope).launch {
            val result = repository.searchSongs(normalized)
            if (generation.get() != requestGeneration) return@launch

            state = when (result) {
                is RemoteDataResult.Failure -> SearchSongRemoteState.Error(normalized, result.error)
                is RemoteDataResult.Success -> {
                    if (result.value.songs.isEmpty()) {
                        SearchSongRemoteState.Empty(normalized)
                    } else {
                        SearchSongRemoteState.Content(normalized, result.value)
                    }
                }
            }
        }
    }
}
