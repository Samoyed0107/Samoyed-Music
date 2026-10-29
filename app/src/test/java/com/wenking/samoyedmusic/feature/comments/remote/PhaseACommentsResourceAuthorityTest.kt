package com.wenking.samoyedmusic.feature.comments.remote

import com.wenking.samoyedmusic.core.remote.KugouBackend
import com.wenking.samoyedmusic.core.remote.RemoteDataError
import com.wenking.samoyedmusic.core.remote.RemoteDataResult
import com.wenking.samoyedmusic.feature.comments.CommentAuthor
import com.wenking.samoyedmusic.feature.comments.CommentKey
import com.wenking.samoyedmusic.feature.comments.CommentResourceRef
import com.wenking.samoyedmusic.feature.comments.CommentSongLocator
import com.wenking.samoyedmusic.feature.comments.CommentSortMode
import com.wenking.samoyedmusic.feature.comments.CommentsPage
import com.wenking.samoyedmusic.feature.comments.CommentsTarget
import com.wenking.samoyedmusic.feature.comments.PlayerComment
import com.wenking.samoyedmusic.feature.comments.PlayerCommentsState
import com.wenking.samoyedmusic.feature.comments.PlayerCommentsStateOwner
import com.wenking.samoyedmusic.feature.comments.RepliesPage
import com.wenking.samoyedmusic.playback.PlaybackQueueEntryId
import kotlin.coroutines.Continuation
import kotlin.coroutines.suspendCoroutine
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PhaseACommentsResourceAuthorityTest {
    private val target = CommentsTarget(
        backend = KugouBackend.STANDARD,
        locator = CommentSongLocator.AlbumAudioId("123"),
        occurrenceId = PlaybackQueueEntryId("phase-a-authority"),
    )

    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    @Test
    fun stalePage1CompletionCannotRepinNewerCommittedResource() = runTest {
        val pending = mutableListOf<Continuation<RemoteDataResult<CommentsPage>>>()
        val appendResources = mutableListOf<CommentResourceRef?>()
        val source = object : KugouSongCommentsRepository.Source {
            override suspend fun load(
                target: CommentsTarget,
                sortMode: CommentSortMode,
                page: Int,
                pageSize: Int,
            ): RemoteDataResult<CommentsPage> = error("resource-aware overload required")

            override suspend fun load(
                target: CommentsTarget,
                sortMode: CommentSortMode,
                page: Int,
                pageSize: Int,
                committedResource: CommentResourceRef?,
            ): RemoteDataResult<CommentsPage> {
                if (page == 1) return suspendCoroutine { pending += it }
                appendResources += committedResource
                return success(requireNotNull(committedResource), page)
            }

            override suspend fun loadReplies(
                target: CommentsTarget,
                resource: CommentResourceRef,
                parentCommentId: String,
                page: Int,
                pageSize: Int,
            ): RemoteDataResult<RepliesPage> = error("unused")
        }
        val repository = KugouSongCommentsRepository(source)

        val old = async { repository.load(target, CommentSortMode.Hot, 1, 20) }
        testScheduler.runCurrent()
        val newer = async { repository.load(target, CommentSortMode.Latest, 1, 20) }
        testScheduler.runCurrent()
        pending[1].resumeWith(Result.success(success(resource("200"), 1)))
        assertTrue(newer.await() is RemoteDataResult.Success)
        pending[0].resumeWith(Result.success(success(resource("100"), 1)))
        assertEquals(RemoteDataResult.Failure(RemoteDataError.InvalidResponse), old.await())

        val page2 = repository.load(target, CommentSortMode.Latest, 2, 20)
        assertTrue(page2 is RemoteDataResult.Success)
        assertEquals(listOf(resource("200")), appendResources)
        assertEquals(resource("200"), (page2 as RemoteDataResult.Success).value.resource)
    }

    @Test
    fun sameResourceDoesNotInvalidateOtherSortCache() = runTest {
        var page1Calls = 0
        val source = source { _, _, page, _ ->
            if (page == 1) page1Calls += 1
            success(resource("100"), page)
        }
        val repository = KugouSongCommentsRepository(source)

        repository.load(target, CommentSortMode.Hot, 1, 20)
        repository.load(target, CommentSortMode.Latest, 1, 20)
        repository.load(target, CommentSortMode.Hot, 1, 20)

        assertEquals(2, page1Calls)
    }

    @Test
    fun trueResourceChangeInvalidatesOldPageAndFloorCaches() = runTest {
        var currentResource = resource("100")
        var topCalls = 0
        var floorCalls = 0
        val source = object : KugouSongCommentsRepository.Source {
            override suspend fun load(
                target: CommentsTarget,
                sortMode: CommentSortMode,
                page: Int,
                pageSize: Int,
            ): RemoteDataResult<CommentsPage> {
                topCalls += 1
                return success(currentResource, page)
            }

            override suspend fun loadReplies(
                target: CommentsTarget,
                resource: CommentResourceRef,
                parentCommentId: String,
                page: Int,
                pageSize: Int,
            ): RemoteDataResult<RepliesPage> {
                floorCalls += 1
                return RemoteDataResult.Success(
                    RepliesPage(resource, parentCommentId, emptyList(), 0, 300, true),
                )
            }
        }
        val repository = KugouSongCommentsRepository(source)

        repository.load(target, CommentSortMode.Hot, 1, 20)
        repository.loadReplies(target, currentResource, "parent", 1, 20)
        currentResource = resource("200")
        repository.load(target, CommentSortMode.Latest, 1, 20)
        repository.load(target, CommentSortMode.Hot, 1, 20)
        repository.loadReplies(target, currentResource, "parent", 1, 20)

        assertEquals(3, topCalls)
        assertEquals(2, floorCalls)
    }

    @Test
    fun unrecoverableAppendResourceConflictIsVisibleAndRetryable() = runTest {
        val source = source { _, _, page, _ ->
            success(resource(if (page == 1) "100" else "200"), page)
        }
        val scope = CoroutineScope(Dispatchers.Unconfined + SupervisorJob())
        try {
            val owner = PlayerCommentsStateOwner(KugouSongCommentsRepository(source), scope)
            owner.acceptCurrentTarget(target)
            owner.append()
            val error = owner.state as PlayerCommentsState.AppendError
            assertEquals(RemoteDataError.InvalidResponse, error.error)
            assertEquals(resource("100"), error.current.resource)
            assertEquals(20, error.current.comments.size)
        } finally {
            scope.cancel()
        }
    }

    private fun source(
        load: suspend (CommentsTarget, CommentSortMode, Int, Int) -> RemoteDataResult<CommentsPage>,
    ) = object : KugouSongCommentsRepository.Source {
        override suspend fun load(
            target: CommentsTarget,
            sortMode: CommentSortMode,
            page: Int,
            pageSize: Int,
        ) = load(target, sortMode, page, pageSize)

        override suspend fun loadReplies(
            target: CommentsTarget,
            resource: CommentResourceRef,
            parentCommentId: String,
            page: Int,
            pageSize: Int,
        ): RemoteDataResult<RepliesPage> = error("unused")
    }

    private fun resource(value: String) = CommentResourceRef(value, target.backend)

    private fun success(resource: CommentResourceRef, page: Int): RemoteDataResult<CommentsPage> =
        RemoteDataResult.Success(
            CommentsPage(
                resource = resource,
                comments = ((page - 1) * 20 + 1..page * 20).map { id ->
                    PlayerComment(
                        key = CommentKey(resource, id.toString()),
                        author = CommentAuthor("author", "Author", null),
                        body = "body",
                        providerTimestamp = null,
                        likeCount = 0,
                        replyCount = 0,
                    )
                },
                totalCount = 100,
                cacheTimeSeconds = 300,
                endReached = false,
            ),
        )
}
