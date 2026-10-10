package com.wenking.samoyedmusic.feature.search

import com.wenking.samoyedmusic.core.model.PlaylistOrigin
import com.wenking.samoyedmusic.core.model.PlaylistSummary
import com.wenking.samoyedmusic.core.model.PlaylistWriteOwnership
import com.wenking.samoyedmusic.core.remote.RemoteDataError
import com.wenking.samoyedmusic.core.remote.RemoteDataResult
import com.wenking.samoyedmusic.data.remote.kugou.KugouAnonymousContext
import com.wenking.samoyedmusic.data.remote.kugou.KugouHttpResponse
import com.wenking.samoyedmusic.data.remote.kugou.KugouSearchPlaylistRequestFactory
import com.wenking.samoyedmusic.feature.search.remote.KugouSearchPlaylistRemoteDataSource
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.yield
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SearchPlaylistStateOwnerTest {
    @Test
    fun acceptedQueryInvalidatesWithoutFetching_thenPlaylistEnsureLoadsContent() = runBlocking {
        val repository = RecordingRepository { RemoteDataResult.Success(results(it)) }
        val owner = owner(repository)

        owner.acceptSubmittedQuery(" Q ")
        yield()
        assertEquals(SearchPlaylistRemoteState.Idle, owner.state)
        assertTrue(repository.queries.isEmpty())

        owner.ensureSubmittedQuery("Q")
        yield()
        assertEquals(listOf("Q"), repository.queries)
        assertEquals("Q", (owner.state as SearchPlaylistRemoteState.Content).query)
    }

    @Test
    fun emptyErrorAndExplicitRetryAreTruthfulAndRetryOnlyOnDemand() = runBlocking {
        val emptyRepository = RecordingRepository { RemoteDataResult.Success(SearchPlaylistResults.Empty) }
        val emptyOwner = owner(emptyRepository)
        emptyOwner.acceptSubmittedQuery("E")
        emptyOwner.ensureSubmittedQuery("E")
        yield()
        assertEquals(SearchPlaylistRemoteState.Empty("E"), emptyOwner.state)
        emptyOwner.ensureSubmittedQuery("E")
        yield()
        assertEquals(1, emptyRepository.queries.size)

        val retryRepository = RecordingRepository { query ->
            if (queries.size == 1) RemoteDataResult.Failure(RemoteDataError.Network)
            else RemoteDataResult.Success(results(query))
        }
        val retryOwner = owner(retryRepository)
        retryOwner.acceptSubmittedQuery("R")
        retryOwner.ensureSubmittedQuery("R")
        yield()
        assertEquals(SearchPlaylistRemoteState.Error("R", RemoteDataError.Network), retryOwner.state)
        retryOwner.ensureSubmittedQuery("R")
        yield()
        assertEquals(1, retryRepository.queries.size)
        retryOwner.retrySubmittedQuery("R")
        yield()
        assertEquals(2, retryRepository.queries.size)
        assertTrue(retryOwner.state is SearchPlaylistRemoteState.Content)
    }

    @Test
    fun newAcceptedQueryFencesSlowOldRequest_withoutAutoFetchingNewQuery_thenSelectedEnsureStartsB() = runBlocking {
        val first = CompletableDeferred<RemoteDataResult<SearchPlaylistResults>>()
        val second = CompletableDeferred<RemoteDataResult<SearchPlaylistResults>>()
        val repository = RecordingRepository { query -> if (query == "A") first.await() else second.await() }
        val owner = owner(repository)

        owner.acceptSubmittedQuery("A")
        owner.ensureSubmittedQuery("A")
        yield()
        assertEquals(listOf("A"), repository.queries)

        owner.acceptSubmittedQuery("B")
        yield()
        assertEquals(SearchPlaylistRemoteState.Idle, owner.state)
        assertEquals(listOf("A"), repository.queries)

        owner.ensureSubmittedQuery("B")
        yield()
        assertEquals(listOf("A", "B"), repository.queries)
        second.complete(RemoteDataResult.Success(results("B")))
        yield()
        first.complete(RemoteDataResult.Success(results("A")))
        yield()

        val content = owner.state as SearchPlaylistRemoteState.Content
        assertEquals("B", content.query)
        assertEquals("B", content.results.playlists.single().playlist.title)
    }

    @Test
    fun sameQueryContentSurvivesTabAwayAndBack_withoutMandatoryRefetch_orHistoryMutation() = runBlocking {
        val repository = RecordingRepository { RemoteDataResult.Success(results(it)) }
        val owner = owner(repository)
        val uiState = SearchUiState(initialQuery = "Q")
        val history = SearchHistoryStateOwner()
        submitSearchQuery(uiState, history, "Q")
        owner.acceptSubmittedQuery(uiState.submittedQuery)

        assertEquals(SearchResultCategory.Songs, uiState.selectedResultCategory)
        assertTrue(repository.queries.isEmpty())
        uiState.selectResultCategory(SearchResultCategory.Playlists, enabledSearchResultCategories)
        owner.ensureSubmittedQuery(requireNotNull(uiState.submittedQuery))
        yield()
        assertEquals(listOf("Q"), repository.queries)
        assertEquals(listOf("Q"), history.recentSearches.map(RecentSearch::text))

        uiState.selectResultCategory(SearchResultCategory.Videos, enabledSearchResultCategories)
        uiState.selectResultCategory(SearchResultCategory.Playlists, enabledSearchResultCategories)
        owner.ensureSubmittedQuery(requireNotNull(uiState.submittedQuery))
        yield()
        assertEquals(listOf("Q"), repository.queries)
        assertTrue(owner.state is SearchPlaylistRemoteState.Content)
        assertEquals(listOf("Q"), history.recentSearches.map(RecentSearch::text))
    }

    @Test
    fun actualStandardDuplicateParserFailure_reachesOwnerErrorWithoutEscapingCoroutine() = runBlocking {
        val repository = KugouSearchPlaylistRemoteDataSource(
            requestFactory = KugouSearchPlaylistRequestFactory(
                context = KugouAnonymousContext(mid = "123"),
                clockSeconds = { 1_760_000_000L },
            ),
            executeRequest = {
                RemoteDataResult.Success(
                    KugouHttpResponse(
                        200,
                        """{"status":1,"error_code":0,"data":{"page":1,"pagesize":30,"from":0,"size":2,"total":2,"lists":[{"gid":"7","specialname":"A"},{"gid":"7","specialname":"B"}]}}""",
                    ),
                )
            },
        )
        val owner = owner(repository)

        owner.acceptSubmittedQuery("Q")
        owner.ensureSubmittedQuery("Q")
        yield()

        assertEquals(SearchPlaylistRemoteState.Error("Q", RemoteDataError.InvalidResponse), owner.state)
    }

    private fun CoroutineScope.owner(repository: SearchPlaylistRepository): SearchPlaylistStateOwner =
        SearchPlaylistStateOwner(repository = repository, requestScope = this)

    private class RecordingRepository(
        private val result: suspend RecordingRepository.(String) -> RemoteDataResult<SearchPlaylistResults>,
    ) : SearchPlaylistRepository {
        val queries = mutableListOf<String>()

        override suspend fun searchPlaylists(query: String): RemoteDataResult<SearchPlaylistResults> {
            queries += query
            return result(query)
        }
    }

    private fun results(title: String): SearchPlaylistResults = SearchPlaylistResults(
        totalCount = 1,
        playlists = listOf(
            SearchPlaylistResult(
                playlist = PlaylistSummary(
                    id = "remote_kugou_playlist_$title",
                    title = title,
                    songCount = null,
                    description = null,
                    origin = PlaylistOrigin.RemoteCatalog,
                    writeOwnership = PlaylistWriteOwnership.ReadOnly,
                ),
                creator = null,
                playCount = null,
            ),
        ),
    )
}
