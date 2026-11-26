package com.wenking.samoyedmusic.feature.account.auth

import com.wenking.samoyedmusic.core.remote.KugouBackend
import com.wenking.samoyedmusic.data.remote.kugou.auth.LITE_CREDENTIAL_PROFILE
import com.wenking.samoyedmusic.data.remote.kugou.auth.LITE_DAILY_VIP_CLAIM_ENDPOINT
import com.wenking.samoyedmusic.data.remote.kugou.auth.LITE_VIP_ENTITLEMENT_ENDPOINT
import com.wenking.samoyedmusic.data.remote.kugou.auth.LiteDailyVipClaimOutcome
import java.time.Instant
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class LiteDailyVipClaimOwnerTest {
    @Test
    fun liteLoginDrivesOnePostAndProviderEntitlementRead() = runTest {
        val fixture = Fixture(backgroundScope)
        val (runtime, owner) = fixture.start()
        runCurrent()
        assertTrue(fixture.requests.isEmpty())

        fixture.login(runtime, "42")
        repeat(10) { owner.onAppForeground() }
        runCurrent()
        assertEquals(
            listOf("POST" to LITE_DAILY_VIP_CLAIM_ENDPOINT, "GET" to LITE_VIP_ENTITLEMENT_ENDPOINT),
            fixture.requests.map { (_, request) -> request.method to request.endpoint },
        )
        assertTrue(fixture.requests.all { (_, request) -> request.backend == KugouBackend.LITE })
        assertEquals(LiteDailyVipClaimOutcome.CLAIMED, fixture.store.read(account("42"))?.outcome)
        assertTrue(fixture.diagnostics.contains("entitlement=AVAILABLE"))
    }

    @Test
    fun coldRestoreUsesPersistedSuccessUntilBeijingMidnightAcrossActivityAndProcessRecreation() = runTest {
        val store = MemoryClaimStore()
        val first = Fixture(backgroundScope, store).apply { storedCredential = credential("42") }
        val (_, owner) = first.start()
        runCurrent()
        assertEquals(listOf("2026-11-25"), first.postDays())
        owner.onAppForeground()
        runCurrent()
        assertEquals(1, first.postDays().size)

        val second = Fixture(backgroundScope, store).apply { storedCredential = credential("42") }
        val (_, restartedOwner) = second.start()
        runCurrent()
        assertTrue(second.requests.isEmpty())

        second.now = Instant.parse("2026-11-25T16:00:00Z")
        restartedOwner.onAppForeground()
        runCurrent()
        assertEquals(listOf("2026-11-26"), second.postDays())
    }

    @Test
    fun explicitAlreadyClaimedIsPersistedIndependentlyPerLiteAccount() = runTest {
        val fixture = Fixture(backgroundScope)
        fixture.respond = { _, _ -> AuthenticatedResponse(200, """{"status":0,"error_code":131001}""") }
        val (runtime, _) = fixture.start()
        fixture.login(runtime, "42")
        runCurrent()
        fixture.login(runtime, "73")
        runCurrent()
        fixture.login(runtime, "42")
        runCurrent()
        assertEquals(listOf("42", "73"), fixture.postAccounts())
        assertEquals(LiteDailyVipClaimOutcome.ALREADY_CLAIMED, fixture.store.read(account("42"))?.outcome)
        assertEquals(LiteDailyVipClaimOutcome.ALREADY_CLAIMED, fixture.store.read(account("73"))?.outcome)
    }

    @Test
    fun standardLoginDoesNotTriggerLiteEvenForTheSameNativeAccountId() = runTest {
        val fixture = Fixture(backgroundScope)
        val (_, owner) = fixture.start()
        val standard = fixture.runtime(KugouSessionNamespace.STANDARD)
        fixture.login(standard, "42")
        owner.onAppForeground()
        runCurrent()
        assertTrue(fixture.requests.isEmpty())
        assertNull(fixture.store.read(account("42")))
    }

    @Test
    fun logoutCancelsTheOldAttemptAndOnlyTheNextAccountCanPublish() = runTest {
        val fixture = Fixture(backgroundScope)
        val cancelled = CompletableDeferred<Unit>()
        fixture.respond = { uid, _ ->
            if (uid == "42") {
                try {
                    awaitCancellation()
                } finally {
                    cancelled.complete(Unit)
                }
            }
            AuthenticatedResponse(200, """{"status":1}""")
        }
        val (runtime, owner) = fixture.start()
        fixture.login(runtime, "42")
        runCurrent()
        assertEquals(listOf("42"), fixture.postAccounts())

        runtime.logout()
        owner.onAppForeground()
        runCurrent()
        assertTrue(cancelled.isCompleted)
        assertNull(fixture.store.read(account("42"))?.outcome)

        fixture.login(runtime, "73")
        runCurrent()
        assertEquals(listOf("42", "73"), fixture.postAccounts())
        assertEquals(LiteDailyVipClaimOutcome.CLAIMED, fixture.store.read(account("73"))?.outcome)
        assertEquals(1, fixture.requests.count { (_, request) -> request.method == "GET" })
    }

    @Test
    fun lateReplyFromSupersededGenerationCannotConfirmTheOldAccount() = runTest {
        val fixture = Fixture(backgroundScope)
        val reply = CompletableDeferred<Unit>()
        fixture.respond = { uid, _ ->
            if (uid == "42") reply.await()
            AuthenticatedResponse(200, """{"status":1}""")
        }
        val (runtime, _) = fixture.start()
        fixture.login(runtime, "42")
        runCurrent()
        fixture.login(runtime, "73")
        reply.complete(Unit)
        runCurrent()

        assertNull(fixture.store.read(account("42"))?.outcome)
        assertEquals(LiteDailyVipClaimOutcome.CLAIMED, fixture.store.read(account("73"))?.outcome)
        assertEquals(listOf("73"), fixture.requests.filter { (_, request) -> request.method == "GET" }.map { it.first })
    }

    @Test
    fun ambiguousFailureGetsOneCooledForegroundRetryEvenAcrossProcessRestarts() = runTest {
        val store = MemoryClaimStore()
        val first = Fixture(backgroundScope, store).apply {
            storedCredential = credential("42")
            respond = { _, _ -> AuthenticatedResponse(599, "", transportFailure = AuthFailure.Timeout) }
        }
        val (_, owner) = first.start()
        runCurrent()
        repeat(20) { owner.onAppForeground() }
        runCurrent()
        assertEquals(1, first.postDays().size)
        assertEquals(LiteDailyVipClaimOutcome.TRANSPORT_FAILURE, store.read(account("42"))?.outcome)
        assertTrue(first.diagnostics.contains("entitlement=AVAILABLE"))

        val second = Fixture(backgroundScope, store).apply {
            storedCredential = credential("42")
            respond = { _, _ -> AuthenticatedResponse(200, """{"unrecognized":true}""") }
        }
        val (_, restartedOwner) = second.start()
        runCurrent()
        assertTrue(second.requests.isEmpty())
        second.now = second.now.plusSeconds(601)
        runCurrent()
        assertTrue(second.requests.isEmpty())
        restartedOwner.onAppForeground()
        runCurrent()
        assertEquals(1, second.postDays().size)
        assertEquals(LiteDailyVipClaimOutcome.UNKNOWN_RESPONSE, store.read(account("42"))?.outcome)
        second.now = second.now.plusSeconds(601)
        restartedOwner.onAppForeground()
        runCurrent()
        assertEquals(1, second.postDays().size)
    }

    @Test
    fun aNewGenerationForTheSameAccountCanRetryAnExplicitAuthRejection() = runTest {
        val fixture = Fixture(backgroundScope)
        fixture.respond = { _, _ -> AuthenticatedResponse(401, "") }
        val (runtime, owner) = fixture.start()
        fixture.login(runtime, "42")
        runCurrent()
        assertEquals(LiteDailyVipClaimOutcome.AUTH_REJECTED, fixture.store.read(account("42"))?.outcome)

        owner.onAppForeground()
        runCurrent()
        assertEquals(listOf("42"), fixture.postAccounts())

        runtime.logout()
        fixture.login(runtime, "42")
        runCurrent()
        assertEquals(listOf("42", "42"), fixture.postAccounts())
        assertEquals(2, fixture.store.read(account("42"))?.attempts)

        runtime.logout()
        fixture.login(runtime, "42")
        runCurrent()
        assertEquals(listOf("42", "42"), fixture.postAccounts())
    }

    @Test
    fun providerRestrictionNeverBecomesSuccessOrAnAutomaticReplay() = runTest {
        val fixture = Fixture(backgroundScope)
        fixture.respond = { _, _ -> AuthenticatedResponse(200, """{"status":0,"error_code":20028}""") }
        val (runtime, owner) = fixture.start()
        fixture.login(runtime, "42")
        runCurrent()
        fixture.now = fixture.now.plusSeconds(601)
        owner.onAppForeground()
        runCurrent()
        assertEquals(1, fixture.requests.size)
        assertEquals(LiteDailyVipClaimOutcome.RESTRICTED, fixture.store.read(account("42"))?.outcome)
    }

    @Test
    fun restoringAndChangingSessionsWaitForTheForeground() = runTest {
        val fixture = Fixture(backgroundScope).apply { storedCredential = credential("42") }
        val (runtime, owner) = fixture.start(foreground = false)
        runCurrent()
        assertTrue(fixture.requests.isEmpty())
        owner.onAppForeground()
        runCurrent()
        assertEquals(listOf("42"), fixture.postAccounts())

        owner.onAppBackground()
        fixture.login(runtime, "73")
        runCurrent()
        assertEquals(listOf("42"), fixture.postAccounts())
        owner.onAppForeground()
        runCurrent()
        assertEquals(listOf("42", "73"), fixture.postAccounts())
    }

    @Test
    fun uncertainPostWaitsUntilItsAttemptCanBeStoredDurably() = runTest {
        val store = MemoryClaimStore().apply { rejectWrites = true }
        val fixture = Fixture(backgroundScope, store)
        val (runtime, owner) = fixture.start()
        fixture.login(runtime, "42")
        runCurrent()
        assertTrue(fixture.requests.isEmpty())
        assertTrue(fixture.diagnostics.contains("storage=RESERVATION_FAILED"))

        store.rejectWrites = false
        owner.onAppForeground()
        runCurrent()
        assertEquals(listOf("42"), fixture.postAccounts())
        assertEquals(LiteDailyVipClaimOutcome.CLAIMED, store.read(account("42"))?.outcome)
    }

    private class Fixture(
        private val scope: CoroutineScope,
        val store: MemoryClaimStore = MemoryClaimStore(),
    ) {
        var now: Instant = Instant.parse("2026-11-25T15:30:00Z")
        var storedCredential: AccountCredentialEnvelope? = null
        private var standardCredential: AccountCredentialEnvelope? = null
        private var loginCredential = credential("42")
        val requests = mutableListOf<Pair<String, AuthenticatedRequest>>()
        val diagnostics = mutableListOf<String>()
        var respond: suspend (String, AuthenticatedRequest) -> AuthenticatedResponse =
            { _, _ -> AuthenticatedResponse(200, """{"status":1}""") }

        fun start(foreground: Boolean = true): Pair<ProductionAuthRuntime, LiteDailyVipClaimOwner> {
            val runtime = runtime(KugouSessionNamespace.LITE)
            val owner = LiteDailyVipClaimOwner(runtime, scope, store, { now }) { diagnostics += it }
            if (foreground) owner.onAppForeground()
            return runtime to owner
        }

        fun runtime(namespace: KugouSessionNamespace): ProductionAuthRuntime {
            val device = InstallDeviceIdentity("install", "seed", "123", "uuid", "fixture", null)
            val identityStore = object : InstallDeviceIdentityStore {
                override fun load() = device
                override fun replace(identity: InstallDeviceIdentity) = error("Unexpected registration.")
            }
            val credentials = object : NamespacedAccountCredentialStore {
                override fun load(namespace: KugouSessionNamespace): AccountCredentialEnvelope? =
                    if (namespace == KugouSessionNamespace.LITE) storedCredential else standardCredential

                override fun replace(namespace: KugouSessionNamespace, envelope: AccountCredentialEnvelope) {
                    if (namespace == KugouSessionNamespace.LITE) storedCredential = envelope
                    else standardCredential = envelope
                }

                override fun clear(namespace: KugouSessionNamespace) {
                    if (namespace == KugouSessionNamespace.LITE) storedCredential = null
                    else standardCredential = null
                }

                override fun snapshot() = listOfNotNull(
                    storedCredential?.let { KugouSessionNamespace.LITE to it },
                    standardCredential?.let { KugouSessionNamespace.STANDARD to it },
                ).toMap()
            }
            val gateway = object : AuthProviderGateway {
                override suspend fun registerDevice(
                    device: InstallDeviceIdentity,
                    credential: AccountCredentialEnvelope?,
                ): AuthGatewayResult<DeviceRegistrationResult> = error("Unexpected registration.")

                override suspend fun createQrChallenge(
                    device: InstallDeviceIdentity,
                ): AuthGatewayResult<QrLoginChallenge> = error("Unexpected QR operation.")

                override suspend fun pollQrChallenge(
                    challenge: QrLoginChallenge,
                    device: InstallDeviceIdentity,
                ): AuthGatewayResult<QrPollResult> = error("Unexpected QR operation.")

                override suspend fun sendSmsCode(
                    phone: MainlandChinaPhone,
                    device: InstallDeviceIdentity,
                ) = AuthGatewayResult.Success(SmsSendReceipt())

                override suspend fun loginBySms(
                    phone: MainlandChinaPhone,
                    verificationCode: String,
                    device: InstallDeviceIdentity,
                ) = AuthGatewayResult.Success(loginCredential)

                override fun authenticatedExecutor(
                    credential: AccountCredentialEnvelope,
                    device: InstallDeviceIdentity,
                ) = AuthenticatedRequestExecutor { request ->
                    val uid = credential.accountIdentity.nativeUserId
                    requests += uid to request
                    if (request.endpoint == LITE_VIP_ENTITLEMENT_ENDPOINT) {
                        AuthenticatedResponse(200, """{"status":1,"data":{"userid":$uid,"vip_type":0}}""")
                    } else {
                        respond(uid, request)
                    }
                }
            }
            val controller = ProductionAuthController(
                installIdentityOwner = InstallDeviceIdentityOwner(identityStore, InstallDeviceIdentityFactory()),
                credentialStore = credentials,
                gateway = gateway,
                secureSessionValidator = object : SecureSessionValidator {
                    override val isConfiguredByEvidence = true
                    override suspend fun validate(
                        credential: AccountCredentialEnvelope,
                        device: InstallDeviceIdentity,
                    ) = AuthGatewayResult.Success(credential)
                },
                generationAuthority = SessionGenerationAuthority(namespace = namespace),
                deviceRegistrationPolicy = AuthDeviceRegistrationPolicy { _, _ -> true },
            )
            return ProductionAuthRuntime(controller, scope, dispatchRegistryFactory = { runtime ->
                val current = KugouRuntimeSessionScope.fromRuntime(runtime)
                if (namespace == KugouSessionNamespace.LITE) {
                    KugouRuntimeSessionRegistry(KugouRuntimeSessionScope.loggedOut(KugouSessionNamespace.STANDARD), current)
                } else {
                    KugouRuntimeSessionRegistry(current, KugouRuntimeSessionScope.loggedOut(KugouSessionNamespace.LITE))
                }
            })
        }

        suspend fun login(runtime: ProductionAuthRuntime, uid: String) {
            loginCredential = credential(uid, runtime.sessionNamespace)
            val phone = requireNotNull(MainlandChinaPhone.parse("13800138000"))
            assertTrue(runtime.loginOperations.sendSmsCode(phone) is AuthGatewayResult.Success)
            assertTrue(runtime.loginOperations.loginBySms(phone, "123456") is AuthGatewayResult.Success)
        }

        fun postDays() = requests.filter { (_, request) -> request.method == "POST" }
            .map { (_, request) -> request.query.getValue("receive_day") }

        fun postAccounts() = requests.filter { (_, request) -> request.method == "POST" }.map { it.first }
    }

    private class MemoryClaimStore : LiteDailyVipClaimStore {
        private val records = mutableMapOf<AccountIdentity, LiteDailyVipClaimRecord>()
        var rejectWrites = false

        override fun read(account: AccountIdentity): LiteDailyVipClaimRecord? = records[account]

        override fun write(account: AccountIdentity, record: LiteDailyVipClaimRecord): Boolean {
            if (rejectWrites) return false
            records[account] = record
            return true
        }
    }

    private companion object {
        fun account(uid: String) = AccountIdentity(AccountProvider.KUGOU, uid)
        fun credential(uid: String, namespace: KugouSessionNamespace = KugouSessionNamespace.LITE) =
            AccountCredentialEnvelope(
                account(uid),
                "fixture-token",
                protocolProfile = if (namespace == KugouSessionNamespace.LITE) LITE_CREDENTIAL_PROFILE
                    else "kugou-standard-android",
                credentialVersion = 1,
            )
    }
}
