package com.wenking.samoyedmusic.feature.discover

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

sealed interface DiscoverPlaylistRecommendationState {
    data object Idle : DiscoverPlaylistRecommendationState
    data object Loading : DiscoverPlaylistRecommendationState
    data class Content(val items: List<DiscoverPlaylistRecommendation>) : DiscoverPlaylistRecommendationState
    data object Empty : DiscoverPlaylistRecommendationState
    data class Error(val error: RemoteDataError) : DiscoverPlaylistRecommendationState
}

@Stable
class DiscoverPlaylistRecommendationStateOwner(
    private val repository: DiscoverPlaylistRecommendationRepository = defaultDiscoverPlaylistRecommendationRepository(),
    private val requestScope: CoroutineScope? = null,
) : ViewModel() {
    private val generation = AtomicLong(0L)

    var state: DiscoverPlaylistRecommendationState by mutableStateOf(DiscoverPlaylistRecommendationState.Idle)
        private set

    fun ensureLoaded() {
        if (state != DiscoverPlaylistRecommendationState.Idle) return
        startRequest()
    }

    fun retry() {
        if (state !is DiscoverPlaylistRecommendationState.Error) return
        startRequest()
    }

    fun refresh() {
        startRequest()
    }

    private fun startRequest() {
        val requestGeneration = generation.incrementAndGet()
        state = DiscoverPlaylistRecommendationState.Loading
        (requestScope ?: viewModelScope).launch {
            val result = repository.loadRecommendations()
            if (generation.get() != requestGeneration) return@launch
            state = when (result) {
                is RemoteDataResult.Failure -> DiscoverPlaylistRecommendationState.Error(result.error)
                is RemoteDataResult.Success -> if (result.value.isEmpty()) {
                    DiscoverPlaylistRecommendationState.Empty
                } else {
                    DiscoverPlaylistRecommendationState.Content(result.value)
                }
            }
        }
    }
}
