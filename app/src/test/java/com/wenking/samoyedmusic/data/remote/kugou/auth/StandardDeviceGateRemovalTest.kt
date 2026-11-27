package com.wenking.samoyedmusic.data.remote.kugou.auth

import com.google.gson.JsonParser
import com.wenking.samoyedmusic.core.model.*
import com.wenking.samoyedmusic.core.remote.*
import com.wenking.samoyedmusic.data.remote.kugou.*
import com.wenking.samoyedmusic.data.remote.kugou.download.KugouStandardDownloadPrivilegeAuthority
import com.wenking.samoyedmusic.feature.account.auth.*
import com.wenking.samoyedmusic.feature.account.write.remote.ACCOUNT_WRITE_DELETE_LIST_PURPOSE
import com.wenking.samoyedmusic.feature.cloud.provider.CloudMembershipId
import com.wenking.samoyedmusic.feature.download.DownloadCapabilityQuery
import com.wenking.samoyedmusic.playback.*
import kotlinx.coroutines.runBlocking
import okhttp3.Request
import okio.Buffer
import org.junit.Assert.*
import org.junit.Test

class StandardDeviceGateRemovalTest {
    private val credential = AccountCredentialEnvelope(
        AccountIdentity(AccountProvider.KUGOU, "42"), "synthetic-token", credentialVersion = 1,
    )
    private val device = InstallDeviceIdentity("install", "seed", "mid", "uuid", "device")
    private val download = standardDownloadPrivilegeRequest("ab".repeat(16), "444", "222", 6)
    private val cloudRef = CloudPlaybackSourceRef("ab".repeat(16), "501", "601", "cloud.mp3")
    private val cloud = cloudPlaybackRequest(cloudRef)

    @Test fun downloadWithoutRegisteredDfidReachesTransportWithSignedPlaceholder() = runBlocking {
        for (dfid in listOf(null, "-")) assertDownloadWire(dfid, "-")
    }

    @Test fun downloadRetainsAvailableDfidAndExactAccountQualityAndResource() = runBlocking {
        assertDownloadWire("synthetic-issued-dfid", "synthetic-issued-dfid")
    }

    @Test fun downloadAuthorityWithoutDfidPassesHydrationAndProfileToReachExactPrivilege() = runBlocking {
        for (dfid in listOf(null, "-")) {
            val requests = mutableListOf<Request>()
            val transport = object : KugouAuthTransport {
                override suspend fun execute(request: Request): AuthGatewayResult<KugouAuthHttpResponse> {
                    requests += request
                    return AuthGatewayResult.Success(when (request.url.encodedPath) {
                        "/kmr/v2/audio" -> KugouAuthHttpResponse(200,
                            """{"status":1,"data":[{"base":{"album_audio_id":222,"album_id":444},"audio_info":{"hash":"${"ab".repeat(16)}"}}]}""")
                        "/v3/get_my_info" -> KugouAuthHttpResponse(200,
                            """{"status":1,"error_code":0,"data":{"userid":42,"vip_type":6}}""")
                        "/v1/get_res_privilege/lite" -> KugouAuthHttpResponse(403, "provider-denied")
                        else -> error("Unexpected Standard download endpoint")
                    })
                }
            }
            val install = device.copy(dfid = dfid)
            val executor = gateway(transport, productionAuthenticatedRequestPolicies()).authenticatedExecutor(credential, install)
            val context = AuthenticatedRequestContext(credential.accountIdentity, SessionGeneration(1),
                AccountProvider.KUGOU, install.authenticatedDeviceContext(), executor)
            val authority = KugouStandardDownloadPrivilegeAuthority(
                { context }, { it == context },
            )
            val query = DownloadCapabilityQuery(
                RemoteCatalogRef(
                    RemoteCatalogProvider.Kugou,
                    RemoteCatalogEntityKind.Song, "111",
                ), "ab".repeat(16),
            )
            val result = authority.fetch(query) as RemoteDataResult.Failure
            assertEquals(listOf("/kmr/v2/audio", "/v3/get_my_info", "/v1/get_res_privilege/lite"),
                requests.map { it.url.encodedPath })
            assertEquals(RemoteDataError.AccessDenied, result.error)
            assertTrue(requests.all { it.url.queryParameter("dfid") == "-" })
            assertTrue(requests.filterNot { it.url.encodedPath == "/v3/get_my_info" }
                .all { it.url.queryParameter("userid") == "42" })
            val profileBody = Buffer().also { requests[1].body!!.writeTo(it) }.readUtf8()
            assertEquals(42L, JsonParser.parseString(profileBody).asJsonObject.get("userid").asLong)
        }
    }

    private suspend fun assertDownloadWire(dfid: String?, expected: String) {
        val transport = RecordingTransport()
        val response = gateway(transport).authenticatedExecutor(credential, device.copy(dfid = dfid)).execute(download)
        assertEquals(200, response.statusCode)
        val wire = transport.requests.single()
        assertEquals("POST", wire.method)
        assertEquals("/v1/get_res_privilege/lite", wire.url.encodedPath)
        assertEquals("goodsmstore.kugou.com", wire.header("x-router"))
        assertEquals("20829", wire.url.queryParameter("clientver"))
        assertIdentity(wire, expected)
        val body = Buffer().also { wire.body!!.writeTo(it) }.readUtf8()
        val json = JsonParser.parseString(body).asJsonObject
        assertEquals("download", json.get("behavior").asString)
        assertEquals(6, json.get("vip").asInt)
        assertEquals(42L, json.get("userid").asLong)
        assertEquals(credential.token, json.get("token").asString)
        assertEquals("128", json.get("quality").asString)
        assertEquals(listOf("128", "320", "flac", "high"), json.getAsJsonArray("qualities").map { it.asString })
        val resource = json.getAsJsonArray("resource").single().asJsonObject
        assertEquals("ab".repeat(16), resource.get("hash").asString)
        assertEquals("444", resource.get("album_id").asString)
        assertEquals(222L, resource.get("album_audio_id").asLong)
        assertEquals(KugouRequestSigner.sign(unsigned(wire), body), wire.url.queryParameter("signature"))
        assertNotNull(wire.tag(KugouNoAutomaticReplay::class.java))
    }

    @Test fun cloudWithoutRegisteredDfidReachesTransportWithSignedPlaceholder() = runBlocking {
        for (dfid in listOf(null, "-")) assertCloudWire(dfid, "-")
    }

    @Test fun cloudRetainsAvailableDfidAccountAndExactResource() = runBlocking {
        assertCloudWire("synthetic-issued-dfid", "synthetic-issued-dfid")
    }

    private suspend fun assertCloudWire(dfid: String?, expected: String) {
        val transport = RecordingTransport()
        val response = gateway(transport).authenticatedExecutor(credential, device.copy(dfid = dfid)).execute(cloud)
        assertEquals(200, response.statusCode)
        val wire = transport.requests.single()
        assertEquals("GET", wire.method)
        assertEquals("/bsstrackercdngz/v2/query_musicclound_url", wire.url.encodedPath)
        assertIdentity(wire, expected)
        assertEquals("501", wire.url.queryParameter("audio_id"))
        assertEquals("601", wire.url.queryParameter("album_audio_id"))
        assertEquals("ab".repeat(16), wire.url.queryParameter("hash"))
        assertEquals("musicclound", wire.url.queryParameter("bucket"))
        assertEquals(cloud.query, unsigned(wire).filterKeys { it in cloud.query })
        assertEquals(standardAndroidSignature(unsigned(wire)), wire.url.queryParameter("signature"))
    }

    @Test fun cloudRepositoryWithoutDfidReachesGatewayAndRetainsProviderDenial() = runBlocking {
        val transport = RecordingTransport(AuthGatewayResult.Success(KugouAuthHttpResponse(403, "provider-denied")))
        val context = AuthenticatedRequestContext(
            credential.accountIdentity, SessionGeneration(1), AccountProvider.KUGOU,
            device.authenticatedDeviceContext(), gateway(transport).authenticatedExecutor(credential, device),
        )
        val source = PlaybackSourceContext.PrivateMusicCloudResolution(
            CloudMembershipId(credential.accountIdentity, "membership"), cloudRef,
        )
        val repository = KugouCloudPlaybackSourceRepository(isCurrent = { it == context })
        val result = repository.resolve(context, source) as CloudPlaybackSourceResult.Failure
        assertEquals(CloudPlaybackSourceFailure.ProviderFailure(403), result.failure)
        assertEquals(1, transport.requests.size)
        assertEquals("-", transport.requests.single().url.queryParameter("dfid"))
        val otherAccount = source.copy(membershipId = source.membershipId.copy(
            accountIdentity = AccountIdentity(AccountProvider.KUGOU, "99"),
        ))
        assertEquals(CloudPlaybackSourceFailure.AuthRequired,
            (repository.resolve(context, otherAccount) as CloudPlaybackSourceResult.Failure).failure)
        assertEquals(1, transport.requests.size)
    }

    @Test fun invalidTargetOrBackendStillRejectsBeforeTransport() = runBlocking {
        val transport = RecordingTransport()
        val executor = gateway(transport).authenticatedExecutor(credential, device)
        for (bad in listOf(
            download.copy(query = download.query + ("album_audio_id" to "0")),
            download.copy(endpoint = "/v2/get_res_privilege/lite"),
            cloud.copy(query = cloud.query + ("audio_id" to "invalid")),
            cloud.copy(query = cloud.query + ("token" to "injected")),
        )) {
            val response = executor.execute(bad)
            assertEquals(400, response.statusCode)
            assertEquals(AuthFailureDiagnosticCategory.LOCAL_POLICY_REJECT, response.failureCategory)
        }
        assertEquals(AUTHENTICATED_RESPONSE_AUTHORITY_MISMATCH_STATUS,
            executor.execute(cloud.copy(backend = KugouBackend.LITE)).statusCode)
        assertTrue(transport.requests.isEmpty())
    }

    @Test fun localPolicyRejectIsClassifiedWithoutExposingExceptionCredentials() = runBlocking {
        val transport = RecordingTransport()
        val unsafe = "${credential.token} cookie-secret synthetic-issued-dfid signature-secret https://auth.test/?token=secret"
        val policy = KugouAuthenticatedRequestPolicy { _, _, _ -> throw UnacceptedAuthProviderWireException(unsafe) }
        val response = gateway(transport, mapOf(cloud.purpose to policy))
            .authenticatedExecutor(credential, device).execute(cloud)
        assertEquals(400, response.statusCode)
        assertEquals(AuthFailureDiagnosticCategory.LOCAL_POLICY_REJECT, response.failureCategory)
        for (secret in unsafe.split(' ')) assertFalse(response.body.contains(secret))
        assertTrue(transport.requests.isEmpty())
        assertNull(response.transportFailure)
    }

    @Test fun insecurePolicyOutputIsLocalRejectionAndNeverTransports() = runBlocking {
        val transport = RecordingTransport()
        val policy = KugouAuthenticatedRequestPolicy { _, _, _ ->
            KugouPreparedAuthenticatedRequest(Request.Builder().url("http://insecure.test/").build())
        }
        val response = gateway(transport, mapOf(cloud.purpose to policy))
            .authenticatedExecutor(credential, device).execute(cloud)
        assertEquals(400, response.statusCode)
        assertEquals(AuthFailureDiagnosticCategory.LOCAL_POLICY_REJECT, response.failureCategory)
        assertTrue(transport.requests.isEmpty())
    }

    @Test fun providerHttpErrorRetainsActualStatusAndBodyWithoutRetry() = runBlocking {
        for (status in listOf(400, 403, 529)) {
            val body = """{"status":0,"error_code":$status,"message":"provider-challenge"}"""
            val transport = RecordingTransport(AuthGatewayResult.Success(KugouAuthHttpResponse(status, body)))
            val response = gateway(transport).authenticatedExecutor(credential, device.copy(dfid = "synthetic-issued-dfid")).execute(cloud)
            assertEquals(status, response.statusCode)
            assertEquals(body, response.body)
            assertEquals(AuthFailureDiagnosticCategory.PROVIDER_HTTP_ERROR, response.failureCategory)
            assertNull(response.transportFailure)
            assertEquals(1, transport.requests.size)
        }
    }

    @Test fun networkFailureKeepsSynthetic599AndExistingTransportCategory() = runBlocking {
        for ((error, category) in listOf(
            AuthFailure.Network to AuthFailureDiagnosticCategory.CONNECTION,
            AuthFailure.Network to AuthFailureDiagnosticCategory.TLS,
            AuthFailure.Timeout to AuthFailureDiagnosticCategory.TIMEOUT,
        )) {
            val transport = RecordingTransport(AuthGatewayResult.Failure(error, category))
            val response = gateway(transport).authenticatedExecutor(credential, device.copy(dfid = "synthetic-issued-dfid")).execute(cloud)
            assertEquals(599, response.statusCode)
            assertEquals(category, response.failureCategory)
            assertEquals(error, response.transportFailure)
            assertEquals(1, transport.requests.size)
        }
    }

    @Test fun successfulProviderResponseHasNoFailureCategory() = runBlocking {
        val transport = RecordingTransport()
        val response = gateway(transport).authenticatedExecutor(credential, device.copy(dfid = "synthetic-issued-dfid"))
            .execute(cloud)
        assertEquals(200, response.statusCode)
        assertNull(response.failureCategory)
        assertEquals(1, transport.requests.size)
    }

    @Test fun trackerNormalizesMissingDfidToPlaceholderAcrossAllThreeStagesWhileRejectingBlankIdentity() {
        val policy = KugouTrackerAuthenticatedPolicy { 123L }
        val requests = listOf(
            kugouTrackerUserVerifyRequest(),
            kugouTrackerAuthorizationRequest("222", "ab".repeat(16), "synthetic-user-grant"),
            kugouAuthenticatedTrackerRequest("222", "444", "ab".repeat(16),
                AudioQuality.Standard,
                KugouTrackerBehavior.Play, "synthetic-track-grant", "123"),
        )
        for ((logical, path) in requests.zip(listOf("/v1/user_verify", "/v1/authorization", "/v5/url"))) {
            for (candidateDevice in listOf(device, device.copy(dfid = "-"))) {
                val wire = policy.prepare(logical, credential, candidateDevice).request
                assertEquals("GET", wire.method)
                assertEquals(if (path == "/v5/url") "gateway.kugou.com" else "trackercdngz.kugou.com", wire.url.host)
                assertEquals(path, wire.url.encodedPath)
                assertEquals("-", wire.url.queryParameter("dfid"))
                assertEquals("42", wire.url.queryParameter("userid"))
                assertEquals(credential.token, wire.url.queryParameter("token"))
                assertEquals(KugouRequestSigner.sign(unsigned(wire)), wire.url.queryParameter("signature"))
            }
            assertThrows(UnacceptedAuthProviderWireException::class.java) {
                policy.prepare(logical.copy(query = mapOf("token" to "bad")), credential, device)
            }
        }
        assertThrows(IllegalArgumentException::class.java) { device.copy(mid = "") }
    }

    @Test fun deleteListAlreadyAcceptsPlaceholderAndNormalizesNullDfidWhileKeepingEncryptedTarget() {
        val policy = KugouAccountDeleteListAuthenticatedPolicy({ 123L }, { "aB3dE9" })
        val logical = AuthenticatedRequest(
            KugouBackend.STANDARD,
            ACCOUNT_WRITE_DELETE_LIST_PURPOSE,
            "https://gateway.kugou.com/v2/delete_list", "POST",
            body = """{"listid":3003,"total_ver":43,"type":0}""",
        )
        for (candidateDevice in listOf(device, device.copy(dfid = "-"))) {
            val wire = policy.prepare(logical, credential, candidateDevice).request
            assertEquals("POST", wire.method)
            assertEquals("/v2/delete_list", wire.url.encodedPath)
            assertEquals("-", wire.url.queryParameter("dfid"))
            assertTrue(wire.body!!.isOneShot())
            assertNotNull(wire.tag(KugouNoAutomaticReplay::class.java))
            val body = Buffer().also { wire.body!!.writeTo(it) }.readUtf8()
            val encrypted = java.util.Base64.getDecoder().decode(body)
            assertEquals(logical.body, String(standardAccountDeleteAesDecrypt(encrypted, "aB3dE9")!!, Charsets.UTF_8))
            assertEquals(standardAndroidSignature(unsigned(wire), body), wire.url.queryParameter("signature"))
        }
        assertThrows(UnacceptedAuthProviderWireException::class.java) {
            policy.prepare(logical.copy(query = mapOf("token" to "bad")), credential, device)
        }
    }

    private fun assertIdentity(wire: Request, dfid: String) {
        assertTrue(wire.url.isHttps)
        assertEquals("gateway.kugou.com", wire.url.host)
        assertEquals(dfid, wire.url.queryParameter("dfid"))
        assertEquals("mid", wire.url.queryParameter("mid"))
        assertEquals("uuid", wire.url.queryParameter("uuid"))
        assertEquals("42", wire.url.queryParameter("userid"))
        assertEquals(credential.token, wire.url.queryParameter("token"))
        assertEquals("1005", wire.url.queryParameter("appid"))
    }

    private fun unsigned(wire: Request) = wire.url.queryParameterNames.filterNot { it == "signature" }
        .associateWith { wire.url.queryParameter(it)!! }

    private fun gateway(
        transport: KugouAuthTransport,
        policies: Map<AuthenticatedRequestPurpose, KugouAuthenticatedRequestPolicy> = mapOf(
            download.purpose to KugouDownloadPrivilegeAuthenticatedPolicy { 123L },
            cloud.purpose to KugouCloudPlaybackAuthenticatedPolicy { 123L },
        ),
    ): KugouAuthProviderGateway {
        val crypto = JcaKugouAuthCrypto()
        return KugouAuthProviderGateway(KugouAuthRequestFactory(crypto), crypto,
            transport = transport, authenticatedRequestPolicies = policies)
    }

    private class RecordingTransport(
        private val result: AuthGatewayResult<KugouAuthHttpResponse> = AuthGatewayResult.Success(KugouAuthHttpResponse(200, "{}")),
    ) : KugouAuthTransport {
        val requests = mutableListOf<Request>()
        override suspend fun execute(request: Request): AuthGatewayResult<KugouAuthHttpResponse> {
            requests += request
            return result
        }
    }
}
