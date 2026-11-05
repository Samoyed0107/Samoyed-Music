package com.wenking.samoyedmusic.feature.playlist

import com.wenking.samoyedmusic.core.model.FakePlaylistCatalog
import com.wenking.samoyedmusic.core.model.RemoteCatalogEntityKind
import com.wenking.samoyedmusic.core.model.RemoteCatalogProvider
import com.wenking.samoyedmusic.core.model.RemoteCatalogRef
import com.wenking.samoyedmusic.core.remote.KugouBackend
import com.wenking.samoyedmusic.feature.account.library.AccountPlaylistRelationship
import com.wenking.samoyedmusic.feature.account.library.AccountSavedResourceKind
import com.wenking.samoyedmusic.feature.account.library.AccountLibrarySnapshot
import com.wenking.samoyedmusic.feature.account.library.presentation.AccountPlaylistPresentation
import com.wenking.samoyedmusic.feature.account.library.presentation.AccountPlaylistRouteRef
import com.wenking.samoyedmusic.data.remote.kugou.LitePlaylistDetailTarget

/** Headless route authority for future Account root convergence. */
internal sealed interface PlaylistRouteAuthority {
    data class Account(val presentation: AccountPlaylistPresentation) : PlaylistRouteAuthority
    data class CanonicalRemote(val ref: RemoteCatalogRef) : PlaylistRouteAuthority
    data class LitePublic(val searchId: String) : PlaylistRouteAuthority
    data class HistoricalStage1(val playlistId: String) : PlaylistRouteAuthority
    data object Missing : PlaylistRouteAuthority
}

/**
 * A saved public playlist's account listid and global_collection_id can identify
 * the saved relationship/copy, not the original published song collection.
 * Source=1's list_create_gid is the catalog source sent by SavePlaylist.
 * Never substitute the saved shell global_collection_id for the source.
 */
internal fun preferredMyPlaylistDetailId(
    playlistId: String,
    backend: KugouBackend,
    accountSnapshot: AccountLibrarySnapshot?,
): String {
    if (backend != KugouBackend.STANDARD) return playlistId
    val route = AccountPlaylistRouteRef.parse(playlistId) ?: return playlistId
    val snapshot = accountSnapshot?.takeIf { it.accountIdentity == route.accountIdentity } ?: return playlistId
    val saved = snapshot.playlists.singleOrNull { it.providerListId == route.providerListId } ?: return playlistId
    if (saved.relationship != AccountPlaylistRelationship.Saved ||
        saved.providerType != 1 ||
        saved.providerSource != 1 ||
        saved.savedResourceKind != AccountSavedResourceKind.Playlist
    ) return playlistId
    val sourceGid = saved.creator?.providerGid
        ?.takeIf { it.isNotBlank() && it == it.trim() && it != "0" }
        ?: return playlistId
    return RemoteCatalogRef(
        provider = RemoteCatalogProvider.Kugou,
        entityKind = RemoteCatalogEntityKind.Playlist,
        nativeId = sourceGid,
    ).canonicalId()
}

internal fun resolvePlaylistRouteAuthority(
    playlistId: String?,
    playlistLibrary: Stage1PlaylistLibraryState,
    accountSnapshot: AccountLibrarySnapshot?,
): PlaylistRouteAuthority {
    if (playlistId.isNullOrBlank() || '/' in playlistId) return PlaylistRouteAuthority.Missing

    if (playlistId.startsWith("lite-public-search-specialid:")) {
        val target = LitePlaylistDetailTarget.fromSearchId(playlistId) ?: return PlaylistRouteAuthority.Missing
        return PlaylistRouteAuthority.LitePublic(target.searchId)
    }

    if (AccountPlaylistRouteRef.isAccountSegment(playlistId)) {
        val routeRef = AccountPlaylistRouteRef.parse(playlistId) ?: return PlaylistRouteAuthority.Missing
        val snapshot = accountSnapshot?.takeIf { it.accountIdentity == routeRef.accountIdentity }
            ?: return PlaylistRouteAuthority.Missing
        val membership = snapshot.playlists.firstOrNull { it.providerListId == routeRef.providerListId }
            ?: snapshot.favorites?.takeIf { it.providerListId == routeRef.providerListId }
            ?: return PlaylistRouteAuthority.Missing
        return PlaylistRouteAuthority.Account(AccountPlaylistPresentation.from(snapshot.accountIdentity, membership))
    }

    if (playlistId.startsWith("remote_")) {
        val ref = RemoteCatalogRef.parseCanonicalId(playlistId)
            ?.takeIf { it.provider == RemoteCatalogProvider.Kugou && it.entityKind == RemoteCatalogEntityKind.Playlist }
            ?: return PlaylistRouteAuthority.Missing
        return PlaylistRouteAuthority.CanonicalRemote(ref)
    }

    if (playlistLibrary.summary(playlistId) != null || FakePlaylistCatalog.allPlaylists.any { it.id == playlistId }) {
        return PlaylistRouteAuthority.HistoricalStage1(playlistId)
    }
    return PlaylistRouteAuthority.Missing
}
