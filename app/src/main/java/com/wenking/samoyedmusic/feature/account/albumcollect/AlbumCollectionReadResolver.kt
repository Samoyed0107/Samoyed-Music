package com.wenking.samoyedmusic.feature.account.albumcollect

import com.wenking.samoyedmusic.core.model.RemoteCatalogEntityKind
import com.wenking.samoyedmusic.core.model.RemoteCatalogProvider
import com.wenking.samoyedmusic.core.model.RemoteCatalogRef
import com.wenking.samoyedmusic.feature.account.auth.AuthenticatedRequestContext
import com.wenking.samoyedmusic.feature.account.library.AccountReadRepository
import com.wenking.samoyedmusic.feature.account.library.AccountReadResult
import com.wenking.samoyedmusic.feature.account.library.AccountPlaylistRelationship
import com.wenking.samoyedmusic.feature.account.library.AccountSavedResourceKind

/**
 * Source=2 distinguishes Album from Playlist, but current evidence does not yet prove
 * which Account Root field is the canonical source Catalog Album ID. No title/GID guesses.
 */
internal enum class AlbumRelationUnknownReason {
    InvalidCatalogAlbum,
    AccountReadUnavailable,
    AccountAuthorityChanged,
    SourceIdentityUnverified,
}

internal sealed interface AlbumCollectionRelation {
    data class Unknown(
        val reason: AlbumRelationUnknownReason,
        val source2MembershipCount: Int = 0,
    ) : AlbumCollectionRelation
    // Collected/NotCollected are deliberately not emitted until a source=2 live fixture
    // proves catalog album id <-> membership identity and complete snapshot semantics.
}

internal class AlbumCollectionReadResolver(
    private val accountReadRepository: AccountReadRepository,
) {
    suspend fun resolve(
        context: AuthenticatedRequestContext,
        catalogAlbum: RemoteCatalogRef,
    ): AlbumCollectionRelation {
        if (catalogAlbum.provider != RemoteCatalogProvider.Kugou ||
            catalogAlbum.entityKind != RemoteCatalogEntityKind.Album ||
            catalogAlbum.nativeId.toLongOrNull()?.let { it > 0L } != true
        ) return AlbumCollectionRelation.Unknown(AlbumRelationUnknownReason.InvalidCatalogAlbum)

        val read = accountReadRepository.readPlaylists(context)
        val snapshot = (read as? AccountReadResult.Success)?.value
            ?: return AlbumCollectionRelation.Unknown(AlbumRelationUnknownReason.AccountReadUnavailable)
        if (snapshot.accountIdentity != context.accountIdentity ||
            snapshot.sessionGeneration != context.sessionGeneration
        ) return AlbumCollectionRelation.Unknown(AlbumRelationUnknownReason.AccountAuthorityChanged)
        val source2 = snapshot.playlists.count {
            it.relationship == AccountPlaylistRelationship.Saved &&
                it.savedResourceKind == AccountSavedResourceKind.Album &&
                it.providerSource == 2
        }
        return AlbumCollectionRelation.Unknown(
            AlbumRelationUnknownReason.SourceIdentityUnverified,
            source2MembershipCount = source2,
        )
    }
}
