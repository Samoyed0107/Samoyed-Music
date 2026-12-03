package com.wenking.samoyedmusic.data.remote.kugou.auth

import com.wenking.samoyedmusic.core.remote.isTransientRemoteTransportFailure
import com.wenking.samoyedmusic.core.remote.KugouBackend
import com.wenking.samoyedmusic.feature.account.auth.authenticatedAuthorityMismatchResponse
import com.google.gson.Gson
import com.google.gson.JsonElement
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import com.wenking.samoyedmusic.diagnostics.PlaybackDiagnosticAttempt
import com.wenking.samoyedmusic.feature.account.auth.AccountCredentialEnvelope
import com.wenking.samoyedmusic.feature.account.auth.AccountIdentity
import com.wenking.samoyedmusic.feature.account.auth.AccountProvider
import com.wenking.samoyedmusic.feature.account.auth.AuthFailure
import com.wenking.samoyedmusic.feature.account.auth.AuthGatewayResult
import com.wenking.samoyedmusic.feature.account.auth.AuthFailureDiagnosticCategory
import com.wenking.samoyedmusic.feature.account.auth.AuthProviderGateway
import com.wenking.samoyedmusic.feature.account.auth.AuthenticatedRequest
import com.wenking.samoyedmusic.feature.account.auth.AuthenticatedRequestExecutor
import com.wenking.samoyedmusic.feature.account.auth.AuthenticatedRequestPurpose
import com.wenking.samoyedmusic.feature.account.auth.AuthenticatedResponse
import com.wenking.samoyedmusic.feature.account.auth.AUTHENTICATED_RESPONSE_STALE_SESSION_STATUS
import com.wenking.samoyedmusic.feature.account.auth.AuthenticatedDispatchAdmission
import com.wenking.samoyedmusic.feature.account.auth.AuthenticatedDispatchCancellation
import com.wenking.samoyedmusic.feature.account.auth.AuthenticatedDispatchCoordinator
import com.wenking.samoyedmusic.feature.account.auth.AuthenticatedDispatchStage
import com.wenking.samoyedmusic.feature.account.auth.DispatchAwareAuthenticatedExecutor
import com.wenking.samoyedmusic.feature.account.auth.DeviceRegistrationResult
import com.wenking.samoyedmusic.feature.account.auth.InstallDeviceIdentity
import com.wenking.samoyedmusic.feature.account.auth.MainlandChinaPhone
import com.wenking.samoyedmusic.feature.account.auth.QrLoginChallenge
import com.wenking.samoyedmusic.feature.account.auth.QrPollResult
import com.wenking.samoyedmusic.feature.account.auth.SmsSendReceipt
import java.io.IOException
import java.io.InterruptedIOException
import java.net.SocketTimeoutException
import javax.net.ssl.SSLException
import java.nio.charset.StandardCharsets
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference
import kotlin.coroutines.coroutineContext
import kotlin.coroutines.resume
import kotlinx.coroutines.suspendCancellableCoroutine
import okhttp3.Call
import okhttp3.Callback
import okhttp3.ConnectionSpec
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response

private val SAFE_PROVIDER_RESPONSE_HEADER_NAMES = setOf("ssa-code", "ssaCode", "eventid", "event-id")

data class KugouAuthHttpResponse(
    val statusCode: Int,
    val body: String,
    val bodyBytes: ByteArray? = null,
    val headers: Map<String, String> = emptyMap(),
)

/** Keep signed query credentials on the original endpoint while allowing connection recovery. */
internal object KugouNoRedirects

internal data class KugouAuthResponseLimit(val maximumBytes: Long) {
    init {
        require(maximumBytes in 1..1_048_576)
    }
}

fun interface KugouAuthTransport {
    suspend fun execute(request: Request): AuthGatewayResult<KugouAuthHttpResponse>

    fun cancelActiveRequests() = Unit
}

internal interface GenerationAwareKugouAuthTransport {
    suspend fun executeAuthenticated(
        request: Request,
        admission: AuthenticatedDispatchAdmission,
    ): AuthGatewayResult<KugouAuthHttpResponse>
}

private sealed interface AuthenticatedCallAdmissionState {
    data object Pending : AuthenticatedCallAdmissionState
    data object Cancelled : AuthenticatedCallAdmissionState
    data object Completed : AuthenticatedCallAdmissionState
    data class Admitted(val lease: AuthenticatedDispatchCoordinator.Lease) : AuthenticatedCallAdmissionState
}

private data class AuthenticatedCompletionClaim(
    val lease: AuthenticatedDispatchCoordinator.Lease?,
)

private class AuthenticatedCallAdmission(
    private val cancellation: AuthenticatedDispatchCancellation,
) {
    private val state = AtomicReference<AuthenticatedCallAdmissionState>(AuthenticatedCallAdmissionState.Pending)

    fun tryAdmit(lease: AuthenticatedDispatchCoordinator.Lease): Boolean =
        state.compareAndSet(
            AuthenticatedCallAdmissionState.Pending,
            AuthenticatedCallAdmissionState.Admitted(lease),
        )

    fun cancel(): AuthenticatedDispatchCoordinator.Lease? {
        while (true) {
            when (val current = state.get()) {
                AuthenticatedCallAdmissionState.Pending -> {
                    if (state.compareAndSet(current, AuthenticatedCallAdmissionState.Cancelled)) {
                        cancellation.cancel()
                        return null
                    }
                }
                is AuthenticatedCallAdmissionState.Admitted -> {
                    if (state.compareAndSet(current, AuthenticatedCallAdmissionState.Cancelled)) {
                        current.lease.cancel()
                        return current.lease
                    }
                }
                AuthenticatedCallAdmissionState.Cancelled,
                AuthenticatedCallAdmissionState.Completed,
                -> return null
            }
        }
    }

    fun tryComplete(): AuthenticatedCompletionClaim? {
        while (true) {
            when (val current = state.get()) {
                AuthenticatedCallAdmissionState.Pending -> {
                    if (state.compareAndSet(current, AuthenticatedCallAdmissionState.Completed)) {
                        return AuthenticatedCompletionClaim(null)
                    }
                }
                is AuthenticatedCallAdmissionState.Admitted -> {
                    if (state.compareAndSet(current, AuthenticatedCallAdmissionState.Completed)) {
                        return AuthenticatedCompletionClaim(current.lease)
                    }
                }
                AuthenticatedCallAdmissionState.Cancelled,
                AuthenticatedCallAdmissionState.Completed,
                -> return null
            }
        }
    }

    fun isCancelled(): Boolean = state.get() === AuthenticatedCallAdmissionState.Cancelled
}

internal class OkHttpKugouAuthTransport private constructor(
    private val client: OkHttpClient,
    private val testCallFactory: Call.Factory?,
    private val dispatchProbe: (AuthenticatedDispatchStage) -> Unit,
) : KugouAuthTransport, GenerationAwareKugouAuthTransport {
    constructor(client: OkHttpClient = defaultAuthClient()) : this(client, null, {})

    internal constructor(
        callFactory: Call.Factory,
        dispatchProbe: (AuthenticatedDispatchStage) -> Unit = {},
    ) : this(defaultAuthClient(), callFactory, dispatchProbe)

    private val noRedirectClient: OkHttpClient by lazy {
        client.newBuilder()
            .followRedirects(false)
            .followSslRedirects(false)
            .build()
    }

    private val noAutomaticReplayClient: OkHttpClient by lazy {
        noRedirectClient.newBuilder().retryOnConnectionFailure(false).build()
    }

    override suspend fun execute(request: Request): AuthGatewayResult<KugouAuthHttpResponse> =
        executeWithAdmission(request, null)

    override suspend fun executeAuthenticated(
        request: Request,
        admission: AuthenticatedDispatchAdmission,
    ): AuthGatewayResult<KugouAuthHttpResponse> = executeWithAdmission(request, admission)

    private suspend fun executeWithAdmission(
        request: Request,
        admission: AuthenticatedDispatchAdmission?,
    ): AuthGatewayResult<KugouAuthHttpResponse> {
        val playbackDiagnosticAttempt = coroutineContext[PlaybackDiagnosticAttempt]
        val mvObservation = coroutineContext[com.wenking.samoyedmusic.data.remote.kugou.video.StandardMvWireObservation]
        val mvBehavior = request.tag(com.wenking.samoyedmusic.data.remote.kugou.video.StandardMvBehavior::class.java)
        val collectBackend = if (com.wenking.samoyedmusic.BuildConfig.DEBUG &&
            request.url.host == "collectservice.kugou.com" &&
            request.url.encodedPath in setOf("/v1/collect", "/v1/cancel_collect")
        ) when (request.url.queryParameter("appid")) { "1005" -> "standard"; "3116" -> "lite"; else -> "unknown" }
        else null
        return suspendCancellableCoroutine { continuation ->
            val effectiveClient = when {
                request.tag(KugouNoAutomaticReplay::class.java) != null -> noAutomaticReplayClient
                request.tag(KugouNoRedirects::class.java) != null -> noRedirectClient
                admission != null -> noRedirectClient
                else -> client
            }
            val call = (testCallFactory ?: effectiveClient).newCall(request)
            val callStartedNanos = System.nanoTime()
            var lease: AuthenticatedDispatchCoordinator.Lease? = null
            val cancellationClaimed = AtomicBoolean(false)
            val cancellation = AuthenticatedDispatchCancellation {
                if (cancellationClaimed.compareAndSet(false, true)) {
                    try {
                        call.cancel()
                    } finally {
                        if (admission != null) dispatchProbe(AuthenticatedDispatchStage.CANCELLED)
                    }
                }
            }
            val authenticatedCall = admission?.let { AuthenticatedCallAdmission(cancellation) }
            val unauthenticatedCompletionClaimed = AtomicBoolean(false)

            continuation.invokeOnCancellation {
                val state = authenticatedCall
                if (state == null) {
                    if (unauthenticatedCompletionClaimed.compareAndSet(false, true)) cancellation.cancel()
                } else {
                    state.cancel()?.let { requireNotNull(admission).release(it) }
                }
            }

            fun complete(result: AuthGatewayResult<KugouAuthHttpResponse>) {
                val state = authenticatedCall
                if (state == null) {
                    if (!unauthenticatedCompletionClaimed.compareAndSet(false, true)) return
                } else {
                    val completion = state.tryComplete() ?: return
                    completion.lease?.let { requireNotNull(admission).release(it) }
                    dispatchProbe(AuthenticatedDispatchStage.COMPLETED)
                }
                continuation.resume(result)
            }

            val callback = object : Callback {
                override fun onFailure(call: Call, e: IOException) {
                    complete(e.toAuthGatewayFailure(call.timeout().timeoutNanos(), System.nanoTime() - callStartedNanos))
                }

                override fun onResponse(call: Call, response: Response) {
                    val result = try {
                        response.use {
                            val limit = request.tag(KugouAuthResponseLimit::class.java)?.maximumBytes
                            val bodyBytes = if (limit == null) {
                                response.body.bytes()
                            } else {
                                val declared = response.body.contentLength()
                                if (declared > limit) {
                                    return@use AuthGatewayResult.Failure(AuthFailure.InvalidResponse)
                                }
                                val source = response.body.source()
                                source.request(limit + 1L)
                                if (source.buffer.size > limit) {
                                    return@use AuthGatewayResult.Failure(AuthFailure.InvalidResponse)
                                }
                                source.readByteArray()
                            }
                            AuthGatewayResult.Success(
                                KugouAuthHttpResponse(
                                    statusCode = response.code,
                                    body = String(bodyBytes, StandardCharsets.UTF_8),
                                    bodyBytes = bodyBytes,
                                    headers = buildMap {
                                        SAFE_PROVIDER_RESPONSE_HEADER_NAMES.forEach { name ->
                                            response.header(name)?.takeIf(String::isNotBlank)?.let { put(name, it) }
                                        }
                                    },
                                ),
                            )
                        }
                    } catch (e: IOException) {
                        e.toAuthGatewayFailure(call.timeout().timeoutNanos(), System.nanoTime() - callStartedNanos)
                    }
                    complete(result)
                }
            }
            if (admission == null) {
                playbackDiagnosticAttempt?.markActiveTrackerNetworkStarted()
                mvBehavior?.let { mvObservation?.enqueued(it) }
                call.enqueue(callback)
                collectBackend?.let { com.wenking.samoyedmusic.feature.account.mvcollect.traceMvCollect(it, "dispatch", "enqueued") }
            } else {
                val state = requireNotNull(authenticatedCall)
                dispatchProbe(AuthenticatedDispatchStage.CALL_PREPARED)
                dispatchProbe(AuthenticatedDispatchStage.ADMISSION_ATTEMPT)
                try {
                    lease = admission.admit(
                        cancellation = cancellation,
                        claim = state::tryAdmit,
                    ) { activeLease ->
                        lease = activeLease
                        playbackDiagnosticAttempt?.markActiveTrackerNetworkStarted()
                        mvBehavior?.let { mvObservation?.enqueued(it) }
                        call.enqueue(callback)
                        collectBackend?.let { com.wenking.samoyedmusic.feature.account.mvcollect.traceMvCollect(it, "dispatch", "enqueued") }
                    }
                    if (lease == null) {
                        if (!state.isCancelled()) {
                            dispatchProbe(AuthenticatedDispatchStage.REJECTED_STALE)
                            complete(
                                AuthGatewayResult.Success(
                                    KugouAuthHttpResponse(
                                        AUTHENTICATED_RESPONSE_STALE_SESSION_STATUS,
                                        "Authenticated session generation is stale.",
                                    ),
                                ),
                            )
                        }
                    } else {
                        dispatchProbe(AuthenticatedDispatchStage.ADMITTED_AND_STARTED)
                    }
                } catch (error: RuntimeException) {
                    lease?.let(admission::release)
                    complete(AuthGatewayResult.Failure(AuthFailure.Network))
                }
            }
        }
    }

    internal companion object {
        fun defaultAuthClient(): OkHttpClient = OkHttpClient.Builder()
            .followRedirects(false)
            .followSslRedirects(false)
            .connectionSpecs(listOf(ConnectionSpec.MODERN_TLS, ConnectionSpec.COMPATIBLE_TLS))
            .connectTimeout(10, TimeUnit.SECONDS)
            .readTimeout(15, TimeUnit.SECONDS)
            .callTimeout(20, TimeUnit.SECONDS)
            .build()
    }
}

private fun IOException.toAuthFailure(): AuthFailure = when {
    this is SocketTimeoutException -> AuthFailure.Timeout
    this is InterruptedIOException && message?.contains("timeout", ignoreCase = true) == true -> AuthFailure.Timeout
    else -> AuthFailure.Network
}

private fun IOException.toAuthGatewayFailure(callTimeoutNanos: Long = 0L, elapsedNanos: Long = 0L): AuthGatewayResult.Failure = AuthGatewayResult.Failure(
    error = toAuthFailure(),
    automaticRecoveryAllowed = isTransientRemoteTransportFailure(callTimeoutNanos, elapsedNanos),
    diagnosticCategory = when {
        this is SSLException -> AuthFailureDiagnosticCategory.TLS
        this is SocketTimeoutException -> AuthFailureDiagnosticCategory.TIMEOUT
        this is InterruptedIOException && message?.contains("timeout", ignoreCase = true) == true ->
            AuthFailureDiagnosticCategory.TIMEOUT
        else -> AuthFailureDiagnosticCategory.CONNECTION
    },
)

class KugouAuthProviderGateway(
    private val requestFactory: KugouAuthRequestFactory,
    private val crypto: KugouAuthCrypto,
    private val transport: KugouAuthTransport = OkHttpKugouAuthTransport(),
    private val parser: KugouAuthResponseParser = KugouAuthResponseParser(crypto),
    private val authenticatedRequestPolicies: Map<AuthenticatedRequestPurpose, KugouAuthenticatedRequestPolicy> = emptyMap(),
) : AuthProviderGateway {
    // Raw execution is the pre-publication Standard validation boundary, not a backend router.
    private val authBackend = KugouBackend.STANDARD
    private val credentialProfile = AuthPlatformProfile.repositoryStandardEvidenceBacked().id
    private val policiesByAuthority = authenticatedRequestPolicies.mapKeys { (purpose, policy) ->
        policy.backend to purpose
    }

    override suspend fun registerDevice(
        device: InstallDeviceIdentity,
        credential: AccountCredentialEnvelope?,
    ): AuthGatewayResult<DeviceRegistrationResult> {
        val prepared = when (val preparedResult = prepareProviderWire {
            requestFactory.prepareDeviceRegistration(device, credential)
        }) {
            is AuthGatewayResult.Success -> preparedResult.value
            is AuthGatewayResult.Failure -> return preparedResult
        }
        return execute(prepared) { response ->
            parser.parseDeviceRegistration(response, prepared.responseDecryptToken)
        }
    }

    override suspend fun createQrChallenge(
        device: InstallDeviceIdentity,
    ): AuthGatewayResult<QrLoginChallenge> = execute(
        KugouPreparedAuthRequest(requestFactory.createQrChallenge(device)),
        parser::parseQrChallenge,
    )

    override suspend fun pollQrChallenge(
        challenge: QrLoginChallenge,
        device: InstallDeviceIdentity,
    ): AuthGatewayResult<QrPollResult> = execute(
        KugouPreparedAuthRequest(requestFactory.pollQrChallenge(challenge.key, device)),
    ) { response ->
        parser.parseQrPoll(response, credentialVersion = 1L)
    }

    override suspend fun sendSmsCode(
        phone: MainlandChinaPhone,
        device: InstallDeviceIdentity,
    ): AuthGatewayResult<SmsSendReceipt> {
        val prepared = when (val preparedResult = prepareProviderWire {
            requestFactory.prepareSendSms(phone, device)
        }) {
            is AuthGatewayResult.Success -> preparedResult.value
            is AuthGatewayResult.Failure -> return preparedResult
        }
        return execute(prepared) { response ->
            parser.parseSmsSend(response, prepared.responseDecryptToken)
        }
    }

    override suspend fun loginBySms(
        phone: MainlandChinaPhone,
        verificationCode: String,
        device: InstallDeviceIdentity,
    ): AuthGatewayResult<AccountCredentialEnvelope> {
        val prepared = when (val preparedResult = prepareProviderWire {
            requestFactory.prepareSmsLogin(phone, verificationCode, device)
        }) {
            is AuthGatewayResult.Success -> preparedResult.value
            is AuthGatewayResult.Failure -> return preparedResult
        }
        return execute(prepared) { response ->
            parser.parseCredential(
                response = response,
                responseDecryptToken = prepared.responseDecryptToken,
                credentialVersion = 1L,
            )
        }
    }

    override fun authenticatedExecutor(
        credential: AccountCredentialEnvelope,
        device: InstallDeviceIdentity,
    ): AuthenticatedRequestExecutor = object : DispatchAwareAuthenticatedExecutor {
        override suspend fun execute(request: AuthenticatedRequest): AuthenticatedResponse =
            executeAuthenticatedRequest(request, credential, device, null)

        override suspend fun executeBound(
            request: AuthenticatedRequest,
            admission: AuthenticatedDispatchAdmission,
        ): AuthenticatedResponse = executeAuthenticatedRequest(request, credential, device, admission)
    }

    private suspend fun executeAuthenticatedRequest(
        request: AuthenticatedRequest,
        credential: AccountCredentialEnvelope,
        device: InstallDeviceIdentity,
        admission: AuthenticatedDispatchAdmission?,
    ): AuthenticatedResponse {
        if (
            request.backend != authBackend || requestFactory.profile.kugouBackend != authBackend ||
            requestFactory.profile.id != credentialProfile || credential.protocolProfile != credentialProfile ||
            credential.accountIdentity.provider != AccountProvider.KUGOU
        ) return authenticatedAuthorityMismatchResponse()
        if (admission != null) {
            if (!admission.matchesBackend(request.backend)) return authenticatedAuthorityMismatchResponse()
            if (!admission.isCurrent()) return AuthenticatedResponse(
                AUTHENTICATED_RESPONSE_STALE_SESSION_STATUS, "Authenticated session generation is stale.",
            )
        }
        val policy = policiesByAuthority[request.backend to request.purpose]
            ?: return AuthenticatedResponse(
                statusCode = 501,
                body = "No accepted authenticated request policy is configured for ${request.purpose.value}.",
            )
        if (request.backend != policy.backend) return authenticatedAuthorityMismatchResponse()
        val prepared = try {
            policy.prepare(request, credential, device)
        } catch (_: UnacceptedAuthProviderWireException) {
            return AuthenticatedResponse(
                statusCode = 400,
                body = "Standard authenticated logical request was rejected by the accepted provider policy.",
                failureCategory = AuthFailureDiagnosticCategory.LOCAL_POLICY_REJECT,
            )
        }
        val providerRequest = prepared.request
        if (!providerRequest.url.isHttps) {
            return AuthenticatedResponse(
                statusCode = 400,
                body = "Authenticated request policy produced an insecure URL.",
                failureCategory = AuthFailureDiagnosticCategory.LOCAL_POLICY_REJECT,
            )
        }
        val transportResult = if (admission != null && transport is GenerationAwareKugouAuthTransport) {
            transport.executeAuthenticated(providerRequest, admission)
        } else {
            transport.execute(providerRequest)
        }
        return when (val result = transportResult) {
            is AuthGatewayResult.Success -> {
                val transformedBody = runCatching {
                    prepared.responseBodyTransformer(result.value)
                }.getOrNull().orEmpty()
                AuthenticatedResponse(
                    statusCode = result.value.statusCode,
                    body = transformedBody,
                    bodyBytes = runCatching { prepared.responseBodyBytesTransformer(result.value) }.getOrNull(),
                    failureCategory = AuthFailureDiagnosticCategory.PROVIDER_HTTP_ERROR
                        .takeIf { result.value.statusCode !in 200..299 },
                    safeProviderHeaders = result.value.headers
                        .filterKeys(SAFE_PROVIDER_RESPONSE_HEADER_NAMES::contains)
                        .filterValues(String::isNotBlank),
                )
            }
            is AuthGatewayResult.Failure -> {
                com.wenking.samoyedmusic.diagnostics.RuntimeClosureDiagnostics.rankSynthetic599(
                    coroutineContext[PlaybackDiagnosticAttempt], result.diagnosticCategory,
                )
                AuthenticatedResponse(
                    statusCode = 599,
                    body = result.error.toString(),
                    failureCategory = result.diagnosticCategory,
                    transportFailure = result.error,
                    automaticRecoveryAllowed = result.automaticRecoveryAllowed,
                )
            }
        }
    }

    private suspend fun <T> execute(
        prepared: KugouPreparedAuthRequest,
        parse: (KugouAuthHttpResponse) -> AuthGatewayResult<T>,
    ): AuthGatewayResult<T> = when (val transportResult = transport.execute(prepared.request)) {
        is AuthGatewayResult.Failure -> transportResult
        is AuthGatewayResult.Success -> parse(transportResult.value)
    }

    private inline fun <T> prepareProviderWire(build: () -> T): AuthGatewayResult<T> = try {
        AuthGatewayResult.Success(build())
    } catch (error: UnacceptedAuthProviderWireException) {
        AuthGatewayResult.Failure(
            AuthFailure.ProviderFailure(
                code = null,
                message = error.message ?: "KuGou auth provider wire is not accepted.",
            ),
        )
    }
}

class KugouAuthResponseParser(
    private val crypto: KugouAuthCrypto,
    private val gson: Gson = Gson(),
) {
    fun parseQrChallenge(response: KugouAuthHttpResponse): AuthGatewayResult<QrLoginChallenge> =
        parseSuccessfulObject(response).flatMap { root ->
            val data = root.objectOrNull("data") ?: root
            val key = data.stringOrNull("qrcode") ?: data.stringOrNull("key")
                ?: return@flatMap AuthGatewayResult.Failure(AuthFailure.InvalidResponse)
            val payload = data.firstString("qrcode_img", "qrimg", "image", "qrcode_url", "url")
            AuthGatewayResult.Success(QrLoginChallenge(key, payload))
        }

    fun parseQrPoll(
        response: KugouAuthHttpResponse,
        credentialVersion: Long,
    ): AuthGatewayResult<QrPollResult> = parseSuccessfulObject(response).flatMap { root ->
        val data = root.objectOrNull("data")
        val status = data?.intOrNull("status")
            ?: data?.intOrNull("qr_status")
            ?: root.intOrNull("qr_status")
            ?: if (data == null) root.intOrNull("status") else null
            ?: return@flatMap AuthGatewayResult.Failure(AuthFailure.InvalidResponse)

        when (status) {
            0 -> AuthGatewayResult.Success(QrPollResult.Expired)
            1 -> AuthGatewayResult.Success(QrPollResult.Waiting)
            2 -> AuthGatewayResult.Success(QrPollResult.ScannedAwaitingConfirmation)
            4 -> parseCredentialObject(
                root = root,
                responseDecryptToken = null,
                credentialVersion = credentialVersion,
            ).map { QrPollResult.Authorized(it) }
            else -> AuthGatewayResult.Failure(AuthFailure.InvalidResponse)
        }
    }

    fun parseCredential(
        response: KugouAuthHttpResponse,
        responseDecryptToken: String?,
        credentialVersion: Long,
    ): AuthGatewayResult<AccountCredentialEnvelope> = parseSuccessfulSmsObject(response).flatMap { root ->
        parseCredentialObject(root, responseDecryptToken, credentialVersion, strictSms = true)
    }

    fun parseDeviceRegistration(
        response: KugouAuthHttpResponse,
        responseDecryptToken: String?,
    ): AuthGatewayResult<DeviceRegistrationResult> {
        val token = responseDecryptToken ?: return AuthGatewayResult.Failure(AuthFailure.InvalidResponse)
        val encryptedBytes = response.bodyBytes ?: return AuthGatewayResult.Failure(AuthFailure.InvalidResponse)
        val decrypted = crypto.decryptDeviceRegistrationResponse(encryptedBytes, token)
            ?: return AuthGatewayResult.Failure(AuthFailure.InvalidResponse)
        return parseSuccessfulObject(response.copy(body = decrypted)).flatMap { root ->
            val data = root.objectOrNull("data") ?: root
            val dfid = data.stringOrNull("dfid")?.takeIf(String::isNotBlank)
                ?: return@flatMap AuthGatewayResult.Failure(AuthFailure.InvalidResponse)
            AuthGatewayResult.Success(DeviceRegistrationResult(dfid))
        }
    }

    fun parseSmsSend(
        response: KugouAuthHttpResponse,
        responseDecryptToken: String?,
    ): AuthGatewayResult<SmsSendReceipt> = parseSuccessfulSmsObject(response).flatMap { root ->
        val merged = mergeSecuParams(root, responseDecryptToken)
            ?: return@flatMap AuthGatewayResult.Failure(AuthFailure.InvalidResponse)
        val data = merged.objectOrNull("data") ?: merged
        val retryAfter = data.intOrNull("retry_after")
            ?: data.intOrNull("retry_after_seconds")
            ?: merged.intOrNull("retry_after")
        AuthGatewayResult.Success(SmsSendReceipt(retryAfter?.coerceAtLeast(0)))
    }

    private fun parseCredentialObject(
        root: JsonObject,
        responseDecryptToken: String?,
        credentialVersion: Long,
        strictSms: Boolean = false,
    ): AuthGatewayResult<AccountCredentialEnvelope> {
        val merged = mergeSecuParams(root, responseDecryptToken, strictSms)
            ?: return AuthGatewayResult.Failure(AuthFailure.InvalidResponse)
        val data = merged.objectOrNull("data") ?: merged
        if (data.get("accounts")?.isJsonArray == true ||
            (strictSms && root.get("accounts")?.isJsonArray == true)) {
            return AuthGatewayResult.Failure(
                AuthFailure.ProviderFailure(
                    code = null,
                    message = "Provider returned a multi-account result without one accepted account identity.",
                ),
            )
        }
        val userId = data.firstString("userid", "user_id", "uid")?.takeIf(String::isNotBlank)
            ?: return AuthGatewayResult.Failure(AuthFailure.InvalidResponse)
        if (strictSms && (userId.toLongOrNull()?.let { it > 0 } != true ||
                userId.any { it !in '0'..'9' } ||
                !smsIdentitiesMatch(userId, root, data))) {
            return AuthGatewayResult.Failure(AuthFailure.InvalidResponse)
        }
        val token = data.stringOrNull("token")?.takeIf(String::isNotBlank)
            ?: return AuthGatewayResult.Failure(AuthFailure.InvalidResponse)
        if (strictSms && (data.get("token")?.takeIf(JsonElement::isJsonPrimitive)?.asJsonPrimitive?.isString != true ||
                !isSmsToken(token))) {
            return AuthGatewayResult.Failure(AuthFailure.InvalidResponse)
        }

        return AuthGatewayResult.Success(
            AccountCredentialEnvelope(
                accountIdentity = AccountIdentity(AccountProvider.KUGOU, userId),
                token = token,
                credentialVersion = credentialVersion,
            ),
        )
    }

    private fun mergeSecuParams(
        root: JsonObject,
        responseDecryptToken: String?,
        strictSms: Boolean = false,
    ): JsonObject? {
        val data = root.objectOrNull("data") ?: return root
        val encrypted = data.stringOrNull("secu_params") ?: return root.takeUnless {
            strictSms && data.has("secu_params")
        }
        val decryptToken = responseDecryptToken ?: return null
        val decrypted = crypto.decryptResponse(encrypted, decryptToken) ?: return null
        val decryptedObject = parseObject(decrypted) ?: if (strictSms) {
            // The selected V7 upstream also returns a decrypted string token.
            // Accept only a token-shaped string; account identity still comes from the response.
            val decoded = runCatching { JsonParser.parseString(decrypted) }.getOrNull()
            val token = when {
                decoded == null -> decrypted
                decoded.isJsonPrimitive && decoded.asJsonPrimitive.isString -> decoded.asString
                else -> return null
            }
            if (token == null || !isSmsToken(token)) return null
            JsonObject().apply { addProperty("token", token) }
        } else return null
        if (strictSms) {
            val identities = listOf("userid", "user_id", "uid")
            val userId = (identities.mapNotNull(data::stringOrNull) +
                identities.mapNotNull(decryptedObject::stringOrNull)).firstOrNull() ?: return null
            if (!smsIdentitiesMatch(userId, root, data, decryptedObject)) return null
            val outerToken = data.stringOrNull("token")
            val innerToken = decryptedObject.stringOrNull("token")
            if (!outerToken.isNullOrBlank() && !innerToken.isNullOrBlank() && outerToken != innerToken) return null
            if (data.get("accounts")?.isJsonArray == true || decryptedObject.get("accounts")?.isJsonArray == true) return null
        }
        val mergedData = data.deepCopy()
        decryptedObject.entrySet().forEach { (key, value) -> mergedData.add(key, value) }
        return root.deepCopy().also { it.add("data", mergedData) }
    }

    private fun smsIdentitiesMatch(expected: String, vararg objects: JsonObject): Boolean =
        objects.all { obj ->
            listOf("userid", "user_id", "uid").all { name ->
                !obj.has(name) || (obj.get(name)?.isJsonPrimitive == true && obj.stringOrNull(name) == expected)
            }
        }

    private fun isSmsToken(token: String): Boolean =
        token.isNotBlank() && token !in setOf("null", "true", "false") &&
            token.none { it.isWhitespace() || it.isISOControl() || it in "\\\"{}[]" }

    private fun parseSuccessfulSmsObject(response: KugouAuthHttpResponse): AuthGatewayResult<JsonObject> =
        parseSuccessfulObject(response).flatMap { root ->
            // Do not infer SMS acceptance from HTTP 200 or an absent/malformed status.
            val status = root.get("status")?.takeIf(JsonElement::isJsonPrimitive)?.asString
            if (status != "1") return@flatMap AuthGatewayResult.Failure(AuthFailure.InvalidResponse)
            val alternateError = root.intOrNull("errcode")
            if (alternateError != null && alternateError != 0) {
                return@flatMap AuthGatewayResult.Failure(mapProviderFailure(
                    alternateError,
                    root.firstString("error_msg", "errmsg", "error", "message"),
                    root.firstString("ssaCode", "ssa_code", "eventid", "event_id"),
                ))
            }
            AuthGatewayResult.Success(root)
        }

    private fun parseSuccessfulObject(response: KugouAuthHttpResponse): AuthGatewayResult<JsonObject> {
        when (response.statusCode) {
            401 -> return AuthGatewayResult.Failure(AuthFailure.InvalidCredentials)
            403 -> return AuthGatewayResult.Failure(AuthFailure.AccessDenied)
            429 -> return AuthGatewayResult.Failure(AuthFailure.RateLimited)
        }
        if (response.statusCode !in 200..299) {
            return AuthGatewayResult.Failure(
                AuthFailure.ProviderFailure(response.statusCode, "HTTP ${response.statusCode}"),
            )
        }

        val root = parseObject(response.body)
            ?: return AuthGatewayResult.Failure(AuthFailure.InvalidResponse)
        val errorCode = root.intOrNull("error_code") ?: root.intOrNull("errcode")
        if (errorCode != null && errorCode != 0) {
            return AuthGatewayResult.Failure(
                mapProviderFailure(
                    code = errorCode,
                    message = root.firstString("error_msg", "errmsg", "error", "message"),
                    eventId = root.firstString("ssaCode", "ssa_code", "eventid", "event_id")
                        ?: response.headers.firstHeader("ssa-code", "ssaCode", "eventid", "event-id"),
                ),
            )
        }
        val providerStatus = root.intOrNull("status")
        if (providerStatus != null && providerStatus != 1) {
            return AuthGatewayResult.Failure(
                AuthFailure.ProviderFailure(
                    errorCode,
                    root.firstString("error_msg", "errmsg", "error", "message")
                        ?: "Provider authentication status=$providerStatus",
                ),
            )
        }
        return AuthGatewayResult.Success(root)
    }

    private fun mapProviderFailure(code: Int?, message: String?, eventId: String?): AuthFailure = when (code) {
        20017 -> AuthFailure.SessionExpired
        20028 -> AuthFailure.RiskVerificationRequired(eventId)
        else -> AuthFailure.ProviderFailure(code, message)
    }

    private fun parseObject(json: String): JsonObject? = runCatching {
        JsonParser.parseString(json).takeIf(JsonElement::isJsonObject)?.asJsonObject
    }.getOrNull()
}

data class KugouPreparedAuthenticatedRequest(
    val request: Request,
    val responseBodyTransformer: (KugouAuthHttpResponse) -> String? = { response -> response.body },
    val responseBodyBytesTransformer: (KugouAuthHttpResponse) -> ByteArray? = { response -> null },
)

fun interface KugouAuthenticatedRequestPolicy {
    val backend: KugouBackend get() = KugouBackend.STANDARD

    fun prepare(
        request: AuthenticatedRequest,
        credential: AccountCredentialEnvelope,
        device: InstallDeviceIdentity,
    ): KugouPreparedAuthenticatedRequest
}

/** Standard-only policy authority, checked before any endpoint proof or wire preparation. */
internal abstract class StandardKugouAuthenticatedRequestPolicy : KugouAuthenticatedRequestPolicy {
    final override val backend: KugouBackend = KugouBackend.STANDARD

    final override fun prepare(
        request: AuthenticatedRequest,
        credential: AccountCredentialEnvelope,
        device: InstallDeviceIdentity,
    ): KugouPreparedAuthenticatedRequest {
        if (request.backend != backend || credential.accountIdentity.provider != AccountProvider.KUGOU ||
            credential.protocolProfile != AuthPlatformProfile.repositoryStandardEvidenceBacked().id
        ) throw UnacceptedAuthProviderWireException("Authenticated request backend/profile contradicts Standard policy authority.")
        return prepareStandard(request, credential, device)
    }

    protected abstract fun prepareStandard(
        request: AuthenticatedRequest,
        credential: AccountCredentialEnvelope,
        device: InstallDeviceIdentity,
    ): KugouPreparedAuthenticatedRequest
}

private fun JsonObject.objectOrNull(name: String): JsonObject? =
    get(name)?.takeIf(JsonElement::isJsonObject)?.asJsonObject

private fun JsonObject.stringOrNull(name: String): String? = runCatching {
    get(name)?.takeUnless(JsonElement::isJsonNull)?.asString
}.getOrNull()

private fun JsonObject.intOrNull(name: String): Int? = runCatching {
    get(name)?.takeUnless(JsonElement::isJsonNull)?.asInt
}.getOrNull()

private fun JsonObject.firstString(vararg names: String): String? =
    names.firstNotNullOfOrNull(::stringOrNull)

private fun Map<String, String>.firstHeader(vararg names: String): String? =
    names.firstNotNullOfOrNull { requested ->
        entries.firstOrNull { (actual, _) -> actual.equals(requested, ignoreCase = true) }?.value
    }

private inline fun <T, R> AuthGatewayResult<T>.map(transform: (T) -> R): AuthGatewayResult<R> = when (this) {
    is AuthGatewayResult.Success -> AuthGatewayResult.Success(transform(value))
    is AuthGatewayResult.Failure -> this
}

private inline fun <T, R> AuthGatewayResult<T>.flatMap(
    transform: (T) -> AuthGatewayResult<R>,
): AuthGatewayResult<R> = when (this) {
    is AuthGatewayResult.Success -> transform(value)
    is AuthGatewayResult.Failure -> this
}
