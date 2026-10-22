package com.wenking.samoyedmusic.feature.account.auth

import com.wenking.samoyedmusic.data.remote.kugou.auth.KugouAuthHttpResponse
import com.wenking.samoyedmusic.data.remote.kugou.auth.OkHttpKugouAuthTransport
import com.wenking.samoyedmusic.data.remote.kugou.auth.KugouLiteAuthProviderGateway
import com.wenking.samoyedmusic.data.remote.kugou.auth.LITE_CREDENTIAL_PROFILE
import com.wenking.samoyedmusic.data.remote.kugou.auth.liteVipEntitlementRequest
import java.io.IOException
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import okhttp3.Call
import okhttp3.Callback
import okhttp3.EventListener
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Timeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.reflect.KClass

class AuthenticatedDispatchCoordinatorTest {
    @Test fun scopedAdapterAdmissionUsesControllerGenerationAndCannotSurviveLogout() = runBlocking {
        val fixture = fixture(RecordingCallFactory(), probe = {})
        val context = fixture.context()
        val captured = requireNotNull(fixture.controller.dispatchAdmissionIfCurrent(context))
        assertTrue(captured.isCurrent())
        fixture.controller.logout()
        org.junit.Assert.assertNull(fixture.controller.dispatchAdmissionIfCurrent(context))
        assertTrue(!captured.isCurrent())
        var starts = 0
        org.junit.Assert.assertNull(captured.admit(AuthenticatedDispatchCancellation {}, { true }) { starts++ })
        assertEquals(0, starts)
    }

    @Test
    fun liteVipGatewayUsesAtomicGenerationAdmissionBeforeTransportEnqueue() = runBlocking {
        val attempted = CountDownLatch(1)
        val release = CountDownLatch(1)
        val calls = RecordingCallFactory()
        val transport = OkHttpKugouAuthTransport(calls) { stage ->
            if (stage == AuthenticatedDispatchStage.ADMISSION_ATTEMPT) {
                attempted.countDown()
                assertTrue(release.await(3, TimeUnit.SECONDS))
            }
        }
        val gateway = KugouLiteAuthProviderGateway(transport = transport)
        val credential = AccountCredentialEnvelope(
            accountIdentity = AccountIdentity(AccountProvider.KUGOU, "42"),
            token = "synthetic-lite-token",
            protocolProfile = LITE_CREDENTIAL_PROFILE,
            credentialVersion = 1,
        )
        val device = InstallDeviceIdentity(
            installationId = "lite-dispatch-install",
            providerSeed = "lite-dispatch-seed",
            mid = "must-not-be-used",
            uuid = "lite-dispatch-uuid",
            deviceCode = "lite-dispatch-device",
            dfid = "lite-dispatch-dfid",
        )
        val executor = gateway.authenticatedExecutor(credential, device) as DispatchAwareAuthenticatedExecutor
        val transitionLock = Any()
        val generations = SessionGenerationAuthority(namespace = KugouSessionNamespace.LITE)
        val coordinator = AuthenticatedDispatchCoordinator(transitionLock, generations)
        val admission = coordinator.binding(
            generations.current(),
            com.wenking.samoyedmusic.core.remote.KugouBackend.LITE,
        )
        val result = async(Dispatchers.Default) {
            executor.executeBound(liteVipEntitlementRequest(), admission)
        }
        assertTrue(attempted.await(3, TimeUnit.SECONDS))

        synchronized(transitionLock) {
            generations.advance()
            coordinator.detachSupersededLocked()
        }
        release.countDown()

        assertEquals(
            AUTHENTICATED_RESPONSE_STALE_SESSION_STATUS,
            withTimeout(3000) { result.await() }.statusCode,
        )
        assertEquals(0, calls.calls.single().enqueueCount.get())
    }

    private val request = AuthenticatedRequest(
        backend = com.wenking.samoyedmusic.core.remote.KugouBackend.STANDARD,
        purpose = AuthenticatedRequestPurpose("offline-dispatch-test"),
        endpoint = "https://example.invalid/offline",
    )

    @Test
    fun concurrentBindings_executeThroughOwnCoordinators_andInvalidateOnlyCapturedRuntime() = kotlinx.coroutines.test.runTest {
        val standardCalls = RecordingCallFactory()
        val liteCalls = RecordingCallFactory()
        val standardFixture = fixture(standardCalls, KugouSessionNamespace.STANDARD, {})
        val liteFixture = fixture(liteCalls, KugouSessionNamespace.LITE, {})
        lateinit var registry: KugouRuntimeSessionRegistry
        val standardRuntime = ProductionAuthRuntime(standardFixture.controller, this, dispatchRegistryFactory = { registry })
        val liteRuntime = ProductionAuthRuntime(liteFixture.controller, this, dispatchRegistryFactory = { registry })
        registry = KugouRuntimeSessionRegistry(KugouRuntimeSessionScope.fromRuntime(standardRuntime), KugouRuntimeSessionScope.fromRuntime(liteRuntime))
        advanceUntilIdle()
        val resolver = standardRuntime.dispatchResolver
        val standard = (resolver.resolve(com.wenking.samoyedmusic.core.remote.KugouBackend.STANDARD) as KugouAuthenticatedDispatchResolution.Ready).binding
        val lite = (resolver.resolve(com.wenking.samoyedmusic.core.remote.KugouBackend.LITE) as KugouAuthenticatedDispatchResolution.Ready).binding
        val standardContext = requireNotNull(standardRuntime.authenticatedRequestContext)
        val liteGeneration = lite.context.sessionGeneration
        val standardRequest = request.copy(endpoint = "https://example.invalid/standard")
        val liteRequest = request.copy(backend = com.wenking.samoyedmusic.core.remote.KugouBackend.LITE, endpoint = "https://example.invalid/lite")
        val standardWork = async(Dispatchers.Default) { standardContext.executor.execute(standardRequest) }
        val liteWork = async(Dispatchers.Default) { lite.execute(liteRequest) }
        awaitCalls(standardCalls, 1)
        awaitCalls(liteCalls, 1)
        assertEquals("/standard", standardCalls.calls.single().request().url.encodedPath)
        assertEquals("/lite", liteCalls.calls.single().request().url.encodedPath)
        assertEquals(KugouSessionNamespace.STANDARD, standard.sessionNamespace)
        assertEquals(KugouSessionNamespace.LITE, lite.sessionNamespace)
        assertEquals(ProviderSessionInvalidationResult.Invalidated, lite.invalidateProviderSession(ProviderSessionInvalidation.Revoked))
        assertEquals(1, liteCalls.calls.single().cancelCount.get())
        assertEquals(0, standardCalls.calls.single().cancelCount.get())
        assertTrue(standardRuntime.isCurrent(standardContext))
        assertEquals(liteGeneration, lite.context.sessionGeneration)
        assertTrue(liteRuntime.state.value is ProductionAuthState.ReAuthRequired)
        liteCalls.calls.single().lateSuccess()
        standardCalls.calls.single().lateSuccess()
        assertEquals(AUTHENTICATED_RESPONSE_STALE_SESSION_STATUS, withTimeout(3000) { liteWork.await() }.statusCode)
        assertEquals(200, withTimeout(3000) { standardWork.await() }.statusCode)
        assertEquals(ProviderSessionInvalidationResult.Stale, lite.invalidateProviderSession(ProviderSessionInvalidation.Revoked))
        assertTrue(standardRuntime.isCurrent(standardContext))
    }

    @Test
    fun transitionBeforeAdmissionRejectsWithoutEnqueue() = runBlocking {
        val attempted = CountDownLatch(1)
        val release = CountDownLatch(1)
        val calls = RecordingCallFactory()
        val fixture = fixture(calls) { stage ->
            if (stage == AuthenticatedDispatchStage.ADMISSION_ATTEMPT) {
                attempted.countDown()
                assertTrue(release.await(3, TimeUnit.SECONDS))
            }
        }
        val old = fixture.context()
        val result = async(Dispatchers.Default) { old.executor.execute(request) }
        assertTrue(attempted.await(3, TimeUnit.SECONDS))

        fixture.controller.logout()
        release.countDown()

        assertEquals(AUTHENTICATED_RESPONSE_STALE_SESSION_STATUS, withTimeout(3000) { result.await() }.statusCode)
        assertEquals(0, calls.calls.single().enqueueCount.get())
        assertSame(ProductionAuthState.LoggedOut, fixture.controller.state)
    }

    @Test
    fun coroutineCancellationBeforeAdmissionNeverEnqueues() = runBlocking {
        val callPrepared = CountDownLatch(1)
        val continueToAdmission = CountDownLatch(1)
        val calls = RecordingCallFactory()
        val transitionLock = Any()
        val generations = SessionGenerationAuthority(7L)
        val coordinator = AuthenticatedDispatchCoordinator(transitionLock, generations)
        val transport = OkHttpKugouAuthTransport(calls) { stage ->
            if (stage == AuthenticatedDispatchStage.CALL_PREPARED) {
                callPrepared.countDown()
                assertTrue(continueToAdmission.await(3, TimeUnit.SECONDS))
            }
        }
        val result = async(Dispatchers.Default) {
            transport.executeAuthenticated(
                Request.Builder().url("https://example.invalid/pre-admission-cancel").build(),
                coordinator.binding(generations.current(), com.wenking.samoyedmusic.core.remote.KugouBackend.STANDARD),
            )
        }
        assertTrue(callPrepared.await(3, TimeUnit.SECONDS))
        val call = calls.calls.single()

        result.cancel()
        assertTrue(result.isCancelled)
        continueToAdmission.countDown()
        result.join()

        assertTrue(result.isCancelled)
        assertEquals(0, call.enqueueCount.get())
        assertEquals(0, coordinator.activeLeaseCount())
        assertEquals(1, call.cancelCount.get())
        assertTrue(!call.hasCallback())
    }

    @Test
    fun coordinatorRegistrySurfaceUsesOpaqueCancellationCapabilityOnly() {
        val forbidden = setOf(
            Call::class.java,
            Request::class.java,
            AuthenticatedRequest::class.java,
        )
        val productionTypes = listOf(
            AuthenticatedDispatchCoordinator::class.java,
            AuthenticatedDispatchCoordinator.Lease::class.java,
            AuthenticatedDispatchAdmission::class.java,
        )
        val exposedTypes = buildList {
            productionTypes.forEach { type ->
                addAll(type.declaredFields.map { it.type })
                type.declaredMethods.forEach { method ->
                    add(method.returnType)
                    addAll(method.parameterTypes)
                }
            }
        }

        assertTrue(exposedTypes.none(forbidden::contains))
        assertTrue(
            AuthenticatedDispatchCoordinator.Lease::class.java.declaredFields
                .any { it.type == AuthenticatedDispatchCancellation::class.java },
        )
    }

    @Test
    fun reloginOrAccountSwitchBeforeAdmissionRejectsOldWithoutEnqueue() = runBlocking {
        for (replacement in listOf("user-a", "user-b")) {
            val attempted = CountDownLatch(1)
            val release = CountDownLatch(1)
            val calls = RecordingCallFactory()
            val fixture = fixture(calls) { stage ->
                if (stage == AuthenticatedDispatchStage.ADMISSION_ATTEMPT) {
                    attempted.countDown()
                    assertTrue(release.await(3, TimeUnit.SECONDS))
                }
            }
            val old = fixture.context()
            val result = async(Dispatchers.Default) { old.executor.execute(request) }
            assertTrue(attempted.await(3, TimeUnit.SECONDS))

            fixture.gateway.nextCredential = credential(replacement, 2)
            fixture.login()
            release.countDown()

            assertEquals(AUTHENTICATED_RESPONSE_STALE_SESSION_STATUS, withTimeout(3000) { result.await() }.statusCode)
            assertEquals(0, calls.calls.single().enqueueCount.get())
            assertEquals(replacement, fixture.context().accountIdentity.nativeUserId)
        }
    }

    @Test
    fun admittedCallIsCancelledOnLogoutAndLateResponseIsFenced() = runBlocking {
        val admitted = CountDownLatch(1)
        val calls = RecordingCallFactory()
        val fixture = fixture(calls) { if (it == AuthenticatedDispatchStage.ADMITTED_AND_STARTED) admitted.countDown() }
        val old = fixture.context()
        val result = async(Dispatchers.Default) { old.executor.execute(request) }
        assertTrue(admitted.await(3, TimeUnit.SECONDS))
        val call = calls.calls.single()

        fixture.controller.logout()

        assertEquals(1, call.cancelCount.get())
        assertEquals(1, call.enqueueCount.get())
        call.lateSuccess()
        assertEquals(AUTHENTICATED_RESPONSE_STALE_SESSION_STATUS, withTimeout(3000) { result.await() }.statusCode)
    }

    @Test
    fun sameAccountReloginCancelsOldButNewGenerationCanDispatch() = runBlocking {
        val admitted = CountDownLatch(1)
        val calls = RecordingCallFactory()
        val fixture = fixture(calls) { if (it == AuthenticatedDispatchStage.ADMITTED_AND_STARTED) admitted.countDown() }
        val old = fixture.context()
        val oldResult = async(Dispatchers.Default) { old.executor.execute(request) }
        assertTrue(admitted.await(3, TimeUnit.SECONDS))

        fixture.gateway.nextCredential = credential("user-a", 2)
        fixture.login()
        val current = fixture.context()
        assertTrue(current.sessionGeneration.value > old.sessionGeneration.value)
        assertEquals(old.accountIdentity, current.accountIdentity)
        assertEquals(1, calls.calls[0].cancelCount.get())

        val newResult = async(Dispatchers.Default) { current.executor.execute(request) }
        awaitCalls(calls, 2)
        calls.calls[1].lateSuccess()
        assertEquals(200, withTimeout(3000) { newResult.await() }.statusCode)
        calls.calls[0].lateSuccess()
        assertEquals(AUTHENTICATED_RESPONSE_STALE_SESSION_STATUS, withTimeout(3000) { oldResult.await() }.statusCode)
    }

    @Test
    fun accountSwitchCancelsOnlyOldGeneration() = runBlocking {
        val admitted = CountDownLatch(1)
        val calls = RecordingCallFactory()
        val fixture = fixture(calls) { if (it == AuthenticatedDispatchStage.ADMITTED_AND_STARTED) admitted.countDown() }
        val old = fixture.context()
        val oldResult = async(Dispatchers.Default) { old.executor.execute(request) }
        assertTrue(admitted.await(3, TimeUnit.SECONDS))

        fixture.gateway.nextCredential = credential("user-b", 2)
        fixture.login()
        val current = fixture.context()
        val newResult = async(Dispatchers.Default) { current.executor.execute(request) }
        awaitCalls(calls, 2)

        assertEquals(1, calls.calls[0].cancelCount.get())
        assertEquals(0, calls.calls[1].cancelCount.get())
        calls.calls[1].lateSuccess()
        calls.calls[0].lateSuccess()
        assertEquals(200, withTimeout(3000) { newResult.await() }.statusCode)
        assertEquals(AUTHENTICATED_RESPONSE_STALE_SESSION_STATUS, withTimeout(3000) { oldResult.await() }.statusCode)
    }

    @Test
    fun logoutCancelsEveryOldLeaseAndRejectsLaterOldAdmission() = runBlocking {
        val calls = RecordingCallFactory()
        val fixture = fixture(calls) { }
        val old = fixture.context()
        val first = async(Dispatchers.Default) { old.executor.execute(request) }
        val second = async(Dispatchers.Default) { old.executor.execute(request) }
        awaitCalls(calls, 2)
        assertTrue(calls.calls.all { it.enqueueCount.get() == 1 })

        fixture.controller.logout()
        assertTrue(calls.calls.all { it.cancelCount.get() == 1 })
        assertEquals(AUTHENTICATED_RESPONSE_STALE_SESSION_STATUS, old.executor.execute(request).statusCode)
        assertEquals(2, calls.calls.size)
        calls.calls.forEach { it.lateSuccess() }
        assertEquals(AUTHENTICATED_RESPONSE_STALE_SESSION_STATUS, withTimeout(3000) { first.await() }.statusCode)
        assertEquals(AUTHENTICATED_RESPONSE_STALE_SESSION_STATUS, withTimeout(3000) { second.await() }.statusCode)
    }

    @Test
    fun synchronousEnqueueFailureReleasesLeaseBeforeTransition() = runBlocking {
        val calls = RecordingCallFactory(failEnqueue = true)
        val fixture = fixture(calls) { }
        val result = fixture.context().executor.execute(request)
        assertEquals(599, result.statusCode)
        assertEquals(1, calls.calls.single().enqueueCount.get())

        fixture.controller.logout()
        assertEquals(0, calls.calls.single().cancelCount.get())
    }

    @Test
    fun currentProviderInvalidationCancelsAdmittedCall() = runBlocking {
        val admitted = CountDownLatch(1)
        val calls = RecordingCallFactory()
        val fixture = fixture(calls) { if (it == AuthenticatedDispatchStage.ADMITTED_AND_STARTED) admitted.countDown() }
        val old = fixture.context()
        val result = async(Dispatchers.Default) { old.executor.execute(request) }
        assertTrue(admitted.await(3, TimeUnit.SECONDS))

        assertEquals(
            ProviderSessionInvalidationResult.Invalidated,
            fixture.controller.invalidateProviderSessionIfCurrent(old, ProviderSessionInvalidation.Revoked),
        )
        assertEquals(1, calls.calls.single().cancelCount.get())
        calls.calls.single().lateSuccess()
        assertEquals(AUTHENTICATED_RESPONSE_STALE_SESSION_STATUS, withTimeout(3000) { result.await() }.statusCode)
        assertTrue(fixture.controller.state is ProductionAuthState.ReAuthRequired)
    }

    @Test
    fun networkFailureReleasesLeaseBeforeLaterLogout() = runBlocking {
        val calls = RecordingCallFactory()
        val fixture = fixture(calls) { }
        val result = async(Dispatchers.Default) { fixture.context().executor.execute(request) }
        awaitCalls(calls, 1)
        calls.calls.single().lateFailure()
        assertEquals(599, withTimeout(3000) { result.await() }.statusCode)

        fixture.controller.logout()
        assertEquals(0, calls.calls.single().cancelCount.get())
    }

    @Test
    fun coroutineCancellationReleasesLeaseWithoutLaterDoubleCancel() = runBlocking {
        val calls = RecordingCallFactory()
        val fixture = fixture(calls) { }
        val result = async(Dispatchers.Default) { fixture.context().executor.execute(request) }
        awaitCalls(calls, 1)
        result.cancelAndJoin()
        assertEquals(1, calls.calls.single().cancelCount.get())

        fixture.controller.logout()
        assertEquals(1, calls.calls.single().cancelCount.get())
    }

    private fun fixture(
        calls: RecordingCallFactory,
        namespace: KugouSessionNamespace = KugouSessionNamespace.STANDARD,
        probe: (AuthenticatedDispatchStage) -> Unit,
    ): Fixture {
        val transport = OkHttpKugouAuthTransport(calls, probe)
        val gateway = DispatchGateway(transport, namespace)
        val store = object : NamespacedAccountCredentialStore {
            private var value: AccountCredentialEnvelope? = gateway.nextCredential
            override fun load(namespace: KugouSessionNamespace) = value
            override fun replace(namespace: KugouSessionNamespace, envelope: AccountCredentialEnvelope) { value = envelope }
            override fun clear(namespace: KugouSessionNamespace) { value = null }
            override fun snapshot(): Map<KugouSessionNamespace, AccountCredentialEnvelope> = value?.let { mapOf(namespace to it) } ?: emptyMap()
        }
        val installStore = object : InstallDeviceIdentityStore {
            private var value: InstallDeviceIdentity? = InstallDeviceIdentity(
                installationId = "dispatch-install",
                providerSeed = "dispatch-seed",
                mid = "dispatch-mid",
                uuid = "dispatch-uuid",
                deviceCode = "dispatch-test",
                dfid = "dispatch-dfid",
            )
            override fun load() = value
            override fun replace(identity: InstallDeviceIdentity) { value = identity }
        }
        val controller = ProductionAuthController(
            installIdentityOwner = InstallDeviceIdentityOwner(
                installStore,
                InstallDeviceIdentityFactory(
                    randomId = sequenceOf("install", "seed", "uuid").iterator()::next,
                    deviceCode = { "test" },
                    midFromProviderSeed = { "mid" },
                ),
            ),
            credentialStore = store,
            gateway = gateway,
            secureSessionValidator = gateway,
            generationAuthority = SessionGenerationAuthority(namespace = namespace),
        )
        runBlocking { controller.restore() }
        return Fixture(controller, gateway)
    }

    private suspend fun awaitCalls(factory: RecordingCallFactory, count: Int) {
        withTimeout(3000) {
            while (factory.calls.size < count || factory.calls.take(count).any { it.enqueueCount.get() == 0 }) {
                kotlinx.coroutines.yield()
            }
        }
    }

    private fun credential(user: String, version: Long) = AccountCredentialEnvelope(
        AccountIdentity(AccountProvider.KUGOU, user),
        token = "offline-token-$version",
        credentialVersion = version,
    )

    private class Fixture(val controller: ProductionAuthController, val gateway: DispatchGateway) {
        fun context() = (controller.state as ProductionAuthState.LoggedIn).context
        suspend fun login() {
            assertTrue(controller.loginBySms(requireNotNull(MainlandChinaPhone.parse("13800138000")), "123456") is AuthGatewayResult.Success)
        }
    }

    private class DispatchGateway(private val transport: OkHttpKugouAuthTransport, namespace: KugouSessionNamespace) : AuthProviderGateway, SecureSessionValidator {
        var nextCredential = AccountCredentialEnvelope(AccountIdentity(AccountProvider.KUGOU, "user-a"), "offline-token-1",
            protocolProfile = if (namespace == KugouSessionNamespace.STANDARD) "kugou-standard-android" else "synthetic-lite-test-profile", credentialVersion = 1)
        override val isConfiguredByEvidence = true
        override suspend fun validate(credential: AccountCredentialEnvelope, device: InstallDeviceIdentity) =
            AuthGatewayResult.Success(credential)
        override suspend fun registerDevice(device: InstallDeviceIdentity, credential: AccountCredentialEnvelope?) =
            AuthGatewayResult.Failure(AuthFailure.Network)
        override suspend fun createQrChallenge(device: InstallDeviceIdentity) =
            AuthGatewayResult.Failure(AuthFailure.Network)
        override suspend fun pollQrChallenge(challenge: QrLoginChallenge, device: InstallDeviceIdentity) =
            AuthGatewayResult.Failure(AuthFailure.Network)
        override suspend fun sendSmsCode(phone: MainlandChinaPhone, device: InstallDeviceIdentity) =
            AuthGatewayResult.Failure(AuthFailure.Network)
        override suspend fun loginBySms(phone: MainlandChinaPhone, verificationCode: String, device: InstallDeviceIdentity) =
            AuthGatewayResult.Success(nextCredential)
        override fun authenticatedExecutor(credential: AccountCredentialEnvelope, device: InstallDeviceIdentity) =
            object : DispatchAwareAuthenticatedExecutor {
                override suspend fun execute(request: AuthenticatedRequest) = AuthenticatedResponse(501, "unbound")
                override suspend fun executeBound(request: AuthenticatedRequest, admission: AuthenticatedDispatchAdmission): AuthenticatedResponse {
                    val provider = Request.Builder().url(request.endpoint).build()
                    return when (val result = transport.executeAuthenticated(provider, admission)) {
                        is AuthGatewayResult.Success -> AuthenticatedResponse(result.value.statusCode, result.value.body)
                        is AuthGatewayResult.Failure -> AuthenticatedResponse(599, result.error.toString())
                    }
                }
            }
    }

    private class RecordingCallFactory(private val failEnqueue: Boolean = false) : Call.Factory {
        val calls = CopyOnWriteArrayList<RecordingCall>()
        override fun newCall(request: Request): Call = RecordingCall(request, failEnqueue).also(calls::add)
    }

    private class RecordingCall(private val providerRequest: Request, private val failEnqueue: Boolean) : Call {
        val enqueueCount = AtomicInteger()
        val cancelCount = AtomicInteger()
        private val cancelled = AtomicBoolean(false)
        @Volatile private var callback: Callback? = null
        override fun request() = providerRequest
        override fun execute(): Response = error("Synchronous execution is forbidden")
        override fun enqueue(responseCallback: Callback) {
            enqueueCount.incrementAndGet()
            if (failEnqueue) throw IllegalStateException("synthetic enqueue failure")
            callback = responseCallback
        }
        override fun cancel() { cancelCount.incrementAndGet(); cancelled.set(true) }
        override fun isExecuted() = enqueueCount.get() > 0
        override fun isCanceled() = cancelled.get()
        override fun timeout() = Timeout.NONE
        override fun addEventListener(eventListener: EventListener) = Unit
        override fun <T : Any> tag(type: KClass<T>): T? = null
        override fun <T> tag(type: Class<out T>): T? = null
        override fun <T : Any> tag(type: KClass<T>, computeIfAbsent: () -> T): T = computeIfAbsent()
        override fun <T : Any> tag(type: Class<T>, computeIfAbsent: () -> T): T = computeIfAbsent()
        public override fun clone(): Call = RecordingCall(providerRequest, failEnqueue)
        fun lateSuccess() {
            requireNotNull(callback).onResponse(
                this,
                Response.Builder().request(providerRequest).protocol(Protocol.HTTP_1_1)
                    .code(200).message("OK").body("late-body".toResponseBody()).build(),
            )
        }
        fun lateFailure() {
            requireNotNull(callback).onFailure(this, IOException("synthetic failure"))
        }
        fun hasCallback(): Boolean = callback != null
    }
}
