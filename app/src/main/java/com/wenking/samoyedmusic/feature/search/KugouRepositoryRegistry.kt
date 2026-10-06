package com.wenking.samoyedmusic.feature.search

import com.wenking.samoyedmusic.core.remote.KugouBackend
import com.wenking.samoyedmusic.core.remote.RemoteDataError
import com.wenking.samoyedmusic.core.remote.RemoteDataResult
import com.wenking.samoyedmusic.data.remote.kugou.KugouAuthenticationRequirement
import com.wenking.samoyedmusic.data.remote.kugou.KugouCapability
import com.wenking.samoyedmusic.data.remote.kugou.KugouCapabilityDescriptor
import com.wenking.samoyedmusic.data.remote.kugou.KugouCapabilityRegistry
import com.wenking.samoyedmusic.data.remote.kugou.KugouCapabilityRouteSpec
import com.wenking.samoyedmusic.data.remote.kugou.KugouCapabilityRouter
import com.wenking.samoyedmusic.data.remote.kugou.KugouImplementationStatus
import com.wenking.samoyedmusic.data.remote.kugou.KugouOperationRouteBinding
import com.wenking.samoyedmusic.data.remote.kugou.KugouProviderEvidenceEligibility
import com.wenking.samoyedmusic.data.remote.kugou.KugouRequestProfiles
import com.wenking.samoyedmusic.data.remote.kugou.KugouRouteOutcome
import com.wenking.samoyedmusic.data.remote.kugou.KugouRoutingPolicy
import com.wenking.samoyedmusic.data.remote.kugou.KugouRuntimeAvailability
import com.wenking.samoyedmusic.feature.search.remote.KugouSearchRemoteDataSource

/**
 * Internal composition table only. Feature/UI code receives [SearchRepository] rather than
 * querying this registry for arbitrary services.
 */
internal class KugouRepositoryRegistry(
    private val standardSearchRepository: SearchRepository = KugouSearchRemoteDataSource(),
    private val liteSearchRepository: SearchRepository? = null,
) : KugouCapabilityRegistry {
    private val searchRouteSpec = KugouCapabilityRouteSpec(
        capability = KugouCapability.SEARCH_SONGS,
        routingPolicy = KugouRoutingPolicy.PreferenceBasedNewOperation,
    )

    private val standardSearchDescriptor = KugouCapabilityDescriptor(
        capability = KugouCapability.SEARCH_SONGS,
        backend = KugouBackend.STANDARD,
        providerEvidence = KugouProviderEvidenceEligibility.ACCEPTED,
        implementationStatus = KugouImplementationStatus.IMPLEMENTED,
        authenticationRequirement = KugouAuthenticationRequirement.ANONYMOUS,
        runtimeAvailability = KugouRuntimeAvailability.AVAILABLE,
        profileId = KugouRequestProfiles.STANDARD_MAIN_1005_20489.id,
    )

    private val liteSearchDescriptor = KugouCapabilityDescriptor(
        capability = KugouCapability.SEARCH_SONGS,
        backend = KugouBackend.LITE,
        providerEvidence = KugouProviderEvidenceEligibility.UNAVAILABLE,
        implementationStatus = KugouImplementationStatus.NOT_IMPLEMENTED,
        authenticationRequirement = KugouAuthenticationRequirement.UNRESOLVED,
        runtimeAvailability = KugouRuntimeAvailability.UNAVAILABLE,
        profileId = null,
    )

    override fun routeSpec(capability: KugouCapability): KugouCapabilityRouteSpec? =
        if (capability == KugouCapability.SEARCH_SONGS) searchRouteSpec else null

    override fun descriptor(
        capability: KugouCapability,
        backend: KugouBackend,
    ): KugouCapabilityDescriptor? = when {
        capability != KugouCapability.SEARCH_SONGS -> null
        backend == KugouBackend.STANDARD -> standardSearchDescriptor
        backend == KugouBackend.LITE -> liteSearchDescriptor
        else -> null
    }

    fun searchSongsRepository(backend: KugouBackend): SearchRepository? = when (backend) {
        KugouBackend.STANDARD -> standardSearchRepository
        KugouBackend.LITE -> liteSearchRepository
    }
}

internal data class SearchRepositoryComposition(
    val route: KugouRouteOutcome,
    val repository: SearchRepository,
)

internal data class RoutedSearchExecution(
    val binding: KugouOperationRouteBinding,
    val result: RemoteDataResult<SearchSongResults>,
)

internal sealed interface SearchSongsPortResult {
    data class Routed(
        val binding: KugouOperationRouteBinding,
        val result: RemoteDataResult<SearchSongResults>,
    ) : SearchSongsPortResult

    data class Unavailable(
        val route: KugouRouteOutcome.Unavailable,
    ) : SearchSongsPortResult
}

internal class SearchSongsPort(
    private val registry: KugouRepositoryRegistry = KugouRepositoryRegistry(),
) {
    private val router = KugouCapabilityRouter(registry)

    suspend fun search(
        query: String,
        requestedBackend: KugouBackend,
    ): SearchSongsPortResult = when (
        val route = router.route(
            capability = KugouCapability.SEARCH_SONGS,
            requestedBackend = requestedBackend,
        )
    ) {
        is KugouRouteOutcome.Unavailable -> SearchSongsPortResult.Unavailable(route)
        is KugouRouteOutcome.Ready -> {
            val repository = registry.searchSongsRepository(route.binding.actualBackend)
                ?: return SearchSongsPortResult.Routed(
                    binding = route.binding,
                    result = RemoteDataResult.Failure(
                        RemoteDataError.Unknown(
                            "Kugou Search route ready without adapter for ${route.binding.actualBackend}",
                        ),
                    ),
                )
            SearchSongsPortResult.Routed(
                binding = route.binding,
                result = repository.searchSongs(query),
            )
        }
    }
}

internal fun defaultSearchSongsPort(): SearchSongsPort = SearchSongsPort()

internal class RoutedSearchRepository(
    val binding: KugouOperationRouteBinding,
    private val delegate: SearchRepository,
) : SearchRepository {
    override suspend fun searchSongs(query: String): RemoteDataResult<SearchSongResults> =
        searchSongsWithOrigin(query).result

    suspend fun searchSongsWithOrigin(query: String): RoutedSearchExecution =
        RoutedSearchExecution(
            binding = binding,
            result = delegate.searchSongs(query),
        )
}

internal fun composeSearchRepository(
    requestedBackend: KugouBackend,
    registry: KugouRepositoryRegistry = KugouRepositoryRegistry(),
): SearchRepositoryComposition {
    val route = KugouCapabilityRouter(registry).route(
        capability = KugouCapability.SEARCH_SONGS,
        requestedBackend = requestedBackend,
    )
    val repository = when (route) {
        is KugouRouteOutcome.Ready -> {
            val delegate = registry.searchSongsRepository(route.binding.actualBackend)
            if (delegate != null) {
                RoutedSearchRepository(
                    binding = route.binding,
                    delegate = delegate,
                )
            } else {
                UnavailableSearchRepository(
                    reason = "Kugou Search route unavailable: adapter missing for ${route.binding.actualBackend}",
                )
            }
        }
        is KugouRouteOutcome.Unavailable -> UnavailableSearchRepository(
            reason = "Kugou Search route unavailable: ${route.reason}",
        )
    }
    return SearchRepositoryComposition(route = route, repository = repository)
}

private class UnavailableSearchRepository(
    private val reason: String,
) : SearchRepository {
    override suspend fun searchSongs(query: String): RemoteDataResult<SearchSongResults> =
        RemoteDataResult.Failure(RemoteDataError.Unknown(reason))
}
