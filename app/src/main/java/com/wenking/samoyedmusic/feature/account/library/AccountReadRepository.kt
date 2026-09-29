package com.wenking.samoyedmusic.feature.account.library

import com.wenking.samoyedmusic.feature.account.auth.AuthenticatedRequestContext

interface AccountReadRepository {
    suspend fun readPlaylists(context: AuthenticatedRequestContext): AccountReadResult<AccountLibrarySnapshot>

    suspend fun readPlaylistMembership(
        context: AuthenticatedRequestContext,
        providerListId: String,
        providerType: Int,
    ): AccountReadResult<AccountPlaylistTrackSnapshot>

    suspend fun readPlaylistMembership(
        context: AuthenticatedRequestContext,
        providerListId: String,
        providerType: Int,
        diagnosticContext: AccountMembershipDiagnosticContext,
    ): AccountReadResult<AccountPlaylistTrackSnapshot> =
        readPlaylistMembership(context, providerListId, providerType)
}
