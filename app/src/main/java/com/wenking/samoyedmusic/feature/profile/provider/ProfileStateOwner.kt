package com.wenking.samoyedmusic.feature.profile.provider

import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.wenking.samoyedmusic.data.remote.kugou.profile.KugouProfileRepository
import com.wenking.samoyedmusic.feature.account.auth.AccountIdentity
import com.wenking.samoyedmusic.feature.account.auth.AuthenticatedRequestContext
import com.wenking.samoyedmusic.feature.account.auth.PrivateDataAuthority
import com.wenking.samoyedmusic.feature.account.auth.SessionGeneration
import com.wenking.samoyedmusic.feature.account.auth.privateDataAuthority
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

sealed interface ProfileState {
    data object LoggedOut : ProfileState
    data class Loading(
        val accountIdentity: AccountIdentity,
        val sessionGeneration: SessionGeneration,
    ) : ProfileState
    data class Content(
        val snapshot: ProfileProviderSnapshot,
        val sessionGeneration: SessionGeneration,
        val isRefreshing: Boolean = false,
        val refreshFailure: ProfileFailure? = null,
    ) : ProfileState
    data class Error(
        val accountIdentity: AccountIdentity,
        val error: ProfileFailure,
        val sessionGeneration: SessionGeneration,
    ) : ProfileState
}

@Stable
class ProfileStateOwner(
    private val repository: ProfileRepository = KugouProfileRepository(),
    private val currentContext: () -> AuthenticatedRequestContext?,
    private val requestScope: CoroutineScope? = null,
) : ViewModel() {
    private data class ProfileRequest(
        val authority: PrivateDataAuthority,
        val generation: Long,
    )

    private var requestGeneration = 0L
    private var boundAuthority: PrivateDataAuthority? = null
    private var inFlightRequest: ProfileRequest? = null

    var state: ProfileState by mutableStateOf(ProfileState.LoggedOut)
        private set

    fun refresh() {
        val context = currentContext()
        if (context == null) {
            requestGeneration++
            boundAuthority = null
            inFlightRequest = null
            state = ProfileState.LoggedOut
            return
        }
        val authority = context.privateDataAuthority()
        if (inFlightRequest?.authority == authority) return
        val previousContent = (state as? ProfileState.Content)?.takeIf {
            boundAuthority == authority &&
                it.snapshot.accountIdentity == context.accountIdentity &&
                it.sessionGeneration == context.sessionGeneration
        }
        val localGeneration = ++requestGeneration
        val accountIdentity = context.accountIdentity
        val sessionGeneration = context.sessionGeneration
        boundAuthority = authority
        val request = ProfileRequest(authority, localGeneration)
        inFlightRequest = request
        state = previousContent?.copy(isRefreshing = true, refreshFailure = null)
            ?: ProfileState.Loading(accountIdentity, sessionGeneration)
        (requestScope ?: viewModelScope).launch {
            try {
                val result = repository.load(context)
                if (!isCurrent(localGeneration, authority)) return@launch
                state = when (result) {
                    is ProfileResult.Success -> if (result.snapshot.accountIdentity == accountIdentity) {
                        ProfileState.Content(result.snapshot, sessionGeneration)
                    } else {
                        previousContent?.copy(
                            isRefreshing = false,
                            refreshFailure = ProfileFailure.AccountIdentityMismatch,
                        ) ?: ProfileState.Error(
                            accountIdentity,
                            ProfileFailure.AccountIdentityMismatch,
                            sessionGeneration,
                        )
                    }
                    is ProfileResult.Failure -> when (result.error) {
                        ProfileFailure.SessionExpired,
                        is ProfileFailure.RiskVerificationRequired,
                        -> ProfileState.LoggedOut
                        else -> previousContent?.copy(
                            isRefreshing = false,
                            refreshFailure = result.error,
                        ) ?: ProfileState.Error(accountIdentity, result.error, sessionGeneration)
                    }
                }
            } finally {
                if (inFlightRequest == request) inFlightRequest = null
            }
        }
    }

    private fun isCurrent(
        localGeneration: Long,
        authority: PrivateDataAuthority,
    ): Boolean {
        val current = currentContext() ?: return false
        return requestGeneration == localGeneration &&
            current.privateDataAuthority() == authority &&
            boundAuthority == authority
    }

    companion object {
        fun productionFactory(
            currentContext: () -> AuthenticatedRequestContext?,
        ): ViewModelProvider.Factory = object : ViewModelProvider.Factory {
            @Suppress("UNCHECKED_CAST")
            override fun <T : ViewModel> create(modelClass: Class<T>): T {
                require(modelClass.isAssignableFrom(ProfileStateOwner::class.java))
                return ProfileStateOwner(currentContext = currentContext) as T
            }
        }
    }
}
