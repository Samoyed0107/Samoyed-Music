package com.wenking.samoyedmusic.data.remote.kugou.auth

import com.wenking.samoyedmusic.feature.account.auth.AccountCredentialEnvelope
import com.wenking.samoyedmusic.feature.account.auth.AccountIdentity
import com.wenking.samoyedmusic.feature.account.auth.AccountProvider
import com.wenking.samoyedmusic.feature.account.auth.AuthFailure
import com.wenking.samoyedmusic.feature.account.auth.AuthGatewayResult
import com.wenking.samoyedmusic.feature.account.auth.AuthenticatedRequest
import com.wenking.samoyedmusic.feature.account.auth.AuthenticatedRequestPurpose
import com.wenking.samoyedmusic.feature.account.auth.AUTHENTICATED_RESPONSE_STALE_SESSION_STATUS
import com.wenking.samoyedmusic.feature.account.auth.AuthenticatedDispatchCoordinator
import com.wenking.samoyedmusic.feature.account.auth.DispatchAwareAuthenticatedExecutor
import com.wenking.samoyedmusic.feature.account.auth.SessionGenerationAuthority
import com.wenking.samoyedmusic.feature.account.auth.InstallDeviceIdentity
import com.wenking.samoyedmusic.feature.account.auth.MainlandChinaPhone
import com.wenking.samoyedmusic.feature.account.auth.QrLoginChallenge
import com.wenking.samoyedmusic.feature.account.auth.QrPollResult
import kotlinx.coroutines.test.runTest
import okhttp3.Request
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okhttp3.RequestBody.Companion.toRequestBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class KugouAuthGatewayTest {
    private val device = InstallDeviceIdentity(
        installationId = "install-1",
        providerSeed = "seed-1",
        mid = "mid-1",
        uuid = "uuid-1",
        deviceCode = "android-test",
        dfid = "dfid-1",
    )
    private val crypto = GatewayCrypto()
    private val requests = KugouAuthRequestFactory(
        crypto = crypto,
        clockMillis = { 1_700_000_000_123L },
    )

    @Test
    fun productionPolicies_areStandardOnly_andRejectContradictoryBackendOrCredentialBeforeEndpointValidation() {
        val credential = AccountCredentialEnvelope(AccountIdentity(AccountProvider.KUGOU, "42"), "fixture-token", credentialVersion = 1)
        val request = com.wenking.samoyedmusic.data.remote.kugou.profile.KugouProfileProtocol.logicalReadRequest()
        for (policy in productionAuthenticatedRequestPolicies().values) {
            assertEquals(com.wenking.samoyedmusic.core.remote.KugouBackend.STANDARD, policy.backend)
            for ((r, c) in listOf(request.copy(backend = com.wenking.samoyedmusic.core.remote.KugouBackend.LITE) to credential,
                request to credential.copy(protocolProfile = "contradictory-fixture-profile"))) {
                val error = org.junit.Assert.assertThrows(UnacceptedAuthProviderWireException::class.java) { policy.prepare(r, c, device) }
                assertTrue(error.message.orEmpty().contains("authority"))
            }
        }
    }

    @Test
    fun rawBackendMismatch_cannotLookupByPurposeOrInvokePolicyPreparation() = runTest {
        var preparationCount = 0
        val transport = RecordingTransport(KugouAuthHttpResponse(200, "unused"))
        val gateway = KugouAuthProviderGateway(requests, crypto, transport,
            authenticatedRequestPolicies = mapOf(PROFILE_READ_AUTHENTICATED_PURPOSE to KugouAuthenticatedRequestPolicy { _, _, _ ->
                preparationCount++
                KugouPreparedAuthenticatedRequest(Request.Builder().url("https://example.invalid/offline").build())
            }))
        val credential = AccountCredentialEnvelope(AccountIdentity(AccountProvider.KUGOU, "42"), "fixture-token", credentialVersion = 1)
        val response = gateway.authenticatedExecutor(credential, device).execute(
            com.wenking.samoyedmusic.data.remote.kugou.profile.KugouProfileProtocol.logicalReadRequest().copy(backend = com.wenking.samoyedmusic.core.remote.KugouBackend.LITE))
        assertEquals(409, response.statusCode)
        assertEquals(0, preparationCount)
        assertEquals(0, transport.requests.size)
    }

    @Test
    fun rawStandardGateway_rejectsLiteRetaggedProfile_beforeTransport() = runTest {
        val transport = RecordingTransport(KugouAuthHttpResponse(200, "unused"))
        val gateway = KugouAuthProviderGateway(requests, crypto, transport,
            authenticatedRequestPolicies = mapOf(PROFILE_READ_AUTHENTICATED_PURPOSE to KugouProfileReadAuthenticatedPolicy()))
        val credential = AccountCredentialEnvelope(AccountIdentity(AccountProvider.KUGOU, "42"), "fixture-token", credentialVersion = 1)
        val valid = com.wenking.samoyedmusic.data.remote.kugou.profile.KugouProfileProtocol.logicalReadRequest()
        val response = gateway.authenticatedExecutor(credential, device).execute(valid.copy(backend = com.wenking.samoyedmusic.core.remote.KugouBackend.LITE))
        assertEquals(409, response.statusCode)
        assertEquals(0, transport.requests.size)
    }

    @Test
    fun standardPolicy_rejectsLiteRetaggedRequest_beforeProofPreparation() {
        val credential = AccountCredentialEnvelope(AccountIdentity(AccountProvider.KUGOU, "42"), "fixture-token", credentialVersion = 1)
        val request = com.wenking.samoyedmusic.data.remote.kugou.profile.KugouProfileProtocol.logicalReadRequest()
        org.junit.Assert.assertThrows(UnacceptedAuthProviderWireException::class.java) {
            KugouProfileReadAuthenticatedPolicy().prepare(request.copy(backend = com.wenking.samoyedmusic.core.remote.KugouBackend.LITE), credential, device)
        }
    }

    @Test
    fun rawStandardGateway_rejectsContradictoryCredentialProfile_withoutTransport() = runTest {
        val transport = RecordingTransport(KugouAuthHttpResponse(200, "unused"))
        val gateway = KugouAuthProviderGateway(requests, crypto, transport,
            authenticatedRequestPolicies = mapOf(PROFILE_READ_AUTHENTICATED_PURPOSE to KugouProfileReadAuthenticatedPolicy()))
        val credential = AccountCredentialEnvelope(AccountIdentity(AccountProvider.KUGOU, "42"), "fixture-token",
            protocolProfile = "contradictory-fixture-profile", credentialVersion = 1)
        val response = gateway.authenticatedExecutor(credential, device).execute(com.wenking.samoyedmusic.data.remote.kugou.profile.KugouProfileProtocol.logicalReadRequest())
        assertEquals(409, response.statusCode)
        assertEquals(0, transport.requests.size)
    }

    @Test
    fun boundGateway_rejectsBothRequestAdmissionBackendMismatchDirections_withoutTransport() = runTest {
        for (namespace in listOf(com.wenking.samoyedmusic.feature.account.auth.KugouSessionNamespace.STANDARD, com.wenking.samoyedmusic.feature.account.auth.KugouSessionNamespace.LITE)) {
            val transport = RecordingTransport(KugouAuthHttpResponse(200, "unused"))
            val gateway = KugouAuthProviderGateway(requests, crypto, transport,
                authenticatedRequestPolicies = mapOf(PROFILE_READ_AUTHENTICATED_PURPOSE to KugouProfileReadAuthenticatedPolicy()))
            val credential = AccountCredentialEnvelope(AccountIdentity(AccountProvider.KUGOU, "42"), "fixture-token", credentialVersion = 1)
            val generations = SessionGenerationAuthority(namespace = namespace)
            val coordinator = AuthenticatedDispatchCoordinator(Any(), generations)
            val backend = if (namespace == com.wenking.samoyedmusic.feature.account.auth.KugouSessionNamespace.STANDARD)
                com.wenking.samoyedmusic.core.remote.KugouBackend.STANDARD else com.wenking.samoyedmusic.core.remote.KugouBackend.LITE
            val opposite = if (backend == com.wenking.samoyedmusic.core.remote.KugouBackend.STANDARD)
                com.wenking.samoyedmusic.core.remote.KugouBackend.LITE else com.wenking.samoyedmusic.core.remote.KugouBackend.STANDARD
            val response = (gateway.authenticatedExecutor(credential, device) as DispatchAwareAuthenticatedExecutor).executeBound(
                com.wenking.samoyedmusic.data.remote.kugou.profile.KugouProfileProtocol.logicalReadRequest().copy(backend = opposite),
                coordinator.binding(generations.current(), backend))
            assertEquals(409, response.statusCode)
            assertEquals(0, transport.requests.size)
        }
    }

    @Test
    fun prePublicationStandardValidator_reachesFakeTransport_withoutLoggedInContext() = runTest {
        val transport = RecordingTransport(KugouAuthHttpResponse(200,
            """{"status":1,"error_code":0,"data":{"userid":42,"nickname":"fixture"}}"""))
        val gateway = KugouAuthProviderGateway(requests, crypto, transport,
            authenticatedRequestPolicies = mapOf(PROFILE_READ_AUTHENTICATED_PURPOSE to KugouProfileReadAuthenticatedPolicy()))
        val credential = AccountCredentialEnvelope(AccountIdentity(AccountProvider.KUGOU, "42"), "fixture-token", credentialVersion = 1)
        assertTrue(KugouStandardSecureSessionValidator(gateway).validate(credential, device.copy(dfid = null)) is AuthGatewayResult.Success)
        assertEquals(1, transport.requests.size)
        assertEquals("-", transport.requests.single().url.queryParameter("dfid"))
    }

    @Test
    fun qrCreate_mapsProviderKeyAndImageWithoutPersistedTtl() = runTest {
        val gateway = gatewayWith(
            """{"status":1,"error_code":0,"data":{"qrcode":"qr-key","qrcode_img":"data:image/png;base64,AAAA"}}""",
        )

        val challenge = successValue(gateway.createQrChallenge(device))

        assertEquals("qr-key", challenge.key)
        assertEquals("data:image/png;base64,AAAA", challenge.qrPayload)
    }

    @Test
    fun qrPolling_mapsOnlyAcceptedProviderStatuses() = runTest {
        assertEquals(QrPollResult.Expired, successValue(gatewayWith(qrPoll(0)).pollQrChallenge(QrLoginChallenge("k"), device)))
        assertEquals(QrPollResult.Waiting, successValue(gatewayWith(qrPoll(1)).pollQrChallenge(QrLoginChallenge("k"), device)))
        assertEquals(
            QrPollResult.ScannedAwaitingConfirmation,
            successValue(gatewayWith(qrPoll(2)).pollQrChallenge(QrLoginChallenge("k"), device)),
        )
        val authorized = successValue(
            gatewayWith(
                """{"status":1,"error_code":0,"data":{"status":4,"userid":"42","token":"token-1"}}""",
            ).pollQrChallenge(QrLoginChallenge("k"), device),
        ) as QrPollResult.Authorized
        assertEquals(AccountIdentity(AccountProvider.KUGOU, "42"), authorized.credential.accountIdentity)
    }

    @Test
    fun v7Login_parsesCredential_andEncryptedSecuParamsUseRequestScopedContext() = runTest {
        crypto.decryptedResponse = """{"userid":"42","token":"rotated-token"}"""
        val gateway = gatewayWith(
            """{"status":1,"error_code":0,"data":{"secu_params":"cipher-response"}}""",
        )

        val credential = successValue(
            gateway.loginBySms(MainlandChinaPhone.parse("13800138000")!!, "123456", device),
        )

        assertEquals(AccountIdentity(AccountProvider.KUGOU, "42"), credential.accountIdentity)
        assertEquals("rotated-token", credential.token)
        assertEquals("response-secret", crypto.lastDecryptToken)
    }

    @Test
    fun deviceRegistration_decryptsProviderBodyBeforeParsingDfid() = runTest {
        crypto.decryptedDeviceResponse =
            """{"status":1,"error_code":0,"data":{"dfid":"registered-dfid","token":"must-not-become-account"}}"""
        val gateway = gatewayWith("encrypted-device-response")

        val registration = successValue(gateway.registerDevice(device.copy(dfid = null), null))

        assertEquals("registered-dfid", registration.dfid)
        assertEquals("device-response-key", crypto.lastDeviceDecryptToken)
    }

    @Test
    fun knownExpiryRiskAndUnknownProviderCodes_remainDistinctOnExecutableV7Path() = runTest {
        val phone = MainlandChinaPhone.parse("13800138000")!!
        val expired = gatewayWith("""{"status":0,"error_code":20017,"error_msg":"expired"}""")
            .loginBySms(phone, "123456", device)
        assertEquals(AuthFailure.SessionExpired, (expired as AuthGatewayResult.Failure).error)

        val risk = gatewayWith(
            """{"status":0,"error_code":20028,"error_msg":"risk","ssaCode":"event-1"}""",
        ).loginBySms(phone, "123456", device)
        assertEquals(AuthFailure.RiskVerificationRequired("event-1"), (risk as AuthGatewayResult.Failure).error)

        val unknown = gatewayWith("""{"status":0,"error_code":29999,"error_msg":"unknown-code"}""")
            .loginBySms(phone, "123456", device)
        assertEquals(AuthFailure.ProviderFailure(29999, "unknown-code"), (unknown as AuthGatewayResult.Failure).error)
    }

    @Test
    fun http200_withoutProviderSuccess_isNotAuthenticationSuccess() = runTest {
        val result = gatewayWith(
            """{"status":0,"error_code":0,"error_msg":"provider rejected request","data":{"userid":"42","token":"must-not-accept"}}""",
        ).loginBySms(MainlandChinaPhone.parse("13800138000")!!, "123456", device)

        assertTrue(result is AuthGatewayResult.Failure)
    }

    @Test
    fun smsSend_explicitProviderAcceptance_returnsReceiptAfterOneTransportCall() = runTest {
        val transport = RecordingTransport(KugouAuthHttpResponse(200, """{"status":1,"error_code":0,"data":{"retry_after":45}}"""))
        val gateway = KugouAuthProviderGateway(requests, crypto, transport)

        val result = gateway.sendSmsCode(MainlandChinaPhone.parse("13800138000")!!, device.copy(dfid = null))

        assertEquals(45, successValue(result).resendAfterSeconds)
        assertEquals(1, transport.requests.size)
        assertEquals(KugouNoAutomaticReplay, transport.requests.single().tag(KugouNoAutomaticReplay::class.java))
        assertTrue(transport.requests.single().body!!.isOneShot())
    }

    @Test
    fun smsSend_missingOrMalformedStatus_neverReportsSuccess() {
        val parser = KugouAuthResponseParser(crypto)
        for (body in listOf("{}", """{"error_code":0}""", """{"status":1.5}""", """{"status":[1]}""")) {
            assertTrue(parser.parseSmsSend(KugouAuthHttpResponse(200, body), null) is AuthGatewayResult.Failure)
        }
        val risk = parser.parseSmsSend(KugouAuthHttpResponse(200, """{"status":0,"error_code":20028,"ssaCode":"fixture-event"}"""), null)
        assertEquals(AuthFailure.RiskVerificationRequired("fixture-event"), (risk as AuthGatewayResult.Failure).error)
        val receipt = successValue(parser.parseSmsSend(KugouAuthHttpResponse(200, """{"status":1,"error_code":0}"""), null))
        assertEquals(null, receipt.resendAfterSeconds)
    }

    @Test
    fun unknownMultiAccountShape_isProviderFailure_notInventedAccountSelection() = runTest {
        val result = gatewayWith(
            """{"status":1,"error_code":0,"data":{"accounts":[{"userid":"42"},{"userid":"43"}]}}""",
        ).loginBySms(MainlandChinaPhone.parse("13800138000")!!, "123456", device)

        val failure = (result as AuthGatewayResult.Failure).error
        assertTrue(failure is AuthFailure.ProviderFailure)
        assertTrue((failure as AuthFailure.ProviderFailure).message!!.contains("accepted account identity"))
    }

    @Test
    fun smsCredentialParser_rejectsMissingSuccessAndInvalidOrConflictingIdentity() {
        val parser = KugouAuthResponseParser(crypto)
        val malformed = listOf(
            """{"data":{"userid":"42","token":"fixture"}}""",
            """{"status":1,"data":{"userid":"0","token":"fixture"}}""",
            """{"status":1,"data":{"userid":"not-a-number","token":"fixture"}}""",
            """{"status":1,"data":{"userid":"42","uid":"43","token":"fixture"}}""",
            """{"status":1,"data":{"userid":"42","token":42}}""",
            """{"status":1,"data":{"userid":"42","token":""}}""",
        )
        for (body in malformed) {
            assertTrue(parser.parseCredential(KugouAuthHttpResponse(200, body), null, 1L) is AuthGatewayResult.Failure)
        }
    }

    @Test
    fun smsCredentialParser_decryptionRequiresConsistentIdentity() {
        val parser = KugouAuthResponseParser(crypto)
        val response = KugouAuthHttpResponse(200, """{"status":1,"data":{"userid":"42","secu_params":"offline-fixture"}}""")
        crypto.decryptedResponse = """{"userid":"43","token":"fixture"}"""
        assertTrue(parser.parseCredential(response, "fixture-context", 1L) is AuthGatewayResult.Failure)
        crypto.decryptedResponse = null
        assertTrue(parser.parseCredential(response, "fixture-context", 1L) is AuthGatewayResult.Failure)
        crypto.decryptedResponse = "offline-token"
        assertEquals("offline-token", successValue(parser.parseCredential(response, "fixture-context", 1L)).token)
        val missingAccount = KugouAuthHttpResponse(200, """{"status":1,"data":{"secu_params":"offline-fixture"}}""")
        assertTrue(parser.parseCredential(missingAccount, "fixture-context", 1L) is AuthGatewayResult.Failure)
    }

    @Test
    fun smsCredentialParser_rejectsDecryptedJsonNonStringScalars() {
        val parser = KugouAuthResponseParser(crypto)
        val response = KugouAuthHttpResponse(200,
            """{"status":1,"data":{"userid":"42","secu_params":"offline-fixture"}}""")
        for (plaintext in listOf("12345", "1e3", "true", "false", "null", "[]", "{}")) {
            crypto.decryptedResponse = plaintext
            assertTrue(plaintext, parser.parseCredential(response, "fixture-context", 1L) is AuthGatewayResult.Failure)
        }
        for (plaintext in listOf("offline-token", "\"12345\"", "\"offline-token\"")) {
            crypto.decryptedResponse = plaintext
            assertTrue(plaintext, parser.parseCredential(response, "fixture-context", 1L) is AuthGatewayResult.Success)
        }
    }

    @Test
    fun smsCredentialParser_rejectsOuterAccountChoicesAlongsideNestedCredential() {
        val response = KugouAuthHttpResponse(200,
            """{"status":1,"accounts":[{"userid":"42"},{"userid":"43"}],"data":{"userid":"42","token":"fixture"}}""")
        assertTrue(KugouAuthResponseParser(crypto).parseCredential(response, null, 1L) is AuthGatewayResult.Failure)
    }

    @Test
    fun authenticatedExecutor_keepsCredentialInsideAuthPolicy_andRejectsUnregisteredPurpose() = runTest {
        val capturedTokens = mutableListOf<String>()
        val transport = RecordingTransport(
            KugouAuthHttpResponse(
                200,
                "authenticated-ok",
                headers = mapOf(
                    "ssa-code" to "ssa-1",
                    "eventid" to "event-1",
                    "x-debug" to "not-safe",
                    "Authorization" to "not-safe",
                    "Set-Cookie" to "session=not-safe",
                ),
            ),
        )
        val purpose = AuthenticatedRequestPurpose("vip-display")
        val gateway = KugouAuthProviderGateway(
            requestFactory = requests,
            crypto = crypto,
            transport = transport,
            authenticatedRequestPolicies = mapOf(
                purpose to KugouAuthenticatedRequestPolicy { request, credential, requestDevice ->
                    capturedTokens += credential.token
                    KugouPreparedAuthenticatedRequest(
                        Request.Builder()
                            .url(request.endpoint)
                            .post((request.body ?: "").toRequestBody())
                            .header("mid", requestDevice.mid)
                            .header("Authorization", "Bearer ${credential.token}")
                            .build(),
                    )
                },
            ),
        )
        val credential = AccountCredentialEnvelope(
            AccountIdentity(AccountProvider.KUGOU, "42"),
            token = "secret-token",
            credentialVersion = 1,
        )
        val executor = gateway.authenticatedExecutor(credential, device)

        val accepted = executor.execute(
            AuthenticatedRequest(
                backend = com.wenking.samoyedmusic.core.remote.KugouBackend.STANDARD,
                purpose = purpose,
                endpoint = "https://kugouvip.kugou.com/v1/get_union_vip",
                method = "POST",
                body = "{}",
            ),
        )
        val rejected = executor.execute(
            AuthenticatedRequest(
                backend = com.wenking.samoyedmusic.core.remote.KugouBackend.STANDARD,
                purpose = AuthenticatedRequestPurpose("unknown-purpose"),
                endpoint = "https://example.invalid/",
            ),
        )

        assertEquals(200, accepted.statusCode)
        assertEquals("authenticated-ok", accepted.body)
        assertEquals(mapOf("ssa-code" to "ssa-1", "eventid" to "event-1"), accepted.safeProviderHeaders)
        assertEquals(listOf("secret-token"), capturedTokens)
        assertEquals(1, transport.requests.size)
        assertEquals(501, rejected.statusCode)
        assertTrue(rejected.safeProviderHeaders.isEmpty())
        assertEquals(1, transport.requests.size)
    }

    @Test
    fun boundExecutorUsesRealOkHttpAdmissionAndPreservesRawResponseBytes() = runTest {
        var networkStarts = 0
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            networkStarts += 1
            Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1)
                .code(200).message("OK").body(byteArrayOf(0x41, 0x42).toResponseBody()).build()
        }.build()
        val purpose = AuthenticatedRequestPurpose("offline-bound-test")
        val gateway = KugouAuthProviderGateway(
            requestFactory = requests,
            crypto = crypto,
            transport = OkHttpKugouAuthTransport(client),
            authenticatedRequestPolicies = mapOf(purpose to KugouAuthenticatedRequestPolicy { _, _, _ ->
                KugouPreparedAuthenticatedRequest(
                    Request.Builder().url("https://example.invalid/offline").build(),
                    responseBodyTransformer = { response -> String(requireNotNull(response.bodyBytes)) },
                )
            }),
        )
        val executor = gateway.authenticatedExecutor(
            AccountCredentialEnvelope(AccountIdentity(AccountProvider.KUGOU, "42"), "synthetic-token", credentialVersion = 1),
            device,
        ) as DispatchAwareAuthenticatedExecutor
        val authority = SessionGenerationAuthority()
        val lock = Any()
        val coordinator = AuthenticatedDispatchCoordinator(lock, authority)
        val generation = authority.advance()
        val logical = AuthenticatedRequest(backend = com.wenking.samoyedmusic.core.remote.KugouBackend.STANDARD, purpose = purpose, endpoint = "https://example.invalid/offline")

        val current = executor.executeBound(logical, coordinator.binding(generation, com.wenking.samoyedmusic.core.remote.KugouBackend.STANDARD))
        assertEquals(200, current.statusCode)
        assertEquals("AB", current.body)
        assertEquals(1, networkStarts)

        synchronized(lock) {
            authority.advance()
            coordinator.detachSupersededLocked()
        }
        coordinator.cancelDetached()
        val stale = executor.executeBound(logical, coordinator.binding(generation, com.wenking.samoyedmusic.core.remote.KugouBackend.STANDARD))
        assertEquals(AUTHENTICATED_RESPONSE_STALE_SESSION_STATUS, stale.statusCode)
        assertEquals(1, networkStarts)
    }

    @Test
    fun unresolvedV7ProviderWire_failsClosedBeforeTransport() = runTest {
        val transport = RecordingTransport(KugouAuthHttpResponse(200, "must-not-be-used"))
        val unresolvedFactory = KugouAuthRequestFactory(
            crypto = crypto,
            profile = AuthPlatformProfile.repositoryStandardUnaccepted(),
        )
        val gateway = KugouAuthProviderGateway(unresolvedFactory, crypto, transport)

        val result = gateway.loginBySms(MainlandChinaPhone.parse("13800138000")!!, "123456", device)

        val failure = (result as AuthGatewayResult.Failure).error as AuthFailure.ProviderFailure
        assertTrue(failure.message!!.contains("requires provider request-key"))
        assertTrue(transport.requests.isEmpty())
    }

    private fun gatewayWith(body: String): KugouAuthProviderGateway = KugouAuthProviderGateway(
        requestFactory = requests,
        crypto = crypto,
        transport = QueueTransport(
            ArrayDeque(listOf(KugouAuthHttpResponse(200, body, body.toByteArray()))),
        ),
    )

    private fun qrPoll(status: Int): String =
        """{"status":1,"error_code":0,"data":{"status":$status}}"""

    @Suppress("UNCHECKED_CAST")
    private fun <T> successValue(result: AuthGatewayResult<T>): T =
        (result as AuthGatewayResult.Success<T>).value
}

private class QueueTransport(
    private val responses: ArrayDeque<KugouAuthHttpResponse>,
) : KugouAuthTransport {
    override suspend fun execute(request: Request): AuthGatewayResult<KugouAuthHttpResponse> =
        AuthGatewayResult.Success(responses.removeFirst())
}

private class RecordingTransport(
    private val response: KugouAuthHttpResponse,
) : KugouAuthTransport {
    val requests = mutableListOf<Request>()

    override suspend fun execute(request: Request): AuthGatewayResult<KugouAuthHttpResponse> {
        requests += request
        return AuthGatewayResult.Success(response)
    }
}

private class GatewayCrypto : KugouAuthCrypto {
    override val wireAcceptance = AuthCryptoWireAcceptance.EvidenceBacked
    var decryptedResponse: String? = null
    var decryptedDeviceResponse: String? = null
    var lastDecryptToken: String? = null
    var lastDeviceDecryptToken: String? = null

    override fun encryptLoginPayload(
        plaintextJson: String,
        clientTimeMillis: Long,
    ): KugouEncryptedLoginPayload =
        KugouEncryptedLoginPayload("encrypted-login", "ENCRYPTEDPK", "response-secret")

    override fun encryptSmsSendPayload(plaintextJson: String, clientTimeSeconds: Long): KugouEncryptedLoginPayload =
        encryptLoginPayload(plaintextJson, clientTimeSeconds)

    override fun encryptDeviceRegistration(
        plaintextJson: String,
        accountIdentity: String?,
        token: String?,
    ): KugouEncryptedDeviceRegistration =
        KugouEncryptedDeviceRegistration("device-body", "device-p", "device-response-key")

    override fun decryptResponse(ciphertext: String, responseDecryptToken: String): String? {
        lastDecryptToken = responseDecryptToken
        return decryptedResponse
    }

    override fun decryptDeviceRegistrationResponse(ciphertext: ByteArray, responseDecryptToken: String): String? {
        lastDeviceDecryptToken = responseDecryptToken
        return decryptedDeviceResponse
    }
}
