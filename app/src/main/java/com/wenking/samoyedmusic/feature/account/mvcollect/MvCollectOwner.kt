package com.wenking.samoyedmusic.feature.account.mvcollect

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
import com.wenking.samoyedmusic.feature.account.auth.MutationAuthorityEpoch
import com.wenking.samoyedmusic.feature.account.auth.SessionGeneration
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

sealed interface MvCollectOwnerState {
    data object Idle : MvCollectOwnerState
    data class Pending(val generation: Long, val target: MvCollectIdentity, val desired: MvCollectState? = null) : MvCollectOwnerState
    data class Relation(val target: MvCollectIdentity, val state: MvCollectState) : MvCollectOwnerState
    data class Failed(
        val target: MvCollectIdentity,
        val failure: MvCollectWriteFailure,
        val observedState: MvCollectState = MvCollectState.Unknown,
    ) : MvCollectOwnerState
    data class Ambiguous(
        val target: MvCollectIdentity,
        val observed: MvCollectState,
        val desired: MvCollectState? = null,
    ) : MvCollectOwnerState
}

@Stable
class MvCollectOwner(
    private val reader: MvCollectReadStateRepository,
    private val writer: KugouMvCollectWriteRepository,
    private val currentContext: () -> AuthenticatedRequestContext?,
    private val requestScope: CoroutineScope? = null,
    private val currentBackendAuthorityRevision: () -> Long = { 0L },
) : ViewModel() {
    private val operationGeneration = AtomicLong(0L)
    private val mutationAuthority = MutationAuthorityEpoch(currentBackendAuthorityRevision)
    private var boundIdentity: AccountIdentity? = null
    private var boundGeneration: SessionGeneration? = null
    private var boundNamespace: KugouSessionNamespace? = null
    private var boundBackendAuthorityRevision: Long? = null
    private var lastConfirmed: ConfirmedRelation? = null
    private var refreshedEntry: Pair<Any, MvCollectIdentity>? = null

    var state: MvCollectOwnerState by mutableStateOf(MvCollectOwnerState.Idle)
        private set

    fun refreshAuthBinding() {
        val current = currentContext()
        val backendAuthorityRevision = currentBackendAuthorityRevision()
        if (current?.accountIdentity == boundIdentity &&
            current?.sessionGeneration == boundGeneration &&
            current?.sessionNamespace == boundNamespace &&
            backendAuthorityRevision == boundBackendAuthorityRevision
        ) return
        mutationAuthority.advance()
        operationGeneration.incrementAndGet()
        lastConfirmed = null
        refreshedEntry = null
        bind(current, backendAuthorityRevision)
        state = MvCollectOwnerState.Idle
    }

    /** One natural read per video graph entry, shared by Single and Fullscreen. */
    internal fun refreshForEntry(target: MvCollectIdentity, entryKey: Any) {
        val entry = entryKey to target
        if (refreshedEntry == entry) return
        refreshedEntry = entry
        refresh(target)
    }

    fun refresh(target: MvCollectIdentity) {
        val current = projectedState(target)
        // A second page using this Owner must not supersede an in-flight write.
        if (current is MvCollectOwnerState.Pending && current.desired != null) return
        val unresolvedDesired = (current as? MvCollectOwnerState.Ambiguous)?.desired
        val captured = currentContext() ?: return
        launchCaptured(target, captured, unresolvedDesired) { context, generation ->
            val relation = reader.readState(context, target)
            if (unresolvedDesired != null && relation != unresolvedDesired) {
                return@launchCaptured MvCollectOwnerState.Ambiguous(target, relation, unresolvedDesired)
            }
            when (relation) {
                MvCollectState.Collected,
                MvCollectState.NotCollected,
                -> {
                    rememberConfirmed(context, generation, target, relation)
                    MvCollectOwnerState.Relation(target, relation)
                }
                MvCollectState.Unknown ->
                    MvCollectOwnerState.Failed(target, MvCollectWriteFailure.UnknownPreRead)
            }
        }
    }

    internal fun lastConfirmedState(target: MvCollectIdentity): MvCollectState? {
        val current = currentContext() ?: return null
        val confirmed = lastConfirmed ?: return null
        return confirmed.takeIf {
            it.target == target &&
                it.accountIdentity == current.accountIdentity &&
                it.sessionGeneration == current.sessionGeneration &&
                it.namespace == current.sessionNamespace &&
                it.backendRevision == currentBackendAuthorityRevision()
        }?.relation
    }

    internal fun projectedState(target: MvCollectIdentity): MvCollectOwnerState {
        if (!boundAuthorityIsCurrent()) return MvCollectOwnerState.Idle
        return when (val current = state) {
            is MvCollectOwnerState.Pending -> current.takeIf { it.target == target }
            is MvCollectOwnerState.Relation -> current.takeIf { it.target == target }
            is MvCollectOwnerState.Failed -> current.takeIf { it.target == target }
            is MvCollectOwnerState.Ambiguous -> current.takeIf { it.target == target }
            MvCollectOwnerState.Idle -> current
        } ?: MvCollectOwnerState.Idle
    }

    fun collect(target: MvCollectIdentity) {
        if ((projectedState(target) as? MvCollectOwnerState.Pending)?.desired != null) return
        val captured = currentContext() ?: return
        if (!sameAuthority(captured, currentContext())) return
        val mutationAdmission = mutationAuthority.capture {
            sameAuthority(captured, currentContext())
        }
        val token = writer.beginIntent(captured, target, mutationAdmission)
        launchCaptured(target, captured, MvCollectState.Collected) { context, generation ->
            resolveWrite(
                context, generation, target, MvCollectState.Collected,
                writer.collect(context, target, token),
            )
        }
    }

    fun cancel(target: MvCollectIdentity) {
        if ((projectedState(target) as? MvCollectOwnerState.Pending)?.desired != null) return
        val captured = currentContext() ?: return
        if (!sameAuthority(captured, currentContext())) return
        val mutationAdmission = mutationAuthority.capture {
            sameAuthority(captured, currentContext())
        }
        val token = writer.beginIntent(captured, target, mutationAdmission)
        launchCaptured(target, captured, MvCollectState.NotCollected) { context, generation ->
            resolveWrite(
                context, generation, target, MvCollectState.NotCollected,
                writer.cancel(context, target, token),
            )
        }
    }

    private fun resolveWrite(
        context: AuthenticatedRequestContext,
        generation: Long,
        target: MvCollectIdentity,
        desired: MvCollectState,
        outcome: MvCollectWriteOutcome,
    ): MvCollectOwnerState {
        when (outcome) {
            MvCollectWriteOutcome.NoOpAlreadySatisfied -> {
                rememberConfirmed(context, generation, target, desired)
                return MvCollectOwnerState.Relation(target, desired)
            }
            is MvCollectWriteOutcome.Succeeded -> {
                rememberConfirmed(context, generation, target, outcome.state)
                return MvCollectOwnerState.Relation(target, outcome.state)
            }
            is MvCollectWriteOutcome.Failed -> {
                return MvCollectOwnerState.Failed(
                    target, outcome.failure,
                    outcome.observedState.takeUnless { it == MvCollectState.Unknown }
                        ?: lastConfirmedState(target) ?: MvCollectState.Unknown,
                )
            }
            is MvCollectWriteOutcome.Ambiguous ->
                return MvCollectOwnerState.Ambiguous(target, outcome.observedState, desired)
        }
    }

    private fun rememberConfirmed(
        context: AuthenticatedRequestContext,
        generation: Long,
        target: MvCollectIdentity,
        relation: MvCollectState,
    ) {
        if (relation == MvCollectState.Unknown || !mayPublish(generation, context)) return
        lastConfirmed = ConfirmedRelation(
            accountIdentity = context.accountIdentity,
            sessionGeneration = context.sessionGeneration,
            namespace = context.sessionNamespace,
            backendRevision = currentBackendAuthorityRevision(),
            operationGeneration = generation,
            target = target,
            relation = relation,
        )
    }

    private fun launch(
        target: MvCollectIdentity,
        operation: suspend (AuthenticatedRequestContext, Long) -> MvCollectOwnerState,
    ) {
        val captured = currentContext() ?: return
        launchCaptured(target, captured, operation = operation)
    }

    private fun launchCaptured(
        target: MvCollectIdentity,
        captured: AuthenticatedRequestContext,
        desired: MvCollectState? = null,
        operation: suspend (AuthenticatedRequestContext, Long) -> MvCollectOwnerState,
    ) {
        if (!sameAuthority(captured, currentContext())) return
        val generation = operationGeneration.incrementAndGet()
        bind(captured, currentBackendAuthorityRevision())
        state = MvCollectOwnerState.Pending(generation, target, desired)
        (requestScope ?: viewModelScope).launch {
            val result = try {
                if (!mayPublish(generation, captured)) return@launch
                operation(captured, generation)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                MvCollectOwnerState.Failed(target, MvCollectWriteFailure.UnknownPreRead)
            }
            if (mayPublish(generation, captured)) {
                state = result
                traceMvCollect(writer.profile.backendToken, "final", when (result) {
                    is MvCollectOwnerState.Relation -> "relation_${result.state.name}"
                    is MvCollectOwnerState.Failed -> "failed_${result.failure.name}"
                    is MvCollectOwnerState.Ambiguous -> "ambiguous"
                    else -> "pending_or_idle"
                })
            }
        }
    }

    companion object {
        /** Creates the existing profile-scoped Owner with real session authority and semantic ACKs. */
        fun productionDebugGatedFactory(
            currentContext: () -> AuthenticatedRequestContext?,
        ): ViewModelProvider.Factory =
            productionDebugGatedFactory(currentContext, { 0L })

        // Preserve the pre-existing two-argument/trailing-lambda factory contract.
        fun productionDebugGatedFactory(
            currentContext: () -> AuthenticatedRequestContext?,
            currentBackendAuthorityRevision: () -> Long,
        ): ViewModelProvider.Factory =
            productionDebugGatedFactory(
                currentContext, currentBackendAuthorityRevision,
                MvCollectBackendProfile.Standard1005_20489,
            )

        fun productionDebugGatedFactory(
            currentContext: () -> AuthenticatedRequestContext?,
            currentBackendAuthorityRevision: () -> Long,
            profile: MvCollectBackendProfile,
        ): ViewModelProvider.Factory = object : ViewModelProvider.Factory {
            @Suppress("UNCHECKED_CAST")
            override fun <T : ViewModel> create(modelClass: Class<T>): T {
                require(modelClass.isAssignableFrom(MvCollectOwner::class.java))
                // Build type is not a Provider admission signal. The profile gate remains
                // exact, while auth/session identity and semantic ACK checks stay enforced.
                val allowed = setOf(profile)
                val gate = MvCollectProviderGate(
                    readAccepted = setOf(profile),
                    collectAccepted = allowed,
                    cancelAccepted = allowed,
                )
                val currentCheck: (AuthenticatedRequestContext) -> Boolean = { captured ->
                    val current = currentContext()
                    current != null &&
                        captured.accountIdentity == current.accountIdentity &&
                        captured.sessionGeneration == current.sessionGeneration &&
                        captured.sessionNamespace == current.sessionNamespace
                }
                val reader = KugouMvCollectReadRepository(profile, gate, currentCheck)
                val writer = KugouMvCollectWriteRepository(profile, gate, reader, currentCheck)
                return MvCollectOwner(
                    reader = reader,
                    writer = writer,
                    currentContext = currentContext,
                    currentBackendAuthorityRevision = currentBackendAuthorityRevision,
                ) as T
            }
        }
    }

    private fun bind(
        context: AuthenticatedRequestContext?,
        backendAuthorityRevision: Long = currentBackendAuthorityRevision(),
    ) {
        boundIdentity = context?.accountIdentity
        boundGeneration = context?.sessionGeneration
        boundNamespace = context?.sessionNamespace
        boundBackendAuthorityRevision = backendAuthorityRevision
    }

    private fun boundAuthorityIsCurrent(): Boolean {
        val current = currentContext() ?: return false
        return current.accountIdentity == boundIdentity &&
            current.sessionGeneration == boundGeneration &&
            current.sessionNamespace == boundNamespace &&
            currentBackendAuthorityRevision() == boundBackendAuthorityRevision
    }

    private fun mayPublish(generation: Long, captured: AuthenticatedRequestContext): Boolean =
        operationGeneration.get() == generation &&
            currentBackendAuthorityRevision() == boundBackendAuthorityRevision &&
            sameAuthority(captured, currentContext())

    private fun sameAuthority(
        captured: AuthenticatedRequestContext,
        current: AuthenticatedRequestContext?,
    ): Boolean = current != null &&
        captured.accountIdentity == current.accountIdentity &&
        captured.sessionGeneration == current.sessionGeneration &&
        captured.sessionNamespace == current.sessionNamespace

    private data class ConfirmedRelation(
        val accountIdentity: AccountIdentity,
        val sessionGeneration: SessionGeneration,
        val namespace: KugouSessionNamespace,
        val backendRevision: Long,
        val operationGeneration: Long,
        val target: MvCollectIdentity,
        val relation: MvCollectState,
    )
}

private fun MvCollectWriteOutcome.toOwnerState(
    target: MvCollectIdentity,
    noOpState: MvCollectState,
): MvCollectOwnerState = when (this) {
    MvCollectWriteOutcome.NoOpAlreadySatisfied -> MvCollectOwnerState.Relation(target, noOpState)
    is MvCollectWriteOutcome.Succeeded -> MvCollectOwnerState.Relation(target, state)
    is MvCollectWriteOutcome.Failed -> MvCollectOwnerState.Failed(target, failure, observedState)
    is MvCollectWriteOutcome.Ambiguous -> MvCollectOwnerState.Ambiguous(target, observedState)
}
