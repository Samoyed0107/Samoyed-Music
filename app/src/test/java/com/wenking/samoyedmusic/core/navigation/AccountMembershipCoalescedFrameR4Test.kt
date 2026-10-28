package com.wenking.samoyedmusic.core.navigation

import androidx.compose.runtime.SideEffect
import androidx.compose.ui.test.junit4.createComposeRule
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
import com.wenking.samoyedmusic.feature.account.library.AccountLibrarySnapshot
import com.wenking.samoyedmusic.feature.account.library.AccountLibraryState
import com.wenking.samoyedmusic.feature.account.library.AccountLibraryStateOwner
import com.wenking.samoyedmusic.feature.account.library.AccountPlaylistMembership
import com.wenking.samoyedmusic.feature.account.library.AccountPlaylistMembershipState
import com.wenking.samoyedmusic.feature.account.library.AccountPlaylistRelationship
import com.wenking.samoyedmusic.feature.account.library.AccountPlaylistSystemKind
import com.wenking.samoyedmusic.feature.account.library.AccountPlaylistTrackMembership
import com.wenking.samoyedmusic.feature.account.library.AccountPlaylistTrackSnapshot
import com.wenking.samoyedmusic.feature.account.library.AccountReadFailure
import com.wenking.samoyedmusic.feature.account.library.AccountReadRepository
import com.wenking.samoyedmusic.feature.account.library.AccountReadResult
import com.wenking.samoyedmusic.feature.account.library.presentation.AccountLibraryPresentationState
import com.wenking.samoyedmusic.feature.account.library.presentation.AccountPlaylistMembershipPresentationState
import com.wenking.samoyedmusic.feature.account.write.AccountWriteMultiTargetResult
import com.wenking.samoyedmusic.feature.account.write.AccountWriteOutcome
import com.wenking.samoyedmusic.feature.account.write.AccountWritePublishedResult
import com.wenking.samoyedmusic.feature.account.write.AccountWriteTargetResult
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class AccountMembershipCoalescedFrameR4Test {
    @get:Rule val compose = createComposeRule()

    @Test
    fun t1_transportFailure_coalescedLoadingStillSchedulesReplacementRead() {
        val fixture = fixture()
        mount(fixture)
        runCoalescedCycle(
            fixture = fixture,
            rootResult = AccountReadResult.Failure(AccountReadFailure.Transport),
            replacementResult = AccountReadResult.Success(membership("t1")),
            expectedRootFailure = AccountReadFailure.Transport,
        )
    }

    @Test
    fun t2_invalidResponse_coalescedLoadingStillSchedulesReplacementRead() {
        val fixture = fixture()
        mount(fixture)
        runCoalescedCycle(
            fixture = fixture,
            rootResult = AccountReadResult.Failure(AccountReadFailure.InvalidResponse),
            replacementResult = AccountReadResult.Success(membership("t2")),
            expectedRootFailure = AccountReadFailure.InvalidResponse,
        )
    }

    @Test
    fun t3_compatibleRootSuccess_coalescedLoadingStillSchedulesReplacementRead() {
        val fixture = fixture()
        mount(fixture)
        runCoalescedCycle(
            fixture = fixture,
            rootResult = AccountReadResult.Success(snapshot(fixture.context.value, totalVersion = 2L)),
            replacementResult = AccountReadResult.Success(membership("t3")),
            expectedRootFailure = null,
        )
    }

    @Test
    fun t4_secondInvalidationOnSameMountedRouteStartsAnotherCurrentGeneration() {
        val fixture = fixture()
        mount(fixture)
        runCoalescedCycle(
            fixture,
            AccountReadResult.Failure(AccountReadFailure.Transport),
            AccountReadResult.Success(membership("first-recovery")),
            AccountReadFailure.Transport,
        )
        val afterFirst = fixture.repository.membershipCalls.size
        runCoalescedCycle(
            fixture,
            AccountReadResult.Success(snapshot(fixture.context.value, totalVersion = 3L)),
            AccountReadResult.Success(membership("second-recovery")),
            null,
        )
        assertEquals(afterFirst + 2, fixture.repository.membershipCalls.size)
        assertMembershipContent(fixture.owner, "second-recovery")
    }

    @Test
    fun t5_observedLoadingAndOrdinaryFramesDoNotDuplicateSameGeneration() {
        val fixture = fixture()
        mount(fixture)
        val root = startMutationRoot(fixture)
        advanceFrame()
        fixture.scope.runCurrent()
        val firstReplacement = fixture.repository.membershipCalls.last()
        val callsAfterLoad = fixture.repository.membershipCalls.size

        repeat(3) { advanceFrame() }
        assertEquals(callsAfterLoad, fixture.repository.membershipCalls.size)
        assertTrue(
            (fixture.owner.state as AccountLibraryState.Content)
                .memberships[LIST_ID] is AccountPlaylistMembershipState.Loading,
        )

        root.result.complete(AccountReadResult.Failure(AccountReadFailure.Transport))
        fixture.scope.runCurrent()
        advanceFrame()
        fixture.scope.runCurrent()
        assertEquals(callsAfterLoad + 1, fixture.repository.membershipCalls.size)

        firstReplacement.result.complete(AccountReadResult.Success(membership("stale")))
        fixture.scope.runCurrent()
        fixture.repository.membershipCalls.last().result.complete(AccountReadResult.Success(membership("current")))
        fixture.scope.runCurrent()
        assertMembershipContent(fixture.owner, "current")
    }

    @Test
    fun t6_membershipErrorDoesNotAutoRetryAndExplicitRetryRecovers() {
        val fixture = fixture()
        mount(fixture)
        val root = startMutationRoot(fixture)
        advanceFrame()
        fixture.scope.runCurrent()
        val staleMembership = fixture.repository.membershipCalls.last()

        root.result.complete(AccountReadResult.Failure(AccountReadFailure.Transport))
        fixture.scope.runCurrent()
        advanceFrame()
        fixture.scope.runCurrent()
        val replacement = fixture.repository.membershipCalls.last()

        staleMembership.result.complete(AccountReadResult.Success(membership("stale")))
        fixture.scope.runCurrent()
        replacement.result.complete(AccountReadResult.Failure(AccountReadFailure.Transport))
        fixture.scope.runCurrent()
        advanceFrame()

        val callsAtError = fixture.repository.membershipCalls.size
        repeat(3) { advanceFrame() }
        assertEquals(callsAtError, fixture.repository.membershipCalls.size)
        assertTrue(
            (fixture.owner.state as AccountLibraryState.Content)
                .memberships[LIST_ID] is AccountPlaylistMembershipState.Error,
        )

        compose.runOnIdle { fixture.owner.retryMembership(LIST_ID) }
        fixture.scope.runCurrent()
        assertEquals(callsAtError + 1, fixture.repository.membershipCalls.size)
        fixture.repository.membershipCalls.last().result.complete(AccountReadResult.Success(membership("retried")))
        fixture.scope.runCurrent()
        assertMembershipContent(fixture.owner, "retried")
    }

    @Test
    fun t7_accountNamespaceAndSessionSwitchRejectsOldMembershipAndLoadsNewAuthority() {
        val fixture = fixture()
        mount(fixture)
        val oldRoot = startMutationRoot(fixture)
        advanceFrame()
        fixture.scope.runCurrent()
        val oldMembership = fixture.repository.membershipCalls.last()

        val replacementContext = context(
            user = "user-b",
            generation = 91L,
            namespace = KugouSessionNamespace.LITE,
        )
        fixture.context.value = replacementContext
        compose.runOnIdle {
            fixture.owner.refreshAuthBinding()
            fixture.owner.refresh()
        }
        fixture.scope.runCurrent()
        val newRoot = fixture.repository.rootCalls.last()
        assertEquals(replacementContext, newRoot.context)
        newRoot.result.complete(AccountReadResult.Success(snapshot(replacementContext, totalVersion = 10L)))
        fixture.scope.runCurrent()

        oldRoot.result.complete(AccountReadResult.Failure(AccountReadFailure.Transport))
        oldMembership.result.complete(AccountReadResult.Success(membership("old-account")))
        fixture.scope.runCurrent()

        advanceFrame()
        fixture.scope.runCurrent()
        val newMembership = fixture.repository.membershipCalls.last()
        assertEquals(replacementContext, newMembership.context)
        newMembership.result.complete(AccountReadResult.Success(membership("new-account")))
        fixture.scope.runCurrent()

        val content = fixture.owner.state as AccountLibraryState.Content
        assertEquals(replacementContext.accountIdentity, content.snapshot.accountIdentity)
        assertEquals(replacementContext.sessionGeneration, content.snapshot.sessionGeneration)
        assertMembershipContent(fixture.owner, "new-account")
    }

    private fun runCoalescedCycle(
        fixture: Fixture,
        rootResult: AccountReadResult<AccountLibrarySnapshot>,
        replacementResult: AccountReadResult<AccountPlaylistTrackSnapshot>,
        expectedRootFailure: AccountReadFailure?,
    ) {
        val observedStart = fixture.observed.size
        val initialMembershipCalls = fixture.repository.membershipCalls.size
        val revisionBefore = fixture.owner.membershipInvalidationRevision(LIST_ID)
        val root = startMutationRoot(fixture)

        advanceFrame()
        fixture.scope.runCurrent()
        assertEquals(initialMembershipCalls + 1, fixture.repository.membershipCalls.size)
        val staleMembership = fixture.repository.membershipCalls.last()
        assertTrue(
            (fixture.owner.state as AccountLibraryState.Content)
                .memberships[LIST_ID] is AccountPlaylistMembershipState.Loading,
        )

        val revisionBeforeRootCompletion = fixture.owner.membershipInvalidationRevision(LIST_ID)
        root.result.complete(rootResult)
        fixture.scope.runCurrent()

        val contentAfterRoot = fixture.owner.state as AccountLibraryState.Content
        assertFalse(contentAfterRoot.memberships.containsKey(LIST_ID))
        assertTrue(fixture.owner.membershipInvalidationRevision(LIST_ID) > revisionBeforeRootCompletion)
        assertTrue(fixture.owner.membershipInvalidationRevision(LIST_ID) > revisionBefore)
        assertEquals(expectedRootFailure, contentAfterRoot.refreshFailure)

        val observedDuringCoalescedWindow = fixture.observed.drop(observedStart).map { it.first }
        assertFalse(
            "The constructed schedule must not compose the intermediate Loading state.",
            observedDuringCoalescedWindow.any { it == AccountPlaylistMembershipPresentationState.Loading },
        )

        advanceFrame()
        fixture.scope.runCurrent()
        assertEquals(initialMembershipCalls + 2, fixture.repository.membershipCalls.size)
        val currentMembership = fixture.repository.membershipCalls.last()

        staleMembership.result.complete(AccountReadResult.Success(membership("stale-result")))
        fixture.scope.runCurrent()
        assertTrue(
            (fixture.owner.state as AccountLibraryState.Content)
                .memberships[LIST_ID] is AccountPlaylistMembershipState.Loading,
        )

        currentMembership.result.complete(replacementResult)
        fixture.scope.runCurrent()
        advanceFrame()

        val terminal = (fixture.owner.state as AccountLibraryState.Content).memberships[LIST_ID]
        assertTrue(
            terminal is AccountPlaylistMembershipState.Content ||
                terminal == AccountPlaylistMembershipState.Empty ||
                terminal is AccountPlaylistMembershipState.Error,
        )
        assertFalse(AccountLibraryPresentationState.from(fixture.owner.state).let { presentation ->
            val content = presentation as? AccountLibraryPresentationState.Content
            content?.membership(LIST_ID) == AccountPlaylistMembershipPresentationState.NotLoaded
        })
    }

    private fun startMutationRoot(fixture: Fixture): ControlledRepository.RootCall {
        val before = fixture.repository.rootCalls.size
        compose.runOnIdle {
            fixture.owner.refreshAfterMutation(
                AccountWritePublishedResult.Multi(
                    AccountWriteMultiTargetResult(
                        listOf(
                            AccountWriteTargetResult(
                                providerListId = LIST_ID,
                                outcome = AccountWriteOutcome.Succeeded(LIST_ID),
                            ),
                        ),
                    ),
                ),
            )
        }
        fixture.scope.runCurrent()
        assertEquals(before + 1, fixture.repository.rootCalls.size)
        return fixture.repository.rootCalls.last()
    }

    private fun fixture(): Fixture {
        val scope = TestScope(StandardTestDispatcher())
        val initialContext = context("user-a", 90L)
        val holder = ContextHolder(initialContext)
        val repository = ControlledRepository()
        val owner = AccountLibraryStateOwner(
            repository = repository,
            currentContext = { holder.value },
            requestScope = scope,
        )

        owner.refresh()
        scope.runCurrent()
        repository.rootCalls.single().result.complete(
            AccountReadResult.Success(snapshot(initialContext, totalVersion = 1L)),
        )
        scope.runCurrent()

        owner.loadMembership(LIST_ID)
        scope.runCurrent()
        repository.membershipCalls.single().result.complete(
            AccountReadResult.Success(membership("seed")),
        )
        scope.runCurrent()
        assertMembershipContent(owner, "seed")

        return Fixture(scope, holder, repository, owner)
    }

    private fun mount(fixture: Fixture) {
        compose.mainClock.autoAdvance = false
        compose.setContent {
            val presentation = AccountLibraryPresentationState.from(fixture.owner.state)
            val content = presentation as? AccountLibraryPresentationState.Content
            val membershipState = content?.membership(LIST_ID)
            val revision = fixture.owner.membershipInvalidationRevision(LIST_ID)
            SideEffect {
                fixture.observed += membershipState to revision
            }
            AccountMembershipAutoLoadEffect(
                routeSegment = "account:" + (content?.accountIdentity?.nativeUserId ?: "none") + ":" + LIST_ID,
                sessionGeneration = content?.sessionGeneration,
                providerListId = LIST_ID,
                membershipState = membershipState,
                invalidationRevision = revision,
                onLoad = fixture.owner::loadMembership,
            )
        }
        compose.waitForIdle()
    }

    private fun advanceFrame() {
        compose.waitForIdle()
        compose.mainClock.advanceTimeByFrame()
        compose.waitForIdle()
    }

    private fun assertMembershipContent(owner: AccountLibraryStateOwner, expectedSongId: String) {
        val membershipState =
            (owner.state as AccountLibraryState.Content).memberships[LIST_ID] as AccountPlaylistMembershipState.Content
        assertEquals(expectedSongId, membershipState.snapshot.items.single().canonicalSong.nativeId)
    }

    private fun snapshot(
        context: AuthenticatedRequestContext,
        totalVersion: Long,
    ) = AccountLibrarySnapshot(
        accountIdentity = context.accountIdentity,
        sessionGeneration = context.sessionGeneration,
        totalVersion = totalVersion,
        playlists = listOf(
            AccountPlaylistMembership(
                providerListId = LIST_ID,
                canonicalPlaylist = null,
                relationship = AccountPlaylistRelationship.Owned,
                providerType = 0,
                providerListVersion = 1,
                title = "List",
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
            ),
        ),
        favorites = null,
    )

    private fun membership(songId: String) = AccountPlaylistTrackSnapshot(
        providerListId = LIST_ID,
        providerTotalCount = 1,
        rawRowCount = 1,
        unresolvedRowCount = 0,
        items = listOf(
            AccountPlaylistTrackMembership(
                canonicalSong = RemoteCatalogRef(
                    RemoteCatalogProvider.Kugou,
                    RemoteCatalogEntityKind.Song,
                    songId,
                ),
                providerFileId = "file-$songId",
                providerFsort = null,
                collectTime = null,
                providerPosition = 0,
            ),
        ),
    )

    private fun context(
        user: String,
        generation: Long,
        namespace: KugouSessionNamespace = KugouSessionNamespace.STANDARD,
    ) = AuthenticatedRequestContext(
        accountIdentity = AccountIdentity(AccountProvider.KUGOU, user),
        sessionGeneration = SessionGeneration(generation, namespace),
        provider = AccountProvider.KUGOU,
        deviceContext = AuthenticatedDeviceContext("mid-$user", "uuid-$user", null, "android"),
        executor = AuthenticatedRequestExecutor { AuthenticatedResponse(500, "unused") },
        sessionNamespace = namespace,
    )

    private data class Fixture(
        val scope: TestScope,
        val context: ContextHolder,
        val repository: ControlledRepository,
        val owner: AccountLibraryStateOwner,
        val observed: MutableList<Pair<AccountPlaylistMembershipPresentationState?, Long>> = mutableListOf(),
    )

    private class ContextHolder(var value: AuthenticatedRequestContext)

    private class ControlledRepository : AccountReadRepository {
        data class RootCall(
            val context: AuthenticatedRequestContext,
            val result: CompletableDeferred<AccountReadResult<AccountLibrarySnapshot>> = CompletableDeferred(),
        )

        data class MembershipCall(
            val context: AuthenticatedRequestContext,
            val providerListId: String,
            val providerType: Int,
            val result: CompletableDeferred<AccountReadResult<AccountPlaylistTrackSnapshot>> = CompletableDeferred(),
        )

        val rootCalls = mutableListOf<RootCall>()
        val membershipCalls = mutableListOf<MembershipCall>()

        override suspend fun readPlaylists(context: AuthenticatedRequestContext): AccountReadResult<AccountLibrarySnapshot> {
            val call = RootCall(context)
            rootCalls += call
            return call.result.await()
        }

        override suspend fun readPlaylistMembership(
            context: AuthenticatedRequestContext,
            providerListId: String,
            providerType: Int,
        ): AccountReadResult<AccountPlaylistTrackSnapshot> {
            val call = MembershipCall(context, providerListId, providerType)
            membershipCalls += call
            return call.result.await()
        }
    }

    private companion object {
        const val LIST_ID = "list-1"
    }
}
