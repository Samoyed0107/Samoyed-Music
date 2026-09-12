package com.wenking.samoyedmusic.feature.entitydetail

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

sealed interface RemoteAlbumState {
    val canonicalAlbumId: String?

    data object Idle : RemoteAlbumState {
        override val canonicalAlbumId: String? = null
    }

    data class Loading(override val canonicalAlbumId: String) : RemoteAlbumState

    data class Content(
        override val canonicalAlbumId: String,
        val album: AlbumDetail,
    ) : RemoteAlbumState

    data class Empty(override val canonicalAlbumId: String) : RemoteAlbumState

    data class Error(
        override val canonicalAlbumId: String,
        val error: RemoteDataError,
    ) : RemoteAlbumState
}

@Stable
class RemoteAlbumStateOwner(
    private val repository: RemoteAlbumRepository = defaultRemoteAlbumRepository(),
    private val requestScope: CoroutineScope? = null,
) : ViewModel() {
    private val generation = AtomicLong(0L)

    var state: RemoteAlbumState by mutableStateOf(RemoteAlbumState.Idle)
        private set

    fun ensureAlbum(canonicalAlbumId: String) {
        if (state.canonicalAlbumId == canonicalAlbumId) return
        startRequest(canonicalAlbumId)
    }

    fun retry(canonicalAlbumId: String) {
        val current = state
        if (current !is RemoteAlbumState.Error || current.canonicalAlbumId != canonicalAlbumId) return
        startRequest(canonicalAlbumId)
    }

    private fun startRequest(canonicalAlbumId: String) {
        val requestGeneration = generation.incrementAndGet()
        state = RemoteAlbumState.Loading(canonicalAlbumId)
        scope().launch {
            val result = repository.loadAlbum(canonicalAlbumId)
            if (!isCurrent(requestGeneration, canonicalAlbumId)) return@launch
            state = when (result) {
                is RemoteDataResult.Failure -> RemoteAlbumState.Error(canonicalAlbumId, result.error)
                is RemoteDataResult.Success -> when (val value = result.value) {
                    RemoteAlbumLoad.Empty -> RemoteAlbumState.Empty(canonicalAlbumId)
                    is RemoteAlbumLoad.Content -> RemoteAlbumState.Content(canonicalAlbumId, value.album)
                }
            }
        }
    }

    private fun isCurrent(requestGeneration: Long, canonicalAlbumId: String): Boolean =
        generation.get() == requestGeneration && state.canonicalAlbumId == canonicalAlbumId

    private fun scope(): CoroutineScope = requestScope ?: viewModelScope
}
