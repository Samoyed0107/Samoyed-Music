package com.wenking.samoyedmusic.feature.account.auth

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

    fun binding(generation: SessionGeneration): AuthenticatedDispatchAdmission =
        AuthenticatedDispatchAdmission(this, generation)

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
        cancellation: AuthenticatedDispatchCancellation,
        claim: (Lease) -> Boolean,
        start: (Lease) -> Unit,
    ): Lease? = synchronized(transitionLock) {
        if (!generations.isCurrent(generation)) return@synchronized null
        val lease = Lease(++nextIdentity, generation, cancellation)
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

    fun release(lease: Lease) {
        synchronized(transitionLock) {
            if (active[lease.identity] === lease) active.remove(lease.identity)
        }
    }

    internal fun activeLeaseCount(): Int = synchronized(transitionLock) { active.size }

    internal inner class Lease(
        val identity: Long,
        val generation: SessionGeneration,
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
) {
    fun admit(
        cancellation: AuthenticatedDispatchCancellation,
        claim: (AuthenticatedDispatchCoordinator.Lease) -> Boolean,
        start: (AuthenticatedDispatchCoordinator.Lease) -> Unit,
    ): AuthenticatedDispatchCoordinator.Lease? = coordinator.admit(generation, cancellation, claim, start)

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
