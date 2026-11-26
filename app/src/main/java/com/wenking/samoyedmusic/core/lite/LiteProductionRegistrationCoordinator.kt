package com.wenking.samoyedmusic.core.lite

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.withContext
import java.util.concurrent.atomic.AtomicLong

/**
 * First legitimate Lite source use may acquire a device identity transparently.
 * No registration is triggered by app startup, login restore or installation.
 */
class LiteProductionRegistrationCoordinator(
    private val context: Context,
    private val store: SamoyedLiteRegistrationStore,
    private val owner: Lite529RegistrationOwner,
    private val dispatch: (Lite529PreparedRequest) -> Lite529DispatchResult =
        { prepared -> Lite529OneShotDispatch(owner).execute(prepared) },
    private val afterRegistration: suspend () -> Unit = {},
) {
    @Volatile
    private var lastAcceptedReceipt: LiteDeviceRegistrationReceipt? = null

    fun preflight(): LiteRegistrationState = store.productionRegistrationState()

    /**
     * Called from a foreground-initiated Lite audio source resolution. Ordinary
     * listeners do not need to find a developer-only initialization button.
     * The durable one-shot and unknown-outcome defenses remain in force.
     */
    suspend fun ensureDeviceInitializedForLiteUse(): LiteProductionRegistrationResult =
        ensureDeviceInitializedForLiteUseDetailed().result

    suspend fun ensureDeviceInitializedForLiteUseDetailed(): LiteDeviceRegistrationReceipt =
        performDeviceRegistration()

    /**
     * Collection/authenticated callers need the registered-device executor, not only the durable
     * DFID. Coalesce with a refresh already started by playback; an already-registered device with
     * a stale fallback executor starts one refresh instead of asking the user to retry the action.
     */
    suspend fun ensureInitializedForLiteUse(): LiteProductionRegistrationResult {
        val result = ensureDeviceInitializedForLiteUse()
        if (result == LiteProductionRegistrationResult.PROVIDER_ACCEPTED) {
            try {
                afterRegistration()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                return LiteProductionRegistrationResult.PROVIDER_ACCEPTED_AUTH_REFRESH_PENDING
            }
        }
        return result
    }

    /** Account writes rebind the exact captured session without rotating Auth after 529. */
    internal suspend fun ensureDeviceRegisteredForAccountWrite(): LiteProductionRegistrationResult =
        ensureDeviceInitializedForLiteUse()

    /** Legacy explicit dev/test entry is not used by the production UI. */
    suspend fun registerWithConsent(confirmedByHuman: Boolean): LiteProductionRegistrationResult {
        if (!confirmedByHuman) return LiteProductionRegistrationResult.CONSENT_REQUIRED
        return ensureInitializedForLiteUse()
    }

    private suspend fun performDeviceRegistration(): LiteDeviceRegistrationReceipt =
        withContext(Dispatchers.IO) {
            synchronized(PRODUCTION_LOCK) {
                when (preflight()) {
                    LiteRegistrationState.REGISTERED ->
                        return@synchronized LiteDeviceRegistrationReceipt(
                            result = LiteProductionRegistrationResult.ALREADY_REGISTERED,
                            registrationAttemptId = lastAcceptedReceipt?.registrationAttemptId,
                            registeredDfid = store.identity().dfid,
                        )
                    LiteRegistrationState.PROVEN_UNSENT ->
                        if (!store.recoverProvenUnsent())
                            return@synchronized LiteDeviceRegistrationReceipt(
                                LiteProductionRegistrationResult.RECOVERY_NOT_SAFE,
                            )
                    LiteRegistrationState.READY -> Unit
                    LiteRegistrationState.INVALID_REGISTRATION,
                    LiteRegistrationState.REMOTE_OUTCOME_UNKNOWN,
                    LiteRegistrationState.LEGACY_ATTEMPT_UNKNOWN ->
                        return@synchronized LiteDeviceRegistrationReceipt(
                            LiteProductionRegistrationResult.RECOVERY_NOT_SAFE,
                        )
                }
                val attemptId = REGISTRATION_ATTEMPT_SEQUENCE.incrementAndGet()
                val prepared = try {
                    owner.prepareFromContext(context)
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Exception) {
                    return@synchronized LiteDeviceRegistrationReceipt(
                        LiteProductionRegistrationResult.LOCAL_PREPARATION_FAILED,
                        registrationAttemptId = attemptId,
                    )
                }
                val outcome = try {
                    dispatch(prepared)
                } catch (cancelled: CancellationException) {
                    owner.abandonInMemoryExchange()
                    throw cancelled
                } catch (_: Exception) {
                    owner.abandonInMemoryExchange()
                    return@synchronized LiteDeviceRegistrationReceipt(
                        LiteProductionRegistrationResult.RECOVERY_NOT_SAFE,
                        registrationAttemptId = attemptId,
                    )
                }
                if (outcome.verdict == "AUDIO_INITIAL_REGISTRATION_PROVIDER_ACCEPTED" &&
                    store.productionRegistrationState() == LiteRegistrationState.REGISTERED
                ) {
                    LiteDeviceRegistrationReceipt(
                        result = LiteProductionRegistrationResult.PROVIDER_ACCEPTED,
                        registrationAttemptId = attemptId,
                        registeredDfid = store.identity().dfid,
                    ).also { lastAcceptedReceipt = it }
                } else if (outcome.verdict == "AUDIO_INITIAL_REGISTRATION_PROVIDER_REJECTED") {
                    LiteDeviceRegistrationReceipt(
                        result = LiteProductionRegistrationResult.PROVIDER_REJECTED,
                        registrationAttemptId = attemptId,
                    )
                } else {
                    LiteDeviceRegistrationReceipt(
                        result = LiteProductionRegistrationResult.RECOVERY_NOT_SAFE,
                        registrationAttemptId = attemptId,
                    )
                }
            }
        }

    private companion object {
        val PRODUCTION_LOCK = Any()
        val REGISTRATION_ATTEMPT_SEQUENCE = AtomicLong(0L)
    }
}

data class LiteDeviceRegistrationReceipt(
    val result: LiteProductionRegistrationResult,
    val registrationAttemptId: Long? = null,
    val registeredDfid: String? = null,
)

enum class LiteProductionRegistrationResult {
    CONSENT_REQUIRED, ALREADY_REGISTERED, PROVIDER_ACCEPTED, PROVIDER_REJECTED,
    LOCAL_PREPARATION_FAILED, RECOVERY_NOT_SAFE, PROVIDER_ACCEPTED_AUTH_REFRESH_PENDING,
    ALREADY_REGISTERED_AUTH_REFRESHED,
}
