package com.wenking.samoyedmusic.feature.account.write

import com.wenking.samoyedmusic.core.model.RemoteCatalogEntityKind
import com.wenking.samoyedmusic.core.model.RemoteCatalogProvider
import com.wenking.samoyedmusic.core.model.RemoteCatalogRef
import com.wenking.samoyedmusic.feature.account.auth.AccountIdentity
import com.wenking.samoyedmusic.feature.account.auth.AccountProvider
import com.wenking.samoyedmusic.feature.account.auth.AuthenticatedDeviceContext
import com.wenking.samoyedmusic.feature.account.auth.AuthenticatedRequestContext
import com.wenking.samoyedmusic.feature.account.auth.AuthenticatedRequestExecutor
import com.wenking.samoyedmusic.feature.account.auth.AuthenticatedResponse
import com.wenking.samoyedmusic.feature.account.auth.SessionGeneration
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class AccountWriteStateOwnerTest {
    @Test
    fun staleOperationGenerationCannotPublishAfterNewerOperation() {
        val scope = TestScope(StandardTestDispatcher())
        val ctx = context("user-a", 1)
        val first = CompletableDeferred<AccountWriteOutcome>()
        var calls = 0
        val repository = FakeWriteRepository(favorite = { _, _ ->
            calls += 1
            if (calls == 1) first.await() else AccountWriteOutcome.Succeeded()
        })
        val owner = AccountWriteStateOwner(repository, currentContext = { ctx }, requestScope = scope)

        owner.favoriteSong(ctx, song())
        scope.advanceUntilIdle()
        owner.favoriteSong(ctx, song())
        scope.advanceUntilIdle()
        assertTrue(owner.state is AccountWriteState.Succeeded)

        first.complete(AccountWriteOutcome.Failed(AccountWriteFailure.GenericProviderFailure))
        scope.advanceUntilIdle()
        assertTrue(owner.state is AccountWriteState.Succeeded)
    }

    @Test
    fun staleAccountIdentityOrSessionGenerationCannotPublish() {
        val scope = TestScope(StandardTestDispatcher())
        val original = context("user-a", 1)
        var current = original
        val pending = CompletableDeferred<AccountWriteOutcome>()
        val repository = FakeWriteRepository(favorite = { _, _ -> pending.await() })
        val owner = AccountWriteStateOwner(repository, currentContext = { current }, requestScope = scope)

        owner.favoriteSong(original, song())
        scope.advanceUntilIdle()
        assertTrue(owner.state is AccountWriteState.Pending)

        current = context("user-b", 1)
        pending.complete(AccountWriteOutcome.Succeeded())
        scope.advanceUntilIdle()
        assertTrue(owner.state is AccountWriteState.Pending)

        val sessionPending = CompletableDeferred<AccountWriteOutcome>()
        current = original
        val sessionOwner = AccountWriteStateOwner(
            FakeWriteRepository(favorite = { _, _ -> sessionPending.await() }),
            currentContext = { current },
            requestScope = scope,
        )
        sessionOwner.favoriteSong(original, song())
        scope.advanceUntilIdle()
        current = context("user-a", 2)
        sessionPending.complete(AccountWriteOutcome.Succeeded())
        scope.advanceUntilIdle()
        assertTrue(sessionOwner.state is AccountWriteState.Pending)
    }

    private fun song() = AccountWriteSong(
        canonicalSong = RemoteCatalogRef(RemoteCatalogProvider.Kugou, RemoteCatalogEntityKind.Song, "song-1"),
        providerHash = "hash",
        name = "Song",
        timelenMs = 210_000L,
        sizeBytes = 123_456L,
        providerBitrate = 320_000,
    )

    private fun context(user: String, generation: Long) = AuthenticatedRequestContext(
        accountIdentity = AccountIdentity(AccountProvider.KUGOU, user),
        sessionGeneration = SessionGeneration(generation),
        provider = AccountProvider.KUGOU,
        deviceContext = AuthenticatedDeviceContext("mid", "uuid", null, "android"),
        executor = AuthenticatedRequestExecutor { AuthenticatedResponse(500, "unused") },
    )

    private class FakeWriteRepository(
        private val favorite: suspend (AuthenticatedRequestContext, AccountWriteSong) -> AccountWriteOutcome,
    ) : AccountWriteRepository {
        override suspend fun favoriteSong(context: AuthenticatedRequestContext, song: AccountWriteSong) = favorite(context, song)
        override suspend fun unfavoriteSong(context: AuthenticatedRequestContext, song: RemoteCatalogRef) = unexpected()
        override suspend fun createPlaylist(context: AuthenticatedRequestContext, command: CreatePlaylistCommand) = unexpected()
        override suspend fun deletePlaylist(context: AuthenticatedRequestContext, providerListId: String) = unexpected()
        override suspend fun savePlaylist(context: AuthenticatedRequestContext, command: SavePlaylistCommand) = unexpected()
        override suspend fun unsavePlaylist(context: AuthenticatedRequestContext, canonicalPlaylist: RemoteCatalogRef) = unexpected()
        override suspend fun addTracksToOwnedPlaylists(context: AuthenticatedRequestContext, destinationProviderListIds: List<String>, songs: List<AccountWriteSong>) = unexpectedTargets()
        override suspend fun removeTracksFromOwnedPlaylists(context: AuthenticatedRequestContext, destinationProviderListIds: List<String>, songs: List<RemoteCatalogRef>) = unexpectedTargets()

        private fun unexpected(): AccountWriteOutcome = error("unexpected")
        private fun unexpectedTargets(): AccountWriteMultiTargetResult = error("unexpected")
    }
}
