package com.wenking.samoyedmusic.data.remote.kugou.auth

import com.wenking.samoyedmusic.data.remote.kugou.KugouCloudPlaybackSourceRepository
import com.wenking.samoyedmusic.data.remote.kugou.liteCloudPlaybackRequest
import com.wenking.samoyedmusic.feature.account.auth.AccountCredentialEnvelope
import com.wenking.samoyedmusic.feature.account.auth.AccountIdentity
import com.wenking.samoyedmusic.feature.account.auth.AccountProvider
import com.wenking.samoyedmusic.feature.account.auth.AuthFailure
import com.wenking.samoyedmusic.feature.account.auth.AuthGatewayResult
import com.wenking.samoyedmusic.feature.account.auth.AuthenticatedDeviceContext
import com.wenking.samoyedmusic.feature.account.auth.AuthenticatedRequestContext
import com.wenking.samoyedmusic.feature.account.auth.InstallDeviceIdentity
import com.wenking.samoyedmusic.feature.account.auth.KugouSessionNamespace
import com.wenking.samoyedmusic.feature.account.auth.SessionGeneration
import com.wenking.samoyedmusic.feature.cloud.provider.CloudMembershipId
import com.wenking.samoyedmusic.playback.CloudPlaybackSourceFailure
import com.wenking.samoyedmusic.playback.CloudPlaybackSourceRef
import com.wenking.samoyedmusic.playback.CloudPlaybackSourceResult
import com.wenking.samoyedmusic.playback.PlaybackSourceContext
import kotlin.reflect.KClass
import kotlinx.coroutines.runBlocking
import okhttp3.Call
import okhttp3.Callback
import okhttp3.EventListener
import okhttp3.MediaType
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import okio.BufferedSource
import okio.Timeout
import org.junit.Assert.assertEquals
import org.junit.Test

class CloudC2FailureClassificationTargetedRepairTest {
    @Test
    fun liteOversizedKnownAndUnknownLengthBodiesRemainInvalidResponseThroughCloudRepository() = runBlocking {
        val oversized = ByteArray(262_145) { 7 }
        for (body in listOf(oversized.toResponseBody(), UnknownLengthBody(oversized))) {
            val transport = OkHttpKugouAuthTransport(ImmediateBodyCallFactory(body))
            val gateway = KugouLiteAuthProviderGateway(transport = transport)
            val result = repository().resolve(context(gateway), source())

            assertEquals(
                CloudPlaybackSourceFailure.InvalidResponse,
                (result as CloudPlaybackSourceResult.Failure).failure,
            )
        }
    }

    @Test
    fun cloudFailureClassificationKeepsTimeoutNetworkRateLimitAndProviderFailureDistinct() = runBlocking {
        suspend fun classify(response: com.wenking.samoyedmusic.feature.account.auth.AuthenticatedResponse): CloudPlaybackSourceFailure {
            val context = context(
                executor = com.wenking.samoyedmusic.feature.account.auth.AuthenticatedRequestExecutor { response },
            )
            return (repository().resolve(context, source()) as CloudPlaybackSourceResult.Failure).failure
        }

        assertEquals(
            CloudPlaybackSourceFailure.Timeout,
            classify(
                com.wenking.samoyedmusic.feature.account.auth.AuthenticatedResponse(
                    599,
                    "opaque",
                    failureCategory = com.wenking.samoyedmusic.feature.account.auth.AuthFailureDiagnosticCategory.TIMEOUT,
                ),
            ),
        )
        assertEquals(
            CloudPlaybackSourceFailure.Network,
            classify(
                com.wenking.samoyedmusic.feature.account.auth.AuthenticatedResponse(
                    599,
                    "opaque",
                    failureCategory = com.wenking.samoyedmusic.feature.account.auth.AuthFailureDiagnosticCategory.CONNECTION,
                ),
            ),
        )
        assertEquals(
            CloudPlaybackSourceFailure.InvalidResponse,
            classify(
                com.wenking.samoyedmusic.feature.account.auth.AuthenticatedResponse(
                    599,
                    "opaque",
                    failureCategory = com.wenking.samoyedmusic.feature.account.auth.AuthFailureDiagnosticCategory.OTHER,
                ),
            ),
        )
        assertEquals(
            CloudPlaybackSourceFailure.RateLimited,
            classify(com.wenking.samoyedmusic.feature.account.auth.AuthenticatedResponse(429, "provider")),
        )
        assertEquals(
            CloudPlaybackSourceFailure.ProviderFailure(503),
            classify(com.wenking.samoyedmusic.feature.account.auth.AuthenticatedResponse(503, "provider")),
        )
    }

    @Test
    fun liteTypedTransportFailuresRemainDistinctThroughGatewayAndCloudRepository() = runBlocking {
        val cases = listOf(
            AuthFailure.Network to CloudPlaybackSourceFailure.Network,
            AuthFailure.Timeout to CloudPlaybackSourceFailure.Timeout,
            AuthFailure.RateLimited to CloudPlaybackSourceFailure.RateLimited,
            AuthFailure.InvalidResponse to CloudPlaybackSourceFailure.InvalidResponse,
            AuthFailure.InvalidCredentials to CloudPlaybackSourceFailure.AuthRequired,
            AuthFailure.SessionExpired to CloudPlaybackSourceFailure.StaleSession,
            AuthFailure.ProviderFailure(503, "provider") to CloudPlaybackSourceFailure.ProviderFailure(503),
        )
        for ((failure, expected) in cases) {
            val gateway = KugouLiteAuthProviderGateway(
                transport = object : KugouAuthTransport {
                    override suspend fun execute(request: Request): AuthGatewayResult<KugouAuthHttpResponse> =
                        AuthGatewayResult.Failure(failure)
                },
            )
            val result = repository().resolve(context(gateway), source())
            assertEquals(expected, (result as CloudPlaybackSourceResult.Failure).failure)
        }
    }

    private fun repository() = KugouCloudPlaybackSourceRepository(
        expectedNamespace = KugouSessionNamespace.LITE,
        requestFactory = ::liteCloudPlaybackRequest,
        isCurrent = { true },
    )

    private fun source() = PlaybackSourceContext.PrivateMusicCloudResolution(
        membershipId = CloudMembershipId(
            accountIdentity = ACCOUNT,
            providerKvId = "cloud-kv",
            sessionNamespace = KugouSessionNamespace.LITE,
        ),
        sourceRef = CloudPlaybackSourceRef(
            providerHash = "ab".repeat(16),
            audioId = "501",
            albumAudioId = "601",
            fileName = "cloud.mp3",
        ),
    )

    private fun context(gateway: KugouLiteAuthProviderGateway): AuthenticatedRequestContext =
        context(gateway.authenticatedExecutor(CREDENTIAL, DEVICE))

    private fun context(
        executor: com.wenking.samoyedmusic.feature.account.auth.AuthenticatedRequestExecutor,
    ) = AuthenticatedRequestContext(
        accountIdentity = ACCOUNT,
        sessionGeneration = SessionGeneration(7, KugouSessionNamespace.LITE),
        provider = AccountProvider.KUGOU,
        deviceContext = AuthenticatedDeviceContext(DEVICE.mid, DEVICE.uuid, DEVICE.dfid, DEVICE.deviceCode),
        executor = executor,
        sessionNamespace = KugouSessionNamespace.LITE,
    )

    private class UnknownLengthBody(bytes: ByteArray) : ResponseBody() {
        private val buffer = Buffer().write(bytes)
        override fun contentType(): MediaType? = null
        override fun contentLength(): Long = -1L
        override fun source(): BufferedSource = buffer
    }

    private class ImmediateBodyCallFactory(private val body: ResponseBody) : Call.Factory {
        override fun newCall(request: Request): Call = ImmediateBodyCall(request, body)
    }

    private class ImmediateBodyCall(
        private val providerRequest: Request,
        private val body: ResponseBody,
    ) : Call {
        private var executed = false
        private var cancelled = false
        override fun request(): Request = providerRequest
        override fun execute(): Response = error("Synchronous execution is forbidden")
        override fun enqueue(responseCallback: Callback) {
            executed = true
            responseCallback.onResponse(
                this,
                Response.Builder()
                    .request(providerRequest)
                    .protocol(Protocol.HTTP_1_1)
                    .code(200)
                    .message("OK")
                    .body(body)
                    .build(),
            )
        }
        override fun cancel() { cancelled = true }
        override fun isExecuted(): Boolean = executed
        override fun isCanceled(): Boolean = cancelled
        override fun timeout(): Timeout = Timeout.NONE
        override fun addEventListener(eventListener: EventListener) = Unit
        override fun <T : Any> tag(type: KClass<T>): T? = null
        override fun <T> tag(type: Class<out T>): T? = null
        override fun <T : Any> tag(type: KClass<T>, computeIfAbsent: () -> T): T = computeIfAbsent()
        override fun <T : Any> tag(type: Class<T>, computeIfAbsent: () -> T): T = computeIfAbsent()
        public override fun clone(): Call = ImmediateBodyCall(providerRequest, body)
    }

    companion object {
        private val ACCOUNT = AccountIdentity(AccountProvider.KUGOU, "42")
        private val DEVICE = InstallDeviceIdentity(
            installationId = "cloud-c2-repair-install",
            providerSeed = "cloud-c2-repair-seed",
            mid = "281949768489412648962353822266799178366",
            uuid = "cloud-c2-repair-uuid",
            deviceCode = "android",
            dfid = "cloud-c2-repair-dfid",
        )
        private val CREDENTIAL = AccountCredentialEnvelope(
            accountIdentity = ACCOUNT,
            token = "synthetic-lite-cloud-token",
            protocolProfile = LITE_CREDENTIAL_PROFILE,
            credentialVersion = 7,
        )
    }
}
