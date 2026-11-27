package com.wenking.samoyedmusic.feature.account.auth

import java.io.File
import com.google.gson.Gson
import com.wenking.samoyedmusic.core.model.AudioQuality
import com.wenking.samoyedmusic.data.remote.kugou.KugouTrackerBehavior
import com.wenking.samoyedmusic.data.remote.kugou.auth.KugouAuthenticatedTrackerClient
import com.wenking.samoyedmusic.data.remote.kugou.auth.KugouAuthenticatedTrackerDataResult
import com.wenking.samoyedmusic.data.remote.kugou.auth.KugouAuthenticatedTrackerFailure
import com.wenking.samoyedmusic.data.remote.kugou.auth.JcaKugouAuthCrypto
import com.wenking.samoyedmusic.data.remote.kugou.auth.KugouAuthHttpResponse
import com.wenking.samoyedmusic.data.remote.kugou.auth.KugouAuthProviderGateway
import com.wenking.samoyedmusic.data.remote.kugou.auth.KugouAuthRequestFactory
import com.wenking.samoyedmusic.data.remote.kugou.auth.KugouAuthTransport
import com.wenking.samoyedmusic.data.remote.kugou.auth.KugouStandardSecureSessionValidator
import com.wenking.samoyedmusic.data.remote.kugou.auth.KugouTrackerAuthenticatedPolicy
import com.wenking.samoyedmusic.data.remote.kugou.auth.KUGOU_TRACKER_SOURCE_AUTHENTICATED_PURPOSE
import com.wenking.samoyedmusic.data.remote.kugou.auth.KUGOU_TRACKER_AUTHORIZATION_ENDPOINT
import com.wenking.samoyedmusic.data.remote.kugou.auth.KUGOU_TRACKER_SOURCE_ENDPOINT
import com.wenking.samoyedmusic.data.remote.kugou.auth.KUGOU_TRACKER_USER_VERIFY_ENDPOINT
import com.wenking.samoyedmusic.data.remote.kugou.auth.kugouTrackerUserVerifyRequest
import com.wenking.samoyedmusic.data.remote.kugou.auth.TrackerDispatchStage
import com.wenking.samoyedmusic.diagnostics.PlaybackDiagnosticAttempt
import com.wenking.samoyedmusic.diagnostics.PlaybackVipRankDiagnostics
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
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
import okhttp3.Request

class AuthDomainContractTest {
    @Test
    fun storedCredential_withoutAcceptedSecureValidator_remainsRecoverable_withoutNetworkOrCredentialDeletion() = runTest {
        val credential = AccountCredentialEnvelope(
            AccountIdentity(AccountProvider.KUGOU, "user-42"),
            token = "durable-token",
            credentialVersion = 1,
        )
        val store = MemoryCredentialStore(credential)
        val validator = RecordingSecureSessionValidator(configured = false)
        val gateway = CancelRecordingGateway()
        val controller = productionController(
            credentials = store,
            gateway = gateway,
            secureSessionValidator = validator,
        )

        controller.restore()

        val state = controller.state as ProductionAuthState.ValidationUnavailable
        assertEquals(AuthFailure.SecureValidationUnavailable, state.error)
        assertEquals(credential, store.load())
        assertEquals(0, validator.validateCalls)
        assertFalse(controller.state is ProductionAuthState.LoggedIn)
    }

    @Test
    fun unavailableRestore_thenExplicitLogout_clearsCredential() = runTest {
        val credential = AccountCredentialEnvelope(
            AccountIdentity(AccountProvider.KUGOU, "user-42"),
            token = "durable-token",
            credentialVersion = 1,
        )
        val store = MemoryCredentialStore(credential)
        val controller = productionController(store, CancelRecordingGateway())

        controller.restore()
        assertEquals(credential, store.load())
        controller.logout()

        assertNull(store.load())
        assertSame(ProductionAuthState.LoggedOut, controller.state)
    }

    @Test
    fun unavailableRestore_thenInteractiveLogin_replacesStoredCredential_andPublishesNewGeneration() = runTest {
        val previous = AccountCredentialEnvelope(
            AccountIdentity(AccountProvider.KUGOU, "previous-user"),
            token = "previous-token",
            credentialVersion = 7,
        )
        val store = MemoryCredentialStore(previous)
        val controller = productionController(store, LoginByPhoneGateway())

        controller.restore()
        val generationBeforeLogin = controller.sessionGeneration
        val result = controller.loginBySms(
            requireNotNull(MainlandChinaPhone.parse("13800138000")),
            "123456",
        )

        assertTrue(result is AuthGatewayResult.Success)
        assertEquals("user-a", store.load()!!.accountIdentity.nativeUserId)
        assertEquals("token-a", store.load()!!.token)
        val loggedIn = controller.state as ProductionAuthState.LoggedIn
        assertEquals("user-a", loggedIn.context.accountIdentity.nativeUserId)
        assertTrue(loggedIn.context.sessionGeneration.value > generationBeforeLogin.value)
    }

    @Test
    fun unavailableRestore_invalidatesPreviouslyIssuedAuthenticatedContext_withoutDeletingCredential() = runTest {
        val store = MemoryCredentialStore()
        val controller = productionController(store, LoginByPhoneGateway())
        val phone = requireNotNull(MainlandChinaPhone.parse("13800138000"))

        controller.loginBySms(phone, "123456")
        val previousContext = (controller.state as ProductionAuthState.LoggedIn).context
        val durableCredential = requireNotNull(store.load())

        controller.restore()

        val state = controller.state as ProductionAuthState.ValidationUnavailable
        assertEquals(AuthFailure.SecureValidationUnavailable, state.error)
        assertEquals(durableCredential, store.load())
        val staleResponse = previousContext.executor.execute(
            AuthenticatedRequest(
                backend = com.wenking.samoyedmusic.core.remote.KugouBackend.STANDARD,
                purpose = AuthenticatedRequestPurpose("previous-session"),
                endpoint = "https://example.invalid/previous-session",
            ),
        )
        assertEquals(AUTHENTICATED_RESPONSE_STALE_SESSION_STATUS, staleResponse.statusCode)
    }

    @Test
    fun encryptedCredentialStore_failedReplacement_preservesPreviousCompleteEnvelope() {
        val identity = AccountIdentity(AccountProvider.KUGOU, "user-a")
        val original = AccountCredentialEnvelope(identity, "old-token", credentialVersion = 1)
        val replacement = AccountCredentialEnvelope(identity, "new-token", credentialVersion = 2)
        val blobStore = FailureAtomicBlobStore()
        val store = EncryptedAccountCredentialStore(blobStore, PrefixCredentialCipher(), Gson())
        store.replace(original)
        blobStore.failNextReplace = true

        val failure = runCatching { store.replace(replacement) }.exceptionOrNull()

        assertTrue(failure != null)
        assertEquals(original, store.load())
    }

    @Test
    fun corruptOrUndecryptableCredentialEnvelope_failsClosed_withoutClearingRecoverableBlob() {
        val blobStore = MemoryCredentialBlobStore("corrupt")
        val store = EncryptedAccountCredentialStore(blobStore, ThrowingCredentialCipher(), Gson())

        val failure = runCatching { store.load() }.exceptionOrNull()

        assertTrue(failure is CredentialStoreReadException)
        assertFalse(failure?.message.orEmpty().contains("corrupt"))
        assertEquals("corrupt", blobStore.read())
    }

    @Test
    fun durableCredentialSerialization_containsOnlyAccountCredentialFields_notChallengesPhoneOrCode() {
        val blobStore = MemoryCredentialBlobStore()
        val cipher = RecordingCredentialCipher()
        val store = EncryptedAccountCredentialStore(blobStore, cipher, Gson())
        store.replace(
            AccountCredentialEnvelope(
                AccountIdentity(AccountProvider.KUGOU, "42"),
                token = "secret-token",
                credentialVersion = 1,
            ),
        )

        val plaintext = requireNotNull(cipher.lastPlaintext)
        assertTrue("secret-token" in plaintext)
        listOf("qrcode", "verificationCode", "mobile", "phone", "nickname", "avatar").forEach {
            assertFalse(plaintext.contains(it, ignoreCase = true))
        }
    }

    @Test
    fun twoOwners_concurrentlyCreatingSameEmptyInstallStore_observeOneCanonicalIdentity() = runTest {
        val backing = AtomicReference<InstallDeviceIdentity?>(null)
        val firstNullLoadBarrier = CountDownLatch(2)
        val storeA = RaceAmplifyingInstallStore(backing, firstNullLoadBarrier, "shared-install-store")
        val storeB = RaceAmplifyingInstallStore(backing, firstNullLoadBarrier, "shared-install-store")
        val ownerA = InstallDeviceIdentityOwner(
            storeA,
            InstallDeviceIdentityFactory(
                randomId = sequenceOf("install-a", "seed-a", "uuid-a").iterator()::next,
                deviceCode = { "android-test" },
                midFromProviderSeed = { "mid-a" },
            ),
        )
        val ownerB = InstallDeviceIdentityOwner(
            storeB,
            InstallDeviceIdentityFactory(
                randomId = sequenceOf("install-b", "seed-b", "uuid-b").iterator()::next,
                deviceCode = { "android-test" },
                midFromProviderSeed = { "mid-b" },
            ),
        )

        val a = async(Dispatchers.Default) { ownerA.getOrCreate() }
        val b = async(Dispatchers.Default) { ownerB.getOrCreate() }
        val first = a.await()
        val second = b.await()

        assertEquals(first, second)
        assertEquals(first, backing.get())
    }

    @Test
    fun validationAtCommitBoundary_thenLogoutCompletes_lateValidationCannotResurrectSession() = runTest {
        val identity = AccountIdentity(AccountProvider.KUGOU, "user-a")
        val original = AccountCredentialEnvelope(identity, "old-token", credentialVersion = 1)
        val store = MemoryCredentialStore(original)
        val probe = BlockingAuthCommitProbe(AuthCommitKind.RestoreValidation)
        val controller = productionController(
            credentials = store,
            gateway = FakeGateway(validate = {
                AuthGatewayResult.Success(it.copy(token = "rotated-token", credentialVersion = 2))
            }),
            commitProbe = probe,
        )

        val validation = async(Dispatchers.Default) { controller.restore() }
        probe.awaitReached()
        controller.logout()
        probe.release()
        validation.await()

        assertSame(ProductionAuthState.LoggedOut, controller.state)
        assertNull(store.load())
    }

    @Test
    fun loginAAtCommitBoundary_loginBWins_lateACannotOverwriteB() = runTest {
        val probe = BlockingAuthCommitProbe(AuthCommitKind.NewLogin, blockedIdentity = "user-a")
        val gateway = LoginByPhoneGateway()
        val store = MemoryCredentialStore()
        val controller = productionController(store, gateway, commitProbe = probe)
        val phoneA = requireNotNull(MainlandChinaPhone.parse("13800138000"))
        val phoneB = requireNotNull(MainlandChinaPhone.parse("13900139000"))

        val loginA = async(Dispatchers.Default) { controller.loginBySms(phoneA, "111111") }
        probe.awaitReached()
        val loginB = controller.loginBySms(phoneB, "222222")
        assertTrue(loginB is AuthGatewayResult.Success)
        probe.release()
        loginA.await()

        val loggedIn = controller.state as ProductionAuthState.LoggedIn
        assertEquals("user-b", loggedIn.context.accountIdentity.nativeUserId)
        assertEquals("token-b", store.load()!!.token)
    }

    @Test
    fun qrAuthorizedAtCommitBoundary_thenLogout_cannotRelogin() = runTest {
        val credential = AccountCredentialEnvelope(
            AccountIdentity(AccountProvider.KUGOU, "user-a"),
            "token-a",
            credentialVersion = 1,
        )
        val probe = BlockingAuthCommitProbe(AuthCommitKind.QrAuthorization)
        val gateway = QrGateway(credential)
        val store = MemoryCredentialStore()
        val controller = productionController(store, gateway, commitProbe = probe)
        val challenge = (controller.createQrChallenge() as AuthGatewayResult.Success).value

        val poll = async(Dispatchers.Default) { controller.pollQrChallenge(challenge) }
        probe.awaitReached()
        controller.logout()
        probe.release()
        poll.await()

        assertSame(ProductionAuthState.LoggedOut, controller.state)
        assertNull(store.load())
    }

    @Test
    fun providerInvalidationAtValidationCommitBoundary_staleRefreshCannotResurrect() = runTest {
        val identity = AccountIdentity(AccountProvider.KUGOU, "user-a")
        val original = AccountCredentialEnvelope(identity, "old-token", credentialVersion = 1)
        val store = MemoryCredentialStore(original)
        val probe = BlockingAuthCommitProbe(AuthCommitKind.RestoreValidation)
        val controller = productionController(
            credentials = store,
            gateway = FakeGateway(validate = {
                AuthGatewayResult.Success(it.copy(token = "rotated", credentialVersion = 2))
            }),
            commitProbe = probe,
        )

        val validation = async(Dispatchers.Default) { controller.restore() }
        probe.awaitReached()
        controller.invalidateProviderSession(ProviderSessionInvalidation.Revoked)
        probe.release()
        validation.await()

        val state = controller.state as ProductionAuthState.ReAuthRequired
        assertEquals(AuthFailure.ProviderSessionRevoked, state.error)
        assertNull(store.load())
    }

    @Test
    fun pollA_thenCreateB_thenAuthorizedA_isIgnored_andAuthorizedBMayCommit() = runTest {
        val credentialA = AccountCredentialEnvelope(
            AccountIdentity(AccountProvider.KUGOU, "user-a"),
            "token-a",
            credentialVersion = 1,
        )
        val credentialB = AccountCredentialEnvelope(
            AccountIdentity(AccountProvider.KUGOU, "user-b"),
            "token-b",
            credentialVersion = 1,
        )
        val gateway = RefreshingQrGateway(credentialA, credentialB)
        val store = MemoryCredentialStore()
        val controller = productionController(store, gateway)
        val challengeA = (controller.createQrChallenge() as AuthGatewayResult.Success).value
        val pollA = async(Dispatchers.Default) { controller.pollQrChallenge(challengeA) }
        gateway.awaitPollAStarted()
        val challengeB = (controller.createQrChallenge() as AuthGatewayResult.Success).value

        gateway.releasePollA()
        val staleA = pollA.await()
        assertTrue(staleA is AuthGatewayResult.Failure)
        assertNull(store.load())

        val acceptedB = controller.pollQrChallenge(challengeB)
        assertTrue(acceptedB is AuthGatewayResult.Success)
        assertEquals("token-b", store.load()!!.token)
    }
    @Test
    fun authPersistence_usesNoBackupAtomicFiles_notAutoBackedSharedPreferences() {
        val source = File("src/main/java/com/wenking/samoyedmusic/feature/account/auth/AndroidAuthStores.kt").readText()

        assertTrue(source.contains("noBackupFilesDir"))
        assertTrue(source.contains("AtomicFile"))
        assertFalse(source.contains("getSharedPreferences"))
    }

    @Test
    fun installIdentity_survivesStoreReload_dfidRegistration_andAccountChanges() {
        val store = MemoryInstallStore()
        val firstOwner = InstallDeviceIdentityOwner(
            store = store,
            factory = InstallDeviceIdentityFactory(
                randomId = sequenceOf("install-1", "seed-1", "uuid-1").iterator()::next,
                deviceCode = { "android-test" },
                midFromProviderSeed = { "mid-1" },
            ),
        )

        val first = firstOwner.getOrCreate()
        val registered = firstOwner.updateDfid("dfid-1")
        val reloaded = InstallDeviceIdentityOwner(
            store,
            InstallDeviceIdentityFactory(
                randomId = { error("factory must not run after persistence") },
                deviceCode = { error("device code must not be read after persistence") },
            ),
        ).getOrCreate()

        assertEquals(first.copy(dfid = "dfid-1"), registered)
        assertEquals(registered, reloaded)
        assertEquals("install-1", reloaded.installationId)
        assertEquals("mid-1", reloaded.mid)
        assertEquals("uuid-1", reloaded.uuid)
    }

    @Test
    fun defaultKugouMid_isStableDecimalDigestOfDurableProviderSeed() {
        val first = kugouMidFromProviderSeed("seed-1")
        val second = kugouMidFromProviderSeed("seed-1")

        assertEquals(first, second)
        assertTrue(first.isNotBlank())
        assertTrue(first.all(Char::isDigit))
        assertFalse(first == "seed-1")
    }

    @Test
    fun deviceRegistrationRejectsPlaceholderBlankAndMalformedDfid() {
        listOf("-", "", " ", "a b", "\n", "x".repeat(257)).forEach { invalid ->
            assertTrue("unexpectedly accepted invalid DFID", runCatching { DeviceRegistrationResult(invalid) }.isFailure)
        }
        assertEquals("valid-dfid", DeviceRegistrationResult("valid-dfid").dfid)
        val owner = InstallDeviceIdentityOwner(
            MemoryInstallStore(),
            InstallDeviceIdentityFactory(randomId = sequenceOf("install", "seed", "uuid").iterator()::next),
        )
        assertTrue(runCatching { owner.updateDfid("-") }.isFailure)
        assertEquals(null, owner.getOrCreate().dfid)
    }

    @Test
    fun credentialRotation_preservesCanonicalAccountIdentity_andAdvancesGeneration() {
        val identity = AccountIdentity(AccountProvider.KUGOU, "user-42")
        val store = MemoryCredentialStore(
            AccountCredentialEnvelope(identity, token = "old", credentialVersion = 1),
        )
        val generation = SessionGenerationAuthority()

        val first = generation.advance()
        store.replace(AccountCredentialEnvelope(identity, token = "new", credentialVersion = 2))
        val second = generation.advance()

        assertEquals(identity, store.load()!!.accountIdentity)
        assertEquals("new", store.load()!!.token)
        assertTrue(second.value > first.value)
        assertFalse(generation.isCurrent(first))
        assertTrue(generation.isCurrent(second))
    }

    @Test
    fun restore_neverPublishesLoggedInBeforeProviderValidation() = runTest {
        val identity = AccountIdentity(AccountProvider.KUGOU, "user-42")
        val credential = AccountCredentialEnvelope(identity, "token", credentialVersion = 1)
        val validation = CompletableDeferred<AuthGatewayResult<AccountCredentialEnvelope>>()
        val controller = productionController(
            credentials = MemoryCredentialStore(credential),
            gateway = FakeGateway(validate = { validation.await() }),
        )

        val restore = async(start = CoroutineStart.UNDISPATCHED) { controller.restore() }

        assertTrue(controller.state is ProductionAuthState.Validating)
        assertFalse(controller.state is ProductionAuthState.LoggedIn)
        validation.complete(AuthGatewayResult.Success(credential.copy(token = "rotated", credentialVersion = 2)))
        restore.await()

        val loggedIn = controller.state as ProductionAuthState.LoggedIn
        assertEquals(identity, loggedIn.context.accountIdentity)
        assertEquals("rotated", controller.credentialSnapshotForTesting()!!.token)
    }

    @Test
    fun liteRegistrationRecoveryUsesActualControllerDoubleAdvanceAndReturnsCausalReceipt() = runTest {
        val identity = AccountIdentity(AccountProvider.KUGOU, "user-a")
        val credential = AccountCredentialEnvelope(identity, "token-a", credentialVersion = 1)
        val gateway = object : FakeGatewayBase(), SecureSessionValidator {
            override val isConfiguredByEvidence: Boolean = true

            override suspend fun loginBySms(
                phone: MainlandChinaPhone,
                verificationCode: String,
                device: InstallDeviceIdentity,
            ): AuthGatewayResult<AccountCredentialEnvelope> =
                AuthGatewayResult.Success(credential)

            override suspend fun validate(
                credential: AccountCredentialEnvelope,
                device: InstallDeviceIdentity,
            ): AuthGatewayResult<AccountCredentialEnvelope> =
                AuthGatewayResult.Success(credential)
        }
        val controller = productionController(
            credentials = AuthDomainNamespacedCredentialStore(),
            gateway = gateway,
            secureSessionValidator = gateway,
            sessionNamespace = KugouSessionNamespace.LITE,
        )
        val phone = requireNotNull(MainlandChinaPhone.parse("13800138000"))
        assertTrue(controller.loginBySms(phone, "123456") is AuthGatewayResult.Success)
        val before = (controller.state as ProductionAuthState.LoggedIn).context
        val beforeRevision = controller.currentSnapshot().revision
        var transitionGeneration: SessionGeneration? = null

        val receipt = controller.restoreAfterLiteDeviceRegistration(
            expected = before,
            expectedRevision = beforeRevision,
            registeredDfid = "dfid-test",
            registrationAttemptId = 529L,
            onTransition = {
                transitionGeneration = controller.sessionGeneration
                assertTrue(controller.state is ProductionAuthState.Restoring)
            },
        )

        val recovered = requireNotNull(receipt).recoveredContext
        assertEquals(before.sessionGeneration.value + 1L, transitionGeneration?.value)
        assertEquals(before.sessionGeneration.value + 2L, recovered.sessionGeneration.value)
        assertEquals(before.sessionGeneration.runtimeIncarnation, recovered.sessionGeneration.runtimeIncarnation)
        assertEquals(529L, receipt.cause.registrationAttemptId)
        assertEquals(before.sessionGeneration, receipt.cause.sourceGeneration)
        assertEquals(beforeRevision, receipt.cause.sourceRevision)
        assertEquals("dfid-test", recovered.deviceContext.dfid)
        assertTrue(receipt.finalRevision.value > beforeRevision.value)
        assertEquals(recovered, (controller.state as ProductionAuthState.LoggedIn).context)
    }

    @Test
    fun temporaryValidationFailure_preservesCredential_andPublishesUnavailable() = runTest {
        val credential = AccountCredentialEnvelope(
            AccountIdentity(AccountProvider.KUGOU, "user-42"),
            token = "token",
            credentialVersion = 1,
        )
        val store = MemoryCredentialStore(credential)
        val controller = productionController(
            credentials = store,
            gateway = FakeGateway(validate = { AuthGatewayResult.Failure(AuthFailure.Network) }),
        )

        controller.restore()

        assertTrue(controller.state is ProductionAuthState.ValidationUnavailable)
        assertEquals(credential, store.load())
    }

    @Test
    fun providerExpiryAndRisk_haveDistinctCredentialSemantics() = runTest {
        val credential = AccountCredentialEnvelope(
            AccountIdentity(AccountProvider.KUGOU, "user-42"),
            token = "token",
            credentialVersion = 1,
        )
        val expiredStore = MemoryCredentialStore(credential)
        val expired = productionController(
            credentials = expiredStore,
            gateway = FakeGateway(validate = { AuthGatewayResult.Failure(AuthFailure.SessionExpired) }),
        )
        expired.restore()

        assertTrue(expired.state is ProductionAuthState.ReAuthRequired)
        assertNull(expiredStore.load())

        val riskStore = MemoryCredentialStore(credential)
        val risk = productionController(
            credentials = riskStore,
            gateway = FakeGateway(validate = { AuthGatewayResult.Failure(AuthFailure.RiskVerificationRequired("event-1")) }),
        )
        risk.restore()

        assertTrue(risk.state is ProductionAuthState.RiskVerificationRequired)
        assertEquals(credential, riskStore.load())
    }

    @Test
    fun identityMismatch_failsClosed_andClearsCredential() = runTest {
        val original = AccountCredentialEnvelope(
            AccountIdentity(AccountProvider.KUGOU, "user-a"),
            token = "token-a",
            credentialVersion = 1,
        )
        val store = MemoryCredentialStore(original)
        val controller = productionController(
            credentials = store,
            gateway = FakeGateway(
                validate = {
                    AuthGatewayResult.Success(
                        AccountCredentialEnvelope(
                            AccountIdentity(AccountProvider.KUGOU, "user-b"),
                            token = "token-b",
                            credentialVersion = 2,
                        ),
                    )
                },
            ),
        )

        controller.restore()

        assertTrue(controller.state is ProductionAuthState.ReAuthRequired)
        assertNull(store.load())
    }

    @Test
    fun logout_isLocal_preservesInstallIdentity_andRejectsStaleValidation() = runTest {
        val credential = AccountCredentialEnvelope(
            AccountIdentity(AccountProvider.KUGOU, "user-42"),
            token = "token",
            credentialVersion = 1,
        )
        val validation = CompletableDeferred<AuthGatewayResult<AccountCredentialEnvelope>>()
        val credentialStore = MemoryCredentialStore(credential)
        val installStore = MemoryInstallStore(preRegisteredTestDevice())
        val installOwner = InstallDeviceIdentityOwner(
            installStore,
            InstallDeviceIdentityFactory(
                randomId = sequenceOf("install-1", "seed-1", "uuid-1").iterator()::next,
                deviceCode = { "android-test" },
                midFromProviderSeed = { "mid-1" },
            ),
        )
        val originalDevice = installOwner.getOrCreate()
        val gateway = FakeGateway(validate = { validation.await() })
        val controller = ProductionAuthController(
            installIdentityOwner = installOwner,
            credentialStore = credentialStore,
            gateway = gateway,
            secureSessionValidator = gateway,
        )

        val restore = async(start = CoroutineStart.UNDISPATCHED) { controller.restore() }
        val generationBeforeLogout = controller.sessionGeneration
        controller.logout()
        validation.complete(AuthGatewayResult.Success(credential.copy(token = "stale", credentialVersion = 2)))
        restore.await()

        assertSame(ProductionAuthState.LoggedOut, controller.state)
        assertNull(credentialStore.load())
        assertEquals(originalDevice, installStore.load())
        assertTrue(controller.sessionGeneration.value > generationBeforeLogout.value)
    }

    @Test
    fun logout_doesNotCancelUnrelatedTransportWork() {
        val gateway = CancelRecordingGateway()
        val controller = productionController(MemoryCredentialStore(), gateway)

        controller.logout()

        assertEquals(0, gateway.cancelCalls)
        assertSame(ProductionAuthState.LoggedOut, controller.state)
    }

    @Test
    fun providerRevocationAndRemoteDeviceKick_areDistinctReauthReasons() = runTest {
        val credential = AccountCredentialEnvelope(
            AccountIdentity(AccountProvider.KUGOU, "user-42"),
            token = "token",
            credentialVersion = 1,
        )

        val revokedStore = MemoryCredentialStore(credential)
        val revoked = productionController(revokedStore, FakeGateway(validate = { AuthGatewayResult.Success(it) }))
        revoked.restore()
        revoked.invalidateProviderSession(ProviderSessionInvalidation.Revoked)

        val revokedState = revoked.state as ProductionAuthState.ReAuthRequired
        assertEquals(AuthFailure.ProviderSessionRevoked, revokedState.error)
        assertNull(revokedStore.load())

        val kickedStore = MemoryCredentialStore(credential)
        val kicked = productionController(kickedStore, FakeGateway(validate = { AuthGatewayResult.Success(it) }))
        kicked.restore()
        kicked.invalidateProviderSession(ProviderSessionInvalidation.RemoteDeviceKick)

        val kickedState = kicked.state as ProductionAuthState.ReAuthRequired
        assertEquals(AuthFailure.RemoteDeviceKick, kickedState.error)
        assertNull(kickedStore.load())
    }

    @Test
    fun guardedProviderInvalidation_staleGenerationPreservesCredentialAndCurrentAppliesOnce() = runTest {
        val store = MemoryCredentialStore()
        val controller = productionController(store, LoginByPhoneGateway())
        val phoneA = requireNotNull(MainlandChinaPhone.parse("13800138000"))
        val phoneB = requireNotNull(MainlandChinaPhone.parse("13900139000"))
        controller.loginBySms(phoneA, "111111")
        val stale = (controller.state as ProductionAuthState.LoggedIn).context
        controller.loginBySms(phoneB, "222222")
        val current = (controller.state as ProductionAuthState.LoggedIn).context
        val currentCredential = requireNotNull(store.load())
        val currentGeneration = controller.sessionGeneration

        assertEquals(
            ProviderSessionInvalidationResult.Stale,
            controller.invalidateProviderSessionIfCurrent(stale, ProviderSessionInvalidation.Revoked),
        )
        assertEquals(currentCredential, store.load())
        assertEquals(currentGeneration, controller.sessionGeneration)
        assertEquals(current, (controller.state as ProductionAuthState.LoggedIn).context)

        assertEquals(
            ProviderSessionInvalidationResult.Invalidated,
            controller.invalidateProviderSessionIfCurrent(current, ProviderSessionInvalidation.Revoked),
        )
        val invalidatedGeneration = controller.sessionGeneration
        assertTrue(invalidatedGeneration.value > currentGeneration.value)
        assertNull(store.load())
        val rejected = controller.state as ProductionAuthState.ReAuthRequired
        assertEquals(current.accountIdentity, rejected.accountIdentity)
        assertEquals(AuthFailure.ProviderSessionRevoked, rejected.error)
        assertEquals(
            ProviderSessionInvalidationResult.Stale,
            controller.invalidateProviderSessionIfCurrent(current, ProviderSessionInvalidation.Revoked),
        )
        assertEquals(invalidatedGeneration, controller.sessionGeneration)
        assertSame(rejected, controller.state)
    }

    @Test
    fun smsFailureReturningAfterLogout_cannotOverwriteLoggedOut() = runTest {
        val smsResult = CompletableDeferred<AuthGatewayResult<SmsSendReceipt>>()
        val gateway = object : FakeGatewayBase() {
            override suspend fun sendSmsCode(
                phone: MainlandChinaPhone,
                device: InstallDeviceIdentity,
            ): AuthGatewayResult<SmsSendReceipt> = smsResult.await()
        }
        val controller = productionController(MemoryCredentialStore(), gateway)
        val phone = requireNotNull(MainlandChinaPhone.parse("13800138000"))

        val pending = async(start = CoroutineStart.UNDISPATCHED) { controller.sendSmsCode(phone) }
        controller.logout()
        smsResult.complete(AuthGatewayResult.Failure(AuthFailure.Network))
        pending.await()

        assertSame(ProductionAuthState.LoggedOut, controller.state)
    }

    @Test
    fun qrChallengeReturningAfterLogout_isRejectedAsStale() = runTest {
        val qrResult = CompletableDeferred<AuthGatewayResult<QrLoginChallenge>>()
        val gateway = object : FakeGatewayBase() {
            override suspend fun createQrChallenge(
                device: InstallDeviceIdentity,
            ): AuthGatewayResult<QrLoginChallenge> = qrResult.await()
        }
        val controller = productionController(MemoryCredentialStore(), gateway)

        val pending = async(start = CoroutineStart.UNDISPATCHED) { controller.createQrChallenge() }
        controller.logout()
        qrResult.complete(AuthGatewayResult.Success(QrLoginChallenge("stale-key")))
        val result = pending.await()

        assertEquals(AuthFailure.ReAuthRequired, (result as AuthGatewayResult.Failure).error)
        assertSame(ProductionAuthState.LoggedOut, controller.state)
    }

    @Test
    fun authenticatedDownstreamResponseReturningAfterLogout_isRejectedByGenerationGuard() = runTest {
        val identity = AccountIdentity(AccountProvider.KUGOU, "user-42")
        val credential = AccountCredentialEnvelope(identity, token = "token", credentialVersion = 1)
        val downstreamResponse = CompletableDeferred<AuthenticatedResponse>()
        val gateway = object : FakeGatewayBase(), SecureSessionValidator {
            override val isConfiguredByEvidence: Boolean = true

            override suspend fun validate(
                credential: AccountCredentialEnvelope,
                device: InstallDeviceIdentity,
            ): AuthGatewayResult<AccountCredentialEnvelope> = AuthGatewayResult.Success(credential)

            override fun authenticatedExecutor(
                credential: AccountCredentialEnvelope,
                device: InstallDeviceIdentity,
            ): AuthenticatedRequestExecutor = AuthenticatedRequestExecutor { downstreamResponse.await() }
        }
        val controller = productionController(MemoryCredentialStore(credential), gateway)
        controller.restore()
        val context = (controller.state as ProductionAuthState.LoggedIn).context
        val pending = async(start = CoroutineStart.UNDISPATCHED) {
            context.executor.execute(
                AuthenticatedRequest(
                    backend = com.wenking.samoyedmusic.core.remote.KugouBackend.STANDARD,
                    purpose = AuthenticatedRequestPurpose("downstream-test"),
                    endpoint = "https://example.invalid/data",
                ),
            )
        }

        controller.logout()
        downstreamResponse.complete(AuthenticatedResponse(200, "stale-account-data"))
        val result = pending.await()

        assertEquals(AUTHENTICATED_RESPONSE_STALE_SESSION_STATUS, result.statusCode)
        assertFalse(result.body.contains("stale-account-data"))
        assertSame(ProductionAuthState.LoggedOut, controller.state)
    }

    @Test
    fun qrChallenge_isTransient_untilProviderAuthorizationThenCredentialBecomesAuthoritative() = runTest {
        val credentialStore = MemoryCredentialStore()
        val challenge = QrLoginChallenge("qr-key", "qr-image")
        val authorizedCredential = AccountCredentialEnvelope(
            AccountIdentity(AccountProvider.KUGOU, "user-42"),
            token = "token",
            credentialVersion = 1,
        )
        var pollCount = 0
        val gateway = object : FakeGatewayBase() {
            override suspend fun createQrChallenge(device: InstallDeviceIdentity) =
                AuthGatewayResult.Success(challenge)

            override suspend fun pollQrChallenge(
                challenge: QrLoginChallenge,
                device: InstallDeviceIdentity,
            ): AuthGatewayResult<QrPollResult> = AuthGatewayResult.Success(
                if (pollCount++ == 0) QrPollResult.Waiting else QrPollResult.Authorized(authorizedCredential),
            )
        }
        val controller = productionController(credentialStore, gateway)

        val authoritativeChallenge = (controller.createQrChallenge() as AuthGatewayResult.Success).value
        assertEquals(challenge.key, authoritativeChallenge.key)
        assertEquals(challenge.qrPayload, authoritativeChallenge.qrPayload)
        assertTrue(authoritativeChallenge.authorityEpoch > 0L)
        assertNull(credentialStore.load())
        assertEquals(
            QrPollResult.Waiting,
            (controller.pollQrChallenge(authoritativeChallenge) as AuthGatewayResult.Success).value,
        )
        assertNull(credentialStore.load())
        controller.pollQrChallenge(authoritativeChallenge)

        assertEquals(authorizedCredential, credentialStore.load())
        assertTrue(controller.state is ProductionAuthState.LoggedIn)
    }

    @Test
    fun productionRuntime_restorePublishesOnlyValidatedCanonicalContext() = runTest {
        val identity = AccountIdentity(AccountProvider.KUGOU, "user-42")
        val credential = AccountCredentialEnvelope(identity, token = "durable-token", credentialVersion = 1)
        val validation = CompletableDeferred<AuthGatewayResult<AccountCredentialEnvelope>>()
        val gateway = object : FakeGatewayBase(), SecureSessionValidator {
            override val isConfiguredByEvidence: Boolean = true

            override suspend fun validate(
                credential: AccountCredentialEnvelope,
                device: InstallDeviceIdentity,
            ): AuthGatewayResult<AccountCredentialEnvelope> = validation.await()
        }
        val controller = productionController(MemoryCredentialStore(credential), gateway)
        val runtime = ProductionAuthRuntime(
            controller = controller,
            scope = this,
        )

        assertTrue(runtime.state.value is ProductionAuthState.Restoring)
        assertTrue(runtime.mediaAuthAvailability() is ProductionMediaAuthAvailability.Restoring)
        runCurrent()
        assertTrue(runtime.state.value is ProductionAuthState.Restoring)
        assertTrue(runtime.mediaAuthAvailability() is ProductionMediaAuthAvailability.Restoring)

        validation.complete(AuthGatewayResult.Success(credential))
        advanceUntilIdle()

        val available = runtime.mediaAuthAvailability() as ProductionMediaAuthAvailability.Available
        assertEquals(identity, available.context.accountIdentity)
        assertTrue(runtime.isCurrent(available.context))
        assertSame(available.context, runtime.authenticatedRequestContext)
    }

    @Test
    fun productionRuntime_restoreWithSuccessfulProfileMissingUserid_publishesPersistedIdentityAndUsableFreshContext() = runTest {
        val identity = AccountIdentity(AccountProvider.KUGOU, "42")
        val credential = AccountCredentialEnvelope(identity, token = "durable-token", credentialVersion = 7)
        val store = MemoryCredentialStore(credential)
        val profileResponse = CompletableDeferred<AuthenticatedResponse>()
        var registerDeviceCalls = 0
        var profileReadCalls = 0
        var downstreamCalls = 0
        val gateway = object : FakeGatewayBase() {
            override suspend fun registerDevice(
                device: InstallDeviceIdentity,
                credential: AccountCredentialEnvelope?,
            ): AuthGatewayResult<DeviceRegistrationResult> {
                registerDeviceCalls += 1
                return AuthGatewayResult.Failure(AuthFailure.ProviderFailure(null, "unexpected registration"))
            }

            override fun authenticatedExecutor(
                credential: AccountCredentialEnvelope,
                device: InstallDeviceIdentity,
            ): AuthenticatedRequestExecutor = AuthenticatedRequestExecutor { request ->
                if (request.endpoint == "/v3/get_my_info") {
                    profileReadCalls += 1
                    profileResponse.await()
                } else {
                    downstreamCalls += 1
                    AuthenticatedResponse(200, "context-usable")
                }
            }
        }
        val controller = productionController(
            credentials = store,
            gateway = gateway,
            secureSessionValidator = KugouStandardSecureSessionValidator(gateway),
        )
        val generationBeforeRestore = controller.sessionGeneration
        val runtime = ProductionAuthRuntime(controller = controller, scope = this)

        assertEquals(ProductionAuthState.Restoring(identity), runtime.state.value)
        runCurrent()
        assertEquals(ProductionAuthState.Validating(identity), controller.state)
        assertEquals(ProductionAuthState.Restoring(identity), runtime.state.value)
        assertEquals(0, registerDeviceCalls)
        assertEquals(1, profileReadCalls)

        profileResponse.complete(
            AuthenticatedResponse(200, """{"status":1,"error_code":0,"data":{"nickname":"Samoyed"}}"""),
        )
        advanceUntilIdle()

        val loggedIn = runtime.state.value as ProductionAuthState.LoggedIn
        val context = loggedIn.context
        assertEquals(credential, store.load())
        assertEquals(identity, context.accountIdentity)
        assertTrue(context.sessionGeneration != generationBeforeRestore)
        assertSame(context, runtime.authenticatedRequestContext)
        assertTrue(runtime.isCurrent(context))

        val usableResponse = context.executor.execute(
            AuthenticatedRequest(
                backend = com.wenking.samoyedmusic.core.remote.KugouBackend.STANDARD,
                purpose = AuthenticatedRequestPurpose("post-restore-usability"),
                endpoint = "https://example.invalid/post-restore-usability",
            ),
        )
        assertEquals(200, usableResponse.statusCode)
        assertEquals("context-usable", usableResponse.body)
        assertEquals(1, downstreamCalls)

        runtime.logout()

        assertSame(ProductionAuthState.LoggedOut, runtime.state.value)
        assertNull(store.load())
        assertFalse(runtime.isCurrent(context))
        val staleResponse = context.executor.execute(
            AuthenticatedRequest(
                backend = com.wenking.samoyedmusic.core.remote.KugouBackend.STANDARD,
                purpose = AuthenticatedRequestPurpose("post-logout-stale-context"),
                endpoint = "https://example.invalid/post-logout-stale-context",
            ),
        )
        assertEquals(AUTHENTICATED_RESPONSE_STALE_SESSION_STATUS, staleResponse.statusCode)
        assertEquals(1, downstreamCalls)
    }

    @Test
    fun productionRuntime_unavailableRestoreRemainsFailClosedAndLogoutInvalidatesOldContext() = runTest {
        val identity = AccountIdentity(AccountProvider.KUGOU, "user-42")
        val credential = AccountCredentialEnvelope(identity, token = "durable-token", credentialVersion = 1)
        val store = MemoryCredentialStore(credential)
        val controller = productionController(
            credentials = store,
            gateway = FakeGatewayBase(),
            secureSessionValidator = SecureSessionValidator.Unavailable,
        )
        val runtime = ProductionAuthRuntime(
            controller = controller,
            scope = this,
        )

        advanceUntilIdle()

        assertTrue(runtime.state.value is ProductionAuthState.ValidationUnavailable)
        assertTrue(runtime.mediaAuthAvailability() is ProductionMediaAuthAvailability.TransientFailure)
        assertNull(runtime.authenticatedRequestContext)
        assertEquals(credential, store.load())

        runtime.logout()

        assertSame(ProductionAuthState.LoggedOut, runtime.state.value)
        assertTrue(runtime.mediaAuthAvailability() is ProductionMediaAuthAvailability.LoggedOut)
        assertNull(store.load())
    }

    @Test
    fun productionRuntime_accountSwitchAndSameAccountReloginAdvanceGenerationAndFenceOldContext() = runTest {
        val gateway = object : FakeGatewayBase() {
            private var loginCount = 0

            override suspend fun loginBySms(
                phone: MainlandChinaPhone,
                verificationCode: String,
                device: InstallDeviceIdentity,
            ): AuthGatewayResult<AccountCredentialEnvelope> {
                loginCount += 1
                val identity = when (loginCount) {
                    1, 2 -> AccountIdentity(AccountProvider.KUGOU, "user-a")
                    else -> AccountIdentity(AccountProvider.KUGOU, "user-b")
                }
                return AuthGatewayResult.Success(
                    AccountCredentialEnvelope(identity, token = "token-$loginCount", credentialVersion = loginCount.toLong()),
                )
            }
        }
        val controller = productionController(MemoryCredentialStore(), gateway)
        val runtime = ProductionAuthRuntime(
            controller = controller,
            scope = this,
        )
        advanceUntilIdle()
        val phone = requireNotNull(MainlandChinaPhone.parse("13800138000"))

        runtime.loginOperations.loginBySms(phone, "111111")
        val first = requireNotNull(runtime.authenticatedRequestContext)
        runtime.loginOperations.loginBySms(phone, "222222")
        val refreshedSameAccount = requireNotNull(runtime.authenticatedRequestContext)
        runtime.loginOperations.loginBySms(phone, "333333")
        val switchedAccount = requireNotNull(runtime.authenticatedRequestContext)

        assertEquals(first.accountIdentity, refreshedSameAccount.accountIdentity)
        assertTrue(first.sessionGeneration != refreshedSameAccount.sessionGeneration)
        assertEquals("user-b", switchedAccount.accountIdentity.nativeUserId)
        assertTrue(refreshedSameAccount.sessionGeneration != switchedAccount.sessionGeneration)
        assertFalse(runtime.isCurrent(first))
        assertFalse(runtime.isCurrent(refreshedSameAccount))
        assertTrue(runtime.isCurrent(switchedAccount))
    }

    @Test
    fun authenticatedTrackerResponseCompletingAfterLogout_isRejectedAsStaleSession() = runTest {
        val identity = AccountIdentity(AccountProvider.KUGOU, "user-42")
        val credential = AccountCredentialEnvelope(identity, token = "synthetic-token", credentialVersion = 1)
        val downstreamResponse = CompletableDeferred<AuthenticatedResponse>()
        val gateway = object : FakeGatewayBase(), SecureSessionValidator {
            override val isConfiguredByEvidence: Boolean = true

            override suspend fun validate(
                credential: AccountCredentialEnvelope,
                device: InstallDeviceIdentity,
            ): AuthGatewayResult<AccountCredentialEnvelope> = AuthGatewayResult.Success(credential)

            override fun authenticatedExecutor(
                credential: AccountCredentialEnvelope,
                device: InstallDeviceIdentity,
            ): AuthenticatedRequestExecutor = AuthenticatedRequestExecutor { downstreamResponse.await() }
        }
        val controller = productionController(MemoryCredentialStore(credential), gateway)
        val runtime = ProductionAuthRuntime(
            controller = controller,
            scope = this,
        )
        advanceUntilIdle()
        val client = KugouAuthenticatedTrackerClient(runtime)

        val pending = async(start = CoroutineStart.UNDISPATCHED) {
            client.fetch(
                albumAudioId = "32100650",
                albumId = null,
                fileHash = "e255c7511aed08294d531664b0be6805",
                requestedQuality = AudioQuality.Standard,
                behavior = KugouTrackerBehavior.Play,
            )
        }
        runtime.logout()
        downstreamResponse.complete(AuthenticatedResponse(200, "stale-source-body"))

        assertEquals(
            KugouAuthenticatedTrackerDataResult.Failure(KugouAuthenticatedTrackerFailure.StaleSession),
            pending.await(),
        )
        assertSame(ProductionAuthState.LoggedOut, runtime.state.value)
    }

    @Test
    fun authenticatedTracker401_invalidatesCanonicalRuntimeInsteadOfReusingRejectedSession() = runTest {
        val identity = AccountIdentity(AccountProvider.KUGOU, "user-42")
        val credential = AccountCredentialEnvelope(identity, token = "synthetic-token", credentialVersion = 1)
        val store = MemoryCredentialStore(credential)
        val gateway = object : FakeGatewayBase(), SecureSessionValidator {
            override val isConfiguredByEvidence: Boolean = true

            override suspend fun validate(
                credential: AccountCredentialEnvelope,
                device: InstallDeviceIdentity,
            ): AuthGatewayResult<AccountCredentialEnvelope> = AuthGatewayResult.Success(credential)

            override fun authenticatedExecutor(
                credential: AccountCredentialEnvelope,
                device: InstallDeviceIdentity,
            ): AuthenticatedRequestExecutor = AuthenticatedRequestExecutor {
                AuthenticatedResponse(401, "synthetic unauthorized")
            }
        }
        val runtime = ProductionAuthRuntime(
            controller = productionController(store, gateway),
            scope = this,
        )
        advanceUntilIdle()

        val result = KugouAuthenticatedTrackerClient(runtime).fetch(
            albumAudioId = "32100650",
            albumId = null,
            fileHash = "e255c7511aed08294d531664b0be6805",
            requestedQuality = AudioQuality.Standard,
            behavior = KugouTrackerBehavior.Play,
        )

        assertEquals(
            KugouAuthenticatedTrackerDataResult.Failure(
                KugouAuthenticatedTrackerFailure.ReAuthRequired(AuthFailure.InvalidCredentials),
            ),
            result,
        )
        assertTrue(runtime.state.value is ProductionAuthState.ReAuthRequired)
        assertNull(store.load())
        assertNull(runtime.authenticatedRequestContext)
    }

    @Test
    fun authenticatedTracker_runsUserGrantTrackGrantAndFinalSourceInOrder() = runTest {
        val identity = AccountIdentity(AccountProvider.KUGOU, "user-42")
        val credential = AccountCredentialEnvelope(identity, token = "synthetic-token", credentialVersion = 1)
        val requests = mutableListOf<AuthenticatedRequest>()
        val gateway = object : FakeGatewayBase(), SecureSessionValidator {
            override val isConfiguredByEvidence: Boolean = true
            override suspend fun validate(
                credential: AccountCredentialEnvelope,
                device: InstallDeviceIdentity,
            ): AuthGatewayResult<AccountCredentialEnvelope> = AuthGatewayResult.Success(credential)

            override fun authenticatedExecutor(
                credential: AccountCredentialEnvelope,
                device: InstallDeviceIdentity,
            ): AuthenticatedRequestExecutor = AuthenticatedRequestExecutor { request ->
                requests += request
                when (request.endpoint) {
                    KUGOU_TRACKER_USER_VERIFY_ENDPOINT -> AuthenticatedResponse(
                        200,
                        """{"status":1,"error_code":0,"data":{"auth":"user-grant","userid":"user-42","module_id":51}}""",
                    )
                    KUGOU_TRACKER_AUTHORIZATION_ENDPOINT -> AuthenticatedResponse(
                        200,
                        """{"status":1,"error_code":0,"data":{"auth":"track-grant","open_time":1700000000,"album_audio_id":32100650,"hash":"e255c7511aed08294d531664b0be6805"}}""",
                    )
                    else -> AuthenticatedResponse(200, "final-source-body")
                }
            }
        }
        val runtime = ProductionAuthRuntime(productionController(MemoryCredentialStore(credential), gateway), this)
        advanceUntilIdle()

        val result = KugouAuthenticatedTrackerClient(runtime).fetch(
            albumAudioId = "32100650",
            albumId = "966846",
            fileHash = "e255c7511aed08294d531664b0be6805",
            requestedQuality = AudioQuality.Standard,
            behavior = KugouTrackerBehavior.Play,
        )

        assertEquals(KugouAuthenticatedTrackerDataResult.Success("final-source-body"), result)
        assertEquals(
            listOf(
                KUGOU_TRACKER_USER_VERIFY_ENDPOINT,
                KUGOU_TRACKER_AUTHORIZATION_ENDPOINT,
                KUGOU_TRACKER_SOURCE_ENDPOINT,
            ),
            requests.map { it.endpoint },
        )
        assertEquals("32100650", requests[1].query["album_audio_id"])
        assertEquals("32100650", requests[2].query["album_audio_id"])
        assertEquals("966846", requests[2].query["album_id"])
        assertEquals("track-grant", requests[2].query["auth"])
        assertEquals("1700000000", requests[2].query["open_time"])
    }

    @Test
    fun authenticatedTracker_accountSwitchBeforeAuthorizationDispatch_doesNotSendStaleUserGrant() = runTest {
        val originalCredential = AccountCredentialEnvelope(
            AccountIdentity(AccountProvider.KUGOU, "user-a"),
            token = "token-a",
            credentialVersion = 1,
        )
        val store = MemoryCredentialStore(originalCredential)
        var authorizationCalls = 0
        lateinit var runtime: ProductionAuthRuntime
        val switched = AtomicBoolean(false)
        val gateway = object : FakeGatewayBase(), SecureSessionValidator {
            override val isConfiguredByEvidence: Boolean = true

            override suspend fun validate(
                credential: AccountCredentialEnvelope,
                device: InstallDeviceIdentity,
            ): AuthGatewayResult<AccountCredentialEnvelope> = AuthGatewayResult.Success(credential)

            override suspend fun loginBySms(
                phone: MainlandChinaPhone,
                verificationCode: String,
                device: InstallDeviceIdentity,
            ): AuthGatewayResult<AccountCredentialEnvelope> = AuthGatewayResult.Success(
                AccountCredentialEnvelope(
                    AccountIdentity(AccountProvider.KUGOU, "user-b"),
                    token = "token-b",
                    credentialVersion = 2,
                ),
            )

            override fun authenticatedExecutor(
                credential: AccountCredentialEnvelope,
                device: InstallDeviceIdentity,
            ): AuthenticatedRequestExecutor = AuthenticatedRequestExecutor { request ->
                when (request.endpoint) {
                    KUGOU_TRACKER_USER_VERIFY_ENDPOINT -> AuthenticatedResponse(
                        200,
                        """{"status":1,"data":{"auth":"user-grant","userid":"user-a","module_id":51}}""",
                    )
                    KUGOU_TRACKER_AUTHORIZATION_ENDPOINT -> {
                        authorizationCalls += 1
                        AuthenticatedResponse(
                            200,
                            """{"status":1,"data":{"auth":"track-grant","open_time":1700000000}}""",
                        )
                    }
                    else -> AuthenticatedResponse(200, "unexpected-final-source")
                }
            }
        }
        runtime = ProductionAuthRuntime(productionController(store, gateway), this)
        advanceUntilIdle()
        val first = requireNotNull(runtime.authenticatedRequestContext)
        val phone = requireNotNull(MainlandChinaPhone.parse("13800138000"))
        val client = KugouAuthenticatedTrackerClient(
            runtime = runtime,
            beforeStageDispatch = { stage ->
                if (stage == TrackerDispatchStage.TRACK_AUTHORIZATION && switched.compareAndSet(false, true)) {
                    val login = runBlocking { runtime.loginOperations.loginBySms(phone, "222222") }
                    assertTrue(login is AuthGatewayResult.Success)
                }
            },
        )

        val result = client.fetch(
            albumAudioId = "32100650",
            albumId = null,
            fileHash = "e255c7511aed08294d531664b0be6805",
            requestedQuality = AudioQuality.Standard,
            behavior = KugouTrackerBehavior.Play,
        )

        assertEquals(
            KugouAuthenticatedTrackerDataResult.Failure(KugouAuthenticatedTrackerFailure.StaleSession),
            result,
        )
        assertEquals(0, authorizationCalls)
        val current = runtime.state.value as ProductionAuthState.LoggedIn
        assertEquals("user-b", current.context.accountIdentity.nativeUserId)
        assertTrue(current.context.sessionGeneration.value > first.sessionGeneration.value)
        assertEquals("token-b", store.load()?.token)
        assertTrue(runtime.isCurrent(current.context))
    }

    @Test
    fun authenticatedTracker_sameAccountNewGenerationBeforeFinalDispatch_doesNotSendStaleTrackGrant() = runTest {
        val originalCredential = AccountCredentialEnvelope(
            AccountIdentity(AccountProvider.KUGOU, "user-a"),
            token = "token-1",
            credentialVersion = 1,
        )
        val store = MemoryCredentialStore(originalCredential)
        var authorizationCalls = 0
        var finalCalls = 0
        lateinit var runtime: ProductionAuthRuntime
        val relogged = AtomicBoolean(false)
        val gateway = object : FakeGatewayBase(), SecureSessionValidator {
            override val isConfiguredByEvidence: Boolean = true

            override suspend fun validate(
                credential: AccountCredentialEnvelope,
                device: InstallDeviceIdentity,
            ): AuthGatewayResult<AccountCredentialEnvelope> = AuthGatewayResult.Success(credential)

            override suspend fun loginBySms(
                phone: MainlandChinaPhone,
                verificationCode: String,
                device: InstallDeviceIdentity,
            ): AuthGatewayResult<AccountCredentialEnvelope> = AuthGatewayResult.Success(
                AccountCredentialEnvelope(
                    AccountIdentity(AccountProvider.KUGOU, "user-a"),
                    token = "token-2",
                    credentialVersion = 2,
                ),
            )

            override fun authenticatedExecutor(
                credential: AccountCredentialEnvelope,
                device: InstallDeviceIdentity,
            ): AuthenticatedRequestExecutor = AuthenticatedRequestExecutor { request ->
                when (request.endpoint) {
                    KUGOU_TRACKER_USER_VERIFY_ENDPOINT -> AuthenticatedResponse(
                        200,
                        """{"status":1,"data":{"auth":"user-grant","userid":"user-a","module_id":51}}""",
                    )
                    KUGOU_TRACKER_AUTHORIZATION_ENDPOINT -> {
                        authorizationCalls += 1
                        AuthenticatedResponse(
                            200,
                            """{"status":1,"data":{"auth":"track-grant","open_time":1700000000,"album_audio_id":32100650,"hash":"e255c7511aed08294d531664b0be6805"}}""",
                        )
                    }
                    else -> {
                        finalCalls += 1
                        AuthenticatedResponse(200, "unexpected-final-source")
                    }
                }
            }
        }
        runtime = ProductionAuthRuntime(productionController(store, gateway), this)
        advanceUntilIdle()
        val first = requireNotNull(runtime.authenticatedRequestContext)
        val phone = requireNotNull(MainlandChinaPhone.parse("13800138000"))
        val client = KugouAuthenticatedTrackerClient(
            runtime = runtime,
            beforeStageDispatch = { stage ->
                if (stage == TrackerDispatchStage.FINAL_SOURCE && relogged.compareAndSet(false, true)) {
                    val login = runBlocking { runtime.loginOperations.loginBySms(phone, "222222") }
                    assertTrue(login is AuthGatewayResult.Success)
                }
            },
        )

        val result = client.fetch(
            albumAudioId = "32100650",
            albumId = null,
            fileHash = "e255c7511aed08294d531664b0be6805",
            requestedQuality = AudioQuality.Standard,
            behavior = KugouTrackerBehavior.Play,
        )

        assertEquals(
            KugouAuthenticatedTrackerDataResult.Failure(KugouAuthenticatedTrackerFailure.StaleSession),
            result,
        )
        assertEquals(1, authorizationCalls)
        assertEquals(0, finalCalls)
        val current = runtime.state.value as ProductionAuthState.LoggedIn
        assertEquals("user-a", current.context.accountIdentity.nativeUserId)
        assertTrue(current.context.sessionGeneration.value > first.sessionGeneration.value)
        assertEquals("token-2", store.load()?.token)
        assertTrue(runtime.isCurrent(current.context))
    }

    @Test
    fun authenticatedTracker_zeroAndMalformedAlbumAudioIdFailBeforeNetworkDispatch() = runTest {
        val credential = AccountCredentialEnvelope(
            AccountIdentity(AccountProvider.KUGOU, "user-42"),
            token = "synthetic-token",
            credentialVersion = 1,
        )
        var networkCalls = 0
        val gateway = object : FakeGatewayBase(), SecureSessionValidator {
            override val isConfiguredByEvidence: Boolean = true

            override suspend fun validate(
                credential: AccountCredentialEnvelope,
                device: InstallDeviceIdentity,
            ): AuthGatewayResult<AccountCredentialEnvelope> = AuthGatewayResult.Success(credential)

            override fun authenticatedExecutor(
                credential: AccountCredentialEnvelope,
                device: InstallDeviceIdentity,
            ): AuthenticatedRequestExecutor = AuthenticatedRequestExecutor {
                networkCalls += 1
                AuthenticatedResponse(200, "must-not-be-dispatched")
            }
        }
        val runtime = ProductionAuthRuntime(productionController(MemoryCredentialStore(credential), gateway), this)
        advanceUntilIdle()
        val client = KugouAuthenticatedTrackerClient(runtime)

        listOf("0", "-1", "not-an-id").forEach { albumAudioId ->
            val result = client.fetch(
                albumAudioId = albumAudioId,
                albumId = null,
                fileHash = "e255c7511aed08294d531664b0be6805",
                requestedQuality = AudioQuality.Standard,
                behavior = KugouTrackerBehavior.Play,
            )
            assertEquals(
                KugouAuthenticatedTrackerDataResult.Failure(KugouAuthenticatedTrackerFailure.InvalidResponse),
                result,
            )
        }
        assertEquals(0, networkCalls)
    }

    @Test
    fun authenticatedTracker_malformedTrackGrantFailsClosedBeforeFinalRequest() = runTest {
        val credential = AccountCredentialEnvelope(
            AccountIdentity(AccountProvider.KUGOU, "user-42"),
            token = "synthetic-token",
            credentialVersion = 1,
        )
        var calls = 0
        val gateway = object : FakeGatewayBase(), SecureSessionValidator {
            override val isConfiguredByEvidence: Boolean = true
            override suspend fun validate(
                credential: AccountCredentialEnvelope,
                device: InstallDeviceIdentity,
            ): AuthGatewayResult<AccountCredentialEnvelope> = AuthGatewayResult.Success(credential)

            override fun authenticatedExecutor(
                credential: AccountCredentialEnvelope,
                device: InstallDeviceIdentity,
            ): AuthenticatedRequestExecutor = AuthenticatedRequestExecutor {
                calls += 1
                if (calls == 1) {
                    AuthenticatedResponse(200, """{"status":1,"data":{"auth":"user-grant"}}""")
                } else {
                    AuthenticatedResponse(200, """{"status":1,"data":{"auth":"track-grant","open_time":0}}""")
                }
            }
        }
        val runtime = ProductionAuthRuntime(productionController(MemoryCredentialStore(credential), gateway), this)
        advanceUntilIdle()

        val result = KugouAuthenticatedTrackerClient(runtime).fetch(
            albumAudioId = "32100650",
            albumId = null,
            fileHash = "e255c7511aed08294d531664b0be6805",
            requestedQuality = AudioQuality.Standard,
            behavior = KugouTrackerBehavior.Play,
        )

        assertEquals(
            KugouAuthenticatedTrackerDataResult.Failure(KugouAuthenticatedTrackerFailure.InvalidResponse),
            result,
        )
        assertEquals(2, calls)
    }

    @Test
    fun authenticatedTracker_finalBoundaryLogoutRejectsCompletedMultiStageFlowAsStale() = runTest {
        val credential = AccountCredentialEnvelope(
            AccountIdentity(AccountProvider.KUGOU, "user-42"),
            token = "synthetic-token",
            credentialVersion = 1,
        )
        var calls = 0
        lateinit var runtime: ProductionAuthRuntime
        val gateway = object : FakeGatewayBase(), SecureSessionValidator {
            override val isConfiguredByEvidence: Boolean = true
            override suspend fun validate(
                credential: AccountCredentialEnvelope,
                device: InstallDeviceIdentity,
            ): AuthGatewayResult<AccountCredentialEnvelope> = AuthGatewayResult.Success(credential)

            override fun authenticatedExecutor(
                credential: AccountCredentialEnvelope,
                device: InstallDeviceIdentity,
            ): AuthenticatedRequestExecutor = AuthenticatedRequestExecutor {
                calls += 1
                when (calls) {
                    1 -> AuthenticatedResponse(200, """{"status":1,"data":{"auth":"user-grant"}}""")
                    2 -> AuthenticatedResponse(
                        200,
                        """{"status":1,"data":{"auth":"track-grant","open_time":1700000000}}""",
                    )
                    else -> {
                        runtime.logout()
                        AuthenticatedResponse(200, "must-not-be-accepted")
                    }
                }
            }
        }
        runtime = ProductionAuthRuntime(productionController(MemoryCredentialStore(credential), gateway), this)
        advanceUntilIdle()

        val result = KugouAuthenticatedTrackerClient(runtime).fetch(
            albumAudioId = "32100650",
            albumId = null,
            fileHash = "e255c7511aed08294d531664b0be6805",
            requestedQuality = AudioQuality.Standard,
            behavior = KugouTrackerBehavior.Play,
        )

        assertEquals(
            KugouAuthenticatedTrackerDataResult.Failure(KugouAuthenticatedTrackerFailure.StaleSession),
            result,
        )
        assertEquals(3, calls)
        assertSame(ProductionAuthState.LoggedOut, runtime.state.value)
    }

    @Test
    fun authenticatedTracker401_sameAccountReloginAtInvalidationBoundary_preservesNewSession() = runTest {
        assertStaleTracker401AtInvalidationBoundary(this, switchAccount = false)
    }

    @Test
    fun authenticatedTracker401_accountSwitchAtInvalidationBoundary_preservesNewSession() = runTest {
        assertStaleTracker401AtInvalidationBoundary(this, switchAccount = true)
    }

    @Test
    fun productionRuntime_delayedInvalidationPublication_cannotOverwriteNewerRelogin() = runTest {
        val store = MemoryCredentialStore()
        val publicationProbe = BlockingAuthRuntimePublicationProbe {
            it is ProductionAuthState.ReAuthRequired
        }
        val gateway = object : FakeGatewayBase() {
            private var loginCount = 0

            override suspend fun loginBySms(
                phone: MainlandChinaPhone,
                verificationCode: String,
                device: InstallDeviceIdentity,
            ): AuthGatewayResult<AccountCredentialEnvelope> {
                loginCount += 1
                return AuthGatewayResult.Success(
                    AccountCredentialEnvelope(
                        AccountIdentity(AccountProvider.KUGOU, "user-a"),
                        token = "token-$loginCount",
                        credentialVersion = loginCount.toLong(),
                    ),
                )
            }
        }
        val controller = productionController(store, gateway)
        val runtime = ProductionAuthRuntime(
            controller = controller,
            scope = this,
            publicationProbe = publicationProbe,
        )
        advanceUntilIdle()
        val phone = requireNotNull(MainlandChinaPhone.parse("13800138000"))
        runtime.loginOperations.loginBySms(phone, "111111")
        val first = requireNotNull(runtime.authenticatedRequestContext)

        publicationProbe.arm()
        val invalidation = async(Dispatchers.Default) {
            runtime.invalidateProviderSessionIfCurrent(first, ProviderSessionInvalidation.Revoked)
        }
        publicationProbe.awaitBlocked()

        assertTrue(controller.state is ProductionAuthState.ReAuthRequired)
        assertNull(store.load())
        // Canonical generation retires before the delayed runtime publication completes.
        assertFalse(runtime.isCurrent(first))

        runtime.loginOperations.loginBySms(phone, "222222")
        val second = runtime.state.value as ProductionAuthState.LoggedIn
        assertEquals("token-2", store.load()?.token)
        assertTrue(second.context.sessionGeneration.value > first.sessionGeneration.value)

        publicationProbe.release()
        assertEquals(ProviderSessionInvalidationResult.Invalidated, invalidation.await())

        val finalState = runtime.state.value as ProductionAuthState.LoggedIn
        assertEquals(second.context, finalState.context)
        assertEquals("token-2", store.load()?.token)
        assertEquals(finalState.context.sessionGeneration, controller.sessionGeneration)
    }

    @Test
    fun productionRuntime_delayedLoggedInPublication_cannotOverwriteNewerLogout() = runTest {
        val store = MemoryCredentialStore()
        val publicationProbe = BlockingAuthRuntimePublicationProbe {
            it is ProductionAuthState.LoggedIn
        }
        val gateway = object : FakeGatewayBase() {
            override suspend fun loginBySms(
                phone: MainlandChinaPhone,
                verificationCode: String,
                device: InstallDeviceIdentity,
            ): AuthGatewayResult<AccountCredentialEnvelope> = AuthGatewayResult.Success(
                AccountCredentialEnvelope(
                    AccountIdentity(AccountProvider.KUGOU, "user-a"),
                    token = "token-1",
                    credentialVersion = 1,
                ),
            )
        }
        val controller = productionController(store, gateway)
        val runtime = ProductionAuthRuntime(
            controller = controller,
            scope = this,
            publicationProbe = publicationProbe,
        )
        advanceUntilIdle()
        val phone = requireNotNull(MainlandChinaPhone.parse("13800138000"))

        publicationProbe.arm()
        val login = async(Dispatchers.Default) {
            runtime.loginOperations.loginBySms(phone, "111111")
        }
        publicationProbe.awaitBlocked()

        assertTrue(controller.state is ProductionAuthState.LoggedIn)
        assertEquals("token-1", store.load()?.token)
        runtime.logout()
        assertSame(ProductionAuthState.LoggedOut, runtime.state.value)
        assertNull(store.load())

        publicationProbe.release()
        assertTrue(login.await() is AuthGatewayResult.Success)

        assertSame(ProductionAuthState.LoggedOut, controller.state)
        assertSame(ProductionAuthState.LoggedOut, runtime.state.value)
        assertNull(store.load())
    }

    private suspend fun assertStaleTracker401AtInvalidationBoundary(scope: TestScope, switchAccount: Boolean) {
        val store = MemoryCredentialStore()
        lateinit var runtime: ProductionAuthRuntime
        var switched = false
        val gateway = object : FakeGatewayBase() {
            private var loginCount = 0

            override suspend fun loginBySms(
                phone: MainlandChinaPhone,
                verificationCode: String,
                device: InstallDeviceIdentity,
            ): AuthGatewayResult<AccountCredentialEnvelope> {
                loginCount += 1
                val user = if (switchAccount && loginCount == 2) "user-b" else "user-a"
                return AuthGatewayResult.Success(
                    AccountCredentialEnvelope(
                        AccountIdentity(AccountProvider.KUGOU, user),
                        token = "token-$loginCount",
                        credentialVersion = loginCount.toLong(),
                    ),
                )
            }

            override fun authenticatedExecutor(
                credential: AccountCredentialEnvelope,
                device: InstallDeviceIdentity,
            ): AuthenticatedRequestExecutor = AuthenticatedRequestExecutor {
                AuthenticatedResponse(401, "synthetic unauthorized")
            }
        }
        val controller = productionController(
            store,
            gateway,
            invalidationProbe = { stage ->
                if (stage == AuthInvalidationStage.CURRENT_MATCHED && !switched) {
                    switched = true
                    runBlocking {
                        runtime.loginOperations.loginBySms(
                            requireNotNull(MainlandChinaPhone.parse("13800138000")),
                            "222222",
                        )
                    }
                }
            },
        )
        runtime = ProductionAuthRuntime(controller, scope)
        scope.advanceUntilIdle()
        val phone = requireNotNull(MainlandChinaPhone.parse("13800138000"))
        runtime.loginOperations.loginBySms(phone, "111111")
        val first = requireNotNull(runtime.authenticatedRequestContext)

        val result = KugouAuthenticatedTrackerClient(runtime).fetch(
            albumAudioId = "32100650",
            albumId = null,
            fileHash = "e255c7511aed08294d531664b0be6805",
            requestedQuality = AudioQuality.Standard,
            behavior = KugouTrackerBehavior.Play,
        )

        assertEquals(
            KugouAuthenticatedTrackerDataResult.Failure(KugouAuthenticatedTrackerFailure.StaleSession),
            result,
        )
        val current = runtime.state.value as ProductionAuthState.LoggedIn
        assertEquals(if (switchAccount) "user-b" else "user-a", current.context.accountIdentity.nativeUserId)
        assertTrue(current.context.sessionGeneration.value > first.sessionGeneration.value)
        assertEquals("token-2", store.load()?.token)
        assertEquals(current.context.sessionGeneration, controller.sessionGeneration)
        assertTrue(runtime.isCurrent(current.context))
    }

    @Test
    fun authenticatedTrackerMissingDfidNormalizesPlaceholderAndReachesProviderTransport() = runTest {
        val credential = AccountCredentialEnvelope(
            AccountIdentity(AccountProvider.KUGOU, "424242"),
            token = "synthetic-token-never-logged",
            credentialVersion = 1L,
        )
        var capturedRequest: Request? = null
        val transport = object : KugouAuthTransport {
            override suspend fun execute(request: Request): AuthGatewayResult<KugouAuthHttpResponse> {
                capturedRequest = request
                return AuthGatewayResult.Success(
                    KugouAuthHttpResponse(200, """{"status":1,"error_code":0,"data":{"auth":"grant","userid":424242}}"""),
                )
            }
        }
        val crypto = JcaKugouAuthCrypto()
        val gateway = KugouAuthProviderGateway(
            requestFactory = KugouAuthRequestFactory(crypto),
            crypto = crypto,
            transport = transport,
            authenticatedRequestPolicies = mapOf(
                KUGOU_TRACKER_SOURCE_AUTHENTICATED_PURPOSE to KugouTrackerAuthenticatedPolicy(),
            ),
        )
        val missingDfidDevice = InstallDeviceIdentity(
            installationId = "install-missing-dfid",
            providerSeed = "seed-missing-dfid",
            mid = "mid-missing-dfid",
            uuid = "uuid-missing-dfid",
            deviceCode = "android-test",
            dfid = null,
        )

        val response = gateway.authenticatedExecutor(credential, missingDfidDevice)
            .execute(kugouTrackerUserVerifyRequest())

        assertEquals(200, response.statusCode)
        assertEquals("-", capturedRequest?.url?.queryParameter("dfid"))
        assertFalse(response.body.contains(credential.token))
    }

    @Test
    fun authenticatedTracker20028MarksDeviceChallengedAtEveryTrackerStage() = runTest {
        val deviceChallengeBody = """{"status":2,"error_code":20028}"""
        val userVerifySuccessBody = """{"status":1,"error_code":0,"data":{"auth":"synthetic-user-grant","userid":"424242"}}"""
        val trackAuthSuccessBody = """{"status":1,"error_code":0,"data":{"auth":"synthetic-track-grant","open_time":"1700000000","userid":"424242","album_audio_id":"32100650","hash":"e255c7511aed08294d531664b0be6805"}}"""
        val sourceSuccessBody = """{"status":1,"error_code":0}"""
        val challengeStages = listOf(
            TrackerDispatchStage.USER_VERIFY,
            TrackerDispatchStage.TRACK_AUTHORIZATION,
            TrackerDispatchStage.FINAL_SOURCE,
        )

        challengeStages.forEachIndexed { index, challengeStage ->
            val credential = AccountCredentialEnvelope(
                AccountIdentity(AccountProvider.KUGOU, "424242"),
                token = "challenge-token-$index-never-logged",
                credentialVersion = (index + 1).toLong(),
            )
            val gateway = object : FakeGatewayBase() {
                override fun authenticatedExecutor(
                    credential: AccountCredentialEnvelope,
                    device: InstallDeviceIdentity,
                ): AuthenticatedRequestExecutor = AuthenticatedRequestExecutor { request ->
                    val body = when (request.endpoint) {
                        KUGOU_TRACKER_USER_VERIFY_ENDPOINT -> if (challengeStage == TrackerDispatchStage.USER_VERIFY) {
                            deviceChallengeBody
                        } else {
                            userVerifySuccessBody
                        }
                        KUGOU_TRACKER_AUTHORIZATION_ENDPOINT -> if (challengeStage == TrackerDispatchStage.TRACK_AUTHORIZATION) {
                            deviceChallengeBody
                        } else {
                            trackAuthSuccessBody
                        }
                        KUGOU_TRACKER_SOURCE_ENDPOINT -> if (challengeStage == TrackerDispatchStage.FINAL_SOURCE) {
                            deviceChallengeBody
                        } else {
                            sourceSuccessBody
                        }
                        else -> error("Unexpected tracker endpoint")
                    }
                    AuthenticatedResponse(200, body)
                }
            }
            val validator = object : SecureSessionValidator {
                override val isConfiguredByEvidence: Boolean = true
                override suspend fun validate(
                    credential: AccountCredentialEnvelope,
                    device: InstallDeviceIdentity,
                ): AuthGatewayResult<AccountCredentialEnvelope> = AuthGatewayResult.Success(credential)
            }
            val controller = productionController(
                credentials = MemoryCredentialStore(credential),
                gateway = gateway,
                secureSessionValidator = validator,
            )
            val runtime = ProductionAuthRuntime(controller, this)
            advanceUntilIdle()
            val lines = mutableListOf<String>()
            PlaybackVipRankDiagnostics.setObserverForTesting { lines += it.render() }
            try {
                withContext(PlaybackDiagnosticAttempt(7200L + index)) {
                    KugouAuthenticatedTrackerClient(runtime).fetch(
                        albumAudioId = "32100650",
                        albumId = null,
                        fileHash = "e255c7511aed08294d531664b0be6805",
                        requestedQuality = AudioQuality.Standard,
                        behavior = KugouTrackerBehavior.Play,
                    )
                }
            } finally {
                PlaybackVipRankDiagnostics.setObserverForTesting(null)
            }

            assertTrue(
                "Expected CHALLENGED diagnostic at $challengeStage: $lines",
                lines.any { it.contains("event=DEVICE_REGISTERED_STATE") && it.contains("state=CHALLENGED") },
            )
            assertFalse(lines.joinToString(" ").contains(credential.token))
        }
    }


    @Test
    fun sessionSideEffectLease_linearizesWithLogoutAndRejectsPostLogoutEffects() = runTest {
        val credential = AccountCredentialEnvelope(
            AccountIdentity(AccountProvider.KUGOU, "user-42"),
            token = "synthetic-token",
            credentialVersion = 1,
        )
        val validator = object : SecureSessionValidator {
            override val isConfiguredByEvidence: Boolean = true
            override suspend fun validate(
                credential: AccountCredentialEnvelope,
                device: InstallDeviceIdentity,
            ): AuthGatewayResult<AccountCredentialEnvelope> = AuthGatewayResult.Success(credential)
        }
        val controller = productionController(
            credentials = MemoryCredentialStore(credential),
            gateway = FakeGatewayBase(),
            secureSessionValidator = validator,
        )
        val runtime = ProductionAuthRuntime(controller, this)
        advanceUntilIdle()
        val context = (runtime.state.value as ProductionAuthState.LoggedIn).context

        val entered = CountDownLatch(1)
        val release = CountDownLatch(1)
        val logoutDone = CountDownLatch(1)
        val result = AtomicReference<AuthenticatedSessionSideEffectResult<Int>>()
        val effectThread = Thread {
            result.set(
                runtime.runSessionSideEffectIfCurrent(context) {
                    entered.countDown()
                    check(release.await(5, TimeUnit.SECONDS))
                    41
                },
            )
        }
        effectThread.start()
        assertTrue(entered.await(5, TimeUnit.SECONDS))

        val logoutThread = Thread {
            runtime.logout()
            logoutDone.countDown()
        }
        logoutThread.start()
        assertFalse("Logout crossed an in-flight session side effect.", logoutDone.await(100, TimeUnit.MILLISECONDS))

        release.countDown()
        effectThread.join(5_000)
        logoutThread.join(5_000)
        assertEquals(AuthenticatedSessionSideEffectResult.Current(41), result.get())
        assertTrue(logoutDone.await(1, TimeUnit.SECONDS))
        assertSame(ProductionAuthState.LoggedOut, runtime.state.value)

        assertSame(
            AuthenticatedSessionSideEffectResult.Stale,
            runtime.runSessionSideEffectIfCurrent(context) { error("stale side effect must not run") },
        )
    }

    private fun preRegisteredTestDevice(): InstallDeviceIdentity = InstallDeviceIdentity(
        installationId = "install-1",
        providerSeed = "seed-1",
        mid = "mid-1",
        uuid = "uuid-1",
        deviceCode = "android-test",
        dfid = "dfid-test",
    )

    private fun productionController(
        credentials: AccountCredentialStore,
        gateway: AuthProviderGateway,
        commitProbe: AuthCommitProbe = AuthCommitProbe.None,
        invalidationProbe: (AuthInvalidationStage) -> Unit = {},
        secureSessionValidator: SecureSessionValidator =
            (gateway as? SecureSessionValidator) ?: SecureSessionValidator.Unavailable,
        sessionNamespace: KugouSessionNamespace = KugouSessionNamespace.STANDARD,
    ): ProductionAuthController {
        val installStore = MemoryInstallStore(preRegisteredTestDevice())
        return ProductionAuthController(
            installIdentityOwner = InstallDeviceIdentityOwner(
                installStore,
                InstallDeviceIdentityFactory(
                    randomId = sequenceOf("install-1", "seed-1", "uuid-1").iterator()::next,
                    deviceCode = { "android-test" },
                    midFromProviderSeed = { "mid-1" },
                ),
            ),
            credentialStore = credentials,
            gateway = gateway,
            generationAuthority = SessionGenerationAuthority(namespace = sessionNamespace),
            commitProbe = commitProbe,
            invalidationProbe = invalidationProbe,
            secureSessionValidator = secureSessionValidator,
        )
    }
}

private class CountingKugouAuthTransport : KugouAuthTransport {
    val executeCount = AtomicInteger()

    override suspend fun execute(request: Request): AuthGatewayResult<KugouAuthHttpResponse> {
        executeCount.incrementAndGet()
        return AuthGatewayResult.Failure(AuthFailure.Network)
    }
}

private class BlockingAuthRuntimePublicationProbe(
    private val shouldBlock: (ProductionAuthState) -> Boolean,
) : AuthRuntimePublicationProbe {
    private val armed = AtomicBoolean(false)
    private val blocked = CountDownLatch(1)
    private val release = CountDownLatch(1)

    fun arm() {
        check(armed.compareAndSet(false, true))
    }

    override fun beforePublish(state: ProductionAuthState) {
        if (!armed.get() || !shouldBlock(state) || !armed.compareAndSet(true, false)) return
        blocked.countDown()
        check(release.await(5, TimeUnit.SECONDS)) { "Timed out waiting to release Auth runtime publication." }
    }

    fun awaitBlocked() {
        assertTrue("Auth runtime publication did not reach the deterministic barrier.", blocked.await(5, TimeUnit.SECONDS))
    }

    fun release() {
        release.countDown()
    }
}

private class RaceAmplifyingInstallStore(
    private val value: AtomicReference<InstallDeviceIdentity?>,
    private val firstTwoLoads: CountDownLatch,
    override val processAuthorityKey: String,
) : InstallDeviceIdentityStore {

    override fun load(): InstallDeviceIdentity? {
        val snapshot = value.get()
        if (snapshot == null && firstTwoLoads.count > 0L) {
            firstTwoLoads.countDown()
            firstTwoLoads.await(250, TimeUnit.MILLISECONDS)
        }
        return snapshot
    }

    override fun replace(identity: InstallDeviceIdentity) {
        value.set(identity)
    }
}

private class MemoryCredentialBlobStore(initial: String? = null) : CredentialBlobStore {
    private var value: String? = initial
    override fun read(): String? = value
    override fun replace(value: String) { this.value = value }
    override fun clear() { value = null }
}

private class FailureAtomicBlobStore : CredentialBlobStore {
    private var value: String? = null
    var failNextReplace: Boolean = false

    override fun read(): String? = value

    override fun replace(value: String) {
        if (failNextReplace) {
            failNextReplace = false
            throw IllegalStateException("simulated atomic replacement failure")
        }
        this.value = value
    }

    override fun clear() { value = null }
}

private class PrefixCredentialCipher : CredentialEnvelopeCipher {
    override fun encrypt(plaintext: String): String = "encrypted:$plaintext"
    override fun decrypt(ciphertext: String): String = ciphertext.removePrefix("encrypted:")
}

private class ThrowingCredentialCipher : CredentialEnvelopeCipher {
    override fun encrypt(plaintext: String): String = error("unused")
    override fun decrypt(ciphertext: String): String = error("simulated keystore/decryption failure")
}

private class RecordingCredentialCipher : CredentialEnvelopeCipher {
    var lastPlaintext: String? = null
    override fun encrypt(plaintext: String): String {
        lastPlaintext = plaintext
        return "ciphertext"
    }
    override fun decrypt(ciphertext: String): String = error("unused")
}

private class BlockingAuthCommitProbe(
    private val kindToBlock: AuthCommitKind,
    private val blockedIdentity: String? = null,
) : AuthCommitProbe {
    private val reached = CountDownLatch(1)
    private val release = CountDownLatch(1)

    override fun beforeCommit(kind: AuthCommitKind, candidateIdentity: AccountIdentity?) {
        if (kind != kindToBlock) return
        if (blockedIdentity != null && candidateIdentity?.nativeUserId != blockedIdentity) return
        reached.countDown()
        check(release.await(3, TimeUnit.SECONDS)) { "Timed out waiting to release auth commit probe." }
    }

    fun awaitReached() {
        check(reached.await(3, TimeUnit.SECONDS)) { "Auth commit boundary was not reached." }
    }

    fun release() {
        release.countDown()
    }
}

private class LoginByPhoneGateway : FakeGatewayBase() {
    override suspend fun loginBySms(
        phone: MainlandChinaPhone,
        verificationCode: String,
        device: InstallDeviceIdentity,
    ): AuthGatewayResult<AccountCredentialEnvelope> {
        val suffix = if (phone.digits == "13800138000") "a" else "b"
        return AuthGatewayResult.Success(
            AccountCredentialEnvelope(
                AccountIdentity(AccountProvider.KUGOU, "user-$suffix"),
                token = "token-$suffix",
                credentialVersion = 1,
            ),
        )
    }
}

private class QrGateway(
    private val credential: AccountCredentialEnvelope,
) : FakeGatewayBase() {
    override suspend fun createQrChallenge(device: InstallDeviceIdentity): AuthGatewayResult<QrLoginChallenge> =
        AuthGatewayResult.Success(QrLoginChallenge("qr-a"))

    override suspend fun pollQrChallenge(
        challenge: QrLoginChallenge,
        device: InstallDeviceIdentity,
    ): AuthGatewayResult<QrPollResult> = AuthGatewayResult.Success(QrPollResult.Authorized(credential))
}

private class RefreshingQrGateway(
    private val credentialA: AccountCredentialEnvelope,
    private val credentialB: AccountCredentialEnvelope,
) : FakeGatewayBase() {
    private var createCount = 0
    private val pollAStarted = CountDownLatch(1)
    private val releasePollA = CountDownLatch(1)

    override suspend fun createQrChallenge(device: InstallDeviceIdentity): AuthGatewayResult<QrLoginChallenge> =
        AuthGatewayResult.Success(QrLoginChallenge(if (createCount++ == 0) "qr-a" else "qr-b"))

    override suspend fun pollQrChallenge(
        challenge: QrLoginChallenge,
        device: InstallDeviceIdentity,
    ): AuthGatewayResult<QrPollResult> {
        if (challenge.key == "qr-a") {
            pollAStarted.countDown()
            check(releasePollA.await(3, TimeUnit.SECONDS)) { "Timed out waiting to release QR A poll." }
            return AuthGatewayResult.Success(QrPollResult.Authorized(credentialA))
        }
        return AuthGatewayResult.Success(QrPollResult.Authorized(credentialB))
    }

    fun awaitPollAStarted() {
        check(pollAStarted.await(3, TimeUnit.SECONDS)) { "QR A poll did not start." }
    }

    fun releasePollA() {
        releasePollA.countDown()
    }
}

private class MemoryInstallStore(initial: InstallDeviceIdentity? = null) : InstallDeviceIdentityStore {
    private val value = AtomicReference<InstallDeviceIdentity?>(initial)
    override fun load(): InstallDeviceIdentity? = value.get()
    override fun replace(identity: InstallDeviceIdentity) { value.set(identity) }
}

private class MemoryCredentialStore(initial: AccountCredentialEnvelope? = null) : AccountCredentialStore {
    private val value = AtomicReference(initial)
    override fun load(): AccountCredentialEnvelope? = value.get()
    override fun replace(envelope: AccountCredentialEnvelope) { value.set(envelope) }
    override fun clear() { value.set(null) }
}

private class AuthDomainNamespacedCredentialStore(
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

private open class FakeGatewayBase : AuthProviderGateway {
    override suspend fun registerDevice(
        device: InstallDeviceIdentity,
        credential: AccountCredentialEnvelope?,
    ): AuthGatewayResult<DeviceRegistrationResult> = AuthGatewayResult.Failure(AuthFailure.ProviderFailure(null, "unused"))

    override suspend fun createQrChallenge(device: InstallDeviceIdentity): AuthGatewayResult<QrLoginChallenge> =
        AuthGatewayResult.Failure(AuthFailure.ProviderFailure(null, "unused"))

    override suspend fun pollQrChallenge(
        challenge: QrLoginChallenge,
        device: InstallDeviceIdentity,
    ): AuthGatewayResult<QrPollResult> = AuthGatewayResult.Failure(AuthFailure.ProviderFailure(null, "unused"))

    override suspend fun sendSmsCode(
        phone: MainlandChinaPhone,
        device: InstallDeviceIdentity,
    ): AuthGatewayResult<SmsSendReceipt> = AuthGatewayResult.Failure(AuthFailure.ProviderFailure(null, "unused"))

    override suspend fun loginBySms(
        phone: MainlandChinaPhone,
        verificationCode: String,
        device: InstallDeviceIdentity,
    ): AuthGatewayResult<AccountCredentialEnvelope> = AuthGatewayResult.Failure(AuthFailure.ProviderFailure(null, "unused"))
}

private class FakeGateway(
    validate: suspend (AccountCredentialEnvelope) -> AuthGatewayResult<AccountCredentialEnvelope> = {
        AuthGatewayResult.Failure(AuthFailure.ProviderFailure(null, "unused"))
    },
) : FakeGatewayBase(), SecureSessionValidator {
    private val validation = validate
    override val isConfiguredByEvidence: Boolean = true

    override suspend fun validate(
        credential: AccountCredentialEnvelope,
        device: InstallDeviceIdentity,
    ): AuthGatewayResult<AccountCredentialEnvelope> = validation(credential)
}

private class RecordingSecureSessionValidator(
    private val configured: Boolean,
) : SecureSessionValidator {
    var validateCalls: Int = 0
    override val isConfiguredByEvidence: Boolean
        get() = configured

    override suspend fun validate(
        credential: AccountCredentialEnvelope,
        device: InstallDeviceIdentity,
    ): AuthGatewayResult<AccountCredentialEnvelope> {
        validateCalls += 1
        return AuthGatewayResult.Success(credential)
    }
}

private class CancelRecordingGateway : FakeGatewayBase() {
    var cancelCalls = 0

    override fun cancelActiveRequests() {
        cancelCalls += 1
    }
}
