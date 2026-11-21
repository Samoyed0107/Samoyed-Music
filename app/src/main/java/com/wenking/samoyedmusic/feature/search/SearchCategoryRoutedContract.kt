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
import com.wenking.samoyedmusic.data.remote.kugou.KugouRequestProfileId
import com.wenking.samoyedmusic.feature.entitydetail.liteAlbumDetailRouteId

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

internal fun RoutedSearchAlbumResult.albumDetailRouteIdOrNull(): String? {
    if (remoteBinding.provenance.backendOrNull != routeBinding.actualBackend) return null
    if (remoteBinding.nativeIdentity.role != KugouNativeIdentityRole.ALBUM_ID) return null
    val nativeId = remoteBinding.nativeIdentity.value
    return when (routeBinding.actualBackend) {
        KugouBackend.LITE -> {
            if (result.id != nativeId) return null
            runCatching { liteAlbumDetailRouteId(nativeId) }.getOrNull()
        }
        KugouBackend.STANDARD -> {
            val ref = RemoteCatalogRef.parseCanonicalId(result.id) ?: return null
            if (
                ref.provider != RemoteCatalogProvider.Kugou ||
                ref.entityKind != RemoteCatalogEntityKind.Album ||
                ref.nativeId != nativeId
            ) null else result.id
        }
    }
}

internal fun RoutedSearchAlbumResults.albumDetailRouteIdFor(result: SearchAlbumResult): String? =
    albums.singleOrNull { row -> row.result.id == result.id }?.albumDetailRouteIdOrNull()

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

internal fun qualifiedSearchRowKey(
    category: SearchResultCategory,
    binding: KugouOperationRouteBinding,
    remoteBinding: KugouRemoteBinding,
): String = qualifiedSearchRowKey(
    category = category,
    backend = binding.actualBackend,
    nativeIdentity = remoteBinding.nativeIdentity,
    profileId = binding.profileId,
)

internal fun qualifiedSearchRowKey(
    category: SearchResultCategory,
    backend: KugouBackend,
    nativeIdentity: KugouNativeIdentity,
    profileId: KugouRequestProfileId,
): String = listOf(
    RemoteCatalogProvider.Kugou.name,
    backend.name,
    category.name,
    nativeIdentity.role.name,
    nativeIdentity.value,
    profileId.endpointFamily.name,
    profileId.contractRevision,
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
            KugouBackend.LITE -> when {
                result.playlist.id.startsWith("lite-public-search-specialid:") ->
                    result.playlist.id.removePrefix("lite-public-search-specialid:")
                        .also { require(it.isNotBlank() && result.detailActionEnabled) }
                result.playlist.id.startsWith("lite-public-search-gid:") ->
                    result.playlist.id.removePrefix("lite-public-search-gid:")
                        .also { require(it.isNotBlank() && !result.detailActionEnabled) }
                        .let { "gid:$it" }
                else -> error("Unsupported Lite Playlist search identity")
            }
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

internal data class RoutedSearchArtistResult(
    val result: SearchArtistResult,
    val routeBinding: KugouOperationRouteBinding,
    val remoteBinding: KugouRemoteBinding,
    val qualifiedRowKey: String,
)

internal fun qualifySearchArtistResults(
    results: SearchArtistResults,
    binding: KugouOperationRouteBinding,
): List<RoutedSearchArtistResult> = results.artists.map { result ->
    val ref = requireNotNull(RemoteCatalogRef.parseCanonicalId(result.artist.id))
    val remote = KugouRemoteBinding(
        KugouBackendProvenance.Known(binding.actualBackend),
        KugouNativeIdentity(KugouNativeIdentityRole.ARTIST_ID, ref.nativeId),
    )
    RoutedSearchArtistResult(result, binding, remote,
        qualifiedSearchRowKey(SearchResultCategory.Artists, binding, remote))
}
