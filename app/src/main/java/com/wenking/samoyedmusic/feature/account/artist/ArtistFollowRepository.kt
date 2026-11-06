package com.wenking.samoyedmusic.feature.account.artist

import com.google.gson.JsonObject
import com.wenking.samoyedmusic.core.remote.KugouBackend
import com.wenking.samoyedmusic.feature.account.auth.AccountIdentity
import com.wenking.samoyedmusic.feature.account.auth.AccountProvider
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

interface ArtistFollowReadRepository {
    suspend fun readExact(
        context: AuthenticatedRequestContext,
        target: ArtistFollowTarget,
    ): ArtistFollowRelationState

    suspend fun readAll(
        context: AuthenticatedRequestContext,
        pageSize: Int = 30,
    ): ArtistFollowSnapshotResult
}

class KugouArtistFollowReadRepository(
    private val isContextCurrent: (AuthenticatedRequestContext) -> Boolean,
    private val backend: KugouBackend,
) : ArtistFollowReadRepository {
    constructor(isContextCurrent: (AuthenticatedRequestContext) -> Boolean) :
        this(isContextCurrent, KugouBackend.STANDARD)
    override suspend fun readExact(
        context: AuthenticatedRequestContext,
        target: ArtistFollowTarget,
    ): ArtistFollowRelationState {
        if (!hasArtistAuthority(context, backend) || !isContextCurrent(context)) return ArtistFollowRelationState.Unknown
        val response = executeOrNull(
            context,
            AuthenticatedRequest(
                backend = backend,
                purpose = ARTIST_FOLLOW_EXACT_READ_PURPOSE,
                endpoint = ARTIST_FOLLOW_INFO_ENDPOINT,
                method = "POST",
                body = JsonObject().apply { addProperty("singerid", target.providerSingerId) }.toString(),
            ),
        ) ?: return ArtistFollowRelationState.Unknown
        if (!isContextCurrent(context) || !response.isSuccessfulTransport()) return ArtistFollowRelationState.Unknown
        return ArtistFollowResponseParser.exact(response.body)
    }

    override suspend fun readAll(
        context: AuthenticatedRequestContext,
        pageSize: Int,
    ): ArtistFollowSnapshotResult {
        if (pageSize !in 1..100 || !hasArtistAuthority(context, backend) || !isContextCurrent(context)) {
            return ArtistFollowSnapshotResult.Incomplete
        }
        var page = 1
        var expectedTotal: Int? = null
        var expectedVersion: Long? = null
        var rawCount = 0
        val artists = linkedSetOf<ArtistFollowTarget>()
        val relationKeys = linkedSetOf<String>()
        val displayNamesBySingerId = linkedMapOf<Long, String>()
        while (true) {
            if (!isContextCurrent(context)) return ArtistFollowSnapshotResult.Incomplete
            val response = executeOrNull(
                context,
                AuthenticatedRequest(
                    backend = backend,
                    purpose = ARTIST_FOLLOW_LIST_READ_PURPOSE,
                    endpoint = ARTIST_FOLLOW_LIST_ENDPOINT,
                    method = "POST",
                    body = JsonObject().apply {
                        addProperty("page", page)
                        addProperty("page_size", pageSize)
                    }.toString(),
                ),
            ) ?: return ArtistFollowSnapshotResult.Incomplete
            if (!isContextCurrent(context) || !response.isSuccessfulTransport()) return ArtistFollowSnapshotResult.Incomplete
            val parsed = ArtistFollowResponseParser.listPage(response.body)
                ?: return ArtistFollowSnapshotResult.Incomplete
            if (expectedTotal == null) {
                expectedTotal = parsed.total
                expectedVersion = parsed.listVersion
            } else if (expectedTotal != parsed.total || expectedVersion != parsed.listVersion) {
                return ArtistFollowSnapshotResult.Incomplete
            }
            if (parsed.relationKeys.any { !relationKeys.add(it) }) return ArtistFollowSnapshotResult.Incomplete
            artists += parsed.artists
            displayNamesBySingerId.putAll(parsed.displayNamesBySingerId)
            rawCount += parsed.rawCount
            val total = requireNotNull(expectedTotal)
            if (rawCount > total) return ArtistFollowSnapshotResult.Incomplete
            if (rawCount == total) {
                if (!isContextCurrent(context)) return ArtistFollowSnapshotResult.Incomplete
                return ArtistFollowSnapshotResult.Complete(
                    ArtistFollowSnapshot(
                        total = total,
                        listVersion = requireNotNull(expectedVersion),
                        rawCount = rawCount,
                        followedArtists = artists.toSet(),
                        displayNamesBySingerId = displayNamesBySingerId.toMap(),
                    ),
                )
            }
            if (parsed.rawCount == 0) return ArtistFollowSnapshotResult.Incomplete
            page += 1
        }
    }

    private suspend fun executeOrNull(
        context: AuthenticatedRequestContext,
        request: AuthenticatedRequest,
    ): AuthenticatedResponse? = try {
        context.executor.execute(request)
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (_: Exception) {
        null
    }
}

class KugouArtistFollowRepository(
    private val readRepository: ArtistFollowReadRepository,
    private val isContextCurrent: (AuthenticatedRequestContext) -> Boolean,
    private val backend: KugouBackend,
) {
    constructor(readRepository: ArtistFollowReadRepository, isContextCurrent: (AuthenticatedRequestContext) -> Boolean) :
        this(readRepository, isContextCurrent, KugouBackend.STANDARD)
    suspend fun follow(
        context: AuthenticatedRequestContext,
        target: ArtistFollowTarget,
    ): ArtistFollowWriteOutcome {
        val operationToken = beginIntent(context, target)
        return try {
            mutate(
                context,
                target,
                follow = true,
                operationToken = operationToken,
                preliminaryPreRequired = false,
            )
        } finally {
            operationToken.release()
        }
    }

    internal suspend fun follow(
        context: AuthenticatedRequestContext,
        target: ArtistFollowTarget,
        operationToken: ArtistFollowOperationToken,
    ): ArtistFollowWriteOutcome = try {
        mutate(
            context,
            target,
            follow = true,
            operationToken = operationToken,
            preliminaryPreRequired = true,
        )
    } finally {
        operationToken.release()
    }

    suspend fun unfollow(
        context: AuthenticatedRequestContext,
        target: ArtistFollowTarget,
    ): ArtistFollowWriteOutcome {
        val operationToken = beginIntent(context, target)
        return try {
            mutate(
                context,
                target,
                follow = false,
                operationToken = operationToken,
                preliminaryPreRequired = false,
            )
        } finally {
            operationToken.release()
        }
    }

    internal suspend fun unfollow(
        context: AuthenticatedRequestContext,
        target: ArtistFollowTarget,
        operationToken: ArtistFollowOperationToken,
    ): ArtistFollowWriteOutcome = try {
        mutate(
            context,
            target,
            follow = false,
            operationToken = operationToken,
            preliminaryPreRequired = true,
        )
    } finally {
        operationToken.release()
    }

    private suspend fun mutate(
        context: AuthenticatedRequestContext,
        target: ArtistFollowTarget,
        follow: Boolean,
        operationToken: ArtistFollowOperationToken,
        preliminaryPreRequired: Boolean,
    ): ArtistFollowWriteOutcome {
        if (!hasArtistAuthority(context, backend) || !isContextCurrent(context)) {
            return ArtistFollowWriteOutcome.Failed(ArtistFollowFailure.StaleAuthority)
        }
        if (preliminaryPreRequired) {
            val preliminaryPre = readRepository.readExact(context, target)
            if (!isContextCurrent(context)) {
                return ArtistFollowWriteOutcome.Failed(ArtistFollowFailure.StaleAuthority)
            }
            if (preliminaryPre == ArtistFollowRelationState.Unknown) {
                return ArtistFollowWriteOutcome.Failed(ArtistFollowFailure.UnknownPreRead)
            }
        }
        return operationToken.resolve {
            if (!isContextCurrent(context)) {
                ArtistFollowWriteOutcome.Failed(ArtistFollowFailure.StaleAuthority)
            } else {
                val unresolvedDesired = operationToken.pendingRemoteDesired()
                if (unresolvedDesired != null) {
                    val observed = readRepository.readExact(context, target)
                    if (!isContextCurrent(context)) {
                        return@resolve ArtistFollowWriteOutcome.Ambiguous()
                    }
                    if (observed != unresolvedDesired) {
                        return@resolve ArtistFollowWriteOutcome.Ambiguous(observed)
                    }
                    operationToken.clearPendingIfObserved(observed)
                }

                val admissionPre = readRepository.readExact(context, target)
                if (!isContextCurrent(context)) {
                    ArtistFollowWriteOutcome.Failed(ArtistFollowFailure.StaleAuthority)
                } else if (!operationToken.isCurrentIntent()) {
                    ArtistFollowWriteOutcome.Ambiguous()
                } else if (admissionPre == ArtistFollowRelationState.Unknown) {
                    ArtistFollowWriteOutcome.Failed(ArtistFollowFailure.UnknownPreRead)
                } else {
                    val desired = if (follow) {
                        ArtistFollowRelationState.Followed
                    } else {
                        ArtistFollowRelationState.NotFollowed
                    }
                    if (admissionPre == desired) {
                        if (operationToken.isCurrentIntent()) {
                            ArtistFollowWriteOutcome.NoOpAlreadySatisfied
                        } else {
                            ArtistFollowWriteOutcome.Ambiguous()
                        }
                    } else if (!operationToken.tryClaimMutationAdmission {
                            hasArtistAuthority(context, backend) && isContextCurrent(context)
                        }
                    ) {
                        ArtistFollowWriteOutcome.Ambiguous()
                    } else {
                        operationToken.runAdmitted {
                            resolveMutation(context, target, follow, admissionPre, operationToken)
                        } ?: ArtistFollowWriteOutcome.Ambiguous()
                    }
                }
            }
        } ?: ArtistFollowWriteOutcome.Ambiguous()
    }

    private suspend fun resolveMutation(
        context: AuthenticatedRequestContext,
        target: ArtistFollowTarget,
        follow: Boolean,
        pre: ArtistFollowRelationState,
        operationToken: ArtistFollowOperationToken,
    ): ArtistFollowWriteOutcome {
        val desired = if (follow) ArtistFollowRelationState.Followed else ArtistFollowRelationState.NotFollowed
        if (pre == desired) return ArtistFollowWriteOutcome.NoOpAlreadySatisfied

        val purpose = if (follow) ARTIST_FOLLOW_SINGER_PURPOSE else ARTIST_UNFOLLOW_SINGER_PURPOSE
        val endpoint = if (follow) ARTIST_FOLLOW_SINGER_ENDPOINT else ARTIST_UNFOLLOW_SINGER_ENDPOINT
        if (!isContextCurrent(context)) return ArtistFollowWriteOutcome.Failed(ArtistFollowFailure.StaleAuthority)
        if (!operationToken.markNetworkSendStarted(desired)) return ArtistFollowWriteOutcome.Ambiguous()
        val response = try {
            context.executor.execute(
                AuthenticatedRequest(
                    backend = backend,
                    purpose = purpose,
                    endpoint = endpoint,
                    method = "POST",
                    body = JsonObject().apply { addProperty("singerid", target.providerSingerId) }.toString(),
                ),
            )
        } catch (_: CancellationException) {
            null
        } catch (_: Exception) {
            null
        }
        val ack = response?.toArtistAck() ?: ArtistFollowAck.Unknown

        // A changed account/session/backend can never trigger another request or publish old truth.
        if (!isContextCurrent(context)) return ArtistFollowWriteOutcome.Ambiguous()
        val post = readRepository.readExact(context, target)
        if (!isContextCurrent(context)) return ArtistFollowWriteOutcome.Ambiguous()
        if (post == desired) {
            operationToken.markRemoteResolved(desired)
            return ArtistFollowWriteOutcome.Succeeded(desired)
        }
        if (post == ArtistFollowRelationState.Unknown) return ArtistFollowWriteOutcome.Ambiguous()
        return when (ack) {
            ArtistFollowAck.Rejected -> {
                operationToken.markRemoteResolved(desired)
                ArtistFollowWriteOutcome.Failed(ArtistFollowFailure.ExplicitProviderReject)
            }
            ArtistFollowAck.Accepted,
            ArtistFollowAck.Unknown,
            -> ArtistFollowWriteOutcome.Ambiguous(post)
        }
    }

    internal fun beginIntent(
        context: AuthenticatedRequestContext,
        target: ArtistFollowTarget,
        mutationAdmission: MutationAdmission = MutationAdmission.Always,
    ): ArtistFollowOperationToken =
        ArtistFollowCoordinatorRegistry.beginIntent(
            key = ArtistFollowCoordinationKey.from(context, target, readRepository),
            resolutionScope = this,
            mutationAdmission = mutationAdmission,
        )
}

private data class ArtistFollowCoordinationKey(
    val accountIdentity: AccountIdentity,
    val sessionGeneration: SessionGeneration,
    val sessionNamespace: KugouSessionNamespace,
    val target: ArtistFollowTarget,
    val legacyAuthorityScope: ArtistFollowLegacyAuthorityScope?,
) {
    companion object {
        fun from(
            context: AuthenticatedRequestContext,
            target: ArtistFollowTarget,
            readRepository: ArtistFollowReadRepository,
        ) = ArtistFollowCoordinationKey(
            accountIdentity = context.accountIdentity,
            sessionGeneration = context.sessionGeneration,
            sessionNamespace = context.sessionNamespace,
            target = target,
            legacyAuthorityScope = if (
                context.sessionGeneration.runtimeIncarnation == RuntimeSessionIncarnation.LEGACY
            ) {
                ArtistFollowLegacyAuthorityScope(readRepository)
            } else {
                null
            },
        )
    }
}

private class ArtistFollowLegacyAuthorityScope(
    private val readRepository: ArtistFollowReadRepository,
) {
    override fun equals(other: Any?): Boolean =
        other is ArtistFollowLegacyAuthorityScope && other.readRepository === readRepository

    override fun hashCode(): Int = System.identityHashCode(readRepository)
}

private object ArtistFollowCoordinatorRegistry {
    private val lock = Any()
    private val coordinators = mutableMapOf<ArtistFollowCoordinationKey, ArtistFollowOperationCoordinator>()

    fun beginIntent(
        key: ArtistFollowCoordinationKey,
        resolutionScope: Any,
        mutationAdmission: MutationAdmission,
    ): ArtistFollowOperationToken =
        synchronized(lock) {
            val coordinator = coordinators.getOrPut(key) {
                ArtistFollowOperationCoordinator { idleCoordinator ->
                    removeIfIdle(key, idleCoordinator)
                }
            }
            coordinator.beginIntent(resolutionScope, mutationAdmission)
        }

    private fun removeIfIdle(
        key: ArtistFollowCoordinationKey,
        coordinator: ArtistFollowOperationCoordinator,
    ) {
        synchronized(lock) {
            if (coordinators[key] === coordinator && coordinator.canEvict()) {
                coordinators.remove(key)
            }
        }
    }
}

internal class ArtistFollowOperationCoordinator(
    private val onIdle: (ArtistFollowOperationCoordinator) -> Unit = {},
) {
    private val admissionLock = Any()
    private var latestIntent = 0L
    private var admittedVersion: Long? = null
    private var pendingRemote: ArtistFollowPendingRemoteMutation? = null
    private var activeTokens = 0
    private var activeResolutionScope: Any? = null
    private val resolutionMutex = Mutex()

    fun beginIntent(
        resolutionScope: Any = this,
        mutationAdmission: MutationAdmission = MutationAdmission.Always,
    ): ArtistFollowOperationToken {
        val version = synchronized(admissionLock) {
            latestIntent += 1L
            activeTokens += 1
            latestIntent
        }
        return ArtistFollowOperationToken(this, version, resolutionScope, mutationAdmission)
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
     * Linearization point for an irreversible Provider mutation.
     *
     * beginIntent()/invalidate() use the same short monitor. Therefore either a newer
     * intent wins before this claim (old command emits zero mutation wires), or this
     * claim wins first and the old command is considered admitted/in-flight and must
     * complete its one-shot send + authoritative reconciliation.
     *
     * No suspending work is allowed inside this admission critical section.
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

    fun pendingRemoteDesired(): ArtistFollowRelationState? =
        synchronized(admissionLock) { pendingRemote?.desired }

    fun clearPendingIfObserved(observed: ArtistFollowRelationState): Boolean =
        synchronized(admissionLock) {
            val pending = pendingRemote ?: return@synchronized false
            if (pending.desired != observed) return@synchronized false
            pendingRemote = null
            true
        }

    fun markNetworkSendStarted(
        version: Long,
        desired: ArtistFollowRelationState,
    ): Boolean = synchronized(admissionLock) {
        if (admittedVersion != version) {
            false
        } else {
            pendingRemote = ArtistFollowPendingRemoteMutation(version, desired)
            true
        }
    }

    fun markRemoteResolved(
        version: Long,
        desired: ArtistFollowRelationState,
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
            withTimeout(RELATION_MUTATION_RECONCILIATION_TIMEOUT_MS) { block() }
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

internal class ArtistFollowOperationToken internal constructor(
    private val coordinator: ArtistFollowOperationCoordinator,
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

    fun pendingRemoteDesired(): ArtistFollowRelationState? = coordinator.pendingRemoteDesired()

    fun clearPendingIfObserved(observed: ArtistFollowRelationState): Boolean =
        coordinator.clearPendingIfObserved(observed)

    fun markNetworkSendStarted(desired: ArtistFollowRelationState): Boolean =
        coordinator.markNetworkSendStarted(version, desired)

    fun markRemoteResolved(desired: ArtistFollowRelationState) =
        coordinator.markRemoteResolved(version, desired)

    suspend fun <T> runAdmitted(block: suspend () -> T): T? =
        coordinator.runAdmitted(version, block)

    internal fun release() {
        if (released.compareAndSet(false, true)) {
            coordinator.releaseToken()
        }
    }
}

private data class ArtistFollowPendingRemoteMutation(
    val version: Long,
    val desired: ArtistFollowRelationState,
)

private const val RELATION_MUTATION_RECONCILIATION_TIMEOUT_MS = 30_000L

private fun AuthenticatedResponse.toArtistAck(): ArtistFollowAck {
    if (!isSuccessfulTransport()) return ArtistFollowAck.Unknown
    return ArtistFollowResponseParser.ack(body)
}

private fun AuthenticatedResponse.isSuccessfulTransport(): Boolean =
    transportFailure == null && statusCode in 200..299

private fun hasArtistAuthority(context: AuthenticatedRequestContext, backend: KugouBackend): Boolean {
    val expectedNamespace = when (backend) {
        KugouBackend.STANDARD -> KugouSessionNamespace.STANDARD
        KugouBackend.LITE -> KugouSessionNamespace.LITE
    }
    return context.provider == AccountProvider.KUGOU &&
        context.accountIdentity.provider == AccountProvider.KUGOU &&
        context.sessionNamespace == expectedNamespace &&
        context.sessionGeneration.namespace == expectedNamespace
}
