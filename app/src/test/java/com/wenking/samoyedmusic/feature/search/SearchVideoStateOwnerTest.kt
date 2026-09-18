package com.wenking.samoyedmusic.feature.search

import com.wenking.samoyedmusic.core.model.RemoteCatalogEntityKind
import com.wenking.samoyedmusic.core.model.RemoteCatalogProvider
import com.wenking.samoyedmusic.core.model.RemoteCatalogRef
import com.wenking.samoyedmusic.core.model.Video
import com.wenking.samoyedmusic.core.remote.RemoteDataError
import com.wenking.samoyedmusic.core.remote.RemoteDataResult
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.yield
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SearchVideoStateOwnerTest {
    @Test
    fun videoStateIsTruthfulAcrossLoadingContentEmptyErrorAndRetry() = runBlocking {
        val pending = CompletableDeferred<RemoteDataResult<SearchVideoResults>>()
        val repository = RecordingRepository { query ->
            when (query) {
                "A" -> pending.await()
                "empty" -> RemoteDataResult.Success(SearchVideoResults.Empty)
                else -> if (queries.count { it == query } == 1) RemoteDataResult.Failure(RemoteDataError.Network)
                else RemoteDataResult.Success(results(query))
            }
        }
        val owner = owner(repository)

        owner.acceptSubmittedQuery("A")
        owner.ensureSubmittedQuery("A")
        yield()
        assertEquals(SearchVideoRemoteState.Loading("A"), owner.state)
        pending.complete(RemoteDataResult.Success(results("A")))
        yield()
        assertTrue(owner.state is SearchVideoRemoteState.Content)

        owner.acceptSubmittedQuery("empty")
        owner.ensureSubmittedQuery("empty")
        yield()
        assertEquals(SearchVideoRemoteState.Empty("empty"), owner.state)

        owner.acceptSubmittedQuery("retry")
        owner.ensureSubmittedQuery("retry")
        yield()
        assertEquals(SearchVideoRemoteState.Error("retry", RemoteDataError.Network), owner.state)
        owner.retrySubmittedQuery("retry")
        yield()
        assertTrue(owner.state is SearchVideoRemoteState.Content)
    }

    @Test
    fun staleOlderQueryCannotOverwriteNewerAcceptedQuery() = runBlocking {
        val pendingA = CompletableDeferred<RemoteDataResult<SearchVideoResults>>()
        val pendingB = CompletableDeferred<RemoteDataResult<SearchVideoResults>>()
        val repository = RecordingRepository { query ->
            when (query) {
                "A" -> pendingA.await()
                "B" -> pendingB.await()
                else -> error("unexpected query")
            }
        }
        val owner = owner(repository)

        owner.acceptSubmittedQuery("A")
        owner.ensureSubmittedQuery("A")
        yield()
        owner.acceptSubmittedQuery("B")
        owner.ensureSubmittedQuery("B")
        yield()

        pendingB.complete(RemoteDataResult.Success(results("B")))
        yield()
        assertEquals("B", (owner.state as SearchVideoRemoteState.Content).query)

        pendingA.complete(RemoteDataResult.Success(results("A")))
        yield()
        val finalState = owner.state as SearchVideoRemoteState.Content
        assertEquals("B", finalState.query)
        assertEquals("B", finalState.results.videos.single().video.title)
    }

    private fun CoroutineScope.owner(repository: SearchVideoRepository) =
        SearchVideoStateOwner(repository = repository, requestScope = this)

    private class RecordingRepository(
        private val result: suspend RecordingRepository.(String) -> RemoteDataResult<SearchVideoResults>,
    ) : SearchVideoRepository {
        val queries = mutableListOf<String>()
        override suspend fun searchVideos(query: String): RemoteDataResult<SearchVideoResults> {
            queries += query
            return result(query)
        }
    }

    private fun results(title: String) = SearchVideoResults(
        totalCount = 1,
        videos = listOf(
            SearchVideoResult(
                video = Video(
                    remoteRef = RemoteCatalogRef(RemoteCatalogProvider.Kugou, RemoteCatalogEntityKind.Video, title),
                    title = title,
                    durationMs = 1_000L,
                ),
            ),
        ),
    )
}
