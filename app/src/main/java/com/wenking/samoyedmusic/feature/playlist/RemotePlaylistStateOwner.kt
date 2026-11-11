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
    private var selectedLiteSnapshot: LitePlaylistSearchSnapshot? = null

    var state: RemotePlaylistState by mutableStateOf(RemotePlaylistState.Idle)
        private set

    fun ensurePlaylist(canonicalPlaylistId: String) {
        selectedLiteSnapshot = null
        if (state.canonicalPlaylistId == canonicalPlaylistId) return
        startRequest(canonicalPlaylistId, null)
    }

    fun ensureSelectedPlaylist(canonicalPlaylistId: String, snapshot: LitePlaylistSearchSnapshot?) {
        if (snapshot?.matches(canonicalPlaylistId) != true) {
            generation.incrementAndGet()
            selectedLiteSnapshot = null
            state = RemotePlaylistState.Error(canonicalPlaylistId, RemoteDataError.InvalidResponse)
            return
        }
        if (state.canonicalPlaylistId == canonicalPlaylistId && selectedLiteSnapshot == snapshot &&
            state !is RemotePlaylistState.Error) return
        selectedLiteSnapshot = snapshot
        startRequest(canonicalPlaylistId, snapshot)
    }

    fun retry(canonicalPlaylistId: String) {
        val current = state
        if (current !is RemotePlaylistState.Error && (current !is RemotePlaylistState.Content ||
                (!current.detail.songListUnavailable && current.detail.tracksComplete))) return
        if (current.canonicalPlaylistId != canonicalPlaylistId) return
        if (canonicalPlaylistId.startsWith("lite-public-search-specialid:") &&
            selectedLiteSnapshot?.matches(canonicalPlaylistId) != true) return
        startRequest(canonicalPlaylistId, selectedLiteSnapshot)
    }

    private fun startRequest(canonicalPlaylistId: String, snapshot: LitePlaylistSearchSnapshot?) {
        val requestGeneration = generation.incrementAndGet()
        state = RemotePlaylistState.Loading(canonicalPlaylistId)
        (requestScope ?: viewModelScope).launch {
            val onPartial: (PlaylistDetail) -> Unit = { detail ->
                if (generation.get() == requestGeneration) {
                    state = RemotePlaylistState.Content(canonicalPlaylistId, detail)
                }
            }
            val result = if (snapshot == null) {
                repository.loadPlaylistIncrementally(canonicalPlaylistId, onPartial)
            } else {
                repository.loadSelectedPlaylistIncrementally(canonicalPlaylistId, snapshot, onPartial)
            }
            if (generation.get() != requestGeneration) return@launch
            state = when (result) {
                is RemoteDataResult.Failure -> {
                    val current = state
                    if (current is RemotePlaylistState.Content &&
                        current.canonicalPlaylistId == canonicalPlaylistId &&
                        !current.detail.tracksComplete
                    ) current else RemotePlaylistState.Error(canonicalPlaylistId, result.error)
                }
                is RemoteDataResult.Success -> {
                    val detail = result.value
                    if (detail.sourceTrackCount == 0 && !detail.songListUnavailable &&
                        detail.searchReportedSongCount == null && selectedLiteSnapshot == null) {
                        RemotePlaylistState.Empty(canonicalPlaylistId)
                    } else {
                        RemotePlaylistState.Content(canonicalPlaylistId, detail)
                    }
                }
            }
        }
    }
}
