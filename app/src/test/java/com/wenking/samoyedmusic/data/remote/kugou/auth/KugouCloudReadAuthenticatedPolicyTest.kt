package com.wenking.samoyedmusic.data.remote.kugou.auth

import com.google.gson.JsonParser
import com.wenking.samoyedmusic.feature.account.auth.AccountCredentialEnvelope
import com.wenking.samoyedmusic.feature.account.auth.AccountIdentity
import com.wenking.samoyedmusic.feature.account.auth.AccountProvider
import com.wenking.samoyedmusic.feature.account.auth.AuthGatewayResult
import com.wenking.samoyedmusic.feature.account.auth.AuthenticatedDeviceContext
import com.wenking.samoyedmusic.feature.account.auth.AuthenticatedRequest
import com.wenking.samoyedmusic.feature.account.auth.AuthenticatedRequestContext
import com.wenking.samoyedmusic.feature.account.auth.AuthenticatedRequestPurpose
import com.wenking.samoyedmusic.feature.account.auth.InstallDeviceIdentity
import com.wenking.samoyedmusic.feature.account.auth.SessionGeneration
import com.wenking.samoyedmusic.feature.cloud.provider.CloudReadFailure
import com.wenking.samoyedmusic.feature.cloud.provider.CloudReadResult
import com.wenking.samoyedmusic.feature.cloud.provider.remote.KugouCloudReadRepository
import java.nio.charset.StandardCharsets
import kotlinx.coroutines.test.runTest
import okio.Buffer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class KugouCloudReadAuthenticatedPolicyTest {
    private val credential = AccountCredentialEnvelope(
        accountIdentity = AccountIdentity(AccountProvider.KUGOU, "42"),
        token = "credential-token",
        credentialVersion = 7,
    )
    private val device = InstallDeviceIdentity(
        installationId = "install-1",
        providerSeed = "seed-1",
        mid = "authority-mid",
        uuid = "authority-uuid",
        deviceCode = "android-test",
        dfid = "authority-dfid",
    )

    @Test
    fun cloudPolicy_buildsExactStandardProviderWire_andEncryptsExactLogicalBody() {
        val policy = deterministicPolicy()
        val logical = logicalRequest()

        val prepared = policy.prepare(logical, credential, device)
        val provider = prepared.request

        assertEquals("POST", provider.method)
        assertEquals("https", provider.url.scheme)
        assertEquals("mcloudservice.kugou.com", provider.url.host)
        assertEquals("/v1/get_list", provider.url.encodedPath)
        assertEquals(
            setOf("clienttime", "mid", "key", "clientver", "appid", "p"),
            provider.url.queryParameterNames,
        )
        assertEquals("1700000000", provider.url.queryParameter("clienttime"))
        assertEquals("authority-mid", provider.url.queryParameter("mid"))
        assertEquals("a1f65b6a8fe7e191521406ce8661ae02", provider.url.queryParameter("key"))
        assertEquals("20489", provider.url.queryParameter("clientver"))
        assertEquals("1005", provider.url.queryParameter("appid"))
        assertEquals(
            1_048_576L,
            provider.tag(KugouAuthResponseLimit::class.java)?.maximumBytes,
        )
        assertNull(provider.url.queryParameter("signature"))
        assertNull(provider.url.queryParameter("token"))
        assertNull(provider.url.queryParameter("userid"))
        assertNull(provider.url.queryParameter("uuid"))
        assertNull(provider.url.queryParameter("dfid"))

        val p = requireNotNull(provider.url.queryParameter("p"))
        assertEquals(256, p.length)
        assertTrue(p.all { it in '0'..'9' || it in 'A'..'F' })

        val encryptedBody = provider.bodyBytes()
        assertEquals(
            "c5df70a233a3a2508ce6ab51bdbbd47e89daebbc97ca808b52385490b78862a421c5b2919bf377f5b64f2233a21a0acb",
            encryptedBody.hexLower(),
        )
        assertFalse(encryptedBody.contentEquals(requireNotNull(logical.body).toByteArray(StandardCharsets.UTF_8)))
    }

    @Test
    fun cloudPolicy_constructorDoesNotExposeArbitraryRsaTransform() {
        val parameterTypeNames = KugouCloudReadAuthenticatedPolicy::class.java.declaredConstructors
            .flatMap { constructor -> constructor.parameterTypes.map(Class<*>::getName) }

        assertFalse(parameterTypeNames.contains("kotlin.jvm.functions.Function1"))
    }

    @Test
    fun cloudReadResponseBoundDoesNotLeakIntoCloudWrites() {
        val factory = KugouCloudEncryptedWireFactory(
            clockSeconds = { 1_700_000_000L },
            seedProvider = { "abcdef" },
        )

        listOf(
            KugouCloudEncryptedOperation.AddFiles,
            KugouCloudEncryptedOperation.Delete,
        ).forEach { operation ->
            val prepared = factory.prepare(operation, "{}", credential, device)
            assertNull(prepared.request.tag(KugouAuthResponseLimit::class.java))
        }
    }

    @Test
    fun cloudPolicy_acceptsStrictJsonWhitespaceAndKeyReordering_withoutNormalizingEncryptedBody() {
        val acceptedBodies = listOf(
            " { \n" +
                "  \"page\" : 2, \"pagesize\" : 30, \"getkmr\" : 1 \n" +
                "} ",
            """{"getkmr":1,"page":2,"pagesize":30}""",
        )

        acceptedBodies.forEach { originalBody ->
            val prepared = deterministicPolicy().prepare(logicalRequest(body = originalBody), credential, device)
            assertTrue(
                standardCloudAesEncrypt(originalBody.toByteArray(StandardCharsets.UTF_8), "abcdef")
                    .contentEquals(prepared.request.bodyBytes()),
            )
        }
    }

    @Test
    fun cloudPolicy_rejectsNonStandardOrTrailingJsonBeforeTransport() = runTest {
        listOf(
            "{'page':1,'pagesize':30,'getkmr':1}",
            "{page:1,\"pagesize\":30,\"getkmr\":1}",
            "{\"page\":1,/*comment*/\"pagesize\":30,\"getkmr\":1}",
            "{\"page\":1,\"pagesize\":30,\"getkmr\":1} {}",
            "{\"page\":1,\"pagesize\":30,\"getkmr\":1} trailing",
            "{\"page\":1,\"pagesize\":30,\"getkmr\":\"\\x\"}",
            "{\"page\":NaN,\"pagesize\":30,\"getkmr\":1}",
            "{\"page\":Infinity,\"pagesize\":30,\"getkmr\":1}",
            "[1,30,1]",
            "{\"page\":1,\"pagesize\":30,\"getkmr\":1,\"extra\":true}",
        ).forEach { body ->
            val transport = CloudRecordingTransport(KugouAuthHttpResponse(200, "must-not-be-used"))
            val gateway = KugouAuthProviderGateway(
                requestFactory = KugouAuthRequestFactory(GatewayPolicyCrypto()),
                crypto = GatewayPolicyCrypto(),
                transport = transport,
                authenticatedRequestPolicies = mapOf(CLOUD_READ_AUTHENTICATED_PURPOSE to deterministicPolicy()),
            )

            val response = gateway.authenticatedExecutor(credential, device).execute(logicalRequest(body = body))

            assertEquals(400, response.statusCode)
            assertTrue(transport.requests.isEmpty())
        }
    }

    @Test
    fun cloudPolicy_ownsCredentialUidTokenAndMid_andLogicalRequestCannotOverrideThem() {
        val proofPlaintext = buildCloudProofPlaintext("abcdef", 42L, "credential-token")
        assertEquals("""{"aes":"abcdef","uid":42,"token":"credential-token"}""", proofPlaintext)
        val proof = JsonParser.parseString(proofPlaintext).asJsonObject
        assertEquals(setOf("aes", "uid", "token"), proof.keySet())
        assertEquals("abcdef", proof["aes"].asString)
        assertEquals(42L, proof["uid"].asLong)
        assertTrue(proof["uid"].asJsonPrimitive.isNumber)
        assertEquals("credential-token", proof["token"].asString)

        val prepared = deterministicPolicy().prepare(logicalRequest(), credential, device)
        assertEquals("authority-mid", prepared.request.url.queryParameter("mid"))

        assertRejected(logicalRequest(body = """{"page":2,"pagesize":30,"getkmr":1,"uid":999}"""))
        assertRejected(logicalRequest(body = """{"page":2,"pagesize":30,"getkmr":1,"token":"feature-token"}"""))
        assertRejected(logicalRequest(body = """{"page":2,"pagesize":30,"getkmr":1,"mid":"feature-mid"}"""))
    }

    @Test
    fun cloudPolicy_rejectsEverythingOutsideClosedLogicalOperation() {
        assertRejected(logicalRequest(endpoint = "http://mcloudservice.kugou.com/v1/get_list"))
        assertRejected(logicalRequest(endpoint = "https://example.invalid/v1/get_list"))
        assertRejected(logicalRequest(endpoint = "https://mcloudservice.kugou.com/v1/other"))
        assertRejected(logicalRequest(method = "GET"))
        assertRejected(logicalRequest(query = mapOf("mid" to "feature-mid")))
        assertRejected(logicalRequest(body = """{"page":2,"pagesize":30,"getkmr":1,"extra":1}"""))
        assertRejected(logicalRequest(body = """{"page":0,"pagesize":30,"getkmr":1}"""))
        assertRejected(logicalRequest(body = """{"page":2,"pagesize":0,"getkmr":1}"""))
        assertRejected(logicalRequest(body = """{"page":2,"pagesize":101,"getkmr":1}"""))
        assertRejected(logicalRequest(body = """{"page":2,"pagesize":30,"getkmr":0}"""))
        assertRejected(logicalRequest(body = """{"page":"2","pagesize":30,"getkmr":1}"""))
    }

    @Test
    fun cloudCrypto_matchesDeterministicAesVector_andEncryptedResponseDecryptsFailClosed() {
        val logicalBody = """{"page":2,"pagesize":30,"getkmr":1}""".toByteArray(StandardCharsets.UTF_8)
        val encrypted = standardCloudAesEncrypt(logicalBody, "abcdef")
        assertEquals(
            "c5df70a233a3a2508ce6ab51bdbbd47e89daebbc97ca808b52385490b78862a421c5b2919bf377f5b64f2233a21a0acb",
            encrypted.hexLower(),
        )
        assertTrue(logicalBody.contentEquals(requireNotNull(standardCloudAesDecrypt(encrypted, "abcdef"))))

        val expectedJson = """{"status":1,"error_code":0,"data":{"total":0,"list":[]}}"""
        val responseCiphertext = standardCloudAesEncrypt(expectedJson.toByteArray(StandardCharsets.UTF_8), "abcdef")
        val prepared = deterministicPolicy().prepare(logicalRequest(), credential, device)
        assertEquals(
            expectedJson,
            prepared.responseBodyTransformer(
                KugouAuthHttpResponse(200, "not-json-ciphertext", responseCiphertext),
            ),
        )
        assertNull(
            prepared.responseBodyTransformer(
                KugouAuthHttpResponse(200, "not-json-ciphertext", ByteArray(17) { 7 }),
            ),
        )
    }

    @Test
    fun gateway_appliesCloudResponseTransform_preservesOnlySafeHeaders_andKeepsUnregistered501() = runTest {
        val expectedJson = """{"status":1,"error_code":0,"data":{"total":0,"list":[]}}"""
        val encrypted = standardCloudAesEncrypt(expectedJson.toByteArray(StandardCharsets.UTF_8), "abcdef")
        val transport = CloudRecordingTransport(
            KugouAuthHttpResponse(
                statusCode = 200,
                body = "ciphertext-must-not-escape",
                bodyBytes = encrypted,
                headers = mapOf(
                    "ssa-code" to "ssa-1",
                    "event-id" to "event-1",
                    "x-debug" to "must-not-escape",
                    "Set-Cookie" to "must-not-escape",
                ),
            ),
        )
        val gateway = KugouAuthProviderGateway(
            requestFactory = KugouAuthRequestFactory(GatewayPolicyCrypto()),
            crypto = GatewayPolicyCrypto(),
            transport = transport,
            authenticatedRequestPolicies = mapOf(
                AuthenticatedRequestPurpose("cloud-read") to deterministicPolicy(),
            ),
        )
        val executor = gateway.authenticatedExecutor(credential, device)

        val accepted = executor.execute(logicalRequest())
        assertEquals(200, accepted.statusCode)
        assertEquals(expectedJson, accepted.body)
        assertEquals(mapOf("ssa-code" to "ssa-1", "event-id" to "event-1"), accepted.safeProviderHeaders)
        assertEquals(1, transport.requests.size)

        val rejected = executor.execute(
            AuthenticatedRequest(
                backend = com.wenking.samoyedmusic.core.remote.KugouBackend.STANDARD,
                purpose = AuthenticatedRequestPurpose("account-read"),
                endpoint = "https://mcloudservice.kugou.com/v1/get_list",
                method = "POST",
                body = "{}",
            ),
        )
        assertEquals(501, rejected.statusCode)
        assertTrue(rejected.safeProviderHeaders.isEmpty())
        assertEquals(1, transport.requests.size)
    }

    @Test
    fun gateway_corruptCloudResponse_preservesHttpStatus_butNeverReturnsCiphertextAsJson() = runTest {
        val transport = CloudRecordingTransport(
            KugouAuthHttpResponse(
                statusCode = 200,
                body = "ciphertext-must-not-escape",
                bodyBytes = ByteArray(17) { 3 },
                headers = mapOf("eventid" to "event-2", "Authorization" to "must-not-escape"),
            ),
        )
        val gateway = KugouAuthProviderGateway(
            requestFactory = KugouAuthRequestFactory(GatewayPolicyCrypto()),
            crypto = GatewayPolicyCrypto(),
            transport = transport,
            authenticatedRequestPolicies = mapOf(
                AuthenticatedRequestPurpose("cloud-read") to deterministicPolicy(),
            ),
        )

        val response = gateway.authenticatedExecutor(credential, device).execute(logicalRequest())

        assertEquals(200, response.statusCode)
        assertEquals("", response.body)
        assertEquals(mapOf("eventid" to "event-2"), response.safeProviderHeaders)
        assertFalse(response.body.contains("ciphertext"))
    }

    @Test
    fun gateway_rejectedCloudLogicalRequest_neverReachesTransport() = runTest {
        val transport = CloudRecordingTransport(KugouAuthHttpResponse(200, "must-not-be-used"))
        val gateway = KugouAuthProviderGateway(
            requestFactory = KugouAuthRequestFactory(GatewayPolicyCrypto()),
            crypto = GatewayPolicyCrypto(),
            transport = transport,
            authenticatedRequestPolicies = mapOf(
                AuthenticatedRequestPurpose("cloud-read") to deterministicPolicy(),
            ),
        )

        val response = gateway.authenticatedExecutor(credential, device).execute(
            logicalRequest(endpoint = "https://example.invalid/v1/get_list"),
        )

        assertEquals(400, response.statusCode)
        assertTrue(transport.requests.isEmpty())
    }

    @Test
    fun corruptEncryptedProviderBody_mapsThroughCloudRepositoryToInvalidResponse() = runTest {
        val transport = CloudRecordingTransport(
            KugouAuthHttpResponse(
                statusCode = 200,
                body = "ciphertext-must-not-escape",
                bodyBytes = ByteArray(17) { 9 },
            ),
        )
        val gateway = KugouAuthProviderGateway(
            requestFactory = KugouAuthRequestFactory(GatewayPolicyCrypto()),
            crypto = GatewayPolicyCrypto(),
            transport = transport,
            authenticatedRequestPolicies = mapOf(
                AuthenticatedRequestPurpose("cloud-read") to deterministicPolicy(),
            ),
        )
        val context = AuthenticatedRequestContext(
            accountIdentity = credential.accountIdentity,
            sessionGeneration = SessionGeneration(7),
            provider = AccountProvider.KUGOU,
            deviceContext = AuthenticatedDeviceContext(
                mid = device.mid,
                uuid = device.uuid,
                dfid = device.dfid,
                deviceCode = device.deviceCode,
            ),
            executor = gateway.authenticatedExecutor(credential, device),
        )

        val result = KugouCloudReadRepository().load(context)

        assertEquals(CloudReadResult.Failure(CloudReadFailure.InvalidResponse), result)
        assertEquals(1, transport.requests.size)
    }

    @Test
    fun productionRegistry_keepsOnlyEvidenceCompleteAuthenticatedPolicies() {
        val policies = productionAuthenticatedRequestPolicies()
        val expected = setOf(
                AuthenticatedRequestPurpose("cloud-read"),
                AuthenticatedRequestPurpose("cloud-capacity"),
                AuthenticatedRequestPurpose("cloud-source-resolve"),
                AuthenticatedRequestPurpose("cloud-write-upload-auth"),
                AuthenticatedRequestPurpose("cloud-write-upload-initiate"),
                AuthenticatedRequestPurpose("cloud-write-upload-part"),
                AuthenticatedRequestPurpose("cloud-write-upload-complete"),
                AuthenticatedRequestPurpose("cloud-write-add-files"),
                AuthenticatedRequestPurpose("cloud-write-delete"),
                AuthenticatedRequestPurpose("profile-read"),
                AuthenticatedRequestPurpose("listening-rank-read"),
                AuthenticatedRequestPurpose("account-read"),
                AuthenticatedRequestPurpose("purchased-read"),
                AuthenticatedRequestPurpose("account-write-cloudlist-add-list"),
                AuthenticatedRequestPurpose("account-write-cloudlist-add-songs"),
                AuthenticatedRequestPurpose("account-write-cloudlist-delete-songs"),
                AuthenticatedRequestPurpose("account-write-cloudlist-delete-list"),
                AuthenticatedRequestPurpose("account-write-cloudlist-modify-list-v4-rename"),
                AuthenticatedRequestPurpose("artist-follow-exact-read"),
                AuthenticatedRequestPurpose("artist-follow-list-read"),
                AuthenticatedRequestPurpose("mv-collect-read"),
                AuthenticatedRequestPurpose("tracker-source"),
                AuthenticatedRequestPurpose("audio-identity"),
                AuthenticatedRequestPurpose("standard-download-privilege"),
                AuthenticatedRequestPurpose("standard-mv-privilege-play"),
                AuthenticatedRequestPurpose("standard-mv-privilege-download"),
            ) + if (com.wenking.samoyedmusic.BuildConfig.DEBUG) {
                setOf(
                    AuthenticatedRequestPurpose("artist-follow-singer"),
                    AuthenticatedRequestPurpose("artist-unfollow-singer"),
                    AuthenticatedRequestPurpose("mv-collect"),
                    AuthenticatedRequestPurpose("mv-cancel-collect"),
                )
            } else {
                emptySet()
            }
        assertEquals(
            expected,
            policies.keys,
        )
        assertTrue(policies.containsKey(AuthenticatedRequestPurpose("account-read")))
        assertTrue(policies.containsKey(AuthenticatedRequestPurpose("account-write-cloudlist-add-list")))
        assertTrue(policies.containsKey(AuthenticatedRequestPurpose("account-write-cloudlist-add-songs")))
        assertTrue(policies.containsKey(AuthenticatedRequestPurpose("account-write-cloudlist-delete-songs")))
        assertTrue(policies.containsKey(AuthenticatedRequestPurpose("account-write-cloudlist-delete-list")))
        assertTrue(policies.containsKey(AuthenticatedRequestPurpose("account-write-cloudlist-modify-list-v4-rename")))
        assertTrue(policies.containsKey(AuthenticatedRequestPurpose("artist-follow-exact-read")))
        assertTrue(policies.containsKey(AuthenticatedRequestPurpose("artist-follow-list-read")))
        assertTrue(policies.containsKey(AuthenticatedRequestPurpose("mv-collect-read")))
        assertFalse(policies.keys.any { it.value.contains("lite", ignoreCase = true) })
        assertTrue(policies.containsKey(AuthenticatedRequestPurpose("tracker-source")))
        assertTrue(policies.containsKey(AuthenticatedRequestPurpose("profile-read")))
        assertTrue(policies.containsKey(AuthenticatedRequestPurpose("listening-rank-read")))
        assertFalse(policies.containsKey(AuthenticatedRequestPurpose("cloud-write")))
    }

    private fun deterministicPolicy(): KugouCloudReadAuthenticatedPolicy =
        KugouCloudReadAuthenticatedPolicy(
            clockSeconds = { 1_700_000_000L },
            seedProvider = { "abcdef" },
        )

    private fun logicalRequest(
        endpoint: String = "https://mcloudservice.kugou.com/v1/get_list",
        method: String = "POST",
        query: Map<String, String> = emptyMap(),
        body: String = """{"page":2,"pagesize":30,"getkmr":1}""",
    ): AuthenticatedRequest = AuthenticatedRequest(
        backend = com.wenking.samoyedmusic.core.remote.KugouBackend.STANDARD,
        purpose = AuthenticatedRequestPurpose("cloud-read"),
        endpoint = endpoint,
        method = method,
        query = query,
        body = body,
    )

    private fun assertRejected(request: AuthenticatedRequest) {
        try {
            deterministicPolicy().prepare(request, credential, device)
            fail("Expected closed Cloud-R policy rejection")
        } catch (_: UnacceptedAuthProviderWireException) {
            // Expected fail-closed boundary.
        }
    }
}

private class CloudRecordingTransport(
    private val response: KugouAuthHttpResponse,
) : KugouAuthTransport {
    val requests = mutableListOf<okhttp3.Request>()

    override suspend fun execute(request: okhttp3.Request): AuthGatewayResult<KugouAuthHttpResponse> {
        requests += request
        return AuthGatewayResult.Success(response)
    }
}

private class GatewayPolicyCrypto : KugouAuthCrypto {
    override val wireAcceptance = AuthCryptoWireAcceptance.EvidenceBacked

    override fun encryptLoginPayload(
        plaintextJson: String,
        clientTimeMillis: Long,
    ): KugouEncryptedLoginPayload = KugouEncryptedLoginPayload("unused", "UNUSED")

    override fun encryptDeviceRegistration(
        plaintextJson: String,
        accountIdentity: String?,
        token: String?,
    ): KugouEncryptedDeviceRegistration = KugouEncryptedDeviceRegistration("unused", "unused", "unused")
}

private fun okhttp3.Request.bodyBytes(): ByteArray {
    val buffer = Buffer()
    requireNotNull(body).writeTo(buffer)
    return buffer.readByteArray()
}

private fun ByteArray.hexLower(): String = joinToString("") { "%02x".format(it.toInt() and 0xff) }
