package com.wenking.samoyedmusic.feature.entitydetail

import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.wenking.samoyedmusic.data.remote.kugou.LiteAlbumDetail
import com.wenking.samoyedmusic.data.remote.kugou.LiteAlbumId
import com.wenking.samoyedmusic.data.remote.kugou.LiteAlbumSongMember
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

internal sealed interface LiteAlbumState {
    val albumId: LiteAlbumId?

    data object Idle : LiteAlbumState {
        override val albumId: LiteAlbumId? = null
    }

    data class Loading(override val albumId: LiteAlbumId) : LiteAlbumState

    data class Content(
        override val albumId: LiteAlbumId,
        val detail: LiteAlbumDetail,
        val members: List<LiteAlbumSongMember>,
    ) : LiteAlbumState

    data class DetailOnly(
        override val albumId: LiteAlbumId,
        val detail: LiteAlbumDetail,
        val failure: LiteAlbumFailure,
    ) : LiteAlbumState

    data class Unavailable(
        override val albumId: LiteAlbumId,
        val reason: String,
    ) : LiteAlbumState

    data class Error(
        override val albumId: LiteAlbumId,
        val failure: LiteAlbumFailure,
    ) : LiteAlbumState
}

@Stable
internal class LiteAlbumStateOwner(
    private val repository: LiteAlbumRepository = defaultLiteAlbumRepository(),
    private val requestScope: CoroutineScope? = null,
) : ViewModel() {
    private val generation = AtomicLong(0)
    private var requestJob: Job? = null

    var state: LiteAlbumState by mutableStateOf(LiteAlbumState.Idle)
        private set

    fun ensureAlbum(albumId: LiteAlbumId) {
        if (state.albumId == albumId) return
        start(albumId)
    }

    fun retry(albumId: LiteAlbumId) {
        val current = state
        if (current.albumId != albumId ||
            current !is LiteAlbumState.Error && current !is LiteAlbumState.Unavailable
        ) return
        start(albumId)
    }

    private fun start(albumId: LiteAlbumId) {
        requestJob?.cancel()
        val token = generation.incrementAndGet()
        state = LiteAlbumState.Loading(albumId)
        requestJob = scope().launch {
            val result = repository.loadAlbum(albumId)
            if (generation.get() != token || state.albumId != albumId) return@launch
            state = when (result) {
                is LiteAlbumLoad.Content ->
                    LiteAlbumState.Content(albumId, result.detail, result.songPage.members)
                is LiteAlbumLoad.DetailOnly ->
                    LiteAlbumState.DetailOnly(albumId, result.detail, result.songListFailure)
                is LiteAlbumLoad.Unavailable ->
                    LiteAlbumState.Unavailable(albumId, result.reason)
                is LiteAlbumLoad.Error ->
                    LiteAlbumState.Error(albumId, result.failure)
            }
        }
    }

    private fun scope(): CoroutineScope = requestScope ?: viewModelScope

    override fun onCleared() {
        requestJob?.cancel()
        super.onCleared()
    }
}
