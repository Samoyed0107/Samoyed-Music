package com.wenking.samoyedmusic.feature.account.auth

import com.wenking.samoyedmusic.core.remote.KugouBackend

/** Opaque transport cancellation authority. It intentionally exposes no request metadata. */
internal fun interface AuthenticatedDispatchCancellation {
    fun cancel()
}

/** Contains no request or account data. The controller owns this authority and its lock. */
internal class AuthenticatedDispatchCoordinator(
    private val transitionLock: Any,
    private val generations: SessionGenerationAuthority,
) {
    private var nextIdentity = 0L
    private val active = mutableMapOf<Long, Lease>()
    private val detached = mutableListOf<Lease>()

    fun binding(
        generation: SessionGeneration,
        backend: KugouBackend,
    ): AuthenticatedDispatchAdmission {
        val namespace = KugouSessionNamespace.fromBackend(backend)
        require(namespace == generations.namespace) {
            "Authenticated dispatch backend must match the coordinator session namespace."
        }
        return AuthenticatedDispatchAdmission(this, generation, backend, namespace)
    }

    /** Called only while the controller holds transitionLock, after advancing generation. */
    fun detachSupersededLocked() {
        check(Thread.holdsLock(transitionLock))
        val current = generations.current()
        val obsolete = active.values.filter { it.generation != current }
        obsolete.forEach { active.remove(it.identity) }
        detached.addAll(obsolete)
    }

    /** Called after leaving transitionLock. */
    fun cancelDetached() {
        // A reentrant controller callback may leave an inner synchronized region first.
        // The outermost transition performs cancellation after releasing the monitor.
        if (Thread.holdsLock(transitionLock)) return
        val leases = synchronized(transitionLock) {
            val copy = detached.toList()
            detached.clear()
            copy
        }
        leases.forEach(Lease::cancel)
    }

    fun admit(
        generation: SessionGeneration,
        backend: KugouBackend,
        sessionNamespace: KugouSessionNamespace,
        cancellation: AuthenticatedDispatchCancellation,
        claim: (Lease) -> Boolean,
        start: (Lease) -> Unit,
    ): Lease? = synchronized(transitionLock) {
        if (KugouSessionNamespace.fromBackend(backend) != sessionNamespace) return@synchronized null
        if (sessionNamespace != generations.namespace || generation.namespace != sessionNamespace) {
            return@synchronized null
        }
        if (!generations.isCurrent(generation)) return@synchronized null
        val lease = Lease(++nextIdentity, generation, backend, sessionNamespace, cancellation)
        if (!claim(lease)) return@synchronized null
        active[lease.identity] = lease
        try {
            start(lease) // Transport enqueue remains the dispatch linearization point.
        } catch (error: Throwable) {
            active.remove(lease.identity)
            throw error
        }
        lease
    }

    fun isCurrent(generation: SessionGeneration, backend: KugouBackend, namespace: KugouSessionNamespace): Boolean =
        synchronized(transitionLock) {
            KugouSessionNamespace.fromBackend(backend) == namespace && namespace == generations.namespace &&
                generation.namespace == namespace && generations.isCurrent(generation)
        }

    fun release(lease: Lease) {
        synchronized(transitionLock) {
            if (active[lease.identity] === lease) active.remove(lease.identity)
        }
    }

    internal fun activeLeaseCount(): Int = synchronized(transitionLock) { active.size }

    internal inner class Lease(
        val identity: Long,
        val generation: SessionGeneration,
        val backend: KugouBackend,
        val sessionNamespace: KugouSessionNamespace,
        private val cancellation: AuthenticatedDispatchCancellation,
    ) {
        private val cancellationClaimed = java.util.concurrent.atomic.AtomicBoolean(false)

        fun cancel() {
            if (cancellationClaimed.compareAndSet(false, true)) cancellation.cancel()
        }
    }
}

internal class AuthenticatedDispatchAdmission internal constructor(
    private val coordinator: AuthenticatedDispatchCoordinator,
    private val generation: SessionGeneration,
    val backend: KugouBackend,
    val sessionNamespace: KugouSessionNamespace,
) {
    fun matchesBackend(requestBackend: KugouBackend): Boolean =
        requestBackend == backend && KugouSessionNamespace.fromBackend(requestBackend) == sessionNamespace

    fun isCurrent(): Boolean = coordinator.isCurrent(generation, backend, sessionNamespace)

    fun admit(
        cancellation: AuthenticatedDispatchCancellation,
        claim: (AuthenticatedDispatchCoordinator.Lease) -> Boolean,
        start: (AuthenticatedDispatchCoordinator.Lease) -> Unit,
    ): AuthenticatedDispatchCoordinator.Lease? =
        coordinator.admit(generation, backend, sessionNamespace, cancellation, claim, start)

    fun release(lease: AuthenticatedDispatchCoordinator.Lease) = coordinator.release(lease)
}

internal interface DispatchAwareAuthenticatedExecutor : AuthenticatedRequestExecutor {
    suspend fun executeBound(request: AuthenticatedRequest, admission: AuthenticatedDispatchAdmission): AuthenticatedResponse
}

internal enum class AuthenticatedDispatchStage {
    CALL_PREPARED,
    ADMISSION_ATTEMPT,
    ADMITTED_AND_STARTED,
    REJECTED_STALE,
    CANCELLED,
    COMPLETED,
}
