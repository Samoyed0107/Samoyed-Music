package com.wenking.samoyedmusic.feature.search

import com.wenking.samoyedmusic.core.model.RemoteCatalogEntityKind
import com.wenking.samoyedmusic.core.model.RemoteCatalogProvider
import com.wenking.samoyedmusic.core.model.RemoteCatalogRef
import com.wenking.samoyedmusic.core.remote.KugouBackend
import com.wenking.samoyedmusic.core.remote.KugouBackendProvenance
import com.wenking.samoyedmusic.core.remote.KugouNativeIdentity
import com.wenking.samoyedmusic.core.remote.KugouNativeIdentityRole
import com.wenking.samoyedmusic.core.remote.KugouRemoteBinding
import com.wenking.samoyedmusic.data.remote.kugou.KugouOperationRouteBinding

internal data class SearchCategoryRequestIdentity(
    val submittedOperation: SearchSubmittedOperation,
    val category: SearchResultCategory,
    val requestEpoch: Long,
    val routeBinding: KugouOperationRouteBinding? = null,
) {
    val query: String get() = submittedOperation.query

    fun matches(operation: SearchSubmittedOperation, expectedCategory: SearchResultCategory): Boolean =
        submittedOperation == operation && category == expectedCategory
}

internal data class RoutedSearchVideoResult(
    val result: SearchVideoResult,
    val routeBinding: KugouOperationRouteBinding,
    val remoteBinding: KugouRemoteBinding,
    val qualifiedRowKey: String,
)

internal data class RoutedSearchVideoResults(
    val totalCount: Int,
    val videos: List<RoutedSearchVideoResult>,
    val routeBinding: KugouOperationRouteBinding,
) {
    val unqualifiedResults: SearchVideoResults
        get() = SearchVideoResults(totalCount, videos.map(RoutedSearchVideoResult::result))
}

internal data class RoutedSearchAlbumResult(
    val result: SearchAlbumResult,
    val routeBinding: KugouOperationRouteBinding,
    val remoteBinding: KugouRemoteBinding,
    val qualifiedRowKey: String,
)

internal data class RoutedSearchAlbumResults(
    val totalCount: Int,
    val albums: List<RoutedSearchAlbumResult>,
    val routeBinding: KugouOperationRouteBinding,
) {
    val unqualifiedResults: SearchAlbumResults
        get() = SearchAlbumResults(totalCount, albums.map(RoutedSearchAlbumResult::result))
}

internal data class RoutedSearchPlaylistResult(
    val result: SearchPlaylistResult,
    val routeBinding: KugouOperationRouteBinding,
    val remoteBinding: KugouRemoteBinding,
    val qualifiedRowKey: String,
)

internal data class RoutedSearchPlaylistResults(
    val totalCount: Int,
    val playlists: List<RoutedSearchPlaylistResult>,
    val routeBinding: KugouOperationRouteBinding,
) {
    val unqualifiedResults: SearchPlaylistResults
        get() = SearchPlaylistResults(totalCount, playlists.map(RoutedSearchPlaylistResult::result))
}

private fun qualifiedSearchRowKey(
    category: SearchResultCategory,
    binding: KugouOperationRouteBinding,
    remoteBinding: KugouRemoteBinding,
): String = listOf(
    RemoteCatalogProvider.Kugou.name,
    binding.actualBackend.name,
    category.name,
    remoteBinding.nativeIdentity.role.name,
    remoteBinding.nativeIdentity.value,
    binding.profileId.endpointFamily.name,
    binding.profileId.contractRevision,
).joinToString("|")

internal fun qualifySearchVideoResults(
    results: SearchVideoResults,
    binding: KugouOperationRouteBinding,
): RoutedSearchVideoResults {
    val rows = results.videos.map { result ->
        val ref = result.video.remoteRef
        require(ref.provider == RemoteCatalogProvider.Kugou && ref.entityKind == RemoteCatalogEntityKind.Video)
        val remote = KugouRemoteBinding(
            KugouBackendProvenance.Known(binding.actualBackend),
            KugouNativeIdentity(KugouNativeIdentityRole.VIDEO_ID, ref.nativeId),
        )
        RoutedSearchVideoResult(
            result,
            binding,
            remote,
            qualifiedSearchRowKey(SearchResultCategory.Videos, binding, remote),
        )
    }
    return RoutedSearchVideoResults(results.totalCount, rows, binding)
}

internal fun qualifySearchAlbumResults(
    results: SearchAlbumResults,
    binding: KugouOperationRouteBinding,
): RoutedSearchAlbumResults {
    val rows = results.albums.map { result ->
        val nativeId = when (binding.actualBackend) {
            KugouBackend.LITE -> result.id
            KugouBackend.STANDARD -> {
                val ref = RemoteCatalogRef.parseCanonicalId(result.id)
                require(
                    ref != null &&
                        ref.provider == RemoteCatalogProvider.Kugou &&
                        ref.entityKind == RemoteCatalogEntityKind.Album,
                )
                ref.nativeId
            }
        }
        val remote = KugouRemoteBinding(
            KugouBackendProvenance.Known(binding.actualBackend),
            KugouNativeIdentity(KugouNativeIdentityRole.ALBUM_ID, nativeId),
        )
        RoutedSearchAlbumResult(
            result,
            binding,
            remote,
            qualifiedSearchRowKey(SearchResultCategory.Albums, binding, remote),
        )
    }
    return RoutedSearchAlbumResults(results.totalCount, rows, binding)
}

internal fun qualifySearchPlaylistResults(
    results: SearchPlaylistResults,
    binding: KugouOperationRouteBinding,
): RoutedSearchPlaylistResults {
    val rows = results.playlists.map { result ->
        val nativeId = when (binding.actualBackend) {
            KugouBackend.LITE -> result.playlist.id.removePrefix("lite-public-search-specialid:")
                .also { require(it != result.playlist.id && it.isNotBlank()) }
            KugouBackend.STANDARD -> {
                val ref = RemoteCatalogRef.parseCanonicalId(result.playlist.id)
                require(
                    ref != null &&
                        ref.provider == RemoteCatalogProvider.Kugou &&
                        ref.entityKind == RemoteCatalogEntityKind.Playlist,
                )
                ref.nativeId
            }
        }
        val remote = KugouRemoteBinding(
            KugouBackendProvenance.Known(binding.actualBackend),
            KugouNativeIdentity(KugouNativeIdentityRole.PLAYLIST_ID, nativeId),
        )
        RoutedSearchPlaylistResult(
            result,
            binding,
            remote,
            qualifiedSearchRowKey(SearchResultCategory.Playlists, binding, remote),
        )
    }
    return RoutedSearchPlaylistResults(results.totalCount, rows, binding)
}
