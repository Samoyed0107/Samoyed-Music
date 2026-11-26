package com.wenking.samoyedmusic.feature.search

import com.wenking.samoyedmusic.core.remote.KugouBackend
import com.wenking.samoyedmusic.core.remote.RemoteDataError
import com.wenking.samoyedmusic.core.remote.RemoteDataResult
import com.wenking.samoyedmusic.data.remote.kugou.KugouCapability
import com.wenking.samoyedmusic.data.remote.kugou.KugouCapabilityRouter
import com.wenking.samoyedmusic.data.remote.kugou.KugouOperationRouteBinding
import com.wenking.samoyedmusic.data.remote.kugou.KugouRouteOutcome

internal sealed interface SearchCategoryPortResult<out T> {
    data class Routed<T>(
        val binding: KugouOperationRouteBinding,
        val result: RemoteDataResult<T>,
    ) : SearchCategoryPortResult<T>

    data class Unavailable(
        val route: KugouRouteOutcome.Unavailable,
    ) : SearchCategoryPortResult<Nothing>
}

private fun missingAdapter(binding: KugouOperationRouteBinding): RemoteDataResult.Failure =
    RemoteDataResult.Failure(
        RemoteDataError.Unknown(
            "Kugou Search route ready without category adapter for " +
                binding.capability + "/" + binding.actualBackend,
        ),
    )

internal class SearchVideosPort(
    private val registry: KugouRepositoryRegistry = KugouRepositoryRegistry(),
) {
    private val router = KugouCapabilityRouter(registry)

    suspend fun search(
        query: String,
        requestedBackend: KugouBackend,
        page: Int = 1,
    ): SearchCategoryPortResult<SearchVideoResults> =
        when (val route = router.route(KugouCapability.SEARCH_VIDEOS, requestedBackend)) {
            is KugouRouteOutcome.Unavailable -> SearchCategoryPortResult.Unavailable(route)
            is KugouRouteOutcome.Ready -> SearchCategoryPortResult.Routed(
                binding = route.binding,
                result = registry.searchVideosRepository(route.binding.actualBackend)
                    ?.searchVideos(query, page)
                    ?: missingAdapter(route.binding),
            )
        }
}

internal class SearchAlbumsPort(
    private val registry: KugouRepositoryRegistry = KugouRepositoryRegistry(),
) {
    private val router = KugouCapabilityRouter(registry)

    suspend fun search(
        query: String,
        requestedBackend: KugouBackend,
        page: Int = 1,
    ): SearchCategoryPortResult<SearchAlbumResults> =
        when (val route = router.route(KugouCapability.SEARCH_ALBUMS, requestedBackend)) {
            is KugouRouteOutcome.Unavailable -> SearchCategoryPortResult.Unavailable(route)
            is KugouRouteOutcome.Ready -> SearchCategoryPortResult.Routed(
                binding = route.binding,
                result = registry.searchAlbumsRepository(route.binding.actualBackend)
                    ?.searchAlbums(query, page)
                    ?: missingAdapter(route.binding),
            )
        }
}

internal class SearchPlaylistsPort(
    private val registry: KugouRepositoryRegistry = KugouRepositoryRegistry(),
) {
    private val router = KugouCapabilityRouter(registry)

    suspend fun search(
        query: String,
        requestedBackend: KugouBackend,
        page: Int = 1,
    ): SearchCategoryPortResult<SearchPlaylistResults> =
        when (val route = router.route(KugouCapability.SEARCH_PUBLIC_PLAYLISTS, requestedBackend)) {
            is KugouRouteOutcome.Unavailable -> SearchCategoryPortResult.Unavailable(route)
            is KugouRouteOutcome.Ready -> SearchCategoryPortResult.Routed(
                binding = route.binding,
                result = registry.searchPlaylistsRepository(route.binding.actualBackend)
                    ?.searchPlaylists(query, page)
                    ?: missingAdapter(route.binding),
            )
        }
}

internal fun defaultSearchVideosPort(): SearchVideosPort = SearchVideosPort()
internal fun defaultSearchAlbumsPort(): SearchAlbumsPort = SearchAlbumsPort()
internal fun defaultSearchPlaylistsPort(): SearchPlaylistsPort = SearchPlaylistsPort()

internal class SearchArtistsPort(
    private val registry: KugouRepositoryRegistry = KugouRepositoryRegistry(),
) {
    private val router = KugouCapabilityRouter(registry)

    suspend fun search(query: String, requestedBackend: KugouBackend, page: Int = 1): SearchCategoryPortResult<SearchArtistResults> =
        when (val route = router.route(KugouCapability.SEARCH_ARTISTS, requestedBackend)) {
            is KugouRouteOutcome.Unavailable -> SearchCategoryPortResult.Unavailable(route)
            is KugouRouteOutcome.Ready -> SearchCategoryPortResult.Routed(
                binding = route.binding,
                result = registry.searchArtistsRepository(route.binding.actualBackend)
                    ?.searchArtists(query, page) ?: missingAdapter(route.binding),
            )
        }
}
