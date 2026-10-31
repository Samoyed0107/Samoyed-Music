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
import com.wenking.samoyedmusic.feature.account.auth.KugouSessionNamespace
import com.wenking.samoyedmusic.feature.account.auth.SessionGeneration
import com.wenking.samoyedmusic.feature.cloud.provider.remote.KugouCloudWriteRepository
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

data class CloudDeleteAuthBinding(
    val accountIdentity: AccountIdentity,
    val sessionGeneration: SessionGeneration,
    val sessionNamespace: KugouSessionNamespace = sessionGeneration.namespace,
)

internal fun AuthenticatedRequestContext.cloudDeleteAuthBinding(): CloudDeleteAuthBinding =
    CloudDeleteAuthBinding(accountIdentity, sessionGeneration, sessionNamespace)

sealed interface CloudWriteState {
    val binding: CloudDeleteAuthBinding?

    data object Idle : CloudWriteState {
        override val binding: CloudDeleteAuthBinding? = null
    }

    data class Preparing(
        val membershipId: CloudMembershipId,
        override val binding: CloudDeleteAuthBinding,
    ) : CloudWriteState

    data class Committing(
        val membershipId: CloudMembershipId,
        override val binding: CloudDeleteAuthBinding,
    ) : CloudWriteState

    data class Reconciling(
        val membershipId: CloudMembershipId,
        override val binding: CloudDeleteAuthBinding,
    ) : CloudWriteState

    data class Succeeded(
        val outcome: CloudDeleteOutcome.Succeeded,
        override val binding: CloudDeleteAuthBinding,
    ) : CloudWriteState

    data class NoOpAlreadySatisfied(
        val outcome: CloudDeleteOutcome.NoOpAlreadySatisfied,
        override val binding: CloudDeleteAuthBinding,
    ) : CloudWriteState

    data class Failed(
        val outcome: CloudDeleteOutcome.Failed,
        override val binding: CloudDeleteAuthBinding,
    ) : CloudWriteState

    data class Ambiguous(
        val outcome: CloudDeleteOutcome.Ambiguous,
        override val binding: CloudDeleteAuthBinding,
    ) : CloudWriteState
}

internal fun CloudWriteState.matchesTerminalRefreshBinding(currentBinding: CloudDeleteAuthBinding?): Boolean {
    if (currentBinding == null || binding != currentBinding) return false
    val membershipId = when (this) {
        is CloudWriteState.Succeeded -> outcome.membershipId
        is CloudWriteState.NoOpAlreadySatisfied -> outcome.membershipId
        else -> return false
    }
    return membershipId.accountIdentity == currentBinding.accountIdentity
}

internal fun CloudWriteState.refreshCloudReadIfCurrent(
    currentBinding: CloudDeleteAuthBinding?,
    refresh: () -> Unit,
): Boolean {
    if (!matchesTerminalRefreshBinding(currentBinding)) return false
    refresh()
    return true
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
        val binding = context.cloudDeleteAuthBinding()
        boundIdentity = accountIdentity
        boundSession = sessionGeneration
        state = CloudWriteState.Preparing(target, binding)

        val job = (requestScope ?: viewModelScope).launch(start = CoroutineStart.LAZY) {
            val outcome = try {
                repository.delete(context, target) { phase ->
                    if (mayPublish(localGeneration, accountIdentity, sessionGeneration)) {
                        state = phase.toState(target, binding)
                    }
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                CloudDeleteOutcome.Failed(target, CloudWriteFailure.Unexpected)
            }

            if (!mayPublish(localGeneration, accountIdentity, sessionGeneration)) return@launch
            state = outcome.toState(binding)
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

    companion object {
        fun productionFactory(
            currentContext: () -> AuthenticatedRequestContext?,
        ): ViewModelProvider.Factory = object : ViewModelProvider.Factory {
            @Suppress("UNCHECKED_CAST")
            override fun <T : ViewModel> create(modelClass: Class<T>): T {
                require(modelClass.isAssignableFrom(CloudWriteStateOwner::class.java))
                return CloudWriteStateOwner(currentContext = currentContext) as T
            }
        }
    }
}

private fun CloudDeletePhase.toState(
    target: CloudMembershipId,
    binding: CloudDeleteAuthBinding,
): CloudWriteState = when (this) {
    CloudDeletePhase.Preparing -> CloudWriteState.Preparing(target, binding)
    CloudDeletePhase.Committing -> CloudWriteState.Committing(target, binding)
    CloudDeletePhase.Reconciling -> CloudWriteState.Reconciling(target, binding)
}

private fun CloudDeleteOutcome.toState(binding: CloudDeleteAuthBinding): CloudWriteState = when (this) {
    is CloudDeleteOutcome.Succeeded -> CloudWriteState.Succeeded(this, binding)
    is CloudDeleteOutcome.NoOpAlreadySatisfied -> CloudWriteState.NoOpAlreadySatisfied(this, binding)
    is CloudDeleteOutcome.Failed -> CloudWriteState.Failed(this, binding)
    is CloudDeleteOutcome.Ambiguous -> CloudWriteState.Ambiguous(this, binding)
}
