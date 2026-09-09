package com.wenking.samoyedmusic.feature.search

import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.wenking.samoyedmusic.core.remote.RemoteDataError
import com.wenking.samoyedmusic.core.remote.RemoteDataResult
import java.util.concurrent.atomic.AtomicLong

sealed interface SearchSongRemoteState {
    data object Loading : SearchSongRemoteState
    data class Content(val results: SearchSongResults) : SearchSongRemoteState
    data object Empty : SearchSongRemoteState
    data class Error(val error: RemoteDataError) : SearchSongRemoteState
}

@Stable
class SearchSongStateOwner(
    private val repository: SearchRepository,
) {
    private val generation = AtomicLong(0L)

    var state: SearchSongRemoteState by mutableStateOf(SearchSongRemoteState.Empty)
        private set

    fun reset() {
        generation.incrementAndGet()
        state = SearchSongRemoteState.Empty
    }

    suspend fun search(query: String) {
        val normalized = query.trim()
        if (normalized.isEmpty()) {
            reset()
            return
        }

        val requestGeneration = generation.incrementAndGet()
        state = SearchSongRemoteState.Loading
        val result = repository.searchSongs(normalized)
        if (generation.get() != requestGeneration) return

        state = when (result) {
            is RemoteDataResult.Failure -> SearchSongRemoteState.Error(result.error)
            is RemoteDataResult.Success -> {
                if (result.value.songs.isEmpty()) {
                    SearchSongRemoteState.Empty
                } else {
                    SearchSongRemoteState.Content(result.value)
                }
            }
        }
    }
}
