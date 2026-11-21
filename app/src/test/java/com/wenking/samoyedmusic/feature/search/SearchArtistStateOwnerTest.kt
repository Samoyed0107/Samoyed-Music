package com.wenking.samoyedmusic.feature.search

import androidx.lifecycle.*
import com.wenking.samoyedmusic.core.model.*
import com.wenking.samoyedmusic.core.remote.*
import com.wenking.samoyedmusic.data.remote.kugou.*
import kotlinx.coroutines.*
import org.junit.Assert.*
import org.junit.Test

class SearchArtistStateOwnerTest {
    private fun operation(query: String = "Q", backend: KugouBackend = KugouBackend.LITE, revision: Long = 1) =
        SearchSubmittedOperation(query, backend, revision)
    private fun page(page: Int, vararg ids: String, total: Int = 90, rawCount: Int = 30) = SearchArtistResults(
        ids.map { SearchArtistResult(ArtistRef(RemoteCatalogRef(RemoteCatalogProvider.Kugou, RemoteCatalogEntityKind.Artist, it).canonicalId(), "Artist $it")) },
        total, page, 30, rawCount,
    )

    @Test fun lazyLoadReusePaginationAndSamePageRetryKeepRawWindow() = runBlocking {
        val calls = mutableListOf<Int>()
        var failAppend = true
        val repository = SearchArtistRepository { _, number ->
            calls += number
            when {
                number == 1 -> RemoteDataResult.Success(page(1, "1", "2"))
                failAppend -> RemoteDataResult.Failure(RemoteDataError.Timeout)
                number == 2 -> RemoteDataResult.Success(page(2, "2", "3"))
                else -> RemoteDataResult.Success(page(3, "3", "4"))
            }
        }
        val owner = SearchArtistStateOwner(SearchArtistsPort(KugouRepositoryRegistry(
            standardArtistSearchRepository = repository, liteArtistSearchRepository = repository,
        )), this)
        val op = operation()
        owner.acceptSubmittedOperation(op)
        assertTrue(calls.isEmpty())
        owner.ensureSubmittedOperation(op); owner.ensureSubmittedOperation(op)
        yield()
        owner.ensureSubmittedOperation(op)
        assertEquals(listOf(1), calls)
        owner.loadMoreSubmittedOperation(op); owner.loadMoreSubmittedOperation(op)
        yield()
        var content = owner.state as SearchArtistRemoteState.Content
        assertEquals(2, content.results.artists.size)
        assertEquals(2, content.pagination.nextPage)
        assertEquals(RemoteDataError.Timeout, content.pagination.appendError)
        failAppend = false
        owner.loadMoreSubmittedOperation(op); yield()
        content = owner.state as SearchArtistRemoteState.Content
        assertEquals(3, content.pagination.nextPage)
        assertEquals(3, content.results.artists.size)
        assertTrue(content.pagination.hasMore)
        owner.loadMoreSubmittedOperation(op); yield()
        content = owner.state as SearchArtistRemoteState.Content
        assertFalse(content.pagination.hasMore)
        assertEquals(SearchPaginationEndReason.NoMoreAvailable, content.pagination.endReason)
        assertEquals(4, content.results.artists.size)
        assertEquals(listOf(1, 2, 2, 3), calls)
        assertEquals(KugouBackend.LITE, content.rows.first().remoteBinding.provenance.backendOrNull)
        assertEquals(KugouNativeIdentityRole.ARTIST_ID, content.rows.first().remoteBinding.nativeIdentity.role)
    }

    @Test fun lateNonCooperativeOldQueryBackendAndRevisionResponsesCannotOverwrite() = runBlocking {
        for (next in listOf(operation("R"), operation(backend = KugouBackend.STANDARD), operation(revision = 2))) {
            val deferred = CompletableDeferred<RemoteDataResult<SearchArtistResults>>()
            var count = 0
            val repository = SearchArtistRepository { _, _ ->
                count++
                if (count == 1) withContext(NonCancellable) { deferred.await() }
                else RemoteDataResult.Success(page(1, "999", total = 1, rawCount = 1))
            }
            val owner = SearchArtistStateOwner(SearchArtistsPort(KugouRepositoryRegistry(
                standardArtistSearchRepository = repository, liteArtistSearchRepository = repository,
            )), this)
            owner.ensureSubmittedOperation(operation()); yield()
            owner.acceptSubmittedOperation(next)
            owner.ensureSubmittedOperation(next); yield()
            deferred.complete(RemoteDataResult.Success(page(1, "3520"))); yield(); yield()
            val content = owner.state as SearchArtistRemoteState.Content
            assertEquals(next, content.requestIdentity.submittedOperation)
            assertEquals("Artist 999", content.results.artists.single().artist.name)
        }
    }

    @Test fun retainedDestinationStoreRestoresLoadedPagesWithoutAnotherRequest() = runBlocking {
        var calls = 0
        val repository = SearchArtistRepository { _, number -> calls++; RemoteDataResult.Success(page(number, "$number")) }
        val store = ViewModelStore()
        val factory = object : ViewModelProvider.Factory {
            @Suppress("UNCHECKED_CAST")
            override fun <T : ViewModel> create(modelClass: Class<T>): T = SearchArtistStateOwner(
                SearchArtistsPort(KugouRepositoryRegistry(standardArtistSearchRepository = repository, liteArtistSearchRepository = repository)), this@runBlocking,
            ) as T
        }
        val first = ViewModelProvider(store, factory)[SearchArtistStateOwner::class.java]
        first.ensureSubmittedOperation(operation()); yield()
        first.loadMoreSubmittedOperation(operation()); yield()
        val returned = ViewModelProvider(store, factory)[SearchArtistStateOwner::class.java]
        returned.ensureSubmittedOperation(operation()); yield()
        assertSame(first, returned)
        assertEquals(2, calls)
        assertEquals(2, (returned.state as SearchArtistRemoteState.Content).results.artists.size)
        store.clear()
    }

    @Test fun backendRebindPreservesQueryAndArtistsTab() {
        val state = SearchUiState()
        state.submitQuery("周")
        state.selectResultCategory(SearchResultCategory.Artists, enabledSearchResultCategories)
        state.rebindBackend(KugouBackendPreferenceState(KugouBackend.LITE, 9))
        assertEquals("周", state.query)
        assertEquals(SearchResultCategory.Artists, state.selectedResultCategory)
        assertEquals(SearchSubmittedOperation("周", KugouBackend.LITE, 9), state.submittedOperation)
    }

    @Test fun firstPageFailureRetriesAndRealEmptyIsNotError() = runBlocking {
        var calls = 0
        val repository = SearchArtistRepository { _, _ ->
            calls++
            if (calls == 1) RemoteDataResult.Failure(RemoteDataError.Network)
            else RemoteDataResult.Success(page(1, total = 0, rawCount = 0))
        }
        val owner = SearchArtistStateOwner(SearchArtistsPort(KugouRepositoryRegistry(
            standardArtistSearchRepository = repository, liteArtistSearchRepository = repository,
        )), this)
        owner.ensureSubmittedOperation(operation()); yield()
        assertEquals(RemoteDataError.Network, (owner.state as SearchArtistRemoteState.Error).error)
        owner.ensureSubmittedOperation(operation()); yield()
        assertEquals(1, calls)
        owner.retrySubmittedOperation(operation()); yield()
        assertTrue(owner.state is SearchArtistRemoteState.Empty)
        assertEquals(2, calls)
    }

    @Test fun emptyAppendTerminatesAndClientCapIsReportedHonestly() = runBlocking {
        for (emptyAppend in listOf(true, false)) {
            var calls = 0
            val repository = SearchArtistRepository { _, number ->
                calls++
                RemoteDataResult.Success(if (emptyAppend && number == 2) {
                    page(number, total = 9000, rawCount = 0)
                } else page(number, "$number", total = 9000))
            }
            val owner = SearchArtistStateOwner(SearchArtistsPort(KugouRepositoryRegistry(
                standardArtistSearchRepository = repository, liteArtistSearchRepository = repository,
            )), this)
            owner.ensureSubmittedOperation(operation()); yield()
            repeat(if (emptyAppend) 1 else 49) { owner.loadMoreSubmittedOperation(operation()); yield() }
            val content = owner.state as SearchArtistRemoteState.Content
            assertFalse(content.pagination.hasMore)
            assertEquals(if (emptyAppend) SearchPaginationEndReason.NoMoreAvailable else SearchPaginationEndReason.ClientPageLimit, content.pagination.endReason)
            owner.loadMoreSubmittedOperation(operation()); yield()
            assertEquals(if (emptyAppend) 2 else 50, calls)
        }
    }

    @Test fun oldAppendCannotReplaceNewBackendFirstPage() = runBlocking {
        val oldAppend = CompletableDeferred<RemoteDataResult<SearchArtistResults>>()
        val lite = SearchArtistRepository { _, number ->
            if (number == 1) RemoteDataResult.Success(page(1, "1"))
            else withContext(NonCancellable) { oldAppend.await() }
        }
        val standard = SearchArtistRepository { _, _ -> RemoteDataResult.Success(page(1, "999")) }
        val owner = SearchArtistStateOwner(SearchArtistsPort(KugouRepositoryRegistry(
            standardArtistSearchRepository = standard, liteArtistSearchRepository = lite,
        )), this)
        owner.ensureSubmittedOperation(operation()); yield()
        owner.loadMoreSubmittedOperation(operation()); yield()
        owner.ensureSubmittedOperation(operation(backend = KugouBackend.STANDARD)); yield()
        oldAppend.complete(RemoteDataResult.Success(page(2, "2"))); yield(); yield()
        assertEquals("Artist 999", (owner.state as SearchArtistRemoteState.Content).results.artists.single().artist.name)
    }
}
