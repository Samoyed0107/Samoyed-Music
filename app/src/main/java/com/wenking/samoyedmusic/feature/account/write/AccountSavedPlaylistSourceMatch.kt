package com.wenking.samoyedmusic.feature.account.write

import com.wenking.samoyedmusic.core.model.RemoteCatalogEntityKind
import com.wenking.samoyedmusic.core.model.RemoteCatalogProvider
import com.wenking.samoyedmusic.core.model.RemoteCatalogRef
import com.wenking.samoyedmusic.feature.account.library.AccountPlaylistMembership
import com.wenking.samoyedmusic.feature.account.library.AccountPlaylistRelationship
import com.wenking.samoyedmusic.feature.account.library.AccountSavedResourceKind

/**
 * A Standard saved-public-playlist root row can carry the saved copy's
 * global_collection_id and the original catalog's list_create_gid.
 * The latter has priority for a confirmed source=1 playlist.
 *
 * Retain the previous canonical identity fallback when the original source
 * identity is absent, but never treat a known Album (source=2) as a playlist.
 */
internal fun AccountPlaylistMembership.matchesSavedPlaylistSource(target: RemoteCatalogRef): Boolean {
    if (relationship != AccountPlaylistRelationship.Saved ||
        target.provider != RemoteCatalogProvider.Kugou ||
        target.entityKind != RemoteCatalogEntityKind.Playlist ||
        providerSource == 2 ||
        savedResourceKind == AccountSavedResourceKind.Album
    ) return false

    val originalSourceGid = creator?.providerGid
        ?.takeIf { it.isNotBlank() && it == it.trim() && it != "0" }
    return if (originalSourceGid != null) originalSourceGid == target.nativeId
    else canonicalPlaylist == target
}

/** Optional GID absence does not invalidate an exact creator/list pair. */
internal fun AccountPlaylistMembership.matchesSavedPlaylistSource(source: LitePlaylistSourceIdentity): Boolean {
    if (relationship != AccountPlaylistRelationship.Saved || providerType != 1 ||
        providerSource == 2 || savedResourceKind == AccountSavedResourceKind.Album ||
        (providerSource != null && providerSource !in 0..1)
    ) return false
    val normalized = verifiedLitePlaylistSourceIdentity(
        creator?.providerUserId, creator?.providerListId, creator?.providerGid,
    ) ?: return false
    return normalized.creatorUserId == source.creatorUserId && normalized.sourceListId == source.sourceListId &&
        (source.sourceGlobalId == null || normalized.sourceGlobalId == null ||
            normalized.sourceGlobalId == source.sourceGlobalId)
}
