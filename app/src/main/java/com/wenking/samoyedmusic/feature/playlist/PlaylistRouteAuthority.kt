package com.wenking.samoyedmusic.feature.playlist

import com.wenking.samoyedmusic.core.model.FakePlaylistCatalog
import com.wenking.samoyedmusic.core.model.RemoteCatalogEntityKind
import com.wenking.samoyedmusic.core.model.RemoteCatalogProvider
import com.wenking.samoyedmusic.core.model.RemoteCatalogRef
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
