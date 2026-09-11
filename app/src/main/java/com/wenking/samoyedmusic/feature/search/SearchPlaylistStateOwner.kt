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

sealed interface SearchPlaylistRemoteState {
    val query: String?

    data object Idle : SearchPlaylistRemoteState {
        override val query: String? = null
    }

    data class Loading(override val query: String) : SearchPlaylistRemoteState
    data class Content(
        override val query: String,
        val results: SearchPlaylistResults,
    ) : SearchPlaylistRemoteState
    data class Empty(override val query: String) : SearchPlaylistRemoteState
    data class Error(
        override val query: String,
        val error: RemoteDataError,
    ) : SearchPlaylistRemoteState
}

@Stable
class SearchPlaylistStateOwner(
    private val repository: SearchPlaylistRepository = defaultSearchPlaylistRepository(),
    private val requestScope: CoroutineScope? = null,
) : ViewModel() {
    private val generation = AtomicLong(0L)
    private var acceptedQuery: String? = null

    var state: SearchPlaylistRemoteState by mutableStateOf(SearchPlaylistRemoteState.Idle)
        private set

    fun acceptSubmittedQuery(query: String?) {
        val normalized = query?.trim()?.takeIf(String::isNotEmpty)
        if (acceptedQuery == normalized) return
        generation.incrementAndGet()
        acceptedQuery = normalized
        state = SearchPlaylistRemoteState.Idle
    }

    fun ensureSubmittedQuery(query: String) {
        val normalized = query.trim()
        if (normalized.isEmpty()) return
        if (acceptedQuery != normalized) acceptSubmittedQuery(normalized)
        if (state.query == normalized) return
        startRequest(normalized)
    }

    fun retrySubmittedQuery(query: String) {
        val normalized = query.trim()
        val current = state
        if (
            normalized.isEmpty() ||
            acceptedQuery != normalized ||
            current !is SearchPlaylistRemoteState.Error ||
            current.query != normalized
        ) return
        startRequest(normalized)
    }

    private fun startRequest(normalized: String) {
        val requestGeneration = generation.incrementAndGet()
        state = SearchPlaylistRemoteState.Loading(normalized)
        (requestScope ?: viewModelScope).launch {
            val result = repository.searchPlaylists(normalized)
            if (generation.get() != requestGeneration || acceptedQuery != normalized) return@launch
            state = when (result) {
                is RemoteDataResult.Failure -> SearchPlaylistRemoteState.Error(normalized, result.error)
                is RemoteDataResult.Success -> if (result.value.playlists.isEmpty()) {
                    SearchPlaylistRemoteState.Empty(normalized)
                } else {
                    SearchPlaylistRemoteState.Content(normalized, result.value)
                }
            }
        }
    }
}
