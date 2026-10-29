package com.wenking.samoyedmusic.feature.comments.remote

import com.wenking.samoyedmusic.core.remote.KugouBackend
import com.wenking.samoyedmusic.core.remote.RemoteDataResult
import com.wenking.samoyedmusic.feature.comments.CommentResourceRef
import com.wenking.samoyedmusic.feature.comments.CommentSongLocator
import com.wenking.samoyedmusic.feature.comments.CommentSortMode
import com.wenking.samoyedmusic.feature.comments.CommentsPage
import com.wenking.samoyedmusic.feature.comments.CommentsRepository
import com.wenking.samoyedmusic.feature.comments.CommentsTarget
import com.wenking.samoyedmusic.feature.comments.PlayerCommentsState
import com.wenking.samoyedmusic.feature.comments.PlayerCommentsStateOwner
import com.wenking.samoyedmusic.feature.comments.RepliesPage
import com.wenking.samoyedmusic.playback.PlaybackQueueEntryId
import kotlin.coroutines.Continuation
import kotlin.coroutines.resume
import kotlin.coroutines.suspendCoroutine
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class KugouCommentsCancellationTest {
    @Test
    fun oldOccurrenceCompletionCannotOverwriteNewOccurrence() = runTest {
        val pending = mutableMapOf<String, Continuation<RemoteDataResult<CommentsPage>>>()
        val repository = object : CommentsRepository {
            override suspend fun load(target: CommentsTarget, sortMode: CommentSortMode, page: Int, pageSize: Int): RemoteDataResult<CommentsPage> =
                suspendCoroutine { pending[target.occurrenceId.value] = it }

            override suspend fun loadReplies(target: CommentsTarget, resource: CommentResourceRef, parentCommentId: String, page: Int, pageSize: Int): RemoteDataResult<RepliesPage> =
                error("not used")
        }
        val owner = PlayerCommentsStateOwner(repository, this)
        val a = target("a")
        val b = target("b")

        owner.acceptCurrentTarget(a)
        runCurrent()
        owner.acceptCurrentTarget(b)
        runCurrent()

        val rb = CommentResourceRef("child-b", KugouBackend.STANDARD)
        pending.getValue("b").resume(RemoteDataResult.Success(CommentsPage(rb, emptyList(), 0, 1, true)))
        runCurrent()
        pending.getValue("a").resume(RemoteDataResult.Success(CommentsPage(CommentResourceRef("child-a", KugouBackend.STANDARD), emptyList(), 0, 1, true)))
        runCurrent()

        assertEquals(b, (owner.state as PlayerCommentsState.Empty).target)
    }

    private fun target(occurrence: String) = CommentsTarget(
        backend = KugouBackend.STANDARD,
        locator = CommentSongLocator.MixSongId("700"),
        occurrenceId = PlaybackQueueEntryId(occurrence),
    )
}
