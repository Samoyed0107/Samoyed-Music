package com.kugouconcept.pad.feature.account.session

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

sealed interface AccountSessionState {
    data object LoggedIn : AccountSessionState

    data object LoggedOut : AccountSessionState
}

class AccountSessionController(
    initialState: AccountSessionState = AccountSessionState.LoggedOut,
) {
    var state: AccountSessionState by mutableStateOf(initialState)
        private set

    var pendingLoginRequest: LoginRequest? by mutableStateOf(null)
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
}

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
