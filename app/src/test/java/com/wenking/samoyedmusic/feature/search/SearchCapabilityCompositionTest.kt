package com.wenking.samoyedmusic.feature.search

import com.wenking.samoyedmusic.core.remote.KugouBackend
import com.wenking.samoyedmusic.core.remote.RemoteDataError
import com.wenking.samoyedmusic.core.remote.RemoteDataResult
import com.wenking.samoyedmusic.data.remote.kugou.KugouCapability
import com.wenking.samoyedmusic.data.remote.kugou.KugouRequestProfiles
import com.wenking.samoyedmusic.data.remote.kugou.KugouRouteOutcome
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SearchCapabilityCompositionTest {
    @Test
    fun defaultSearchRepository_usesRouterBackedStandardComposition_andPreservesOrigin() = runBlocking {
        val transport = CountingSearchRepository()
        val registry = KugouRepositoryRegistry(standardSearchRepository = transport)

        val repository = defaultSearchRepository(registry)
        val routed = repository as RoutedSearchRepository
        val execution = routed.searchSongsWithOrigin("hello")

        assertEquals(1, transport.calls)
        assertEquals(KugouCapability.SEARCH_SONGS, execution.binding.capability)
        assertEquals(KugouBackend.STANDARD, execution.binding.requestedBackend)
        assertEquals(KugouBackend.STANDARD, execution.binding.actualBackend)
        assertEquals(KugouRequestProfiles.STANDARD_MAIN_1005_20489.id, execution.binding.profileId)
        assertTrue(execution.result is RemoteDataResult.Success<*>)
    }

    @Test
    fun requestedLiteSearch_returnsTypedUnavailable_andCallsNoTransport() = runBlocking {
        val standard = CountingSearchRepository()
        val lite = CountingSearchRepository()
        val registry = KugouRepositoryRegistry(
            standardSearchRepository = standard,
            liteSearchRepository = lite,
        )

        val composition = composeSearchRepository(
            requestedBackend = KugouBackend.LITE,
            registry = registry,
        )
        val result = composition.repository.searchSongs("hello")

        assertTrue(composition.route is KugouRouteOutcome.Unavailable)
        val unavailable = composition.route as KugouRouteOutcome.Unavailable
        assertEquals(KugouBackend.LITE, unavailable.requestedBackend)
        assertEquals(KugouBackend.LITE, unavailable.selectedBackend)
        assertEquals(0, standard.calls)
        assertEquals(0, lite.calls)
        assertEquals(
            RemoteDataResult.Failure(RemoteDataError.Unknown("Kugou Search route unavailable: PROVIDER_EVIDENCE_UNAVAILABLE")),
            result,
        )
    }

    private class CountingSearchRepository : SearchRepository {
        var calls: Int = 0
            private set

        override suspend fun searchSongs(query: String): RemoteDataResult<SearchSongResults> {
            calls += 1
            return RemoteDataResult.Success(SearchSongResults.Empty)
        }
    }
}
