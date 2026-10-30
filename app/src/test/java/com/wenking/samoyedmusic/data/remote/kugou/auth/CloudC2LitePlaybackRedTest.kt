package com.wenking.samoyedmusic.data.remote.kugou.auth

import com.wenking.samoyedmusic.core.remote.KugouBackend
import com.wenking.samoyedmusic.feature.account.auth.AccountCredentialEnvelope
import com.wenking.samoyedmusic.feature.account.auth.AccountIdentity
import com.wenking.samoyedmusic.feature.account.auth.AccountProvider
import com.wenking.samoyedmusic.data.remote.kugou.liteCloudPlaybackRequest
import com.wenking.samoyedmusic.data.remote.kugou.KugouCloudPlaybackSourceRepository
import com.wenking.samoyedmusic.feature.account.auth.AuthGatewayResult
import com.wenking.samoyedmusic.feature.account.auth.AuthenticatedDeviceContext
import com.wenking.samoyedmusic.feature.account.auth.AuthenticatedRequestContext
import com.wenking.samoyedmusic.feature.account.auth.KugouSessionNamespace
import com.wenking.samoyedmusic.feature.account.auth.SessionGeneration
import com.wenking.samoyedmusic.feature.account.auth.InstallDeviceIdentity
import com.wenking.samoyedmusic.feature.cloud.provider.CloudMembershipId
import com.wenking.samoyedmusic.playback.CloudPlaybackSourceRef
import com.wenking.samoyedmusic.playback.CloudPlaybackSourceResult
import com.wenking.samoyedmusic.playback.PlaybackSourceContext
import kotlinx.coroutines.runBlocking
import okhttp3.Request
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CloudC2LitePlaybackRedTest {
    private val device = InstallDeviceIdentity(
        installationId = "cloud-c2-install",
        providerSeed = "cloud-c2-seed",
        mid = "281949768489412648962353822266799178366",
        uuid = "cloud-c2-uuid",
        deviceCode = "android",
        dfid = "cloud-c2-dfid",
    )
    private val credential = AccountCredentialEnvelope(
        accountIdentity = AccountIdentity(AccountProvider.KUGOU, "42"),
        token = "synthetic-lite-cloud-token",
        protocolProfile = LITE_CREDENTIAL_PROFILE,
        credentialVersion = 7,
    )

    @Test
    fun cloudMembershipIdentityCarriesBackendNamespace() {
        val namespaceGetter = CloudMembershipId::class.java.methods
            .firstOrNull { it.name == "getSessionNamespace" && it.parameterCount == 0 }
        assertNotNull(
            "C2 requires durable Standard/Lite namespace in Cloud membership identity.",
            namespaceGetter,
        )
    }

    @Test
    fun liteGatewayAdmitsCloudPlaybackPurposeAndBuildsAuthenticatedCloudWire() = runBlocking {
        val transport = CloudC2RecordingTransport(
            KugouAuthHttpResponse(
                200,
                """{"status":1,"error_code":0,"data":{"url":"https://media.example.test/cloud.mp3"}}""",
            ),
        )
        val gateway = KugouLiteAuthProviderGateway(transport = transport)
        val logical = liteCloudPlaybackRequest(
            CloudPlaybackSourceRef(
                providerHash = "ab".repeat(16),
                audioId = "501",
                albumAudioId = "601",
                fileName = "cloud file.mp3",
            ),
        )
        assertEquals(KugouBackend.LITE, logical.backend)
        assertEquals("20102", logical.query["version"])

        val response = gateway.authenticatedExecutor(credential, device).execute(logical)

        assertEquals(200, response.statusCode)
        assertEquals(1, transport.requests.size)
        val provider = transport.requests.single()
        assertEquals("GET", provider.method)
        assertTrue(provider.url.isHttps)
        assertEquals("gateway.kugou.com", provider.url.host)
        assertEquals("/bsstrackercdngz/v2/query_musicclound_url", provider.url.encodedPath)
        assertEquals("3116", provider.url.queryParameter("appid"))
        assertEquals("11590", provider.url.queryParameter("clientver"))
        assertEquals("42", provider.url.queryParameter("userid"))
        assertEquals(credential.token, provider.url.queryParameter("token"))
        assertEquals("musicclound", provider.url.queryParameter("bucket"))
        assertEquals("20026", provider.url.queryParameter("pid"))
        assertEquals("is_fromtrack", provider.url.queryParameter("ssa_flag"))
        assertNotNull(provider.url.queryParameter("signature"))
    }

    @Test
    fun liteRepositoryThroughGatewayResolvesProviderSourceEndToEnd() = runBlocking {
        val transport = CloudC2RecordingTransport(
            KugouAuthHttpResponse(
                200,
                """{"status":1,"error_code":0,"data":{"url":"https://media.example.test/cloud-e2e.mp3"}}""",
            ),
        )
        val gateway = KugouLiteAuthProviderGateway(transport = transport)
        val context = AuthenticatedRequestContext(
            accountIdentity = credential.accountIdentity,
            sessionGeneration = SessionGeneration(7, KugouSessionNamespace.LITE),
            provider = AccountProvider.KUGOU,
            deviceContext = AuthenticatedDeviceContext(
                mid = device.mid,
                uuid = device.uuid,
                dfid = device.dfid,
                deviceCode = device.deviceCode,
            ),
            executor = gateway.authenticatedExecutor(credential, device),
            sessionNamespace = KugouSessionNamespace.LITE,
        )
        val source = PlaybackSourceContext.PrivateMusicCloudResolution(
            membershipId = CloudMembershipId(
                accountIdentity = credential.accountIdentity,
                providerKvId = "provider-kv-7",
                sessionNamespace = KugouSessionNamespace.LITE,
            ),
            sourceRef = CloudPlaybackSourceRef(
                providerHash = "cd".repeat(16),
                audioId = "701",
                albumAudioId = "801",
                fileName = "cloud e2e.mp3",
            ),
        )
        val result = KugouCloudPlaybackSourceRepository(
            expectedNamespace = KugouSessionNamespace.LITE,
            requestFactory = ::liteCloudPlaybackRequest,
            isCurrent = { true },
        ).resolve(context, source)

        assertEquals(
            "https://media.example.test/cloud-e2e.mp3",
            (result as CloudPlaybackSourceResult.Success).source.uri,
        )
        assertEquals(1, transport.requests.size)
        assertEquals("3116", transport.requests.single().url.queryParameter("appid"))
        assertEquals("musicclound", transport.requests.single().url.queryParameter("bucket"))
    }

    @Test
    fun liteCloudPlaybackAuthorityRejectsWriteLikeQueryExpansionBeforeTransport() = runBlocking {
        val transport = CloudC2RecordingTransport(
            KugouAuthHttpResponse(200, """{"status":1,"data":{"url":"https://media.example.test/should-not-run"}}"""),
        )
        val gateway = KugouLiteAuthProviderGateway(transport = transport)
        val logical = liteCloudPlaybackRequest(
            CloudPlaybackSourceRef(
                providerHash = "ef".repeat(16),
                audioId = "901",
                albumAudioId = "902",
                fileName = "read-only.mp3",
            ),
        ).copy(query = liteCloudPlaybackRequest(
            CloudPlaybackSourceRef(
                providerHash = "ef".repeat(16),
                audioId = "901",
                albumAudioId = "902",
                fileName = "read-only.mp3",
            ),
        ).query + ("upload" to "1"))

        val response = gateway.authenticatedExecutor(credential, device).execute(logical)

        assertEquals(400, response.statusCode)
        assertTrue(transport.requests.isEmpty())
    }
}

private class CloudC2RecordingTransport(
    private val response: KugouAuthHttpResponse,
) : KugouAuthTransport {
    val requests = mutableListOf<Request>()

    override suspend fun execute(request: Request): AuthGatewayResult<KugouAuthHttpResponse> {
        requests += request
        return AuthGatewayResult.Success(response)
    }
}
