package com.wenking.samoyedmusic.core.lite

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.withContext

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
    fun preflight(): LiteRegistrationState = store.productionRegistrationState()

    /**
     * Called from a foreground-initiated Lite audio source resolution. Ordinary
     * listeners do not need to find a developer-only initialization button.
     * The durable one-shot and unknown-outcome defenses remain in force.
     */
    suspend fun ensureInitializedForLiteUse(): LiteProductionRegistrationResult =
        performRegistration(refreshAuthAfterRegistration = true)

    /**
     * Account writes need the same durable 529 authority, but must not rotate Auth while an
     * already-captured user intent is suspended. The caller rebinds the registered device only
     * if that exact session is still current before dispatching the write.
     */
    internal suspend fun ensureDeviceRegisteredForAccountWrite(): LiteProductionRegistrationResult =
        performRegistration(refreshAuthAfterRegistration = false)

    /** Legacy explicit dev/test entry is not used by the production UI. */
    suspend fun registerWithConsent(confirmedByHuman: Boolean): LiteProductionRegistrationResult {
        if (!confirmedByHuman) return LiteProductionRegistrationResult.CONSENT_REQUIRED
        return performRegistration(refreshAuthAfterRegistration = true)
    }

    private suspend fun performRegistration(refreshAuthAfterRegistration: Boolean): LiteProductionRegistrationResult =
        withContext(Dispatchers.IO) {
            val registrationResult = synchronized(PRODUCTION_LOCK) {
                when (preflight()) {
                    LiteRegistrationState.REGISTERED ->
                        return@synchronized LiteProductionRegistrationResult.ALREADY_REGISTERED
                    LiteRegistrationState.PROVEN_UNSENT ->
                        if (!store.recoverProvenUnsent())
                            return@synchronized LiteProductionRegistrationResult.RECOVERY_NOT_SAFE
                    LiteRegistrationState.READY -> Unit
                    LiteRegistrationState.INVALID_REGISTRATION,
                    LiteRegistrationState.REMOTE_OUTCOME_UNKNOWN,
                    LiteRegistrationState.LEGACY_ATTEMPT_UNKNOWN ->
                        return@synchronized LiteProductionRegistrationResult.RECOVERY_NOT_SAFE
                }
                val prepared = try {
                    owner.prepareFromContext(context)
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Exception) {
                    return@synchronized LiteProductionRegistrationResult.LOCAL_PREPARATION_FAILED
                }
                val outcome = try {
                    dispatch(prepared)
                } catch (cancelled: CancellationException) {
                    owner.abandonInMemoryExchange()
                    throw cancelled
                } catch (_: Exception) {
                    owner.abandonInMemoryExchange()
                    return@synchronized LiteProductionRegistrationResult.RECOVERY_NOT_SAFE
                }
                if (outcome.verdict == "AUDIO_INITIAL_REGISTRATION_PROVIDER_ACCEPTED" &&
                    store.productionRegistrationState() == LiteRegistrationState.REGISTERED
                ) {
                    LiteProductionRegistrationResult.PROVIDER_ACCEPTED
                } else if (outcome.verdict == "AUDIO_INITIAL_REGISTRATION_PROVIDER_REJECTED") {
                    LiteProductionRegistrationResult.PROVIDER_REJECTED
                } else {
                    LiteProductionRegistrationResult.RECOVERY_NOT_SAFE
                }
            }
            if (registrationResult == LiteProductionRegistrationResult.PROVIDER_ACCEPTED && refreshAuthAfterRegistration) {
                try {
                    afterRegistration()
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Exception) {
                    return@withContext LiteProductionRegistrationResult.PROVIDER_ACCEPTED_AUTH_REFRESH_PENDING
                }
            }
            registrationResult
        }

    private companion object {
        val PRODUCTION_LOCK = Any()
    }
}

enum class LiteProductionRegistrationResult {
    CONSENT_REQUIRED, ALREADY_REGISTERED, PROVIDER_ACCEPTED, PROVIDER_REJECTED,
    LOCAL_PREPARATION_FAILED, RECOVERY_NOT_SAFE, PROVIDER_ACCEPTED_AUTH_REFRESH_PENDING,
}
