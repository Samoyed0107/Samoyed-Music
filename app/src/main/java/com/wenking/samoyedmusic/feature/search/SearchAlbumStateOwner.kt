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

sealed interface SearchAlbumRemoteState {
    val query: String?

    data object Idle : SearchAlbumRemoteState {
        override val query: String? = null
    }

    data class Loading(override val query: String) : SearchAlbumRemoteState
    data class Content(
        override val query: String,
        val results: SearchAlbumResults,
    ) : SearchAlbumRemoteState
    data class Empty(override val query: String) : SearchAlbumRemoteState
    data class Error(
        override val query: String,
        val error: RemoteDataError,
    ) : SearchAlbumRemoteState
}

@Stable
class SearchAlbumStateOwner(
    private val repository: SearchAlbumRepository = defaultSearchAlbumRepository(),
    private val requestScope: CoroutineScope? = null,
) : ViewModel() {
    private val generation = AtomicLong(0L)
    private var acceptedQuery: String? = null

    var state: SearchAlbumRemoteState by mutableStateOf(SearchAlbumRemoteState.Idle)
        private set

    fun acceptSubmittedQuery(query: String?) {
        val normalized = query?.trim()?.takeIf(String::isNotEmpty)
        if (acceptedQuery == normalized) return
        generation.incrementAndGet()
        acceptedQuery = normalized
        state = SearchAlbumRemoteState.Idle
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
            current !is SearchAlbumRemoteState.Error ||
            current.query != normalized
        ) return
        startRequest(normalized)
    }

    private fun startRequest(normalized: String) {
        val requestGeneration = generation.incrementAndGet()
        state = SearchAlbumRemoteState.Loading(normalized)
        (requestScope ?: viewModelScope).launch {
            val result = repository.searchAlbums(normalized)
            if (generation.get() != requestGeneration || acceptedQuery != normalized) return@launch
            state = when (result) {
                is RemoteDataResult.Failure -> SearchAlbumRemoteState.Error(normalized, result.error)
                is RemoteDataResult.Success -> if (result.value.albums.isEmpty()) {
                    SearchAlbumRemoteState.Empty(normalized)
                } else {
                    SearchAlbumRemoteState.Content(normalized, result.value)
                }
            }
        }
    }
}
