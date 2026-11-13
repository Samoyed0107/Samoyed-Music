package com.wenking.samoyedmusic.feature.account.write

import com.wenking.samoyedmusic.core.model.RemoteCatalogRef
import com.wenking.samoyedmusic.feature.account.auth.AuthenticatedRequestContext
import com.wenking.samoyedmusic.feature.account.auth.MutationAdmission

interface AccountWriteRepository {
    suspend fun favoriteSong(context: AuthenticatedRequestContext, song: AccountWriteSong): AccountWriteOutcome
    suspend fun favoriteSong(
        context: AuthenticatedRequestContext,
        song: AccountWriteSong,
        mutationAdmission: MutationAdmission,
    ): AccountWriteOutcome = favoriteSong(context, song)

    suspend fun unfavoriteSong(context: AuthenticatedRequestContext, song: RemoteCatalogRef): AccountWriteOutcome
    suspend fun unfavoriteSong(
        context: AuthenticatedRequestContext,
        song: RemoteCatalogRef,
        mutationAdmission: MutationAdmission,
    ): AccountWriteOutcome = unfavoriteSong(context, song)

    /** Default fails closed for other test/Lite repositories. */
    suspend fun collectAlbum(
        context: AuthenticatedRequestContext,
        command: CollectAlbumCommand,
    ): AccountWriteOutcome =
        AccountWriteOutcome.Failed(AccountWriteFailure.InvalidAuthoritativeState)

    suspend fun collectAlbum(
        context: AuthenticatedRequestContext,
        command: CollectAlbumCommand,
        mutationAdmission: MutationAdmission,
    ): AccountWriteOutcome = collectAlbum(context, command)

    /** Lite V4 native Album candidate: never use Standard V5 proof fields. */
    suspend fun collectLiteAlbum(
        context: AuthenticatedRequestContext,
        candidate: com.wenking.samoyedmusic.feature.account.albumcollect.LiteAlbumSource2Candidate,
        mutationAdmission: MutationAdmission,
    ): AccountWriteOutcome =
        AccountWriteOutcome.Failed(AccountWriteFailure.InvalidAuthoritativeState)

    /** Album source=2 exact-membership removal; absent in unsupported repositories. */
    suspend fun uncollectAlbum(
        context: AuthenticatedRequestContext,
        canonicalAlbum: RemoteCatalogRef,
        membershipListId: String,
    ): AccountWriteOutcome =
        AccountWriteOutcome.Failed(AccountWriteFailure.InvalidAuthoritativeState)

    suspend fun uncollectAlbum(
        context: AuthenticatedRequestContext,
        canonicalAlbum: RemoteCatalogRef,
        membershipListId: String,
        mutationAdmission: MutationAdmission,
    ): AccountWriteOutcome = uncollectAlbum(context, canonicalAlbum, membershipListId)

    suspend fun createPlaylist(
        context: AuthenticatedRequestContext,
        command: CreatePlaylistCommand,
    ): AccountWriteOutcome
    suspend fun createPlaylist(
        context: AuthenticatedRequestContext,
        command: CreatePlaylistCommand,
        mutationAdmission: MutationAdmission,
    ): AccountWriteOutcome = createPlaylist(context, command)

    suspend fun renameOwnedPlaylist(
        context: AuthenticatedRequestContext,
        command: RenameOwnedPlaylistCommand,
    ): AccountWriteOutcome

    suspend fun renameOwnedPlaylist(
        context: AuthenticatedRequestContext,
        command: RenameOwnedPlaylistCommand,
        mutationAdmission: MutationAdmission,
    ): AccountWriteOutcome = renameOwnedPlaylist(context, command)

    suspend fun deletePlaylist(context: AuthenticatedRequestContext, providerListId: String): AccountWriteOutcome
    suspend fun deletePlaylist(
        context: AuthenticatedRequestContext,
        providerListId: String,
        mutationAdmission: MutationAdmission,
    ): AccountWriteOutcome = deletePlaylist(context, providerListId)

    suspend fun savePlaylist(
        context: AuthenticatedRequestContext,
        command: SavePlaylistCommand,
    ): AccountWriteOutcome
    suspend fun savePlaylist(
        context: AuthenticatedRequestContext,
        command: SavePlaylistCommand,
        mutationAdmission: MutationAdmission,
    ): AccountWriteOutcome = savePlaylist(context, command)

    suspend fun unsavePlaylist(
        context: AuthenticatedRequestContext,
        canonicalPlaylist: RemoteCatalogRef,
    ): AccountWriteOutcome
    suspend fun unsavePlaylist(
        context: AuthenticatedRequestContext,
        canonicalPlaylist: RemoteCatalogRef,
        mutationAdmission: MutationAdmission,
    ): AccountWriteOutcome = unsavePlaylist(context, canonicalPlaylist)

    suspend fun unsavePlaylist(
        context: AuthenticatedRequestContext,
        canonicalPlaylist: RemoteCatalogRef,
        liteSourceIdentity: LitePlaylistSourceIdentity,
    ): AccountWriteOutcome = unsavePlaylist(context, canonicalPlaylist)
    suspend fun unsavePlaylist(
        context: AuthenticatedRequestContext,
        canonicalPlaylist: RemoteCatalogRef,
        liteSourceIdentity: LitePlaylistSourceIdentity,
        mutationAdmission: MutationAdmission,
    ): AccountWriteOutcome = unsavePlaylist(context, canonicalPlaylist, liteSourceIdentity)

    suspend fun unsaveLitePlaylist(
        context: AuthenticatedRequestContext,
        liteSourceIdentity: LitePlaylistSourceIdentity,
        mutationAdmission: MutationAdmission,
    ): AccountWriteOutcome =
        AccountWriteOutcome.Failed(AccountWriteFailure.InvalidAuthoritativeState)

    suspend fun unsaveAcknowledgedPlaylist(
        context: AuthenticatedRequestContext,
        canonicalPlaylist: RemoteCatalogRef?,
        liteSourceIdentity: LitePlaylistSourceIdentity?,
        acknowledgedSave: AccountWriteState.Succeeded,
        mutationAdmission: MutationAdmission,
    ): AccountWriteOutcome = when {
        liteSourceIdentity != null -> unsaveLitePlaylist(context, liteSourceIdentity, mutationAdmission)
        canonicalPlaylist != null -> unsavePlaylist(context, canonicalPlaylist, mutationAdmission)
        else -> AccountWriteOutcome.Failed(AccountWriteFailure.InvalidAuthoritativeState)
    }

    suspend fun addTracksToOwnedPlaylists(
        context: AuthenticatedRequestContext,
        destinationProviderListIds: List<String>,
        songs: List<AccountWriteSong>,
    ): AccountWriteMultiTargetResult
    suspend fun addTracksToOwnedPlaylists(
        context: AuthenticatedRequestContext,
        destinationProviderListIds: List<String>,
        songs: List<AccountWriteSong>,
        mutationAdmissionFactory: () -> MutationAdmission,
    ): AccountWriteMultiTargetResult = addTracksToOwnedPlaylists(context, destinationProviderListIds, songs)

    suspend fun removeTracksFromOwnedPlaylists(
        context: AuthenticatedRequestContext,
        destinationProviderListIds: List<String>,
        songs: List<RemoteCatalogRef>,
    ): AccountWriteMultiTargetResult
    suspend fun removeTracksFromOwnedPlaylists(
        context: AuthenticatedRequestContext,
        destinationProviderListIds: List<String>,
        songs: List<RemoteCatalogRef>,
        mutationAdmissionFactory: () -> MutationAdmission,
    ): AccountWriteMultiTargetResult = removeTracksFromOwnedPlaylists(context, destinationProviderListIds, songs)
}
