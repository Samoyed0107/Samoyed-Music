package com.wenking.samoyedmusic.feature.account.albumcollect

import com.wenking.samoyedmusic.core.model.RemoteCatalogEntityKind
import com.wenking.samoyedmusic.core.model.RemoteCatalogProvider
import com.wenking.samoyedmusic.core.model.RemoteCatalogRef
import com.wenking.samoyedmusic.feature.account.library.AccountPlaylistMembership
import com.wenking.samoyedmusic.feature.account.library.AccountPlaylistRelationship
import com.wenking.samoyedmusic.feature.account.library.AccountPlaylistSystemKind
import com.wenking.samoyedmusic.feature.account.library.AccountSavedResourceKind

internal data class ValidatedAlbumSource2Identity(
    val membership: AccountPlaylistMembership,
    val catalogAlbum: RemoteCatalogRef,
)

internal sealed interface AlbumRelationshipTruthValidation {
    data class Complete(
        val albums: List<ValidatedAlbumSource2Identity>,
    ) : AlbumRelationshipTruthValidation

    data object Incomplete : AlbumRelationshipTruthValidation
}

/** Only the requested Album and its membership aliases can veto this relationship. */
internal fun validateAlbumRelationshipTruth(
    playlists: List<AccountPlaylistMembership>,
    catalogAlbumId: String,
    membershipListId: String? = null,
): AlbumRelationshipTruthValidation {
    val targetId = catalogAlbumId.toLongOrNull()?.takeIf { it > 0L }
        ?: return AlbumRelationshipTruthValidation.Incomplete
    val saved = playlists.filter {
        it.relationship == AccountPlaylistRelationship.Saved &&
            it.systemKind == AccountPlaylistSystemKind.Regular
    }
    fun isTarget(row: AccountPlaylistMembership): Boolean =
        row.creator?.providerListId?.toLongOrNull() == targetId &&
            (row.providerSource == 2 || row.savedResourceKind == AccountSavedResourceKind.Album ||
                (row.providerSource == null && row.savedResourceKind == AccountSavedResourceKind.Unknown))
    val targetMembershipIds = saved.filter(::isTarget).map { it.providerListId }.toSet()
    val relevant = saved.filter {
        isTarget(it) || it.providerListId in targetMembershipIds ||
            (membershipListId != null && it.providerListId == membershipListId)
    }
    val albums = relevant.map { row ->
        if (row.savedResourceKind != AccountSavedResourceKind.Album ||
            row.providerSource != 2 || row.providerType != 1 ||
            row.providerListId.toLongOrNull()?.let { it > 0L } != true ||
            row.creator?.providerListId?.toLongOrNull() != targetId
        ) return AlbumRelationshipTruthValidation.Incomplete
        ValidatedAlbumSource2Identity(row, RemoteCatalogRef(
            RemoteCatalogProvider.Kugou, RemoteCatalogEntityKind.Album, targetId.toString(),
        ))
    }
    if (albums.size > 1) return AlbumRelationshipTruthValidation.Incomplete
    return AlbumRelationshipTruthValidation.Complete(albums)
}
