package com.wenking.samoyedmusic.core.navigation

import com.wenking.samoyedmusic.feature.account.session.AccountSessionController
import com.wenking.samoyedmusic.feature.account.session.AccountSessionState
import com.wenking.samoyedmusic.feature.account.session.AccountCapability
import com.wenking.samoyedmusic.feature.account.session.LoginOrigin
import com.wenking.samoyedmusic.feature.account.session.LoginRequest
import com.wenking.samoyedmusic.feature.library.MyCapability
import com.wenking.samoyedmusic.feature.library.MyCapabilityAccess
import com.wenking.samoyedmusic.feature.library.accountOverviewLoginRequest
import com.wenking.samoyedmusic.feature.library.resolveMyCapability
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class AccountLoginIntegrationTest {
    @Test
    fun loggedOutGate_completionConsumesPendingDestinationWithoutAuthenticatingRoot() {
        val controller = AccountSessionController()
        val request = loginRequestFor(controller, MyCapability.Favorites)

        controller.requestLogin(request)
        val completedRequest = controller.completeLogin()

        assertEquals(AccountSessionState.LoggedOut, controller.state)
        assertEquals(request, completedRequest)
        assertNull(controller.pendingLoginRequest)
    }

    @Test
    fun favoritesGate_restoresFavoritesAfterLogin() {
        assertEquals(
            AppDestination.Favorites,
            completeLoginFor(MyCapability.Favorites),
        )
    }

    @Test
    fun cloudGate_restoresPrivateMusicCloudAfterLogin() {
        assertEquals(
            AppDestination.PrivateMusicCloud,
            completeLoginFor(MyCapability.PrivateMusicCloud),
        )
    }

    @Test
    fun listeningRankGate_restoresListeningRankAfterLogin() {
        assertEquals(
            AppDestination.ListeningRank,
            completeLoginFor(MyCapability.ListeningRank),
        )
    }

    @Test
    fun profileGate_restoresProfileAfterLogin() {
        assertEquals(
            AppDestination.Profile,
            destinationAfterLogin(LoginRequest(LoginOrigin.My, AccountCapability.Profile)),
        )
    }

    @Test
    fun syncedPlaylistsGate_returnsToLoggedInMyAfterLogin() {
        assertEquals(
            AppDestination.Library,
            completeLoginFor(MyCapability.SyncedPlaylists),
        )
    }

    @Test
    fun genericMyLogin_returnsToLoggedInMyAfterLogin() {
        val controller = AccountSessionController()
        controller.requestLogin(accountOverviewLoginRequest())

        val completedRequest = requireNotNull(controller.completeLogin())

        assertEquals(AccountSessionState.LoggedOut, controller.state)
        assertEquals(AppDestination.Library, destinationAfterLogin(completedRequest))
    }

    @Test
    fun settingsAccountDestinations_restoreAfterLogin() {
        assertEquals(
            AppDestination.MessageCenter,
            destinationAfterLogin(LoginRequest(LoginOrigin.Settings, AccountCapability.MessageCenter)),
        )
        assertEquals(
            AppDestination.SettingsAccount,
            destinationAfterLogin(LoginRequest(LoginOrigin.Settings, AccountCapability.AccountSettings)),
        )
    }

    private fun completeLoginFor(capability: MyCapability): AppDestination {
        val controller = AccountSessionController()
        controller.requestLogin(loginRequestFor(controller, capability))
        val completedRequest = requireNotNull(controller.completeLogin())

        assertEquals(AccountSessionState.LoggedOut, controller.state)
        return destinationAfterLogin(completedRequest)
    }

    private fun loginRequestFor(
        controller: AccountSessionController,
        capability: MyCapability,
    ) = (resolveMyCapability(controller.state, capability) as MyCapabilityAccess.LoginRequired).request
}
