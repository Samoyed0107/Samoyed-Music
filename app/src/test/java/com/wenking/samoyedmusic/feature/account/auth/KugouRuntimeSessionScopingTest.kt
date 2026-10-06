package com.wenking.samoyedmusic.feature.account.auth

import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Assert.assertThrows
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class KugouRuntimeSessionScopingTest {
    @Test
    fun generationAuthorities_areNamespaceQualifiedAndRejectCrossNamespaceTokens() {
        val standard = SessionGenerationAuthority(namespace = KugouSessionNamespace.STANDARD)
        val lite = SessionGenerationAuthority(namespace = KugouSessionNamespace.LITE)

        val standardToken = standard.advance()
        val liteToken = lite.advance()

        assertEquals(KugouSessionNamespace.STANDARD, standardToken.namespace)
        assertEquals(KugouSessionNamespace.LITE, liteToken.namespace)
        assertTrue(standard.isCurrent(standardToken))
        assertTrue(lite.isCurrent(liteToken))
        assertFalse(standard.isCurrent(liteToken))
        assertFalse(lite.isCurrent(standardToken))
    }

    @Test
    fun generationAuthorities_advanceIndependentlyAndConcurrently() {
        val standard = SessionGenerationAuthority(namespace = KugouSessionNamespace.STANDARD)
        val lite = SessionGenerationAuthority(namespace = KugouSessionNamespace.LITE)
        val start = CountDownLatch(1)
        val pool = Executors.newFixedThreadPool(2)

        try {
            val standardWork = pool.submit {
                assertTrue(start.await(3, TimeUnit.SECONDS))
                repeat(500) { standard.advance() }
            }
            val liteWork = pool.submit {
                assertTrue(start.await(3, TimeUnit.SECONDS))
                repeat(300) { lite.advance() }
            }
            start.countDown()
            standardWork.get(3, TimeUnit.SECONDS)
            liteWork.get(3, TimeUnit.SECONDS)
        } finally {
            pool.shutdownNow()
        }

        assertEquals(500L, standard.current().value)
        assertEquals(300L, lite.current().value)
        assertEquals(KugouSessionNamespace.STANDARD, standard.current().namespace)
        assertEquals(KugouSessionNamespace.LITE, lite.current().namespace)
    }

    @Test
    fun registry_returnsStableDistinctRuntimeScopes() {
        val standard = KugouRuntimeSessionScope.loggedOut(KugouSessionNamespace.STANDARD)
        val lite = KugouRuntimeSessionScope.loggedOut(KugouSessionNamespace.LITE)
        val registry = KugouRuntimeSessionRegistry(standard, lite)

        assertSame(standard, registry.scope(KugouSessionNamespace.STANDARD))
        assertSame(standard, registry.scope(KugouSessionNamespace.STANDARD))
        assertSame(lite, registry.scope(KugouSessionNamespace.LITE))
        assertNotSame(standard, lite)
        assertEquals(KugouSessionNamespace.STANDARD, standard.namespace)
        assertEquals(KugouSessionNamespace.LITE, lite.namespace)
        assertNotSame(standard.generationAuthority, lite.generationAuthority)
    }

    @Test
    fun loggedOutLiteRuntimeScope_doesNotImplyProductionLiteAuthentication() {
        val lite = KugouRuntimeSessionScope.loggedOut(KugouSessionNamespace.LITE)

        assertEquals(ProductionAuthState.LoggedOut, lite.state.value)
        assertNull(lite.authRuntime)
        assertNull(lite.authenticatedRequestContext)
    }

    @Test
    fun defaultProductionControllerCompatibility_isExplicitlyStandardScoped() {
        val controller = controller(
            KugouSessionNamespace.STANDARD,
            MemoryNamespacedCredentialStore(),
            TestGateway(),
        )

        assertEquals(KugouSessionNamespace.STANDARD, controller.sessionNamespace)
        assertEquals(KugouSessionNamespace.STANDARD, controller.sessionGeneration.namespace)
    }

    @Test
    fun sharedNamespacedStore_controllersRestoreOnlyTheirOwnCredentials() = runTest {
        val standardCredential = credential(KugouSessionNamespace.STANDARD, uid = "same-user", version = 7)
        val liteCredential = credential(KugouSessionNamespace.LITE, uid = "same-user", version = 3)
        val store = MemoryNamespacedCredentialStore(
            mapOf(
                KugouSessionNamespace.STANDARD to standardCredential,
                KugouSessionNamespace.LITE to liteCredential,
            ),
        )
        val standard = controller(KugouSessionNamespace.STANDARD, store, TestGateway())
        val lite = controller(KugouSessionNamespace.LITE, store, TestGateway())

        standard.restore()
        lite.restore()

        val standardContext = (standard.state as ProductionAuthState.LoggedIn).context
        val liteContext = (lite.state as ProductionAuthState.LoggedIn).context
        assertEquals(KugouSessionNamespace.STANDARD, standardContext.sessionNamespace)
        assertEquals(KugouSessionNamespace.LITE, liteContext.sessionNamespace)
        assertEquals(standardCredential, store.load(KugouSessionNamespace.STANDARD))
        assertEquals(liteCredential, store.load(KugouSessionNamespace.LITE))
    }

    @Test
    fun standardLogout_invalidatesOnlyStandardRuntimeAndCredential() = runTest {
        val standardCredential = credential(KugouSessionNamespace.STANDARD, version = 7)
        val liteCredential = credential(KugouSessionNamespace.LITE, version = 3)
        val store = MemoryNamespacedCredentialStore(
            mapOf(
                KugouSessionNamespace.STANDARD to standardCredential,
                KugouSessionNamespace.LITE to liteCredential,
            ),
        )
        val standard = controller(KugouSessionNamespace.STANDARD, store, TestGateway())
        val lite = controller(KugouSessionNamespace.LITE, store, TestGateway())
        standard.restore()
        lite.restore()
        val liteGeneration = lite.sessionGeneration
        val liteState = lite.state

        standard.logout()

        assertEquals(ProductionAuthState.LoggedOut, standard.state)
        assertNull(store.load(KugouSessionNamespace.STANDARD))
        assertEquals(liteCredential, store.load(KugouSessionNamespace.LITE))
        assertEquals(liteGeneration, lite.sessionGeneration)
        assertEquals(liteState, lite.state)
    }

    @Test
    fun syntheticLiteLogout_invalidatesOnlyLiteRuntimeAndCredential() = runTest {
        val standardCredential = credential(KugouSessionNamespace.STANDARD, version = 7)
        val liteCredential = credential(KugouSessionNamespace.LITE, version = 3)
        val store = MemoryNamespacedCredentialStore(
            mapOf(
                KugouSessionNamespace.STANDARD to standardCredential,
                KugouSessionNamespace.LITE to liteCredential,
            ),
        )
        val standard = controller(KugouSessionNamespace.STANDARD, store, TestGateway())
        val lite = controller(KugouSessionNamespace.LITE, store, TestGateway())
        standard.restore()
        lite.restore()
        val standardGeneration = standard.sessionGeneration
        val standardState = standard.state

        lite.logout()

        assertEquals(ProductionAuthState.LoggedOut, lite.state)
        assertNull(store.load(KugouSessionNamespace.LITE))
        assertEquals(standardCredential, store.load(KugouSessionNamespace.STANDARD))
        assertEquals(standardGeneration, standard.sessionGeneration)
        assertEquals(standardState, standard.state)
    }

    @Test
    fun standardLogin_writesStandardOnlyAndDoesNotBorrowLiteCredential() = runTest {
        val liteCredential = credential(KugouSessionNamespace.LITE, version = 3)
        val standardCredential = credential(KugouSessionNamespace.STANDARD, version = 8)
        val store = MemoryNamespacedCredentialStore(
            mapOf(KugouSessionNamespace.LITE to liteCredential),
        )
        val standard = controller(
            KugouSessionNamespace.STANDARD,
            store,
            TestGateway(loginCredential = standardCredential),
        )

        val result = standard.loginBySms(
            requireNotNull(MainlandChinaPhone.parse("13800138000")),
            "123456",
        )

        assertTrue(result is AuthGatewayResult.Success)
        assertEquals(standardCredential, store.load(KugouSessionNamespace.STANDARD))
        assertEquals(liteCredential, store.load(KugouSessionNamespace.LITE))
        assertEquals(
            KugouSessionNamespace.STANDARD,
            (standard.state as ProductionAuthState.LoggedIn).context.sessionNamespace,
        )
    }

    @Test
    fun standardProviderInvalidation_doesNotMutateSyntheticLiteScope() = runTest {
        val standardCredential = credential(KugouSessionNamespace.STANDARD, version = 7)
        val liteCredential = credential(KugouSessionNamespace.LITE, version = 3)
        val store = MemoryNamespacedCredentialStore(
            mapOf(
                KugouSessionNamespace.STANDARD to standardCredential,
                KugouSessionNamespace.LITE to liteCredential,
            ),
        )
        val standard = controller(KugouSessionNamespace.STANDARD, store, TestGateway())
        val lite = controller(KugouSessionNamespace.LITE, store, TestGateway())
        standard.restore()
        lite.restore()
        val liteGeneration = lite.sessionGeneration
        val liteState = lite.state

        standard.invalidateProviderSession(ProviderSessionInvalidation.Revoked)

        assertNull(store.load(KugouSessionNamespace.STANDARD))
        assertEquals(liteCredential, store.load(KugouSessionNamespace.LITE))
        assertEquals(liteGeneration, lite.sessionGeneration)
        assertEquals(liteState, lite.state)
        assertTrue(standard.state is ProductionAuthState.ReAuthRequired)
    }

    @Test
    fun standardValidationFailure_doesNotMutateSyntheticLiteScope() = runTest {
        val standardCredential = credential(KugouSessionNamespace.STANDARD, version = 7)
        val liteCredential = credential(KugouSessionNamespace.LITE, version = 3)
        val store = MemoryNamespacedCredentialStore(
            mapOf(
                KugouSessionNamespace.STANDARD to standardCredential,
                KugouSessionNamespace.LITE to liteCredential,
            ),
        )
        val standard = controller(
            KugouSessionNamespace.STANDARD,
            store,
            TestGateway(validationFailure = AuthFailure.InvalidCredentials),
        )
        val lite = controller(KugouSessionNamespace.LITE, store, TestGateway())
        lite.restore()
        val liteGeneration = lite.sessionGeneration
        val liteState = lite.state

        standard.restore()

        assertNull(store.load(KugouSessionNamespace.STANDARD))
        assertEquals(liteCredential, store.load(KugouSessionNamespace.LITE))
        assertEquals(liteGeneration, lite.sessionGeneration)
        assertEquals(liteState, lite.state)
        assertTrue(standard.state is ProductionAuthState.ReAuthRequired)
    }

    @Test
    fun durableCredentials_areNeverBorrowedAcrossNamespaces() {
        val liteCredential = credential(KugouSessionNamespace.LITE, version = 3)
        val liteOnly = MemoryNamespacedCredentialStore(
            mapOf(KugouSessionNamespace.LITE to liteCredential),
        )
        val standard = controller(KugouSessionNamespace.STANDARD, liteOnly, TestGateway())
        assertEquals(ProductionAuthState.LoggedOut, standard.initialRuntimeSnapshot().state)
        assertEquals(liteCredential, liteOnly.load(KugouSessionNamespace.LITE))

        val standardCredential = credential(KugouSessionNamespace.STANDARD, version = 7)
        val standardOnly = MemoryNamespacedCredentialStore(
            mapOf(KugouSessionNamespace.STANDARD to standardCredential),
        )
        val lite = controller(KugouSessionNamespace.LITE, standardOnly, TestGateway())
        assertEquals(ProductionAuthState.LoggedOut, lite.initialRuntimeSnapshot().state)
        assertEquals(standardCredential, standardOnly.load(KugouSessionNamespace.STANDARD))
    }

    @Test
    fun liteController_rejectsLegacySingleSlotCredentialStore() {
        val legacyStore = object : AccountCredentialStore {
            private var value: AccountCredentialEnvelope? =
                credential(KugouSessionNamespace.STANDARD, version = 1)

            override fun load(): AccountCredentialEnvelope? = value

            override fun replace(envelope: AccountCredentialEnvelope) {
                value = envelope
            }

            override fun clear() {
                value = null
            }
        }

        assertThrows(IllegalArgumentException::class.java) {
            controller(KugouSessionNamespace.LITE, legacyStore, TestGateway())
        }
    }

    @Test
    fun sameUidAndSameNumericGeneration_areNotCurrentAcrossNamespaces() = runTest {
        val uid = "same-user"
        val store = MemoryNamespacedCredentialStore(
            mapOf(
                KugouSessionNamespace.STANDARD to credential(KugouSessionNamespace.STANDARD, uid, 1),
                KugouSessionNamespace.LITE to credential(KugouSessionNamespace.LITE, uid, 1),
            ),
        )
        val standardRuntime = ProductionAuthRuntime(
            controller(KugouSessionNamespace.STANDARD, store, TestGateway()),
            this,
        )
        val liteRuntime = ProductionAuthRuntime(
            controller(KugouSessionNamespace.LITE, store, TestGateway()),
            this,
        )
        advanceUntilIdle()
        val standardContext = requireNotNull(standardRuntime.authenticatedRequestContext)
        val liteContext = requireNotNull(liteRuntime.authenticatedRequestContext)

        assertEquals(standardContext.sessionGeneration.value, liteContext.sessionGeneration.value)
        assertFalse(standardRuntime.isCurrent(liteContext))
        assertFalse(liteRuntime.isCurrent(standardContext))
        assertTrue(standardRuntime.isCurrent(standardContext))
        assertTrue(liteRuntime.isCurrent(liteContext))
    }

    @Test
    fun runtimeReconstruction_sameNamespaceSameUidAndNumericGeneration_rejectsPriorContext() = runTest {
        val store = MemoryNamespacedCredentialStore(
            mapOf(
                KugouSessionNamespace.STANDARD to
                    credential(KugouSessionNamespace.STANDARD, uid = "same-user", version = 1),
            ),
        )
        val firstRuntime = ProductionAuthRuntime(
            controller(KugouSessionNamespace.STANDARD, store, TestGateway()),
            this,
        )
        advanceUntilIdle()
        val firstContext = requireNotNull(firstRuntime.authenticatedRequestContext)

        val reconstructedRuntime = ProductionAuthRuntime(
            controller(KugouSessionNamespace.STANDARD, store, TestGateway()),
            this,
        )
        advanceUntilIdle()
        val reconstructedContext = requireNotNull(reconstructedRuntime.authenticatedRequestContext)

        assertEquals(firstContext.accountIdentity, reconstructedContext.accountIdentity)
        assertEquals(firstContext.sessionGeneration.value, reconstructedContext.sessionGeneration.value)
        assertEquals(firstContext.sessionNamespace, reconstructedContext.sessionNamespace)
        assertFalse(reconstructedRuntime.isCurrent(firstContext))
        assertTrue(reconstructedRuntime.isCurrent(reconstructedContext))
    }

    @Test
    fun staleResultFencing_isIndependentAcrossStandardAndSyntheticLite() = runTest {
        val store = MemoryNamespacedCredentialStore(
            mapOf(
                KugouSessionNamespace.STANDARD to credential(KugouSessionNamespace.STANDARD, version = 7),
                KugouSessionNamespace.LITE to credential(KugouSessionNamespace.LITE, version = 3),
            ),
        )
        val standardRuntime = ProductionAuthRuntime(
            controller(KugouSessionNamespace.STANDARD, store, TestGateway()),
            this,
        )
        val liteRuntime = ProductionAuthRuntime(
            controller(KugouSessionNamespace.LITE, store, TestGateway()),
            this,
        )
        advanceUntilIdle()
        val standardContext = requireNotNull(standardRuntime.authenticatedRequestContext)
        val liteContext = requireNotNull(liteRuntime.authenticatedRequestContext)
        val request = AuthenticatedRequest(AuthenticatedRequestPurpose("3r-test"), "/offline")

        standardRuntime.logout()

        assertEquals(
            AUTHENTICATED_RESPONSE_STALE_SESSION_STATUS,
            standardContext.executor.execute(request).statusCode,
        )
        assertEquals(200, liteContext.executor.execute(request).statusCode)
        assertTrue(liteRuntime.isCurrent(liteContext))
    }

    private fun controller(
        namespace: KugouSessionNamespace,
        store: AccountCredentialStore,
        gateway: TestGateway,
    ): ProductionAuthController = ProductionAuthController(
        installIdentityOwner = InstallDeviceIdentityOwner(
            TestInstallStore(testDevice()),
            InstallDeviceIdentityFactory(
                randomId = sequenceOf("install", "seed", "uuid").iterator()::next,
                deviceCode = { "android-test" },
                midFromProviderSeed = { "mid" },
            ),
        ),
        credentialStore = store,
        gateway = gateway,
        secureSessionValidator = gateway,
        generationAuthority = SessionGenerationAuthority(namespace = namespace),
    )

    private fun credential(
        namespace: KugouSessionNamespace,
        uid: String = "user-42",
        version: Long,
    ): AccountCredentialEnvelope = AccountCredentialEnvelope(
        accountIdentity = AccountIdentity(AccountProvider.KUGOU, uid),
        token = "fixture-${namespace.storageToken}-$version",
        protocolProfile = if (namespace == KugouSessionNamespace.STANDARD) {
            "kugou-standard-android"
        } else {
            "synthetic-lite-test-profile"
        },
        credentialVersion = version,
    )

    private fun testDevice(): InstallDeviceIdentity = InstallDeviceIdentity(
        installationId = "install",
        providerSeed = "seed",
        mid = "mid",
        uuid = "uuid",
        deviceCode = "android-test",
        dfid = "dfid-test",
    )

    private class MemoryNamespacedCredentialStore(
        initial: Map<KugouSessionNamespace, AccountCredentialEnvelope> = emptyMap(),
    ) : NamespacedAccountCredentialStore {
        private val values = initial.toMutableMap()

        @Synchronized
        override fun load(namespace: KugouSessionNamespace): AccountCredentialEnvelope? = values[namespace]

        @Synchronized
        override fun replace(namespace: KugouSessionNamespace, envelope: AccountCredentialEnvelope) {
            values[namespace] = envelope
        }

        @Synchronized
        override fun clear(namespace: KugouSessionNamespace) {
            values.remove(namespace)
        }

        @Synchronized
        override fun snapshot(): Map<KugouSessionNamespace, AccountCredentialEnvelope> = values.toMap()
    }

    private class TestInstallStore(initial: InstallDeviceIdentity) : InstallDeviceIdentityStore {
        private var value: InstallDeviceIdentity? = initial
        override fun load(): InstallDeviceIdentity? = value
        override fun replace(identity: InstallDeviceIdentity) { value = identity }
    }

    private class TestGateway(
        private val loginCredential: AccountCredentialEnvelope? = null,
        private val validationFailure: AuthFailure? = null,
    ) : AuthProviderGateway, SecureSessionValidator {
        override val isConfiguredByEvidence: Boolean = true

        override suspend fun validate(
            credential: AccountCredentialEnvelope,
            device: InstallDeviceIdentity,
        ): AuthGatewayResult<AccountCredentialEnvelope> =
            validationFailure?.let { AuthGatewayResult.Failure(it) }
                ?: AuthGatewayResult.Success(credential)

        override suspend fun registerDevice(
            device: InstallDeviceIdentity,
            credential: AccountCredentialEnvelope?,
        ): AuthGatewayResult<DeviceRegistrationResult> =
            AuthGatewayResult.Success(DeviceRegistrationResult(requireNotNull(device.dfid)))

        override suspend fun createQrChallenge(device: InstallDeviceIdentity): AuthGatewayResult<QrLoginChallenge> =
            error("Unused in runtime session scoping tests.")

        override suspend fun pollQrChallenge(
            challenge: QrLoginChallenge,
            device: InstallDeviceIdentity,
        ): AuthGatewayResult<QrPollResult> = error("Unused in runtime session scoping tests.")

        override suspend fun sendSmsCode(
            phone: MainlandChinaPhone,
            device: InstallDeviceIdentity,
        ): AuthGatewayResult<SmsSendReceipt> = AuthGatewayResult.Success(SmsSendReceipt())

        override suspend fun loginBySms(
            phone: MainlandChinaPhone,
            verificationCode: String,
            device: InstallDeviceIdentity,
        ): AuthGatewayResult<AccountCredentialEnvelope> =
            AuthGatewayResult.Success(requireNotNull(loginCredential))

        override fun authenticatedExecutor(
            credential: AccountCredentialEnvelope,
            device: InstallDeviceIdentity,
        ): AuthenticatedRequestExecutor = AuthenticatedRequestExecutor {
            AuthenticatedResponse(200, "synthetic-3r-ok")
        }
    }
}
