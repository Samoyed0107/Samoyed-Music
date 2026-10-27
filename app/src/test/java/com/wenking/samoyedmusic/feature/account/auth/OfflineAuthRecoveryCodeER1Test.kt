package com.wenking.samoyedmusic.feature.account.auth

import com.wenking.samoyedmusic.core.remote.KugouBackend
import com.wenking.samoyedmusic.feature.library.MyCapability
import com.wenking.samoyedmusic.feature.library.MyCapabilityAccess
import com.wenking.samoyedmusic.feature.library.resolveMyCapability
import java.util.concurrent.atomic.AtomicReference
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.concurrent.thread
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.TestScope
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class OfflineAuthRecoveryCodeER1Test {
    private val identity = AccountIdentity(AccountProvider.KUGOU, "42")
    private val credential = AccountCredentialEnvelope(identity, "durable-token", credentialVersion = 7)

    @Test
    fun E01_offlineBootstrap_retainsCredentialWithoutAuthenticatedContext() = runTest {
        val fixture = runtimeFixture(
            results = arrayOf(AuthGatewayResult.Failure(AuthFailure.Network)),
        )

        advanceUntilIdle()

        assertEquals(
            ProductionAuthState.ValidationUnavailable(identity, AuthFailure.Network),
            fixture.runtime.state.value,
        )
        assertEquals(credential, fixture.store.load(KugouSessionNamespace.STANDARD))
        assertNull(fixture.runtime.authenticatedRequestContext)
        assertEquals(1, fixture.validator.calls)
    }

    @Test
    fun E02_validatedNetworkRegain_runsOneProviderRevalidationAndPublishesVerifiedContext() = runTest {
        val fixture = runtimeFixture(
            results = arrayOf(
                AuthGatewayResult.Failure(AuthFailure.Network),
                AuthGatewayResult.Success(credential),
            ),
        )
        val monitor = FakeValidatedNetworkMonitor()
        val owner = AuthRecoveryTriggerOwner(monitor, fixture.runtime, loggedOutLiteRuntime())
        advanceUntilIdle()
        owner.start()

        monitor.emitValidatedRegain()
        runCurrent()
        assertEquals(1, fixture.validator.calls)
        advanceTimeBy(1_000)
        runCurrent()

        val loggedIn = fixture.runtime.state.value as ProductionAuthState.LoggedIn
        assertEquals(identity, loggedIn.context.accountIdentity)
        assertEquals(KugouSessionNamespace.STANDARD, loggedIn.context.sessionNamespace)
        assertTrue(fixture.runtime.isCurrent(loggedIn.context))
        assertEquals(2, fixture.validator.calls)
    }

    @Test
    fun E03_duplicateNetworkForegroundAndMyTriggers_shareOneScheduledAndInFlightAttempt() = runTest {
        val release = CompletableDeferred<AuthGatewayResult<AccountCredentialEnvelope>>()
        val validator = BlockingSecondValidator(credential, release)
        val fixture = runtimeFixture(validator = validator)
        advanceUntilIdle()

        assertTrue(fixture.runtime.requestRevalidation(AuthRevalidationTrigger.NetworkRegained))
        assertFalse(fixture.runtime.requestRevalidation(AuthRevalidationTrigger.AppForeground))
        assertFalse(fixture.runtime.requestRevalidation(AuthRevalidationTrigger.ExplicitMyRetry))
        advanceTimeBy(1_000)
        runCurrent()
        validator.secondStarted.await()
        assertEquals(2, validator.calls)
        assertTrue(fixture.runtime.requestRevalidation(AuthRevalidationTrigger.NetworkRegained))

        release.complete(AuthGatewayResult.Success(credential))
        advanceUntilIdle()

        assertTrue(fixture.runtime.state.value is ProductionAuthState.LoggedIn)
        assertEquals(2, validator.calls)
    }

    @Test
    fun E03_concurrentTriggerCannotEnterLazyJobReservationWindow() = runTest {
        val reservationReached = CountDownLatch(1)
        val releaseReservation = CountDownLatch(1)
        val firstReservation = AtomicBoolean(true)
        val fixture = runtimeFixture(
            results = arrayOf(
                AuthGatewayResult.Failure(AuthFailure.Network),
                AuthGatewayResult.Success(credential),
            ),
            reservationProbe = AuthValidationJobReservationProbe {
                if (firstReservation.compareAndSet(true, false)) {
                    reservationReached.countDown()
                    check(releaseReservation.await(5, TimeUnit.SECONDS))
                }
            },
        )
        advanceUntilIdle()
        val firstResult = AtomicReference<Boolean>()
        val first = thread(name = "code-e-first-revalidation") {
            firstResult.set(fixture.runtime.requestRevalidation(AuthRevalidationTrigger.NetworkRegained))
        }
        assertTrue(reservationReached.await(5, TimeUnit.SECONDS))

        assertFalse(fixture.runtime.requestRevalidation(AuthRevalidationTrigger.AppForeground))
        releaseReservation.countDown()
        first.join(5_000)
        assertFalse(first.isAlive)
        assertTrue(firstResult.get())

        advanceTimeBy(1_000)
        advanceUntilIdle()
        assertEquals(2, fixture.validator.calls)
    }

    @Test
    fun E03_validatedRegainDuringBootstrapIsCoalescedAfterTransientFailure() = runTest {
        val releaseFirst = CompletableDeferred<AuthGatewayResult<AccountCredentialEnvelope>>()
        val validator = BlockingFirstThenSuccessValidator(credential, releaseFirst)
        val fixture = runtimeFixture(validator = validator)
        runCurrent()
        validator.firstStarted.await()

        assertTrue(fixture.runtime.requestRevalidation(AuthRevalidationTrigger.NetworkRegained))
        releaseFirst.complete(AuthGatewayResult.Failure(AuthFailure.Network))
        runCurrent()
        advanceTimeBy(999)
        runCurrent()
        assertEquals(1, validator.calls)
        advanceTimeBy(1)
        advanceUntilIdle()

        assertEquals(2, validator.calls)
        assertTrue(fixture.runtime.state.value is ProductionAuthState.LoggedIn)
    }

    @Test
    fun E03_regainAfterTransientPublicationBeforeJobReleaseIsNotLost() = runTest {
        val outcomePublished = CompletableDeferred<Unit>()
        val releaseCompletion = CompletableDeferred<Unit>()
        val fixture = runtimeFixture(
            results = arrayOf(
                AuthGatewayResult.Failure(AuthFailure.Network),
                AuthGatewayResult.Failure(AuthFailure.Network),
                AuthGatewayResult.Success(credential),
            ),
            completionProbe = AuthValidationJobCompletionProbe {
                outcomePublished.complete(Unit)
                releaseCompletion.await()
            },
        )
        advanceUntilIdle()
        assertTrue(fixture.runtime.requestRevalidation(AuthRevalidationTrigger.NetworkRegained))
        advanceTimeBy(1_000)
        runCurrent()
        outcomePublished.await()

        assertEquals(
            ProductionAuthState.ValidationUnavailable(identity, AuthFailure.Network),
            fixture.runtime.state.value,
        )
        assertTrue(fixture.runtime.requestRevalidation(AuthRevalidationTrigger.NetworkRegained))
        releaseCompletion.complete(Unit)
        runCurrent()
        advanceTimeBy(2_000)
        advanceUntilIdle()

        assertEquals(3, fixture.validator.calls)
        assertTrue(fixture.runtime.state.value is ProductionAuthState.LoggedIn)
    }

    @Test
    fun E04_logoutDuringRevalidation_winsAndLateSuccessCannotResurrectSession() = runTest {
        val release = CompletableDeferred<AuthGatewayResult<AccountCredentialEnvelope>>()
        val validator = BlockingSecondValidator(credential, release)
        val fixture = runtimeFixture(validator = validator)
        advanceUntilIdle()

        assertTrue(fixture.runtime.requestRevalidation(AuthRevalidationTrigger.ExplicitMyRetry))
        advanceTimeBy(1_000)
        runCurrent()
        validator.secondStarted.await()
        fixture.runtime.logout()
        release.complete(AuthGatewayResult.Success(credential))
        advanceUntilIdle()

        assertSame(ProductionAuthState.LoggedOut, fixture.runtime.state.value)
        assertNull(fixture.store.load(KugouSessionNamespace.STANDARD))
        assertNull(fixture.runtime.authenticatedRequestContext)
    }

    @Test
    fun E05_expiredCredential_becomesReAuthRequiredAndIsNotAutomaticallyRetried() = runTest {
        val fixture = runtimeFixture(
            results = arrayOf(
                AuthGatewayResult.Failure(AuthFailure.Network),
                AuthGatewayResult.Failure(AuthFailure.SessionExpired),
            ),
        )
        advanceUntilIdle()

        assertTrue(fixture.runtime.requestRevalidation(AuthRevalidationTrigger.NetworkRegained))
        advanceTimeBy(1_000)
        advanceUntilIdle()

        assertEquals(
            ProductionAuthState.ReAuthRequired(identity, AuthFailure.SessionExpired),
            fixture.runtime.state.value,
        )
        assertNull(fixture.store.load(KugouSessionNamespace.STANDARD))
        assertFalse(fixture.runtime.requestRevalidation(AuthRevalidationTrigger.AppForeground))
        advanceUntilIdle()
        assertEquals(2, fixture.validator.calls)
    }

    @Test
    fun E06_selectedStandardRetry_neverConsumesOrAuthorizesSameUidLiteCredential() = runTest {
        val liteCredential = credential.copy(token = "lite-token", protocolProfile = "kugou-lite-android", credentialVersion = 9)
        val sharedStore = CodeEMemoryCredentialStore().apply {
            replace(KugouSessionNamespace.STANDARD, credential)
            replace(KugouSessionNamespace.LITE, liteCredential)
        }
        val standard = runtimeFixture(
            namespace = KugouSessionNamespace.STANDARD,
            store = sharedStore,
            expectedCredential = credential,
            results = arrayOf(
                AuthGatewayResult.Failure(AuthFailure.Network),
                AuthGatewayResult.Success(credential),
            ),
        )
        val lite = runtimeFixture(
            namespace = KugouSessionNamespace.LITE,
            store = sharedStore,
            expectedCredential = liteCredential,
            results = arrayOf(AuthGatewayResult.Failure(AuthFailure.Network)),
        )
        advanceUntilIdle()
        val owner = AuthRecoveryTriggerOwner(FakeValidatedNetworkMonitor(), standard.runtime, lite.runtime)

        owner.retry(KugouBackend.STANDARD)
        advanceTimeBy(1_000)
        advanceUntilIdle()

        val standardContext = requireNotNull(standard.runtime.authenticatedRequestContext)
        assertEquals(KugouSessionNamespace.STANDARD, standardContext.sessionNamespace)
        assertEquals(credential, sharedStore.load(KugouSessionNamespace.STANDARD))
        assertEquals(liteCredential, sharedStore.load(KugouSessionNamespace.LITE))
        assertNull(lite.runtime.authenticatedRequestContext)
        assertEquals(1, lite.validator.calls)
    }

    @Test
    fun E07_weakNetworkBackoff_isExponentialBoundedAndRateLimitHasLongerFloor() = runTest {
        val fixture = runtimeFixture(
            results = arrayOf(
                AuthGatewayResult.Failure(AuthFailure.Network),
                AuthGatewayResult.Failure(AuthFailure.Timeout),
                AuthGatewayResult.Failure(AuthFailure.RateLimited),
                AuthGatewayResult.Success(credential),
            ),
        )
        advanceUntilIdle()

        assertTrue(fixture.runtime.requestRevalidation(AuthRevalidationTrigger.NetworkRegained))
        runCurrent()
        advanceTimeBy(999)
        runCurrent()
        assertEquals(1, fixture.validator.calls)
        advanceTimeBy(1)
        runCurrent()
        assertEquals(2, fixture.validator.calls)

        assertTrue(fixture.runtime.requestRevalidation(AuthRevalidationTrigger.AppForeground))
        advanceTimeBy(1_999)
        runCurrent()
        assertEquals(2, fixture.validator.calls)
        advanceTimeBy(1)
        runCurrent()
        assertEquals(3, fixture.validator.calls)

        assertTrue(fixture.runtime.requestRevalidation(AuthRevalidationTrigger.ExplicitMyRetry))
        advanceTimeBy(59_999)
        runCurrent()
        assertEquals(3, fixture.validator.calls)
        advanceTimeBy(1)
        advanceUntilIdle()
        assertEquals(4, fixture.validator.calls)
        assertTrue(fixture.runtime.state.value is ProductionAuthState.LoggedIn)
    }

    @Test
    fun E08_myStates_areTruthfulAndLiteListeningRankRemainsAvailableOnlyWhenVerified() {
        val restoring = resolveMyCapability(
            KugouBackend.STANDARD,
            ProductionAuthState.Restoring(identity),
            MyCapability.Profile,
        )
        val unavailable = resolveMyCapability(
            KugouBackend.STANDARD,
            ProductionAuthState.ValidationUnavailable(identity, AuthFailure.Network),
            MyCapability.Profile,
        )
        val reauth = resolveMyCapability(
            KugouBackend.STANDARD,
            ProductionAuthState.ReAuthRequired(identity, AuthFailure.SessionExpired),
            MyCapability.Profile,
        )

        assertSame(MyCapabilityAccess.ValidationPending, restoring)
        assertTrue(unavailable is MyCapabilityAccess.TemporarilyUnavailable)
        assertTrue(reauth is MyCapabilityAccess.ReAuthRequired)
        assertTrue(
            resolveMyCapability(
                KugouBackend.STANDARD,
                ProductionAuthState.LoggedOut,
                MyCapability.Profile,
            ) is MyCapabilityAccess.LoginRequired,
        )
        assertSame(
            MyCapabilityAccess.Available,
            resolveMyCapability(
                KugouBackend.LITE,
                loggedInState(KugouSessionNamespace.LITE),
                MyCapability.ListeningRank,
            ),
        )
    }

    @Test
    fun E09_triggerOwnerStartStop_isIdempotentForRetainedViewModelOwnership() = runTest {
        val standard = runtimeFixture(
            results = arrayOf(
                AuthGatewayResult.Failure(AuthFailure.Network),
                AuthGatewayResult.Failure(AuthFailure.Network),
            ),
        )
        val lite = loggedOutLiteRuntime()
        advanceUntilIdle()
        val monitor = FakeValidatedNetworkMonitor()
        val owner = AuthRecoveryTriggerOwner(monitor, standard.runtime, lite)

        owner.start()
        owner.start() // The retained root owner is rebound by a recreated Activity.
        owner.onAppForeground()
        owner.onAppForeground()

        assertEquals(1, monitor.startCalls)
        assertEquals(1, monitor.activeCallbacks)
        owner.stop()
        assertEquals(1, monitor.stopCalls)
        assertEquals(0, monitor.activeCallbacks)
    }

    @Test
    fun delayedRetry_isBoundToExactCredentialAndDoesNotConsumeSameUidNewToken() = runTest {
        val replacement = credential.copy(token = "replacement-token", credentialVersion = 8)
        val validator = CredentialAwareValidator(
            results = linkedMapOf(
                credential to ArrayDeque(listOf(AuthGatewayResult.Failure(AuthFailure.Network))),
                replacement to ArrayDeque(listOf(AuthGatewayResult.Success(replacement))),
            ),
        )
        val fixture = runtimeFixture(validator = validator)
        advanceUntilIdle()
        assertTrue(fixture.runtime.requestRevalidation(AuthRevalidationTrigger.NetworkRegained))

        fixture.store.replace(KugouSessionNamespace.STANDARD, replacement)
        advanceTimeBy(1_000)
        advanceUntilIdle()
        assertEquals(1, validator.calls)
        assertTrue(fixture.runtime.requestRevalidation(AuthRevalidationTrigger.ExplicitMyRetry))
        advanceUntilIdle()

        assertEquals(2, validator.calls)
        assertEquals(replacement, fixture.store.load(KugouSessionNamespace.STANDARD))
        assertTrue(fixture.runtime.state.value is ProductionAuthState.LoggedIn)
    }

    @Test
    fun delayedRetry_isBoundToAccountAndCannotValidateReplacementAccount() = runTest {
        val replacementIdentity = AccountIdentity(AccountProvider.KUGOU, "84")
        val replacement = credential.copy(accountIdentity = replacementIdentity, token = "other-account-token")
        val validator = CredentialAwareValidator(
            results = linkedMapOf(
                credential to ArrayDeque(listOf(AuthGatewayResult.Failure(AuthFailure.Network))),
                replacement to ArrayDeque(listOf(AuthGatewayResult.Success(replacement))),
            ),
        )
        val fixture = runtimeFixture(validator = validator)
        advanceUntilIdle()
        assertTrue(fixture.runtime.requestRevalidation(AuthRevalidationTrigger.NetworkRegained))

        fixture.store.replace(KugouSessionNamespace.STANDARD, replacement)
        advanceTimeBy(1_000)
        advanceUntilIdle()

        assertEquals(1, validator.calls)
        assertEquals(replacement, fixture.store.load(KugouSessionNamespace.STANDARD))
        assertEquals(
            ProductionAuthState.ValidationUnavailable(identity, AuthFailure.Network),
            fixture.runtime.state.value,
        )
    }

    private fun TestScope.runtimeFixture(
        namespace: KugouSessionNamespace = KugouSessionNamespace.STANDARD,
        store: CodeEMemoryCredentialStore = CodeEMemoryCredentialStore().apply { replace(namespace, credential) },
        expectedCredential: AccountCredentialEnvelope = credential,
        results: Array<AuthGatewayResult<AccountCredentialEnvelope>>? = null,
        validator: SecureSessionValidator = QueueValidator(requireNotNull(results), expectedCredential),
        reservationProbe: AuthValidationJobReservationProbe = AuthValidationJobReservationProbe.None,
        completionProbe: AuthValidationJobCompletionProbe = AuthValidationJobCompletionProbe.None,
    ): RuntimeFixture {
        val controller = ProductionAuthController(
            installIdentityOwner = InstallDeviceIdentityOwner(
                CodeEMemoryInstallStore(testDevice(namespace)),
                InstallDeviceIdentityFactory(),
            ),
            credentialStore = store,
            gateway = CodeETestGateway(),
            secureSessionValidator = validator,
            generationAuthority = SessionGenerationAuthority(namespace = namespace),
        )
        val runtime = ProductionAuthRuntime(
            controller = controller,
            scope = this,
            revalidationPolicy = AuthRevalidationPolicy(
                baseDelayMillis = 1_000,
                maxDelayMillis = 8_000,
                rateLimitedDelayMillis = 60_000,
            ),
            monotonicTimeMillis = { testScheduler.currentTime },
            validationJobReservationProbe = reservationProbe,
            validationJobCompletionProbe = completionProbe,
        )
        return RuntimeFixture(runtime, store, validator as CountingValidator)
    }

    private fun TestScope.loggedOutLiteRuntime(): ProductionAuthRuntime {
        val controller = ProductionAuthController(
            installIdentityOwner = InstallDeviceIdentityOwner(
                CodeEMemoryInstallStore(testDevice(KugouSessionNamespace.LITE)),
                InstallDeviceIdentityFactory(),
            ),
            credentialStore = CodeEMemoryCredentialStore(),
            gateway = CodeETestGateway(),
            secureSessionValidator = QueueValidator(emptyArray(), credential),
            generationAuthority = SessionGenerationAuthority(namespace = KugouSessionNamespace.LITE),
        )
        return ProductionAuthRuntime(controller, this)
    }

    private fun testDevice(namespace: KugouSessionNamespace) = InstallDeviceIdentity(
        installationId = "install-${namespace.storageToken}",
        providerSeed = "seed-${namespace.storageToken}",
        mid = "123456",
        uuid = "uuid-${namespace.storageToken}",
        deviceCode = namespace.storageToken,
        dfid = "registered-${namespace.storageToken}-dfid",
    )

    private fun loggedInState(namespace: KugouSessionNamespace): ProductionAuthState = ProductionAuthState.LoggedIn(
        AuthenticatedRequestContext(
            accountIdentity = identity,
            sessionGeneration = SessionGeneration(1, namespace),
            provider = AccountProvider.KUGOU,
            deviceContext = testDevice(namespace).authenticatedDeviceContext(),
            executor = AuthenticatedRequestExecutor { AuthenticatedResponse(200, "ok") },
            sessionNamespace = namespace,
        ),
    )

    private data class RuntimeFixture(
        val runtime: ProductionAuthRuntime,
        val store: CodeEMemoryCredentialStore,
        val validator: CountingValidator,
    )
}

private interface CountingValidator : SecureSessionValidator {
    val calls: Int
}

private class QueueValidator(
    results: Array<AuthGatewayResult<AccountCredentialEnvelope>>,
    private val expectedCredential: AccountCredentialEnvelope,
) : CountingValidator {
    private val results = ArrayDeque(results.toList())
    override val isConfiguredByEvidence: Boolean = true
    override var calls: Int = 0
        private set

    override suspend fun validate(
        credential: AccountCredentialEnvelope,
        device: InstallDeviceIdentity,
    ): AuthGatewayResult<AccountCredentialEnvelope> {
        assertEquals(expectedCredential, credential)
        calls += 1
        return results.removeFirst()
    }
}

private class BlockingSecondValidator(
    private val expectedCredential: AccountCredentialEnvelope,
    private val release: CompletableDeferred<AuthGatewayResult<AccountCredentialEnvelope>>,
) : CountingValidator {
    override val isConfiguredByEvidence: Boolean = true
    override var calls: Int = 0
        private set
    val secondStarted = CompletableDeferred<Unit>()

    override suspend fun validate(
        credential: AccountCredentialEnvelope,
        device: InstallDeviceIdentity,
    ): AuthGatewayResult<AccountCredentialEnvelope> {
        assertEquals(expectedCredential, credential)
        calls += 1
        if (calls == 1) return AuthGatewayResult.Failure(AuthFailure.Network)
        secondStarted.complete(Unit)
        return withContext(NonCancellable) { release.await() }
    }
}

private class BlockingFirstThenSuccessValidator(
    private val expectedCredential: AccountCredentialEnvelope,
    private val releaseFirst: CompletableDeferred<AuthGatewayResult<AccountCredentialEnvelope>>,
) : CountingValidator {
    override val isConfiguredByEvidence: Boolean = true
    override var calls: Int = 0
        private set
    val firstStarted = CompletableDeferred<Unit>()

    override suspend fun validate(
        credential: AccountCredentialEnvelope,
        device: InstallDeviceIdentity,
    ): AuthGatewayResult<AccountCredentialEnvelope> {
        assertEquals(expectedCredential, credential)
        calls += 1
        return if (calls == 1) {
            firstStarted.complete(Unit)
            withContext(NonCancellable) { releaseFirst.await() }
        } else {
            AuthGatewayResult.Success(expectedCredential)
        }
    }
}

private class CredentialAwareValidator(
    private val results: Map<AccountCredentialEnvelope, ArrayDeque<AuthGatewayResult<AccountCredentialEnvelope>>>,
) : CountingValidator {
    override val isConfiguredByEvidence: Boolean = true
    override var calls: Int = 0
        private set

    override suspend fun validate(
        credential: AccountCredentialEnvelope,
        device: InstallDeviceIdentity,
    ): AuthGatewayResult<AccountCredentialEnvelope> {
        calls += 1
        return requireNotNull(results[credential]) { "Unexpected credential: $credential" }.removeFirst()
    }
}

private class CodeEMemoryCredentialStore : NamespacedAccountCredentialStore {
    private val values = linkedMapOf<KugouSessionNamespace, AccountCredentialEnvelope>()
    override fun load(namespace: KugouSessionNamespace): AccountCredentialEnvelope? = values[namespace]
    override fun replace(namespace: KugouSessionNamespace, envelope: AccountCredentialEnvelope) {
        values[namespace] = envelope
    }
    override fun clear(namespace: KugouSessionNamespace) {
        values.remove(namespace)
    }
    override fun snapshot(): Map<KugouSessionNamespace, AccountCredentialEnvelope> = values.toMap()
}

private class CodeEMemoryInstallStore(initial: InstallDeviceIdentity) : InstallDeviceIdentityStore {
    private val value = AtomicReference<InstallDeviceIdentity?>(initial)
    override fun load(): InstallDeviceIdentity? = value.get()
    override fun replace(identity: InstallDeviceIdentity) {
        value.set(identity)
    }
}

private class CodeETestGateway : AuthProviderGateway {
    override suspend fun registerDevice(
        device: InstallDeviceIdentity,
        credential: AccountCredentialEnvelope?,
    ): AuthGatewayResult<DeviceRegistrationResult> = error("Registered test device must not re-register.")

    override suspend fun createQrChallenge(device: InstallDeviceIdentity): AuthGatewayResult<QrLoginChallenge> =
        error("Unexpected QR operation.")

    override suspend fun pollQrChallenge(
        challenge: QrLoginChallenge,
        device: InstallDeviceIdentity,
    ): AuthGatewayResult<QrPollResult> = error("Unexpected QR operation.")

    override suspend fun sendSmsCode(
        phone: MainlandChinaPhone,
        device: InstallDeviceIdentity,
    ): AuthGatewayResult<SmsSendReceipt> = error("Unexpected SMS operation.")

    override suspend fun loginBySms(
        phone: MainlandChinaPhone,
        verificationCode: String,
        device: InstallDeviceIdentity,
    ): AuthGatewayResult<AccountCredentialEnvelope> = error("Unexpected SMS operation.")

    override fun authenticatedExecutor(
        credential: AccountCredentialEnvelope,
        device: InstallDeviceIdentity,
    ): AuthenticatedRequestExecutor = AuthenticatedRequestExecutor { AuthenticatedResponse(200, "verified") }
}

private class FakeValidatedNetworkMonitor : ValidatedNetworkMonitor {
    private var callback: (() -> Unit)? = null
    var startCalls = 0
        private set
    var stopCalls = 0
        private set
    val activeCallbacks: Int
        get() = if (callback == null) 0 else 1

    override fun start(onValidatedRegain: () -> Unit) {
        startCalls += 1
        check(callback == null) { "Only one validated-network callback may be active." }
        callback = onValidatedRegain
    }

    override fun stop() {
        stopCalls += 1
        callback = null
    }

    fun emitValidatedRegain() {
        requireNotNull(callback).invoke()
    }
}
