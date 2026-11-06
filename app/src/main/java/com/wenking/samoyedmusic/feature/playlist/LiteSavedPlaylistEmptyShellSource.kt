package com.wenking.samoyedmusic.feature.playlist

import com.wenking.samoyedmusic.core.model.RemoteCatalogEntityKind
import com.wenking.samoyedmusic.core.model.RemoteCatalogProvider
import com.wenking.samoyedmusic.core.model.RemoteCatalogRef
import com.wenking.samoyedmusic.feature.account.library.AccountPlaylistMembership
import com.wenking.samoyedmusic.feature.account.library.AccountPlaylistRelationship
import com.wenking.samoyedmusic.feature.account.library.AccountSavedResourceKind

/**
 * Distinguishes a public playlist source from an account Saved relationship.
 * V4 Save acceptance confirms Saved but does not prove songs were copied.
 * Never place source tracks inside the Saved membership snapshot.
 */
internal data class LiteSavedPlaylistEmptyShellSource(
    val accountMembershipListId: String,
    val originalPublicRef: RemoteCatalogRef,
    val actualSavedSongCount: Int,
)

/**
 * UI admission is derived from the same selected Root and the exact membership
 * read, not the public catalog title or a locally cached optimistic state.
 * A stale backend/identity/epoch or any track evidence disables source navigation.
 */
internal fun liteSavedPlaylistSourceOpenCandidate(
    backend: com.wenking.samoyedmusic.core.remote.KugouBackend,
    accountRoot: com.wenking.samoyedmusic.feature.account.library.AccountLibrarySnapshot?,
    presentation: com.wenking.samoyedmusic.feature.account.library.presentation.AccountPlaylistPresentation,
    membershipTracks: com.wenking.samoyedmusic.feature.account.library.AccountPlaylistTrackSnapshot,
): LiteSavedPlaylistEmptyShellSource? {
    if (backend != com.wenking.samoyedmusic.core.remote.KugouBackend.LITE) return null
    val root = accountRoot ?: return null
    if (root.sessionGeneration.namespace !=
            com.wenking.samoyedmusic.feature.account.auth.KugouSessionNamespace.LITE ||
        root.accountIdentity != presentation.routeRef.accountIdentity ||
        membershipTracks.providerListId != presentation.routeRef.providerListId ||
        membershipTracks.providerTotalCount != 0 ||
        membershipTracks.rawRowCount != 0 ||
        membershipTracks.unresolvedRowCount != 0 ||
        membershipTracks.items.isNotEmpty()
    ) return null
    val membership = root.playlists.singleOrNull {
        it.providerListId == presentation.routeRef.providerListId
    } ?: return null
    if (membership != presentation.membership) return null
    return liteEmptySavedPlaylistSourceOrNull(membership)
}

internal fun liteEmptySavedPlaylistSourceOrNull(
    membership: AccountPlaylistMembership,
): LiteSavedPlaylistEmptyShellSource? {
    if (membership.relationship != AccountPlaylistRelationship.Saved ||
        membership.providerType != 1 ||
        membership.providerSource != 1 ||
        membership.savedResourceKind != AccountSavedResourceKind.Playlist ||
        membership.trackCount != 0 ||
        membership.providerListId.toLongOrNull()?.let { it > 0L } != true
    ) return null

    val creator = membership.creator ?: return null
    val source = verifiedLitePlaylistSourceFromGid(
        creator.providerUserId, creator.providerGid,
    ) ?: return null

    // A Saved shell's own GID/listid is never the public source.
    val gid = source.sourceGlobalId ?: return null
    if (membership.canonicalPlaylist?.nativeId == gid) return null
    return LiteSavedPlaylistEmptyShellSource(
        accountMembershipListId = membership.providerListId,
        originalPublicRef = RemoteCatalogRef(
            RemoteCatalogProvider.Kugou, RemoteCatalogEntityKind.Playlist, gid,
        ),
        actualSavedSongCount = 0,
    )
}
