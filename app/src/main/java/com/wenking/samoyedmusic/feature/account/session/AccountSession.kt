package com.wenking.samoyedmusic.feature.account.session

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.saveable.listSaver

sealed interface AccountSessionState {
    data object LoggedIn : AccountSessionState

    data object LoggedOut : AccountSessionState
}

class AccountSessionController(
    initialState: AccountSessionState = AccountSessionState.LoggedOut,
    initialPendingLoginRequest: LoginRequest? = null,
) {
    var state: AccountSessionState by mutableStateOf(initialState)
        private set

    var pendingLoginRequest: LoginRequest? by mutableStateOf(initialPendingLoginRequest)
        private set

    fun requestLogin(request: LoginRequest) {
        pendingLoginRequest = request
    }

    fun completeLogin(): LoginRequest? {
        val completedRequest = pendingLoginRequest
        pendingLoginRequest = null
        state = AccountSessionState.LoggedIn
        return completedRequest
    }

    fun cancelLogin() {
        pendingLoginRequest = null
    }

    fun markLoggedIn() {
        state = AccountSessionState.LoggedIn
    }

    fun markLoggedOut() {
        pendingLoginRequest = null
        state = AccountSessionState.LoggedOut
    }

    fun snapshot(): AccountSessionSnapshot = AccountSessionSnapshot(
        state = state,
        pendingLoginRequest = pendingLoginRequest,
    )
}

data class AccountSessionSnapshot(
    val state: AccountSessionState,
    val pendingLoginRequest: LoginRequest?,
)

fun restoreAccountSessionController(snapshot: AccountSessionSnapshot): AccountSessionController =
    AccountSessionController(
        initialState = snapshot.state,
        initialPendingLoginRequest = snapshot.pendingLoginRequest,
    )

val AccountSessionControllerSaver = listSaver<AccountSessionController, String>(
    save = { controller ->
        val snapshot = controller.snapshot()
        listOf(
            if (snapshot.state == AccountSessionState.LoggedIn) "logged_in" else "logged_out",
            snapshot.pendingLoginRequest?.origin?.name.orEmpty(),
            snapshot.pendingLoginRequest?.intendedCapability?.name.orEmpty(),
        )
    },
    restore = { saved ->
        val pendingRequest = saved.getOrNull(1)
            ?.takeIf(String::isNotEmpty)
            ?.let(LoginOrigin::valueOf)
            ?.let { origin ->
                saved.getOrNull(2)
                    ?.takeIf(String::isNotEmpty)
                    ?.let(AccountCapability::valueOf)
                    ?.let { capability -> LoginRequest(origin, capability) }
            }
        restoreAccountSessionController(
            AccountSessionSnapshot(
                state = if (saved.firstOrNull() == "logged_in") {
                    AccountSessionState.LoggedIn
                } else {
                    AccountSessionState.LoggedOut
                },
                pendingLoginRequest = pendingRequest,
            ),
        )
    },
)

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
