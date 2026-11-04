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
import com.wenking.samoyedmusic.feature.account.library.AccountLibrarySnapshot
import com.wenking.samoyedmusic.feature.account.library.AccountLibraryState
import com.wenking.samoyedmusic.feature.account.library.AccountLibraryStateOwner
import com.wenking.samoyedmusic.feature.account.library.AccountPlaylistMembership
import com.wenking.samoyedmusic.feature.account.library.AccountPlaylistMembershipState
import com.wenking.samoyedmusic.feature.account.library.AccountPlaylistRelationship
import com.wenking.samoyedmusic.feature.account.library.AccountPlaylistSystemKind
import com.wenking.samoyedmusic.feature.account.library.AccountPlaylistTrackMembership
import com.wenking.samoyedmusic.feature.account.library.AccountPlaylistTrackSnapshot
import com.wenking.samoyedmusic.feature.account.library.AccountReadRepository
import com.wenking.samoyedmusic.feature.account.library.AccountReadResult
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class AccountWriteLibraryReconciliationR3Test {
    @Test
    fun r2B01_multiNoOpInvalidatesConfirmedTargetAndAllowsAuthoritativeMembershipReload() {
        val scope = TestScope(StandardTestDispatcher())
        val context = context("user-a", 50)
        var membershipReads = 0
        val library = libraryOwner(scope, { context }) { id ->
            membershipReads += 1
            if (membershipReads == 1) nonEmptyMembership(id) else emptyMembership(id)
        }
        seedMembership(scope, library, "t1")

        val write = writeOwner(
            scope = scope,
            currentContext = { context },
            library = library,
            result = multi("t1" to AccountWriteOutcome.NoOpAlreadySatisfied),
        )
        write.removeTracksFromOwnedPlaylists(context, listOf("t1"), listOf(songRef()))
        scope.advanceUntilIdle()

        assertTrue(write.state is AccountWriteState.Succeeded)
        assertFalse((library.state as AccountLibraryState.Content).memberships.containsKey("t1"))

        library.loadMembership("t1")
        scope.advanceUntilIdle()
        assertEquals(AccountPlaylistMembershipState.Empty, (library.state as AccountLibraryState.Content).memberships["t1"])
        assertEquals(2, membershipReads)
    }

    @Test
    fun r2B01_mixedSucceededAndAmbiguousKeepsAggregateAmbiguousButReconcilesSucceededOnly() {
        val scope = TestScope(StandardTestDispatcher())
        val context = context("user-a", 51)
        val library = libraryOwner(scope, { context }) { id -> nonEmptyMembership(id) }
        seedMembership(scope, library, "t1", "t2")

        val write = writeOwner(
            scope,
            { context },
            library,
            multi(
                "t1" to AccountWriteOutcome.Succeeded("t1"),
                "t2" to AccountWriteOutcome.Ambiguous,
            ),
        )
        write.removeTracksFromOwnedPlaylists(context, listOf("t1", "t2"), listOf(songRef()))
        scope.advanceUntilIdle()

        assertTrue(write.state is AccountWriteState.Ambiguous)
        val content = library.state as AccountLibraryState.Content
        assertFalse(content.memberships.containsKey("t1"))
        assertTrue(content.memberships["t2"] is AccountPlaylistMembershipState.Content)
    }

    @Test
    fun r2B01_succeededAndFailedStillReconcilesSucceededWithoutErasingFailedTargetCache() {
        val scope = TestScope(StandardTestDispatcher())
        val context = context("user-a", 52)
        val library = libraryOwner(scope, { context }) { id -> nonEmptyMembership(id) }
        seedMembership(scope, library, "t1", "t2")

        val write = writeOwner(
            scope,
            { context },
            library,
            multi(
                "t1" to AccountWriteOutcome.Succeeded("t1"),
                "t2" to AccountWriteOutcome.Failed(AccountWriteFailure.GenericProviderFailure),
            ),
        )
        write.removeTracksFromOwnedPlaylists(context, listOf("t1", "t2"), listOf(songRef()))
        scope.advanceUntilIdle()

        assertTrue(write.state is AccountWriteState.Partial)
        val content = library.state as AccountLibraryState.Content
        assertFalse(content.memberships.containsKey("t1"))
        assertTrue(content.memberships["t2"] is AccountPlaylistMembershipState.Content)
    }

    @Test
    fun r2B01_multipleNoOpsInvalidateEveryConfirmedTargetButNotUnrelatedMembership() {
        val scope = TestScope(StandardTestDispatcher())
        val context = context("user-a", 53)
        val library = libraryOwner(scope, { context }) { id -> nonEmptyMembership(id) }
        seedMembership(scope, library, "t1", "t2", "t3")

        val write = writeOwner(
            scope,
            { context },
            library,
            multi(
                "t1" to AccountWriteOutcome.NoOpAlreadySatisfied,
                "t2" to AccountWriteOutcome.NoOpAlreadySatisfied,
            ),
        )
        write.removeTracksFromOwnedPlaylists(context, listOf("t1", "t2"), listOf(songRef()))
        scope.advanceUntilIdle()

        val content = library.state as AccountLibraryState.Content
        assertFalse(content.memberships.containsKey("t1"))
        assertFalse(content.memberships.containsKey("t2"))
        assertTrue(content.memberships["t3"] is AccountPlaylistMembershipState.Content)
    }

    @Test
    fun r2B01_oldWriteResultAfterAuthoritySwitchCannotInvalidateReplacementLibrary() {
        val scope = TestScope(StandardTestDispatcher())
        val accountA = context("user-a", 54)
        val accountB = context("user-b", 55)
        var current = accountA
        val library = libraryOwner(scope, { current }) { id -> nonEmptyMembership(id) }
        seedMembership(scope, library, "t1")
        val pending = CompletableDeferred<AccountWriteMultiTargetResult>()
        val write = AccountWriteStateOwner(
            repository = FakeWriteRepository { pending.await() },
            currentContext = { current },
            requestScope = scope,
            onReconciledSuccess = library::refreshAfterMutation,
        )
        write.removeTracksFromOwnedPlaylists(accountA, listOf("t1"), listOf(songRef()))
        scope.advanceUntilIdle()

        current = accountB
        library.refreshAuthBinding()
        library.refresh()
        scope.advanceUntilIdle()
        library.loadMembership("t1")
        scope.advanceUntilIdle()
        val replacement = library.state

        pending.complete(multi("t1" to AccountWriteOutcome.Succeeded("t1")))
        scope.advanceUntilIdle()

        assertEquals(replacement, library.state)
    }

    private fun writeOwner(
        scope: TestScope,
        currentContext: () -> AuthenticatedRequestContext,
        library: AccountLibraryStateOwner,
        result: AccountWriteMultiTargetResult,
    ) = AccountWriteStateOwner(
        repository = FakeWriteRepository { result },
        currentContext = currentContext,
        requestScope = scope,
        onReconciledSuccess = library::refreshAfterMutation,
    )

    private fun libraryOwner(
        scope: TestScope,
        currentContext: () -> AuthenticatedRequestContext,
        membership: suspend (String) -> AccountPlaylistTrackSnapshot,
    ): AccountLibraryStateOwner = AccountLibraryStateOwner(
        repository = object : AccountReadRepository {
            override suspend fun readPlaylists(context: AuthenticatedRequestContext) =
                AccountReadResult.Success(snapshot(context))

            override suspend fun readPlaylistMembership(
                context: AuthenticatedRequestContext,
                providerListId: String,
                providerType: Int,
            ) = AccountReadResult.Success(membership(providerListId))
        },
        currentContext = currentContext,
        requestScope = scope,
    )

    private fun seedMembership(scope: TestScope, owner: AccountLibraryStateOwner, vararg ids: String) {
        owner.refresh()
        scope.advanceUntilIdle()
        ids.forEach { id ->
            owner.loadMembership(id)
            scope.advanceUntilIdle()
        }
        ids.forEach { id ->
            assertTrue((owner.state as AccountLibraryState.Content).memberships[id] is AccountPlaylistMembershipState.Content)
        }
    }

    private fun snapshot(context: AuthenticatedRequestContext) = AccountLibrarySnapshot(
        accountIdentity = context.accountIdentity,
        sessionGeneration = context.sessionGeneration,
        totalVersion = 1,
        playlists = listOf("t1", "t2", "t3").map(::playlist),
        favorites = null,
    )

    private fun playlist(id: String) = AccountPlaylistMembership(
        providerListId = id,
        canonicalPlaylist = null,
        relationship = AccountPlaylistRelationship.Owned,
        providerType = 0,
        providerListVersion = 1,
        title = id,
        description = null,
        artworkUrl = null,
        creator = null,
        providerPrivateFlag = null,
        providerPublishFlag = null,
        trackCount = 1,
        providerSort = null,
        createdAt = null,
        updatedAt = null,
        systemKind = AccountPlaylistSystemKind.Regular,
        providerDefaultFlag = null,
        tags = emptyList(),
    )

    private fun nonEmptyMembership(id: String) = AccountPlaylistTrackSnapshot(
        providerListId = id,
        providerTotalCount = 1,
        rawRowCount = 1,
        unresolvedRowCount = 0,
        items = listOf(
            AccountPlaylistTrackMembership(
                canonicalSong = songRef(),
                providerFileId = "file-$id",
                providerFsort = null,
                collectTime = null,
                providerPosition = 0,
            ),
        ),
    )

    private fun emptyMembership(id: String) = AccountPlaylistTrackSnapshot(
        providerListId = id,
        providerTotalCount = 0,
        rawRowCount = 0,
        unresolvedRowCount = 0,
        items = emptyList(),
    )

    private fun songRef() = RemoteCatalogRef(RemoteCatalogProvider.Kugou, RemoteCatalogEntityKind.Song, "song-1")

    private fun multi(vararg outcomes: Pair<String, AccountWriteOutcome>) =
        AccountWriteMultiTargetResult(outcomes.map { (id, outcome) -> AccountWriteTargetResult(id, outcome) })

    private fun context(user: String, generation: Long) = AuthenticatedRequestContext(
        accountIdentity = AccountIdentity(AccountProvider.KUGOU, user),
        sessionGeneration = SessionGeneration(generation),
        provider = AccountProvider.KUGOU,
        deviceContext = AuthenticatedDeviceContext("mid", "uuid", null, "android"),
        executor = AuthenticatedRequestExecutor { AuthenticatedResponse(500, "unused") },
    )

    private class FakeWriteRepository(
        private val remove: suspend () -> AccountWriteMultiTargetResult,
    ) : AccountWriteRepository {
        override suspend fun favoriteSong(context: AuthenticatedRequestContext, song: AccountWriteSong) = unexpected()
        override suspend fun unfavoriteSong(context: AuthenticatedRequestContext, song: RemoteCatalogRef) = unexpected()
        override suspend fun createPlaylist(context: AuthenticatedRequestContext, command: CreatePlaylistCommand) = unexpected()
        override suspend fun renameOwnedPlaylist(context: AuthenticatedRequestContext, command: RenameOwnedPlaylistCommand) = unexpected()
        override suspend fun deletePlaylist(context: AuthenticatedRequestContext, providerListId: String) = unexpected()
        override suspend fun savePlaylist(context: AuthenticatedRequestContext, command: SavePlaylistCommand) = unexpected()
        override suspend fun unsavePlaylist(context: AuthenticatedRequestContext, canonicalPlaylist: RemoteCatalogRef) = unexpected()
        override suspend fun addTracksToOwnedPlaylists(
            context: AuthenticatedRequestContext,
            destinationProviderListIds: List<String>,
            songs: List<AccountWriteSong>,
        ): AccountWriteMultiTargetResult = error("unexpected")
        override suspend fun removeTracksFromOwnedPlaylists(
            context: AuthenticatedRequestContext,
            destinationProviderListIds: List<String>,
            songs: List<RemoteCatalogRef>,
        ) = remove()

        private fun unexpected(): AccountWriteOutcome = error("unexpected")
    }
}
