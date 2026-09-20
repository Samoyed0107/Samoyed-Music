package com.wenking.samoyedmusic.feature.comments

import com.wenking.samoyedmusic.core.model.AudioQuality
import com.wenking.samoyedmusic.core.model.PlaybackAccess
import com.wenking.samoyedmusic.core.model.RemoteCatalogEntityKind
import com.wenking.samoyedmusic.core.model.RemoteCatalogProvider
import com.wenking.samoyedmusic.core.model.RemoteCatalogRef
import com.wenking.samoyedmusic.core.model.Song
import com.wenking.samoyedmusic.core.remote.RemoteDataError
import com.wenking.samoyedmusic.core.remote.RemoteDataResult
import com.wenking.samoyedmusic.feature.comments.remote.KugouSongCommentsRepository
import kotlin.coroutines.Continuation
import kotlin.coroutines.resume
import kotlin.coroutines.suspendCoroutine
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.yield
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class CommentsContractTest {
    @Test fun canonicalSongFromEveryRemoteOriginIsEligibleAndLocalOrWrongRefIsUnavailable() {
        val song = remoteSong("mix-77")
        assertEquals(CommentsEligibility.Available("mix-77"), commentsEligibility(song))
        assertEquals(CommentsEligibility.Available("mix-77"), commentsEligibility(song.copy(id = remoteId("mix-77"))))
        assertEquals(CommentsEligibility.Unavailable, commentsEligibility(song.copy(id = "local_volume_1")))
        assertEquals(CommentsEligibility.Unavailable, commentsEligibility(song.copy(id = RemoteCatalogRef(RemoteCatalogProvider.Kugou, RemoteCatalogEntityKind.Album, "mix-77").canonicalId())))
        assertEquals(CommentsEligibility.Unavailable, commentsEligibility(song.copy(id = "remote_other_song_bWl4LTc3")))
        assertEquals(CommentsEligibility.Available("mix-77"), commentsEligibility(song.copy(hash = "managed-download-hash")))
    }

    @Test fun repositoryPreservesProviderOrderDeduplicatesAndTerminatesOnZeroNewIds() = runBlocking {
        val resource = CommentResourceRef("child-1")
        val source = FakeSource(
            mapOf(
                1 to page(resource, listOf(comment(resource, "a"), comment(resource, "b")), total = 3),
                2 to page(resource, listOf(comment(resource, "b"), comment(resource, "a")), total = 3),
            ),
        )
        val repository = KugouSongCommentsRepository(source, nowMillis = { 1L })
        val first = repository.load(remoteSong("mix-1"), CommentSortMode.Hot, 1, 2)
        val second = repository.load(remoteSong("mix-1"), CommentSortMode.Hot, 2, 2)
        assertEquals(listOf("a", "b"), first.valueOrThrow().comments.map { it.key.providerCommentId })
        assertTrue(second.valueOrThrow().endReached)
        assertEquals(listOf(CommentSortMode.Hot, CommentSortMode.Hot), source.sorts)
    }

    @Test fun repositoryRejectsUnavailableIdentityBeforeCallingProviderAndDeduplicatesWithinPage() = runBlocking {
        val resource = CommentResourceRef("child")
        val source = FakeSource(mapOf(1 to page(resource, listOf(comment(resource, "same"), comment(resource, "same")))))
        val repository = KugouSongCommentsRepository(source)

        assertEquals(RemoteDataResult.Failure(RemoteDataError.NotFound), repository.load(remoteSong("mix").copy(id = "local-only"), CommentSortMode.Hot, 1, 20))
        val result = repository.load(remoteSong("mix"), CommentSortMode.Hot, 1, 20).valueOrThrow()

        assertEquals(1, source.calls)
        assertEquals(listOf("same"), result.comments.map { it.key.providerCommentId })
    }

    @Test fun repositoryCachesOnlyWithinProviderTtlAndNeverProfilesAuthors() = runBlocking {
        var now = 1_000L
        val resource = CommentResourceRef("child")
        val source = FakeSource(mapOf(1 to page(resource, listOf(comment(resource, "a")), cacheSeconds = 2)))
        val repository = KugouSongCommentsRepository(source, nowMillis = { now })
        repository.load(remoteSong("mix"), CommentSortMode.Latest, 1, 20)
        repository.load(remoteSong("mix"), CommentSortMode.Latest, 1, 20)
        assertEquals(1, source.calls)
        now += 2_001L
        repository.load(remoteSong("mix"), CommentSortMode.Latest, 1, 20)
        assertEquals(2, source.calls)
        assertEquals(0, source.profileCalls)
    }

    @Test fun expiredFirstPageRefreshesRowsInsteadOfDeduplicatingItsOwnNewGeneration() = runBlocking {
        var now = 1_000L
        val resource = CommentResourceRef("child")
        val source = FakeSource(mapOf(1 to page(resource, listOf(comment(resource, "a")), cacheSeconds = 1)))
        val repository = KugouSongCommentsRepository(source, nowMillis = { now })

        assertEquals(listOf("a"), repository.load(remoteSong("mix"), CommentSortMode.Hot, 1, 20).valueOrThrow().comments.map { it.key.providerCommentId })
        now += 1_001L

        assertEquals(listOf("a"), repository.load(remoteSong("mix"), CommentSortMode.Hot, 1, 20).valueOrThrow().comments.map { it.key.providerCommentId })
    }

    @Test fun repositorySeparatesCacheByResolvedResourceSortPageAndPageSize() = runBlocking {
        var now = 1_000L
        val requests = mutableListOf<String>()
        val repository = KugouSongCommentsRepository(
            source = KugouSongCommentsRepository.Source { mixSongId, sort, page, size ->
                requests += "$mixSongId/$sort/$page/$size"
                val resource = CommentResourceRef("resource-$mixSongId")
                RemoteDataResult.Success(page(resource, listOf(comment(resource, "$mixSongId-$sort-$page-$size")), cacheSeconds = 300))
            },
            nowMillis = { now },
        )
        val songA = remoteSong("a")

        repository.load(songA, CommentSortMode.Hot, 1, 20)
        repository.load(songA, CommentSortMode.Hot, 1, 20)
        repository.load(songA, CommentSortMode.Latest, 1, 20)
        repository.load(songA, CommentSortMode.Hot, 2, 20)
        repository.load(songA, CommentSortMode.Hot, 1, 10)
        repository.load(remoteSong("b"), CommentSortMode.Hot, 1, 20)

        assertEquals(listOf("a/Hot/1/20", "a/Latest/1/20", "a/Hot/2/20", "a/Hot/1/10", "b/Hot/1/20"), requests)
    }

    @Test fun repositoryTerminatesOnEmptyAndShortProviderPages() = runBlocking {
        val resource = CommentResourceRef("child")
        val empty = KugouSongCommentsRepository(FakeSource(mapOf(1 to page(resource, emptyList())))).load(remoteSong("empty"), CommentSortMode.Hot, 1, 20).valueOrThrow()
        val short = KugouSongCommentsRepository(FakeSource(mapOf(1 to page(resource, listOf(comment(resource, "a")))))).load(remoteSong("short"), CommentSortMode.Hot, 1, 20).valueOrThrow()

        assertTrue(empty.endReached)
        assertTrue(short.endReached)
    }

    @Test fun ownerIgnoresLateAAfterSongSwitchAndSupportsAppendRetry() = runBlocking {
        val a = CompletableDeferred<RemoteDataResult<CommentsPage>>()
        val b = CompletableDeferred<RemoteDataResult<CommentsPage>>()
        val repository = object : CommentsRepository {
            override suspend fun load(song: Song, sortMode: CommentSortMode, page: Int, pageSize: Int) = if (song.id == remoteSong("a").id) a.await() else b.await()
        }
        val owner = PlayerCommentsStateOwner(repository, this)
        owner.acceptCurrentSong(remoteSong("a")); yield()
        owner.acceptCurrentSong(remoteSong("b")); yield()
        b.complete(RemoteDataResult.Success(page(CommentResourceRef("b"), listOf(comment(CommentResourceRef("b"), "b")))))
        yield()
        a.complete(RemoteDataResult.Success(page(CommentResourceRef("a"), listOf(comment(CommentResourceRef("a"), "a")))))
        yield()
        assertEquals(remoteSong("b").id, (owner.state as PlayerCommentsState.Content).songId)
    }

    @Test fun ownerAppendsSequentialPagesAndRetriesTheFailedAppend() = runBlocking {
        val resource = CommentResourceRef("child")
        val calls = mutableListOf<Int>()
        var failSecondPage = true
        val repository = object : CommentsRepository {
            override suspend fun load(song: Song, sortMode: CommentSortMode, providerPage: Int, pageSize: Int): RemoteDataResult<CommentsPage> {
                calls += providerPage
                if (providerPage == 2 && failSecondPage) { failSecondPage = false; return RemoteDataResult.Failure(RemoteDataError.Network) }
                return RemoteDataResult.Success(page(resource, listOf(comment(resource, providerPage.toString())), total = 3))
            }
        }
        val owner = PlayerCommentsStateOwner(repository, this)
        owner.acceptCurrentSong(remoteSong("mix")); yield()
        owner.append(); yield()
        assertTrue(owner.state is PlayerCommentsState.AppendError)
        owner.retry(); yield()
        owner.append(); yield()
        val content = owner.state as PlayerCommentsState.Content
        assertEquals(listOf(1, 2, 2, 3), calls)
        assertEquals(listOf("1", "2", "3"), content.page.comments.map { it.key.providerCommentId })
    }

    @Test fun ownerSortSwitchStartsLatestFirstPageRatherThanLocallySortingHotRows() = runTest {
        val resource = CommentResourceRef("child")
        val requests = mutableListOf<Pair<CommentSortMode, Int>>()
        val owner = PlayerCommentsStateOwner(
            repository = CommentsRepository { _, sort, providerPage, _ ->
                requests += sort to providerPage
                RemoteDataResult.Success(page(resource, listOf(comment(resource, "$sort-$providerPage"))))
            },
            scope = this,
        )

        owner.acceptCurrentSong(remoteSong("mix"))
        runCurrent()
        owner.selectSort(CommentSortMode.Latest)
        runCurrent()

        assertEquals(listOf(CommentSortMode.Hot to 1, CommentSortMode.Latest to 1), requests)
        assertEquals("Latest-1", (owner.state as PlayerCommentsState.Content).page.comments.single().key.providerCommentId)
    }

    @Test fun staleSupersededFailureCannotPublishErrorForCurrentSong() = runTest {
        val pending = mutableMapOf<String, Continuation<RemoteDataResult<CommentsPage>>>()
        val owner = PlayerCommentsStateOwner(
            repository = CommentsRepository { song, _, _, _ -> suspendCoroutine { pending[song.id] = it } },
            scope = this,
        )
        val songA = remoteSong("a")
        val songB = remoteSong("b")

        owner.acceptCurrentSong(songA)
        runCurrent()
        owner.acceptCurrentSong(songB)
        runCurrent()
        pending.getValue(songA.id).resume(RemoteDataResult.Failure(RemoteDataError.Network))
        runCurrent()

        assertEquals(PlayerCommentsState.Loading(songB.id, CommentSortMode.Hot), owner.state)
        pending.getValue(songB.id).resume(RemoteDataResult.Success(page(CommentResourceRef("b"), listOf(comment(CommentResourceRef("b"), "b")))))
        runCurrent()
        assertEquals(songB.id, (owner.state as PlayerCommentsState.Content).songId)
    }

    @Test fun presentationModelContainsReadOnlyMetadataAndNoWriteActions() {
        val resource = CommentResourceRef("child")
        val model = PlayerCommentsSurfaceModel.from(
            PlayerCommentsState.Content(remoteSong("mix").id, CommentSortMode.Latest, page(resource, listOf(comment(resource, "id")), total = 7)),
        )
        assertEquals(7, model.totalCount)
        assertEquals("avatar", model.comments.single().author.avatarUrl)
        assertEquals("2026-09-20 12:00:00", model.comments.single().providerTimestamp)
        assertFalse(model.hasWriteControls)
    }

    @Test fun presentationProjectionRepresentsLoadingEmptyErrorAndAppendFailureWithoutWriteControls() {
        val song = remoteSong("mix").id
        val resource = CommentResourceRef("child")
        val content = page(resource, listOf(comment(resource, "id")))
        val states = listOf(
            PlayerCommentsState.Loading(song, CommentSortMode.Hot),
            PlayerCommentsState.Empty(song, CommentSortMode.Hot),
            PlayerCommentsState.Error(song, CommentSortMode.Hot, RemoteDataError.Network),
            PlayerCommentsState.Appending(song, CommentSortMode.Hot, content),
            PlayerCommentsState.AppendError(song, CommentSortMode.Hot, content, RemoteDataError.Network),
        )

        assertTrue(states.all { !PlayerCommentsSurfaceModel.from(it).hasWriteControls })
        assertEquals(listOf("id"), PlayerCommentsSurfaceModel.from(states[3]).comments.map { it.key.providerCommentId })
        assertEquals(listOf("id"), PlayerCommentsSurfaceModel.from(states[4]).comments.map { it.key.providerCommentId })
    }

    private fun remoteSong(nativeId: String) = Song(remoteId(nativeId), null, "t", "a", null, null, null, AudioQuality.Standard, PlaybackAccess.Free)
    private fun remoteId(nativeId: String) = RemoteCatalogRef(RemoteCatalogProvider.Kugou, RemoteCatalogEntityKind.Song, nativeId).canonicalId()
    private fun comment(resource: CommentResourceRef, id: String) = PlayerComment(CommentKey(resource, id), CommentAuthor("u", "name", "avatar"), "body", "2026-09-20 12:00:00", 2, 3)
    private fun page(resource: CommentResourceRef, comments: List<PlayerComment>, total: Int = comments.size, cacheSeconds: Int? = 300) = CommentsPage(resource, comments, total, cacheSeconds, endReached = comments.isEmpty())

    private class FakeSource(private val pages: Map<Int, CommentsPage>) : KugouSongCommentsRepository.Source {
        var calls = 0
        var profileCalls = 0
        val sorts = mutableListOf<CommentSortMode>()
        override suspend fun load(mixSongId: String, sortMode: CommentSortMode, page: Int, pageSize: Int): RemoteDataResult<CommentsPage> {
            calls++; sorts += sortMode
            return RemoteDataResult.Success(checkNotNull(pages[page]))
        }
    }

    private fun <T> RemoteDataResult<T>.valueOrThrow(): T = (this as RemoteDataResult.Success).value
}
