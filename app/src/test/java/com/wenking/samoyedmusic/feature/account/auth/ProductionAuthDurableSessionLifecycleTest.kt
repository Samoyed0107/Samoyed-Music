package com.wenking.samoyedmusic.feature.account.auth

import com.wenking.samoyedmusic.data.remote.kugou.auth.LITE_CREDENTIAL_PROFILE
import com.wenking.samoyedmusic.data.remote.kugou.auth.JcaKugouAuthCrypto
import com.wenking.samoyedmusic.data.remote.kugou.auth.KugouAuthRequestFactory
import com.wenking.samoyedmusic.data.remote.kugou.auth.KugouAuthProviderGateway
import com.wenking.samoyedmusic.data.remote.kugou.auth.KugouAuthTransport
import com.wenking.samoyedmusic.data.remote.kugou.auth.KugouAuthHttpResponse
import com.wenking.samoyedmusic.data.remote.kugou.auth.KugouStandardSecureSessionValidator
import com.wenking.samoyedmusic.data.remote.kugou.auth.productionAuthenticatedRequestPolicies
import okhttp3.Request
import java.io.FileNotFoundException
import java.util.concurrent.atomic.AtomicReference
import com.wenking.samoyedmusic.feature.account.login.LoginMode
import com.wenking.samoyedmusic.feature.account.login.ProductionLoginStateOwner
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.launch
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
    fun runtimeSmsCancellationPreventsLateProviderCredentialPublication() = runTest {
        for (action in listOf("current", "phone", "mode", "backend", "logout")) {
            val response = CompletableDeferred<Unit>()
            val entered = CompletableDeferred<Unit>()
            val crypto = JcaKugouAuthCrypto()
            val seen = mutableListOf<Request>()
            val gateway = KugouAuthProviderGateway(
                KugouAuthRequestFactory(crypto), crypto,
                KugouAuthTransport { request ->
                    seen += request
                    entered.complete(Unit)
                    response.await()
                    AuthGatewayResult.Success(KugouAuthHttpResponse(200,
                        """{"status":1,"data":{"userid":"42","token":"durable-token"}}"""))
                },
                authenticatedRequestPolicies = productionAuthenticatedRequestPolicies(),
            )
            val store = SharedCredentialStore()
            val install = SharedInstallStore(testDevice(dfid = null))
            val controller = controller(store, install, gateway, KugouStandardSecureSessionValidator(gateway),
                AuthDeviceRegistrationPolicy.StandardSession)
            val runtime = ProductionAuthRuntime(controller, backgroundScope, restoreOnConstruction = false)
            val ui = ProductionLoginStateOwner(runtime.loginOperations)
            ui.selectMode(LoginMode.Phone)
            ui.updatePhone("13800138000")
            ui.updateVerificationCode("123456")
            val login = launch { ui.submitSmsLogin() }
            entered.await()
            when (action) {
                "phone" -> ui.updatePhone("13900139000")
                "mode" -> ui.selectMode(LoginMode.Qr)
                "backend" -> ui.deactivate()
                "logout" -> runtime.logout()
            }
            response.complete(Unit)
            login.join()
            assertEquals(action, "/v7/login_by_verifycode", seen.single().url.encodedPath)
            assertNull(install.load()?.dfid)
            if (action == "current") {
                assertEquals(credential, store.load())
                assertTrue(runtime.state.value is ProductionAuthState.LoggedIn)
            } else {
                assertNull("Late credential after $action", store.load())
                assertFalse(action, runtime.state.value is ProductionAuthState.LoggedIn)
            }
        }
    }

    @Test
    fun standardPolicy_allowsOnlyTheThreeExistingSessionPaths() {
        val policy = AuthDeviceRegistrationPolicy.StandardSession
        for (use in listOf(AuthDeviceRegistrationUse.SmsLogin, AuthDeviceRegistrationUse.QrAuthorization,
            AuthDeviceRegistrationUse.RestoreValidation)) {
            assertTrue(policy.mayUseStableIdentityWithoutProviderRegistration(use, credential))
            assertFalse(policy.mayUseStableIdentityWithoutProviderRegistration(use, null))
            assertFalse(policy.mayUseStableIdentityWithoutProviderRegistration(
                use, credential.copy(protocolProfile = LITE_CREDENTIAL_PROFILE),
            ))
        }
        assertFalse(policy.mayUseStableIdentityWithoutProviderRegistration(AuthDeviceRegistrationUse.Explicit, credential))
    }

    @Test
    fun standardPolicy_noDfidQrAuthorizationAndExplicitRegistrationRemainSeparate() = runTest {
        val store = SharedCredentialStore()
        val install = SharedInstallStore(testDevice(dfid = null))
        val events = mutableListOf<String>()
        val gateway = LifecycleGateway(events = events, qrCredential = credential, registrationDfid = "registered-dfid")
        val owner = controller(store, install, gateway, RecordingValidator(events), AuthDeviceRegistrationPolicy.StandardSession)
        val challenge = (owner.createQrChallenge() as AuthGatewayResult.Success).value
        assertTrue(owner.pollQrChallenge(challenge) is AuthGatewayResult.Success)
        assertEquals(listOf("qr-create:null", "qr-poll:null", "executor:null"), events)
        assertEquals(identity, (owner.state as ProductionAuthState.LoggedIn).context.accountIdentity)
        assertEquals(credential, store.load())
        assertNull(install.load()?.dfid)
        assertTrue(owner.registerDeviceIfNeeded() is AuthGatewayResult.Success)
        assertEquals("registered-dfid", install.load()?.dfid)
        assertEquals(1, gateway.registrationCalls)
    }

    @Test
    fun standardPolicy_restoreWithoutDfidStillCallsValidator() = runTest {
        val store = SharedCredentialStore(credential)
        val install = SharedInstallStore(testDevice(dfid = null))
        val events = mutableListOf<String>()
        val gateway = LifecycleGateway(events = events, registrationFailure = AuthFailure.SecureValidationUnavailable)
        val validator = RecordingValidator(events)
        val owner = controller(store, install, gateway, validator, AuthDeviceRegistrationPolicy.StandardSession)
        owner.restore()
        assertEquals(listOf("validate:null", "executor:null"), events)
        assertEquals(1, validator.calls)
        assertEquals(0, gateway.registrationCalls)
        assertTrue(owner.state is ProductionAuthState.LoggedIn)
        assertEquals(credential, store.load())
        assertNull(install.load()?.dfid)
    }

    @Test
    fun standardRestoreUsesActualProfileValidatorAndPreservesProviderDecision() = runTest {
        val crypto = JcaKugouAuthCrypto()
        // In-memory transport only: no HTTP client and no provider connection.
        for (accepted in listOf(true, false)) {
            val seen = mutableListOf<Request>()
            val transport = object : KugouAuthTransport {
                override suspend fun execute(request: Request): AuthGatewayResult<KugouAuthHttpResponse> {
                    seen += request
                    val response = if (accepted) {
                        KugouAuthHttpResponse(200, """{"status":1,"error_code":0,"data":{"userid":42,"nickname":"fixture"}}""")
                    } else {
                        KugouAuthHttpResponse(403, "provider-denied")
                    }
                    return AuthGatewayResult.Success(response)
                }
            }
            val gateway = KugouAuthProviderGateway(
                KugouAuthRequestFactory(crypto), crypto, transport,
                authenticatedRequestPolicies = productionAuthenticatedRequestPolicies(),
            )
            val store = SharedCredentialStore(credential)
            val install = SharedInstallStore(testDevice(dfid = null))
            val owner = controller(store, install, gateway, KugouStandardSecureSessionValidator(gateway),
                AuthDeviceRegistrationPolicy.StandardSession)
            owner.restore()
            assertEquals("/v3/get_my_info", seen.single().url.encodedPath)
            assertEquals("-", seen.single().url.queryParameter("dfid"))
            assertEquals(accepted, owner.state is ProductionAuthState.LoggedIn)
            assertNull(install.load()?.dfid)
        }
    }

    @Test
    fun standardQrActualGatewayPublishesOnlyProviderAuthorizedCredentialWithoutRegistering() = runTest {
        for (denied in listOf(false, true)) {
            val seen = mutableListOf<Request>()
            val crypto = JcaKugouAuthCrypto()
            val gateway = KugouAuthProviderGateway(
                KugouAuthRequestFactory(crypto), crypto,
                KugouAuthTransport { request ->
                    seen += request
                    val body = when (request.url.encodedPath) {
                        "/v2/qrcode" -> """{"status":1,"data":{"qrcode":"offline-qr"}}"""
                        "/v2/get_userinfo_qrcode" -> if (denied) {
                            """{"status":0,"error_code":20028,"ssaCode":"offline-risk"}"""
                        } else {
                            """{"status":1,"data":{"status":4,"userid":"42","token":"durable-token"}}"""
                        }
                        "/v3/get_my_info" -> """{"status":1,"data":{"userid":42}}"""
                        else -> error("Unexpected auth request: ${request.url.encodedPath}")
                    }
                    AuthGatewayResult.Success(KugouAuthHttpResponse(200, body))
                },
                authenticatedRequestPolicies = productionAuthenticatedRequestPolicies(),
            )
            val store = SharedCredentialStore()
            val install = SharedInstallStore(testDevice(dfid = null))
            val owner = controller(store, install, gateway, KugouStandardSecureSessionValidator(gateway),
                AuthDeviceRegistrationPolicy.StandardSession)
            val challenge = (owner.createQrChallenge() as AuthGatewayResult.Success).value
            val result = owner.pollQrChallenge(challenge)
            if (denied) {
                assertEquals(AuthFailure.RiskVerificationRequired("offline-risk"),
                    (result as AuthGatewayResult.Failure).error)
                assertNull(store.load())
                assertTrue(owner.state is ProductionAuthState.RiskVerificationRequired)
                assertEquals(2, seen.size)
            } else {
                assertTrue(result is AuthGatewayResult.Success)
                assertEquals(credential, store.load())
                val context = (owner.state as ProductionAuthState.LoggedIn).context
                val profile = context.executor.execute(
                    com.wenking.samoyedmusic.data.remote.kugou.profile.KugouProfileProtocol.logicalReadRequest())
                assertEquals(200, profile.statusCode)
                assertEquals(listOf("/v2/qrcode", "/v2/get_userinfo_qrcode", "/v3/get_my_info"),
                    seen.map { it.url.encodedPath })
            }
            assertTrue(seen.all { it.url.queryParameter("dfid") == "-" })
            assertNull(install.load()?.dfid)
        }
    }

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
