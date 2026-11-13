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

/**
 * Album relationship absence is authoritative only when every regular Saved row that
 * could affect the relationship is classified, and every source=2 Album identity is
 * complete and unique. System/Favorites rows are outside the saved remote-resource
 * relationship namespace.
 */
internal fun validateAlbumRelationshipTruth(
    playlists: List<AccountPlaylistMembership>,
): AlbumRelationshipTruthValidation {
    val regularSaved = playlists.filter {
        it.relationship == AccountPlaylistRelationship.Saved &&
            it.systemKind == AccountPlaylistSystemKind.Regular
    }
    val source2Albums = mutableListOf<ValidatedAlbumSource2Identity>()
    for (row in regularSaved) {
        when {
            row.savedResourceKind == AccountSavedResourceKind.Playlist && row.providerSource == 1 -> Unit
            // Captured Root profiles expose this explicit non-Album namespace as
            // Unknown. It cannot represent a source=2 Album relationship; do not
            // let that unrelated row invalidate every Album. Other Unknown rows
            // still require classification before absence can be authoritative.
            row.savedResourceKind == AccountSavedResourceKind.Unknown &&
                row.providerSource == 3 && row.providerType == 1 -> Unit
            row.savedResourceKind == AccountSavedResourceKind.Album &&
                row.providerSource == 2 &&
                row.providerType == 1 -> {
                row.providerListId.toLongOrNull()?.takeIf { it > 0L }
                    ?: return AlbumRelationshipTruthValidation.Incomplete
                val sourceAlbumId = row.creator?.providerListId?.toLongOrNull()?.takeIf { it > 0L }
                    ?: return AlbumRelationshipTruthValidation.Incomplete
                source2Albums += ValidatedAlbumSource2Identity(
                    membership = row,
                    catalogAlbum = RemoteCatalogRef(
                        RemoteCatalogProvider.Kugou,
                        RemoteCatalogEntityKind.Album,
                        sourceAlbumId.toString(),
                    ),
                )
            }
            else -> return AlbumRelationshipTruthValidation.Incomplete
        }
    }
    // A complete, correctly classified empty Root proves no Album membership.
    // Neither a prior Album anchor nor an arbitrary 100-row cap is Provider semantics.
    if (source2Albums.map { it.membership.providerListId }.distinct().size != source2Albums.size ||
        source2Albums.map { it.catalogAlbum.nativeId }.distinct().size != source2Albums.size
    ) {
        return AlbumRelationshipTruthValidation.Incomplete
    }
    return AlbumRelationshipTruthValidation.Complete(source2Albums)
}
