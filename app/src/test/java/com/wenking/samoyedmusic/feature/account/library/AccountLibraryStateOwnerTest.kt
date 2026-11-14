package com.wenking.samoyedmusic.feature.account.library

import com.wenking.samoyedmusic.core.model.RemoteCatalogEntityKind
import com.wenking.samoyedmusic.core.model.RemoteCatalogProvider
import com.wenking.samoyedmusic.core.model.RemoteCatalogRef
import com.wenking.samoyedmusic.feature.account.auth.AccountIdentity
import com.wenking.samoyedmusic.feature.account.auth.AccountProvider
import com.wenking.samoyedmusic.feature.account.auth.AuthenticatedDeviceContext
import com.wenking.samoyedmusic.feature.account.auth.AuthenticatedRequestContext
import com.wenking.samoyedmusic.feature.account.auth.AuthenticatedRequestExecutor
import com.wenking.samoyedmusic.feature.account.auth.AuthenticatedResponse
import com.wenking.samoyedmusic.feature.account.auth.KugouSessionNamespace
import com.wenking.samoyedmusic.feature.account.auth.SessionGeneration
import com.wenking.samoyedmusic.feature.account.auth.SessionGenerationAuthority
import com.wenking.samoyedmusic.feature.account.write.AccountWriteMultiTargetResult
import com.wenking.samoyedmusic.feature.account.write.AccountWriteOutcome
import com.wenking.samoyedmusic.feature.account.write.AccountWritePublishedResult
import com.wenking.samoyedmusic.feature.account.write.AccountWriteTargetResult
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
class AccountLibraryStateOwnerTest {
    @Test
    fun standardNavigationReusesFiveMinuteRootButMutationStillRefreshesImmediately() {
        val scope = TestScope(StandardTestDispatcher())
        val auth = context("standard-user", generation = 71)
        var now = 1_000L
        var reads = 0
        val owner = AccountLibraryStateOwner(
            FakeRepository(readPlaylists = {
                reads++
                AccountReadResult.Success(snapshot(auth, "list-1"))
            }),
            currentContext = { auth },
            requestScope = scope,
            nowMillis = { now },
        )
        owner.refresh()
        scope.advanceUntilIdle()
        now += 299_999L
        owner.refreshIfStale(maxAgeMillis = 300_000L)
        scope.advanceUntilIdle()
        assertEquals(1, reads)
        now++
        owner.refreshIfStale(maxAgeMillis = 300_000L)
        scope.advanceUntilIdle()
        assertEquals(2, reads)
        owner.refreshAfterMutation()
        scope.advanceUntilIdle()
        assertEquals(3, reads)
    }

    @Test
    fun navigationRefresh_reusesFreshRootWhileExplicitAndMutationRefreshStillReload() {
        val scope = TestScope(StandardTestDispatcher())
        val auth = context("lite-user", generation = 51)
        var now = 1_000L
        var rootReads = 0
        val owner = AccountLibraryStateOwner(
            FakeRepository(readPlaylists = {
                rootReads++
                AccountReadResult.Success(snapshot(auth, "list-1"))
            }),
            currentContext = { auth },
            requestScope = scope,
            nowMillis = { now },
        )
        owner.refresh()
        scope.advanceUntilIdle()
        assertEquals(1, rootReads)
        owner.refreshIfStale()
        scope.advanceUntilIdle()
        assertEquals(1, rootReads)
        now += 59_999L
        owner.refreshIfStale()
        scope.advanceUntilIdle()
        assertEquals(1, rootReads)
        now++
        owner.refreshIfStale()
        scope.advanceUntilIdle()
        assertEquals(2, rootReads)
        owner.refreshAfterMutation()
        scope.advanceUntilIdle()
        assertEquals(3, rootReads)
        owner.refresh()
        scope.advanceUntilIdle()
        assertEquals(4, rootReads)
    }

    @Test
    fun r2B04_membershipTerminalSurvivesResourceEpochSupersessionForSessionExpiredAndRisk() {
        for (failure in listOf(
            AccountReadFailure.SessionExpired,
            AccountReadFailure.RiskVerificationRequired("risk-r2"),
        )) {
            val scope = TestScope(StandardTestDispatcher())
            val context = context("user-a", generation = 40)
            val pending = CompletableDeferred<AccountReadResult<AccountPlaylistTrackSnapshot>>()
            val terminal = mutableListOf<AccountReadFailure>()
            val owner = AccountLibraryStateOwner(
                FakeRepository(
                    readPlaylists = { AccountReadResult.Success(snapshot(context, "list-1")) },
                    readMembership = { _, _, _ -> pending.await() },
                ),
                currentContext = { context },
                requestScope = scope,
                onTerminalAuthorizationFailure = { _, error -> terminal += error },
            )

            owner.refresh()
            scope.advanceUntilIdle()
            owner.loadMembership("list-1")
            scope.advanceUntilIdle()
            owner.refresh()
            scope.advanceUntilIdle()
            assertTrue(owner.state is AccountLibraryState.Content)

            pending.complete(AccountReadResult.Failure(failure))
            scope.advanceUntilIdle()

            assertEquals(AccountLibraryState.Error(failure), owner.state)
            assertEquals(listOf(failure), terminal)
        }
    }

    @Test
    fun r2B04_supersededRootTerminalStillInvalidatesCurrentAuthAuthority() {
        val scope = TestScope(StandardTestDispatcher())
        val context = context("user-a", generation = 41)
        val staleRoot = CompletableDeferred<AccountReadResult<AccountLibrarySnapshot>>()
        var rootReads = 0
        val terminal = mutableListOf<AccountReadFailure>()
        val owner = AccountLibraryStateOwner(
            FakeRepository(readPlaylists = {
                when (++rootReads) {
                    1 -> AccountReadResult.Success(snapshot(context, "list-1"))
                    2 -> staleRoot.await()
                    else -> AccountReadResult.Success(snapshot(context, "list-1").copy(totalVersion = 6))
                }
            }),
            currentContext = { context },
            requestScope = scope,
            onTerminalAuthorizationFailure = { _, error -> terminal += error },
        )

        owner.refresh()
        scope.advanceUntilIdle()
        owner.refresh()
        scope.advanceUntilIdle()
        owner.refreshAfterMutation()
        scope.advanceUntilIdle()
        assertEquals(3, rootReads)
        assertEquals(6L, (owner.state as AccountLibraryState.Content).snapshot.totalVersion)

        staleRoot.complete(AccountReadResult.Failure(AccountReadFailure.SessionExpired))
        scope.advanceUntilIdle()

        assertEquals(AccountLibraryState.Error(AccountReadFailure.SessionExpired), owner.state)
        assertEquals(listOf(AccountReadFailure.SessionExpired), terminal)
    }

    @Test
    fun r2B04_oldAccountOrSameUidNewSessionTerminalCannotInvalidateReplacementAuthority() {
        val replacements = listOf(
            context("user-b", generation = 43),
            context("same-user", generation = 43),
        )
        replacements.forEach { replacementContext ->
            val scope = TestScope(StandardTestDispatcher())
            val first = context("same-user", generation = 42)
            var current = first
            val pending = CompletableDeferred<AccountReadResult<AccountPlaylistTrackSnapshot>>()
            val terminal = mutableListOf<AccountReadFailure>()
            val owner = AccountLibraryStateOwner(
                FakeRepository(
                    readPlaylists = { AccountReadResult.Success(snapshot(current, "list-1")) },
                    readMembership = { _, _, _ -> pending.await() },
                ),
                currentContext = { current },
                requestScope = scope,
                onTerminalAuthorizationFailure = { _, error -> terminal += error },
            )

            owner.refresh()
            scope.advanceUntilIdle()
            owner.loadMembership("list-1")
            scope.advanceUntilIdle()
            current = replacementContext
            owner.refreshAuthBinding()
            owner.refresh()
            scope.advanceUntilIdle()
            val replacement = owner.state

            pending.complete(AccountReadResult.Failure(AccountReadFailure.SessionExpired))
            scope.advanceUntilIdle()

            assertEquals(replacement, owner.state)
            assertTrue(terminal.isEmpty())
        }
    }

    @Test
    fun r2B04_lateTransportRemainsResourceFencedAndCannotTriggerTerminalCallback() {
        val scope = TestScope(StandardTestDispatcher())
        val context = context("user-a", generation = 44)
        val pending = CompletableDeferred<AccountReadResult<AccountPlaylistTrackSnapshot>>()
        val terminal = mutableListOf<AccountReadFailure>()
        val owner = AccountLibraryStateOwner(
            FakeRepository(
                readPlaylists = { AccountReadResult.Success(snapshot(context, "list-1")) },
                readMembership = { _, _, _ -> pending.await() },
            ),
            currentContext = { context },
            requestScope = scope,
            onTerminalAuthorizationFailure = { _, error -> terminal += error },
        )

        owner.refresh()
        scope.advanceUntilIdle()
        owner.loadMembership("list-1")
        scope.advanceUntilIdle()
        owner.refresh()
        scope.advanceUntilIdle()
        val replacement = owner.state

        pending.complete(AccountReadResult.Failure(AccountReadFailure.Transport))
        scope.advanceUntilIdle()

        assertEquals(replacement, owner.state)
        assertTrue(terminal.isEmpty())
    }

    @Test
    fun r2B04_duplicateTerminalResponsesForSameAuthorityNotifyCanonicalAuthOnlyOnce() {
        val scope = TestScope(StandardTestDispatcher())
        val context = context("user-a", generation = 45)
        val secondPlaylist = playlist("list-2")
        val root = snapshot(context, "list-1").copy(
            playlists = snapshot(context, "list-1").playlists + secondPlaylist,
        )
        val pending = mapOf(
            "list-1" to CompletableDeferred<AccountReadResult<AccountPlaylistTrackSnapshot>>(),
            "list-2" to CompletableDeferred<AccountReadResult<AccountPlaylistTrackSnapshot>>(),
        )
        var terminalCalls = 0
        val owner = AccountLibraryStateOwner(
            FakeRepository(
                readPlaylists = { AccountReadResult.Success(root) },
                readMembership = { _, id, _ -> requireNotNull(pending[id]).await() },
            ),
            currentContext = { context },
            requestScope = scope,
            onTerminalAuthorizationFailure = { _, _ -> terminalCalls += 1 },
        )

        owner.refresh()
        scope.advanceUntilIdle()
        owner.loadMembership("list-1")
        owner.loadMembership("list-2")
        scope.advanceUntilIdle()
        owner.refresh()
        scope.advanceUntilIdle()
        pending.getValue("list-1").complete(AccountReadResult.Failure(AccountReadFailure.SessionExpired))
        pending.getValue("list-2").complete(AccountReadResult.Failure(AccountReadFailure.SessionExpired))
        scope.advanceUntilIdle()

        assertEquals(1, terminalCalls)
        assertEquals(AccountLibraryState.Error(AccountReadFailure.SessionExpired), owner.state)
    }

    @Test
    fun r2B02_mutationInvalidationPlusRootRefreshFailureRemainsLoadableNotOrphanLoading() {
        val scope = TestScope(StandardTestDispatcher())
        val context = context("user-a", generation = 46)
        var rootReads = 0
        val owner = AccountLibraryStateOwner(
            FakeRepository(
                readPlaylists = {
                    if (++rootReads == 1) AccountReadResult.Success(snapshot(context, "list-1"))
                    else AccountReadResult.Failure(AccountReadFailure.Transport)
                },
                readMembership = { _, id, _ -> AccountReadResult.Success(nonEmptyMembership(id)) },
            ),
            currentContext = { context },
            requestScope = scope,
        )

        owner.refresh()
        scope.advanceUntilIdle()
        owner.loadMembership("list-1")
        scope.advanceUntilIdle()
        assertTrue((owner.state as AccountLibraryState.Content).memberships["list-1"] is AccountPlaylistMembershipState.Content)

        owner.refreshAfterMutation(
            AccountWritePublishedResult.Multi(
                AccountWriteMultiTargetResult(
                    listOf(AccountWriteTargetResult("list-1", AccountWriteOutcome.Succeeded("list-1"))),
                ),
            ),
        )
        scope.advanceUntilIdle()

        val content = owner.state as AccountLibraryState.Content
        assertEquals(AccountReadFailure.Transport, content.refreshFailure)
        assertFalse(content.memberships.containsKey("list-1"))

        owner.loadMembership("list-1")
        scope.advanceUntilIdle()
        assertTrue((owner.state as AccountLibraryState.Content).memberships["list-1"] is AccountPlaylistMembershipState.Content)
    }

    @Test
    fun bF02_staleMembershipFailureCannotLeaveOrphanLoading() {
        val scope = TestScope(StandardTestDispatcher())
        val context = context("user-a", generation = 33)
        val owner = AccountLibraryStateOwner(
            FakeRepository(
                readPlaylists = { AccountReadResult.Success(snapshot(context, "list-1")) },
                readMembership = { _, _, _ -> AccountReadResult.Failure(AccountReadFailure.StaleSession) },
            ),
            currentContext = { context },
            requestScope = scope,
        )
        owner.refresh()
        scope.advanceUntilIdle()
        owner.loadMembership("list-1")
        scope.advanceUntilIdle()
        assertEquals(
            AccountPlaylistMembershipState.Error(AccountReadFailure.StaleSession),
            (owner.state as AccountLibraryState.Content).memberships["list-1"],
        )
    }

    @Test
    fun bF02_staleRootFailureDoesNotLeaveOrphanRootLoading() {
        val scope = TestScope(StandardTestDispatcher())
        val context = context("user-a", generation = 34)
        val owner = AccountLibraryStateOwner(
            FakeRepository(readPlaylists = { AccountReadResult.Failure(AccountReadFailure.StaleSession) }),
            currentContext = { context },
            requestScope = scope,
        )
        owner.refresh()
        scope.advanceUntilIdle()
        assertEquals(AccountLibraryState.Error(AccountReadFailure.StaleSession), owner.state)
    }

    @Test
    fun bF01_mutationWhileRootLoadingSupersedesOldSnapshotAndStartsFreshRead() {
        val scope = TestScope(StandardTestDispatcher())
        val context = context("user-a", generation = 32)
        val pendingOld = CompletableDeferred<AccountReadResult<AccountLibrarySnapshot>>()
        var rootCalls = 0
        val owner = AccountLibraryStateOwner(
            FakeRepository(readPlaylists = {
                if (++rootCalls == 1) pendingOld.await()
                else AccountReadResult.Success(snapshot(context, "post-mutation"))
            }),
            currentContext = { context },
            requestScope = scope,
        )
        owner.refresh()
        scope.advanceUntilIdle()
        assertEquals(AccountLibraryState.Loading, owner.state)
        owner.refreshAfterMutation()
        scope.advanceUntilIdle()
        assertEquals("post-mutation", (owner.state as AccountLibraryState.Content).snapshot.playlists.single().providerListId)
        assertEquals(2, rootCalls)
        pendingOld.complete(AccountReadResult.Success(snapshot(context, "old")))
        scope.advanceUntilIdle()
        assertEquals("post-mutation", (owner.state as AccountLibraryState.Content).snapshot.playlists.single().providerListId)
    }

    @Test
    fun bF04_terminalMembershipFailureHidesRootSnapshotAndNotifiesCanonicalAuth() {
        val scope = TestScope(StandardTestDispatcher())
        val context = context("user-a", generation = 31)
        val failure = AccountReadFailure.SessionExpired
        val observed = mutableListOf<Pair<AuthenticatedRequestContext, AccountReadFailure>>()
        val owner = AccountLibraryStateOwner(
            FakeRepository(
                readPlaylists = { AccountReadResult.Success(snapshot(context, "list-1")) },
                readMembership = { _, _, _ -> AccountReadResult.Failure(failure) },
            ),
            currentContext = { context },
            requestScope = scope,
            onTerminalAuthorizationFailure = { captured, error -> observed += captured to error },
        )
        owner.refresh()
        scope.advanceUntilIdle()
        owner.loadMembership("list-1")
        scope.advanceUntilIdle()
        assertEquals(AccountLibraryState.Error(failure), owner.state)
        assertEquals(listOf(context to failure), observed)
    }

    @Test
    fun bF04_terminalSessionExpiryHidesPreviouslyCachedFavoritesAndMembership() {
        for (failure in listOf(AccountReadFailure.SessionExpired, AccountReadFailure.RiskVerificationRequired("risk-1"))) {
            val scope = TestScope(StandardTestDispatcher())
            val context = context("user-a", generation = 27)
            var calls = 0
            val favorite = playlist("favorites", AccountPlaylistSystemKind.Favorites, AccountPlaylistRelationship.Owned)
            val owner = AccountLibraryStateOwner(
                FakeRepository(
                    readPlaylists = {
                        if (++calls == 1) AccountReadResult.Success(
                            AccountLibrarySnapshot(context.accountIdentity, context.sessionGeneration, 7, emptyList(), favorite),
                        ) else AccountReadResult.Failure(failure)
                    },
                    readMembership = { _, id, _ -> AccountReadResult.Success(nonEmptyMembership(id)) },
                ),
                currentContext = { context },
                requestScope = scope,
            )
            owner.refresh()
            scope.advanceUntilIdle()
            owner.loadMembership("favorites")
            scope.advanceUntilIdle()
            assertTrue((owner.state as AccountLibraryState.Content).memberships["favorites"] is AccountPlaylistMembershipState.Content)
            owner.refresh()
            scope.advanceUntilIdle()
            assertEquals(AccountLibraryState.Error(failure), owner.state)
        }
    }

    @Test
    fun bF02_rootFailureWhileMembershipPendingNeverLeavesOrphanLoading() {
        val scope = TestScope(StandardTestDispatcher())
        val context = context("user-a", generation = 28)
        val pending = CompletableDeferred<AccountReadResult<AccountPlaylistTrackSnapshot>>()
        var rootCalls = 0
        var membershipCalls = 0
        val owner = AccountLibraryStateOwner(
            FakeRepository(
                readPlaylists = {
                    if (++rootCalls == 1) AccountReadResult.Success(snapshot(context, "list-1"))
                    else AccountReadResult.Failure(AccountReadFailure.Transport)
                },
                readMembership = { _, id, _ ->
                    membershipCalls++
                    if (membershipCalls == 1) pending.await()
                    else AccountReadResult.Success(nonEmptyMembership(id))
                },
            ),
            currentContext = { context },
            requestScope = scope,
        )
        owner.refresh()
        scope.advanceUntilIdle()
        owner.loadMembership("list-1")
        scope.advanceUntilIdle()
        assertEquals(AccountPlaylistMembershipState.Loading, (owner.state as AccountLibraryState.Content).memberships["list-1"])
        owner.refresh()
        scope.advanceUntilIdle()
        val recovered = owner.state as AccountLibraryState.Content
        assertEquals(AccountReadFailure.Transport, recovered.refreshFailure)
        assertFalse(recovered.memberships["list-1"] is AccountPlaylistMembershipState.Loading)
        pending.complete(AccountReadResult.Success(nonEmptyMembership("list-1")))
        scope.advanceUntilIdle()
        assertFalse((owner.state as AccountLibraryState.Content).memberships["list-1"] is AccountPlaylistMembershipState.Loading)
        owner.loadMembership("list-1")
        scope.advanceUntilIdle()
        assertEquals(2, membershipCalls)
        assertTrue((owner.state as AccountLibraryState.Content).memberships["list-1"] is AccountPlaylistMembershipState.Content)
    }

    @Test
    fun bF01_successfulMutationInvalidatesSameListIdMembership() {
        val scope = TestScope(StandardTestDispatcher())
        val context = context("user-a", generation = 29)
        var memberCount = 0
        val owner = AccountLibraryStateOwner(
            FakeRepository(
                readPlaylists = { AccountReadResult.Success(snapshot(context, "list-1")) },
                readMembership = { _, id, _ ->
                    memberCount++
                    if (memberCount == 1) AccountReadResult.Success(nonEmptyMembership(id))
                    else AccountReadResult.Success(AccountPlaylistTrackSnapshot(id, 0, 0, 0, emptyList()))
                },
            ),
            currentContext = { context },
            requestScope = scope,
        )
        owner.refresh()
        scope.advanceUntilIdle()
        owner.loadMembership("list-1")
        scope.advanceUntilIdle()
        assertTrue((owner.state as AccountLibraryState.Content).memberships["list-1"] is AccountPlaylistMembershipState.Content)
        owner.refreshAfterMutation()
        assertFalse((owner.state as AccountLibraryState.Content).memberships.containsKey("list-1"))
        scope.advanceUntilIdle()
        assertFalse((owner.state as AccountLibraryState.Content).memberships.containsKey("list-1"))
        owner.loadMembership("list-1")
        scope.advanceUntilIdle()
        assertEquals(AccountPlaylistMembershipState.Empty, (owner.state as AccountLibraryState.Content).memberships["list-1"])
    }

    @Test
    fun bF01_sameListIdNewVersionDropsOldMembershipWithoutMutationCallback() {
        val scope = TestScope(StandardTestDispatcher())
        val context = context("user-a", generation = 30)
        val initial = snapshot(context, "list-1")
        var currentSnapshot = initial
        val owner = AccountLibraryStateOwner(
            FakeRepository(
                readPlaylists = { AccountReadResult.Success(currentSnapshot) },
                readMembership = { _, id, _ -> AccountReadResult.Success(nonEmptyMembership(id)) },
            ),
            currentContext = { context },
            requestScope = scope,
        )
        owner.refresh()
        scope.advanceUntilIdle()
        owner.loadMembership("list-1")
        scope.advanceUntilIdle()
        currentSnapshot = initial.copy(playlists = initial.playlists.map { it.copy(providerListVersion = 2) })
        owner.refresh()
        scope.advanceUntilIdle()
        assertFalse((owner.state as AccountLibraryState.Content).memberships.containsKey("list-1"))
    }

    @Test
    fun b01_recreationRefreshRetainsCurrentAuthorityContent() {
        val scope = TestScope(StandardTestDispatcher())
        val context = context("user-a", generation = 7)
        val refresh = CompletableDeferred<AccountReadResult<AccountLibrarySnapshot>>()
        var calls = 0
        val owner = AccountLibraryStateOwner(
            FakeRepository(readPlaylists = {
                if (++calls == 1) AccountReadResult.Success(snapshot(context, "old")) else refresh.await()
            }),
            currentContext = { context },
            requestScope = scope,
        )

        owner.refreshAuthBinding()
        owner.refresh()
        scope.advanceUntilIdle()
        val retained = owner.state as AccountLibraryState.Content

        owner.refreshAuthBinding()
        assertEquals(retained, owner.state)
        owner.refresh()
        assertEquals("old", (owner.state as AccountLibraryState.Content).snapshot.playlists.single().providerListId)
        assertTrue((owner.state as AccountLibraryState.Content).isRefreshing)
    }

    @Test
    fun b02_sameAuthorityRefreshRetainsMembershipThenUpdatesSnapshot() {
        val scope = TestScope(StandardTestDispatcher())
        val context = context("user-a", generation = 7)
        val refresh = CompletableDeferred<AccountReadResult<AccountLibrarySnapshot>>()
        var calls = 0
        val owner = AccountLibraryStateOwner(
            FakeRepository(
                readPlaylists = {
                    if (++calls == 1) AccountReadResult.Success(snapshot(context, "list-1")) else refresh.await()
                },
                readMembership = { _, providerListId, _ ->
                    AccountReadResult.Success(nonEmptyMembership(providerListId))
                },
            ),
            currentContext = { context },
            requestScope = scope,
        )

        owner.refresh()
        scope.advanceUntilIdle()
        owner.loadMembership("list-1")
        scope.advanceUntilIdle()
        assertTrue((owner.state as AccountLibraryState.Content).memberships["list-1"] is AccountPlaylistMembershipState.Content)

        owner.refresh()
        assertTrue((owner.state as AccountLibraryState.Content).isRefreshing)
        assertTrue((owner.state as AccountLibraryState.Content).memberships["list-1"] is AccountPlaylistMembershipState.Content)
        refresh.complete(AccountReadResult.Success(snapshot(context, "list-1").copy(totalVersion = 6)))
        scope.advanceUntilIdle()

        val updated = owner.state as AccountLibraryState.Content
        assertEquals(6L, updated.snapshot.totalVersion)
        assertFalse(updated.isRefreshing)
        assertTrue(updated.memberships["list-1"] is AccountPlaylistMembershipState.Content)
    }

    @Test
    fun b03_refreshFailureKeepsContentAndReportsNonblockingFailure() {
        val scope = TestScope(StandardTestDispatcher())
        val context = context("user-a", generation = 7)
        var calls = 0
        val owner = AccountLibraryStateOwner(
            FakeRepository(readPlaylists = {
                if (++calls == 1) AccountReadResult.Success(snapshot(context, "list-1"))
                else AccountReadResult.Failure(AccountReadFailure.Transport)
            }),
            currentContext = { context },
            requestScope = scope,
        )

        owner.refresh()
        scope.advanceUntilIdle()
        owner.refresh()
        assertTrue((owner.state as AccountLibraryState.Content).isRefreshing)
        scope.advanceUntilIdle()

        val retained = owner.state as AccountLibraryState.Content
        assertEquals("list-1", retained.snapshot.playlists.single().providerListId)
        assertFalse(retained.isRefreshing)
        assertEquals(AccountReadFailure.Transport, retained.refreshFailure)
    }

    @Test
    fun b12_repeatedRecreationRefreshDoesNotDuplicateConcurrentProviderRead() {
        val scope = TestScope(StandardTestDispatcher())
        val context = context("user-a", generation = 7)
        val pending = CompletableDeferred<AccountReadResult<AccountLibrarySnapshot>>()
        var calls = 0
        val owner = AccountLibraryStateOwner(
            FakeRepository(readPlaylists = { calls++; pending.await() }),
            currentContext = { context },
            requestScope = scope,
        )

        repeat(4) {
            owner.refreshAuthBinding()
            owner.refresh()
            scope.advanceUntilIdle()
        }

        assertEquals(1, calls)
        assertEquals(AccountLibraryState.Loading, owner.state)
        pending.complete(AccountReadResult.Success(snapshot(context, "list-1")))
        scope.advanceUntilIdle()
        assertTrue(owner.state is AccountLibraryState.Content)
    }

    @Test
    fun authBindingChangeClearsOldAccountContentBeforeNewAccountLoads() {
        val scope = TestScope(StandardTestDispatcher())
        val accountA = context("user-a", generation = 1)
        val accountB = context("user-b", generation = 1)
        var current: AuthenticatedRequestContext? = accountA
        val repository = FakeRepository(readPlaylists = { context ->
            AccountReadResult.Success(snapshot(context, "list-${context.accountIdentity.nativeUserId}"))
        })
        val owner = AccountLibraryStateOwner(repository, currentContext = { current }, requestScope = scope)

        owner.refreshAuthBinding()
        owner.refresh()
        scope.advanceUntilIdle()
        assertTrue(owner.state is AccountLibraryState.Content)

        current = null
        owner.refreshAuthBinding()
        assertEquals(AccountLibraryState.Idle, owner.state)

        current = accountB
        owner.refreshAuthBinding()
        assertEquals(AccountLibraryState.Idle, owner.state)
        owner.refresh()
        assertEquals(AccountLibraryState.Loading, owner.state)
        scope.advanceUntilIdle()
        val content = owner.state as AccountLibraryState.Content
        assertEquals(accountB.accountIdentity, content.snapshot.accountIdentity)
    }

    @Test
    fun favoritesOnlySnapshotRemainsContentAndFavoritesMembershipCanLoad() {
        val scope = TestScope(StandardTestDispatcher())
        val context = context("user-a", generation = 3)
        val favorites = playlist(
            "favorites",
            AccountPlaylistSystemKind.Favorites,
            AccountPlaylistRelationship.Owned,
            providerType = 1,
        )
        val repository = FakeRepository(
            readPlaylists = {
                AccountReadResult.Success(
                    AccountLibrarySnapshot(context.accountIdentity, context.sessionGeneration, 7, emptyList(), favorites),
                )
            },
            readMembership = { _, providerListId, providerType ->
                assertEquals("favorites", providerListId)
                assertEquals(1, providerType)
                AccountReadResult.Success(AccountPlaylistTrackSnapshot(providerListId, 0, 0, 0, emptyList()))
            },
        )
        val owner = AccountLibraryStateOwner(repository, currentContext = { context }, requestScope = scope)

        owner.load(context)
        scope.advanceUntilIdle()
        assertTrue(owner.state is AccountLibraryState.Content)

        owner.loadMembership("favorites")
        scope.advanceUntilIdle()
        val content = owner.state as AccountLibraryState.Content
        assertEquals(AccountPlaylistMembershipState.Empty, content.memberships["favorites"])
    }

    @Test
    fun suspendedResultCannotCommitAfterAccountIdentityChanges() {
        val dispatcher = StandardTestDispatcher()
        val scope = TestScope(dispatcher)
        val first = context("user-a", generation = 1)
        var current: AuthenticatedRequestContext? = first
        val pending = CompletableDeferred<AccountReadResult<AccountLibrarySnapshot>>()
        val repository = FakeRepository(readPlaylists = { pending.await() })
        val owner = AccountLibraryStateOwner(repository, currentContext = { current }, requestScope = scope)

        owner.load(first)
        scope.advanceUntilIdle()
        assertEquals(AccountLibraryState.Loading, owner.state)

        current = context("user-b", generation = 1)
        pending.complete(AccountReadResult.Success(snapshot(first, "stale")))
        scope.advanceUntilIdle()

        assertEquals(AccountLibraryState.Loading, owner.state)
    }

    @Test
    fun suspendedResultCannotCommitAfterSessionGenerationChanges_butCurrentResultCanCommitEmpty() {
        val dispatcher = StandardTestDispatcher()
        val scope = TestScope(dispatcher)
        val first = context("user-a", generation = 1)
        var current: AuthenticatedRequestContext? = first
        val pending = CompletableDeferred<AccountReadResult<AccountLibrarySnapshot>>()
        val repository = FakeRepository(readPlaylists = { pending.await() })
        val owner = AccountLibraryStateOwner(repository, currentContext = { current }, requestScope = scope)

        owner.load(first)
        scope.advanceUntilIdle()
        current = context("user-a", generation = 2)
        pending.complete(AccountReadResult.Success(snapshot(first, "stale")))
        scope.advanceUntilIdle()
        assertEquals(AccountLibraryState.Loading, owner.state)

        val currentRepository = FakeRepository(
            readPlaylists = { AccountReadResult.Success(AccountLibrarySnapshot(current!!.accountIdentity, current!!.sessionGeneration, 9, emptyList(), null)) },
        )
        val currentOwner = AccountLibraryStateOwner(currentRepository, currentContext = { current }, requestScope = scope)
        currentOwner.load(requireNotNull(current))
        scope.advanceUntilIdle()

        assertEquals(AccountLibraryState.Empty, currentOwner.state)
    }

    @Test
    fun litePendingReadCannotCommitAfterLogoutOrSameUidBackendSwitch() {
        val scope = TestScope(StandardTestDispatcher())
        val lite = context("same-user", SessionGenerationAuthority(7, KugouSessionNamespace.LITE).current())
        val standard = context("same-user", SessionGenerationAuthority(7, KugouSessionNamespace.STANDARD).current())
        var current: AuthenticatedRequestContext? = lite
        val pending = CompletableDeferred<AccountReadResult<AccountLibrarySnapshot>>()
        val owner = AccountLibraryStateOwner(
            FakeRepository(readPlaylists = { pending.await() }),
            currentContext = { current },
            requestScope = scope,
        )

        owner.load(lite)
        scope.advanceUntilIdle()
        current = standard
        pending.complete(AccountReadResult.Success(snapshot(lite, "lite-stale")))
        scope.advanceUntilIdle()
        assertEquals(AccountLibraryState.Loading, owner.state)

        current = null
        owner.refreshAuthBinding()
        assertEquals(AccountLibraryState.Idle, owner.state)
    }

    @Test
    fun liteSameGenerationNewRuntimeIncarnationRejectsOldResult() {
        val scope = TestScope(StandardTestDispatcher())
        val first = context("same-user", SessionGenerationAuthority(9, KugouSessionNamespace.LITE).current())
        val replacement = context("same-user", SessionGenerationAuthority(9, KugouSessionNamespace.LITE).current())
        assertEquals(first.sessionGeneration.value, replacement.sessionGeneration.value)
        assertFalse(first.sessionGeneration.runtimeIncarnation == replacement.sessionGeneration.runtimeIncarnation)
        var current = first
        val pending = CompletableDeferred<AccountReadResult<AccountLibrarySnapshot>>()
        val owner = AccountLibraryStateOwner(
            FakeRepository(readPlaylists = { pending.await() }),
            currentContext = { current },
            requestScope = scope,
        )

        owner.load(first)
        scope.advanceUntilIdle()
        current = replacement
        pending.complete(AccountReadResult.Success(snapshot(first, "old-runtime")))
        scope.advanceUntilIdle()

        assertEquals(AccountLibraryState.Loading, owner.state)
    }

    @Test
    fun onDemandMembershipIsCachedOnlyForCurrentAccountAndSession() {
        val dispatcher = StandardTestDispatcher()
        val scope = TestScope(dispatcher)
        val currentContext = context("user-a", generation = 4)
        var current: AuthenticatedRequestContext? = currentContext
        val membershipPending = CompletableDeferred<AccountReadResult<AccountPlaylistTrackSnapshot>>()
        val repository = FakeRepository(
            readPlaylists = { AccountReadResult.Success(snapshot(currentContext, "list-1")) },
            readMembership = { _, _, providerType ->
                assertEquals(0, providerType)
                membershipPending.await()
            },
        )
        val owner = AccountLibraryStateOwner(repository, currentContext = { current }, requestScope = scope)
        owner.load(currentContext)
        scope.advanceUntilIdle()
        assertTrue(owner.state is AccountLibraryState.Content)

        owner.loadMembership("list-1")
        scope.advanceUntilIdle()
        val loading = owner.state as AccountLibraryState.Content
        assertEquals(AccountPlaylistMembershipState.Loading, loading.memberships["list-1"])

        current = context("user-a", generation = 5)
        membershipPending.complete(
            AccountReadResult.Success(AccountPlaylistTrackSnapshot("list-1", 0, 0, 0, emptyList())),
        )
        scope.advanceUntilIdle()

        val afterStale = owner.state as AccountLibraryState.Content
        assertEquals(AccountPlaylistMembershipState.Loading, afterStale.memberships["list-1"])
    }

    @Test
    fun missingProviderTypeFailsClosedBeforeMembershipRepositoryDispatch() {
        val scope = TestScope(StandardTestDispatcher())
        val context = context("user-a", generation = 4)
        val valid = snapshot(context, "list-1")
        val missingType = valid.copy(
            playlists = valid.playlists.map { playlist -> playlist.copy(providerType = null) },
        )
        var membershipReads = 0
        val repository = FakeRepository(
            readPlaylists = { AccountReadResult.Success(missingType) },
            readMembership = { _, _, _ ->
                membershipReads += 1
                error("Missing providerType must not dispatch membership read")
            },
        )
        val owner = AccountLibraryStateOwner(repository, currentContext = { context }, requestScope = scope)

        owner.load(context)
        scope.advanceUntilIdle()
        owner.loadMembership("list-1")
        scope.advanceUntilIdle()

        val content = owner.state as AccountLibraryState.Content
        assertEquals(0, membershipReads)
        assertEquals(
            AccountPlaylistMembershipState.Error(AccountReadFailure.InvalidResponse),
            content.memberships["list-1"],
        )
    }

    @Test
    fun oldMembershipCannotCommitIntoNewSnapshotThatRemovedItsList() {
        val scope = TestScope(StandardTestDispatcher())
        val context = context("user-a", generation = 4)
        var librarySnapshot = snapshot(context, "list-1")
        val pending = CompletableDeferred<AccountReadResult<AccountPlaylistTrackSnapshot>>()
        val repository = FakeRepository(
            readPlaylists = { AccountReadResult.Success(librarySnapshot) },
            readMembership = { _, _, _ -> pending.await() },
        )
        val owner = AccountLibraryStateOwner(repository, currentContext = { context }, requestScope = scope)
        owner.load(context)
        scope.advanceUntilIdle()
        owner.loadMembership("list-1")
        scope.advanceUntilIdle()

        librarySnapshot = snapshot(context, "list-2").copy(totalVersion = 6)
        owner.load(context)
        scope.advanceUntilIdle()
        val replacement = owner.state
        assertTrue(replacement is AccountLibraryState.Content)
        pending.complete(AccountReadResult.Success(AccountPlaylistTrackSnapshot(
            "list-1", 1, 1, 0,
            listOf(AccountPlaylistTrackMembership(
                RemoteCatalogRef(RemoteCatalogProvider.Kugou, RemoteCatalogEntityKind.Song, "old-song"),
                "old-file", null, null, 0,
            )),
        )))
        scope.advanceUntilIdle()

        assertEquals(replacement, owner.state)
        assertEquals(emptyMap<String, AccountPlaylistMembershipState>(),
            (owner.state as AccountLibraryState.Content).memberships)
    }

    @Test
    fun oldMembershipCannotCommitIntoNewSnapshotThatStillContainsItsList_butNewRequestCan() {
        val scope = TestScope(StandardTestDispatcher())
        val context = context("user-a", generation = 4)
        var librarySnapshot = snapshot(context, "list-1")
        val pending = CompletableDeferred<AccountReadResult<AccountPlaylistTrackSnapshot>>()
        var membershipReads = 0
        val repository = FakeRepository(
            readPlaylists = { AccountReadResult.Success(librarySnapshot) },
            readMembership = { _, _, _ ->
                membershipReads += 1
                if (membershipReads == 1) pending.await()
                else AccountReadResult.Success(AccountPlaylistTrackSnapshot("list-1", 0, 0, 0, emptyList()))
            },
        )
        val owner = AccountLibraryStateOwner(repository, currentContext = { context }, requestScope = scope)
        owner.load(context)
        scope.advanceUntilIdle()
        owner.loadMembership("list-1")
        scope.advanceUntilIdle()

        librarySnapshot = snapshot(context, "list-1").copy(totalVersion = 6)
        owner.load(context)
        scope.advanceUntilIdle()
        val replacement = owner.state
        assertTrue(replacement is AccountLibraryState.Content)
        pending.complete(AccountReadResult.Failure(AccountReadFailure.Transport))
        scope.advanceUntilIdle()
        assertEquals(replacement, owner.state)

        owner.loadMembership("list-1")
        scope.advanceUntilIdle()
        val current = owner.state as AccountLibraryState.Content
        assertEquals(6L, current.snapshot.totalVersion)
        assertEquals(AccountPlaylistMembershipState.Empty, current.memberships["list-1"])
    }

    @Test
    fun membershipResultCannotCommitAfterAccountIdentityChanges() {
        val scope = TestScope(StandardTestDispatcher())
        val first = context("user-a", generation = 4)
        var current = first
        val pending = CompletableDeferred<AccountReadResult<AccountPlaylistTrackSnapshot>>()
        val repository = FakeRepository(
            readPlaylists = { AccountReadResult.Success(snapshot(first, "list-1")) },
            readMembership = { _, _, _ -> pending.await() },
        )
        val owner = AccountLibraryStateOwner(repository, currentContext = { current }, requestScope = scope)
        owner.load(first)
        scope.advanceUntilIdle()
        owner.loadMembership("list-1")
        scope.advanceUntilIdle()

        current = context("user-b", generation = 4)
        pending.complete(AccountReadResult.Success(AccountPlaylistTrackSnapshot("list-1", 0, 0, 0, emptyList())))
        scope.advanceUntilIdle()

        assertEquals(AccountPlaylistMembershipState.Loading,
            (owner.state as AccountLibraryState.Content).memberships["list-1"])
    }

    @Test
    fun executorLocal409NeverCommitsAsLibraryOrMembershipState() {
        val dispatcher = StandardTestDispatcher()
        val scope = TestScope(dispatcher)
        val context = context("user-a", generation = 9)
        var current: AuthenticatedRequestContext? = context
        val staleLibrary = FakeRepository(
            readPlaylists = { AccountReadResult.Failure(AccountReadFailure.StaleSession) },
        )
        val libraryOwner = AccountLibraryStateOwner(staleLibrary, currentContext = { current }, requestScope = scope)

        libraryOwner.load(context)
        scope.advanceUntilIdle()
        // Stale-session transport must not publish data nor strand a completed Loading.
        assertEquals(AccountLibraryState.Error(AccountReadFailure.StaleSession), libraryOwner.state)

        val staleMembership = FakeRepository(
            readPlaylists = { AccountReadResult.Success(snapshot(context, "list-1")) },
            readMembership = { _, _, _ -> AccountReadResult.Failure(AccountReadFailure.StaleSession) },
        )
        val membershipOwner = AccountLibraryStateOwner(staleMembership, currentContext = { current }, requestScope = scope)
        membershipOwner.load(context)
        scope.advanceUntilIdle()
        membershipOwner.loadMembership("list-1")
        scope.advanceUntilIdle()

        val content = membershipOwner.state as AccountLibraryState.Content
        assertEquals(
            AccountPlaylistMembershipState.Error(AccountReadFailure.StaleSession),
            content.memberships["list-1"],
        )
    }

    @Test
    fun retryMembership_retriesOnlyFailedList_suppressesDuplicate_andDoesNotReloadRoot() {
        val scope = TestScope(StandardTestDispatcher())
        val context = context("user-a", generation = 12)
        var rootReads = 0
        var membershipReads = 0
        val retryPending = CompletableDeferred<AccountReadResult<AccountPlaylistTrackSnapshot>>()
        val repository = FakeRepository(
            readPlaylists = {
                rootReads += 1
                AccountReadResult.Success(snapshot(context, "list-1"))
            },
            readMembership = { _, providerListId, providerType ->
                assertEquals("list-1", providerListId)
                assertEquals(0, providerType)
                membershipReads += 1
                if (membershipReads == 1) AccountReadResult.Failure(AccountReadFailure.Transport) else retryPending.await()
            },
        )
        val owner = AccountLibraryStateOwner(repository, currentContext = { context }, requestScope = scope)

        owner.load(context)
        scope.advanceUntilIdle()
        owner.loadMembership("list-1")
        scope.advanceUntilIdle()
        assertEquals(
            AccountPlaylistMembershipState.Error(AccountReadFailure.Transport),
            (owner.state as AccountLibraryState.Content).memberships["list-1"],
        )

        owner.retryMembership("list-1")
        owner.retryMembership("list-1")
        scope.advanceUntilIdle()

        assertEquals(AccountPlaylistMembershipState.Loading, (owner.state as AccountLibraryState.Content).memberships["list-1"])
        assertEquals(1, rootReads)
        assertEquals(2, membershipReads)

        retryPending.complete(AccountReadResult.Success(nonEmptyMembership("list-1")))
        scope.advanceUntilIdle()

        assertTrue((owner.state as AccountLibraryState.Content).memberships["list-1"] is AccountPlaylistMembershipState.Content)
        assertEquals(1, rootReads)
        assertEquals(2, membershipReads)
    }

    @Test
    fun retryMembership_errorToLoadingToError_releasesGuardForLaterRetry() {
        val scope = TestScope(StandardTestDispatcher())
        val context = context("user-a", generation = 13)
        var membershipReads = 0
        val repository = FakeRepository(
            readPlaylists = { AccountReadResult.Success(snapshot(context, "list-1")) },
            readMembership = { _, _, _ ->
                membershipReads += 1
                if (membershipReads == 1) AccountReadResult.Failure(AccountReadFailure.Transport)
                else AccountReadResult.Failure(AccountReadFailure.RateLimited)
            },
        )
        val owner = AccountLibraryStateOwner(repository, currentContext = { context }, requestScope = scope)

        owner.load(context)
        scope.advanceUntilIdle()
        owner.loadMembership("list-1")
        scope.advanceUntilIdle()
        owner.retryMembership("list-1")
        assertEquals(AccountPlaylistMembershipState.Loading, (owner.state as AccountLibraryState.Content).memberships["list-1"])
        scope.advanceUntilIdle()

        assertEquals(
            AccountPlaylistMembershipState.Error(AccountReadFailure.RateLimited),
            (owner.state as AccountLibraryState.Content).memberships["list-1"],
        )
        owner.retryMembership("list-1")
        scope.advanceUntilIdle()
        assertEquals(3, membershipReads)
    }

    @Test
    fun retryMembership_favoritesErrorToLoadingToContent_reusesFavoritesProviderType() {
        val scope = TestScope(StandardTestDispatcher())
        val context = context("user-a", generation = 18)
        val favorites = playlist(
            listId = "favorites",
            systemKind = AccountPlaylistSystemKind.Favorites,
            relationship = AccountPlaylistRelationship.Owned,
            providerType = 1,
        )
        var membershipReads = 0
        val repository = FakeRepository(
            readPlaylists = {
                AccountReadResult.Success(
                    AccountLibrarySnapshot(
                        accountIdentity = context.accountIdentity,
                        sessionGeneration = context.sessionGeneration,
                        totalVersion = 7,
                        playlists = emptyList(),
                        favorites = favorites,
                    ),
                )
            },
            readMembership = { _, providerListId, providerType ->
                assertEquals("favorites", providerListId)
                assertEquals(1, providerType)
                membershipReads += 1
                if (membershipReads == 1) AccountReadResult.Failure(AccountReadFailure.Transport)
                else AccountReadResult.Success(nonEmptyMembership(providerListId))
            },
        )
        val owner = AccountLibraryStateOwner(repository, currentContext = { context }, requestScope = scope)

        owner.load(context)
        scope.advanceUntilIdle()
        owner.loadMembership("favorites")
        scope.advanceUntilIdle()
        assertEquals(
            AccountPlaylistMembershipState.Error(AccountReadFailure.Transport),
            (owner.state as AccountLibraryState.Content).memberships["favorites"],
        )

        owner.retryMembership("favorites")
        assertEquals(
            AccountPlaylistMembershipState.Loading,
            (owner.state as AccountLibraryState.Content).memberships["favorites"],
        )
        scope.advanceUntilIdle()

        assertTrue((owner.state as AccountLibraryState.Content).memberships["favorites"] is AccountPlaylistMembershipState.Content)
        assertEquals(2, membershipReads)
    }

    @Test
    fun retryMembership_staleSessionGenerationCannotCommit() {
        val scope = TestScope(StandardTestDispatcher())
        val first = context("user-a", generation = 14)
        var current = first
        var membershipReads = 0
        val pending = CompletableDeferred<AccountReadResult<AccountPlaylistTrackSnapshot>>()
        val repository = FakeRepository(
            readPlaylists = { AccountReadResult.Success(snapshot(first, "list-1")) },
            readMembership = { _, _, _ ->
                membershipReads += 1
                if (membershipReads == 1) AccountReadResult.Failure(AccountReadFailure.Transport) else pending.await()
            },
        )
        val owner = AccountLibraryStateOwner(repository, currentContext = { current }, requestScope = scope)

        owner.load(first)
        scope.advanceUntilIdle()
        owner.loadMembership("list-1")
        scope.advanceUntilIdle()
        owner.retryMembership("list-1")
        scope.advanceUntilIdle()
        current = context("user-a", generation = 15)
        pending.complete(AccountReadResult.Success(nonEmptyMembership("list-1")))
        scope.advanceUntilIdle()

        assertEquals(AccountPlaylistMembershipState.Loading, (owner.state as AccountLibraryState.Content).memberships["list-1"])
    }

    @Test
    fun retryMembership_rootSnapshotChangePreventsStaleCommit() {
        val scope = TestScope(StandardTestDispatcher())
        val context = context("user-a", generation = 16)
        var librarySnapshot = snapshot(context, "list-1")
        var membershipReads = 0
        val pending = CompletableDeferred<AccountReadResult<AccountPlaylistTrackSnapshot>>()
        val repository = FakeRepository(
            readPlaylists = { AccountReadResult.Success(librarySnapshot) },
            readMembership = { _, _, _ ->
                membershipReads += 1
                if (membershipReads == 1) AccountReadResult.Failure(AccountReadFailure.Transport) else pending.await()
            },
        )
        val owner = AccountLibraryStateOwner(repository, currentContext = { context }, requestScope = scope)

        owner.load(context)
        scope.advanceUntilIdle()
        owner.loadMembership("list-1")
        scope.advanceUntilIdle()
        owner.retryMembership("list-1")
        scope.advanceUntilIdle()

        librarySnapshot = snapshot(context, "list-1").copy(totalVersion = 99)
        owner.load(context)
        scope.advanceUntilIdle()
        val replacement = owner.state
        pending.complete(AccountReadResult.Success(nonEmptyMembership("list-1")))
        scope.advanceUntilIdle()

        assertEquals(replacement, owner.state)
        assertTrue((owner.state as AccountLibraryState.Content).memberships.isEmpty())
    }

    @Test
    fun missingProviderType_emitsSanitizedProviderTypeSnapshotReason_withoutDispatch() {
        val scope = TestScope(StandardTestDispatcher())
        val context = context("user-a", generation = 17)
        val valid = snapshot(context, "list-1")
        val missingType = valid.copy(playlists = valid.playlists.map { it.copy(providerType = null) })
        val diagnostics = mutableListOf<AccountMembershipDiagnostic>()
        var membershipReads = 0
        val repository = FakeRepository(
            readPlaylists = { AccountReadResult.Success(missingType) },
            readMembership = { _, _, _ -> membershipReads += 1; error("must not dispatch") },
        )
        val owner = AccountLibraryStateOwner(
            repository,
            currentContext = { context },
            requestScope = scope,
            diagnosticSink = diagnostics::add,
        )

        owner.load(context)
        scope.advanceUntilIdle()
        owner.loadMembership("list-1")
        scope.advanceUntilIdle()

        assertEquals(0, membershipReads)
        assertEquals(AccountMembershipFailReason.PROVIDER_TYPE_NOT_IN_SNAPSHOT, diagnostics.single().failReason)
        assertEquals(AccountMembershipListKind.ORDINARY, diagnostics.single().listKind)
        assertFalse(diagnostics.single().attemptCorrelationId.isBlank())
    }

    private fun snapshot(context: AuthenticatedRequestContext, listId: String): AccountLibrarySnapshot =
        AccountLibrarySnapshot(
            accountIdentity = context.accountIdentity,
            sessionGeneration = context.sessionGeneration,
            totalVersion = 5,
            playlists = listOf(
                AccountPlaylistMembership(
                    providerListId = listId,
                    canonicalPlaylist = null,
                    relationship = AccountPlaylistRelationship.Unknown,
                    providerType = 0,
                    providerListVersion = null,
                    title = "List",
                    description = null,
                    artworkUrl = null,
                    creator = null,
                    providerPrivateFlag = null,
                    providerPublishFlag = null,
                    providerDefaultFlag = null,
                    trackCount = 0,
                    providerSort = null,
                    createdAt = null,
                    updatedAt = null,
                    systemKind = AccountPlaylistSystemKind.Regular,
                    tags = emptyList(),
                ),
            ),
            favorites = null,
        )

    private fun playlist(
        listId: String,
        systemKind: AccountPlaylistSystemKind = AccountPlaylistSystemKind.Regular,
        relationship: AccountPlaylistRelationship = AccountPlaylistRelationship.Unknown,
        providerType: Int = 0,
    ) = AccountPlaylistMembership(
        providerListId = listId,
        canonicalPlaylist = null,
        relationship = relationship,
        providerType = providerType,
        providerListVersion = 1,
        title = "List",
        description = null,
        artworkUrl = null,
        creator = null,
        providerPrivateFlag = null,
        providerPublishFlag = null,
        trackCount = null,
        providerSort = null,
        createdAt = null,
        updatedAt = null,
        systemKind = systemKind,
        providerDefaultFlag = null,
        tags = emptyList(),
    )

    private fun nonEmptyMembership(providerListId: String) = AccountPlaylistTrackSnapshot(
        providerListId = providerListId,
        providerTotalCount = 1,
        rawRowCount = 1,
        unresolvedRowCount = 0,
        items = listOf(
            AccountPlaylistTrackMembership(
                canonicalSong = RemoteCatalogRef(RemoteCatalogProvider.Kugou, RemoteCatalogEntityKind.Song, "song-1"),
                providerFileId = "file-1",
                providerFsort = null,
                collectTime = null,
                providerPosition = 0,
            ),
        ),
    )

    private fun context(user: String, generation: Long): AuthenticatedRequestContext = AuthenticatedRequestContext(
        accountIdentity = AccountIdentity(AccountProvider.KUGOU, user),
        sessionGeneration = SessionGeneration(generation),
        provider = AccountProvider.KUGOU,
        deviceContext = AuthenticatedDeviceContext("mid", "uuid", null, "android"),
        executor = AuthenticatedRequestExecutor { AuthenticatedResponse(500, "unused") },
    )

    private fun context(user: String, generation: SessionGeneration): AuthenticatedRequestContext =
        AuthenticatedRequestContext(
            accountIdentity = AccountIdentity(AccountProvider.KUGOU, user),
            sessionGeneration = generation,
            provider = AccountProvider.KUGOU,
            deviceContext = AuthenticatedDeviceContext("mid", "uuid", null, "android"),
            executor = AuthenticatedRequestExecutor { AuthenticatedResponse(500, "unused") },
            sessionNamespace = generation.namespace,
        )

    private class FakeRepository(
        private val readPlaylists: suspend (AuthenticatedRequestContext) -> AccountReadResult<AccountLibrarySnapshot>,
        private val readMembership: suspend (AuthenticatedRequestContext, String, Int) -> AccountReadResult<AccountPlaylistTrackSnapshot> = { _, _, _ ->
            error("Unexpected membership read")
        },
    ) : AccountReadRepository {
        override suspend fun readPlaylists(context: AuthenticatedRequestContext): AccountReadResult<AccountLibrarySnapshot> =
            readPlaylists.invoke(context)

        override suspend fun readPlaylistMembership(
            context: AuthenticatedRequestContext,
            providerListId: String,
            providerType: Int,
        ): AccountReadResult<AccountPlaylistTrackSnapshot> = readMembership(context, providerListId, providerType)
    }
}
