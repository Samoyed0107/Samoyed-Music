package com.wenking.samoyedmusic.feature.account.write

import com.wenking.samoyedmusic.core.model.RemoteCatalogRef
import com.wenking.samoyedmusic.feature.account.auth.AuthenticatedRequestContext

interface AccountWriteRepository {
    suspend fun favoriteSong(context: AuthenticatedRequestContext, song: AccountWriteSong): AccountWriteOutcome

    suspend fun unfavoriteSong(context: AuthenticatedRequestContext, song: RemoteCatalogRef): AccountWriteOutcome

    suspend fun createPlaylist(
        context: AuthenticatedRequestContext,
        command: CreatePlaylistCommand,
    ): AccountWriteOutcome

    suspend fun renameOwnedPlaylist(
        context: AuthenticatedRequestContext,
        command: RenameOwnedPlaylistCommand,
    ): AccountWriteOutcome

    suspend fun deletePlaylist(context: AuthenticatedRequestContext, providerListId: String): AccountWriteOutcome

    suspend fun savePlaylist(
        context: AuthenticatedRequestContext,
        command: SavePlaylistCommand,
    ): AccountWriteOutcome

    suspend fun unsavePlaylist(
        context: AuthenticatedRequestContext,
        canonicalPlaylist: RemoteCatalogRef,
    ): AccountWriteOutcome

    suspend fun addTracksToOwnedPlaylists(
        context: AuthenticatedRequestContext,
        destinationProviderListIds: List<String>,
        songs: List<AccountWriteSong>,
    ): AccountWriteMultiTargetResult

    suspend fun removeTracksFromOwnedPlaylists(
        context: AuthenticatedRequestContext,
        destinationProviderListIds: List<String>,
        songs: List<RemoteCatalogRef>,
    ): AccountWriteMultiTargetResult
}
