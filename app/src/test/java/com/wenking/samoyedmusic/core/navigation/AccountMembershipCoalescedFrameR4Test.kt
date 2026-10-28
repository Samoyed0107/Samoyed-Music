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
import java.util.concurrent.ConcurrentHashMap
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
    fun r5T1_membershipCompletesAndReleasesClaimBeforeRootTransportStillSchedulesReplacementRead() {
        val fixture = fixture()
        mount(fixture)
        val observedStart = fixture.observed.size
        val initialMembershipCalls = fixture.repository.membershipCalls.size
        val revisionBefore = fixture.owner.membershipInvalidationRevision(LIST_ID)
        val root = startMutationRoot(fixture)

        advanceFrame()
        fixture.scope.runCurrent()
        assertEquals(initialMembershipCalls + 1, fixture.repository.membershipCalls.size)
        val firstMembership = fixture.repository.membershipCalls.last()
        assertTrue(
            (fixture.owner.state as AccountLibraryState.Content)
                .memberships[LIST_ID] is AccountPlaylistMembershipState.Loading,
        )

        firstMembership.result.complete(AccountReadResult.Success(membership("r5-first")))
        fixture.scope.runCurrent()
        assertMembershipContent(fixture.owner, "r5-first")
        assertFalse(hasMembershipInFlightClaim(fixture.owner, LIST_ID))

        root.result.complete(AccountReadResult.Failure(AccountReadFailure.Transport))
        fixture.scope.runCurrent()
        val afterRoot = fixture.owner.state as AccountLibraryState.Content
        assertFalse(afterRoot.memberships.containsKey(LIST_ID))
        assertEquals(AccountReadFailure.Transport, afterRoot.refreshFailure)
        assertTrue(fixture.owner.membershipInvalidationRevision(LIST_ID) > revisionBefore)

        val committedBeforeNextFrame = fixture.observed.drop(observedStart).map { it.first }
        assertFalse(
            "The reverse-completion schedule must not commit Loading before Root publication.",
            committedBeforeNextFrame.any { it == AccountPlaylistMembershipPresentationState.Loading },
        )
        assertFalse(
            "The reverse-completion schedule must not commit the intermediate Membership Content before Root publication.",
            committedBeforeNextFrame.any { it is AccountPlaylistMembershipPresentationState.Content },
        )

        advanceFrame()
        fixture.scope.runCurrent()

        assertEquals(
            "Root discarded a newer completed Membership, so the mounted route needs a replacement read.",
            initialMembershipCalls + 2,
            fixture.repository.membershipCalls.size,
        )
        assertTrue(
            (fixture.owner.state as AccountLibraryState.Content)
                .memberships[LIST_ID] is AccountPlaylistMembershipState.Loading,
        )
    }

    @Test
    fun r5T2_completedMembershipBeforeRootInvalidResponseStillSchedulesReplacementRead() {
        val fixture = fixture()
        mount(fixture)
        runReverseCompletionCycle(
            fixture = fixture,
            firstMembershipResult = AccountReadResult.Success(membership("r5-t2-first")),
            rootResult = AccountReadResult.Failure(AccountReadFailure.InvalidResponse),
            expectedRootFailure = AccountReadFailure.InvalidResponse,
            replacementResult = AccountReadResult.Success(membership("r5-t2-current")),
        )
        assertMembershipContent(fixture.owner, "r5-t2-current")
    }

    @Test
    fun r5T3_completedMembershipBeforeCompatibleRootSuccessStillSchedulesReplacementRead() {
        val fixture = fixture()
        mount(fixture)
        runReverseCompletionCycle(
            fixture = fixture,
            firstMembershipResult = AccountReadResult.Success(membership("r5-t3-first")),
            rootResult = AccountReadResult.Success(snapshot(fixture.context.value, totalVersion = 2L)),
            expectedRootFailure = null,
            replacementResult = AccountReadResult.Success(membership("r5-t3-current")),
        )
        assertMembershipContent(fixture.owner, "r5-t3-current")
    }

    @Test
    fun r5T4_completedEmptyBeforeRootPublicationStillRetainsReplacementLiveness() {
        val fixture = fixture()
        mount(fixture)
        runReverseCompletionCycle(
            fixture = fixture,
            firstMembershipResult = AccountReadResult.Success(emptyMembership()),
            rootResult = AccountReadResult.Failure(AccountReadFailure.Transport),
            expectedRootFailure = AccountReadFailure.Transport,
            replacementResult = AccountReadResult.Success(membership("r5-t4-current")),
        )
        assertMembershipContent(fixture.owner, "r5-t4-current")
    }

    @Test
    fun r5T5_completedNonTerminalErrorOverwrittenByRootGetsOneReplacementThenStopsOnError() {
        val fixture = fixture()
        mount(fixture)
        val callsBefore = fixture.repository.membershipCalls.size
        val root = startMutationRoot(fixture)

        advanceFrame()
        fixture.scope.runCurrent()
        assertEquals(callsBefore + 1, fixture.repository.membershipCalls.size)
        val firstMembership = fixture.repository.membershipCalls.last()

        firstMembership.result.complete(AccountReadResult.Failure(AccountReadFailure.Transport))
        fixture.scope.runCurrent()
        assertFalse(hasMembershipInFlightClaim(fixture.owner, LIST_ID))
        assertTrue(
            (fixture.owner.state as AccountLibraryState.Content)
                .memberships[LIST_ID] is AccountPlaylistMembershipState.Error,
        )

        val revisionBeforeRoot = fixture.owner.membershipInvalidationRevision(LIST_ID)
        root.result.complete(AccountReadResult.Failure(AccountReadFailure.Transport))
        fixture.scope.runCurrent()
        assertFalse((fixture.owner.state as AccountLibraryState.Content).memberships.containsKey(LIST_ID))
        assertTrue(fixture.owner.membershipInvalidationRevision(LIST_ID) > revisionBeforeRoot)

        advanceFrame()
        fixture.scope.runCurrent()
        assertEquals(callsBefore + 2, fixture.repository.membershipCalls.size)
        val replacement = fixture.repository.membershipCalls.last()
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
    }

    @Test
    fun r5T7_twoReverseCompletionInvalidationsEachScheduleTheirOwnReplacement() {
        val fixture = fixture()
        mount(fixture)
        runReverseCompletionCycle(
            fixture = fixture,
            firstMembershipResult = AccountReadResult.Success(membership("r5-t7-first-a")),
            rootResult = AccountReadResult.Failure(AccountReadFailure.Transport),
            expectedRootFailure = AccountReadFailure.Transport,
            replacementResult = AccountReadResult.Success(membership("r5-t7-current-a")),
        )
        val callsAfterFirst = fixture.repository.membershipCalls.size
        val revisionAfterFirst = fixture.owner.membershipInvalidationRevision(LIST_ID)

        runReverseCompletionCycle(
            fixture = fixture,
            firstMembershipResult = AccountReadResult.Success(membership("r5-t7-first-b")),
            rootResult = AccountReadResult.Success(snapshot(fixture.context.value, totalVersion = 7L)),
            expectedRootFailure = null,
            replacementResult = AccountReadResult.Success(membership("r5-t7-current-b")),
        )

        assertEquals(callsAfterFirst + 2, fixture.repository.membershipCalls.size)
        assertTrue(fixture.owner.membershipInvalidationRevision(LIST_ID) > revisionAfterFirst)
        assertMembershipContent(fixture.owner, "r5-t7-current-b")
    }

    @Test
    fun r5T8_completedOldMembershipBeforeAuthoritySwitchCannotAuthorizeReplacementAccount() {
        val fixture = fixture()
        mount(fixture)
        val oldRoot = startMutationRoot(fixture)
        advanceFrame()
        fixture.scope.runCurrent()
        val oldMembership = fixture.repository.membershipCalls.last()
        oldMembership.result.complete(AccountReadResult.Success(membership("r5-old-authority")))
        fixture.scope.runCurrent()
        assertFalse(hasMembershipInFlightClaim(fixture.owner, LIST_ID))
        assertMembershipContent(fixture.owner, "r5-old-authority")

        val replacementContext = context(
            user = "r5-user-b",
            generation = 101L,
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

        oldRoot.result.complete(AccountReadResult.Failure(AccountReadFailure.Transport))
        fixture.scope.runCurrent()
        newRoot.result.complete(AccountReadResult.Success(snapshot(replacementContext, totalVersion = 11L)))
        fixture.scope.runCurrent()

        advanceFrame()
        fixture.scope.runCurrent()
        val newMembership = fixture.repository.membershipCalls.last()
        assertEquals(replacementContext, newMembership.context)
        assertFalse(newMembership === oldMembership)
        newMembership.result.complete(AccountReadResult.Success(membership("r5-new-authority")))
        fixture.scope.runCurrent()

        val content = fixture.owner.state as AccountLibraryState.Content
        assertEquals(replacementContext.accountIdentity, content.snapshot.accountIdentity)
        assertEquals(replacementContext.sessionGeneration, content.snapshot.sessionGeneration)
        assertMembershipContent(fixture.owner, "r5-new-authority")
    }

    @Test
    fun r5T9_unrelatedListDiscardRevisionDoesNotScheduleMountedList() {
        val fixture = fixture(listOf(LIST_ID, OTHER_LIST_ID))
        fixture.owner.loadMembership(OTHER_LIST_ID)
        fixture.scope.runCurrent()
        fixture.repository.membershipCalls.last().result.complete(
            AccountReadResult.Success(membership("other-seed", OTHER_LIST_ID)),
        )
        fixture.scope.runCurrent()
        mount(fixture)

        val gCallsBefore = fixture.repository.membershipCalls.count { it.providerListId == LIST_ID }
        val gRevisionBefore = fixture.owner.membershipInvalidationRevision(LIST_ID)
        val hRevisionBefore = fixture.owner.membershipInvalidationRevision(OTHER_LIST_ID)
        val root = startMutationRoot(fixture, OTHER_LIST_ID)

        fixture.owner.loadMembership(OTHER_LIST_ID)
        fixture.scope.runCurrent()
        val hReload = fixture.repository.membershipCalls.last()
        hReload.result.complete(AccountReadResult.Success(membership("other-newer", OTHER_LIST_ID)))
        fixture.scope.runCurrent()
        assertFalse(hasMembershipInFlightClaim(fixture.owner, OTHER_LIST_ID))

        root.result.complete(AccountReadResult.Failure(AccountReadFailure.Transport))
        fixture.scope.runCurrent()
        assertTrue(fixture.owner.membershipInvalidationRevision(OTHER_LIST_ID) > hRevisionBefore)
        assertEquals(gRevisionBefore, fixture.owner.membershipInvalidationRevision(LIST_ID))

        repeat(2) { advanceFrame() }
        fixture.scope.runCurrent()
        assertEquals(
            gCallsBefore,
            fixture.repository.membershipCalls.count { it.providerListId == LIST_ID },
        )
    }

    @Test
    fun r6T1_completedMembershipThenMutationRootTransportCannotLoseReplacementSignal() {
        val fixture = fixture()
        mount(fixture)
        val initialMembershipCalls = fixture.repository.membershipCalls.size

        // Establish the exact committed scheduling identity that the R6 finding requires:
        // the mounted route commits NotLoaded and starts M1, while no older Root remains active.
        val setupRoot = startMutationRoot(fixture)
        setupRoot.result.complete(
            AccountReadResult.Success(snapshot(fixture.context.value, totalVersion = 2L)),
        )
        fixture.scope.runCurrent()

        advanceFrame()
        fixture.scope.runCurrent()
        assertEquals(initialMembershipCalls + 1, fixture.repository.membershipCalls.size)
        val firstMembership = fixture.repository.membershipCalls.last()
        val committedNotLoadedRevision = fixture.owner.membershipInvalidationRevision(LIST_ID)
        val observedAfterNotLoadedFrame = fixture.observed.size
        assertEquals(
            AccountPlaylistMembershipPresentationState.NotLoaded,
            fixture.observed.last().first,
        )

        // M1 completes and releases its claim, but Compose does not get another frame.
        firstMembership.result.complete(AccountReadResult.Success(membership("r6-t1-first")))
        fixture.scope.runCurrent()
        assertMembershipContent(fixture.owner, "r6-t1-first")
        assertFalse(hasMembershipInFlightClaim(fixture.owner, LIST_ID))
        assertEquals(observedAfterNotLoadedFrame, fixture.observed.size)

        // The confirmed mutation must record invalidation before deleting M1 Content.
        val root = startMutationRoot(fixture)
        root.result.complete(AccountReadResult.Failure(AccountReadFailure.Transport))
        fixture.scope.runCurrent()

        assertEquals(
            "No Compose frame may commit the completed M1 or mutation/root intermediates.",
            observedAfterNotLoadedFrame,
            fixture.observed.size,
        )
        val afterRoot = fixture.owner.state as AccountLibraryState.Content
        assertFalse(afterRoot.memberships.containsKey(LIST_ID))
        assertEquals(AccountReadFailure.Transport, afterRoot.refreshFailure)

        advanceFrame()
        fixture.scope.runCurrent()

        assertTrue(
            "Mutation invalidation must change the mounted route scheduling identity even after M1 released its claim.",
            fixture.owner.membershipInvalidationRevision(LIST_ID) > committedNotLoadedRevision,
        )
        assertEquals(
            "Mounted NotLoaded route must automatically start M2; the test must not call loadMembership manually.",
            initialMembershipCalls + 2,
            fixture.repository.membershipCalls.size,
        )
        val replacement = fixture.repository.membershipCalls.last()
        replacement.result.complete(AccountReadResult.Success(membership("r6-t1-current")))
        fixture.scope.runCurrent()
        assertMembershipContent(fixture.owner, "r6-t1-current")
    }

    @Test
    fun r6T2_secondMutationSupersedesRootAfterM1CompletionWithoutLosingSignal() {
        val fixture = fixture()
        mount(fixture)
        val initialMembershipCalls = fixture.repository.membershipCalls.size

        val firstRoot = startMutationRoot(fixture)
        advanceFrame()
        fixture.scope.runCurrent()
        assertEquals(initialMembershipCalls + 1, fixture.repository.membershipCalls.size)
        val firstMembership = fixture.repository.membershipCalls.last()
        val observedAfterNotLoadedFrame = fixture.observed.size
        val revisionBeforeSecondMutation = fixture.owner.membershipInvalidationRevision(LIST_ID)

        firstMembership.result.complete(AccountReadResult.Success(membership("r6-t2-first")))
        fixture.scope.runCurrent()
        assertMembershipContent(fixture.owner, "r6-t2-first")
        assertFalse(hasMembershipInFlightClaim(fixture.owner, LIST_ID))
        assertEquals(observedAfterNotLoadedFrame, fixture.observed.size)

        // No Compose frame: mutation #2 deletes M1 Content, supersedes R1, and owns R2.
        val secondRoot = startMutationRoot(fixture)
        assertFalse(firstRoot === secondRoot)

        // R1 finishes late and must not publish over R2.
        firstRoot.result.complete(AccountReadResult.Failure(AccountReadFailure.Transport))
        fixture.scope.runCurrent()

        secondRoot.result.complete(
            AccountReadResult.Success(snapshot(fixture.context.value, totalVersion = 3L)),
        )
        fixture.scope.runCurrent()

        assertEquals(
            "The coalesced window must not commit M1 Content or either Root intermediate.",
            observedAfterNotLoadedFrame,
            fixture.observed.size,
        )
        val afterSecondRoot = fixture.owner.state as AccountLibraryState.Content
        assertFalse(afterSecondRoot.memberships.containsKey(LIST_ID))
        assertEquals(null, afterSecondRoot.refreshFailure)

        advanceFrame()
        fixture.scope.runCurrent()

        assertTrue(
            "The second genuine invalidation must have its own observable revision.",
            fixture.owner.membershipInvalidationRevision(LIST_ID) > revisionBeforeSecondMutation,
        )
        assertEquals(
            "R2 publication must leave a mounted current route able to start M2 exactly once.",
            initialMembershipCalls + 2,
            fixture.repository.membershipCalls.size,
        )
        val replacement = fixture.repository.membershipCalls.last()
        replacement.result.complete(AccountReadResult.Success(membership("r6-t2-current")))
        fixture.scope.runCurrent()
        assertMembershipContent(fixture.owner, "r6-t2-current")
    }

    @Test
    fun r6G02_completedMembershipThenMutationRootInvalidResponseSchedulesReplacement() {
        val fixture = fixture()
        mount(fixture)
        runR6PostCompletionMutationCycle(
            fixture = fixture,
            firstMembershipResult = AccountReadResult.Success(membership("r6-g02-first")),
            rootResult = AccountReadResult.Failure(AccountReadFailure.InvalidResponse),
            expectedRootFailure = AccountReadFailure.InvalidResponse,
            replacementResult = AccountReadResult.Success(membership("r6-g02-current")),
        )
        assertMembershipContent(fixture.owner, "r6-g02-current")
    }

    @Test
    fun r6G03_completedMembershipThenMutationCompatibleRootSuccessSchedulesReplacement() {
        val fixture = fixture()
        mount(fixture)
        runR6PostCompletionMutationCycle(
            fixture = fixture,
            firstMembershipResult = AccountReadResult.Success(membership("r6-g03-first")),
            rootResult = AccountReadResult.Success(snapshot(fixture.context.value, totalVersion = 13L)),
            expectedRootFailure = null,
            replacementResult = AccountReadResult.Success(membership("r6-g03-current")),
        )
        assertMembershipContent(fixture.owner, "r6-g03-current")
    }

    @Test
    fun r6G05_completedEmptyThenConfirmedMutationSchedulesFreshMembership() {
        val fixture = fixture()
        mount(fixture)
        runR6PostCompletionMutationCycle(
            fixture = fixture,
            firstMembershipResult = AccountReadResult.Success(emptyMembership()),
            rootResult = AccountReadResult.Failure(AccountReadFailure.Transport),
            expectedRootFailure = AccountReadFailure.Transport,
            replacementResult = AccountReadResult.Success(membership("r6-g05-current")),
        )
        assertMembershipContent(fixture.owner, "r6-g05-current")
    }

    @Test
    fun r6G06_completedErrorThenConfirmedMutationGetsOneFreshReadAndDoesNotLoopOnNewError() {
        val fixture = fixture()
        mount(fixture)
        runR6PostCompletionMutationCycle(
            fixture = fixture,
            firstMembershipResult = AccountReadResult.Failure(AccountReadFailure.Transport),
            rootResult = AccountReadResult.Failure(AccountReadFailure.Transport),
            expectedRootFailure = AccountReadFailure.Transport,
            replacementResult = AccountReadResult.Failure(AccountReadFailure.Transport),
            verifyReplacementErrorStops = true,
        )
        assertTrue(
            (fixture.owner.state as AccountLibraryState.Content)
                .memberships[LIST_ID] is AccountPlaylistMembershipState.Error,
        )
    }

    @Test
    fun r6G09_twoConfirmedMutationsWhileAlreadyNotLoadedEachAdvanceRevision() {
        val fixture = fixture()
        mount(fixture)
        val initialMembershipCalls = fixture.repository.membershipCalls.size
        val revisionBefore = fixture.owner.membershipInvalidationRevision(LIST_ID)

        val firstRoot = startMutationRoot(fixture)
        val revisionAfterFirst = fixture.owner.membershipInvalidationRevision(LIST_ID)
        assertEquals(
            "A confirmed mutation must signal exactly once before the immediately-started Root transition.",
            revisionBefore + 1L,
            revisionAfterFirst,
        )
        assertFalse((fixture.owner.state as AccountLibraryState.Content).memberships.containsKey(LIST_ID))

        // The same resource is still known but already NotLoaded. A second genuine mutation
        // must remain observable instead of depending on a map entry that no longer exists.
        val secondRoot = startMutationRoot(fixture)
        val revisionAfterSecond = fixture.owner.membershipInvalidationRevision(LIST_ID)
        assertEquals(revisionAfterFirst + 1L, revisionAfterSecond)

        firstRoot.result.complete(AccountReadResult.Failure(AccountReadFailure.Transport))
        fixture.scope.runCurrent()
        secondRoot.result.complete(
            AccountReadResult.Success(snapshot(fixture.context.value, totalVersion = 14L)),
        )
        fixture.scope.runCurrent()

        advanceFrame()
        fixture.scope.runCurrent()
        assertEquals(initialMembershipCalls + 1, fixture.repository.membershipCalls.size)
        val current = fixture.repository.membershipCalls.last()
        current.result.complete(AccountReadResult.Success(membership("r6-g09-current")))
        fixture.scope.runCurrent()
        advanceFrame()

        val callsAfterRecovery = fixture.repository.membershipCalls.size
        repeat(2) { advanceFrame() }
        assertEquals(callsAfterRecovery, fixture.repository.membershipCalls.size)
        assertMembershipContent(fixture.owner, "r6-g09-current")
    }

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

    private fun runR6PostCompletionMutationCycle(
        fixture: Fixture,
        firstMembershipResult: AccountReadResult<AccountPlaylistTrackSnapshot>,
        rootResult: AccountReadResult<AccountLibrarySnapshot>,
        expectedRootFailure: AccountReadFailure?,
        replacementResult: AccountReadResult<AccountPlaylistTrackSnapshot>,
        verifyReplacementErrorStops: Boolean = false,
    ) {
        val initialMembershipCalls = fixture.repository.membershipCalls.size

        // First transition establishes the committed NotLoaded scheduling identity and M1.
        // Its Root completes before M1, so the mutation under test has no older Root owner.
        val setupRoot = startMutationRoot(fixture)
        setupRoot.result.complete(
            AccountReadResult.Success(snapshot(fixture.context.value, totalVersion = 12L)),
        )
        fixture.scope.runCurrent()

        advanceFrame()
        fixture.scope.runCurrent()
        assertEquals(initialMembershipCalls + 1, fixture.repository.membershipCalls.size)
        val firstMembership = fixture.repository.membershipCalls.last()
        val committedNotLoadedRevision = fixture.owner.membershipInvalidationRevision(LIST_ID)
        val observedAfterNotLoadedFrame = fixture.observed.size
        assertEquals(AccountPlaylistMembershipPresentationState.NotLoaded, fixture.observed.last().first)

        firstMembership.result.complete(firstMembershipResult)
        fixture.scope.runCurrent()
        assertFalse(hasMembershipInFlightClaim(fixture.owner, LIST_ID))
        assertTrue((fixture.owner.state as AccountLibraryState.Content).memberships.containsKey(LIST_ID))
        assertEquals(observedAfterNotLoadedFrame, fixture.observed.size)

        val revisionBeforeMutation = fixture.owner.membershipInvalidationRevision(LIST_ID)
        val root = startMutationRoot(fixture)
        assertEquals(
            "Mutation and its immediate Root-start transition must not double-signal the same resource.",
            revisionBeforeMutation + 1L,
            fixture.owner.membershipInvalidationRevision(LIST_ID),
        )
        root.result.complete(rootResult)
        fixture.scope.runCurrent()

        assertEquals(observedAfterNotLoadedFrame, fixture.observed.size)
        val afterRoot = fixture.owner.state as AccountLibraryState.Content
        assertFalse(afterRoot.memberships.containsKey(LIST_ID))
        assertEquals(expectedRootFailure, afterRoot.refreshFailure)
        assertTrue(fixture.owner.membershipInvalidationRevision(LIST_ID) > committedNotLoadedRevision)

        advanceFrame()
        fixture.scope.runCurrent()
        assertEquals(initialMembershipCalls + 2, fixture.repository.membershipCalls.size)
        val replacement = fixture.repository.membershipCalls.last()
        replacement.result.complete(replacementResult)
        fixture.scope.runCurrent()
        advanceFrame()

        if (verifyReplacementErrorStops) {
            assertTrue(
                (fixture.owner.state as AccountLibraryState.Content)
                    .memberships[LIST_ID] is AccountPlaylistMembershipState.Error,
            )
            val callsAtError = fixture.repository.membershipCalls.size
            repeat(3) { advanceFrame() }
            assertEquals(callsAtError, fixture.repository.membershipCalls.size)
        }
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
        assertTrue(hasMembershipInFlightClaim(fixture.owner, LIST_ID))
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

    private fun runReverseCompletionCycle(
        fixture: Fixture,
        firstMembershipResult: AccountReadResult<AccountPlaylistTrackSnapshot>,
        rootResult: AccountReadResult<AccountLibrarySnapshot>,
        expectedRootFailure: AccountReadFailure?,
        replacementResult: AccountReadResult<AccountPlaylistTrackSnapshot>,
    ) {
        val observedStart = fixture.observed.size
        val initialMembershipCalls = fixture.repository.membershipCalls.size
        val revisionBefore = fixture.owner.membershipInvalidationRevision(LIST_ID)
        val root = startMutationRoot(fixture)

        advanceFrame()
        fixture.scope.runCurrent()
        assertEquals(initialMembershipCalls + 1, fixture.repository.membershipCalls.size)
        val firstMembership = fixture.repository.membershipCalls.last()
        val observedAfterNotLoadedFrame = fixture.observed.size

        firstMembership.result.complete(firstMembershipResult)
        fixture.scope.runCurrent()
        assertFalse(hasMembershipInFlightClaim(fixture.owner, LIST_ID))
        root.result.complete(rootResult)
        fixture.scope.runCurrent()

        assertEquals(
            "No Compose frame may commit the intermediate Membership completion before Root publication.",
            observedAfterNotLoadedFrame,
            fixture.observed.size,
        )
        val afterRoot = fixture.owner.state as AccountLibraryState.Content
        assertFalse(afterRoot.memberships.containsKey(LIST_ID))
        assertEquals(expectedRootFailure, afterRoot.refreshFailure)
        assertTrue(fixture.owner.membershipInvalidationRevision(LIST_ID) > revisionBefore)
        assertTrue(fixture.observed.drop(observedStart).none {
            it.first == AccountPlaylistMembershipPresentationState.Loading ||
                it.first is AccountPlaylistMembershipPresentationState.Content ||
                it.first == AccountPlaylistMembershipPresentationState.Empty ||
                it.first is AccountPlaylistMembershipPresentationState.Error
        })

        advanceFrame()
        fixture.scope.runCurrent()
        assertEquals(initialMembershipCalls + 2, fixture.repository.membershipCalls.size)
        val replacement = fixture.repository.membershipCalls.last()
        replacement.result.complete(replacementResult)
        fixture.scope.runCurrent()
        advanceFrame()
    }

    private fun startMutationRoot(
        fixture: Fixture,
        providerListId: String = LIST_ID,
    ): ControlledRepository.RootCall {
        val before = fixture.repository.rootCalls.size
        compose.runOnIdle {
            fixture.owner.refreshAfterMutation(
                AccountWritePublishedResult.Multi(
                    AccountWriteMultiTargetResult(
                        listOf(
                            AccountWriteTargetResult(
                                providerListId = providerListId,
                                outcome = AccountWriteOutcome.Succeeded(providerListId),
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

    private fun fixture(listIds: List<String> = listOf(LIST_ID)): Fixture {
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
            AccountReadResult.Success(snapshotForIds(initialContext, totalVersion = 1L, listIds = listIds)),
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

    @Suppress("UNCHECKED_CAST")
    private fun hasMembershipInFlightClaim(owner: AccountLibraryStateOwner, providerListId: String): Boolean {
        val field = AccountLibraryStateOwner::class.java
            .getDeclaredField("membershipInFlightSnapshotGenerations")
            .apply { isAccessible = true }
        val claims = field.get(owner) as ConcurrentHashMap<String, Long>
        return claims.containsKey(providerListId)
    }

    private fun snapshot(
        context: AuthenticatedRequestContext,
        totalVersion: Long,
    ) = snapshotForIds(context, totalVersion, listOf(LIST_ID))

    private fun snapshotForIds(
        context: AuthenticatedRequestContext,
        totalVersion: Long,
        listIds: List<String>,
    ) = AccountLibrarySnapshot(
        accountIdentity = context.accountIdentity,
        sessionGeneration = context.sessionGeneration,
        totalVersion = totalVersion,
        playlists = listIds.map { providerListId ->
            AccountPlaylistMembership(
                providerListId = providerListId,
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
            )
        },
        favorites = null,
    )

    private fun membership(
        songId: String,
        providerListId: String = LIST_ID,
    ) = AccountPlaylistTrackSnapshot(
        providerListId = providerListId,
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

    private fun emptyMembership() = AccountPlaylistTrackSnapshot(
        providerListId = LIST_ID,
        providerTotalCount = 0,
        rawRowCount = 0,
        unresolvedRowCount = 0,
        items = emptyList(),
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
        const val OTHER_LIST_ID = "list-2"
    }
}
