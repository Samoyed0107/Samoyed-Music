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

sealed interface SearchVideoRemoteState {
    val query: String?

    data object Idle : SearchVideoRemoteState { override val query: String? = null }
    data class Loading(override val query: String) : SearchVideoRemoteState
    data class Content(override val query: String, val results: SearchVideoResults) : SearchVideoRemoteState
    data class Empty(override val query: String) : SearchVideoRemoteState
    data class Error(override val query: String, val error: RemoteDataError) : SearchVideoRemoteState
}

@Stable
class SearchVideoStateOwner(
    private val repository: SearchVideoRepository = defaultSearchVideoRepository(),
    private val requestScope: CoroutineScope? = null,
) : ViewModel() {
    private val generation = AtomicLong(0L)
    private var acceptedQuery: String? = null

    var state: SearchVideoRemoteState by mutableStateOf(SearchVideoRemoteState.Idle)
        private set

    fun acceptSubmittedQuery(query: String?) {
        val normalized = query?.trim()?.takeIf(String::isNotEmpty)
        if (acceptedQuery == normalized) return
        generation.incrementAndGet()
        acceptedQuery = normalized
        state = SearchVideoRemoteState.Idle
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
        if (normalized.isEmpty() || acceptedQuery != normalized || current !is SearchVideoRemoteState.Error || current.query != normalized) return
        startRequest(normalized)
    }

    private fun startRequest(normalized: String) {
        val requestGeneration = generation.incrementAndGet()
        state = SearchVideoRemoteState.Loading(normalized)
        (requestScope ?: viewModelScope).launch {
            val result = repository.searchVideos(normalized)
            if (generation.get() != requestGeneration || acceptedQuery != normalized) return@launch
            state = when (result) {
                is RemoteDataResult.Failure -> SearchVideoRemoteState.Error(normalized, result.error)
                is RemoteDataResult.Success -> if (result.value.videos.isEmpty()) {
                    SearchVideoRemoteState.Empty(normalized)
                } else {
                    SearchVideoRemoteState.Content(normalized, result.value)
                }
            }
        }
    }
}
