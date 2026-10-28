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
import kotlinx.coroutines.CancellationException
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
    fun E_B_terminalAccountReadDenialInvalidatesOnlyCurrentRuntimeAuthority() = runTest {
        val fixture = runtimeFixture(
            results = arrayOf(AuthGatewayResult.Success(credential)),
        )
        advanceUntilIdle()
        val current = requireNotNull(fixture.runtime.authenticatedRequestContext)
        assertTrue(fixture.runtime.reportAccountReadAuthorizationFailureIfCurrent(current, AuthFailure.SessionExpired))
        assertTrue(fixture.runtime.state.value is ProductionAuthState.ReAuthRequired)
        assertNull(fixture.store.load(KugouSessionNamespace.STANDARD))
        assertFalse(fixture.runtime.reportAccountReadAuthorizationFailureIfCurrent(current, AuthFailure.SessionExpired))
    }

    @Test
    fun E_B_riskAccountReadDenialPreservesCredentialButBlocksPrivatePresentation() = runTest {
        val fixture = runtimeFixture(
            results = arrayOf(AuthGatewayResult.Success(credential)),
        )
        advanceUntilIdle()
        val current = requireNotNull(fixture.runtime.authenticatedRequestContext)
        assertTrue(
            fixture.runtime.reportAccountReadAuthorizationFailureIfCurrent(
                current,
                AuthFailure.RiskVerificationRequired("risk-1"),
            ),
        )
        assertTrue(fixture.runtime.state.value is ProductionAuthState.RiskVerificationRequired)
        assertNull(fixture.runtime.authenticatedRequestContext)
        assertEquals(credential, fixture.store.load(KugouSessionNamespace.STANDARD))
    }

    @Test
    fun E_F02_qrTimeoutDuringReservedBackoffPreservesDurableValidation() = runTest {
        val fixture = runtimeFixture(
            results = arrayOf(
                AuthGatewayResult.Failure(AuthFailure.Network),
                AuthGatewayResult.Success(credential),
            ),
            gateway = InteractiveCodeETestGateway(
                qrPollResult = AuthGatewayResult.Failure(AuthFailure.Timeout),
            ),
        )
        advanceUntilIdle()
        val challenge = (fixture.runtime.loginOperations.createQrChallenge() as AuthGatewayResult.Success).value
        assertTrue(fixture.runtime.requestRevalidation(AuthRevalidationTrigger.NetworkRegained))
        runCurrent()

        assertEquals(
            AuthGatewayResult.Failure(AuthFailure.Timeout),
            fixture.runtime.loginOperations.pollQrChallenge(challenge),
        )
        assertTrue(fixture.runtime.state.value is ProductionAuthState.ValidationUnavailable)
        advanceTimeBy(1_000)
        advanceUntilIdle()
        assertEquals(2, fixture.validator.calls)
        assertTrue(fixture.runtime.state.value is ProductionAuthState.LoggedIn)
    }

    @Test
    fun E_F02_qrNetworkFailureWithoutJobPreservesFutureRevalidationAdmission() = runTest {
        val fixture = runtimeFixture(
            results = arrayOf(
                AuthGatewayResult.Failure(AuthFailure.Network),
                AuthGatewayResult.Success(credential),
            ),
            gateway = InteractiveCodeETestGateway(
                qrPollResult = AuthGatewayResult.Failure(AuthFailure.Network),
            ),
        )
        advanceUntilIdle()
        val challenge = (fixture.runtime.loginOperations.createQrChallenge() as AuthGatewayResult.Success).value
        assertEquals(
            AuthGatewayResult.Failure(AuthFailure.Network),
            fixture.runtime.loginOperations.pollQrChallenge(challenge),
        )
        assertTrue(fixture.runtime.state.value is ProductionAuthState.ValidationUnavailable)
        assertTrue(fixture.runtime.requestRevalidation(AuthRevalidationTrigger.ExplicitMyRetry))
        advanceTimeBy(1_000)
        advanceUntilIdle()
        assertTrue(fixture.runtime.state.value is ProductionAuthState.LoggedIn)
    }

    @Test
    fun E_F01_A_qrCreateSuccessDoesNotCancelSameAuthorityValidation() = runTest {
        val release = CompletableDeferred<AuthGatewayResult<AccountCredentialEnvelope>>()
        val validator = CancellableBlockingSecondValidator(credential, release)
        val fixture = runtimeFixture(validator = validator, gateway = InteractiveCodeETestGateway())
        advanceUntilIdle()
        assertTrue(fixture.runtime.requestRevalidation(AuthRevalidationTrigger.ExplicitMyRetry))
        advanceTimeBy(1_000)
        runCurrent()
        validator.secondStarted.await()

        assertTrue(fixture.runtime.loginOperations.createQrChallenge() is AuthGatewayResult.Success)
        assertTrue(fixture.runtime.state.value is ProductionAuthState.Validating)
        release.complete(AuthGatewayResult.Success(credential))
        advanceUntilIdle()

        assertTrue(fixture.runtime.state.value is ProductionAuthState.LoggedIn)
        assertEquals(2, validator.calls)
    }

    @Test
    fun E_F01_B_smsSendSuccessDoesNotCancelSameAuthorityValidation() = runTest {
        val release = CompletableDeferred<AuthGatewayResult<AccountCredentialEnvelope>>()
        val validator = CancellableBlockingSecondValidator(credential, release)
        val fixture = runtimeFixture(validator = validator, gateway = InteractiveCodeETestGateway())
        advanceUntilIdle()
        assertTrue(fixture.runtime.requestRevalidation(AuthRevalidationTrigger.NetworkRegained))
        advanceTimeBy(1_000)
        runCurrent()
        validator.secondStarted.await()

        val phone = requireNotNull(MainlandChinaPhone.parse("13800138000"))
        assertTrue(fixture.runtime.loginOperations.sendSmsCode(phone) is AuthGatewayResult.Success)
        assertTrue(fixture.runtime.state.value is ProductionAuthState.Validating)
        release.complete(AuthGatewayResult.Success(credential))
        advanceUntilIdle()

        assertTrue(fixture.runtime.state.value is ProductionAuthState.LoggedIn)
    }

    @Test
    fun E_F01_nonAuthorizingSmsFailureDoesNotSupersedeSameAuthorityValidation() = runTest {
        val release = CompletableDeferred<AuthGatewayResult<AccountCredentialEnvelope>>()
        val validator = CancellableBlockingSecondValidator(credential, release)
        val fixture = runtimeFixture(
            validator = validator,
            gateway = InteractiveCodeETestGateway(smsSendResult = AuthGatewayResult.Failure(AuthFailure.Timeout)),
        )
        advanceUntilIdle()
        assertTrue(fixture.runtime.requestRevalidation(AuthRevalidationTrigger.NetworkRegained))
        advanceTimeBy(1_000)
        runCurrent()
        validator.secondStarted.await()

        val phone = requireNotNull(MainlandChinaPhone.parse("13800138000"))
        assertEquals(
            AuthGatewayResult.Failure(AuthFailure.Timeout),
            fixture.runtime.loginOperations.sendSmsCode(phone),
        )
        assertTrue(fixture.runtime.state.value is ProductionAuthState.Validating)
        release.complete(AuthGatewayResult.Success(credential))
        advanceUntilIdle()

        assertTrue(fixture.runtime.state.value is ProductionAuthState.LoggedIn)
    }

    @Test
    fun E_F01_C_qrWaitingDoesNotCancelSameAuthorityValidation() = runTest {
        val release = CompletableDeferred<AuthGatewayResult<AccountCredentialEnvelope>>()
        val validator = CancellableBlockingSecondValidator(credential, release)
        val fixture = runtimeFixture(validator = validator, gateway = InteractiveCodeETestGateway())
        advanceUntilIdle()
        val created = fixture.runtime.loginOperations.createQrChallenge() as AuthGatewayResult.Success
        assertTrue(fixture.runtime.requestRevalidation(AuthRevalidationTrigger.AppForeground))
        advanceTimeBy(1_000)
        runCurrent()
        validator.secondStarted.await()

        assertEquals(
            AuthGatewayResult.Success(QrPollResult.Waiting),
            fixture.runtime.loginOperations.pollQrChallenge(created.value),
        )
        assertTrue(fixture.runtime.state.value is ProductionAuthState.Validating)
        release.complete(AuthGatewayResult.Success(credential))
        advanceUntilIdle()

        assertTrue(fixture.runtime.state.value is ProductionAuthState.LoggedIn)
    }

    @Test
    fun E_F01_D_realNewCredentialReplacementCancelsOldAuthorityWithoutResurrection() = runTest {
        val replacement = credential.copy(token = "replacement-token", credentialVersion = 8)
        val release = CompletableDeferred<AuthGatewayResult<AccountCredentialEnvelope>>()
        val validator = CancellableBlockingSecondValidator(credential, release)
        val fixture = runtimeFixture(
            validator = validator,
            gateway = InteractiveCodeETestGateway(smsLoginCredential = replacement),
        )
        advanceUntilIdle()
        assertTrue(fixture.runtime.requestRevalidation(AuthRevalidationTrigger.NetworkRegained))
        advanceTimeBy(1_000)
        runCurrent()
        validator.secondStarted.await()

        val phone = requireNotNull(MainlandChinaPhone.parse("13800138000"))
        assertEquals(
            AuthGatewayResult.Success(replacement),
            fixture.runtime.loginOperations.loginBySms(phone, "123456"),
        )
        release.complete(AuthGatewayResult.Success(credential))
        advanceUntilIdle()

        val loggedIn = fixture.runtime.state.value as ProductionAuthState.LoggedIn
        assertEquals(replacement.accountIdentity, loggedIn.context.accountIdentity)
        assertEquals(replacement, fixture.store.load(KugouSessionNamespace.STANDARD))
        assertFalse(fixture.runtime.requestRevalidation(AuthRevalidationTrigger.ExplicitMyRetry))
    }

    @Test
    fun E04_E_F01_E_logoutDuringRevalidation_winsAndLateSuccessCannotResurrectSession() = runTest {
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
    fun E_F01_F_currentAuthorityCancellationReturnsToRetryableState() = runTest {
        val cancelSecond = CompletableDeferred<Unit>()
        val validator = CancellableThenSuccessValidator(credential, cancelSecond)
        val fixture = runtimeFixture(validator = validator)
        advanceUntilIdle()
        assertTrue(fixture.runtime.requestRevalidation(AuthRevalidationTrigger.ExplicitMyRetry))
        advanceTimeBy(1_000)
        runCurrent()
        validator.secondStarted.await()

        cancelSecond.complete(Unit)
        advanceUntilIdle()
        assertEquals(
            ProductionAuthState.ValidationUnavailable(identity, AuthFailure.SecureValidationUnavailable),
            fixture.runtime.state.value,
        )
        assertTrue(fixture.runtime.requestRevalidation(AuthRevalidationTrigger.ExplicitMyRetry))
        advanceTimeBy(2_000)
        advanceUntilIdle()

        assertEquals(3, validator.calls)
        assertTrue(fixture.runtime.state.value is ProductionAuthState.LoggedIn)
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
        gateway: AuthProviderGateway = CodeETestGateway(),
    ): RuntimeFixture {
        val controller = ProductionAuthController(
            installIdentityOwner = InstallDeviceIdentityOwner(
                CodeEMemoryInstallStore(testDevice(namespace)),
                InstallDeviceIdentityFactory(),
            ),
            credentialStore = store,
            gateway = gateway,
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

private class CancellableBlockingSecondValidator(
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
        return release.await()
    }
}

private class CancellableThenSuccessValidator(
    private val expectedCredential: AccountCredentialEnvelope,
    private val cancelSecond: CompletableDeferred<Unit>,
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
        return when (calls) {
            1 -> AuthGatewayResult.Failure(AuthFailure.Network)
            2 -> {
                secondStarted.complete(Unit)
                cancelSecond.await()
                throw CancellationException("deterministic validation cancellation")
            }
            else -> AuthGatewayResult.Success(expectedCredential)
        }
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

private class InteractiveCodeETestGateway(
    private val smsLoginCredential: AccountCredentialEnvelope? = null,
    private val qrPollResult: AuthGatewayResult<QrPollResult> = AuthGatewayResult.Success(QrPollResult.Waiting),
    private val smsSendResult: AuthGatewayResult<SmsSendReceipt> =
        AuthGatewayResult.Success(SmsSendReceipt(resendAfterSeconds = 60)),
) : AuthProviderGateway {
    override suspend fun registerDevice(
        device: InstallDeviceIdentity,
        credential: AccountCredentialEnvelope?,
    ): AuthGatewayResult<DeviceRegistrationResult> = error("Registered test device must not re-register.")

    override suspend fun createQrChallenge(device: InstallDeviceIdentity): AuthGatewayResult<QrLoginChallenge> =
        AuthGatewayResult.Success(QrLoginChallenge(key = "e-f01-qr", qrPayload = "offline-test"))

    override suspend fun pollQrChallenge(
        challenge: QrLoginChallenge,
        device: InstallDeviceIdentity,
    ): AuthGatewayResult<QrPollResult> = qrPollResult

    override suspend fun sendSmsCode(
        phone: MainlandChinaPhone,
        device: InstallDeviceIdentity,
    ): AuthGatewayResult<SmsSendReceipt> = smsSendResult

    override suspend fun loginBySms(
        phone: MainlandChinaPhone,
        verificationCode: String,
        device: InstallDeviceIdentity,
    ): AuthGatewayResult<AccountCredentialEnvelope> = AuthGatewayResult.Success(requireNotNull(smsLoginCredential))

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
