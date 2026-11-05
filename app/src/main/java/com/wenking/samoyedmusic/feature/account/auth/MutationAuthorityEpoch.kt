package com.wenking.samoyedmusic.feature.account.auth

/**
 * One-shot admission wrapper for an irreversible account mutation.
 *
 * The claim runs while the owning authority epoch is locked. A backend/account/session
 * revocation that wins first permanently retires this intent; a claim that wins first is
 * considered legally admitted and may complete its single send + truthful reconciliation.
 */
fun interface MutationAdmission {
    fun tryClaim(claim: () -> Boolean): Boolean

    companion object {
        val Always = MutationAdmission { claim -> claim() }
    }
}

internal class MutationAuthorityEpoch(
    private val currentBackendRevision: () -> Long = { 0L },
) {
    private val lock = Any()
    private var epoch = 0L

    fun advance() {
        synchronized(lock) {
            epoch = Math.addExact(epoch, 1L)
        }
    }

    fun capture(authorityCurrent: () -> Boolean): MutationAdmission {
        val capturedEpoch: Long
        val capturedBackendRevision: Long
        synchronized(lock) {
            capturedEpoch = epoch
            capturedBackendRevision = currentBackendRevision()
        }
        return MutationAdmission { claim ->
            synchronized(lock) {
                if (
                    epoch != capturedEpoch ||
                    currentBackendRevision() != capturedBackendRevision ||
                    !authorityCurrent()
                ) {
                    false
                } else {
                    claim()
                }
            }
        }
    }
}
