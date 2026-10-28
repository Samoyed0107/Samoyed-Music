package com.wenking.samoyedmusic.core.navigation

import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.junit4.createComposeRule
import com.wenking.samoyedmusic.feature.account.auth.SessionGeneration
import com.wenking.samoyedmusic.feature.account.library.AccountPlaylistTrackSnapshot
import com.wenking.samoyedmusic.feature.account.library.AccountReadFailure
import com.wenking.samoyedmusic.feature.account.library.presentation.AccountPlaylistMembershipPresentationState
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class AccountMembershipRouteLivenessR3Test {
    @get:Rule val compose = createComposeRule()

    @Test
    fun r2B02_sameRouteContentToNotLoadedAutoStartsExactlyOneReplacementLoad() {
        val state = mutableStateOf<AccountPlaylistMembershipPresentationState>(
            AccountPlaylistMembershipPresentationState.Content(snapshot()),
        )
        val calls = mutableListOf<String>()

        compose.setContent {
            AccountMembershipAutoLoadEffect(
                routeSegment = "account:user:list-1",
                sessionGeneration = SessionGeneration(60),
                providerListId = "list-1",
                membershipState = state.value,
                invalidationRevision = 0L,
                onLoad = { id ->
                    calls += id
                    state.value = AccountPlaylistMembershipPresentationState.Loading
                },
            )
        }
        compose.waitForIdle()
        assertEquals(emptyList<String>(), calls)

        compose.runOnIdle { state.value = AccountPlaylistMembershipPresentationState.NotLoaded }
        compose.waitForIdle()

        assertEquals(listOf("list-1"), calls)
        assertEquals(AccountPlaylistMembershipPresentationState.Loading, state.value)

        compose.runOnIdle {
            state.value = AccountPlaylistMembershipPresentationState.Content(snapshot())
        }
        compose.waitForIdle()
        assertEquals(listOf("list-1"), calls)
    }

    @Test
    fun r2B02_loadingAndErrorNeverAutoLoopWhileLaterNotLoadedCanStartNewGeneration() {
        val state = mutableStateOf<AccountPlaylistMembershipPresentationState>(
            AccountPlaylistMembershipPresentationState.Loading,
        )
        var calls = 0

        compose.setContent {
            AccountMembershipAutoLoadEffect(
                routeSegment = "account:user:list-1",
                sessionGeneration = SessionGeneration(61),
                providerListId = "list-1",
                membershipState = state.value,
                invalidationRevision = 0L,
                onLoad = {
                    calls += 1
                    state.value = AccountPlaylistMembershipPresentationState.Loading
                },
            )
        }
        compose.waitForIdle()
        assertEquals(0, calls)

        compose.runOnIdle {
            state.value = AccountPlaylistMembershipPresentationState.Error(AccountReadFailure.Transport)
        }
        compose.waitForIdle()
        assertEquals(0, calls)

        compose.runOnIdle { state.value = AccountPlaylistMembershipPresentationState.NotLoaded }
        compose.waitForIdle()
        assertEquals(1, calls)

        compose.runOnIdle { state.value = AccountPlaylistMembershipPresentationState.NotLoaded }
        compose.waitForIdle()
        assertEquals(2, calls)
    }

    @Test
    fun r2B02_sessionKeyChangeDoesNotLoadUnlessCurrentMembershipIsActuallyNotLoaded() {
        val state = mutableStateOf<AccountPlaylistMembershipPresentationState>(
            AccountPlaylistMembershipPresentationState.Content(snapshot()),
        )
        val generation = mutableStateOf(SessionGeneration(62))
        var calls = 0

        compose.setContent {
            AccountMembershipAutoLoadEffect(
                routeSegment = "account:user:list-1",
                sessionGeneration = generation.value,
                providerListId = "list-1",
                membershipState = state.value,
                invalidationRevision = 0L,
                onLoad = { calls += 1 },
            )
        }
        compose.waitForIdle()

        compose.runOnIdle { generation.value = SessionGeneration(63) }
        compose.waitForIdle()
        assertEquals(0, calls)

        compose.runOnIdle { state.value = AccountPlaylistMembershipPresentationState.NotLoaded }
        compose.waitForIdle()
        assertEquals(1, calls)
    }

    private fun snapshot() = AccountPlaylistTrackSnapshot(
        providerListId = "list-1",
        providerTotalCount = 0,
        rawRowCount = 0,
        unresolvedRowCount = 0,
        items = emptyList(),
    )
}
