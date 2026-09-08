package com.wenking.samoyedmusic.feature.account.session

import org.junit.Assert.assertEquals
import org.junit.Test

class AccountSessionControllerTest {
    @Test
    fun defaultsToLoggedOutAndCanSwitchThroughTypedApi() {
        val controller = AccountSessionController()

        assertEquals(AccountSessionState.LoggedOut, controller.state)

        controller.markLoggedIn()
        assertEquals(AccountSessionState.LoggedIn, controller.state)

        controller.markLoggedOut()
        assertEquals(AccountSessionState.LoggedOut, controller.state)
    }

    @Test
    fun snapshotRestorePreservesLoginAndPendingRestorationIntentAcrossRecreation() {
        val loggedIn = AccountSessionController().apply { markLoggedIn() }
        val restoredLoggedIn = restoreAccountSessionController(loggedIn.snapshot())
        assertEquals(AccountSessionState.LoggedIn, restoredLoggedIn.state)

        val pending = AccountSessionController().apply {
            requestLogin(LoginRequest(LoginOrigin.My, AccountCapability.ListeningRank))
        }
        val restoredPending = restoreAccountSessionController(pending.snapshot())
        assertEquals(AccountSessionState.LoggedOut, restoredPending.state)
        assertEquals(pending.pendingLoginRequest, restoredPending.pendingLoginRequest)
        assertEquals(AccountSessionState.LoggedIn, restoredPending.apply { completeLogin() }.state)
    }
}
