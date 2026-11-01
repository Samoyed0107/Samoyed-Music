package com.wenking.samoyedmusic.data.remote.kugou.auth

import com.wenking.samoyedmusic.core.remote.KugouBackend
import com.wenking.samoyedmusic.data.remote.kugou.CLOUD_SOURCE_RESOLVE_PURPOSE
import com.wenking.samoyedmusic.feature.account.auth.AUTHENTICATED_RESPONSE_STALE_SESSION_STATUS
import com.wenking.samoyedmusic.feature.account.auth.AccountCredentialEnvelope
import com.wenking.samoyedmusic.feature.account.auth.AccountIdentity
import com.wenking.samoyedmusic.feature.account.auth.AccountProvider
import com.wenking.samoyedmusic.feature.account.auth.AuthGatewayResult
import com.wenking.samoyedmusic.feature.account.auth.AuthenticatedDispatchCoordinator
import com.wenking.samoyedmusic.feature.account.auth.AuthenticatedRequest
import com.wenking.samoyedmusic.feature.account.auth.AuthenticatedRequestPurpose
import com.wenking.samoyedmusic.feature.account.auth.DispatchAwareAuthenticatedExecutor
import com.wenking.samoyedmusic.feature.account.auth.InstallDeviceIdentity
import com.wenking.samoyedmusic.feature.account.auth.KugouSessionNamespace
import com.wenking.samoyedmusic.feature.account.auth.SessionGenerationAuthority
import com.wenking.samoyedmusic.feature.account.purchased.KugouPurchasedReadRequestFactory
import com.wenking.samoyedmusic.feature.account.purchased.PURCHASED_READ_PURPOSE
import com.wenking.samoyedmusic.feature.cloud.provider.remote.CLOUD_CAPACITY_PURPOSE
import com.wenking.samoyedmusic.feature.cloud.provider.remote.CLOUD_READ_PURPOSE
import com.wenking.samoyedmusic.feature.cloud.provider.remote.KugouLiteCloudReadRequestFactory
import kotlinx.coroutines.runBlocking
import okhttp3.Request
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AuthPurposeCoexistenceIntegrationTest {
    private val credential = AccountCredentialEnvelope(
        accountIdentity = AccountIdentity(AccountProvider.KUGOU, "42"),
        token = "integration-lite-token",
        protocolProfile = LITE_CREDENTIAL_PROFILE,
        credentialVersion = 9,
    )
    private val device = InstallDeviceIdentity(
        installationId = "integration-install",
        providerSeed = "integration-seed",
        mid = "integration-mid",
        uuid = "integration-uuid",
        deviceCode = "integration-device",
        dfid = "integration-dfid",
    )

    @Test
    fun standardRegistryContainsPurchasedAndEveryCloudPurposeWithoutOverwrite() {
        val keys = productionAuthenticatedRequestPolicies().keys.map(AuthenticatedRequestPurpose::value).toSet()
        assertTrue("Purchased read must coexist with Cloud auth purposes", "purchased-read" in keys)
        assertTrue("Cloud read missing", "cloud-read" in keys)
        assertTrue("Cloud capacity missing", "cloud-capacity" in keys)
        assertTrue("Cloud playback source missing", "cloud-source-resolve" in keys)
        assertTrue("Cloud upload auth missing", "cloud-write-upload-auth" in keys)
        assertTrue("Cloud upload initiate missing", "cloud-write-upload-initiate" in keys)
        assertTrue("Cloud upload part missing", "cloud-write-upload-part" in keys)
        assertTrue("Cloud upload complete missing", "cloud-write-upload-complete" in keys)
        assertTrue("Cloud add-files missing", "cloud-write-add-files" in keys)
        assertTrue("Cloud delete missing", "cloud-write-delete" in keys)

        assertTrue(productionAuthenticatedRequestPolicies().containsKey(PURCHASED_READ_PURPOSE))
        assertTrue(productionAuthenticatedRequestPolicies().containsKey(CLOUD_CAPACITY_PURPOSE))
        assertTrue(productionAuthenticatedRequestPolicies().containsKey(CLOUD_SOURCE_RESOLVE_PURPOSE))
    }

    @Test
    fun liteGatewayRoutesPurchasedAndCloudIndependentlyAndRejectsWrongPurposeOrStaleGeneration() = runBlocking {
        val transport = RecordingTransport()
        val gateway = KugouLiteAuthProviderGateway(transport = transport)
        val executor = gateway.authenticatedExecutor(credential, device)

        val purchased = KugouPurchasedReadRequestFactory().songs(1, 25, KugouBackend.LITE)
        val cloud = KugouLiteCloudReadRequestFactory().page(1, 30)

        assertEquals(200, executor.execute(purchased).statusCode)
        assertEquals(200, executor.execute(cloud).statusCode)
        assertEquals(2, transport.requests.size)
        assertEquals("/openapi/copyright/v1/audio/get_goods", transport.requests[0].url.encodedPath)
        assertEquals("480", transport.requests[0].header("KG-TID"))
        assertEquals("mcloudservice.kugou.com", transport.requests[1].url.host)
        assertEquals("/v1/get_list", transport.requests[1].url.encodedPath)

        val wrongPurpose = AuthenticatedRequest(
            backend = KugouBackend.LITE,
            purpose = AuthenticatedRequestPurpose("integration-unknown-private-purpose"),
            endpoint = "https://example.invalid/private",
        )
        assertEquals(501, executor.execute(wrongPurpose).statusCode)
        assertEquals(2, transport.requests.size)

        val dispatch = executor as DispatchAwareAuthenticatedExecutor
        val lock = Any()
        val generations = SessionGenerationAuthority(namespace = KugouSessionNamespace.LITE)
        val coordinator = AuthenticatedDispatchCoordinator(lock, generations)
        val staleAdmission = coordinator.binding(generations.current(), KugouBackend.LITE)
        synchronized(lock) {
            generations.advance()
            coordinator.detachSupersededLocked()
        }
        assertEquals(
            AUTHENTICATED_RESPONSE_STALE_SESSION_STATUS,
            dispatch.executeBound(purchased, staleAdmission).statusCode,
        )
        assertEquals(2, transport.requests.size)

        val standardOnLite = purchased.copy(backend = KugouBackend.STANDARD)
        assertEquals(409, executor.execute(standardOnLite).statusCode)
        assertEquals(2, transport.requests.size)
    }

    private class RecordingTransport : KugouAuthTransport {
        val requests = mutableListOf<Request>()

        override suspend fun execute(request: Request): AuthGatewayResult<KugouAuthHttpResponse> {
            requests += request
            return AuthGatewayResult.Success(KugouAuthHttpResponse(statusCode = 200, body = "{}"))
        }
    }
}
