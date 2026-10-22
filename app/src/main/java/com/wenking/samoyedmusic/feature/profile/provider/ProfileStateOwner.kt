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
import com.wenking.samoyedmusic.feature.account.auth.SessionGeneration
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
    private var requestGeneration = 0L

    var state: ProfileState by mutableStateOf(ProfileState.LoggedOut)
        private set

    fun refresh() {
        val context = currentContext()
        val localGeneration = ++requestGeneration
        if (context == null) {
            state = ProfileState.LoggedOut
            return
        }
        val accountIdentity = context.accountIdentity
        val sessionGeneration = context.sessionGeneration
        state = ProfileState.Loading(accountIdentity, sessionGeneration)
        (requestScope ?: viewModelScope).launch {
            val result = repository.load(context)
            if (!isCurrent(localGeneration, accountIdentity, sessionGeneration)) return@launch
            state = when (result) {
                is ProfileResult.Success -> ProfileState.Content(result.snapshot, sessionGeneration)
                is ProfileResult.Failure -> ProfileState.Error(accountIdentity, result.error, sessionGeneration)
            }
        }
    }

    private fun isCurrent(
        localGeneration: Long,
        accountIdentity: AccountIdentity,
        sessionGeneration: SessionGeneration,
    ): Boolean {
        val current = currentContext() ?: return false
        return requestGeneration == localGeneration &&
            current.accountIdentity == accountIdentity &&
            current.sessionGeneration == sessionGeneration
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
