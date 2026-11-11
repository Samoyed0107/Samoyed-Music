package com.wenking.samoyedmusic.feature.search

import com.wenking.samoyedmusic.core.model.AudioQuality
import com.wenking.samoyedmusic.core.model.PlaybackAccess
import com.wenking.samoyedmusic.core.model.Song
import com.wenking.samoyedmusic.core.remote.KugouBackend
import com.wenking.samoyedmusic.core.remote.KugouBackendPreferenceState
import com.wenking.samoyedmusic.core.remote.RemoteDataError
import com.wenking.samoyedmusic.core.remote.RemoteDataResult
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class SearchSuggestionStateOwnerTest {
    @Test fun liteMissingRegisteredIdentityIsNotProjectedAsEmptyAndRetryKeepsBackend() = runTest {
        var requests = 0
        val lite = CountingSuggestionRepository {
            requests++
            if (requests == 1) RemoteDataResult.Failure(
                RemoteDataError.Unknown(
                    com.wenking.samoyedmusic.feature.search.remote.LITE_SUGGESTIONS_IDENTITY_MISSING,
                ),
            ) else RemoteDataResult.Success(suggestions(it))
        }
        val owner = SearchSuggestionStateOwner(
            repository = CountingSuggestionRepository { error("Must remain Lite") },
            liteRepository = lite,
            requestScope = this,
        )
        owner.updateInput("Qing Tian", null, KugouBackend.LITE)
        advanceTimeBy(SEARCH_SUGGESTION_DEBOUNCE_MS)
        runCurrent()
        assertEquals(SearchSuggestionRemoteState.IdentityNotReady("Qing Tian"), owner.state)
        owner.retryCurrentQuery()
        advanceTimeBy(SEARCH_SUGGESTION_DEBOUNCE_MS)
        runCurrent()
        assertTrue(owner.state is SearchSuggestionRemoteState.Content)
        assertEquals(2, requests)
        assertEquals(KugouBackend.LITE, owner.activeBackend)
    }

    @Test
    fun blankInput_isIdleAndMakesZeroProviderCalls() = runTest {
        val repository = CountingSuggestionRepository { RemoteDataResult.Success(suggestions(it)) }
        val owner = owner(repository)

        owner.updateInput("   \t", submittedQuery = null)
        advanceTimeBy(SEARCH_SUGGESTION_DEBOUNCE_MS * 2)
        runCurrent()

        assertEquals(SearchSuggestionRemoteState.Idle, owner.state)
        assertEquals(0, repository.count)
    }

    @Test
    fun debounceWaitsThenStartsExactlyOneRequest() = runTest {
        val repository = CountingSuggestionRepository { RemoteDataResult.Success(suggestions(it)) }
        val owner = owner(repository)

        owner.updateInput(" A ", submittedQuery = null)
        assertEquals(SearchSuggestionRemoteState.Debouncing("A"), owner.state)
        advanceTimeBy(SEARCH_SUGGESTION_DEBOUNCE_MS - 1)
        runCurrent()
        assertEquals(0, repository.count)

        advanceTimeBy(1)
        runCurrent()

        assertEquals(1, repository.count)
        assertEquals(listOf("A"), repository.queries)
        assertTrue(owner.state is SearchSuggestionRemoteState.Content)
    }

    @Test
    fun rapidAtoABtoABC_onlyFinalEffectiveQueryRequestsAndBecomesCurrent() = runTest {
        val repository = CountingSuggestionRepository { RemoteDataResult.Success(suggestions(it)) }
        val owner = owner(repository)

        owner.updateInput("A", null)
        advanceTimeBy(100)
        owner.updateInput("AB", null)
        advanceTimeBy(100)
        owner.updateInput("ABC", null)
        advanceTimeBy(SEARCH_SUGGESTION_DEBOUNCE_MS)
        runCurrent()

        assertEquals(listOf("ABC"), repository.queries)
        val content = owner.state as SearchSuggestionRemoteState.Content
        assertEquals("ABC", content.query)
        assertEquals("ABC-tip", content.suggestions.single().text)
    }

    @Test
    fun staleOlderSuccessCannotOverwriteNewerContent_evenIfRepositoryIgnoresCancellation() = runTest {
        val repository = NonCancellablePendingSuggestionRepository()
        val owner = owner(repository)

        owner.updateInput("A", null)
        advanceTimeBy(SEARCH_SUGGESTION_DEBOUNCE_MS)
        runCurrent()
        assertEquals(SearchSuggestionRemoteState.Loading("A"), owner.state)

        owner.updateInput("ABC", null)
        advanceTimeBy(SEARCH_SUGGESTION_DEBOUNCE_MS)
        runCurrent()
        assertEquals(listOf("A", "ABC"), repository.queries)

        repository.complete("ABC", RemoteDataResult.Success(suggestions("ABC")))
        runCurrent()
        assertEquals("ABC", (owner.state as SearchSuggestionRemoteState.Content).query)

        repository.complete("A", RemoteDataResult.Success(suggestions("A")))
        runCurrent()
        assertEquals("ABC", (owner.state as SearchSuggestionRemoteState.Content).query)
    }

    @Test
    fun staleOlderFailureCannotOverwriteNewerContent_evenIfRepositoryIgnoresCancellation() = runTest {
        val repository = NonCancellablePendingSuggestionRepository()
        val owner = owner(repository)

        owner.updateInput("A", null)
        advanceTimeBy(SEARCH_SUGGESTION_DEBOUNCE_MS)
        runCurrent()
        owner.updateInput("ABC", null)
        advanceTimeBy(SEARCH_SUGGESTION_DEBOUNCE_MS)
        runCurrent()

        repository.complete("ABC", RemoteDataResult.Success(suggestions("ABC")))
        runCurrent()
        repository.complete("A", RemoteDataResult.Failure(RemoteDataError.Network))
        runCurrent()

        assertEquals("ABC", (owner.state as SearchSuggestionRemoteState.Content).query)
    }

    @Test
    fun backendSwitch_invalidatesSameQueryResultFromPreviousBackend() = runTest {
        val standard = NonCancellablePendingSuggestionRepository()
        val lite = NonCancellablePendingSuggestionRepository()
        val owner = SearchSuggestionStateOwner(
            repository = standard,
            liteRepository = lite,
            requestScope = this,
            debounceMillis = SEARCH_SUGGESTION_DEBOUNCE_MS,
        )

        owner.updateInput("Secret", null, KugouBackend.STANDARD)
        advanceTimeBy(SEARCH_SUGGESTION_DEBOUNCE_MS)
        runCurrent()
        owner.updateInput("Secret", null, KugouBackend.LITE)
        advanceTimeBy(SEARCH_SUGGESTION_DEBOUNCE_MS)
        runCurrent()

        assertEquals(listOf("Secret"), standard.queries)
        assertEquals(listOf("Secret"), lite.queries)
        assertEquals(KugouBackend.LITE, owner.activeBackend)

        standard.complete("Secret", RemoteDataResult.Success(suggestions("standard")))
        runCurrent()
        assertEquals(SearchSuggestionRemoteState.Loading("Secret"), owner.state)

        lite.complete("Secret", RemoteDataResult.Success(suggestions("lite")))
        runCurrent()
        assertEquals("lite-tip", (owner.state as SearchSuggestionRemoteState.Content).suggestions.single().text)
        assertEquals(KugouBackend.LITE, owner.activeBackend)
    }

    @Test
    fun liteWithoutLiteRepository_neverFallsBackToStandard() = runTest {
        val standard = CountingSuggestionRepository { RemoteDataResult.Success(suggestions(it)) }
        val owner = SearchSuggestionStateOwner(
            repository = standard,
            liteRepository = null,
            requestScope = this,
            debounceMillis = SEARCH_SUGGESTION_DEBOUNCE_MS,
        )

        owner.updateInput("Secret", null, KugouBackend.LITE)
        advanceTimeBy(SEARCH_SUGGESTION_DEBOUNCE_MS)
        runCurrent()

        assertEquals(0, standard.count)
        assertEquals(KugouBackend.LITE, owner.activeBackend)
        val failure = owner.state as SearchSuggestionRemoteState.Failure
        assertEquals("Secret", failure.query)
        assertTrue(failure.error is RemoteDataError.Unknown)
    }

    @Test
    fun sameQueryIsIdempotentAcrossDebouncingLoadingContentAndFailure() = runTest {
        val pending = CompletableDeferred<RemoteDataResult<List<SearchSuggestion>>>()
        val loadingRepository = CountingSuggestionRepository { pending.await() }
        val loadingOwner = owner(loadingRepository)

        loadingOwner.updateInput("Q", null)
        repeat(3) { loadingOwner.updateInput(" Q ", null) }
        assertEquals(SearchSuggestionRemoteState.Debouncing("Q"), loadingOwner.state)
        advanceTimeBy(SEARCH_SUGGESTION_DEBOUNCE_MS)
        runCurrent()
        repeat(3) { loadingOwner.updateInput("Q", null) }
        assertEquals(1, loadingRepository.count)
        assertEquals(SearchSuggestionRemoteState.Loading("Q"), loadingOwner.state)

        pending.complete(RemoteDataResult.Success(suggestions("Q")))
        runCurrent()
        repeat(3) { loadingOwner.updateInput("Q", null) }
        runCurrent()
        assertEquals(1, loadingRepository.count)
        assertTrue(loadingOwner.state is SearchSuggestionRemoteState.Content)

        val failureRepository = CountingSuggestionRepository { RemoteDataResult.Failure(RemoteDataError.Network) }
        val failureOwner = owner(failureRepository)
        failureOwner.updateInput("F", null)
        advanceTimeBy(SEARCH_SUGGESTION_DEBOUNCE_MS)
        runCurrent()
        repeat(3) { failureOwner.updateInput("F", null) }
        runCurrent()
        assertEquals(1, failureRepository.count)
        assertEquals(SearchSuggestionRemoteState.Failure("F", RemoteDataError.Network), failureOwner.state)
    }

    @Test
    fun emptySameQueryReentry_isIdempotentWithoutNewDebounceOrProviderRequest() = runTest {
        val repository = CountingSuggestionRepository { RemoteDataResult.Success(emptyList()) }
        val owner = owner(repository)

        owner.updateInput("Q", submittedQuery = null)
        assertEquals(SearchSuggestionRemoteState.Debouncing("Q"), owner.state)
        advanceTimeBy(SEARCH_SUGGESTION_DEBOUNCE_MS)
        runCurrent()

        assertEquals(1, repository.count)
        assertEquals(SearchSuggestionRemoteState.Empty("Q"), owner.state)

        owner.updateInput(" Q ", submittedQuery = null)
        assertEquals(SearchSuggestionRemoteState.Empty("Q"), owner.state)
        advanceTimeBy(SEARCH_SUGGESTION_DEBOUNCE_MS * 2)
        runCurrent()

        assertEquals(1, repository.count)
        assertEquals(listOf("Q"), repository.queries)
        assertEquals(SearchSuggestionRemoteState.Empty("Q"), owner.state)
    }

    @Test
    fun editingAwayAndBack_isNewInputAndMayRequestAgain() = runTest {
        val repository = CountingSuggestionRepository { RemoteDataResult.Success(suggestions(it)) }
        val owner = owner(repository)

        owner.updateInput("Q", null)
        advanceTimeBy(SEARCH_SUGGESTION_DEBOUNCE_MS)
        runCurrent()
        owner.updateInput("R", null)
        advanceTimeBy(SEARCH_SUGGESTION_DEBOUNCE_MS)
        runCurrent()
        owner.updateInput("Q", null)
        advanceTimeBy(SEARCH_SUGGESTION_DEBOUNCE_MS)
        runCurrent()

        assertEquals(listOf("Q", "R", "Q"), repository.queries)
    }

    @Test
    fun clearOrSubmitWhilePending_invalidatesLateResultAndReturnsIdle() = runTest {
        listOf(false, true).forEach { submitInsteadOfClear ->
            val repository = NonCancellablePendingSuggestionRepository()
            val owner = owner(repository)
            owner.updateInput("Q", null)
            advanceTimeBy(SEARCH_SUGGESTION_DEBOUNCE_MS)
            runCurrent()

            if (submitInsteadOfClear) {
                owner.updateInput("Q", submittedQuery = "Q")
            } else {
                owner.updateInput("", submittedQuery = null)
            }
            assertEquals(SearchSuggestionRemoteState.Idle, owner.state)

            repository.complete("Q", RemoteDataResult.Success(suggestions("Q")))
            runCurrent()
            assertEquals(SearchSuggestionRemoteState.Idle, owner.state)
        }
    }

    @Test
    fun suggestionFailure_isLocalAndCannotEraseRetainedSongsOrHistory() = runTest {
        val uiState = SearchUiState(initialQuery = "A")
        val historyOwner = SearchHistoryStateOwner()
        submitSearchQuery(uiState, historyOwner, uiState.query)
        val songRepository = CountingSongRepository()
        val songOwner = SearchSongStateOwner(repository = songRepository, requestScope = this)
        songOwner.ensureSubmittedQuery("A")
        runCurrent()
        val retainedSongs = songOwner.state
        val retainedHistory = historyOwner.recentSearches

        uiState.updateQuery("AB")
        val suggestionOwner = owner(
            CountingSuggestionRepository { RemoteDataResult.Failure(RemoteDataError.Network) },
        )
        suggestionOwner.updateInput(uiState.query, uiState.submittedQuery)
        advanceTimeBy(SEARCH_SUGGESTION_DEBOUNCE_MS)
        runCurrent()

        assertEquals(SearchSuggestionRemoteState.Failure("AB", RemoteDataError.Network), suggestionOwner.state)
        assertEquals(retainedSongs, songOwner.state)
        assertEquals(retainedHistory, historyOwner.recentSearches)
    }

    @Test
    fun liteProviderFailure_doesNotBlockOrdinaryManualSearchSubmission() = runTest {
        val standard = CountingSuggestionRepository { RemoteDataResult.Success(suggestions(it)) }
        val lite = CountingSuggestionRepository {
            RemoteDataResult.Failure(RemoteDataError.ProviderFailure(code = 0, message = null))
        }
        val suggestionOwner = SearchSuggestionStateOwner(
            repository = standard,
            liteRepository = lite,
            requestScope = this,
            debounceMillis = SEARCH_SUGGESTION_DEBOUNCE_MS,
        )
        suggestionOwner.updateInput("Secret", null, KugouBackend.LITE)
        advanceTimeBy(SEARCH_SUGGESTION_DEBOUNCE_MS)
        runCurrent()
        assertTrue(suggestionOwner.state is SearchSuggestionRemoteState.Failure)

        val uiState = SearchUiState(initialQuery = "Secret")
        val historyOwner = SearchHistoryStateOwner()
        val litePreference = KugouBackendPreferenceState(
            backend = KugouBackend.LITE,
            preferenceRevision = 7L,
        )

        assertTrue(
            submitSearchQuery(
                uiState = uiState,
                historyStateOwner = historyOwner,
                rawText = "Secret",
                preference = litePreference,
            ),
        )
        assertEquals("Secret", uiState.submittedQuery)
        assertEquals(KugouBackend.LITE, uiState.submittedOperation?.requestedBackend)
        assertEquals(7L, uiState.submittedOperation?.preferenceRevision)
        assertEquals(listOf("Secret"), historyOwner.recentSearches.map(RecentSearch::text))
        assertEquals(0, standard.count)
        assertEquals(1, lite.count)
    }

    @Test
    fun genericSuggestionSelection_usesSingleNormalSubmitHistoryAndSongEnsureBoundary() = runTest {
        val uiState = SearchUiState(initialQuery = "周")
        val historyOwner = SearchHistoryStateOwner()
        val selected = SearchSuggestion(id = "kugou-tip-0-local", text = "周杰伦")
        val songRepository = CountingSongRepository()
        val songOwner = SearchSongStateOwner(repository = songRepository, requestScope = this)

        assertTrue(submitSearchQuery(uiState, historyOwner, selected.text))
        songOwner.ensureSubmittedQuery(requireNotNull(uiState.submittedQuery))
        runCurrent()
        songOwner.ensureSubmittedQuery(requireNotNull(uiState.submittedQuery))
        runCurrent()

        assertEquals("周杰伦", uiState.submittedQuery)
        assertEquals(listOf("周杰伦"), historyOwner.recentSearches.map(RecentSearch::text))
        assertEquals(listOf("周杰伦"), songRepository.queries)
    }

    private fun TestScope.owner(repository: SearchSuggestionRepository) =
        SearchSuggestionStateOwner(
            repository = repository,
            requestScope = this,
            debounceMillis = SEARCH_SUGGESTION_DEBOUNCE_MS,
        )

    private class CountingSuggestionRepository(
        private val result: suspend (String) -> RemoteDataResult<List<SearchSuggestion>>,
    ) : SearchSuggestionRepository {
        val queries = mutableListOf<String>()
        val count: Int
            get() = queries.size

        override suspend fun searchSuggestions(query: String): RemoteDataResult<List<SearchSuggestion>> {
            queries += query
            return result(query)
        }
    }

    private class NonCancellablePendingSuggestionRepository : SearchSuggestionRepository {
        val queries = mutableListOf<String>()
        private val pending = mutableMapOf<String, CompletableDeferred<RemoteDataResult<List<SearchSuggestion>>>>()

        override suspend fun searchSuggestions(query: String): RemoteDataResult<List<SearchSuggestion>> {
            queries += query
            val result = pending.getOrPut(query) { CompletableDeferred() }
            return withContext(NonCancellable) { result.await() }
        }

        fun complete(query: String, result: RemoteDataResult<List<SearchSuggestion>>) {
            pending.getValue(query).complete(result)
        }
    }

    private inner class CountingSongRepository : SearchRepository {
        val queries = mutableListOf<String>()

        override suspend fun searchSongs(query: String): RemoteDataResult<SearchSongResults> {
            queries += query
            return RemoteDataResult.Success(songResults(query))
        }
    }

    private fun suggestions(query: String) = listOf(
        SearchSuggestion(id = "suggestion-$query", text = "$query-tip"),
    )

    private fun songResults(title: String): SearchSongResults {
        val song = Song(
            id = "remote_kugou_song_$title",
            hash = null,
            title = title,
            artist = "Artist",
            album = null,
            artworkUrl = null,
            durationMs = null,
            quality = AudioQuality.Standard,
            playbackAccess = PlaybackAccess.Unresolved,
        )
        return SearchSongResults(
            totalCount = 1,
            songs = listOf(SearchSongResult(song.id, song, null, null, song.id)),
        )
    }
}
