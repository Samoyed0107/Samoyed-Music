package com.wenking.samoyedmusic.feature.playlist

import android.content.Context
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.wenking.samoyedmusic.core.remote.RemoteDataError
import com.wenking.samoyedmusic.core.remote.RemoteDataResult
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

sealed interface RemotePlaylistState {
    val canonicalPlaylistId: String?

    data object Idle : RemotePlaylistState {
        override val canonicalPlaylistId: String? = null
    }

    data class Loading(override val canonicalPlaylistId: String) : RemotePlaylistState

    data class Content(
        override val canonicalPlaylistId: String,
        val detail: PlaylistDetail,
    ) : RemotePlaylistState

    data class Empty(override val canonicalPlaylistId: String) : RemotePlaylistState

    data class Error(
        override val canonicalPlaylistId: String,
        val error: RemoteDataError,
    ) : RemotePlaylistState
}

@Stable
class RemotePlaylistStateOwner(
    private val repository: RemotePlaylistRepository = defaultRemotePlaylistRepository(),
    private val requestScope: CoroutineScope? = null,
) : ViewModel() {
    companion object {
        fun productionFactory(context: Context): ViewModelProvider.Factory = object : ViewModelProvider.Factory {
            @Suppress("UNCHECKED_CAST")
            override fun <T : ViewModel> create(modelClass: Class<T>): T {
                require(modelClass.isAssignableFrom(RemotePlaylistStateOwner::class.java))
                return RemotePlaylistStateOwner(defaultRemotePlaylistRepository(context.applicationContext)) as T
            }
        }
    }
    private val generation = AtomicLong(0L)

    var state: RemotePlaylistState by mutableStateOf(RemotePlaylistState.Idle)
        private set

    fun ensurePlaylist(canonicalPlaylistId: String) {
        if (state.canonicalPlaylistId == canonicalPlaylistId) return
        startRequest(canonicalPlaylistId)
    }

    fun retry(canonicalPlaylistId: String) {
        val current = state
        if (current !is RemotePlaylistState.Error || current.canonicalPlaylistId != canonicalPlaylistId) return
        startRequest(canonicalPlaylistId)
    }

    private fun startRequest(canonicalPlaylistId: String) {
        val requestGeneration = generation.incrementAndGet()
        state = RemotePlaylistState.Loading(canonicalPlaylistId)
        (requestScope ?: viewModelScope).launch {
            val result = repository.loadPlaylist(canonicalPlaylistId)
            if (generation.get() != requestGeneration) return@launch
            state = when (result) {
                is RemoteDataResult.Failure -> RemotePlaylistState.Error(canonicalPlaylistId, result.error)
                is RemoteDataResult.Success -> {
                    val detail = result.value
                    if (detail.sourceTrackCount == 0) {
                        RemotePlaylistState.Empty(canonicalPlaylistId)
                    } else {
                        RemotePlaylistState.Content(canonicalPlaylistId, detail)
                    }
                }
            }
        }
    }
}
