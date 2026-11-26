package com.wenking.samoyedmusic.feature.comments

import com.wenking.samoyedmusic.core.remote.KugouBackend
import com.wenking.samoyedmusic.core.remote.RemoteDataResult
import com.wenking.samoyedmusic.playback.PlaybackQueueEntryId
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class PlayerCommentsSortPagerStateTest {
    @Test
    fun hotAndLatestReuseCompletedResultsWithoutCrossTargetLeakage() = runTest {
        val calls = mutableListOf<Pair<String, CommentSortMode>>()
        val repository = object : CommentsRepository {
            override suspend fun load(
                target: CommentsTarget,
                sortMode: CommentSortMode,
                page: Int,
                pageSize: Int,
            ): RemoteDataResult<CommentsPage> {
                calls += target.occurrenceId.value to sortMode
                return RemoteDataResult.Success(
                    CommentsPage(CommentResourceRef("123", target.backend), emptyList(), 0, 300, true),
                )
            }
            override suspend fun loadReplies(
                target: CommentsTarget,
                resource: CommentResourceRef,
                parentCommentId: String,
                page: Int,
                pageSize: Int,
            ): RemoteDataResult<RepliesPage> =
                RemoteDataResult.Success(RepliesPage(resource, parentCommentId, emptyList(), 0, 300, true))
        }
        val owner = PlayerCommentsStateOwner(repository, this)
        val first = CommentsTarget(
            KugouBackend.STANDARD, CommentSongLocator.MixSongId("123"), PlaybackQueueEntryId("first"),
        )
        owner.acceptCurrentTarget(first)
        runCurrent()
        assertTrue(owner.state is PlayerCommentsState.Empty)
        owner.selectSort(CommentSortMode.Latest)
        runCurrent()
        owner.selectSort(CommentSortMode.Hot)
        runCurrent()
        assertEquals(listOf("first" to CommentSortMode.Hot, "first" to CommentSortMode.Latest), calls)
        assertTrue(owner.stateForSort(CommentSortMode.Latest) is PlayerCommentsState.Empty)

        val second = first.copy(occurrenceId = PlaybackQueueEntryId("second"), backend = KugouBackend.LITE)
        owner.acceptCurrentTarget(second)
        runCurrent()
        assertEquals(3, calls.size)
        assertTrue(owner.stateForSort(CommentSortMode.Latest) is PlayerCommentsState.Loading)
        owner.selectSort(CommentSortMode.Latest)
        runCurrent()
        assertEquals(4, calls.size)
        assertEquals("second" to CommentSortMode.Latest, calls.last())
    }
}
