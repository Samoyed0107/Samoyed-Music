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
import com.wenking.samoyedmusic.data.remote.kugou.recognition.KugouRecognitionRemoteDataSource
import com.wenking.samoyedmusic.data.remote.kugou.recognition.RecognitionRemoteDataSource
import com.wenking.samoyedmusic.feature.search.remote.KugouLiteSearchRemoteDataSource
import com.wenking.samoyedmusic.feature.search.remote.defaultKugouSearchArtistRepository
import com.wenking.samoyedmusic.feature.search.remote.KugouSearchRemoteDataSource
import com.wenking.samoyedmusic.feature.search.remote.defaultKugouLiteAlbumSearchRepository
import com.wenking.samoyedmusic.feature.search.remote.defaultKugouLitePlaylistSearchRepository
import com.wenking.samoyedmusic.feature.search.remote.defaultKugouLiteVideoSearchRepository

/**
 * Internal composition table only. Feature/UI code receives [SearchRepository] rather than
 * querying this registry for arbitrary services.
 */
internal class KugouRepositoryRegistry(
    private val standardSearchRepository: SearchRepository = KugouSearchRemoteDataSource(),
    private val liteSearchRepository: SearchRepository? = KugouLiteSearchRemoteDataSource(),
    private val standardVideoSearchRepository: SearchVideoRepository = defaultSearchVideoRepository(),
    private val liteVideoSearchRepository: SearchVideoRepository? = defaultKugouLiteVideoSearchRepository(),
    private val standardAlbumSearchRepository: SearchAlbumRepository = defaultSearchAlbumRepository(),
    private val liteAlbumSearchRepository: SearchAlbumRepository? = defaultKugouLiteAlbumSearchRepository(),
    private val standardPlaylistSearchRepository: SearchPlaylistRepository = defaultSearchPlaylistRepository(),
    private val litePlaylistSearchRepository: SearchPlaylistRepository? = defaultKugouLitePlaylistSearchRepository(),
    private val standardArtistSearchRepository: SearchArtistRepository = defaultKugouSearchArtistRepository(KugouRequestProfiles.STANDARD_SEARCH_ARTISTS_1005_20489),
    private val liteArtistSearchRepository: SearchArtistRepository? = defaultKugouSearchArtistRepository(KugouRequestProfiles.LITE_SEARCH_ARTISTS_3116_11440),
    private val standardRecognitionRemote: RecognitionRemoteDataSource = KugouRecognitionRemoteDataSource(),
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
        providerEvidence = KugouProviderEvidenceEligibility.ACCEPTED,
        implementationStatus = KugouImplementationStatus.IMPLEMENTED,
        authenticationRequirement = KugouAuthenticationRequirement.ANONYMOUS,
        runtimeAvailability = KugouRuntimeAvailability.AVAILABLE,
        profileId = KugouRequestProfiles.ACCEPTED_LITE_SEARCH_3116_11520.id,
    )

    private val categorySearchRouteSpecs = mapOf(
        KugouCapability.SEARCH_ARTISTS to KugouCapabilityRouteSpec(
            KugouCapability.SEARCH_ARTISTS,
            KugouRoutingPolicy.PreferenceBasedNewOperation,
        ),
        KugouCapability.SEARCH_VIDEOS to KugouCapabilityRouteSpec(
            KugouCapability.SEARCH_VIDEOS,
            KugouRoutingPolicy.PreferenceBasedNewOperation,
        ),
        KugouCapability.SEARCH_ALBUMS to KugouCapabilityRouteSpec(
            KugouCapability.SEARCH_ALBUMS,
            KugouRoutingPolicy.PreferenceBasedNewOperation,
        ),
        KugouCapability.SEARCH_PUBLIC_PLAYLISTS to KugouCapabilityRouteSpec(
            KugouCapability.SEARCH_PUBLIC_PLAYLISTS,
            KugouRoutingPolicy.PreferenceBasedNewOperation,
        ),
    )

    private val categorySearchDescriptors = listOf(
        searchDescriptor(KugouCapability.SEARCH_ARTISTS, KugouBackend.STANDARD,
            KugouRequestProfiles.STANDARD_SEARCH_ARTISTS_1005_20489.id),
        searchDescriptor(KugouCapability.SEARCH_ARTISTS, KugouBackend.LITE,
            KugouRequestProfiles.LITE_SEARCH_ARTISTS_3116_11440.id),
        searchDescriptor(
            KugouCapability.SEARCH_VIDEOS,
            KugouBackend.STANDARD,
            KugouRequestProfiles.STANDARD_SEARCH_VIDEOS_1005_20489.id,
        ),
        searchDescriptor(
            KugouCapability.SEARCH_VIDEOS,
            KugouBackend.LITE,
            KugouRequestProfiles.ACCEPTED_LITE_SEARCH_VIDEOS_3116_11440.id,
        ),
        searchDescriptor(
            KugouCapability.SEARCH_ALBUMS,
            KugouBackend.STANDARD,
            KugouRequestProfiles.STANDARD_SEARCH_ALBUMS_1005_20489.id,
        ),
        searchDescriptor(
            KugouCapability.SEARCH_ALBUMS,
            KugouBackend.LITE,
            KugouRequestProfiles.ACCEPTED_LITE_SEARCH_ALBUMS_3116_201.id,
        ),
        searchDescriptor(
            KugouCapability.SEARCH_PUBLIC_PLAYLISTS,
            KugouBackend.STANDARD,
            KugouRequestProfiles.STANDARD_SEARCH_PUBLIC_PLAYLISTS_1005_20489.id,
        ),
        searchDescriptor(
            KugouCapability.SEARCH_PUBLIC_PLAYLISTS,
            KugouBackend.LITE,
            KugouRequestProfiles.ACCEPTED_LITE_SEARCH_PUBLIC_PLAYLISTS_3116_11440.id,
        ),
    ).associateBy { descriptor -> descriptor.capability to descriptor.backend }

    private val recognitionRouteSpec = KugouCapabilityRouteSpec(
        capability = KugouCapability.RECOGNIZE_AUDIO,
        routingPolicy = KugouRoutingPolicy.FixedBackend(KugouBackend.STANDARD),
    )

    private val standardRecognitionDescriptor = KugouCapabilityDescriptor(
        capability = KugouCapability.RECOGNIZE_AUDIO,
        backend = KugouBackend.STANDARD,
        providerEvidence = KugouProviderEvidenceEligibility.ACCEPTED,
        implementationStatus = KugouImplementationStatus.IMPLEMENTED,
        authenticationRequirement = KugouAuthenticationRequirement.ANONYMOUS,
        runtimeAvailability = KugouRuntimeAvailability.AVAILABLE,
        profileId = KugouRequestProfiles.ACCEPTED_RECOGNITION_STANDARD_1005_20489.id,
    )

    private val liteRecognitionDescriptor = KugouCapabilityDescriptor(
        capability = KugouCapability.RECOGNIZE_AUDIO,
        backend = KugouBackend.LITE,
        providerEvidence = KugouProviderEvidenceEligibility.ACCEPTED,
        implementationStatus = KugouImplementationStatus.NOT_IMPLEMENTED,
        authenticationRequirement = KugouAuthenticationRequirement.ANONYMOUS,
        runtimeAvailability = KugouRuntimeAvailability.UNAVAILABLE,
        profileId = KugouRequestProfiles.ACCEPTED_RECOGNITION_LITE_3116_11440.id,
    )

    override fun routeSpec(capability: KugouCapability): KugouCapabilityRouteSpec? = when (capability) {
        KugouCapability.SEARCH_SONGS -> searchRouteSpec
        KugouCapability.SEARCH_VIDEOS,
        KugouCapability.SEARCH_ALBUMS,
        KugouCapability.SEARCH_PUBLIC_PLAYLISTS,
        KugouCapability.SEARCH_ARTISTS -> categorySearchRouteSpecs[capability]
        KugouCapability.RECOGNIZE_AUDIO -> recognitionRouteSpec
        else -> null
    }

    override fun descriptor(
        capability: KugouCapability,
        backend: KugouBackend,
    ): KugouCapabilityDescriptor? = when (capability) {
        KugouCapability.SEARCH_SONGS -> when (backend) {
            KugouBackend.STANDARD -> standardSearchDescriptor.copy(
                runtimeAvailability = songRepositoryAvailability(backend),
            )
            KugouBackend.LITE -> liteSearchDescriptor.copy(
                runtimeAvailability = songRepositoryAvailability(backend),
            )
        }
        KugouCapability.SEARCH_VIDEOS,
        KugouCapability.SEARCH_ALBUMS,
        KugouCapability.SEARCH_PUBLIC_PLAYLISTS,
        KugouCapability.SEARCH_ARTISTS -> categorySearchDescriptors[capability to backend]
            ?.copy(
                runtimeAvailability = if (categoryRepositoryAvailable(capability, backend)) {
                    KugouRuntimeAvailability.AVAILABLE
                } else {
                    KugouRuntimeAvailability.UNAVAILABLE
                },
            )
        KugouCapability.RECOGNIZE_AUDIO -> when (backend) {
            KugouBackend.STANDARD -> standardRecognitionDescriptor
            KugouBackend.LITE -> liteRecognitionDescriptor
        }
        else -> null
    }

    fun searchSongsRepository(backend: KugouBackend): SearchRepository? = when (backend) {
        KugouBackend.STANDARD -> standardSearchRepository
        KugouBackend.LITE -> liteSearchRepository
    }

    fun searchVideosRepository(backend: KugouBackend): SearchVideoRepository? = when (backend) {
        KugouBackend.STANDARD -> standardVideoSearchRepository
        KugouBackend.LITE -> liteVideoSearchRepository
    }

    fun searchAlbumsRepository(backend: KugouBackend): SearchAlbumRepository? = when (backend) {
        KugouBackend.STANDARD -> standardAlbumSearchRepository
        KugouBackend.LITE -> liteAlbumSearchRepository
    }

    fun searchPlaylistsRepository(backend: KugouBackend): SearchPlaylistRepository? = when (backend) {
        KugouBackend.STANDARD -> standardPlaylistSearchRepository
        KugouBackend.LITE -> litePlaylistSearchRepository
    }

    fun searchArtistsRepository(backend: KugouBackend): SearchArtistRepository? = when (backend) {
        KugouBackend.STANDARD -> standardArtistSearchRepository
        KugouBackend.LITE -> liteArtistSearchRepository
    }

    fun recognitionRemoteDataSource(backend: KugouBackend): RecognitionRemoteDataSource? = when (backend) {
        KugouBackend.STANDARD -> standardRecognitionRemote
        KugouBackend.LITE -> null
    }

    private fun searchDescriptor(
        capability: KugouCapability,
        backend: KugouBackend,
        profileId: com.wenking.samoyedmusic.data.remote.kugou.KugouRequestProfileId,
    ) = KugouCapabilityDescriptor(
        capability = capability,
        backend = backend,
        providerEvidence = KugouProviderEvidenceEligibility.ACCEPTED,
        implementationStatus = KugouImplementationStatus.IMPLEMENTED,
        authenticationRequirement = KugouAuthenticationRequirement.ANONYMOUS,
        runtimeAvailability = KugouRuntimeAvailability.AVAILABLE,
        profileId = profileId,
    )

    private fun songRepositoryAvailability(backend: KugouBackend): KugouRuntimeAvailability =
        if (searchSongsRepository(backend) != null) {
            KugouRuntimeAvailability.AVAILABLE
        } else {
            KugouRuntimeAvailability.UNAVAILABLE
        }

    private fun categoryRepositoryAvailable(
        capability: KugouCapability,
        backend: KugouBackend,
    ): Boolean = when (capability) {
        KugouCapability.SEARCH_VIDEOS -> searchVideosRepository(backend) != null
        KugouCapability.SEARCH_ALBUMS -> searchAlbumsRepository(backend) != null
        KugouCapability.SEARCH_PUBLIC_PLAYLISTS -> searchPlaylistsRepository(backend) != null
        KugouCapability.SEARCH_ARTISTS -> searchArtistsRepository(backend) != null
        else -> false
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
        page: Int = 1,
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
                result = repository.searchSongs(query, page),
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

    override suspend fun searchSongs(query: String, page: Int): RemoteDataResult<SearchSongResults> =
        delegate.searchSongs(query, page)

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
