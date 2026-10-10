package com.wenking.samoyedmusic.feature.search

import com.wenking.samoyedmusic.core.model.AudioQuality
import com.wenking.samoyedmusic.core.model.PlaybackAccess
import com.wenking.samoyedmusic.core.model.RemoteCatalogEntityKind
import com.wenking.samoyedmusic.core.model.RemoteCatalogProvider
import com.wenking.samoyedmusic.core.model.RemoteCatalogRef
import com.wenking.samoyedmusic.core.model.Song
import com.wenking.samoyedmusic.core.remote.KugouBackend
import com.wenking.samoyedmusic.core.remote.KugouBackendProvenance
import com.wenking.samoyedmusic.core.remote.KugouNativeIdentityRole
import com.wenking.samoyedmusic.core.remote.RemoteDataError
import com.wenking.samoyedmusic.core.remote.RemoteDataResult
import com.wenking.samoyedmusic.data.remote.kugou.KugouRequestProfiles
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.yield
import kotlin.coroutines.resume
import kotlin.coroutines.suspendCoroutine
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SearchSongStateOwnerTest {
    @Test
    fun oldCompletionAfterExplicitRetry_cannotOverwriteNewEpoch_forEitherBackend() = runBlocking {
        KugouBackend.entries.forEach { backend ->
            val old = CompletableDeferred<RemoteDataResult<SearchSongResults>>()
            val repository = CountingRepository {
                when (count) {
                    1 -> old.await()
                    2 -> RemoteDataResult.Failure(RemoteDataError.Network)
                    else -> RemoteDataResult.Success(canonicalResults("123", "retry-success"))
                }
            }
            val owner = SearchSongStateOwner(searchPort = SearchSongsPort(KugouRepositoryRegistry(
                standardSearchRepository = repository, liteSearchRepository = repository,
            )), requestScope = this)
            owner.ensureSubmittedOperation(SearchSubmittedOperation("Q", backend, 6L))
            yield()
            val oldestEpoch = owner.state.requestIdentity!!.requestEpoch
            val failedOperation = SearchSubmittedOperation("Q", backend, 7L)
            owner.ensureSubmittedOperation(failedOperation)
            yield()
            val failedEpoch = owner.state.requestIdentity!!.requestEpoch
            owner.ensureSubmittedOperation(failedOperation)
            yield()
            assertEquals(2, repository.count)
            owner.retrySubmittedOperation(failedOperation)
            yield()
            val retryIdentity = owner.state.requestIdentity!!
            assertTrue(oldestEpoch < failedEpoch && failedEpoch < retryIdentity.requestEpoch)
            assertEquals(backend, retryIdentity.requestedBackend)
            assertEquals(7L, retryIdentity.preferenceRevision)
            old.complete(RemoteDataResult.Success(canonicalResults("123", "late-old")))
            yield()
            assertEquals(retryIdentity, owner.state.requestIdentity)
            assertEquals("retry-success", (owner.state as SearchSongRemoteState.Content).results.songs.single().song.title)
            assertEquals(3, repository.count)
        }
    }

    @Test
    fun firstEnsure_startsExactlyOneRequest_andCompletesWithoutUiCollector() = runBlocking {
        val pending = CompletableDeferred<RemoteDataResult<SearchSongResults>>()
        val repository = CountingRepository { pending.await() }
        val owner = owner(repository)

        owner.ensureSubmittedQuery(" Q ")
        yield()

        assertEquals(1, repository.count)
        assertEquals(SearchSongRemoteState.Loading("Q"), owner.state)

        pending.complete(RemoteDataResult.Success(results("Q")))
        yield()

        val content = owner.state as SearchSongRemoteState.Content
        assertEquals("Q", content.query)
        assertEquals("Q", content.results.songs.single().song.title)
    }

    @Test
    fun ensureSameQueryWhileInFlight_doesNotDuplicateRequest() = runBlocking {
        val pending = CompletableDeferred<RemoteDataResult<SearchSongResults>>()
        val repository = CountingRepository { pending.await() }
        val owner = owner(repository)

        owner.ensureSubmittedQuery("Q")
        yield()
        owner.ensureSubmittedQuery("Q")
        yield()

        assertEquals(1, repository.count)
        pending.complete(RemoteDataResult.Success(results("Q")))
        yield()
    }

    @Test
    fun ensureSameQueryAfterContent_doesNotDuplicateRequest() = runBlocking {
        val repository = CountingRepository { RemoteDataResult.Success(results(it)) }
        val owner = owner(repository)

        owner.ensureSubmittedQuery("Q")
        yield()
        owner.ensureSubmittedQuery("Q")
        yield()

        assertEquals(1, repository.count)
        assertTrue(owner.state is SearchSongRemoteState.Content)
    }

    @Test
    fun ensureSameQueryAfterEmpty_doesNotDuplicateRequest() = runBlocking {
        val repository = CountingRepository { RemoteDataResult.Success(SearchSongResults.Empty) }
        val owner = owner(repository)

        owner.ensureSubmittedQuery("Q")
        yield()
        owner.ensureSubmittedQuery("Q")
        yield()

        assertEquals(1, repository.count)
        assertEquals(SearchSongRemoteState.Empty("Q"), owner.state)
    }

    @Test
    fun ensureSameQueryAfterError_doesNotRetryAutomatically() = runBlocking {
        val repository = CountingRepository { RemoteDataResult.Failure(RemoteDataError.Network) }
        val owner = owner(repository)

        owner.ensureSubmittedQuery("Q")
        yield()
        owner.ensureSubmittedQuery("Q")
        yield()

        assertEquals(1, repository.count)
        assertEquals(SearchSongRemoteState.Error("Q", RemoteDataError.Network), owner.state)
    }

    @Test
    fun explicitRetryAfterError_startsExactlyOneNewAttempt() = runBlocking {
        val repository = CountingRepository { query ->
            if (count == 1) {
                RemoteDataResult.Failure(RemoteDataError.Network)
            } else {
                RemoteDataResult.Success(results(query))
            }
        }
        val owner = owner(repository)
        val uiState = SearchUiState()
        val historyOwner = SearchHistoryStateOwner()
        submitSearchQuery(uiState, historyOwner, "Q")

        owner.ensureSubmittedQuery(requireNotNull(uiState.submittedQuery))
        yield()
        owner.retrySubmittedQuery(requireNotNull(uiState.submittedQuery))
        yield()

        assertEquals(2, repository.count)
        assertTrue(owner.state is SearchSongRemoteState.Content)
        assertEquals(listOf("Q"), historyOwner.recentSearches.map(RecentSearch::text))
    }

    @Test
    fun remoteContentEmptyAndErrorTransitions_doNotMutateRecentHistory() = runBlocking {
        val uiState = SearchUiState()
        val historyOwner = SearchHistoryStateOwner()
        submitSearchQuery(uiState, historyOwner, "Q")
        val expectedHistory = historyOwner.recentSearches
        val results = listOf<RemoteDataResult<SearchSongResults>>(
            RemoteDataResult.Success(results("Q")),
            RemoteDataResult.Success(SearchSongResults.Empty),
            RemoteDataResult.Failure(RemoteDataError.Network),
        )

        results.forEach { remoteResult ->
            val owner = owner(CountingRepository { remoteResult })
            owner.ensureSubmittedQuery(requireNotNull(uiState.submittedQuery))
            yield()

            assertEquals(expectedHistory, historyOwner.recentSearches)
        }
    }

    @Test
    fun genuinelyNewQuery_startsOnce() = runBlocking {
        val repository = CountingRepository { RemoteDataResult.Success(results(it)) }
        val owner = owner(repository)

        owner.ensureSubmittedQuery("Q")
        yield()
        owner.ensureSubmittedQuery("R")
        yield()
        owner.ensureSubmittedQuery("R")
        yield()

        assertEquals(listOf("Q", "R"), repository.queries)
        val content = owner.state as SearchSongRemoteState.Content
        assertEquals("R", content.query)
    }

    @Test
    fun staleOlderResultCannotOverwriteNewerQuery() = runBlocking {
        val first = CompletableDeferred<RemoteDataResult<SearchSongResults>>()
        val second = CompletableDeferred<RemoteDataResult<SearchSongResults>>()
        val repository = CountingRepository { query -> if (query == "A") first.await() else second.await() }
        val owner = owner(repository)

        owner.ensureSubmittedQuery("A")
        yield()
        owner.ensureSubmittedQuery("B")
        yield()

        second.complete(RemoteDataResult.Success(results("B")))
        yield()
        first.complete(RemoteDataResult.Success(results("A")))
        yield()

        val content = owner.state as SearchSongRemoteState.Content
        assertEquals("B", content.query)
        assertEquals("B", content.results.songs.single().song.title)
    }

    @Test
    fun editingUiAfterCompletedQuery_doesNotDestroyRetainedRemoteState() = runBlocking {
        val repository = CountingRepository { RemoteDataResult.Success(results(it)) }
        val owner = owner(repository)
        val uiState = SearchUiState(initialQuery = "A")
        uiState.submitQuery()

        owner.ensureSubmittedQuery("A")
        yield()
        uiState.updateQuery("AB")

        assertEquals(SearchContentState.Suggestions, uiState.contentState)
        assertEquals(null, uiState.submittedQuery)
        val content = owner.state as SearchSongRemoteState.Content
        assertEquals("A", content.query)
        assertEquals(1, repository.count)
    }

    @Test
    fun sameQuerySamePreferenceDoesNotDuplicate_butBackendRevisionChangeStartsNewTypedRequestWithoutFallback() = runBlocking {
        val standardRepository = CountingRepository {
            RemoteDataResult.Success(canonicalResults("123", "standard"))
        }
        val liteRepository = CountingRepository {
            RemoteDataResult.Success(canonicalResults("456", "lite"))
        }
        val owner = SearchSongStateOwner(
            searchPort = SearchSongsPort(
                KugouRepositoryRegistry(
                    standardSearchRepository = standardRepository,
                    liteSearchRepository = liteRepository,
                ),
            ),
            requestScope = this,
        )
        val standard = SearchSubmittedOperation("Q", KugouBackend.STANDARD, 3L)

        owner.ensureSubmittedOperation(standard)
        yield()
        val standardContent = owner.state as SearchSongRemoteState.Content
        val standardEpoch = requireNotNull(standardContent.requestIdentity).requestEpoch
        val routedRow = requireNotNull(standardContent.routedResults).songs.single()
        assertEquals(KugouBackend.STANDARD, standardContent.routedResults.routeBinding.actualBackend)
        assertEquals(KugouRequestProfiles.STANDARD_MAIN_1005_20489.id, standardContent.routedResults.routeBinding.profileId)
        assertEquals(KugouBackendProvenance.Known(KugouBackend.STANDARD), routedRow.remoteBinding.provenance)
        assertEquals(KugouNativeIdentityRole.MIX_SONG_ID, routedRow.remoteBinding.nativeIdentity.role)

        owner.ensureSubmittedOperation(standard)
        yield()
        assertEquals(1, standardRepository.count)
        assertEquals(0, liteRepository.count)

        owner.ensureSubmittedOperation(
            SearchSubmittedOperation("Q", KugouBackend.LITE, 4L),
        )
        yield()

        val liteContent = owner.state as SearchSongRemoteState.Content
        val liteIdentity = requireNotNull(liteContent.requestIdentity)
        val liteRouted = requireNotNull(liteContent.routedResults)
        val liteRow = liteRouted.songs.single()
        assertEquals(KugouBackend.LITE, liteIdentity.requestedBackend)
        assertTrue(liteIdentity.requestEpoch > standardEpoch)
        assertEquals(KugouBackend.LITE, liteRouted.routeBinding.actualBackend)
        assertEquals(KugouRequestProfiles.ACCEPTED_LITE_SEARCH_3116_11520.id, liteRouted.routeBinding.profileId)
        assertEquals(KugouBackendProvenance.Known(KugouBackend.LITE), liteRow.remoteBinding.provenance)
        assertEquals(KugouNativeIdentityRole.MIX_SONG_ID, liteRow.remoteBinding.nativeIdentity.role)
        assertEquals("456", liteRow.remoteBinding.nativeIdentity.value)
        assertEquals(1, standardRepository.count)
        assertEquals(1, liteRepository.count)
    }

    @Test
    fun lateStandardResultCannotOverwriteNewLiteContentStateForSameQuery() = runBlocking {
        val pendingStandard = CompletableDeferred<RemoteDataResult<SearchSongResults>>()
        val standardRepository = CountingRepository { pendingStandard.await() }
        val liteRepository = CountingRepository {
            RemoteDataResult.Success(canonicalResults("456", "new-lite"))
        }
        val owner = SearchSongStateOwner(
            searchPort = SearchSongsPort(
                KugouRepositoryRegistry(
                    standardSearchRepository = standardRepository,
                    liteSearchRepository = liteRepository,
                ),
            ),
            requestScope = this,
        )

        owner.ensureSubmittedOperation(
            SearchSubmittedOperation("Q", KugouBackend.STANDARD, 10L),
        )
        yield()
        owner.ensureSubmittedOperation(
            SearchSubmittedOperation("Q", KugouBackend.LITE, 11L),
        )
        yield()
        val liteBeforeLateResult = owner.state as SearchSongRemoteState.Content
        assertEquals(KugouBackend.LITE, requireNotNull(liteBeforeLateResult.routedResults).routeBinding.actualBackend)

        pendingStandard.complete(RemoteDataResult.Success(canonicalResults("123", "old-standard")))
        yield()

        val current = owner.state as SearchSongRemoteState.Content
        assertEquals(KugouBackend.LITE, requireNotNull(current.routedResults).routeBinding.actualBackend)
        assertEquals("new-lite", current.results.songs.single().song.title)
        assertEquals(1, standardRepository.count)
        assertEquals(1, liteRepository.count)
    }

    @Test
    fun lateLiteResultCannotOverwriteNewStandardContentStateForSameQuery() = runBlocking {
        val pendingLite = CompletableDeferred<RemoteDataResult<SearchSongResults>>()
        val liteRepository = CountingRepository { pendingLite.await() }
        val standardRepository = CountingRepository {
            RemoteDataResult.Success(canonicalResults("123", "new-standard"))
        }
        val owner = SearchSongStateOwner(
            searchPort = SearchSongsPort(
                KugouRepositoryRegistry(
                    standardSearchRepository = standardRepository,
                    liteSearchRepository = liteRepository,
                ),
            ),
            requestScope = this,
        )

        owner.ensureSubmittedOperation(
            SearchSubmittedOperation("Q", KugouBackend.LITE, 20L),
        )
        yield()
        owner.ensureSubmittedOperation(
            SearchSubmittedOperation("Q", KugouBackend.STANDARD, 21L),
        )
        yield()
        val standardBeforeLateResult = owner.state as SearchSongRemoteState.Content
        assertEquals(
            KugouBackend.STANDARD,
            requireNotNull(standardBeforeLateResult.routedResults).routeBinding.actualBackend,
        )

        pendingLite.complete(RemoteDataResult.Success(canonicalResults("456", "old-lite")))
        yield()

        val current = owner.state as SearchSongRemoteState.Content
        assertEquals(KugouBackend.STANDARD, requireNotNull(current.routedResults).routeBinding.actualBackend)
        assertEquals("new-standard", current.results.songs.single().song.title)
        assertEquals(1, standardRepository.count)
        assertEquals(1, liteRepository.count)
    }

    @Test
    fun invalidationMakesSameOperationFresh_andRejectsLateContentEmptyAndError_forBothBackends() = runBlocking {
        KugouBackend.entries.forEach { backend ->
            val staleResults = listOf<RemoteDataResult<SearchSongResults>>(
                RemoteDataResult.Success(canonicalResults("123", "stale-content")),
                RemoteDataResult.Success(SearchSongResults.Empty),
                RemoteDataResult.Failure(RemoteDataError.Network),
            )
            staleResults.forEach { stale ->
                val old = CompletableDeferred<RemoteDataResult<SearchSongResults>>()
                val repository = CountingRepository {
                    if (count == 1) {
                        suspendCoroutine { continuation ->
                            old.invokeOnCompletion {
                                continuation.resume(stale)
                            }
                        }
                    }
                    else RemoteDataResult.Success(canonicalResults("456", "fresh"))
                }
                val owner = SearchSongStateOwner(
                    searchPort = SearchSongsPort(
                        KugouRepositoryRegistry(
                            standardSearchRepository = repository,
                            liteSearchRepository = repository,
                        ),
                    ),
                    requestScope = this,
                )
                val operation = SearchSubmittedOperation("Q", backend, 7L)
                owner.ensureSubmittedOperation(operation)
                yield()
                val oldEpoch = requireNotNull(owner.state.requestIdentity).requestEpoch

                owner.invalidateSubmittedOperation(operation)
                assertEquals(SearchSongRemoteState.Idle, owner.state)
                owner.ensureSubmittedOperation(operation)
                yield()

                val fresh = owner.state as SearchSongRemoteState.Content
                val freshIdentity = requireNotNull(fresh.requestIdentity)
                assertTrue(freshIdentity.requestEpoch > oldEpoch)
                assertEquals(2, repository.count)
                assertEquals("fresh", fresh.results.songs.single().song.title)

                old.complete(stale)
                yield()
                val afterLate = owner.state as SearchSongRemoteState.Content
                assertEquals(freshIdentity, afterLate.requestIdentity)
                assertEquals("fresh", afterLate.results.songs.single().song.title)
            }
        }
    }

    @Test
    fun invalidatingOldError_allowsSameOperationExplicitSubmission_forBothBackends() = runBlocking {
        KugouBackend.entries.forEach { backend ->
            val repository = CountingRepository {
                if (count == 1) RemoteDataResult.Failure(RemoteDataError.Network)
                else RemoteDataResult.Success(canonicalResults("456", "recovered"))
            }
            val owner = SearchSongStateOwner(
                searchPort = SearchSongsPort(
                    KugouRepositoryRegistry(
                        standardSearchRepository = repository,
                        liteSearchRepository = repository,
                    ),
                ),
                requestScope = this,
            )
            val operation = SearchSubmittedOperation("Q", backend, 7L)
            owner.ensureSubmittedOperation(operation)
            yield()
            val errorEpoch = requireNotNull(owner.state.requestIdentity).requestEpoch
            assertTrue(owner.state is SearchSongRemoteState.Error)

            owner.invalidateSubmittedOperation(operation)
            owner.ensureSubmittedOperation(operation)
            yield()

            val recovered = owner.state as SearchSongRemoteState.Content
            assertEquals("recovered", recovered.results.songs.single().song.title)
            assertTrue(requireNotNull(recovered.requestIdentity).requestEpoch > errorEpoch)
            assertEquals(2, repository.count)
        }
    }

    @Test
    fun missingSelectedLiteAdapter_isUnavailableAtOwner_andNeverCallsStandard() = runBlocking {
        val standardRepository = CountingRepository {
            RemoteDataResult.Success(canonicalResults("123", "must-not-run"))
        }
        val owner = SearchSongStateOwner(
            searchPort = SearchSongsPort(
                KugouRepositoryRegistry(
                    standardSearchRepository = standardRepository,
                    liteSearchRepository = null,
                ),
            ),
            requestScope = this,
        )

        owner.ensureSubmittedOperation(
            SearchSubmittedOperation("Q", KugouBackend.LITE, 9L),
        )
        yield()

        val unavailable = owner.state as SearchSongRemoteState.Unavailable
        assertEquals(KugouBackend.LITE, unavailable.requestIdentity.requestedBackend)
        assertEquals(9L, unavailable.requestIdentity.preferenceRevision)
        assertEquals(
            com.wenking.samoyedmusic.data.remote.kugou.KugouRouteUnavailableReason.RUNTIME_UNAVAILABLE,
            unavailable.route.reason,
        )
        assertEquals(0, standardRepository.count)
    }

    private fun CoroutineScope.owner(repository: SearchRepository): SearchSongStateOwner =
        SearchSongStateOwner(repository = repository, requestScope = this)

    private class CountingRepository(
        private val result: suspend CountingRepository.(String) -> RemoteDataResult<SearchSongResults>,
    ) : SearchRepository {
        val queries = mutableListOf<String>()
        val count: Int
            get() = queries.size

        override suspend fun searchSongs(query: String): RemoteDataResult<SearchSongResults> {
            queries += query
            return result(query)
        }
    }

    private fun results(title: String): SearchSongResults {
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
            songs = listOf(
                SearchSongResult(
                    id = song.id,
                    song = song,
                    albumTitle = null,
                    qualityLabel = null,
                    artworkIdentity = song.id,
                ),
            ),
        )
    }

    private fun canonicalResults(nativeId: String, title: String): SearchSongResults {
        val canonicalId = RemoteCatalogRef(
            RemoteCatalogProvider.Kugou,
            RemoteCatalogEntityKind.Song,
            nativeId,
        ).canonicalId()
        val song = Song(
            id = canonicalId,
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
            songs = listOf(
                SearchSongResult(
                    id = song.id,
                    song = song,
                    albumTitle = null,
                    qualityLabel = null,
                    artworkIdentity = song.id,
                ),
            ),
        )
    }
}
