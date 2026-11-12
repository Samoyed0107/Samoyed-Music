package com.wenking.samoyedmusic.core.lite

import android.content.Context
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.util.concurrent.Callable
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
class LiteProductionRegistrationRecoveryTest {
    private val context: Context get() = RuntimeEnvironment.getApplication()
    private val mid get() = Lite529MidDeriver.privacyDenied()
    private val prefs get() = context.getSharedPreferences("samoyed_lite_registration_v1", Context.MODE_PRIVATE)

    @Before fun reset() { assertTrue(prefs.edit().clear().commit()) }

    @Test fun freshUnregisteredPhoneCanStartWithoutLosingInstallIdentity() {
        val store = SamoyedLiteRegistrationStore(context)
        assertEquals(LiteRegistrationState.READY, store.productionRegistrationState())
        val install = store.identity().installUuid
        assertEquals(LiteRegistrationState.READY, store.productionRegistrationState())
        val attempt = store.beginOneShot(mid)
        assertEquals(LiteRegistrationState.PROVEN_UNSENT, store.productionRegistrationState())
        assertTrue(store.recoverProvenUnsent())
        assertFalse(store.isCurrent(attempt))
        assertEquals(install, store.identity().installUuid)
        assertEquals(LiteRegistrationState.READY, store.productionRegistrationState())
        assertEquals(mid, store.identity().mid)
    }

    @Test fun transportClaimIsDurableAndUncertainRemoteOutcomeCannotBeRetried() {
        val store = SamoyedLiteRegistrationStore(context)
        val attempt = store.beginOneShot(mid)
        assertTrue(store.bindPreparedRequest(attempt, "a".repeat(64), "b".repeat(32), "c".repeat(64)))
        assertTrue(store.claimTransport(attempt))
        assertEquals(LiteRegistrationState.REMOTE_OUTCOME_UNKNOWN, store.productionRegistrationState())
        assertFalse(store.recoverProvenUnsent())
        assertFalse(SamoyedLiteRegistrationStore(context).recoverProvenUnsent())
        assertEquals(LiteRegistrationState.REMOTE_OUTCOME_UNKNOWN,
            SamoyedLiteRegistrationStore(context).productionRegistrationState())
    }

    @Test fun oldSpentAttemptWithoutNewPhaseIsNeverAutomaticallyReset() {
        assertTrue(prefs.edit().putString("install_uuid", "original-install")
            .putBoolean("registration_spent", true).commit())
        val store = SamoyedLiteRegistrationStore(context)
        assertEquals(LiteRegistrationState.LEGACY_ATTEMPT_UNKNOWN, store.productionRegistrationState())
        assertFalse(store.recoverProvenUnsent())
    }

    @Test fun existingPadRegisteredMidDfidSurvivePreflightAndCannotBeOverwritten() {
        assertTrue(prefs.edit().putString("install_uuid", "pad-install")
            .putString("mid", mid)
            .putString("mid_provenance", "SOURCE_VERIFIED_SAMOYED")
            .putString("dfid", "provider-issued-dfid").commit())
        val store = SamoyedLiteRegistrationStore(context)
        assertEquals(LiteRegistrationState.REGISTERED, store.productionRegistrationState())
        assertFalse(store.recoverProvenUnsent())
        assertThrows(IllegalStateException::class.java) { store.beginOneShot(mid) }
        assertEquals("provider-issued-dfid", store.identity().dfid)
    }

    @Test fun withoutConsentCoordinatorDoesNotGenerateRequestOrCallTransport() = runBlocking {
        val store = SamoyedLiteRegistrationStore(context)
        var sends = 0
        val coordinator = LiteProductionRegistrationCoordinator(
            context, store, Lite529RegistrationOwner(store),
            dispatch = { sends++; error("No Provider call allowed without explicit consent") },
        )
        assertEquals(LiteProductionRegistrationResult.CONSENT_REQUIRED,
            coordinator.registerWithConsent(confirmedByHuman = false))
        assertEquals(0, sends)
        assertEquals(LiteRegistrationState.READY, coordinator.preflight())
    }

    @Test fun accountWritePreparationReusesRegisteredDeviceWithoutSecond529OrAuthRefresh() = runBlocking {
        assertTrue(
            prefs.edit()
                .putString("install_uuid", "registered-install")
                .putString("mid", mid)
                .putString("mid_provenance", "SOURCE_VERIFIED_SAMOYED")
                .putString("dfid", "provider-issued-dfid")
                .commit(),
        )
        val store = SamoyedLiteRegistrationStore(context)
        var sends = 0
        var authRefreshes = 0
        val coordinator = LiteProductionRegistrationCoordinator(
            context,
            store,
            Lite529RegistrationOwner(store),
            dispatch = { sends++; error("Registered device must not send another 529") },
            afterRegistration = { authRefreshes++ },
        )

        assertEquals(
            LiteProductionRegistrationResult.ALREADY_REGISTERED,
            coordinator.ensureDeviceRegisteredForAccountWrite(),
        )
        assertEquals(0, sends)
        assertEquals(0, authRefreshes)
    }

    @Test fun simultaneousAttemptsCannotConsumeTheSameRegistrationSlotTwice() {
        val executor = Executors.newFixedThreadPool(8)
        try {
            val results = executor.invokeAll((1..16).map {
                Callable { runCatching { SamoyedLiteRegistrationStore(context).beginOneShot(mid) }.isSuccess }
            }).map { it.get(10, TimeUnit.SECONDS) }
            assertEquals(1, results.count { it })
            assertEquals(LiteRegistrationState.PROVEN_UNSENT,
                SamoyedLiteRegistrationStore(context).productionRegistrationState())
        } finally {
            executor.shutdownNow()
        }
    }
}
