package com.wenking.samoyedmusic.feature.comments

import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.wenking.samoyedmusic.core.model.Song
import com.wenking.samoyedmusic.core.remote.RemoteDataError
import com.wenking.samoyedmusic.core.remote.RemoteDataResult
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

sealed interface PlayerCommentsState {
    val songId: String?
    data object Unavailable : PlayerCommentsState { override val songId: String? = null }
    data class Loading(override val songId: String, val sort: CommentSortMode) : PlayerCommentsState
    data class Content(override val songId: String, val sort: CommentSortMode, val page: CommentsPage) : PlayerCommentsState
    data class Empty(override val songId: String, val sort: CommentSortMode) : PlayerCommentsState
    data class Error(override val songId: String, val sort: CommentSortMode, val error: RemoteDataError) : PlayerCommentsState
    data class Appending(override val songId: String, val sort: CommentSortMode, val current: CommentsPage) : PlayerCommentsState
    data class AppendError(override val songId: String, val sort: CommentSortMode, val current: CommentsPage, val error: RemoteDataError) : PlayerCommentsState
}

@Stable class PlayerCommentsStateOwner(private val repository: CommentsRepository, private val scope: CoroutineScope, private val pageSize: Int = 20) {
    private val generation = AtomicLong(0L); private var song: Song? = null; private var job: Job? = null; private var nextPage = 2
    var state: PlayerCommentsState by mutableStateOf(PlayerCommentsState.Unavailable); private set
    fun acceptCurrentSong(next: Song?) { if (song?.id == next?.id) return; job?.cancel(); song = next; generation.incrementAndGet(); if (next == null || commentsEligibility(next) is CommentsEligibility.Unavailable) { state = PlayerCommentsState.Unavailable; return }; load(next, CommentSortMode.Hot, 1, false) }
    fun selectSort(sort: CommentSortMode) { song?.takeIf { commentsEligibility(it) is CommentsEligibility.Available }?.let { load(it, sort, 1, false) } }
    fun retry() { val current = state; if (current is PlayerCommentsState.Error) song?.let { load(it, current.sort, 1, false) }; if (current is PlayerCommentsState.AppendError) song?.let { load(it, current.sort, nextPage, true) } }
    fun append() { val current = state as? PlayerCommentsState.Content ?: return; if (current.page.endReached) return; song?.let { load(it, current.sort, nextPage, true) } }
    private fun load(target: Song, sort: CommentSortMode, page: Int, append: Boolean) { job?.cancel(); val token = generation.incrementAndGet(); val prior = when (val current = state) { is PlayerCommentsState.Content -> current.page; is PlayerCommentsState.Appending -> current.current; is PlayerCommentsState.AppendError -> current.current; else -> null }; state = if (append && prior != null) PlayerCommentsState.Appending(target.id, sort, prior) else PlayerCommentsState.Loading(target.id, sort); job = scope.launch { when (val result = repository.load(target, sort, page, pageSize)) { is RemoteDataResult.Failure -> if (current(token, target)) state = if (append && prior != null) PlayerCommentsState.AppendError(target.id, sort, prior, result.error) else PlayerCommentsState.Error(target.id, sort, result.error); is RemoteDataResult.Success -> if (current(token, target)) { nextPage = page + 1; state = if (result.value.comments.isEmpty() && !append) PlayerCommentsState.Empty(target.id, sort) else PlayerCommentsState.Content(target.id, sort, if (append && prior != null) result.value.copy(comments = prior.comments + result.value.comments) else result.value) } } } }
    private fun current(token: Long, target: Song) = generation.get() == token && song?.id == target.id
}
