package com.kugouconcept.pad.feature.account.session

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
}
