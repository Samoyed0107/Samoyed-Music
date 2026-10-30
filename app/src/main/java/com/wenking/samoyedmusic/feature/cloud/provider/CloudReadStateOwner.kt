package com.wenking.samoyedmusic.feature.cloud.provider

import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.wenking.samoyedmusic.feature.account.auth.AccountIdentity
import com.wenking.samoyedmusic.feature.account.auth.AuthenticatedRequestContext
import com.wenking.samoyedmusic.feature.account.auth.SessionGeneration
import com.wenking.samoyedmusic.feature.cloud.provider.remote.BackendCloudReadRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

sealed interface CloudReadState {
    data object LoginRequired : CloudReadState
    data object Idle : CloudReadState
    data class Loading(
        val accountIdentity: AccountIdentity,
        val sessionGeneration: SessionGeneration? = null,
    ) : CloudReadState
    data class Content(val snapshot: CloudReadSnapshot) : CloudReadState
    data class Empty(val snapshot: CloudReadSnapshot) : CloudReadState
    data class Error(
        val accountIdentity: AccountIdentity,
        val failure: CloudReadFailure,
        val sessionGeneration: SessionGeneration? = null,
    ) : CloudReadState
    data class RiskVerificationRequired(
        val accountIdentity: AccountIdentity,
        val eventId: String?,
        val sessionGeneration: SessionGeneration? = null,
    ) : CloudReadState
    data class ReAuthRequired(
        val accountIdentity: AccountIdentity,
        val failure: CloudReadFailure,
        val sessionGeneration: SessionGeneration? = null,
    ) : CloudReadState
}

@Stable
class CloudReadStateOwner(
    private val repository: CloudReadRepository = BackendCloudReadRepository(),
    private val currentContext: () -> AuthenticatedRequestContext?,
    private val requestScope: CoroutineScope? = null,
) : ViewModel() {
    private var requestGeneration = 0L
    private var boundIdentity: AccountIdentity? = null
    private var boundSession: SessionGeneration? = null

    var state: CloudReadState by mutableStateOf(CloudReadState.Idle)
        private set

    fun refreshAuthBinding() {
        val context = currentContext()
        if (context?.accountIdentity == boundIdentity && context?.sessionGeneration == boundSession) return
        requestGeneration++
        boundIdentity = context?.accountIdentity
        boundSession = context?.sessionGeneration
        state = if (context == null) CloudReadState.LoginRequired else CloudReadState.Idle
    }

    fun refresh() {
        val context = currentContext()
        val localGeneration = ++requestGeneration
        if (context == null) {
            boundIdentity = null
            boundSession = null
            state = CloudReadState.LoginRequired
            return
        }
        val accountIdentity = context.accountIdentity
        val sessionGeneration = context.sessionGeneration
        boundIdentity = accountIdentity
        boundSession = sessionGeneration
        state = CloudReadState.Loading(accountIdentity, sessionGeneration)
        (requestScope ?: viewModelScope).launch {
            val result = repository.load(context)
            if (!isCurrent(localGeneration, accountIdentity, sessionGeneration)) return@launch
            state = when (result) {
                is CloudReadResult.Success -> mapSuccess(context, result.snapshot)
                is CloudReadResult.Failure -> when (val failure = result.failure) {
                    CloudReadFailure.Stale -> CloudReadState.Idle
                    CloudReadFailure.SessionExpired ->
                        CloudReadState.ReAuthRequired(accountIdentity, failure, sessionGeneration)
                    is CloudReadFailure.RiskVerificationRequired ->
                        CloudReadState.RiskVerificationRequired(accountIdentity, failure.eventId, sessionGeneration)
                    else -> CloudReadState.Error(accountIdentity, failure, sessionGeneration)
                }
            }
        }
    }

    private fun mapSuccess(context: AuthenticatedRequestContext, snapshot: CloudReadSnapshot): CloudReadState {
        if (snapshot.accountIdentity != context.accountIdentity ||
            snapshot.sessionGeneration != context.sessionGeneration ||
            snapshot.providerTotal != snapshot.orderedItems.size.toLong()
        ) {
            return CloudReadState.Error(
                context.accountIdentity,
                CloudReadFailure.InvalidResponse,
                context.sessionGeneration,
            )
        }
        return if (snapshot.providerTotal == 0L) CloudReadState.Empty(snapshot) else CloudReadState.Content(snapshot)
    }

    private fun isCurrent(
        localGeneration: Long,
        accountIdentity: AccountIdentity,
        sessionGeneration: SessionGeneration,
    ): Boolean {
        val current = currentContext() ?: return false
        return requestGeneration == localGeneration &&
            current.accountIdentity == accountIdentity &&
            current.sessionGeneration == sessionGeneration &&
            boundIdentity == accountIdentity &&
            boundSession == sessionGeneration
    }

    companion object {
        fun productionFactory(
            currentContext: () -> AuthenticatedRequestContext?,
        ): ViewModelProvider.Factory = object : ViewModelProvider.Factory {
            @Suppress("UNCHECKED_CAST")
            override fun <T : ViewModel> create(modelClass: Class<T>): T {
                require(modelClass.isAssignableFrom(CloudReadStateOwner::class.java))
                return CloudReadStateOwner(currentContext = currentContext) as T
            }
        }
    }
}
