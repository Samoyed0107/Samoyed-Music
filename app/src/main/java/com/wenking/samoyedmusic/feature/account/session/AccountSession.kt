package com.wenking.samoyedmusic.feature.account.session

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.saveable.listSaver
import com.wenking.samoyedmusic.feature.account.auth.AccountIdentity
import com.wenking.samoyedmusic.feature.account.auth.ProductionAuthState

sealed interface AccountSessionState {
    data object LoggedIn : AccountSessionState

    data object Recovering : AccountSessionState

    data object LoggedOut : AccountSessionState
}

class AccountSessionController(
    initialPendingLoginRequest: LoginRequest? = null,
) {
    /** Legacy UI/access projection only. Authentication truth lives in ProductionAuthController. */
    val state: AccountSessionState
        get() = AccountSessionState.LoggedOut

    var pendingLoginRequest: LoginRequest? by mutableStateOf(initialPendingLoginRequest)
        private set

    fun requestLogin(request: LoginRequest) {
        pendingLoginRequest = request
    }

    fun completeLogin(): LoginRequest? {
        val completedRequest = pendingLoginRequest
        pendingLoginRequest = null
        return completedRequest
    }

    fun cancelLogin() {
        pendingLoginRequest = null
    }

    fun snapshot(): AccountSessionSnapshot = AccountSessionSnapshot(
        state = AccountSessionState.LoggedOut,
        pendingLoginRequest = pendingLoginRequest,
    )
}

data class AccountSessionSnapshot(
    val state: AccountSessionState,
    val pendingLoginRequest: LoginRequest?,
)

fun restoreAccountSessionController(snapshot: AccountSessionSnapshot): AccountSessionController =
    AccountSessionController(
        initialPendingLoginRequest = snapshot.pendingLoginRequest,
    )

val AccountSessionControllerSaver = listSaver<AccountSessionController, String>(
    save = { controller ->
        val snapshot = controller.snapshot()
        listOf(
            snapshot.pendingLoginRequest?.origin?.name.orEmpty(),
            snapshot.pendingLoginRequest?.intendedCapability?.name.orEmpty(),
        )
    },
    restore = { saved ->
        // Saved state from the legacy three-field saver may still begin with an old auth flag.
        // Its value is intentionally ignored: local saved state is never authentication authority.
        val pendingOffset = if (saved.size >= 3) 1 else 0
        val pendingRequest = saved.getOrNull(pendingOffset)
            ?.takeIf(String::isNotEmpty)
            ?.let(LoginOrigin::valueOf)
            ?.let { origin ->
                saved.getOrNull(pendingOffset + 1)
                    ?.takeIf(String::isNotEmpty)
                    ?.let(AccountCapability::valueOf)
                    ?.let { capability -> LoginRequest(origin, capability) }
            }
        restoreAccountSessionController(
            AccountSessionSnapshot(
                state = AccountSessionState.LoggedOut,
                pendingLoginRequest = pendingRequest,
            ),
        )
    },
)

fun ProductionAuthState.toAccountSessionState(): AccountSessionState = when (this) {
    is ProductionAuthState.LoggedIn -> AccountSessionState.LoggedIn
    is ProductionAuthState.Restoring,
    is ProductionAuthState.Validating,
    is ProductionAuthState.ValidationUnavailable,
    is ProductionAuthState.RiskVerificationRequired,
    is ProductionAuthState.DeviceValidationRequired,
    -> AccountSessionState.Recovering
    ProductionAuthState.LoggedOut,
    is ProductionAuthState.ReAuthRequired,
    is ProductionAuthState.Error,
    -> AccountSessionState.LoggedOut
}

fun ProductionAuthState.authenticatedAccountIdentityOrNull(): AccountIdentity? =
    (this as? ProductionAuthState.LoggedIn)?.context?.accountIdentity

enum class AccountCapability {
    AccountOverview,
    Favorites,
    PrivateMusicCloud,
    ListeningRank,
    Profile,
    SyncedPlaylists,
    MessageCenter,
    AccountSettings,
}

enum class LoginOrigin {
    My,
    Settings,
}

data class LoginRequest(
    val origin: LoginOrigin,
    val intendedCapability: AccountCapability,
)
