package com.wenking.samoyedmusic.feature.account.write

import com.wenking.samoyedmusic.core.model.RemoteCatalogEntityKind
import com.wenking.samoyedmusic.core.model.RemoteCatalogProvider
import com.wenking.samoyedmusic.core.model.RemoteCatalogRef
import com.wenking.samoyedmusic.core.remote.KugouBackend
import com.wenking.samoyedmusic.feature.account.auth.accountCollectionMutationUiContextOrNull
import com.wenking.samoyedmusic.feature.account.auth.AccountIdentity
import com.wenking.samoyedmusic.feature.account.auth.AccountProvider
import com.wenking.samoyedmusic.feature.account.auth.AuthenticatedDeviceContext
import com.wenking.samoyedmusic.feature.account.auth.AuthenticatedRequestContext
import com.wenking.samoyedmusic.feature.account.auth.AuthenticatedRequestExecutor
import com.wenking.samoyedmusic.feature.account.auth.AuthenticatedResponse
import com.wenking.samoyedmusic.feature.account.auth.KugouSessionNamespace
import com.wenking.samoyedmusic.feature.account.auth.MutationAdmission
import com.wenking.samoyedmusic.feature.account.auth.MutationAuthorityEpoch
import com.wenking.samoyedmusic.feature.account.auth.SessionGeneration
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class AccountWriteStateOwnerTest {
    @Test
    fun liteUiContext_admitsCreateOnce_andBackendChangeRevokesFurtherOwnerWrites() {
        val scope = TestScope(StandardTestDispatcher())
        val lite = context("lite-user", 71, namespace = KugouSessionNamespace.LITE)
        var selectedBackend = KugouBackend.LITE
        var providerDispatches = 0
        val owner = AccountWriteStateOwner(
            repository = FakeWriteRepository(
                favorite = { _, _ -> error("unexpected") },
                create = { captured, _ ->
                    assertEquals(KugouSessionNamespace.LITE, captured.sessionNamespace)
                    providerDispatches++
                    AccountWriteOutcome.Succeeded("verified-list")
                },
            ),
            currentContext = {
                accountCollectionMutationUiContextOrNull(selectedBackend, lite)
            },
            requestScope = scope,
        )
        val ui = accountCollectionMutationUiContextOrNull(KugouBackend.LITE, lite)
        assertTrue(ui === lite)
        owner.createPlaylist(requireNotNull(ui), CreatePlaylistCommand("Test", 0))
        scope.advanceUntilIdle()
        assertEquals(1, providerDispatches)
        assertTrue(owner.state is AccountWriteState.Succeeded)

        selectedBackend = KugouBackend.STANDARD
        owner.refreshAuthBinding()
        owner.createPlaylist(lite, CreatePlaylistCommand("Stale", 0))
        scope.advanceUntilIdle()
        assertEquals(1, providerDispatches)
        assertEquals(AccountWriteState.Idle, owner.state)
    }

    @Test
    fun ambiguousCreateRefreshesRootReadOnlyButNeverClaimsReconciledSuccess() {
        val scope = TestScope(StandardTestDispatcher())
        val ctx = context("user-a", 1)
        val outcomes = ArrayDeque<AccountWriteOutcome>().apply {
            add(AccountWriteOutcome.AmbiguousCreateOutcome)
            add(AccountWriteOutcome.Succeeded("created-42"))
            add(AccountWriteOutcome.Failed(AccountWriteFailure.GenericProviderFailure))
        }
        var reconciledSuccessRefreshes = 0
        var ambiguousCreateRootRefreshes = 0
        val owner = AccountWriteStateOwner(
            repository = FakeWriteRepository(
                favorite = { _, _ -> error("unexpected") },
                create = { _, _ -> outcomes.removeFirst() },
            ),
            currentContext = { ctx },
            requestScope = scope,
            onReconciledSuccess = { reconciledSuccessRefreshes++ },
            onUnverifiedCreate = { ambiguousCreateRootRefreshes++ },
        )
        owner.createPlaylist(ctx, CreatePlaylistCommand("Verify", 0))
        scope.advanceUntilIdle()
        assertTrue(owner.state is AccountWriteState.Ambiguous)
        assertEquals(0, reconciledSuccessRefreshes)
        assertEquals(1, ambiguousCreateRootRefreshes)

        owner.createPlaylist(ctx, CreatePlaylistCommand("Confirmed", 0))
        scope.advanceUntilIdle()
        assertTrue(owner.state is AccountWriteState.Succeeded)
        assertEquals(1, reconciledSuccessRefreshes)
        assertEquals(1, ambiguousCreateRootRefreshes)

        owner.createPlaylist(ctx, CreatePlaylistCommand("Rejected", 0))
        scope.advanceUntilIdle()
        assertTrue(owner.state is AccountWriteState.Failed)
        assertEquals(1, reconciledSuccessRefreshes)
        assertEquals(1, ambiguousCreateRootRefreshes)
    }

    @Test
    fun staleAmbiguousCreateNeverRefreshesAnotherAccountRoot() {
        val scope = TestScope(StandardTestDispatcher())
        val original = context("user-a", 1)
        var current = original
        val pending = CompletableDeferred<AccountWriteOutcome>()
        var unverifiedRefreshes = 0
        val owner = AccountWriteStateOwner(
            repository = FakeWriteRepository(
                favorite = { _, _ -> error("unexpected") },
                create = { _, _ -> pending.await() },
            ),
            currentContext = { current },
            requestScope = scope,
            onUnverifiedCreate = { unverifiedRefreshes++ },
        )
        owner.createPlaylist(original, CreatePlaylistCommand("Verify", 0))
        scope.advanceUntilIdle()
        current = context("user-b", 2)
        owner.refreshAuthBinding()
        pending.complete(AccountWriteOutcome.AmbiguousCreateOutcome)
        scope.advanceUntilIdle()
        assertEquals(0, unverifiedRefreshes)
        assertEquals(AccountWriteState.Idle, owner.state)
    }

    @Test
    fun reconciledPartialRemovePublishesPartialAndRefreshesAuthoritativeLibraryOnce() {
        val scope = TestScope(StandardTestDispatcher())
        val ctx = context("user-a", 1)
        val removed = song().canonicalSong
        val stillPresent = RemoteCatalogRef(RemoteCatalogProvider.Kugou, RemoteCatalogEntityKind.Song, "song-2")
        val partial = AccountWriteOutcome.Partial(setOf(removed), setOf(stillPresent))
        var refreshes = 0
        val owner = AccountWriteStateOwner(
            repository = FakeWriteRepository(
                favorite = { _, _ -> error("unexpected") },
                remove = { _, _, _ -> AccountWriteMultiTargetResult(listOf(AccountWriteTargetResult("owned", partial))) },
            ),
            currentContext = { ctx },
            requestScope = scope,
            onReconciledSuccess = { refreshes += 1 },
        )

        owner.removeTracksFromOwnedPlaylists(ctx, listOf("owned"), listOf(removed, stillPresent))
        scope.advanceUntilIdle()

        val state = owner.state as AccountWriteState.Partial
        assertEquals(partial, (state.result as AccountWritePublishedResult.Multi).result.targets.single().outcome)
        assertEquals(1, refreshes)
    }

    @Test
    fun succeededRefreshesOnceWhileFailedAndAmbiguousDoNotRefresh() {
        val scope = TestScope(StandardTestDispatcher())
        val ctx = context("user-a", 1)
        val outcomes = ArrayDeque<AccountWriteOutcome>().apply {
            add(AccountWriteOutcome.Succeeded())
            add(AccountWriteOutcome.Failed(AccountWriteFailure.GenericProviderFailure))
            add(AccountWriteOutcome.Ambiguous)
        }
        var refreshes = 0
        val owner = AccountWriteStateOwner(
            repository = FakeWriteRepository(favorite = { _, _ -> outcomes.removeFirst() }),
            currentContext = { ctx },
            requestScope = scope,
            onReconciledSuccess = { refreshes += 1 },
        )

        owner.favoriteSong(ctx, song())
        scope.advanceUntilIdle()
        assertTrue(owner.state is AccountWriteState.Succeeded)
        assertEquals(1, refreshes)

        owner.favoriteSong(ctx, song())
        scope.advanceUntilIdle()
        assertTrue(owner.state is AccountWriteState.Failed)
        assertEquals(1, refreshes)

        owner.favoriteSong(ctx, song())
        scope.advanceUntilIdle()
        assertTrue(owner.state is AccountWriteState.Ambiguous)
        assertEquals(1, refreshes)
    }

    @Test
    fun authBindingChangeClearsPendingWriteStateWithoutPublishingOldSessionResult() {
        val scope = TestScope(StandardTestDispatcher())
        val first = context("user-a", 1)
        var current: AuthenticatedRequestContext? = first
        val pending = CompletableDeferred<AccountWriteOutcome>()
        val owner = AccountWriteStateOwner(
            repository = FakeWriteRepository(favorite = { _, _ -> pending.await() }),
            currentContext = { current },
            requestScope = scope,
        )

        owner.refreshAuthBinding()
        owner.favoriteSong(first, song())
        scope.advanceUntilIdle()
        assertTrue(owner.state is AccountWriteState.Pending)

        current = context("user-a", 2)
        owner.refreshAuthBinding()
        assertEquals(AccountWriteState.Idle, owner.state)
        pending.complete(AccountWriteOutcome.Succeeded())
        scope.advanceUntilIdle()
        assertEquals(AccountWriteState.Idle, owner.state)
    }

    @Test
    fun stalePartialRemoveAfterAccountAndSessionChangeDoesNotPublishOrRefresh() {
        val scope = TestScope(StandardTestDispatcher())
        val original = context("user-a", 1)
        var current = original
        val pending = CompletableDeferred<AccountWriteMultiTargetResult>()
        val removed = song().canonicalSong
        val stillPresent = RemoteCatalogRef(RemoteCatalogProvider.Kugou, RemoteCatalogEntityKind.Song, "song-2")
        val partial = AccountWriteOutcome.Partial(setOf(removed), setOf(stillPresent))
        var refreshes = 0
        val owner = AccountWriteStateOwner(
            repository = FakeWriteRepository(
                favorite = { _, _ -> error("unexpected") },
                remove = { _, _, _ -> pending.await() },
            ),
            currentContext = { current },
            requestScope = scope,
            onReconciledSuccess = { refreshes += 1 },
        )

        owner.removeTracksFromOwnedPlaylists(original, listOf("owned"), listOf(removed, stillPresent))
        scope.advanceUntilIdle()
        assertTrue(owner.state is AccountWriteState.Pending)

        current = context("user-b", 2)
        owner.refreshAuthBinding()
        assertEquals(AccountWriteState.Idle, owner.state)
        pending.complete(AccountWriteMultiTargetResult(listOf(AccountWriteTargetResult("owned", partial))))
        scope.advanceUntilIdle()

        assertEquals(AccountWriteState.Idle, owner.state)
        assertEquals(0, refreshes)
    }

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

    @Test
    fun staleCapturedContextIsRejectedBeforeSingleRepositoryDispatch() {
        val scope = TestScope(StandardTestDispatcher())
        val stale = context("same-user", 7, KugouSessionNamespace.STANDARD)
        var current: AuthenticatedRequestContext? = null
        var repositoryCalls = 0
        val owner = AccountWriteStateOwner(
            repository = FakeWriteRepository(
                favorite = { _, _ ->
                    repositoryCalls += 1
                    AccountWriteOutcome.Succeeded()
                },
            ),
            currentContext = { current },
            requestScope = scope,
        )

        owner.favoriteSong(stale, song())
        scope.advanceUntilIdle()

        assertEquals(0, repositoryCalls)
        assertEquals(AccountWriteState.Idle, owner.state)
    }

    @Test
    fun backendSwitchBeforeCoroutineDispatchRejectsStaleWriteWithoutRepositoryCall() {
        val scope = TestScope(StandardTestDispatcher())
        val standard = context("same-user", 9, KugouSessionNamespace.STANDARD)
        val lite = context("same-user", 9, KugouSessionNamespace.LITE)
        var current: AuthenticatedRequestContext? = standard
        var repositoryCalls = 0
        val owner = AccountWriteStateOwner(
            repository = FakeWriteRepository(
                favorite = { _, _ ->
                    repositoryCalls += 1
                    AccountWriteOutcome.Succeeded()
                },
            ),
            currentContext = { current },
            requestScope = scope,
        )

        owner.favoriteSong(standard, song())
        assertTrue(owner.state is AccountWriteState.Pending)
        current = lite
        scope.advanceUntilIdle()

        assertEquals(0, repositoryCalls)
        assertEquals(AccountWriteState.Idle, owner.state)
    }

    @Test
    fun sameNumericUidAcrossNamespacesCannotAdmitStaleMultiWrite() {
        val scope = TestScope(StandardTestDispatcher())
        val standard = context("same-user", 11, KugouSessionNamespace.STANDARD)
        val lite = context("same-user", 11, KugouSessionNamespace.LITE)
        var current: AuthenticatedRequestContext? = lite
        var repositoryCalls = 0
        val owner = AccountWriteStateOwner(
            repository = FakeWriteRepository(
                favorite = { _, _ -> error("unexpected") },
                remove = { _, _, _ ->
                    repositoryCalls += 1
                    AccountWriteMultiTargetResult(emptyList())
                },
            ),
            currentContext = { current },
            requestScope = scope,
        )

        owner.removeTracksFromOwnedPlaylists(
            standard,
            listOf("owned"),
            listOf(song().canonicalSong),
        )
        scope.advanceUntilIdle()

        assertEquals(0, repositoryCalls)
        assertEquals(AccountWriteState.Idle, owner.state)
    }

    @Test
    fun backendSwitchBeforeMultiCoroutineDispatchRejectsStaleWriteWithoutRepositoryCall() {
        val scope = TestScope(StandardTestDispatcher())
        val standard = context("user-a", 13, KugouSessionNamespace.STANDARD)
        val lite = context("user-a", 13, KugouSessionNamespace.LITE)
        var current: AuthenticatedRequestContext? = standard
        var repositoryCalls = 0
        val owner = AccountWriteStateOwner(
            repository = FakeWriteRepository(
                favorite = { _, _ -> error("unexpected") },
                remove = { _, _, _ ->
                    repositoryCalls += 1
                    AccountWriteMultiTargetResult(emptyList())
                },
            ),
            currentContext = { current },
            requestScope = scope,
        )

        owner.removeTracksFromOwnedPlaylists(
            standard,
            listOf("owned"),
            listOf(song().canonicalSong),
        )
        assertTrue(owner.state is AccountWriteState.Pending)
        current = lite
        scope.advanceUntilIdle()

        assertEquals(0, repositoryCalls)
        assertEquals(AccountWriteState.Idle, owner.state)
    }

    @Test
    fun capturedMutationAdmission_isOneShotEvenWhenAuthorityStaysCurrent() {
        var revision = 7L
        val authority = MutationAuthorityEpoch { revision }
        val admission = authority.capture { true }
        var claims = 0
        assertTrue(admission.tryClaim { claims += 1; true })
        assertFalse(admission.tryClaim { claims += 1; true })
        assertEquals(1, claims)
    }

    @Test
    fun songPreSuspended_thenStandardLiteStandardAba_revokesBeforeProviderDispatch() {
        val scope = TestScope(StandardTestDispatcher())
        val standard = context("same-user", 31, KugouSessionNamespace.STANDARD)
        val lite = context("same-user", 31, KugouSessionNamespace.LITE)
        var current: AuthenticatedRequestContext? = standard
        var backendRevision = 100L
        val enteredPre = CompletableDeferred<Unit>()
        val releasePre = CompletableDeferred<Unit>()
        var providerDispatches = 0
        val owner = AccountWriteStateOwner(
            repository = FakeWriteRepository(
                favorite = { _, _ -> error("legacy path must not be used") },
                favoriteWithAdmission = { _, _, admission ->
                    enteredPre.complete(Unit)
                    releasePre.await()
                    if (admission.tryClaim { true }) {
                        providerDispatches += 1
                        AccountWriteOutcome.Succeeded()
                    } else {
                        AccountWriteOutcome.Failed(AccountWriteFailure.StaleSession)
                    }
                },
            ),
            currentContext = { current },
            currentBackendAuthorityRevision = { backendRevision },
            requestScope = scope,
        )
        owner.favoriteSong(standard, song())
        scope.runCurrent()
        assertTrue("repository PRE must actually be suspended", enteredPre.isCompleted)
        assertEquals(0, providerDispatches)
        current = lite
        backendRevision += 1
        owner.refreshAuthBinding()
        current = standard
        backendRevision += 1
        owner.refreshAuthBinding()
        releasePre.complete(Unit)
        scope.advanceUntilIdle()
        assertEquals("revoked ABA intent must dispatch zero provider writes", 0, providerDispatches)
        assertEquals(AccountWriteState.Idle, owner.state)
    }

    @Test
    fun createPreSuspended_sameAccountBackendRevisionChange_revokesBeforeDispatch() {
        val scope = TestScope(StandardTestDispatcher())
        val standard = context("same-user", 32, KugouSessionNamespace.STANDARD)
        var backendRevision = 200L
        val enteredPre = CompletableDeferred<Unit>()
        val releasePre = CompletableDeferred<Unit>()
        var providerDispatches = 0
        val owner = AccountWriteStateOwner(
            repository = FakeWriteRepository(
                favorite = { _, _ -> error("unexpected") },
                createWithAdmission = { _, _, admission ->
                    enteredPre.complete(Unit)
                    releasePre.await()
                    if (admission.tryClaim { true }) {
                        providerDispatches += 1
                        AccountWriteOutcome.Succeeded("created")
                    } else {
                        AccountWriteOutcome.Failed(AccountWriteFailure.StaleSession)
                    }
                },
            ),
            currentContext = { standard },
            currentBackendAuthorityRevision = { backendRevision },
            requestScope = scope,
        )
        owner.createPlaylist(standard, CreatePlaylistCommand("Test", 0))
        scope.runCurrent()
        assertTrue(enteredPre.isCompleted)
        backendRevision += 1
        owner.refreshAuthBinding()
        releasePre.complete(Unit)
        scope.advanceUntilIdle()
        assertEquals(0, providerDispatches)
        assertEquals(AccountWriteState.Idle, owner.state)
    }

    @Test
    fun batchUsesFreshAdmissionPerTargetAfterRevisionChange() {
        val scope = TestScope(StandardTestDispatcher())
        val ctx = context("same-user", 33)
        var revision = 300L
        var sends = 0
        lateinit var owner: AccountWriteStateOwner
        owner = AccountWriteStateOwner(
            repository = FakeWriteRepository(
                favorite = { _, _ -> error("unexpected") },
                removeWithAdmissionFactory = { _, ids, _, nextAdmission ->
                    val results = mutableListOf<AccountWriteTargetResult>()
                    if (nextAdmission().tryClaim { true }) {
                        sends += 1
                        results += AccountWriteTargetResult(ids[0], AccountWriteOutcome.Succeeded())
                    }
                    revision += 1
                    owner.refreshAuthBinding()
                    val second = if (nextAdmission().tryClaim { true }) {
                        sends += 1
                        AccountWriteOutcome.Succeeded()
                    } else {
                        AccountWriteOutcome.Failed(AccountWriteFailure.StaleSession)
                    }
                    results += AccountWriteTargetResult(ids[1], second)
                    AccountWriteMultiTargetResult(results)
                },
            ),
            currentContext = { ctx },
            currentBackendAuthorityRevision = { revision },
            requestScope = scope,
        )
        owner.removeTracksFromOwnedPlaylists(ctx, listOf("a", "b"), listOf(song().canonicalSong))
        scope.advanceUntilIdle()
        assertEquals(1, sends)
        assertEquals(AccountWriteState.Idle, owner.state)
    }

    @Test
    fun renameFromOldAccountCannotPublishOrRefreshAfterAuthorityChanges() {
        val scope = TestScope(StandardTestDispatcher())
        val original = context("user-a", 21)
        var current: AuthenticatedRequestContext? = original
        val pending = CompletableDeferred<AccountWriteOutcome>()
        var refreshes = 0
        val owner = AccountWriteStateOwner(
            repository = FakeWriteRepository(
                favorite = { _, _ -> error("unexpected") },
                rename = { _, _ -> pending.await() },
            ),
            currentContext = { current },
            requestScope = scope,
            onReconciledSuccess = { refreshes += 1 },
        )

        owner.renameOwnedPlaylist(original, RenameOwnedPlaylistCommand("3003", "Renamed"))
        scope.advanceUntilIdle()
        assertTrue(owner.state is AccountWriteState.Pending)

        current = context("user-b", 22)
        owner.refreshAuthBinding()
        assertEquals(AccountWriteState.Idle, owner.state)
        pending.complete(AccountWriteOutcome.Succeeded(providerListId = "3003"))
        scope.advanceUntilIdle()

        assertEquals(AccountWriteState.Idle, owner.state)
        assertEquals(0, refreshes)
    }

    @Test
    fun liteFirstCollectionTransparentlyPreparesDeviceAndContinuesSameAccountRefreshOnce() {
        val scope = TestScope(StandardTestDispatcher())
        val before = context("lite-user", 40, KugouSessionNamespace.LITE, dfid = null)
        val after = context("lite-user", 41, KugouSessionNamespace.LITE, dfid = "registered-dfid")
        var current: AuthenticatedRequestContext? = before
        var preparations = 0
        var writes = 0
        val owner = AccountWriteStateOwner(
            repository = FakeWriteRepository(
                favorite = { _, _ -> error("admission overload expected") },
                favoriteWithAdmission = { captured, _, admission ->
                    assertEquals(after, captured)
                    assertTrue(admission.tryClaim { true })
                    writes++
                    AccountWriteOutcome.Succeeded()
                },
            ),
            currentContext = { current },
            requestScope = scope,
            prepareLiteCollectionContext = { captured ->
                assertEquals(before, captured)
                preparations++
                current = after
                after
            },
        )

        owner.favoriteSong(before, song())
        scope.advanceUntilIdle()

        assertEquals(1, preparations)
        assertEquals(1, writes)
        assertTrue(owner.state is AccountWriteState.Succeeded)
    }

    @Test
    fun liteFirstCollectionSurvivesSameCauseRestoringNullAndWritesExactlyOnce() {
        val scope = TestScope(StandardTestDispatcher())
        val before = context("lite-user", 45, KugouSessionNamespace.LITE, dfid = null)
        val after = context("lite-user", 46, KugouSessionNamespace.LITE, dfid = "registered-dfid")
        var current: AuthenticatedRequestContext? = before
        var restoringSameAccount = false
        var writes = 0
        val prepared = CompletableDeferred<AuthenticatedRequestContext?>()
        val owner = AccountWriteStateOwner(
            repository = FakeWriteRepository(
                favorite = { _, _ -> error("admission overload expected") },
                favoriteWithAdmission = { captured, _, admission ->
                    assertEquals(after, captured)
                    assertTrue(admission.tryClaim { true })
                    writes++
                    AccountWriteOutcome.Succeeded()
                },
            ),
            currentContext = { current },
            requestScope = scope,
            preserveLitePreparationWithoutContext = { restoringSameAccount },
            prepareLiteCollectionContext = { prepared.await() },
        )

        owner.favoriteSong(before, song())
        scope.runCurrent()
        current = null
        restoringSameAccount = true
        owner.refreshAuthBinding()
        assertTrue(owner.state is AccountWriteState.Pending)

        current = after
        restoringSameAccount = false
        owner.refreshAuthBinding()
        assertTrue(owner.state is AccountWriteState.Pending)
        prepared.complete(after)
        scope.advanceUntilIdle()

        assertEquals(1, writes)
        assertTrue(owner.state is AccountWriteState.Succeeded)
    }

    @Test
    fun litePreparationRealLogoutCancelsOldIntentEvenIfSameAccountLaterReturns() {
        val scope = TestScope(StandardTestDispatcher())
        val before = context("lite-user", 47, KugouSessionNamespace.LITE, dfid = null)
        val relogin = context("lite-user", 49, KugouSessionNamespace.LITE, dfid = "registered-dfid")
        var current: AuthenticatedRequestContext? = before
        var writes = 0
        val prepared = CompletableDeferred<AuthenticatedRequestContext?>()
        val owner = AccountWriteStateOwner(
            repository = FakeWriteRepository(
                favorite = { _, _ -> writes++; AccountWriteOutcome.Succeeded() },
            ),
            currentContext = { current },
            requestScope = scope,
            preserveLitePreparationWithoutContext = { false },
            prepareLiteCollectionContext = { prepared.await() },
        )

        owner.favoriteSong(before, song())
        scope.runCurrent()
        current = null
        owner.refreshAuthBinding()
        assertEquals(AccountWriteState.Idle, owner.state)
        current = relogin
        owner.refreshAuthBinding()
        prepared.complete(relogin)
        scope.advanceUntilIdle()

        assertEquals(0, writes)
        assertEquals(AccountWriteState.Idle, owner.state)
    }

    @Test
    fun liteGidPlaylistStateCarriesExactAccountSessionTargetAndWriteGeneration() {
        val scope = TestScope(StandardTestDispatcher())
        val auth = context("lite-user", 52, KugouSessionNamespace.LITE, dfid = "registered-dfid")
        val source = LitePlaylistSourceIdentity(
            creatorUserId = "99",
            sourceListId = "1234",
            sourceGlobalId = "collection_3_99_1234_0",
        )
        val command = SavePlaylistCommand(
            canonicalPlaylist = RemoteCatalogRef(
                RemoteCatalogProvider.Kugou,
                RemoteCatalogEntityKind.Playlist,
                "remote-playlist",
            ),
            name = "Remote",
            providerPrivateFlag = 0,
            liteSourceIdentity = source,
        )
        val owner = AccountWriteStateOwner(
            repository = FakeWriteRepository(
                favorite = { _, _ -> error("unexpected") },
                save = { _, _ -> AccountWriteOutcome.Succeeded(providerListId = "9001") },
            ),
            currentContext = { auth },
            requestScope = scope,
        )

        owner.savePlaylist(auth, command)
        val pending = owner.state as AccountWriteState.Pending
        assertEquals(auth.accountIdentity, pending.operationScope?.accountIdentity)
        assertEquals(auth.sessionGeneration, pending.operationScope?.sessionGeneration)
        assertEquals(KugouSessionNamespace.LITE, pending.operationScope?.namespace)
        assertEquals("playlist_save", pending.operationScope?.operationKind)
        assertEquals("lite-gid:collection_3_99_1234_0", pending.operationScope?.targetKey)
        assertEquals(pending.operationGeneration, pending.operationScope?.operationGeneration)

        scope.advanceUntilIdle()
        val succeeded = owner.state as AccountWriteState.Succeeded
        assertEquals(pending.operationScope, succeeded.operationScope)
    }

    @Test
    fun liteCollectionPreparationAccountSwitchDiscardsOldIntentWithoutProviderWrite() {
        val scope = TestScope(StandardTestDispatcher())
        val before = context("lite-a", 50, KugouSessionNamespace.LITE, dfid = null)
        val other = context("lite-b", 51, KugouSessionNamespace.LITE, dfid = "registered-dfid")
        var current: AuthenticatedRequestContext? = before
        var writes = 0
        val owner = AccountWriteStateOwner(
            repository = FakeWriteRepository(
                favorite = { _, _ -> writes++; AccountWriteOutcome.Succeeded() },
            ),
            currentContext = { current },
            requestScope = scope,
            prepareLiteCollectionContext = {
                current = other
                other
            },
        )

        owner.favoriteSong(before, song())
        scope.advanceUntilIdle()

        assertEquals(0, writes)
        assertEquals(AccountWriteState.Idle, owner.state)
    }

    @Test
    fun liteCollectionUnknownPreparationOutcomeFailsRecoverablyWithoutMutationReplay() {
        val scope = TestScope(StandardTestDispatcher())
        val before = context("lite-user", 60, KugouSessionNamespace.LITE, dfid = null)
        var writes = 0
        val owner = AccountWriteStateOwner(
            repository = FakeWriteRepository(
                favorite = { _, _ -> writes++; AccountWriteOutcome.Succeeded() },
            ),
            currentContext = { before },
            requestScope = scope,
            prepareLiteCollectionContext = { null },
        )

        owner.favoriteSong(before, song())
        scope.advanceUntilIdle()

        assertEquals(0, writes)
        assertTrue(owner.state is AccountWriteState.Failed)
    }

    private fun song() = AccountWriteSong(
        canonicalSong = RemoteCatalogRef(RemoteCatalogProvider.Kugou, RemoteCatalogEntityKind.Song, "song-1"),
        providerHash = "hash",
        name = "Song",
        timelenMs = 210_000L,
        sizeBytes = 123_456L,
        providerBitrate = 320_000,
    )

    private fun context(
        user: String,
        generation: Long,
        namespace: KugouSessionNamespace = KugouSessionNamespace.STANDARD,
        dfid: String? = null,
    ) = AuthenticatedRequestContext(
        accountIdentity = AccountIdentity(AccountProvider.KUGOU, user),
        sessionGeneration = SessionGeneration(generation, namespace),
        provider = AccountProvider.KUGOU,
        deviceContext = AuthenticatedDeviceContext("mid", "uuid", dfid, "android"),
        executor = AuthenticatedRequestExecutor { AuthenticatedResponse(500, "unused") },
        sessionNamespace = namespace,
    )

    private class FakeWriteRepository(
        private val favorite: suspend (AuthenticatedRequestContext, AccountWriteSong) -> AccountWriteOutcome,
        private val create: suspend (AuthenticatedRequestContext, CreatePlaylistCommand) -> AccountWriteOutcome = { _, _ -> error("unexpected") },
        private val rename: suspend (AuthenticatedRequestContext, RenameOwnedPlaylistCommand) -> AccountWriteOutcome = { _, _ -> error("unexpected") },
        private val save: suspend (AuthenticatedRequestContext, SavePlaylistCommand) -> AccountWriteOutcome = { _, _ -> error("unexpected") },
        private val remove: suspend (AuthenticatedRequestContext, List<String>, List<RemoteCatalogRef>) -> AccountWriteMultiTargetResult = { _, _, _ -> error("unexpected") },
        private val favoriteWithAdmission: (suspend (AuthenticatedRequestContext, AccountWriteSong, MutationAdmission) -> AccountWriteOutcome)? = null,
        private val createWithAdmission: (suspend (AuthenticatedRequestContext, CreatePlaylistCommand, MutationAdmission) -> AccountWriteOutcome)? = null,
        private val removeWithAdmissionFactory: (suspend (AuthenticatedRequestContext, List<String>, List<RemoteCatalogRef>, () -> MutationAdmission) -> AccountWriteMultiTargetResult)? = null,
    ) : AccountWriteRepository {
        override suspend fun favoriteSong(context: AuthenticatedRequestContext, song: AccountWriteSong) = favorite(context, song)
        override suspend fun favoriteSong(
            context: AuthenticatedRequestContext,
            song: AccountWriteSong,
            mutationAdmission: MutationAdmission,
        ) = favoriteWithAdmission?.invoke(context, song, mutationAdmission) ?: favorite(context, song)
        override suspend fun unfavoriteSong(context: AuthenticatedRequestContext, song: RemoteCatalogRef) = unexpected()
        override suspend fun createPlaylist(context: AuthenticatedRequestContext, command: CreatePlaylistCommand) = create(context, command)
        override suspend fun createPlaylist(
            context: AuthenticatedRequestContext,
            command: CreatePlaylistCommand,
            mutationAdmission: MutationAdmission,
        ) = createWithAdmission?.invoke(context, command, mutationAdmission) ?: create(context, command)
        override suspend fun renameOwnedPlaylist(context: AuthenticatedRequestContext, command: RenameOwnedPlaylistCommand) = rename(context, command)
        override suspend fun deletePlaylist(context: AuthenticatedRequestContext, providerListId: String) = unexpected()
        override suspend fun savePlaylist(context: AuthenticatedRequestContext, command: SavePlaylistCommand) = save(context, command)
        override suspend fun unsavePlaylist(context: AuthenticatedRequestContext, canonicalPlaylist: RemoteCatalogRef) = unexpected()
        override suspend fun addTracksToOwnedPlaylists(context: AuthenticatedRequestContext, destinationProviderListIds: List<String>, songs: List<AccountWriteSong>) = unexpectedTargets()
        override suspend fun removeTracksFromOwnedPlaylists(context: AuthenticatedRequestContext, destinationProviderListIds: List<String>, songs: List<RemoteCatalogRef>) = remove(context, destinationProviderListIds, songs)
        override suspend fun removeTracksFromOwnedPlaylists(
            context: AuthenticatedRequestContext,
            destinationProviderListIds: List<String>,
            songs: List<RemoteCatalogRef>,
            mutationAdmissionFactory: () -> MutationAdmission,
        ) = removeWithAdmissionFactory?.invoke(context, destinationProviderListIds, songs, mutationAdmissionFactory)
            ?: remove(context, destinationProviderListIds, songs)

        private fun unexpected(): AccountWriteOutcome = error("unexpected")
        private fun unexpectedTargets(): AccountWriteMultiTargetResult = error("unexpected")
    }
}
