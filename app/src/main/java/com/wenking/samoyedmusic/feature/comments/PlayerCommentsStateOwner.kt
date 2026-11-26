package com.wenking.samoyedmusic.feature.comments

import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.wenking.samoyedmusic.core.remote.RemoteDataError
import com.wenking.samoyedmusic.core.remote.RemoteDataResult
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

sealed interface PlayerCommentsState {
    val target: CommentsTarget?

    data object Unavailable : PlayerCommentsState {
        override val target: CommentsTarget? = null
    }

    data class Loading(
        override val target: CommentsTarget,
        val sort: CommentSortMode,
    ) : PlayerCommentsState

    data class Content(
        override val target: CommentsTarget,
        val sort: CommentSortMode,
        val page: CommentsPage,
    ) : PlayerCommentsState

    data class Empty(
        override val target: CommentsTarget,
        val sort: CommentSortMode,
    ) : PlayerCommentsState

    data class Error(
        override val target: CommentsTarget,
        val sort: CommentSortMode,
        val error: RemoteDataError,
    ) : PlayerCommentsState

    data class Appending(
        override val target: CommentsTarget,
        val sort: CommentSortMode,
        val current: CommentsPage,
    ) : PlayerCommentsState

    data class AppendError(
        override val target: CommentsTarget,
        val sort: CommentSortMode,
        val current: CommentsPage,
        val error: RemoteDataError,
    ) : PlayerCommentsState
}

sealed interface PlayerRepliesState {
    data object Closed : PlayerRepliesState

    val thread: CommentThreadKey
        get() = error("Closed reply state has no thread")

    data class Loading(
        override val thread: CommentThreadKey,
        val parent: PlayerComment,
    ) : PlayerRepliesState

    data class Content(
        override val thread: CommentThreadKey,
        val parent: PlayerComment,
        val page: RepliesPage,
    ) : PlayerRepliesState

    data class Empty(
        override val thread: CommentThreadKey,
        val parent: PlayerComment,
    ) : PlayerRepliesState

    data class Error(
        override val thread: CommentThreadKey,
        val parent: PlayerComment,
        val error: RemoteDataError,
    ) : PlayerRepliesState

    data class Appending(
        override val thread: CommentThreadKey,
        val parent: PlayerComment,
        val current: RepliesPage,
    ) : PlayerRepliesState

    data class AppendError(
        override val thread: CommentThreadKey,
        val parent: PlayerComment,
        val current: RepliesPage,
        val error: RemoteDataError,
    ) : PlayerRepliesState
}

@Stable
class PlayerCommentsStateOwner(
    private val repository: CommentsRepository,
    private val scope: CoroutineScope,
    private val pageSize: Int = 20,
    private val nowMillis: () -> Long = { System.currentTimeMillis() },
) {
    private val generation = AtomicLong(0L)
    private val replyGeneration = AtomicLong(0L)
    private var target: CommentsTarget? = null
    private var job: Job? = null
    private var replyJob: Job? = null
    private var nextPage = 2
    private var nextReplyPage = 2
    // Completed results belong to the current song/backend target and sort.
    // A lazy pager must not exchange Hot/Latest data or re-read a completed sort on return.
    private val completedBySort = mutableStateMapOf<CommentSortMode, PlayerCommentsState>()
    private val nextPageBySort = mutableMapOf<CommentSortMode, Int>()
    private val cacheExpiresAtBySort = mutableMapOf<CommentSortMode, Long>()

    var state: PlayerCommentsState by mutableStateOf(PlayerCommentsState.Unavailable)
        private set

    var repliesState: PlayerRepliesState by mutableStateOf(PlayerRepliesState.Closed)
        private set

    fun acceptCurrentTarget(next: CommentsTarget?) {
        if (target == next) return
        job?.cancel()
        replyJob?.cancel()
        target = next
        completedBySort.clear()
        nextPageBySort.clear()
        cacheExpiresAtBySort.clear()
        nextPage = 2
        generation.incrementAndGet()
        replyGeneration.incrementAndGet()
        repliesState = PlayerRepliesState.Closed
        if (next == null) {
            state = PlayerCommentsState.Unavailable
            return
        }
        load(next, CommentSortMode.Hot, page = 1, append = false)
    }

    fun selectSort(sort: CommentSortMode) {
        val currentTarget = target ?: return
        val currentSort = when (val current = state) {
            is PlayerCommentsState.Loading -> current.sort
            is PlayerCommentsState.Content -> current.sort
            is PlayerCommentsState.Empty -> current.sort
            is PlayerCommentsState.Error -> current.sort
            is PlayerCommentsState.Appending -> current.sort
            is PlayerCommentsState.AppendError -> current.sort
            PlayerCommentsState.Unavailable -> null
        }
        if (currentSort == sort && state !is PlayerCommentsState.Error) return
        closeReplies()
        val cached = completedBySort[sort]
        if (cached?.target == currentTarget &&
            (cacheExpiresAtBySort[sort] ?: 0L) > nowMillis()
        ) {
            job?.cancel()
            generation.incrementAndGet()
            state = cached
            nextPage = nextPageBySort[sort] ?: 2
            return
        }
        load(currentTarget, sort, page = 1, append = false)
    }

    fun stateForSort(sort: CommentSortMode): PlayerCommentsState {
        val currentTarget = target ?: return PlayerCommentsState.Unavailable
        val activeSort = when (val active = state) {
            is PlayerCommentsState.Loading -> active.sort
            is PlayerCommentsState.Content -> active.sort
            is PlayerCommentsState.Empty -> active.sort
            is PlayerCommentsState.Error -> active.sort
            is PlayerCommentsState.Appending -> active.sort
            is PlayerCommentsState.AppendError -> active.sort
            PlayerCommentsState.Unavailable -> null
        }
        if (activeSort == sort && state.target == currentTarget) return state
        return completedBySort[sort]?.takeIf {
            it.target == currentTarget && (cacheExpiresAtBySort[sort] ?: 0L) > nowMillis()
        }
            ?: PlayerCommentsState.Loading(currentTarget, sort)
    }

    fun retry() {
        val currentTarget = target ?: return
        when (val current = state) {
            is PlayerCommentsState.Error -> load(currentTarget, current.sort, page = 1, append = false)
            is PlayerCommentsState.AppendError -> load(currentTarget, current.sort, page = nextPage, append = true)
            else -> Unit
        }
    }

    fun append() {
        val currentTarget = target ?: return
        val current = state as? PlayerCommentsState.Content ?: return
        if (current.page.endReached) return
        load(currentTarget, current.sort, page = nextPage, append = true)
    }

    fun openReplies(parent: PlayerComment) {
        val currentTarget = target ?: return
        val content = when (val current = state) {
            is PlayerCommentsState.Content -> current.page
            is PlayerCommentsState.Appending -> current.current
            is PlayerCommentsState.AppendError -> current.current
            else -> return
        }
        if (parent !in content.comments || parent.replyCount <= 0) return
        val resource = parent.key.resource
        if (resource.backend != currentTarget.backend) return
        val thread = CommentThreadKey(
            target = currentTarget.key(),
            resource = resource,
            parentCommentId = parent.key.providerCommentId,
        )
        loadReplies(currentTarget, thread, parent, page = 1, append = false)
    }

    fun closeReplies() {
        replyJob?.cancel()
        replyGeneration.incrementAndGet()
        repliesState = PlayerRepliesState.Closed
    }

    fun retryReplies() {
        val currentTarget = target ?: return
        when (val current = repliesState) {
            is PlayerRepliesState.Error ->
                loadReplies(currentTarget, current.thread, current.parent, page = 1, append = false)
            is PlayerRepliesState.AppendError ->
                loadReplies(currentTarget, current.thread, current.parent, page = nextReplyPage, append = true)
            else -> Unit
        }
    }

    fun appendReplies() {
        val currentTarget = target ?: return
        val current = repliesState as? PlayerRepliesState.Content ?: return
        if (current.page.endReached) return
        loadReplies(currentTarget, current.thread, current.parent, page = nextReplyPage, append = true)
    }

    private fun load(
        targetSnapshot: CommentsTarget,
        sort: CommentSortMode,
        page: Int,
        append: Boolean,
    ) {
        job?.cancel()
        val token = generation.incrementAndGet()
        val prior = when (val current = state) {
            is PlayerCommentsState.Content -> current.page.takeIf { current.sort == sort }
            is PlayerCommentsState.Appending -> current.current.takeIf { current.sort == sort }
            is PlayerCommentsState.AppendError -> current.current.takeIf { current.sort == sort }
            else -> null
        }
        state = if (append && prior != null) {
            PlayerCommentsState.Appending(targetSnapshot, sort, prior)
        } else {
            PlayerCommentsState.Loading(targetSnapshot, sort)
        }
        job = scope.launch {
            when (val result = repository.load(targetSnapshot, sort, page, pageSize)) {
                is RemoteDataResult.Failure -> if (current(token, targetSnapshot)) {
                    state = if (append && prior != null) {
                        PlayerCommentsState.AppendError(targetSnapshot, sort, prior, result.error)
                    } else {
                        PlayerCommentsState.Error(targetSnapshot, sort, result.error)
                    }
                }
                is RemoteDataResult.Success -> if (current(token, targetSnapshot)) {
                    if (append && prior != null && result.value.resource != prior.resource) {
                        state = PlayerCommentsState.AppendError(
                            targetSnapshot,
                            sort,
                            prior,
                            RemoteDataError.InvalidResponse,
                        )
                        return@launch
                    }
                    nextPage = page + 1
                    nextPageBySort[sort] = nextPage
                    val merged = if (append && prior != null) {
                        result.value.copy(
                            comments = (prior.comments + result.value.comments).distinctBy(PlayerComment::key),
                        )
                    } else {
                        result.value
                    }
                    state = if (merged.comments.isEmpty() && !append) {
                        PlayerCommentsState.Empty(targetSnapshot, sort)
                    } else {
                        PlayerCommentsState.Content(targetSnapshot, sort, merged)
                    }
                    completedBySort[sort] = state
                    // An expired appended page must revalidate from page 1 before
                    // continuing; honor the provider TTL rather than retaining it forever.
                    val lifetimeSeconds = result.value.cacheTimeSeconds?.coerceIn(1, 300) ?: 30
                    cacheExpiresAtBySort[sort] = nowMillis() + lifetimeSeconds * 1_000L
                }
            }
        }
    }

    private fun loadReplies(
        targetSnapshot: CommentsTarget,
        thread: CommentThreadKey,
        parent: PlayerComment,
        page: Int,
        append: Boolean,
    ) {
        if (thread.target != targetSnapshot.key()) return
        replyJob?.cancel()
        val token = replyGeneration.incrementAndGet()
        val prior = when (val current = repliesState) {
            is PlayerRepliesState.Content -> current.page
            is PlayerRepliesState.Appending -> current.current
            is PlayerRepliesState.AppendError -> current.current
            else -> null
        }
        repliesState = if (append && prior != null) {
            PlayerRepliesState.Appending(thread, parent, prior)
        } else {
            PlayerRepliesState.Loading(thread, parent)
        }
        replyJob = scope.launch {
            when (
                val result = repository.loadReplies(
                    targetSnapshot,
                    thread.resource,
                    thread.parentCommentId,
                    page,
                    pageSize,
                )
            ) {
                is RemoteDataResult.Failure -> if (currentReply(token, targetSnapshot, thread)) {
                    repliesState = if (append && prior != null) {
                        PlayerRepliesState.AppendError(thread, parent, prior, result.error)
                    } else {
                        PlayerRepliesState.Error(thread, parent, result.error)
                    }
                }
                is RemoteDataResult.Success -> if (currentReply(token, targetSnapshot, thread)) {
                    if (append && prior != null && result.value.resource != prior.resource) {
                        repliesState = PlayerRepliesState.AppendError(
                            thread,
                            parent,
                            prior,
                            RemoteDataError.InvalidResponse,
                        )
                        return@launch
                    }
                    nextReplyPage = page + 1
                    val merged = if (append && prior != null) {
                        result.value.copy(
                            replies = (prior.replies + result.value.replies).distinctBy(CommentReply::key),
                        )
                    } else {
                        result.value
                    }
                    repliesState = if (merged.replies.isEmpty() && !append) {
                        PlayerRepliesState.Empty(thread, parent)
                    } else {
                        PlayerRepliesState.Content(thread, parent, merged)
                    }
                }
            }
        }
    }

    private fun current(token: Long, targetSnapshot: CommentsTarget): Boolean =
        generation.get() == token && target == targetSnapshot

    private fun currentReply(
        token: Long,
        targetSnapshot: CommentsTarget,
        thread: CommentThreadKey,
    ): Boolean {
        val currentThread = when (val current = repliesState) {
            is PlayerRepliesState.Loading -> current.thread
            is PlayerRepliesState.Content -> current.thread
            is PlayerRepliesState.Empty -> current.thread
            is PlayerRepliesState.Error -> current.thread
            is PlayerRepliesState.Appending -> current.thread
            is PlayerRepliesState.AppendError -> current.thread
            PlayerRepliesState.Closed -> null
        }
        return replyGeneration.get() == token &&
            target == targetSnapshot &&
            currentThread == thread
    }
}
