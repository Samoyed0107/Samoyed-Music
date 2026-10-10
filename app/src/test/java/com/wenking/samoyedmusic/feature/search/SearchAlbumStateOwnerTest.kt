package com.wenking.samoyedmusic.feature.search

import com.wenking.samoyedmusic.core.remote.RemoteDataError
import com.wenking.samoyedmusic.core.remote.RemoteDataResult
import com.wenking.samoyedmusic.data.remote.kugou.KugouAnonymousContext
import com.wenking.samoyedmusic.data.remote.kugou.KugouHttpResponse
import com.wenking.samoyedmusic.data.remote.kugou.KugouSearchAlbumRequestFactory
import com.wenking.samoyedmusic.feature.search.remote.KugouSearchAlbumRemoteDataSource
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.yield
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SearchAlbumStateOwnerTest {
    @Test
    fun acceptedQueryInvalidatesWithoutFetching_thenAlbumEnsureLoadsContent() = runBlocking {
        val repository = RecordingRepository { RemoteDataResult.Success(results(it)) }
        val owner = owner(repository)

        owner.acceptSubmittedQuery(" Q ")
        yield()
        assertTrue(owner.state is SearchAlbumRemoteState.Idle)
        assertTrue(repository.queries.isEmpty())

        owner.ensureSubmittedQuery("Q")
        yield()

        assertEquals(listOf("Q"), repository.queries)
        assertEquals("Q", (owner.state as SearchAlbumRemoteState.Content).query)
    }

    @Test
    fun emptyErrorAndExplicitRetry_areTruthfulAndRetryOnlyOnDemand() = runBlocking {
        val emptyRepository = RecordingRepository { RemoteDataResult.Success(SearchAlbumResults.Empty) }
        val emptyOwner = owner(emptyRepository)
        emptyOwner.acceptSubmittedQuery("E")
        emptyOwner.ensureSubmittedQuery("E")
        yield()
        assertEquals(SearchAlbumRemoteState.Empty("E"), emptyOwner.state)

        val retryRepository = RecordingRepository { query ->
            if (queries.size == 1) RemoteDataResult.Failure(RemoteDataError.Network)
            else RemoteDataResult.Success(results(query))
        }
        val retryOwner = owner(retryRepository)
        retryOwner.acceptSubmittedQuery("R")
        retryOwner.ensureSubmittedQuery("R")
        yield()
        assertEquals(SearchAlbumRemoteState.Error("R", RemoteDataError.Network), retryOwner.state)

        retryOwner.ensureSubmittedQuery("R")
        yield()
        assertEquals(1, retryRepository.queries.size)

        retryOwner.retrySubmittedQuery("R")
        yield()
        assertEquals(2, retryRepository.queries.size)
        assertTrue(retryOwner.state is SearchAlbumRemoteState.Content)
    }

    @Test
    fun newAcceptedQueryFencesSlowOldRequest_withoutAutoFetchingNewQuery() = runBlocking {
        val first = CompletableDeferred<RemoteDataResult<SearchAlbumResults>>()
        val second = CompletableDeferred<RemoteDataResult<SearchAlbumResults>>()
        val repository = RecordingRepository { query -> if (query == "A") first.await() else second.await() }
        val owner = owner(repository)

        owner.acceptSubmittedQuery("A")
        owner.ensureSubmittedQuery("A")
        yield()
        assertEquals(listOf("A"), repository.queries)
        assertEquals(SearchAlbumRemoteState.Loading("A"), owner.state)

        owner.acceptSubmittedQuery("B")
        yield()
        assertTrue(owner.state is SearchAlbumRemoteState.Idle)
        assertEquals(listOf("A"), repository.queries)

        owner.ensureSubmittedQuery("B")
        yield()
        assertEquals(listOf("A", "B"), repository.queries)

        second.complete(RemoteDataResult.Success(results("B")))
        yield()
        first.complete(RemoteDataResult.Success(results("A")))
        yield()

        val content = owner.state as SearchAlbumRemoteState.Content
        assertEquals("B", content.query)
        assertEquals("B", content.results.albums.single().title)
    }

    @Test
    fun sameQueryContentSurvivesCategorySwitchWithoutMandatoryRefetch() = runBlocking {
        val repository = RecordingRepository { RemoteDataResult.Success(results(it)) }
        val owner = owner(repository)
        val uiState = SearchUiState(initialQuery = "Q")
        uiState.submitQuery()
        owner.acceptSubmittedQuery(requireNotNull(uiState.submittedQuery))

        assertEquals(SearchResultCategory.Songs, uiState.selectedResultCategory)
        assertTrue(repository.queries.isEmpty())

        uiState.selectResultCategory(SearchResultCategory.Albums, enabledSearchResultCategories)
        owner.ensureSubmittedQuery(requireNotNull(uiState.submittedQuery))
        yield()
        assertEquals(listOf("Q"), repository.queries)

        uiState.selectResultCategory(SearchResultCategory.Playlists, enabledSearchResultCategories)
        uiState.selectResultCategory(SearchResultCategory.Albums, enabledSearchResultCategories)
        owner.ensureSubmittedQuery(requireNotNull(uiState.submittedQuery))
        yield()

        assertEquals(listOf("Q"), repository.queries)
        assertTrue(owner.state is SearchAlbumRemoteState.Content)
    }

    @Test
    fun editingAndSubmittingNewQuery_clearsStaleAlbumVisibility_withoutChangingHistoryPolicy() = runBlocking {
        val repository = RecordingRepository { RemoteDataResult.Success(results(it)) }
        val owner = owner(repository)
        val uiState = SearchUiState()
        val history = SearchHistoryStateOwner()
        submitSearchQuery(uiState, history, "A")
        owner.acceptSubmittedQuery(uiState.submittedQuery)
        uiState.selectResultCategory(SearchResultCategory.Albums, enabledSearchResultCategories)
        owner.ensureSubmittedQuery("A")
        yield()
        assertTrue(owner.state is SearchAlbumRemoteState.Content)

        uiState.updateQuery("B")
        owner.acceptSubmittedQuery(uiState.submittedQuery)
        assertTrue(owner.state is SearchAlbumRemoteState.Idle)
        assertEquals(listOf("A"), repository.queries)

        submitSearchQuery(uiState, history, "B")
        owner.acceptSubmittedQuery(uiState.submittedQuery)
        assertEquals(SearchResultCategory.Songs, uiState.selectedResultCategory)
        assertEquals(listOf("B", "A"), history.recentSearches.map(RecentSearch::text))
        assertEquals(listOf("A"), repository.queries)
    }

    @Test
    fun actualStandardDuplicateParserFailure_reachesOwnerErrorWithoutEscapingCoroutine() = runBlocking {
        val repository = KugouSearchAlbumRemoteDataSource(
            requestFactory = KugouSearchAlbumRequestFactory(
                context = KugouAnonymousContext(mid = "123"),
                clockSeconds = { 1_760_000_000L },
            ),
            executeRequest = {
                RemoteDataResult.Success(
                    KugouHttpResponse(
                        200,
                        """{"status":1,"error_code":0,"data":{"page":1,"pagesize":30,"from":0,"size":2,"total":2,"lists":[{"albumid":7,"albumname":"A"},{"albumid":"7","albumname":"B"}]}}""",
                    ),
                )
            },
        )
        val owner = owner(repository)

        owner.acceptSubmittedQuery("Q")
        owner.ensureSubmittedQuery("Q")
        yield()

        assertEquals(SearchAlbumRemoteState.Error("Q", RemoteDataError.InvalidResponse), owner.state)
    }

    private fun CoroutineScope.owner(repository: SearchAlbumRepository): SearchAlbumStateOwner =
        SearchAlbumStateOwner(repository = repository, requestScope = this)

    private class RecordingRepository(
        private val result: suspend RecordingRepository.(String) -> RemoteDataResult<SearchAlbumResults>,
    ) : SearchAlbumRepository {
        val queries = mutableListOf<String>()

        override suspend fun searchAlbums(query: String): RemoteDataResult<SearchAlbumResults> {
            queries += query
            return result(query)
        }
    }

    private fun results(title: String): SearchAlbumResults = SearchAlbumResults(
        totalCount = 1,
        albums = listOf(
            SearchAlbumResult(
                id = "remote_kugou_album_$title",
                title = title,
                artist = null,
            ),
        ),
    )
}
