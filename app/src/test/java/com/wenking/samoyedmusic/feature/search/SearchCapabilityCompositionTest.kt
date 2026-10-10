package com.wenking.samoyedmusic.feature.search

import com.wenking.samoyedmusic.core.remote.KugouBackend
import com.wenking.samoyedmusic.core.remote.RemoteDataError
import com.wenking.samoyedmusic.core.remote.RemoteDataResult
import com.wenking.samoyedmusic.data.remote.kugou.KugouAuthenticationRequirement
import com.wenking.samoyedmusic.data.remote.kugou.KugouCapability
import com.wenking.samoyedmusic.data.remote.kugou.KugouImplementationStatus
import com.wenking.samoyedmusic.data.remote.kugou.KugouProviderEvidenceEligibility
import com.wenking.samoyedmusic.data.remote.kugou.KugouRequestProfiles
import com.wenking.samoyedmusic.data.remote.kugou.KugouRouteOutcome
import com.wenking.samoyedmusic.data.remote.kugou.KugouRouteUnavailableReason
import com.wenking.samoyedmusic.data.remote.kugou.KugouRuntimeAvailability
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
    fun requestedLiteSearch_routesOnlyToLiteAdapter_withAcceptedProfile() = runBlocking {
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

        assertTrue(composition.route is KugouRouteOutcome.Ready)
        val ready = composition.route as KugouRouteOutcome.Ready
        assertEquals(KugouBackend.LITE, ready.binding.requestedBackend)
        assertEquals(KugouBackend.LITE, ready.binding.actualBackend)
        assertEquals(KugouRequestProfiles.ACCEPTED_LITE_SEARCH_3116_11520.id, ready.binding.profileId)
        val descriptor = requireNotNull(registry.descriptor(KugouCapability.SEARCH_SONGS, KugouBackend.LITE))
        assertEquals(KugouProviderEvidenceEligibility.ACCEPTED, descriptor.providerEvidence)
        assertEquals(KugouImplementationStatus.IMPLEMENTED, descriptor.implementationStatus)
        assertEquals(KugouAuthenticationRequirement.ANONYMOUS, descriptor.authenticationRequirement)
        assertEquals(KugouRuntimeAvailability.AVAILABLE, descriptor.runtimeAvailability)
        assertEquals(0, standard.calls)
        assertEquals(1, lite.calls)
        assertTrue(result is RemoteDataResult.Success<*>)
    }

    @Test
    fun requestedLiteFailure_neverFallsBackToStandard() = runBlocking {
        val standard = CountingSearchRepository()
        val liteFailure = RemoteDataResult.Failure(RemoteDataError.ProviderFailure(152, "rejected"))
        val lite = CountingSearchRepository(liteFailure)
        val registry = KugouRepositoryRegistry(
            standardSearchRepository = standard,
            liteSearchRepository = lite,
        )

        val result = composeSearchRepository(
            requestedBackend = KugouBackend.LITE,
            registry = registry,
        ).repository.searchSongs("hello")

        assertEquals(liteFailure, result)
        assertEquals(0, standard.calls)
        assertEquals(1, lite.calls)
    }

    @Test
    fun missingLiteSongAdapter_isRuntimeUnavailable_andNeverFallsBackToStandard() = runBlocking {
        val standard = CountingSearchRepository()
        val registry = KugouRepositoryRegistry(
            standardSearchRepository = standard,
            liteSearchRepository = null,
        )

        val descriptor = requireNotNull(registry.descriptor(KugouCapability.SEARCH_SONGS, KugouBackend.LITE))
        assertEquals(KugouRuntimeAvailability.UNAVAILABLE, descriptor.runtimeAvailability)

        val portResult = SearchSongsPort(registry).search("hello", KugouBackend.LITE)
        assertTrue(portResult is SearchSongsPortResult.Unavailable)
        val unavailable = (portResult as SearchSongsPortResult.Unavailable).route
        assertEquals(KugouRouteUnavailableReason.RUNTIME_UNAVAILABLE, unavailable.reason)
        assertEquals(KugouBackend.LITE, unavailable.requestedBackend)
        assertEquals(0, standard.calls)

        val composition = composeSearchRepository(KugouBackend.LITE, registry)
        assertTrue(composition.route is KugouRouteOutcome.Unavailable)
        assertEquals(
            KugouRouteUnavailableReason.RUNTIME_UNAVAILABLE,
            (composition.route as KugouRouteOutcome.Unavailable).reason,
        )
        assertEquals(0, standard.calls)
    }

    private class CountingSearchRepository(
        private val result: RemoteDataResult<SearchSongResults> = RemoteDataResult.Success(SearchSongResults.Empty),
    ) : SearchRepository {
        var calls: Int = 0
            private set

        override suspend fun searchSongs(query: String): RemoteDataResult<SearchSongResults> {
            calls += 1
            return result
        }
    }
}
