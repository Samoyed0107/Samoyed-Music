package com.wenking.samoyedmusic.feature.playlist

import com.wenking.samoyedmusic.feature.account.library.AccountPlaylistRelationship
import com.wenking.samoyedmusic.feature.account.library.AccountPlaylistSystemKind
import com.wenking.samoyedmusic.feature.account.library.presentation.AccountPlaylistPresentation

/**
 * A newly created provider-owned playlist may be selected only by an exact,
 * previously absent positive provider ID confirmed by a fresh account Root.
 * Titles, position, and provider display names are never write authority.
 */
internal fun verifiedCreatedOwnedPlaylistRoute(
    createdProviderListId: String?,
    priorOwnedProviderIds: Set<String>,
    freshOwnedPlaylists: List<AccountPlaylistPresentation>,
): String? {
    val id = createdProviderListId?.takeIf { value ->
        value.toLongOrNull()?.let { it > 0L } == true &&
            value !in priorOwnedProviderIds
    } ?: return null
    return freshOwnedPlaylists.singleOrNull { row ->
        row.routeRef.providerListId == id &&
            row.membership.providerListId == id &&
            row.membership.relationship == AccountPlaylistRelationship.Owned &&
            row.membership.systemKind == AccountPlaylistSystemKind.Regular &&
            row.membership.providerType == 0
    }?.routeRef?.segment
}
