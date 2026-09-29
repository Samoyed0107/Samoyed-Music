package com.wenking.samoyedmusic.feature.account.session

import com.wenking.samoyedmusic.feature.account.auth.AccountIdentity
import com.wenking.samoyedmusic.feature.account.auth.AccountProvider
import com.wenking.samoyedmusic.feature.account.auth.AuthFailure
import com.wenking.samoyedmusic.feature.account.auth.AuthenticatedDeviceContext
import com.wenking.samoyedmusic.feature.account.auth.AuthenticatedRequestContext
import com.wenking.samoyedmusic.feature.account.auth.AuthenticatedRequestExecutor
import com.wenking.samoyedmusic.feature.account.auth.AuthenticatedResponse
import com.wenking.samoyedmusic.feature.account.auth.ProductionAuthState
import com.wenking.samoyedmusic.feature.account.auth.SessionGeneration
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class AccountSessionControllerTest {
    @Test
    fun completingPendingNavigationCannotCreateAuthenticatedTruth() {
        val controller = AccountSessionController()
        val request = LoginRequest(LoginOrigin.My, AccountCapability.ListeningRank)

        assertEquals(AccountSessionState.LoggedOut, controller.state)
        controller.requestLogin(request)

        val completed = controller.completeLogin()

        assertEquals(AccountSessionState.LoggedOut, controller.state)
        assertEquals(request, completed)
        assertNull(controller.pendingLoginRequest)
    }

    @Test
    fun legacySavedLoggedInSnapshotFailsClosedWhilePendingNavigationSurvives() {
        val request = LoginRequest(LoginOrigin.Settings, AccountCapability.AccountSettings)
        val restored = restoreAccountSessionController(
            AccountSessionSnapshot(
                state = AccountSessionState.LoggedIn,
                pendingLoginRequest = request,
            ),
        )

        assertEquals(AccountSessionState.LoggedOut, restored.state)
        assertEquals(request, restored.pendingLoginRequest)
    }

    @Test
    fun legacySaverRestoreIgnoresLoggedInFieldAndPreservesPendingSettingsNavigation() {
        val restored = requireNotNull(
            AccountSessionControllerSaver.restore(
                listOf("true", LoginOrigin.Settings.name, AccountCapability.AccountSettings.name),
            ),
        )
        val request = LoginRequest(LoginOrigin.Settings, AccountCapability.AccountSettings)

        assertEquals(AccountSessionState.LoggedOut, restored.state)
        assertEquals(request, restored.pendingLoginRequest)
        assertEquals(request, restored.completeLogin())
        assertNull(restored.pendingLoginRequest)
    }

    @Test
    fun authProjection_distinguishesStoredAccountRecoveryFromTrueLoggedOutOrReauth() {
        val identity = AccountIdentity(AccountProvider.KUGOU, "provider-user-42")
        val context = AuthenticatedRequestContext(
            accountIdentity = identity,
            sessionGeneration = SessionGeneration(7L),
            provider = AccountProvider.KUGOU,
            deviceContext = AuthenticatedDeviceContext(
                mid = "mid",
                uuid = "uuid",
                dfid = null,
                deviceCode = "android",
            ),
            executor = AuthenticatedRequestExecutor { AuthenticatedResponse(200, "ok") },
        )

        assertEquals(
            AccountSessionState.LoggedIn,
            ProductionAuthState.LoggedIn(context).toAccountSessionState(),
        )
        listOf(
            ProductionAuthState.Restoring(identity),
            ProductionAuthState.Validating(identity),
            ProductionAuthState.RiskVerificationRequired(identity, AuthFailure.RiskVerificationRequired()),
            ProductionAuthState.DeviceValidationRequired(identity, AuthFailure.DeviceValidationRequired()),
            ProductionAuthState.ValidationUnavailable(identity, AuthFailure.Network),
        ).forEach { state ->
            assertEquals(AccountSessionState.Recovering, state.toAccountSessionState())
            assertNull(state.authenticatedAccountIdentityOrNull())
        }
        listOf(
            ProductionAuthState.LoggedOut,
            ProductionAuthState.ReAuthRequired(identity, AuthFailure.SecureValidationUnavailable),
            ProductionAuthState.Error(AuthFailure.InvalidResponse),
        ).forEach { state ->
            assertEquals(AccountSessionState.LoggedOut, state.toAccountSessionState())
            assertNull(state.authenticatedAccountIdentityOrNull())
        }
        assertEquals(identity, ProductionAuthState.LoggedIn(context).authenticatedAccountIdentityOrNull())
    }
}
