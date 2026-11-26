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
        val appendError: RemoteDataError? = null,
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
    private var activeRequestIntent: RequestIntent? = null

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
                (current.appendError == null && !current.detail.songListUnavailable &&
                    current.detail.providerPagesComplete))) return
        if (current.canonicalPlaylistId != canonicalPlaylistId) return
        if (canonicalPlaylistId.startsWith("lite-public-search-specialid:") &&
            selectedLiteSnapshot?.matches(canonicalPlaylistId) != true) return
        val resume = (current as? RemotePlaylistState.Content)?.detail?.takeIf {
            !it.providerPagesComplete && it.providerRawRowsLoaded > 0
        }
        startRequest(canonicalPlaylistId, selectedLiteSnapshot, resume)
    }

    private fun startRequest(
        canonicalPlaylistId: String,
        snapshot: LitePlaylistSearchSnapshot?,
        resume: PlaylistDetail? = null,
    ) {
        if (activeRequestIntent?.canonicalPlaylistId == canonicalPlaylistId) return
        val requestIntent = RequestIntent(
            canonicalPlaylistId = canonicalPlaylistId,
            snapshot = snapshot,
            resumeRawRowsLoaded = resume?.providerRawRowsLoaded,
            resumeReportedTotal = resume?.providerReportedSongCount,
            resumeTrackIds = resume?.tracks?.map { it.id }.orEmpty(),
        )
        if (activeRequestIntent == requestIntent) return
        val requestGeneration = generation.incrementAndGet()
        activeRequestIntent = requestIntent
        state = if (resume == null) {
            RemotePlaylistState.Loading(canonicalPlaylistId)
        } else {
            RemotePlaylistState.Content(canonicalPlaylistId, resume, appendError = null)
        }
        (requestScope ?: viewModelScope).launch {
            val onPartial: (PlaylistDetail) -> Unit = { detail ->
                if (generation.get() == requestGeneration) {
                    state = RemotePlaylistState.Content(canonicalPlaylistId, detail, appendError = null)
                }
            }
            val result = try {
                if (resume != null) {
                    repository.resumePlaylistIncrementally(
                        canonicalPlaylistId,
                        resume,
                        snapshot,
                        onPartial,
                    )
                } else if (snapshot == null) {
                    repository.loadPlaylistIncrementally(canonicalPlaylistId, onPartial)
                } else {
                    repository.loadSelectedPlaylistIncrementally(canonicalPlaylistId, snapshot, onPartial)
                }
            } catch (cancelled: kotlinx.coroutines.CancellationException) {
                throw cancelled
            } catch (_: RuntimeException) {
                RemoteDataResult.Failure(RemoteDataError.InvalidResponse)
            }
            if (generation.get() != requestGeneration) return@launch
            activeRequestIntent = null
            state = when (result) {
                is RemoteDataResult.Failure -> {
                    val current = state
                    if (current is RemotePlaylistState.Content &&
                        current.canonicalPlaylistId == canonicalPlaylistId &&
                        !current.detail.providerPagesComplete
                    ) current.copy(appendError = result.error)
                    else RemotePlaylistState.Error(canonicalPlaylistId, result.error)
                }
                is RemoteDataResult.Success -> {
                    val detail = result.value
                    val providerAuthoritativelyEmpty =
                        detail.sourceTrackCount == 0 &&
                            detail.providerRawRowsLoaded == 0 &&
                            detail.providerPagesComplete &&
                            !detail.songListUnavailable &&
                            (detail.providerReportedSongCount == null ||
                                detail.providerReportedSongCount == 0) &&
                            detail.searchReportedSongCount == null &&
                            selectedLiteSnapshot == null
                    if (providerAuthoritativelyEmpty) {
                        RemotePlaylistState.Empty(canonicalPlaylistId)
                    } else {
                        RemotePlaylistState.Content(canonicalPlaylistId, detail, appendError = null)
                    }
                }
            }
        }
    }

    private data class RequestIntent(
        val canonicalPlaylistId: String,
        val snapshot: LitePlaylistSearchSnapshot?,
        val resumeRawRowsLoaded: Int?,
        val resumeReportedTotal: Int?,
        val resumeTrackIds: List<String>,
    )
}
