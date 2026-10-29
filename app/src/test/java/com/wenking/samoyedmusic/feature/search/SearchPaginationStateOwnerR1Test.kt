package com.wenking.samoyedmusic.feature.search

import com.wenking.samoyedmusic.core.model.AudioQuality
import com.wenking.samoyedmusic.core.model.PlaybackAccess
import com.wenking.samoyedmusic.core.model.RemoteCatalogEntityKind
import com.wenking.samoyedmusic.core.model.RemoteCatalogProvider
import com.wenking.samoyedmusic.core.model.RemoteCatalogRef
import com.wenking.samoyedmusic.core.model.Song
import com.wenking.samoyedmusic.core.remote.KugouBackend
import com.wenking.samoyedmusic.core.remote.RemoteDataError
import com.wenking.samoyedmusic.core.remote.RemoteDataResult
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.yield
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SearchPaginationStateOwnerR1Test {
    @Test
    fun append_dedupesQualifiedIdentity_blocksRapidDuplicate_preservesOnFailure_andRetriesSamePage() = runBlocking {
        val page2 = CompletableDeferred<RemoteDataResult<SearchSongResults>>()
        var page3Attempts = 0
        val repository = PageRepository { _, page ->
            when (page) {
                1 -> RemoteDataResult.Success(results(0..29, total = 65))
                2 -> page2.await()
                3 -> if (++page3Attempts == 1) {
                    RemoteDataResult.Failure(RemoteDataError.Network)
                } else {
                    RemoteDataResult.Success(results(59..64, total = 65))
                }
                else -> error("unexpected page $page")
            }
        }
        val owner = owner(repository, this)
        val operation = SearchSubmittedOperation("Q", KugouBackend.STANDARD, 7L)

        owner.ensureSubmittedOperation(operation)
        yield()
        assertEquals(30, (owner.state as SearchSongRemoteState.Content).pagination.loadedCount)

        owner.loadMoreSubmittedOperation(operation)
        owner.loadMoreSubmittedOperation(operation)
        yield()
        assertEquals(listOf(1, 2), repository.pages)
        assertTrue((owner.state as SearchSongRemoteState.Content).pagination.loadingMore)

        page2.complete(RemoteDataResult.Success(results(29..58, total = 65)))
        yield()
        val afterSecond = owner.state as SearchSongRemoteState.Content
        assertEquals(59, afterSecond.results.songs.size)
        assertEquals(59, afterSecond.pagination.loadedCount)
        assertEquals(3, afterSecond.pagination.nextPage)
        assertEquals(59, afterSecond.routedResults!!.songs.map { it.qualifiedRowKey }.distinct().size)

        owner.loadMoreSubmittedOperation(operation)
        yield()
        val failed = owner.state as SearchSongRemoteState.Content
        assertEquals(59, failed.results.songs.size)
        assertEquals(3, failed.pagination.nextPage)
        assertEquals(RemoteDataError.Network, failed.pagination.appendError)

        owner.loadMoreSubmittedOperation(operation)
        yield()
        val complete = owner.state as SearchSongRemoteState.Content
        assertEquals(listOf(1, 2, 3, 3), repository.pages)
        assertEquals(65, complete.results.songs.size)
        assertEquals(65, complete.pagination.loadedCount)
        assertFalse(complete.pagination.hasMore)
        assertEquals(65, complete.routedResults!!.toPlaybackQueueEntries().size)
    }

    @Test
    fun provider149BeforeKnownEnd_isAppendErrorAndRetriesSamePage() = runBlocking {
        val repository = PageRepository { _, page ->
            if (page == 1) {
                RemoteDataResult.Success(results(0..29, total = 60))
            } else {
                RemoteDataResult.Failure(RemoteDataError.ProviderFailure(149, "out of range"))
            }
        }
        val owner = owner(repository, this)
        val operation = SearchSubmittedOperation("Q", KugouBackend.LITE, 8L)
        owner.ensureSubmittedOperation(operation)
        yield()

        owner.loadMoreSubmittedOperation(operation)
        yield()
        owner.loadMoreSubmittedOperation(operation)
        yield()

        val content = owner.state as SearchSongRemoteState.Content
        assertEquals(30, content.results.songs.size)
        assertTrue(content.pagination.hasMore)
        assertEquals(RemoteDataError.ProviderFailure(149, "out of range"), content.pagination.appendError)
        assertEquals(2, content.pagination.nextPage)
        assertEquals(listOf(1, 2, 2), repository.pages)
    }

    @Test
    fun provider149AtKnownOffsetEnd_marksEndAfterCrossPageDedupe() = runBlocking {
        val repository = PageRepository { _, page ->
            when (page) {
                1 -> RemoteDataResult.Success(results(0..29, total = 60))
                2 -> RemoteDataResult.Success(results(29..58, total = 60))
                3 -> RemoteDataResult.Failure(RemoteDataError.ProviderFailure(149, "out of range"))
                else -> error("unexpected page $page")
            }
        }
        val owner = owner(repository, this)
        val operation = SearchSubmittedOperation("Q", KugouBackend.STANDARD, 9L)
        owner.ensureSubmittedOperation(operation)
        yield()
        owner.loadMoreSubmittedOperation(operation)
        yield()
        assertEquals(59, (owner.state as SearchSongRemoteState.Content).pagination.loadedCount)

        owner.loadMoreSubmittedOperation(operation)
        yield()

        val content = owner.state as SearchSongRemoteState.Content
        assertEquals(59, content.results.songs.size)
        assertFalse(content.pagination.hasMore)
        assertEquals(null, content.pagination.appendError)
        assertEquals(listOf(1, 2, 3), repository.pages)
    }

    @Test
    fun stalePageTwoCompletionCannotCrossNewQueryGeneration() = runBlocking {
        val stalePage2 = CompletableDeferred<RemoteDataResult<SearchSongResults>>()
        val repository = PageRepository { query, page ->
            when {
                query == "Q" && page == 1 -> RemoteDataResult.Success(results(0..29, 60, "Q"))
                query == "Q" && page == 2 -> stalePage2.await()
                query == "R" && page == 1 -> RemoteDataResult.Success(results(100..129, 30, "R"))
                else -> error("unexpected $query/$page")
            }
        }
        val owner = owner(repository, this)
        val oldOperation = SearchSubmittedOperation("Q", KugouBackend.STANDARD, 1L)
        owner.ensureSubmittedOperation(oldOperation)
        yield()
        owner.loadMoreSubmittedOperation(oldOperation)
        yield()

        val newOperation = SearchSubmittedOperation("R", KugouBackend.STANDARD, 2L)
        owner.ensureSubmittedOperation(newOperation)
        yield()
        stalePage2.complete(RemoteDataResult.Success(results(30..59, 60, "Q")))
        yield()

        val content = owner.state as SearchSongRemoteState.Content
        assertEquals("R", content.query)
        assertEquals(30, content.results.songs.size)
        assertTrue(content.results.songs.all { it.song.title.startsWith("R-") })
        assertTrue(content.requestIdentity!!.matches(newOperation))
    }

    @Test
    fun paginationState_exposesLoadingRetryEndAndLoadedTotalWithoutConfusingCounts() {
        val first = SearchPaginationState.firstPage(loadedCount = 20, providerTotal = 45, pageSize = 20)
        assertTrue(first.hasMore)
        assertEquals(2, first.nextPage)
        assertTrue(first.beginAppend().loadingMore)
        assertNotNull(first.appendFailed(RemoteDataError.Timeout).appendError)
        val second = first.appendSucceeded(loadedCount = 40, providerTotal = 45, completedPage = 2, pageHadRows = true)
        assertTrue(second.hasMore)
        assertEquals(3, second.nextPage)
        assertFalse(second.endReached().hasMore)
    }

    @Test
    fun paginationEndReasonDistinguishesAdvertisedExhaustionProviderBoundaryAndClientCap() {
        val all = SearchPaginationState.firstPage(30, 60, 30)
            .appendSucceeded(60, 60, 2, pageHadRows = true)
        assertEquals(SearchPaginationEndReason.AllAdvertisedLoaded, all.terminalReason())

        val deduped = SearchPaginationState.firstPage(30, 60, 30)
            .appendSucceeded(59, 60, 2, pageHadRows = true)
            .endReached()
        assertEquals(SearchPaginationEndReason.NoMoreAvailable, deduped.terminalReason())

        val capped = SearchPaginationState.firstPage(30, 2000, 30)
            .appendSucceeded(1500, 2000, 50, pageHadRows = true)
        assertEquals(SearchPaginationEndReason.ClientPageLimit, capped.terminalReason())

        val failed = SearchPaginationState.firstPage(30, 60, 30)
            .appendFailed(RemoteDataError.Network)
        assertNotNull(failed.appendError)
        assertTrue(failed.hasMore)
    }

    private fun owner(
        repository: SearchRepository,
        scope: kotlinx.coroutines.CoroutineScope,
    ): SearchSongStateOwner = SearchSongStateOwner(
        searchPort = SearchSongsPort(
            KugouRepositoryRegistry(
                standardSearchRepository = repository,
                liteSearchRepository = repository,
            ),
        ),
        requestScope = scope,
    )

    private class PageRepository(
        private val result: suspend (String, Int) -> RemoteDataResult<SearchSongResults>,
    ) : SearchRepository {
        val pages = mutableListOf<Int>()

        override suspend fun searchSongs(query: String): RemoteDataResult<SearchSongResults> = searchSongs(query, 1)

        override suspend fun searchSongs(query: String, page: Int): RemoteDataResult<SearchSongResults> {
            pages += page
            return result(query, page)
        }
    }

    private fun results(
        ids: IntRange,
        total: Int,
        prefix: String = "S",
    ): SearchSongResults = SearchSongResults(
        totalCount = total,
        songs = ids.map { nativeId ->
            val id = RemoteCatalogRef(
                RemoteCatalogProvider.Kugou,
                RemoteCatalogEntityKind.Song,
                nativeId.toString(),
            ).canonicalId()
            val song = Song(
                id = id,
                hash = null,
                title = "$prefix-$nativeId",
                artist = "Artist",
                album = null,
                artworkUrl = null,
                durationMs = null,
                quality = AudioQuality.Standard,
                playbackAccess = PlaybackAccess.Unresolved,
            )
            SearchSongResult(id, song, null, null, id)
        },
    )
}
