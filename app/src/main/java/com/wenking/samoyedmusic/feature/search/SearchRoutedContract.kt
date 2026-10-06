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

internal data class RoutedSearchSongResult(
    val result: SearchSongResult,
    val routeBinding: KugouOperationRouteBinding,
    val remoteBinding: KugouRemoteBinding,
    val qualifiedRowKey: String,
)

internal data class RoutedSearchSongResults(
    val totalCount: Int,
    val songs: List<RoutedSearchSongResult>,
    val routeBinding: KugouOperationRouteBinding,
) {
    val unqualifiedResults: SearchSongResults
        get() = SearchSongResults(
            totalCount = totalCount,
            songs = songs.map(RoutedSearchSongResult::result),
        )
}

internal fun qualifySearchSongResults(
    results: SearchSongResults,
    binding: KugouOperationRouteBinding,
): RoutedSearchSongResults {
    val rows = results.songs.map { result ->
        val ref = RemoteCatalogRef.parseCanonicalId(result.song.id)
        require(
            ref != null &&
                ref.provider == RemoteCatalogProvider.Kugou &&
                ref.entityKind == RemoteCatalogEntityKind.Song,
        ) { "Fresh routed Kugou Search results require canonical Kugou Song identity." }
        val remoteBinding = KugouRemoteBinding(
            provenance = KugouBackendProvenance.Known(binding.actualBackend),
            nativeIdentity = KugouNativeIdentity(
                role = KugouNativeIdentityRole.MIX_SONG_ID,
                value = ref.nativeId,
            ),
        )
        RoutedSearchSongResult(
            result = result,
            routeBinding = binding,
            remoteBinding = remoteBinding,
            qualifiedRowKey = buildString {
                append(binding.actualBackend.name)
                append('|')
                append(remoteBinding.nativeIdentity.role.name)
                append('|')
                append(remoteBinding.nativeIdentity.value)
                append('|')
                append(binding.profileId.endpointFamily.name)
                append('|')
                append(binding.profileId.contractRevision)
            },
        )
    }
    return RoutedSearchSongResults(
        totalCount = results.totalCount,
        songs = rows,
        routeBinding = binding,
    )
}

internal enum class SearchProviderAction {
    PLAY_ALL,
    ROW_PLAYBACK,
    QUEUE,
    PLAYER_HANDOFF,
    LYRICS,
    DOWNLOAD,
    SONG_ACTION,
    FAVORITE,
    ADD_TO_PLAYLIST,
    COMMENTS,
    VIDEO,
    ARTIST_DETAIL,
    ALBUM_DETAIL,
    PLAYLIST_DETAIL,
    PROVIDER_NAVIGATION,
}

internal enum class SearchProviderActionUnavailableReason {
    LITE_SEARCH_READ_ONLY,
}

internal sealed interface SearchProviderActionDispatch {
    data object Executed : SearchProviderActionDispatch
    data class Rejected(
        val action: SearchProviderAction,
        val reason: SearchProviderActionUnavailableReason,
    ) : SearchProviderActionDispatch
}

internal fun searchProviderActionsEnabled(binding: KugouOperationRouteBinding): Boolean =
    binding.actualBackend == KugouBackend.STANDARD

internal inline fun dispatchSearchProviderAction(
    binding: KugouOperationRouteBinding,
    action: SearchProviderAction,
    execute: () -> Unit,
): SearchProviderActionDispatch {
    if (!searchProviderActionsEnabled(binding)) {
        return SearchProviderActionDispatch.Rejected(
            action = action,
            reason = SearchProviderActionUnavailableReason.LITE_SEARCH_READ_ONLY,
        )
    }
    execute()
    return SearchProviderActionDispatch.Executed
}

internal enum class SearchStandardOnlyCapability {
    ALBUMS,
    PLAYLISTS,
    VIDEOS,
    SUGGESTIONS,
}

internal sealed interface SearchStandardOnlyDispatch {
    data object Executed : SearchStandardOnlyDispatch
    data class Rejected(
        val capability: SearchStandardOnlyCapability,
        val requestedBackend: KugouBackend,
    ) : SearchStandardOnlyDispatch
}

internal inline fun dispatchStandardOnlySearch(
    requestedBackend: KugouBackend,
    capability: SearchStandardOnlyCapability,
    execute: () -> Unit,
): SearchStandardOnlyDispatch {
    if (requestedBackend != KugouBackend.STANDARD) {
        return SearchStandardOnlyDispatch.Rejected(capability, requestedBackend)
    }
    execute()
    return SearchStandardOnlyDispatch.Executed
}

internal fun enabledSearchResultCategoriesFor(
    operation: SearchSubmittedOperation?,
): Set<SearchResultCategory> =
    if (operation?.requestedBackend == KugouBackend.LITE) {
        setOf(SearchResultCategory.Songs)
    } else {
        enabledSearchResultCategories
    }
