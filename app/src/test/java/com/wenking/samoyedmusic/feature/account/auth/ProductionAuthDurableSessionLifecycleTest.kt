package com.wenking.samoyedmusic.feature.account.auth

import com.wenking.samoyedmusic.data.remote.kugou.auth.LITE_CREDENTIAL_PROFILE
import java.io.FileNotFoundException
import java.util.concurrent.atomic.AtomicReference
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class ProductionAuthDurableSessionLifecycleTest {
    private val identity = AccountIdentity(AccountProvider.KUGOU, "42")
    private val credential = AccountCredentialEnvelope(identity, "durable-token", credentialVersion = 1)

    @Test
    fun restoreWithMissingDfid_registersBeforeValidationAndExecutor_andPublishesFinalDevice() = runTest {
        val credentialStore = SharedCredentialStore(credential)
        val installStore = SharedInstallStore(testDevice(dfid = null))
        val events = mutableListOf<String>()
        val gateway = LifecycleGateway(events = events, registrationDfid = "dfid-X")
        val validator = RecordingValidator(events)
        val controller = controller(credentialStore, installStore, gateway, validator)

        controller.restore()

        val loggedIn = controller.state as ProductionAuthState.LoggedIn
        assertEquals(listOf("register:null", "validate:dfid-X", "executor:dfid-X"), events)
        assertEquals("dfid-X", installStore.load()?.dfid)
        assertEquals("dfid-X", loggedIn.context.deviceContext.dfid)
        assertEquals("dfid-X", gateway.executorDevice?.dfid)
    }

    @Test
    fun restoreWithExistingDfid_skipsRegistration_andUsesExistingDeviceEverywhere() = runTest {
        val credentialStore = SharedCredentialStore(credential)
        val installStore = SharedInstallStore(testDevice(dfid = "existing-dfid"))
        val events = mutableListOf<String>()
        val gateway = LifecycleGateway(events = events, registrationDfid = "must-not-register")
        val controller = controller(credentialStore, installStore, gateway, RecordingValidator(events))

        controller.restore()

        assertEquals(listOf("validate:existing-dfid", "executor:existing-dfid"), events)
        assertEquals("existing-dfid", (controller.state as ProductionAuthState.LoggedIn).context.deviceContext.dfid)
        assertEquals(0, gateway.registrationCalls)
    }

    @Test
    fun smsLogin_registersMissingDfidBeforeExecutorPublication() = runTest {
        val credentialStore = SharedCredentialStore()
        val installStore = SharedInstallStore(testDevice(dfid = null))
        val events = mutableListOf<String>()
        val gateway = LifecycleGateway(events = events, registrationDfid = "sms-dfid", loginCredential = credential)
        val controller = controller(credentialStore, installStore, gateway, RecordingValidator(events))

        val result = controller.loginBySms(requireNotNull(MainlandChinaPhone.parse("13800138000")), "123456")

        assertEquals(AuthGatewayResult.Success(credential), result)
        assertEquals(listOf("login:null", "register:null", "executor:sms-dfid"), events)
        assertEquals("sms-dfid", (controller.state as ProductionAuthState.LoggedIn).context.deviceContext.dfid)
        assertEquals(credential, credentialStore.load())
    }

    @Test
    fun lite11590SmsPolicy_allowsStableNoDfidIdentityWithoutProviderRegistration() = runTest {
        val liteCredential = AccountCredentialEnvelope(
            identity,
            "fixture-lite-credential",
            protocolProfile = LITE_CREDENTIAL_PROFILE,
            credentialVersion = 1,
        )
        val credentialStore = SharedCredentialStore()
        val installStore = SharedInstallStore(testDevice(dfid = null))
        val events = mutableListOf<String>()
        val gateway = LifecycleGateway(
            events = events,
            registrationFailure = AuthFailure.SecureValidationUnavailable,
            loginCredential = liteCredential,
        )
        val controller = controller(
            credentialStore,
            installStore,
            gateway,
            RecordingValidator(events),
            deviceRegistrationPolicy = liteSms11590Policy(),
        )

        val result = controller.loginBySms(requireNotNull(MainlandChinaPhone.parse("13800138000")), "123456")

        assertEquals(AuthGatewayResult.Success(liteCredential), result)
        assertEquals(listOf("login:null", "executor:null"), events)
        assertEquals(0, gateway.registrationCalls)
        assertNull((controller.state as ProductionAuthState.LoggedIn).context.deviceContext.dfid)
        assertEquals(liteCredential, credentialStore.load())
    }

    @Test
    fun lite11590RestorePolicy_skipsRegistrationButStillRequiresSecureValidation() = runTest {
        val liteCredential = AccountCredentialEnvelope(
            identity,
            "fixture-lite-restore",
            protocolProfile = LITE_CREDENTIAL_PROFILE,
            credentialVersion = 3,
        )
        val credentialStore = SharedCredentialStore(liteCredential)
        val events = mutableListOf<String>()
        val gateway = LifecycleGateway(
            events = events,
            registrationFailure = AuthFailure.SecureValidationUnavailable,
        )
        val validator = RecordingValidator(events)
        val controller = controller(
            credentialStore,
            SharedInstallStore(testDevice(dfid = null)),
            gateway,
            validator,
            deviceRegistrationPolicy = liteSms11590Policy(),
        )

        controller.restore()

        assertEquals(listOf("validate:null", "executor:null"), events)
        assertEquals(1, validator.calls)
        assertEquals(0, gateway.registrationCalls)
        assertTrue(controller.state is ProductionAuthState.LoggedIn)
    }

    @Test
    fun smsLoginTransientRegistrationFailure_preservesNewCredential_withoutPublishingExecutor() = runTest {
        val credentialStore = SharedCredentialStore()
        val installStore = SharedInstallStore(testDevice(dfid = null))
        val events = mutableListOf<String>()
        val gateway = LifecycleGateway(
            events = events,
            registrationFailure = AuthFailure.Timeout,
            loginCredential = credential,
        )
        val controller = controller(credentialStore, installStore, gateway, RecordingValidator(events))

        val result = controller.loginBySms(requireNotNull(MainlandChinaPhone.parse("13800138000")), "123456")

        assertEquals(AuthGatewayResult.Failure(AuthFailure.Timeout), result)
        assertEquals(listOf("login:null", "register:null"), events)
        val unavailable = controller.state as ProductionAuthState.ValidationUnavailable
        assertEquals(AuthFailure.Timeout, unavailable.error)
        assertEquals(credential, credentialStore.load())
        assertNull(installStore.load()?.dfid)
        assertNull(gateway.executorDevice)
    }

    @Test
    fun qrAuthorization_registersMissingDfidBeforeExecutorPublication() = runTest {
        val credentialStore = SharedCredentialStore()
        val installStore = SharedInstallStore(testDevice(dfid = null))
        val events = mutableListOf<String>()
        val gateway = LifecycleGateway(events = events, registrationDfid = "qr-dfid", qrCredential = credential)
        val controller = controller(credentialStore, installStore, gateway, RecordingValidator(events))
        val challenge = (controller.createQrChallenge() as AuthGatewayResult.Success).value

        val result = controller.pollQrChallenge(challenge)

        assertTrue(result is AuthGatewayResult.Success)
        assertEquals(listOf("qr-create:null", "qr-poll:null", "register:null", "executor:qr-dfid"), events)
        assertEquals("qr-dfid", (controller.state as ProductionAuthState.LoggedIn).context.deviceContext.dfid)
    }

    @Test
    fun lite11590Policy_doesNotBypassQrRegistration() = runTest {
        val liteCredential = AccountCredentialEnvelope(
            identity,
            "fixture-lite-qr",
            protocolProfile = LITE_CREDENTIAL_PROFILE,
            credentialVersion = 4,
        )
        val events = mutableListOf<String>()
        val gateway = LifecycleGateway(
            events = events,
            registrationDfid = "qr-still-registers",
            qrCredential = liteCredential,
        )
        val controller = controller(
            SharedCredentialStore(),
            SharedInstallStore(testDevice(dfid = null)),
            gateway,
            RecordingValidator(events),
            deviceRegistrationPolicy = liteSms11590Policy(),
        )
        val challenge = (controller.createQrChallenge() as AuthGatewayResult.Success).value

        controller.pollQrChallenge(challenge)

        assertEquals(1, gateway.registrationCalls)
        assertTrue(events.contains("register:null"))
        assertEquals(
            "qr-still-registers",
            (controller.state as ProductionAuthState.LoggedIn).context.deviceContext.dfid,
        )
    }

    @Test
    fun revokedSmsAttemptAtCommitBoundary_cannotPersistOrPublishOldCredential() = runTest {
        val credentialStore = SharedCredentialStore()
        lateinit var controller: ProductionAuthController
        controller = controller(
            credentialStore,
            SharedInstallStore(testDevice(dfid = "existing-dfid")),
            LifecycleGateway(loginCredential = credential),
            RecordingValidator(),
            commitProbe = AuthCommitProbe { kind, _ ->
                if (kind == AuthCommitKind.NewLogin) controller.cancelSmsAttempt()
            },
        )

        val result = controller.loginBySms(requireNotNull(MainlandChinaPhone.parse("13800138000")), "123456")

        assertEquals(AuthGatewayResult.Failure(AuthFailure.ChallengeExpired), result)
        assertNull(credentialStore.load())
        assertFalse(controller.state is ProductionAuthState.LoggedIn)
    }

    @Test
    fun qrAuthorizationTransientRegistrationFailure_preservesNewCredentialInDurableStore() = runTest {
        val newlyAuthorized = AccountCredentialEnvelope(identity, "new-qr-token", credentialVersion = 9)
        val credentialStore = SharedCredentialStore()
        val installStore = SharedInstallStore(testDevice(dfid = null))
        val events = mutableListOf<String>()
        val gateway = LifecycleGateway(events = events, registrationFailure = AuthFailure.Network, qrCredential = newlyAuthorized)
        val controller = controller(credentialStore, installStore, gateway, RecordingValidator(events))
        val challenge = (controller.createQrChallenge() as AuthGatewayResult.Success).value

        val result = controller.pollQrChallenge(challenge)

        assertEquals(AuthGatewayResult.Failure(AuthFailure.Network), result)
        assertEquals(listOf("qr-create:null", "qr-poll:null", "register:null"), events)
        assertEquals(1, gateway.registrationCalls)
        assertTrue(controller.state !is ProductionAuthState.LoggedIn)
        assertEquals(AuthFailure.Network, (controller.state as ProductionAuthState.ValidationUnavailable).error)
        assertNull(gateway.executorDevice)
        assertNull(installStore.load()?.dfid)
        val recovered = requireNotNull(credentialStore.load())
        assertEquals(newlyAuthorized.accountIdentity, recovered.accountIdentity)
        assertEquals(newlyAuthorized.token, recovered.token)
        assertEquals(newlyAuthorized.protocolProfile, recovered.protocolProfile)
        assertEquals(newlyAuthorized.credentialVersion, recovered.credentialVersion)

        val subsequent = this@ProductionAuthDurableSessionLifecycleTest.controller(
            credentialStore, installStore, LifecycleGateway(registrationFailure = AuthFailure.Timeout), RecordingValidator(),
        )
        subsequent.restore()
        assertEquals(AuthFailure.Timeout, (subsequent.state as ProductionAuthState.ValidationUnavailable).error)
        assertEquals(newlyAuthorized, credentialStore.load())
    }

    @Test
    fun transientRegistrationFailureOnRestore_preservesCredentialAndDoesNotPublishSession() = runTest {
        val credentialStore = SharedCredentialStore(credential)
        val installStore = SharedInstallStore(testDevice(dfid = null))
        val events = mutableListOf<String>()
        val gateway = LifecycleGateway(events = events, registrationFailure = AuthFailure.Network)
        val validator = RecordingValidator(events)
        val controller = controller(credentialStore, installStore, gateway, validator)

        controller.restore()

        val unavailable = controller.state as ProductionAuthState.ValidationUnavailable
        assertEquals(AuthFailure.Network, unavailable.error)
        assertEquals(credential, credentialStore.load())
        assertNull(installStore.load()?.dfid)
        assertEquals(0, validator.calls)
        assertNull(gateway.executorDevice)
    }

    @Test
    fun registrationSessionExpiredSignalWithoutIndependentInvalidationEvidence_preservesCredential() = runTest {
        val credentialStore = SharedCredentialStore(credential)
        val installStore = SharedInstallStore(testDevice(dfid = null))
        val gateway = LifecycleGateway(registrationFailure = AuthFailure.SessionExpired)
        val validator = RecordingValidator()
        val controller = controller(credentialStore, installStore, gateway, validator)

        controller.restore()

        val unavailable = controller.state as ProductionAuthState.ValidationUnavailable
        assertEquals(AuthFailure.SessionExpired, unavailable.error)
        assertEquals(credential, credentialStore.load())
        assertEquals(0, validator.calls)
        assertNull(gateway.executorDevice)
    }

    @Test
    fun newControllerUsingSameDurableStores_restoresUsableContextWithFreshProcessGeneration() = runTest {
        val credentialStore = SharedCredentialStore()
        val installStore = SharedInstallStore(testDevice(dfid = "durable-dfid"))
        val firstGateway = LifecycleGateway(loginCredential = credential)
        val first = controller(credentialStore, installStore, firstGateway, RecordingValidator())
        first.loginBySms(requireNotNull(MainlandChinaPhone.parse("13800138000")), "123456")
        assertTrue(first.sessionGeneration.value > 0L)

        val secondGateway = LifecycleGateway()
        val second = controller(credentialStore, installStore, secondGateway, RecordingValidator())
        assertEquals(0L, second.sessionGeneration.value)

        second.restore()

        val restored = second.state as ProductionAuthState.LoggedIn
        assertTrue(restored.context.sessionGeneration.value > 0L)
        assertEquals(identity, restored.context.accountIdentity)
        assertEquals("durable-dfid", restored.context.deviceContext.dfid)
        assertEquals(200, restored.context.executor.execute(testRequest()).statusCode)
    }

    @Test
    fun explicitLogout_removesCredential_soSubsequentControllerIsLoggedOut() = runTest {
        val credentialStore = SharedCredentialStore()
        val installStore = SharedInstallStore(testDevice(dfid = "durable-dfid"))
        val first = controller(
            credentialStore,
            installStore,
            LifecycleGateway(loginCredential = credential),
            RecordingValidator(),
        )
        first.loginBySms(requireNotNull(MainlandChinaPhone.parse("13800138000")), "123456")

        first.logout()
        val second = controller(credentialStore, installStore, LifecycleGateway(), RecordingValidator())
        second.restore()

        assertNull(credentialStore.load())
        assertSame(ProductionAuthState.LoggedOut, second.state)
    }

    @Test
    fun restoreCredentialStoreFailure_doesNotPublishALegitimateLoggedOutTransition() = runTest {
        val credentialStore = object : AccountCredentialStore {
            override fun load(): AccountCredentialEnvelope? =
                throw CredentialStoreReadException("Credential store could not be read.")

            override fun replace(envelope: AccountCredentialEnvelope) = Unit
            override fun clear() = Unit
        }
        val controller = controller(
            credentialStore,
            SharedInstallStore(testDevice(dfid = "durable-dfid")),
            LifecycleGateway(),
            RecordingValidator(),
        )
        val before = controller.currentSnapshot()

        val failure = runCatching { controller.restore() }.exceptionOrNull()

        assertTrue(failure is CredentialStoreReadException)
        val after = controller.currentSnapshot()
        assertEquals(before.revision, after.revision)
        assertSame(ProductionAuthState.LoggedOut, after.state)
    }

    @Test
    fun restoreDisappearingCredentialReadFailure_doesNotPublishLegitimateLoggedOut() = runTest {
        var observedPresentBeforeRead = false
        var subsequentExistsObservation: Boolean? = null
        val credentialStore = object : AccountCredentialStore {
            override fun load(): AccountCredentialEnvelope? {
                observedPresentBeforeRead = true
                try {
                    throw FileNotFoundException("synthetic disappearing credential read")
                } catch (_: FileNotFoundException) {
                    subsequentExistsObservation = false
                    throw CredentialStoreReadException("Credential store could not be read.")
                }
            }

            override fun replace(envelope: AccountCredentialEnvelope) = Unit
            override fun clear() = Unit
        }
        val controller = controller(
            credentialStore,
            SharedInstallStore(testDevice(dfid = "durable-dfid")),
            LifecycleGateway(),
            RecordingValidator(),
        )
        val before = controller.currentSnapshot()

        val failure = runCatching { controller.restore() }.exceptionOrNull()

        assertTrue(failure is CredentialStoreReadException)
        assertTrue(observedPresentBeforeRead)
        assertFalse(requireNotNull(subsequentExistsObservation))
        val after = controller.currentSnapshot()
        assertEquals(before.revision, after.revision)
        assertSame(ProductionAuthState.LoggedOut, after.state)
    }

    private fun controller(
        credentialStore: AccountCredentialStore,
        installStore: InstallDeviceIdentityStore,
        gateway: AuthProviderGateway,
        validator: SecureSessionValidator,
        deviceRegistrationPolicy: AuthDeviceRegistrationPolicy =
            AuthDeviceRegistrationPolicy.RequireProviderRegistration,
        commitProbe: AuthCommitProbe = AuthCommitProbe.None,
    ): ProductionAuthController = ProductionAuthController(
        installIdentityOwner = InstallDeviceIdentityOwner(
            installStore,
            InstallDeviceIdentityFactory(
                randomId = sequenceOf("install-generated", "seed-generated", "uuid-generated").iterator()::next,
                deviceCode = { "android-test" },
                midFromProviderSeed = { "mid-generated" },
            ),
        ),
        credentialStore = credentialStore,
        gateway = gateway,
        secureSessionValidator = validator,
        deviceRegistrationPolicy = deviceRegistrationPolicy,
        commitProbe = commitProbe,
    )

    private fun liteSms11590Policy() = AuthDeviceRegistrationPolicy { use, candidate ->
        candidate?.protocolProfile == LITE_CREDENTIAL_PROFILE &&
            use in setOf(AuthDeviceRegistrationUse.SmsLogin, AuthDeviceRegistrationUse.RestoreValidation)
    }

    private fun testDevice(dfid: String?) = InstallDeviceIdentity(
        installationId = "install",
        providerSeed = "seed",
        mid = "mid",
        uuid = "uuid",
        deviceCode = "android",
        dfid = dfid,
    )

    private fun testRequest() = AuthenticatedRequest(
        backend = com.wenking.samoyedmusic.core.remote.KugouBackend.STANDARD,
        purpose = AuthenticatedRequestPurpose("test"),
        endpoint = "/test",
    )
}

private class SharedCredentialStore(initial: AccountCredentialEnvelope? = null) : AccountCredentialStore {
    private val value = AtomicReference(initial)
    override fun load(): AccountCredentialEnvelope? = value.get()
    override fun replace(envelope: AccountCredentialEnvelope) { value.set(envelope) }
    override fun clear() { value.set(null) }
}

private class SharedInstallStore(initial: InstallDeviceIdentity? = null) : InstallDeviceIdentityStore {
    private val value = AtomicReference(initial)
    override fun load(): InstallDeviceIdentity? = value.get()
    override fun replace(identity: InstallDeviceIdentity) { value.set(identity) }
}

private class RecordingValidator(
    private val events: MutableList<String> = mutableListOf(),
) : SecureSessionValidator {
    override val isConfiguredByEvidence: Boolean = true
    var calls = 0

    override suspend fun validate(
        credential: AccountCredentialEnvelope,
        device: InstallDeviceIdentity,
    ): AuthGatewayResult<AccountCredentialEnvelope> {
        calls += 1
        events += "validate:${device.dfid}"
        return AuthGatewayResult.Success(credential)
    }
}

private class LifecycleGateway(
    private val events: MutableList<String> = mutableListOf(),
    private val registrationDfid: String = "unused-dfid",
    private val registrationFailure: AuthFailure? = null,
    private val loginCredential: AccountCredentialEnvelope? = null,
    private val qrCredential: AccountCredentialEnvelope? = null,
) : AuthProviderGateway {
    var registrationCalls = 0
    var executorDevice: InstallDeviceIdentity? = null

    override suspend fun registerDevice(
        device: InstallDeviceIdentity,
        credential: AccountCredentialEnvelope?,
    ): AuthGatewayResult<DeviceRegistrationResult> {
        registrationCalls += 1
        events += "register:${device.dfid}"
        return registrationFailure?.let { AuthGatewayResult.Failure(it) }
            ?: AuthGatewayResult.Success(DeviceRegistrationResult(registrationDfid))
    }

    override suspend fun createQrChallenge(device: InstallDeviceIdentity): AuthGatewayResult<QrLoginChallenge> {
        events += "qr-create:${device.dfid}"
        return AuthGatewayResult.Success(QrLoginChallenge("qr-key"))
    }

    override suspend fun pollQrChallenge(
        challenge: QrLoginChallenge,
        device: InstallDeviceIdentity,
    ): AuthGatewayResult<QrPollResult> {
        events += "qr-poll:${device.dfid}"
        return AuthGatewayResult.Success(QrPollResult.Authorized(requireNotNull(qrCredential)))
    }

    override suspend fun sendSmsCode(
        phone: MainlandChinaPhone,
        device: InstallDeviceIdentity,
    ): AuthGatewayResult<SmsSendReceipt> = AuthGatewayResult.Success(SmsSendReceipt())

    override suspend fun loginBySms(
        phone: MainlandChinaPhone,
        verificationCode: String,
        device: InstallDeviceIdentity,
    ): AuthGatewayResult<AccountCredentialEnvelope> {
        events += "login:${device.dfid}"
        return AuthGatewayResult.Success(requireNotNull(loginCredential))
    }

    override fun authenticatedExecutor(
        credential: AccountCredentialEnvelope,
        device: InstallDeviceIdentity,
    ): AuthenticatedRequestExecutor {
        events += "executor:${device.dfid}"
        executorDevice = device
        return AuthenticatedRequestExecutor { AuthenticatedResponse(200, "ok") }
    }
}
