package com.wenking.samoyedmusic.core.lite

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.withContext

/**
 * Explicit opt-in entry for normal Lite installs. Preflight is local-only.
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

    suspend fun registerWithConsent(confirmedByHuman: Boolean): LiteProductionRegistrationResult =
        withContext(Dispatchers.IO) {
            if (!confirmedByHuman) return@withContext LiteProductionRegistrationResult.CONSENT_REQUIRED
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
            if (registrationResult == LiteProductionRegistrationResult.PROVIDER_ACCEPTED) {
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
