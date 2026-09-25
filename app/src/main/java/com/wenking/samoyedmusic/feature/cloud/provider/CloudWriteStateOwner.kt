package com.wenking.samoyedmusic.feature.cloud.provider

import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.wenking.samoyedmusic.feature.account.auth.AccountIdentity
import com.wenking.samoyedmusic.feature.account.auth.AuthenticatedRequestContext
import com.wenking.samoyedmusic.feature.account.auth.SessionGeneration
import com.wenking.samoyedmusic.feature.cloud.provider.remote.KugouCloudWriteRepository
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

sealed interface CloudWriteState {
    data object Idle : CloudWriteState
    data class Preparing(val membershipId: CloudMembershipId) : CloudWriteState
    data class Committing(val membershipId: CloudMembershipId) : CloudWriteState
    data class Reconciling(val membershipId: CloudMembershipId) : CloudWriteState
    data class Succeeded(val outcome: CloudDeleteOutcome.Succeeded) : CloudWriteState
    data class NoOpAlreadySatisfied(val outcome: CloudDeleteOutcome.NoOpAlreadySatisfied) : CloudWriteState
    data class Failed(val outcome: CloudDeleteOutcome.Failed) : CloudWriteState
    data class Ambiguous(val outcome: CloudDeleteOutcome.Ambiguous) : CloudWriteState
}

@Stable
class CloudWriteStateOwner(
    private val repository: CloudWriteRepository = KugouCloudWriteRepository(),
    private val currentContext: () -> AuthenticatedRequestContext?,
    private val requestScope: CoroutineScope? = null,
) : ViewModel() {
    private var commandGeneration = 0L
    private var boundIdentity: AccountIdentity? = null
    private var boundSession: SessionGeneration? = null
    private var activeJob: Job? = null

    var state: CloudWriteState by mutableStateOf(CloudWriteState.Idle)
        private set

    fun refreshAuthBinding() {
        val context = currentContext()
        if (context?.accountIdentity == boundIdentity && context?.sessionGeneration == boundSession) return
        commandGeneration++
        activeJob?.cancel()
        activeJob = null
        boundIdentity = context?.accountIdentity
        boundSession = context?.sessionGeneration
        state = CloudWriteState.Idle
    }

    fun delete(target: CloudMembershipId): CloudWriteSubmitResult {
        val context = currentContext() ?: return CloudWriteSubmitResult.LoginRequired
        if (activeJob?.isActive == true) return CloudWriteSubmitResult.Busy

        val localGeneration = ++commandGeneration
        val accountIdentity = context.accountIdentity
        val sessionGeneration = context.sessionGeneration
        boundIdentity = accountIdentity
        boundSession = sessionGeneration
        state = CloudWriteState.Preparing(target)

        val job = (requestScope ?: viewModelScope).launch(start = CoroutineStart.LAZY) {
            val outcome = try {
                repository.delete(context, target) { phase ->
                    if (mayPublish(localGeneration, accountIdentity, sessionGeneration)) {
                        state = phase.toState(target)
                    }
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                CloudDeleteOutcome.Failed(target, CloudWriteFailure.Unexpected)
            }

            if (!mayPublish(localGeneration, accountIdentity, sessionGeneration)) return@launch
            state = outcome.toState()
            if (commandGeneration == localGeneration) activeJob = null
        }
        activeJob = job
        job.start()
        return CloudWriteSubmitResult.Accepted
    }

    private fun mayPublish(
        localGeneration: Long,
        accountIdentity: AccountIdentity,
        sessionGeneration: SessionGeneration,
    ): Boolean {
        if (commandGeneration != localGeneration) return false
        val current = currentContext() ?: return false
        return current.accountIdentity == accountIdentity &&
            current.sessionGeneration == sessionGeneration &&
            boundIdentity == accountIdentity &&
            boundSession == sessionGeneration
    }
}

private fun CloudDeletePhase.toState(target: CloudMembershipId): CloudWriteState = when (this) {
    CloudDeletePhase.Preparing -> CloudWriteState.Preparing(target)
    CloudDeletePhase.Committing -> CloudWriteState.Committing(target)
    CloudDeletePhase.Reconciling -> CloudWriteState.Reconciling(target)
}

private fun CloudDeleteOutcome.toState(): CloudWriteState = when (this) {
    is CloudDeleteOutcome.Succeeded -> CloudWriteState.Succeeded(this)
    is CloudDeleteOutcome.NoOpAlreadySatisfied -> CloudWriteState.NoOpAlreadySatisfied(this)
    is CloudDeleteOutcome.Failed -> CloudWriteState.Failed(this)
    is CloudDeleteOutcome.Ambiguous -> CloudWriteState.Ambiguous(this)
}
