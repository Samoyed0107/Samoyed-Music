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
import com.wenking.samoyedmusic.feature.cloud.provider.remote.BackendCloudCapacityRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

sealed interface CloudCapacityState {
    data object LoginRequired : CloudCapacityState
    data object Idle : CloudCapacityState
    data class Loading(
        val accountIdentity: AccountIdentity,
        val sessionGeneration: SessionGeneration,
    ) : CloudCapacityState
    data class Available(
        val snapshot: CloudCapacitySnapshot,
        val fetchedAtMillis: Long,
    ) : CloudCapacityState
    data class Partial(
        val snapshot: CloudCapacitySnapshot,
        val fetchedAtMillis: Long,
    ) : CloudCapacityState
    data class Unavailable(
        val accountIdentity: AccountIdentity,
        val sessionGeneration: SessionGeneration,
        val fetchedAtMillis: Long,
    ) : CloudCapacityState
    data class Error(
        val accountIdentity: AccountIdentity,
        val sessionGeneration: SessionGeneration,
        val failure: CloudCapacityFailure,
    ) : CloudCapacityState
}

@Stable
class CloudCapacityStateOwner(
    private val repository: CloudCapacityRepository = BackendCloudCapacityRepository(),
    private val currentContext: () -> AuthenticatedRequestContext?,
    private val currentProviderListVersion: () -> Long? = { null },
    private val requestScope: CoroutineScope? = null,
    private val clockMillis: () -> Long = System::currentTimeMillis,
) : ViewModel() {
    private var requestGeneration = 0L
    private var boundIdentity: AccountIdentity? = null
    private var boundSession: SessionGeneration? = null
    private var activeJob: Job? = null
    private var lastAttemptAtMillis: Long? = null
    private var pendingMutationRefresh: RefreshBinding? = null
    private var disposed = false

    var state: CloudCapacityState by mutableStateOf(CloudCapacityState.Idle)
        private set

    fun refreshAuthBinding() {
        val context = currentContext()
        if (context?.accountIdentity == boundIdentity && context?.sessionGeneration == boundSession) return
        requestGeneration++
        activeJob?.cancel()
        activeJob = null
        pendingMutationRefresh = null
        boundIdentity = context?.accountIdentity
        boundSession = context?.sessionGeneration
        lastAttemptAtMillis = null
        state = if (context == null) CloudCapacityState.LoginRequired else CloudCapacityState.Idle
    }

    fun refresh() {
        refresh(forceAfterActive = false)
    }

    fun refreshAfterConfirmedMutation() {
        refresh(forceAfterActive = true)
    }

    private fun refresh(forceAfterActive: Boolean) {
        if (disposed) return
        val context = currentContext()
        if (context == null) {
            requestGeneration++
            activeJob?.cancel()
            activeJob = null
            pendingMutationRefresh = null
            boundIdentity = null
            boundSession = null
            lastAttemptAtMillis = null
            state = CloudCapacityState.LoginRequired
            return
        }
        if (
            context.accountIdentity != boundIdentity ||
            context.sessionGeneration != boundSession
        ) {
            refreshAuthBinding()
        }
        if (activeJob?.isActive == true) {
            if (forceAfterActive) {
                pendingMutationRefresh = RefreshBinding(
                    accountIdentity = context.accountIdentity,
                    sessionGeneration = context.sessionGeneration,
                )
            }
            return
        }
        startRefresh(context)
    }

    private fun startRefresh(context: AuthenticatedRequestContext) {
        val localGeneration = ++requestGeneration
        val identity = context.accountIdentity
        val session = context.sessionGeneration
        boundIdentity = identity
        boundSession = session
        lastAttemptAtMillis = clockMillis()
        state = CloudCapacityState.Loading(identity, session)
        val job = (requestScope ?: viewModelScope).launch(start = CoroutineStart.LAZY) {
            try {
                val result = repository.load(context, currentProviderListVersion())
                if (!isCurrent(localGeneration, identity, session)) return@launch
                val now = clockMillis()
                state = when (result) {
                    is CloudCapacityResult.Success -> {
                        if (result.snapshot.usedBytes != null && result.snapshot.totalBytes != null) {
                            CloudCapacityState.Available(result.snapshot, now)
                        } else {
                            CloudCapacityState.Partial(result.snapshot, now)
                        }
                    }
                    CloudCapacityResult.Unavailable ->
                        CloudCapacityState.Unavailable(identity, session, now)
                    is CloudCapacityResult.Failure -> when (result.failure) {
                        CloudCapacityFailure.Stale -> CloudCapacityState.Idle
                        else -> CloudCapacityState.Error(identity, session, result.failure)
                    }
                }
            } finally {
                if (isCurrent(localGeneration, identity, session)) {
                    activeJob = null
                    val pending = pendingMutationRefresh
                    if (
                        pending?.accountIdentity == identity &&
                        pending.sessionGeneration == session
                    ) {
                        pendingMutationRefresh = null
                        val current = currentContext()
                        if (
                            !disposed &&
                            current?.accountIdentity == identity &&
                            current.sessionGeneration == session
                        ) {
                            startRefresh(current)
                        }
                    }
                }
            }
        }
        activeJob = job
        job.start()
    }

    fun refreshIfStale() {
        val context = currentContext()
        if (context == null) {
            refreshAuthBinding()
            return
        }
        if (
            context.accountIdentity != boundIdentity ||
            context.sessionGeneration != boundSession
        ) {
            refreshAuthBinding()
        }
        val lastAttempt = lastAttemptAtMillis
        val now = clockMillis()
        if (lastAttempt == null || now - lastAttempt >= CAPACITY_FRESHNESS_TTL_MS) {
            refresh()
        }
    }

    private fun isCurrent(
        localGeneration: Long,
        identity: AccountIdentity,
        session: SessionGeneration,
    ): Boolean {
        val current = currentContext() ?: return false
        return requestGeneration == localGeneration &&
            current.accountIdentity == identity &&
            current.sessionGeneration == session &&
            boundIdentity == identity &&
            boundSession == session
    }

    override fun onCleared() {
        disposed = true
        requestGeneration++
        pendingMutationRefresh = null
        activeJob?.cancel()
        activeJob = null
        super.onCleared()
    }

    private data class RefreshBinding(
        val accountIdentity: AccountIdentity,
        val sessionGeneration: SessionGeneration,
    )

    companion object {
        /**
         * Samoyed-local foreground freshness bound. Provider get_version exposes no push or
         * trustworthy wall-clock timestamp, so capacity uses event refresh plus this bounded TTL.
         */
        const val CAPACITY_FRESHNESS_TTL_MS = 60_000L

        fun productionFactory(
            currentContext: () -> AuthenticatedRequestContext?,
            currentProviderListVersion: () -> Long?,
        ): ViewModelProvider.Factory = object : ViewModelProvider.Factory {
            @Suppress("UNCHECKED_CAST")
            override fun <T : ViewModel> create(modelClass: Class<T>): T {
                require(modelClass.isAssignableFrom(CloudCapacityStateOwner::class.java))
                return CloudCapacityStateOwner(
                    currentContext = currentContext,
                    currentProviderListVersion = currentProviderListVersion,
                ) as T
            }
        }
    }
}
