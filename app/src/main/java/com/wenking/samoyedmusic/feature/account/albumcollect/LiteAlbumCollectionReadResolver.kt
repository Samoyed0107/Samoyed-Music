package com.wenking.samoyedmusic.feature.account.albumcollect

import com.wenking.samoyedmusic.feature.account.auth.AuthenticatedRequestContext
import com.wenking.samoyedmusic.feature.account.auth.KugouSessionNamespace
import com.wenking.samoyedmusic.feature.account.library.AccountReadRepository
import com.wenking.samoyedmusic.feature.account.library.AccountReadResult
import com.wenking.samoyedmusic.feature.account.library.remote.KugouAccountReadRepository

/** Lite-only Album UI relation. No unrelated Album anchor is needed for NotCollected. */
internal sealed interface LiteAlbumCollectionRelation {
    data object Unknown : LiteAlbumCollectionRelation
    data object NotCollected : LiteAlbumCollectionRelation
    data class Collected(val membershipListId: String) : LiteAlbumCollectionRelation
}

internal class LiteAlbumCollectionReadResolver(
    private val repository: AccountReadRepository = KugouAccountReadRepository(),
) {
    suspend fun resolve(
        context: AuthenticatedRequestContext,
        source: LiteAlbumSource2Candidate,
    ): LiteAlbumCollectionRelation {
        if (context.sessionNamespace != KugouSessionNamespace.LITE ||
            context.sessionGeneration.namespace != context.sessionNamespace
        ) return LiteAlbumCollectionRelation.Unknown
        val snapshot = (repository.readPlaylists(context) as? AccountReadResult.Success)?.value
            ?: return LiteAlbumCollectionRelation.Unknown
        if (snapshot.accountIdentity != context.accountIdentity ||
            snapshot.sessionGeneration != context.sessionGeneration
        ) return LiteAlbumCollectionRelation.Unknown
        val truth = validateAlbumRelationshipTruth(snapshot.playlists, source.nativeAlbumId.toString()) as? AlbumRelationshipTruthValidation.Complete
            ?: return LiteAlbumCollectionRelation.Unknown
        val matching = truth.albums.filter { it.catalogAlbum.nativeId == source.nativeAlbumId.toString() }
        if (matching.isEmpty()) return LiteAlbumCollectionRelation.NotCollected
        val row = matching.singleOrNull()?.membership ?: return LiteAlbumCollectionRelation.Unknown
        // Some Root profiles omit creator userid. Native Album ID + unique Saved
        // membership still identifies the relation; reject an explicit contradiction.
        val observedSinger = row.creator?.providerUserId
        if ((source.creatorAuthorId != null && observedSinger != null &&
                observedSinger.toLongOrNull() != source.creatorAuthorId) ||
            row.providerSource != 2 || row.providerType != 1
        ) return LiteAlbumCollectionRelation.Unknown
        return LiteAlbumCollectionRelation.Collected(row.providerListId)
    }
}
