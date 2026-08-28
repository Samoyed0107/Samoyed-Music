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

    fun markLoggedIn() {
        state = AccountSessionState.LoggedIn
    }

    fun markLoggedOut() {
        state = AccountSessionState.LoggedOut
    }
}

enum class AccountCapability {
    AccountOverview,
    Favorites,
    PrivateMusicCloud,
    ListeningRank,
    SyncedPlaylists,
}

enum class LoginOrigin {
    My,
}

data class LoginRequest(
    val origin: LoginOrigin,
    val intendedCapability: AccountCapability,
)
