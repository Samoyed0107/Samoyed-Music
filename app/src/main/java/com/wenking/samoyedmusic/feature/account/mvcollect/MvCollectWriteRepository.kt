package com.wenking.samoyedmusic.feature.account.mvcollect

import com.google.gson.JsonArray
import com.google.gson.JsonObject
import com.wenking.samoyedmusic.feature.account.auth.AccountIdentity
import com.wenking.samoyedmusic.feature.account.auth.AuthenticatedRequest
import com.wenking.samoyedmusic.feature.account.auth.AuthenticatedRequestContext
import com.wenking.samoyedmusic.feature.account.auth.AuthenticatedResponse
import com.wenking.samoyedmusic.feature.account.auth.KugouSessionNamespace
import com.wenking.samoyedmusic.feature.account.auth.MutationAdmission
import com.wenking.samoyedmusic.feature.account.auth.RuntimeSessionIncarnation
import com.wenking.samoyedmusic.feature.account.auth.SessionGeneration
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout

class KugouMvCollectWriteRepository(
    val profile: MvCollectBackendProfile,
    private val gate: MvCollectProviderGate,
    private val reader: MvCollectReadStateRepository,
    private val isContextCurrent: (AuthenticatedRequestContext) -> Boolean,
) {
    suspend fun collect(
        context: AuthenticatedRequestContext,
        target: MvCollectIdentity,
    ): MvCollectWriteOutcome {
        val operationToken = beginIntent(context, target)
        return try {
            mutate(
                context,
                target,
                collect = true,
                operationToken = operationToken,
                preliminaryPreRequired = false,
            )
        } finally {
            operationToken.release()
        }
    }

    internal suspend fun collect(
        context: AuthenticatedRequestContext,
        target: MvCollectIdentity,
        operationToken: MvCollectOperationToken,
    ): MvCollectWriteOutcome = try {
        mutate(
            context,
            target,
            collect = true,
            operationToken = operationToken,
            preliminaryPreRequired = true,
        )
    } finally {
        operationToken.release()
    }

    suspend fun cancel(
        context: AuthenticatedRequestContext,
        target: MvCollectIdentity,
    ): MvCollectWriteOutcome {
        val operationToken = beginIntent(context, target)
        return try {
            mutate(
                context,
                target,
                collect = false,
                operationToken = operationToken,
                preliminaryPreRequired = false,
            )
        } finally {
            operationToken.release()
        }
    }

    internal suspend fun cancel(
        context: AuthenticatedRequestContext,
        target: MvCollectIdentity,
        operationToken: MvCollectOperationToken,
    ): MvCollectWriteOutcome = try {
        mutate(
            context,
            target,
            collect = false,
            operationToken = operationToken,
            preliminaryPreRequired = true,
        )
    } finally {
        operationToken.release()
    }

    private suspend fun mutate(
        context: AuthenticatedRequestContext,
        target: MvCollectIdentity,
        collect: Boolean,
        operationToken: MvCollectOperationToken,
        preliminaryPreRequired: Boolean,
    ): MvCollectWriteOutcome {
        val accepted = if (collect) gate.collectAccepted else gate.cancelAccepted
        if (profile !in accepted) {
            return MvCollectWriteOutcome.Failed(MvCollectWriteFailure.ProviderGateClosed)
        }
        val backend = profile.backend()
        if (!hasAuthority(context, backend) || !isContextCurrent(context)) {
            return MvCollectWriteOutcome.Failed(MvCollectWriteFailure.StaleAuthority)
        }
        if (preliminaryPreRequired) {
            val preliminaryPre = reader.readState(context, target)
            if (!isContextCurrent(context)) {
                return MvCollectWriteOutcome.Failed(MvCollectWriteFailure.StaleAuthority)
            }
            if (preliminaryPre == MvCollectState.Unknown) {
                return MvCollectWriteOutcome.Failed(MvCollectWriteFailure.UnknownPreRead)
            }
        }
        return operationToken.resolve {
            if (!isContextCurrent(context)) {
                MvCollectWriteOutcome.Failed(MvCollectWriteFailure.StaleAuthority)
            } else {
                val unresolvedDesired = operationToken.pendingRemoteDesired()
                if (unresolvedDesired != null) {
                    val observed = reader.readState(context, target)
                    if (!isContextCurrent(context)) {
                        return@resolve MvCollectWriteOutcome.Ambiguous()
                    }
                    if (observed != unresolvedDesired) {
                        return@resolve MvCollectWriteOutcome.Ambiguous(observed)
                    }
                    operationToken.clearPendingIfObserved(observed)
                }

                val admissionPre = reader.readState(context, target)
                if (!isContextCurrent(context)) {
                    MvCollectWriteOutcome.Failed(MvCollectWriteFailure.StaleAuthority)
                } else if (!operationToken.isCurrentIntent()) {
                    MvCollectWriteOutcome.Ambiguous()
                } else if (admissionPre == MvCollectState.Unknown) {
                    MvCollectWriteOutcome.Failed(MvCollectWriteFailure.UnknownPreRead)
                } else {
                    val desired = if (collect) MvCollectState.Collected else MvCollectState.NotCollected
                    if (admissionPre == desired) {
                        if (operationToken.isCurrentIntent()) {
                            MvCollectWriteOutcome.NoOpAlreadySatisfied
                        } else {
                            MvCollectWriteOutcome.Ambiguous()
                        }
                    } else if (!operationToken.tryClaimMutationAdmission {
                            hasAuthority(context, backend) && isContextCurrent(context)
                        }
                    ) {
                        MvCollectWriteOutcome.Ambiguous()
                    } else {
                        operationToken.runAdmitted {
                            resolveMutation(context, target, collect, admissionPre, operationToken)
                        } ?: MvCollectWriteOutcome.Ambiguous()
                    }
                }
            }
        } ?: MvCollectWriteOutcome.Ambiguous()
    }

    private suspend fun resolveMutation(
        context: AuthenticatedRequestContext,
        target: MvCollectIdentity,
        collect: Boolean,
        pre: MvCollectState,
        operationToken: MvCollectOperationToken,
    ): MvCollectWriteOutcome {
        val desired = if (collect) MvCollectState.Collected else MvCollectState.NotCollected
        if (pre == desired) return MvCollectWriteOutcome.NoOpAlreadySatisfied

        if (!isContextCurrent(context)) {
            return MvCollectWriteOutcome.Failed(MvCollectWriteFailure.StaleAuthority)
        }
        if (!operationToken.markNetworkSendStarted(desired)) return MvCollectWriteOutcome.Ambiguous()
        val purpose = if (collect) MV_COLLECT_MUTATE_PURPOSE else MV_CANCEL_MUTATE_PURPOSE
        val endpoint = if (collect) MV_COLLECT_ENDPOINT else MV_CANCEL_ENDPOINT
        val response = try {
            context.executor.execute(
                AuthenticatedRequest(
                    backend = profile.backend(),
                    purpose = purpose,
                    endpoint = endpoint,
                    method = "POST",
                    body = JsonObject().apply {
                        addProperty("ctype", 2)
                        add("data", JsonArray().apply {
                            add(JsonObject().apply { addProperty("obj_id", target.providerMvId) })
                        })
                    }.toString(),
                ),
            )
        } catch (_: CancellationException) {
            null
        } catch (_: Exception) {
            null
        }
        val ack = response.toAck()

        // Never issue a readback with stale authority after one mutation may have reached Provider.
        if (!isContextCurrent(context)) return MvCollectWriteOutcome.Ambiguous()
        val post = reader.readState(context, target)
        if (!isContextCurrent(context)) return MvCollectWriteOutcome.Ambiguous()
        if (post == desired) {
            operationToken.markRemoteResolved(desired)
            return MvCollectWriteOutcome.Succeeded(desired)
        }
        if (post == MvCollectState.Unknown) return MvCollectWriteOutcome.Ambiguous()
        return when (ack) {
            MvCollectAck.Rejected -> {
                operationToken.markRemoteResolved(desired)
                MvCollectWriteOutcome.Failed(
                    MvCollectWriteFailure.ExplicitProviderReject,
                    observedState = post,
                )
            }
            MvCollectAck.Accepted,
            MvCollectAck.Unknown,
            -> MvCollectWriteOutcome.Ambiguous(post)
        }
    }

    internal fun beginIntent(
        context: AuthenticatedRequestContext,
        target: MvCollectIdentity,
        mutationAdmission: MutationAdmission = MutationAdmission.Always,
    ): MvCollectOperationToken =
        MvCollectCoordinatorRegistry.beginIntent(
            key = MvCollectCoordinationKey.from(context, profile, target, reader),
            resolutionScope = this,
            mutationAdmission = mutationAdmission,
        )
}

private data class MvCollectCoordinationKey(
    val accountIdentity: AccountIdentity,
    val sessionGeneration: SessionGeneration,
    val sessionNamespace: KugouSessionNamespace,
    val profile: MvCollectBackendProfile,
    val target: MvCollectIdentity,
    val legacyAuthorityScope: MvCollectLegacyAuthorityScope?,
) {
    companion object {
        fun from(
            context: AuthenticatedRequestContext,
            profile: MvCollectBackendProfile,
            target: MvCollectIdentity,
            reader: MvCollectReadStateRepository,
        ) = MvCollectCoordinationKey(
            accountIdentity = context.accountIdentity,
            sessionGeneration = context.sessionGeneration,
            sessionNamespace = context.sessionNamespace,
            profile = profile,
            target = target,
            legacyAuthorityScope = if (
                context.sessionGeneration.runtimeIncarnation == RuntimeSessionIncarnation.LEGACY
            ) {
                MvCollectLegacyAuthorityScope(reader)
            } else {
                null
            },
        )
    }
}

private class MvCollectLegacyAuthorityScope(
    private val reader: MvCollectReadStateRepository,
) {
    override fun equals(other: Any?): Boolean =
        other is MvCollectLegacyAuthorityScope && other.reader === reader

    override fun hashCode(): Int = System.identityHashCode(reader)
}

private object MvCollectCoordinatorRegistry {
    private val lock = Any()
    private val coordinators = mutableMapOf<MvCollectCoordinationKey, MvCollectOperationCoordinator>()

    fun beginIntent(
        key: MvCollectCoordinationKey,
        resolutionScope: Any,
        mutationAdmission: MutationAdmission,
    ): MvCollectOperationToken =
        synchronized(lock) {
            val coordinator = coordinators.getOrPut(key) {
                MvCollectOperationCoordinator { idleCoordinator ->
                    removeIfIdle(key, idleCoordinator)
                }
            }
            coordinator.beginIntent(resolutionScope, mutationAdmission)
        }

    private fun removeIfIdle(
        key: MvCollectCoordinationKey,
        coordinator: MvCollectOperationCoordinator,
    ) {
        synchronized(lock) {
            if (coordinators[key] === coordinator && coordinator.canEvict()) {
                coordinators.remove(key)
            }
        }
    }
}

internal class MvCollectOperationCoordinator(
    private val onIdle: (MvCollectOperationCoordinator) -> Unit = {},
) {
    private val admissionLock = Any()
    private var latestIntent = 0L
    private var admittedVersion: Long? = null
    private var pendingRemote: MvCollectPendingRemoteMutation? = null
    private var activeTokens = 0
    private var activeResolutionScope: Any? = null
    private val resolutionMutex = Mutex()

    fun beginIntent(
        resolutionScope: Any = this,
        mutationAdmission: MutationAdmission = MutationAdmission.Always,
    ): MvCollectOperationToken {
        val version = synchronized(admissionLock) {
            latestIntent += 1L
            activeTokens += 1
            latestIntent
        }
        return MvCollectOperationToken(this, version, resolutionScope, mutationAdmission)
    }

    fun releaseToken() {
        val notifyIdle = synchronized(admissionLock) {
            if (activeTokens > 0) activeTokens -= 1
            isIdleLocked()
        }
        if (notifyIdle) onIdle(this)
    }

    fun canEvict(): Boolean = synchronized(admissionLock) { isIdleLocked() }

    private fun isIdleLocked(): Boolean =
        activeTokens == 0 && admittedVersion == null && pendingRemote == null

    fun invalidate() {
        synchronized(admissionLock) {
            latestIntent += 1L
        }
    }

    fun isCurrentIntent(version: Long): Boolean =
        synchronized(admissionLock) {
            latestIntent == version
        }

    /**
     * Atomic mutation-admission boundary shared with beginIntent()/invalidate().
     *
     * A newer intent that linearizes before this claim disqualifies the old command
     * before any mutation wire. Once this claim succeeds, the operation is treated
     * as admitted/in-flight: it may send at most once and keeps the per-target
     * resolution mutex through authoritative POST-read reconciliation.
     */
    fun tryClaimMutationAdmission(
        version: Long,
        authorityCurrent: () -> Boolean,
    ): Boolean = synchronized(admissionLock) {
        if (latestIntent != version || admittedVersion != null || pendingRemote != null || !authorityCurrent()) {
            false
        } else {
            admittedVersion = version
            true
        }
    }

    fun pendingRemoteDesired(): MvCollectState? =
        synchronized(admissionLock) { pendingRemote?.desired }

    fun clearPendingIfObserved(observed: MvCollectState): Boolean =
        synchronized(admissionLock) {
            val pending = pendingRemote ?: return@synchronized false
            if (pending.desired != observed) return@synchronized false
            pendingRemote = null
            true
        }

    fun markNetworkSendStarted(
        version: Long,
        desired: MvCollectState,
    ): Boolean = synchronized(admissionLock) {
        if (admittedVersion != version) {
            false
        } else {
            pendingRemote = MvCollectPendingRemoteMutation(version, desired)
            true
        }
    }

    fun markRemoteResolved(
        version: Long,
        desired: MvCollectState,
    ) {
        synchronized(admissionLock) {
            val pending = pendingRemote
            if (pending?.version == version && pending.desired == desired) {
                pendingRemote = null
            }
        }
    }

    suspend fun <T> runAdmitted(
        version: Long,
        block: suspend () -> T,
    ): T? = withContext(NonCancellable) {
        val admitted = synchronized(admissionLock) { admittedVersion == version }
        if (!admitted) return@withContext null
        try {
            withTimeout(MV_MUTATION_RECONCILIATION_TIMEOUT_MS) { block() }
        } catch (_: TimeoutCancellationException) {
            null
        }
    }

    suspend fun <T> resolve(
        version: Long,
        resolutionScope: Any,
        block: suspend () -> T,
    ): T? {
        if (!resolutionMutex.tryLock()) {
            val sameResolutionScope = synchronized(admissionLock) {
                activeResolutionScope === resolutionScope
            }
            if (!sameResolutionScope) return null
            resolutionMutex.lock()
        }
        synchronized(admissionLock) {
            activeResolutionScope = resolutionScope
        }
        return try {
            if (!isCurrentIntent(version)) null else block()
        } finally {
            synchronized(admissionLock) {
                if (admittedVersion == version) admittedVersion = null
                activeResolutionScope = null
            }
            resolutionMutex.unlock()
        }
    }
}

internal class MvCollectOperationToken internal constructor(
    private val coordinator: MvCollectOperationCoordinator,
    private val version: Long,
    private val resolutionScope: Any = coordinator,
    private val mutationAdmission: MutationAdmission = MutationAdmission.Always,
) {
    private val released = AtomicBoolean(false)

    suspend fun <T> resolve(block: suspend () -> T): T? =
        coordinator.resolve(version, resolutionScope, block)

    fun isCurrentIntent(): Boolean = coordinator.isCurrentIntent(version)

    fun tryClaimMutationAdmission(authorityCurrent: () -> Boolean): Boolean =
        mutationAdmission.tryClaim {
            coordinator.tryClaimMutationAdmission(version, authorityCurrent)
        }

    fun pendingRemoteDesired(): MvCollectState? = coordinator.pendingRemoteDesired()

    fun clearPendingIfObserved(observed: MvCollectState): Boolean =
        coordinator.clearPendingIfObserved(observed)

    fun markNetworkSendStarted(desired: MvCollectState): Boolean =
        coordinator.markNetworkSendStarted(version, desired)

    fun markRemoteResolved(desired: MvCollectState) =
        coordinator.markRemoteResolved(version, desired)

    suspend fun <T> runAdmitted(block: suspend () -> T): T? =
        coordinator.runAdmitted(version, block)

    internal fun release() {
        if (released.compareAndSet(false, true)) {
            coordinator.releaseToken()
        }
    }
}

private data class MvCollectPendingRemoteMutation(
    val version: Long,
    val desired: MvCollectState,
)

private const val MV_MUTATION_RECONCILIATION_TIMEOUT_MS = 30_000L

private fun AuthenticatedResponse?.toAck(): MvCollectAck {
    if (this == null || transportFailure != null || statusCode !in 200..299) return MvCollectAck.Unknown
    return parseMvCollectAck(body)
}
