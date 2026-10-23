package com.wenking.samoyedmusic.feature.account.auth

import com.wenking.samoyedmusic.data.remote.kugou.auth.KugouAuthHttpResponse
import com.wenking.samoyedmusic.data.remote.kugou.auth.KugouAuthTransport
import com.wenking.samoyedmusic.data.remote.kugou.auth.KugouLiteAuthProviderGateway
import com.wenking.samoyedmusic.data.remote.kugou.auth.KugouLiteAuthRequestFactory
import com.wenking.samoyedmusic.data.remote.kugou.auth.LITE_CREDENTIAL_PROFILE
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.test.runTest
import okhttp3.Request
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class R51LiteDualRuntimeControllerTest {
    private val standard = credential("42", "standard-token", "kugou-standard-android", 3)
    private val lite = credential("42", "lite-token", LITE_CREDENTIAL_PROFILE, 5)

    @Test
    fun status4WithoutPairProof_neverPersistsOrPublishesLoggedIn_andPreservesStandard() = runTest {
        val stores = MemoryNamespacedCredentialStore().apply {
            replace(KugouSessionNamespace.STANDARD, standard)
        }
        val gateway = gateway(
            response("""{"status":1,"data":{"qrcode":"fixture_key"}}"""),
            response("""{"status":1,"data":{"status":4,"userid":42,"token":"provisional"}}"""),
            AuthGatewayResult.Failure(AuthFailure.Timeout),
        )
        val controller = liteController(stores, gateway)
        val challenge = (controller.createQrChallenge() as AuthGatewayResult.Success).value

        val result = controller.pollQrChallenge(challenge)

        assertEquals(AuthGatewayResult.Failure(AuthFailure.Timeout), result)
        assertTrue(controller.state !is ProductionAuthState.LoggedIn)
        assertNull(stores.load(KugouSessionNamespace.LITE))
        assertEquals(standard, stores.load(KugouSessionNamespace.STANDARD))
    }

    @Test
    fun successfulPairProof_atomicallyStoresRefreshedCredentialAndPublishesLiteOnly() = runTest {
        val stores = MemoryNamespacedCredentialStore().apply {
            replace(KugouSessionNamespace.STANDARD, standard)
        }
        val gateway = gateway(
            response("""{"status":1,"data":{"qrcode":"fixture_key"}}"""),
            response("""{"status":1,"data":{"status":4,"userid":42,"token":"provisional"}}"""),
            response("""{"status":1,"data":{"userid":42,"token":"refreshed"}}"""),
        )
        val controller = liteController(stores, gateway)
        val challenge = (controller.createQrChallenge() as AuthGatewayResult.Success).value

        controller.pollQrChallenge(challenge)

        val loggedIn = controller.state as ProductionAuthState.LoggedIn
        assertEquals(KugouSessionNamespace.LITE, loggedIn.context.sessionNamespace)
        assertEquals("refreshed", stores.load(KugouSessionNamespace.LITE)?.token)
        assertEquals(standard, stores.load(KugouSessionNamespace.STANDARD))
    }

    @Test
    fun logoutDuringPairValidation_cannotResurrectCredentialOrState() = runTest {
        val stores = MemoryNamespacedCredentialStore()
        val transport = BlockingPairTransport()
        val gateway = KugouLiteAuthProviderGateway(fixedFactory(), transport)
        val controller = liteController(stores, gateway)
        val challenge = (controller.createQrChallenge() as AuthGatewayResult.Success).value

        val polling = async { controller.pollQrChallenge(challenge) }
        transport.pairStarted.await()
        controller.logout()
        transport.releasePair.complete(Unit)
        polling.await()

        assertSame(ProductionAuthState.LoggedOut, controller.state)
        assertNull(stores.load(KugouSessionNamespace.LITE))
    }

    @Test
    fun restoreRotatesLiteTokenAndLeavesSameUidStandardCredentialIndependent() = runTest {
        val stores = MemoryNamespacedCredentialStore().apply {
            replace(KugouSessionNamespace.STANDARD, standard)
            replace(KugouSessionNamespace.LITE, lite)
        }
        val gateway = gateway(response("""{"status":1,"data":{"userid":42,"token":"lite-rotated"}}"""))
        val controller = liteController(stores, gateway)

        controller.restore()

        assertEquals("lite-rotated", stores.load(KugouSessionNamespace.LITE)?.token)
        assertEquals(6L, stores.load(KugouSessionNamespace.LITE)?.credentialVersion)
        assertEquals(standard, stores.load(KugouSessionNamespace.STANDARD))
        assertTrue(controller.state is ProductionAuthState.LoggedIn)
    }

    @Test
    fun transientRestorePreservesLiteCredential_explicitExpiryClearsLiteOnly() = runTest {
        val stores = MemoryNamespacedCredentialStore().apply {
            replace(KugouSessionNamespace.STANDARD, standard)
            replace(KugouSessionNamespace.LITE, lite)
        }
        val transient = liteController(stores, gateway(AuthGatewayResult.Failure(AuthFailure.Network)))
        transient.restore()
        assertEquals(lite, stores.load(KugouSessionNamespace.LITE))
        assertTrue(transient.state is ProductionAuthState.ValidationUnavailable)

        val expired = liteController(
            stores,
            gateway(response("""{"status":0,"error_code":20017,"data":{}}""")),
        )
        expired.restore()

        assertNull(stores.load(KugouSessionNamespace.LITE))
        assertEquals(standard, stores.load(KugouSessionNamespace.STANDARD))
        assertTrue(expired.state is ProductionAuthState.ReAuthRequired)
    }

    @Test
    fun namespaceGenerationsWithEqualNumbers_areNeverInterchangeable() {
        val standardAuthority = SessionGenerationAuthority(initialValue = 9, namespace = KugouSessionNamespace.STANDARD)
        val liteAuthority = SessionGenerationAuthority(initialValue = 9, namespace = KugouSessionNamespace.LITE)

        assertEquals(standardAuthority.current().value, liteAuthority.current().value)
        assertTrue(standardAuthority.isCurrent(standardAuthority.current()))
        assertTrue(liteAuthority.isCurrent(liteAuthority.current()))
        assertTrue(!standardAuthority.isCurrent(liteAuthority.current()))
        assertTrue(!liteAuthority.isCurrent(standardAuthority.current()))
    }

    private fun liteController(
        stores: NamespacedAccountCredentialStore,
        gateway: KugouLiteAuthProviderGateway,
    ): ProductionAuthController = ProductionAuthController(
        installIdentityOwner = InstallDeviceIdentityOwner(R51MemoryInstallStore(testDevice()), InstallDeviceIdentityFactory()),
        credentialStore = stores,
        gateway = gateway,
        secureSessionValidator = gateway,
        generationAuthority = SessionGenerationAuthority(namespace = KugouSessionNamespace.LITE),
    )

    private fun gateway(vararg results: AuthGatewayResult<KugouAuthHttpResponse>): KugouLiteAuthProviderGateway =
        KugouLiteAuthProviderGateway(fixedFactory(), ControllerQueueTransport(*results))

    private fun fixedFactory(): KugouLiteAuthRequestFactory {
        var now = 1_700_000_000_000L
        return KugouLiteAuthRequestFactory(
            clockMillis = { now++ },
            responseSeed = { "0011223344556677" },
            machineModel = { "sdk_gphone_x86" },
        )
    }

    private fun response(body: String): AuthGatewayResult<KugouAuthHttpResponse> =
        AuthGatewayResult.Success(KugouAuthHttpResponse(200, body))

    private fun credential(uid: String, token: String, profile: String, version: Long) = AccountCredentialEnvelope(
        accountIdentity = AccountIdentity(AccountProvider.KUGOU, uid),
        token = token,
        protocolProfile = profile,
        credentialVersion = version,
    )

    private fun testDevice() = InstallDeviceIdentity(
        installationId = "install",
        providerSeed = "seed",
        mid = "1",
        uuid = "uuid",
        deviceCode = "device",
        // R51 exercises account pair/restore after the Lite Free registration authority exists.
        // Since R1, "-" is deliberately rejected as an unregistered placeholder.
        dfid = "registered-lite-dfid",
    )
}

private class ControllerQueueTransport(vararg values: AuthGatewayResult<KugouAuthHttpResponse>) : KugouAuthTransport {
    private val queue = ArrayDeque(values.toList())
    override suspend fun execute(request: Request): AuthGatewayResult<KugouAuthHttpResponse> = queue.removeFirst()
}

private class BlockingPairTransport : KugouAuthTransport {
    var calls = 0
    val pairStarted = CompletableDeferred<Unit>()
    val releasePair = CompletableDeferred<Unit>()

    override suspend fun execute(request: Request): AuthGatewayResult<KugouAuthHttpResponse> = when (++calls) {
        1 -> AuthGatewayResult.Success(KugouAuthHttpResponse(200, """{"status":1,"data":{"qrcode":"fixture_key"}}"""))
        2 -> AuthGatewayResult.Success(KugouAuthHttpResponse(200, """{"status":1,"data":{"status":4,"userid":42,"token":"provisional"}}"""))
        else -> {
            pairStarted.complete(Unit)
            releasePair.await()
            AuthGatewayResult.Success(KugouAuthHttpResponse(200, """{"status":1,"data":{"userid":42,"token":"refreshed"}}"""))
        }
    }
}

private class R51MemoryInstallStore(private var value: InstallDeviceIdentity?) : InstallDeviceIdentityStore {
    override fun load(): InstallDeviceIdentity? = value
    override fun replace(identity: InstallDeviceIdentity) { value = identity }
}

private class MemoryNamespacedCredentialStore : NamespacedAccountCredentialStore {
    private val values = linkedMapOf<KugouSessionNamespace, AccountCredentialEnvelope>()
    override fun load(namespace: KugouSessionNamespace): AccountCredentialEnvelope? = values[namespace]
    override fun replace(namespace: KugouSessionNamespace, envelope: AccountCredentialEnvelope) { values[namespace] = envelope }
    override fun clear(namespace: KugouSessionNamespace) { values.remove(namespace) }
    override fun snapshot(): Map<KugouSessionNamespace, AccountCredentialEnvelope> = values.toMap()
}
