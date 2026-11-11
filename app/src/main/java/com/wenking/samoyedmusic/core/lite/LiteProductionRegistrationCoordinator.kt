package com.wenking.samoyedmusic.core.lite

import android.content.Context
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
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
    private val refreshScope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO),
) {
    private val refreshLock = Any()
    private var activeAuthRefresh: Deferred<Boolean>? = null

    fun preflight(): LiteRegistrationState = store.productionRegistrationState()

    /**
     * Called from a foreground-initiated Lite audio source resolution. Ordinary
     * listeners do not need to find a developer-only initialization button.
     * The durable one-shot and unknown-outcome defenses remain in force.
     */
    suspend fun ensureDeviceInitializedForLiteUse(): LiteProductionRegistrationResult {
        val result = performDeviceRegistration()
        if (result == LiteProductionRegistrationResult.PROVIDER_ACCEPTED) {
            startAuthRefresh()
        }
        return result
    }

    /**
     * Collection/authenticated callers need the registered-device executor, not only the durable
     * DFID. Coalesce with a refresh already started by playback; an already-registered device with
     * a stale fallback executor starts one refresh instead of asking the user to retry the action.
     */
    suspend fun ensureInitializedForLiteUse(): LiteProductionRegistrationResult {
        val result = performDeviceRegistration()
        if (result !in setOf(
                LiteProductionRegistrationResult.PROVIDER_ACCEPTED,
                LiteProductionRegistrationResult.ALREADY_REGISTERED,
            )
        ) return result

        val refreshed = startAuthRefresh().await()
        return when {
            !refreshed -> LiteProductionRegistrationResult.PROVIDER_ACCEPTED_AUTH_REFRESH_PENDING
            result == LiteProductionRegistrationResult.PROVIDER_ACCEPTED ->
                LiteProductionRegistrationResult.PROVIDER_ACCEPTED
            else -> LiteProductionRegistrationResult.ALREADY_REGISTERED_AUTH_REFRESHED
        }
    }

    /** Legacy explicit dev/test entry is not used by the production UI. */
    suspend fun registerWithConsent(confirmedByHuman: Boolean): LiteProductionRegistrationResult {
        if (!confirmedByHuman) return LiteProductionRegistrationResult.CONSENT_REQUIRED
        return ensureInitializedForLiteUse()
    }

    private fun startAuthRefresh(): Deferred<Boolean> = synchronized(refreshLock) {
        activeAuthRefresh?.takeIf { !it.isCompleted } ?: refreshScope.async {
            try {
                afterRegistration()
                true
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                false
            }
        }.also { created ->
            activeAuthRefresh = created
            created.invokeOnCompletion {
                synchronized(refreshLock) {
                    if (activeAuthRefresh === created) activeAuthRefresh = null
                }
            }
        }
    }

    private suspend fun performDeviceRegistration(): LiteProductionRegistrationResult =
        withContext(Dispatchers.IO) {
            synchronized(PRODUCTION_LOCK) {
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
        }

    private companion object {
        val PRODUCTION_LOCK = Any()
    }
}

enum class LiteProductionRegistrationResult {
    CONSENT_REQUIRED, ALREADY_REGISTERED, PROVIDER_ACCEPTED, PROVIDER_REJECTED,
    LOCAL_PREPARATION_FAILED, RECOVERY_NOT_SAFE, PROVIDER_ACCEPTED_AUTH_REFRESH_PENDING,
    ALREADY_REGISTERED_AUTH_REFRESHED,
}
