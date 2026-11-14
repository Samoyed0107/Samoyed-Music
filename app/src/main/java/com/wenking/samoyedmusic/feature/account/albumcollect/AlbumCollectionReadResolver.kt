package com.wenking.samoyedmusic.feature.account.albumcollect

import com.wenking.samoyedmusic.core.model.RemoteCatalogEntityKind
import com.wenking.samoyedmusic.core.model.RemoteCatalogProvider
import com.wenking.samoyedmusic.core.model.RemoteCatalogRef
import com.wenking.samoyedmusic.feature.account.auth.AuthenticatedRequestContext
import com.wenking.samoyedmusic.feature.account.auth.KugouSessionNamespace
import com.wenking.samoyedmusic.feature.account.library.AccountPlaylistMembership
import com.wenking.samoyedmusic.feature.account.library.AccountReadRepository
import com.wenking.samoyedmusic.feature.account.library.AccountReadResult

/** source=2/list_create_listid identifies the Catalog Album; listid is its Saved membership. */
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
    /** Matched a unique source=2 row using an independent Catalog Album detail. */
    data class Collected(val providerMembershipListId: String) : AlbumCollectionRelation

    /** Account Root has no exact target source=2 Album relationship. */
    data class NotCollected(
        val accountTotalVersion: Long,
    ) : AlbumCollectionRelation
}

internal class AlbumCollectionReadResolver(
    private val accountReadRepository: AccountReadRepository,
) {
    suspend fun resolve(
        context: AuthenticatedRequestContext,
        catalogAlbum: RemoteCatalogRef,
    ): AlbumCollectionRelation {
        // Both account backends may expose source=2 in Root. This is READ-ONLY:
        // supporting Lite observations does not authorize an Album mutation.
        if (context.sessionNamespace !in setOf(KugouSessionNamespace.STANDARD, KugouSessionNamespace.LITE) ||
            context.sessionGeneration.namespace != context.sessionNamespace ||
            catalogAlbum.provider != RemoteCatalogProvider.Kugou ||
            catalogAlbum.entityKind != RemoteCatalogEntityKind.Album ||
            catalogAlbum.nativeId.toLongOrNull()?.let { it > 0L } != true
        ) return AlbumCollectionRelation.Unknown(AlbumRelationUnknownReason.InvalidCatalogAlbum)

        val read = accountReadRepository.readPlaylists(context)
        val snapshot = (read as? AccountReadResult.Success)?.value
            ?: return AlbumCollectionRelation.Unknown(AlbumRelationUnknownReason.AccountReadUnavailable)
        if (snapshot.accountIdentity != context.accountIdentity ||
            snapshot.sessionGeneration != context.sessionGeneration
        ) return AlbumCollectionRelation.Unknown(AlbumRelationUnknownReason.AccountAuthorityChanged)
        return reconcileAlbumSource2Relations(
            snapshot.playlists, catalogAlbum, snapshot.totalVersion,
        )
    }
}

/** No raw account identifiers are logged or guessed from title/global_collection_id. */
internal suspend fun reconcileAlbumSource2Relations(
    playlists: List<AccountPlaylistMembership>,
    catalogAlbum: RemoteCatalogRef,
    accountTotalVersion: Long,
): AlbumCollectionRelation {
    val truth = validateAlbumRelationshipTruth(playlists, catalogAlbum.nativeId)
    val source2 = (truth as? AlbumRelationshipTruthValidation.Complete)?.albums
        ?: return AlbumCollectionRelation.Unknown(
            AlbumRelationUnknownReason.SourceIdentityUnverified,
            playlists.count { it.providerSource == 2 },
        )
    fun unknown() = AlbumCollectionRelation.Unknown(
        AlbumRelationUnknownReason.SourceIdentityUnverified, source2.size,
    )
    val catalogRefs = source2.map { it.catalogAlbum }
    val matchingIndices = catalogRefs.indices.filter { catalogRefs[it] == catalogAlbum }
    if (matchingIndices.size > 1) return unknown()
    if (matchingIndices.size == 1) {
        val row = source2[matchingIndices.single()].membership
        return AlbumCollectionRelation.Collected(row.providerListId)
    }
    // Unrelated Saved records cannot veto the exact target relationship.
    return AlbumCollectionRelation.NotCollected(accountTotalVersion)
}
