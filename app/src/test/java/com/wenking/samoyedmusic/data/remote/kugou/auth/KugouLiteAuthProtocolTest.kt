package com.wenking.samoyedmusic.data.remote.kugou.auth

import com.google.gson.JsonParser
import com.wenking.samoyedmusic.feature.account.auth.AccountCredentialEnvelope
import com.wenking.samoyedmusic.feature.account.auth.AccountIdentity
import com.wenking.samoyedmusic.feature.account.auth.AccountProvider
import com.wenking.samoyedmusic.feature.account.auth.AuthFailure
import com.wenking.samoyedmusic.feature.account.auth.AuthGatewayResult
import com.wenking.samoyedmusic.feature.account.auth.InstallDeviceIdentity
import com.wenking.samoyedmusic.feature.account.auth.InstallDeviceIdentityFactory
import com.wenking.samoyedmusic.feature.account.auth.QrLoginChallenge
import com.wenking.samoyedmusic.feature.account.auth.QrPollResult
import com.wenking.samoyedmusic.core.remote.KugouBackend
import com.wenking.samoyedmusic.data.remote.kugou.KugouSigningProfile
import com.wenking.samoyedmusic.feature.account.auth.AuthenticatedRequest
import com.wenking.samoyedmusic.feature.account.library.remote.ACCOUNT_READ_PURPOSE
import com.wenking.samoyedmusic.feature.account.library.remote.KugouAccountReadRequestFactory
import com.wenking.samoyedmusic.data.remote.kugou.profile.KugouProfileProtocol
import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import javax.crypto.Cipher
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.SecretKeySpec
import kotlinx.coroutines.test.runTest
import okhttp3.Request
import okio.ByteString.Companion.toByteString
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class KugouLiteAuthProtocolTest {
    @Test
    fun missingDfidPrivilegeAndShortIdentityReachTransportAndPreserveProvider400() = runTest {
        val recorded = mutableListOf<String>()
        com.wenking.samoyedmusic.diagnostics.PlaybackVipRankDiagnostics.setObserverForTesting { recorded += it.render() }
        try {
            val transport = LiteProtocolQueueTransport(
                AuthGatewayResult.Success(KugouAuthHttpResponse(400, "provider-rejection")),
                AuthGatewayResult.Success(KugouAuthHttpResponse(400, "provider-rejection")),
            )
            val executor = KugouLiteAuthProviderGateway(fixedFactory(), transport)
                .authenticatedExecutor(credential, device.copy(dfid = null))
            kotlinx.coroutines.withContext(com.wenking.samoyedmusic.diagnostics.PlaybackDiagnosticAttempt(501L)) {
                for (logical in listOf(liteVipPrivilegeRequest("aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa", "444", 7), liteVipShortIdentityRequest("9001"))) {
                    val response = executor.execute(logical)
                    assertEquals(400, response.statusCode)
                    assertEquals("provider-rejection", response.body)
                    assertEquals("PROVIDER_HTTP_ERROR", response.failureCategory?.name)
                }
            }
            assertEquals(listOf("/v2/get_res_privilege/lite", "/openapi/kmr/v2/audio"), transport.requests.map { it.url.encodedPath })
            assertEquals(2, recorded.count { it.contains("stage=TRANSPORT_RESPONSE category=PROVIDER_HTTP_ERROR http_status=400") })
            assertFalse(recorded.any { it.contains(credential.token) || it.contains(device.mid) })
        } finally {
            com.wenking.samoyedmusic.diagnostics.PlaybackVipRankDiagnostics.setObserverForTesting(null)
        }
    }

    @Test
    fun malformedVipRequestIsClassifiedLocallyWithoutSendingOrLeakingItsPayload() = runTest {
        val recorded = mutableListOf<String>()
        com.wenking.samoyedmusic.diagnostics.PlaybackVipRankDiagnostics.setObserverForTesting { recorded += it.render() }
        try {
            val transport = LiteProtocolQueueTransport()
            val executor = KugouLiteAuthProviderGateway(fixedFactory(), transport).authenticatedExecutor(credential, device)
            val response = kotlinx.coroutines.withContext(com.wenking.samoyedmusic.diagnostics.PlaybackDiagnosticAttempt(502L)) {
                executor.execute(liteVipShortIdentityRequest("9001").copy(endpoint = "/private-invalid-token"))
            }
            assertEquals(400, response.statusCode)
            assertEquals("LOCAL_POLICY_REJECT", response.failureCategory?.name)
            assertTrue(transport.requests.isEmpty())
            assertTrue(recorded.single().contains("stage=REQUEST_REJECTED category=LOCAL_POLICY_REJECT http_status=NONE"))
            assertFalse(recorded.any { it.contains(credential.token) || it.contains(device.dfid!!) || it.contains("private-invalid-token") })
        } finally {
            com.wenking.samoyedmusic.diagnostics.PlaybackVipRankDiagnostics.setObserverForTesting(null)
        }
    }

    @Test
    fun liteGatewayNeverFabricatesDeviceRegistrationFromPlaceholder() = runTest {
        val gateway = KugouLiteAuthProviderGateway()
        val missing = InstallDeviceIdentity("install", "seed", "mid", "uuid", "lite")
        assertTrue(gateway.registerDevice(missing, null) is AuthGatewayResult.Failure)
        assertTrue(gateway.registerDevice(missing.copy(dfid = "-"), null) is AuthGatewayResult.Failure)
    }

    private val device = InstallDeviceIdentity(
        installationId = "fixture-install",
        providerSeed = "legacy-random-seed-must-not-drive-provider-wire",
        mid = "281949768489412648962353822266799178366",
        uuid = "standard-uuid-must-not-be-used",
        deviceCode = "standard-device-must-not-be-used",
        dfid = "registered-lite-dfid",
    )
    private val credential = AccountCredentialEnvelope(
        accountIdentity = AccountIdentity(AccountProvider.KUGOU, "42"),
        token = "synthetic-not-a-real-token",
        protocolProfile = LITE_CREDENTIAL_PROFILE,
        credentialVersion = 7,
    )

    @Test
    fun tokenRestore_matchesAcceptedRouteEnvelopeAndP3GoldenVector() {
        val clocks = ArrayDeque(listOf(1_000_000_000_000L, 11L, 12L, 13L))
        val factory = KugouLiteAuthRequestFactory(
            clockMillis = { clocks.removeFirst() },
            responseSeed = { "0011223344556677" },
            machineModel = { "sdk_gphone_x86" },
        )

        val prepared = factory.tokenRestore(credential, device)
        val body = JsonParser.parseString(requireNotNull(prepared.request.body).utf8()).asJsonObject

        assertEquals("https", prepared.request.url.scheme)
        assertEquals("gateway.kugou.com", prepared.request.url.host)
        assertEquals("/v5/login_by_token", prepared.request.url.encodedPath)
        assertEquals("login.user.kugou.com", prepared.request.header("X-Router"))
        assertEquals("3116", prepared.request.url.queryParameter("appid"))
        assertEquals("11590", prepared.request.url.queryParameter("clientver"))
        assertEquals(device.mid, prepared.request.url.queryParameter("mid"))
        assertEquals("-", prepared.request.url.queryParameter("uuid"))
        assertEquals(42L, body["userid"].asLong)
        assertEquals(1, body["plat"].asInt)
        assertEquals(device.dfid, body["dfid"].asString)
        assertEquals(
            "|0f607264fc6318a92b9e13c65db7cd3c|02:00:00:00:00:00|sdk_gphone_x86|12",
            decryptLiteT2(body["t2"].asString),
        )
        assertEquals(
            "b855e718d73c900426280def0bb15f845a0d8763d3f3b613dda73bffc1aac6c7" +
                "6a00a0d4cd7ed7c7c9039418c97c1218933b22028dad6b06b2300ff471f179af",
            body["p3"].asString,
        )
        assertFalse(requireNotNull(prepared.request.body).utf8().contains(credential.token))
        assertTrue(body["t1"].asString.matches(Regex("[0-9a-f]+")))
        assertTrue(body["t2"].asString.matches(Regex("[0-9a-f]+")))
        assertTrue(body["pk"].asString.matches(Regex("[0-9A-F]{256}")))
        assertNotNull(prepared.request.url.queryParameter("signature"))
    }

    private fun decryptLiteT2(cipherHex: String): String {
        val encrypted = cipherHex.chunked(2).map { it.toInt(16).toByte() }.toByteArray()
        return Cipher.getInstance("AES/CBC/PKCS5Padding").run {
            init(
                Cipher.DECRYPT_MODE,
                SecretKeySpec("fd14b35e3f81af3817a20ae7adae7020".toByteArray(StandardCharsets.US_ASCII), "AES"),
                IvParameterSpec("17a20ae7adae7020".toByteArray(StandardCharsets.US_ASCII)),
            )
            doFinal(encrypted).toString(StandardCharsets.UTF_8)
        }
    }

    @Test
    fun qrProfile_staysDistinctFromPairProfileAndStandardIdentityFields() {
        val factory = KugouLiteAuthRequestFactory(clockMillis = { 1_700_000_000_000L })
        val create = factory.createQrChallenge(device)
        val poll = factory.pollQrChallenge("fixture_key", device)

        assertEquals("login-user.kugou.com", create.url.host)
        assertEquals("1001", create.url.queryParameter("appid"))
        assertEquals("11440", create.url.queryParameter("clientver"))
        assertEquals("3116", poll.url.queryParameter("appid"))
        assertEquals("2919", poll.url.queryParameter("srcappid"))
        assertEquals("-", poll.url.queryParameter("uuid"))
        assertEquals(device.mid, poll.url.queryParameter("mid"))
        assertFalse(poll.url.toString().contains(device.uuid))
        assertTrue(factory.qrPayload("fixture_key").startsWith("https://h5.kugou.com/"))
    }

    @Test
    fun status4_thenMatchingPairProof_returnsOnlyRefreshedAuthorizedCredential() = runTest {
        val seed = "0011223344556677"
        val encrypted = encryptSecu("{\"token\":\"refreshed-token\"}", seed)
        val transport = LiteProtocolQueueTransport(
            success("""{"status":1,"error_code":0,"data":{"status":4,"userid":42,"token":"qr-token"}}"""),
            success("""{"status":1,"error_code":0,"data":{"userid":42,"secu_params":"$encrypted"}}"""),
        )
        val gateway = KugouLiteAuthProviderGateway(
            requestFactory = fixedFactory(seed),
            transport = transport,
        )

        val result = gateway.pollQrChallenge(QrLoginChallenge("fixture_key"), device)

        val authorized = (result as AuthGatewayResult.Success).value as QrPollResult.Authorized
        assertEquals("42", authorized.credential.accountIdentity.nativeUserId)
        assertEquals("refreshed-token", authorized.credential.token)
        assertEquals(1L, authorized.credential.credentialVersion)
        assertEquals(2, transport.requests.size)
    }

    @Test
    fun status4_uidMismatch_failsClosed() = runTest {
        val transport = LiteProtocolQueueTransport(
            success("""{"status":1,"data":{"status":4,"userid":42,"token":"qr-token"}}"""),
            success("""{"status":1,"data":{"userid":43,"token":"refreshed-token"}}"""),
        )
        val gateway = KugouLiteAuthProviderGateway(fixedFactory(), transport)

        assertEquals(
            AuthGatewayResult.Failure(AuthFailure.AccountIdentityMismatch),
            gateway.pollQrChallenge(QrLoginChallenge("fixture_key"), device),
        )
    }

    @Test
    fun status4_missingOrMalformedRefreshedToken_failsClosed() = runTest {
        listOf(
            """{"status":1,"data":{"userid":42}}""",
            """{"status":1,"data":{"userid":42,"secu_params":"not-hex"}}""",
            """{"status":1,"data":{"userid":42,"token":""}}""",
        ).forEach { pairBody ->
            val gateway = KugouLiteAuthProviderGateway(
                fixedFactory(),
                LiteProtocolQueueTransport(
                    success("""{"status":1,"data":{"status":4,"userid":42,"token":"qr-token"}}"""),
                    success(pairBody),
                ),
            )
            assertEquals(
                AuthGatewayResult.Failure(AuthFailure.InvalidResponse),
                gateway.pollQrChallenge(QrLoginChallenge("fixture_key"), device),
            )
        }
    }

    @Test
    fun temporaryNetworkFailure_doesNotBecomeCredentialRejection() = runTest {
        val gateway = KugouLiteAuthProviderGateway(
            fixedFactory(),
            LiteProtocolQueueTransport(AuthGatewayResult.Failure(AuthFailure.Timeout)),
        )

        assertEquals(AuthGatewayResult.Failure(AuthFailure.Timeout), gateway.validate(credential, device))
    }

    @Test
    fun expiredAndRiskResponses_areTerminalClassifications() = runTest {
        val expired = KugouLiteAuthProviderGateway(
            fixedFactory(),
            LiteProtocolQueueTransport(success("""{"status":0,"error_code":20017,"data":{}}""")),
        )
        val risk = KugouLiteAuthProviderGateway(
            fixedFactory(),
            LiteProtocolQueueTransport(success("""{"status":0,"error_code":34139,"data":{}}""")),
        )

        assertEquals(AuthGatewayResult.Failure(AuthFailure.SessionExpired), expired.validate(credential, device))
        assertTrue((risk.validate(credential, device) as AuthGatewayResult.Failure).error is AuthFailure.RiskVerificationRequired)
    }

    @Test
    fun restoreRotation_incrementsVersionAndRetainsExpectedIdentity() = runTest {
        val gateway = KugouLiteAuthProviderGateway(
            fixedFactory(),
            LiteProtocolQueueTransport(success("""{"status":1,"data":{"userid":42,"token":"rotated-token"}}""")),
        )

        val rotated = (gateway.validate(credential, device) as AuthGatewayResult.Success).value

        assertEquals(credential.accountIdentity, rotated.accountIdentity)
        assertEquals("rotated-token", rotated.token)
        assertEquals(8L, rotated.credentialVersion)
    }

    @Test
    fun liteProfile_matchesAcceptedConceptCurrentAccountEnvelope() {
        val factory = KugouLiteAuthRequestFactory(clockMillis = { 1_700_000_000_000L })
        val request = factory.profileRead(
            KugouProfileProtocol.logicalReadRequest(KugouBackend.LITE),
            credential,
            device,
        )
        val body = JsonParser.parseString(requireNotNull(request.body).utf8()).asJsonObject

        assertEquals("https", request.url.scheme)
        assertEquals("gateway.kugou.com", request.url.host)
        assertEquals("/v3/get_my_info", request.url.encodedPath)
        assertEquals("usercenter.kugou.com", request.header("X-Router"))
        assertEquals("3116", request.url.queryParameter("appid"))
        assertEquals("11440", request.url.queryParameter("clientver"))
        assertEquals("42", request.url.queryParameter("userid"))
        assertEquals(credential.token, request.url.queryParameter("token"))
        assertEquals("1", request.url.queryParameter("plat"))
        assertEquals(42L, body["userid"].asLong)
        assertEquals(1, body["usertype"].asInt)
        assertEquals(1_700_000_000L, body["visit_time"].asLong)
        assertTrue(body["p"].asString.matches(Regex("[0-9A-F]{256}")))
        assertNotNull(request.url.queryParameter("signature"))
        assertFalse(requireNotNull(request.body).utf8().contains(credential.token))
    }

    @Test
    fun liteCollectionRootAndMembers_useAccepted11590ExactBodySignedContracts() {
        val logical = KugouAccountReadRequestFactory()
        val factory = KugouLiteAuthRequestFactory(
            clockMillis = { 1_700_000_000_123L },
            machineModel = { "sdk_gphone_x86" },
        )
        val acceptedLiteMid = factory.tokenRestore(credential, device).request.url.queryParameter("mid")

        val root = factory.accountCollectionRead(
            logical.playlists(page = 2, pageSize = 30, backend = KugouBackend.LITE),
            credential,
            device,
        )
        val rootBodyText = requireNotNull(root.body).utf8()
        val rootBody = JsonParser.parseString(rootBodyText).asJsonObject
        assertEquals("/cloudlist.service/v8/get_all_list", root.url.encodedPath)
        assertEquals("3116", root.url.queryParameter("appid"))
        assertEquals("11590", root.url.queryParameter("clientver"))
        assertEquals(acceptedLiteMid, root.url.queryParameter("mid"))
        assertEquals(device.mid, root.url.queryParameter("mid"))
        assertEquals(device.uuid, root.url.queryParameter("uuid"))
        assertEquals("1", root.url.queryParameter("plat"))
        assertEquals("27", root.header("KG-TID"))
        assertTrue(requireNotNull(root.header("KG-DEVID")).matches(Regex("[0-9a-f]+")))
        assertFalse(device.deviceCode == root.header("KG-DEVID"))
        assertEquals("1700000000266", root.header("KG-CLIENTTIMEMS"))
        assertTrue(rootBody["userid"].asJsonPrimitive.isNumber)
        assertEquals(42L, rootBody["userid"].asLong)
        assertEquals(credential.token, rootBody["token"].asString)
        assertEquals(2, rootBody["type"].asInt)
        assertEquals(2, rootBody["page"].asInt)
        assertEquals(30, rootBody["pagesize"].asInt)
        assertEquals(
            KugouSigningProfile.LITE_ANDROID.sign(
                root.url.queryParameterNames
                    .filterNot { it == "signature" }
                    .associateWith { requireNotNull(root.url.queryParameter(it)) },
                rootBodyText,
            ),
            root.url.queryParameter("signature"),
        )

        val members = factory.accountCollectionRead(
            logical.membership(
                providerListId = "3003",
                page = 3,
                pageSize = 300,
                providerType = 1,
                backend = KugouBackend.LITE,
            ),
            credential,
            device,
        )
        val memberBodyText = requireNotNull(members.body).utf8()
        val memberBody = JsonParser.parseString(memberBodyText).asJsonObject
        assertEquals("/cloudlist.service/v3/get_list_all_file", members.url.encodedPath)
        assertEquals("3116", members.url.queryParameter("appid"))
        assertEquals("11590", members.url.queryParameter("clientver"))
        assertEquals(acceptedLiteMid, members.url.queryParameter("mid"))
        assertEquals("42", members.url.queryParameter("userid"))
        assertEquals(credential.token, members.url.queryParameter("token"))
        assertEquals(null, members.header("X-Router"))
        assertTrue(memberBody["listid"].asJsonPrimitive.isNumber)
        assertEquals(3003, memberBody["listid"].asInt)
        assertEquals(1, memberBody["type"].asInt)
        assertEquals(3, memberBody["page"].asInt)
        assertEquals(300, memberBody["pagesize"].asInt)
        assertTrue(memberBody["area_code"].asJsonPrimitive.isString)
        assertEquals("1", memberBody["area_code"].asString)
        assertEquals(1, memberBody["allplatform"].asInt)
        assertEquals(1, memberBody["show_cover"].asInt)
        assertEquals(1, memberBody["split_name"].asInt)
        assertFalse(memberBody.has("snap"))
        assertFalse(memberBody.has("list_ver"))
        assertEquals(
            KugouSigningProfile.LITE_ANDROID.sign(
                members.url.queryParameterNames
                    .filterNot { it == "signature" }
                    .associateWith { requireNotNull(members.url.queryParameter(it)) },
                memberBodyText,
            ),
            members.url.queryParameter("signature"),
        )
    }

    @Test
    fun productionIdentity_tokenRestoreProfileRootAndMembers_shareAcceptedLiteMidProjection() {
        val randomIds = ArrayDeque(
            listOf(
                "install-fixture",
                "provider-seed-fixture",
                "provider-uuid-fixture",
            ),
        )
        val productionIdentity = InstallDeviceIdentityFactory(
            randomId = { randomIds.removeFirst() },
            deviceCode = { "lite" },
        ).create()
        val factory = KugouLiteAuthRequestFactory(
            clockMillis = { 1_700_000_000_123L },
            responseSeed = { "0011223344556677" },
            machineModel = { "sdk_gphone_x86" },
        )
        val logical = KugouAccountReadRequestFactory()

        val restore = factory.tokenRestore(credential, productionIdentity).request
        val profile = factory.profileRead(
            KugouProfileProtocol.logicalReadRequest(KugouBackend.LITE),
            credential,
            productionIdentity,
        )
        val root = factory.accountCollectionRead(
            logical.playlists(page = 1, pageSize = 30, backend = KugouBackend.LITE),
            credential,
            productionIdentity,
        )
        val members = factory.accountCollectionRead(
            logical.membership(
                providerListId = "3003",
                page = 1,
                pageSize = 300,
                providerType = 0,
                backend = KugouBackend.LITE,
            ),
            credential,
            productionIdentity,
        )

        val mids = listOf(restore, profile, root, members).map { request ->
            requireNotNull(request.url.queryParameter("mid"))
        }
        assertEquals(1, mids.distinct().size)
        assertEquals(productionIdentity.mid, mids.first())

        // These fields have distinct official contracts; MID consistency must not collapse them.
        assertEquals("-", restore.url.queryParameter("uuid"))
        assertEquals("-", profile.url.queryParameter("uuid"))
        assertEquals(productionIdentity.uuid, root.url.queryParameter("uuid"))
        assertEquals(productionIdentity.uuid, members.url.queryParameter("uuid"))
        assertTrue(requireNotNull(root.header("KG-DEVID")).matches(Regex("[0-9a-f]+")))
        assertFalse(productionIdentity.deviceCode == root.header("KG-DEVID"))
        assertEquals(null, members.header("KG-DEVID"))
    }

    @Test
    fun liteRootMachineHeaders_matchExecutedOfficialArm32DeniedIdentityVector() {
        val factory = KugouLiteAuthRequestFactory(
            clockMillis = { 1_791_741_217_855L },
            machineModel = { "sdk_gphone_x86" },
        )
        val root = factory.accountCollectionRead(
            KugouAccountReadRequestFactory().playlists(
                page = 1,
                pageSize = 30,
                backend = KugouBackend.LITE,
            ),
            credential,
            device,
        )

        assertEquals(
            "0d66b00303a31e474b0a2b146fb820b5d31dd4caa312fdd287fb84b11ffeb8f" +
                "2e46b082c0fd5aed2a2c993edb1a59fb102ab3945468a25d669befe6526e0041f" +
                "d387fa56a8ad59280c1911517936f9e583c92a63d70632bf525213798d0132cd",
            root.header("KG-DEVID"),
        )
        assertEquals("1791741217515", root.header("KG-CLIENTTIMEMS"))
    }

    @Test
    fun liteRootFailsClosedWithoutMachineAuthority_whileMembersKeepNoDedicatedDeviceHeader() {
        val factory = KugouLiteAuthRequestFactory(clockMillis = { 1_700_000_000_123L })
        val logical = KugouAccountReadRequestFactory()

        val rootFailure = runCatching {
            factory.accountCollectionRead(
                logical.playlists(page = 1, pageSize = 30, backend = KugouBackend.LITE),
                credential,
                device,
            )
        }
        assertTrue(rootFailure.isFailure)

        val members = factory.accountCollectionRead(
            logical.membership(
                providerListId = "3003",
                page = 1,
                pageSize = 300,
                providerType = 0,
                backend = KugouBackend.LITE,
            ),
            credential,
            device,
        )
        assertEquals(null, members.header("KG-DEVID"))
        assertEquals(null, members.header("KG-CLIENTTIMEMS"))
    }

    @Test
    fun liteAuthenticatedExecutor_admitsProfileAndCollectionReads_butNoUnregisteredPrivateAuthority() = runTest {
        val transport = LiteProtocolQueueTransport(
            AuthGatewayResult.Success(
                KugouAuthHttpResponse(
                    statusCode = 200,
                    body = """{"status":1,"error_code":0,"data":{"nickname":"fixture"}}""",
                    headers = mapOf("SSA-Code" to "risk-fixture", "Set-Cookie" to "secret-cookie"),
                ),
            ),
        )
        val executor = KugouLiteAuthProviderGateway(fixedFactory(), transport)
            .authenticatedExecutor(credential, device)

        val profile = executor.execute(KugouProfileProtocol.logicalReadRequest(KugouBackend.LITE))
        assertEquals(200, profile.statusCode)
        assertEquals(mapOf("SSA-Code" to "risk-fixture"), profile.safeProviderHeaders)
        assertEquals(1, transport.requests.size)

        val collectionTransport = LiteProtocolQueueTransport(
            success("""{"status":1,"data":{"userid":42,"list_count":0,"collect_count":0,"total_ver":1,"info":[]}}"""),
        )
        val collectionExecutor = KugouLiteAuthProviderGateway(fixedFactory(), collectionTransport)
            .authenticatedExecutor(credential, device)
        val collection = collectionExecutor.execute(
            KugouAccountReadRequestFactory().playlists(1, 30, KugouBackend.LITE),
        )
        assertEquals(200, collection.statusCode)
        assertEquals("/cloudlist.service/v8/get_all_list", collectionTransport.requests.single().url.encodedPath)

        val unsupported = collectionExecutor.execute(
            com.wenking.samoyedmusic.feature.account.auth.AuthenticatedRequest(
                backend = KugouBackend.LITE,
                purpose = com.wenking.samoyedmusic.feature.account.auth.AuthenticatedRequestPurpose("cloud-write-unregistered"),
                endpoint = "/cloud",
                method = "POST",
            ),
        )
        assertEquals(501, unsupported.statusCode)
        assertEquals(1, collectionTransport.requests.size)
    }

    @Test
    fun liteAuthenticatedExecutor_admitsCloudRead_andDecryptsProviderResponse() = runTest {
        val encryptedResponse = standardCloudAesEncrypt(
            """{"status":1,"error_code":0,"data":{"list_count":0,"list":[]}}""".toByteArray(),
            "abcdef",
        )
        val transport = LiteProtocolQueueTransport(
            AuthGatewayResult.Success(
                KugouAuthHttpResponse(
                    statusCode = 200,
                    body = "",
                    bodyBytes = encryptedResponse,
                    headers = mapOf("SSA-Code" to "cloud-risk", "Set-Cookie" to "secret-cookie"),
                ),
            ),
        )
        val gateway = KugouLiteAuthProviderGateway(
            requestFactory = fixedFactory(),
            transport = transport,
            cloudReadPolicy = KugouLiteCloudReadAuthenticatedPolicy(
                clockSeconds = { 1_700_000_000L },
                seedProvider = { "abcdef" },
            ),
        )
        val response = gateway.authenticatedExecutor(credential, device)
            .execute(com.wenking.samoyedmusic.feature.cloud.provider.remote.KugouLiteCloudReadRequestFactory().page(1, 30))

        assertEquals(200, response.statusCode)
        assertEquals("""{"status":1,"error_code":0,"data":{"list_count":0,"list":[]}}""", response.body)
        assertEquals(mapOf("SSA-Code" to "cloud-risk"), response.safeProviderHeaders)
        assertEquals(1, transport.requests.size)
        assertEquals("/v1/get_list", transport.requests.single().url.encodedPath)
        assertEquals("3116", transport.requests.single().url.queryParameter("appid"))
        assertEquals("11590", transport.requests.single().url.queryParameter("clientver"))
    }

    @Test
    fun liteAuthenticatedExecutor_admitsShortIdentityPurposeToProviderWire() = runTest {
        val transport = LiteProtocolQueueTransport(
            success("""{"status":1,"error_code":0,"data":[{"base":{"album_audio_id":222}}]}"""),
        )
        val executor = KugouLiteAuthProviderGateway(fixedFactory(), transport)
            .authenticatedExecutor(credential, device)

        val response = executor.execute(liteVipShortIdentityRequest("9001"))

        assertEquals(200, response.statusCode)
        assertEquals(1, transport.requests.size)
        assertEquals("/openapi/kmr/v2/audio", transport.requests.single().url.encodedPath)
        assertEquals(null, transport.requests.single().header("KG-TID"))
        assertEquals(null, transport.requests.single().header("x-router"))
        assertEquals("11590", transport.requests.single().url.queryParameter("clientver"))
    }

    @Test
    fun liteCollectionLogicalCaller_cannotInjectCredentialOrProviderAuthority() = runTest {
        val transport = LiteProtocolQueueTransport()
        val executor = KugouLiteAuthProviderGateway(fixedFactory(), transport)
            .authenticatedExecutor(credential, device)

        val response = executor.execute(
            AuthenticatedRequest(
                backend = KugouBackend.LITE,
                purpose = ACCOUNT_READ_PURPOSE,
                endpoint = "/cloudlist.service/v8/get_all_list",
                method = "POST",
                query = emptyMap(),
                body = """{"userid":999,"token":"caller-token","total_ver":0,"type":2,"page":1,"pagesize":30}""",
            ),
        )

        assertEquals(400, response.statusCode)
        assertTrue(transport.requests.isEmpty())
    }

    @Test
    fun crossBackendAuthenticatedRequest_neverFallsBack() = runTest {
        val gateway = KugouLiteAuthProviderGateway(fixedFactory(), LiteProtocolQueueTransport())
        val executor = gateway.authenticatedExecutor(credential, device)

        val response = executor.execute(
            com.wenking.samoyedmusic.feature.account.auth.AuthenticatedRequest(
                backend = com.wenking.samoyedmusic.core.remote.KugouBackend.STANDARD,
                purpose = com.wenking.samoyedmusic.feature.account.auth.AuthenticatedRequestPurpose("fixture"),
                endpoint = "https://example.invalid",
            ),
        )

        assertEquals(409, response.statusCode)
    }

    @Test
    fun smsSend_requiresProviderSuccess_andPreservesRetryAfter() = runTest {
        val phone = requireNotNull(com.wenking.samoyedmusic.feature.account.auth.MainlandChinaPhone.parse("13800138000"))
        val acceptedTransport = LiteProtocolQueueTransport(
            success("""{"status":1,"error_code":0,"data":{"retry_after":45}}"""),
        )
        val acceptedGateway = KugouLiteAuthProviderGateway(fixedFactory(), acceptedTransport)

        assertEquals(
            AuthGatewayResult.Success(com.wenking.samoyedmusic.feature.account.auth.SmsSendReceipt(45)),
            acceptedGateway.sendSmsCode(phone, device),
        )
        assertEquals("/v8/send_mobile_code", acceptedTransport.requests.single().url.encodedPath)

        val rejected = KugouLiteAuthProviderGateway(
            fixedFactory(),
            LiteProtocolQueueTransport(
                success("""{"status":0,"error_code":20010,"error_msg":"fixture rejected"}"""),
            ),
        ).sendSmsCode(phone, device)
        val failure = (rejected as AuthGatewayResult.Failure).error as AuthFailure.ProviderFailure
        assertEquals(20010, failure.code)
    }

    @Test
    fun smsVerify_returnsLiteCredential_andKeepsProviderRiskClassificationsDistinct() = runTest {
        val phone = requireNotNull(com.wenking.samoyedmusic.feature.account.auth.MainlandChinaPhone.parse("13800138000"))
        val successTransport = LiteProtocolQueueTransport(
            success("""{"status":1,"error_code":0,"data":{"userid":42,"token":"fixture-valid-token"}}"""),
        )
        val successGateway = KugouLiteAuthProviderGateway(fixedFactory(), successTransport)

        val result = successGateway.loginBySms(phone, "123456", device) as AuthGatewayResult.Success
        assertEquals(AccountIdentity(AccountProvider.KUGOU, "42"), result.value.accountIdentity)
        assertEquals("fixture-valid-token", result.value.token)
        assertEquals(LITE_CREDENTIAL_PROFILE, result.value.protocolProfile)
        assertEquals(1L, result.value.credentialVersion)
        assertEquals("/v7/login_by_verifycode", successTransport.requests.single().url.encodedPath)

        val code30709 = KugouLiteAuthProviderGateway(
            fixedFactory(),
            LiteProtocolQueueTransport(
                success("""{"status":0,"error_code":30709,"error_msg":"fixture provider challenge"}"""),
            ),
        ).loginBySms(phone, "123456", device)
        val providerFailure = (code30709 as AuthGatewayResult.Failure).error as AuthFailure.ProviderFailure
        assertEquals(30709, providerFailure.code)

        val risk20028 = KugouLiteAuthProviderGateway(
            fixedFactory(),
            LiteProtocolQueueTransport(
                success("""{"status":0,"error_code":20028,"error_msg":"fixture risk","ssaCode":"fixture-event"}"""),
            ),
        ).loginBySms(phone, "123456", device)
        assertTrue((risk20028 as AuthGatewayResult.Failure).error is AuthFailure.RiskVerificationRequired)
    }

    private fun fixedFactory(seed: String = "0011223344556677"): KugouLiteAuthRequestFactory {
        var now = 1_700_000_000_000L
        return KugouLiteAuthRequestFactory(
            clockMillis = { now++ },
            responseSeed = { seed },
            machineModel = { "sdk_gphone_x86" },
            originAndroidId = { "0123456789abcdef" },
            loginUserAgent = { "Android14-1070-11590-201-0-LOGIN-wifi" },
        )
    }

    private fun success(body: String): AuthGatewayResult<KugouAuthHttpResponse> =
        AuthGatewayResult.Success(KugouAuthHttpResponse(200, body))

    private fun encryptSecu(clear: String, seed: String): String {
        val digest = MessageDigest.getInstance("MD5")
            .digest(seed.toByteArray(StandardCharsets.UTF_8)).toByteString().hex()
        return Cipher.getInstance("AES/CBC/PKCS5Padding").run {
            init(
                Cipher.ENCRYPT_MODE,
                SecretKeySpec(digest.toByteArray(StandardCharsets.US_ASCII), "AES"),
                IvParameterSpec(digest.takeLast(16).toByteArray(StandardCharsets.US_ASCII)),
            )
            doFinal(clear.toByteArray(StandardCharsets.UTF_8)).toByteString().hex().uppercase()
        }
    }
}

private class LiteProtocolQueueTransport(vararg results: AuthGatewayResult<KugouAuthHttpResponse>) : KugouAuthTransport {
    private val queued = ArrayDeque(results.toList())
    val requests = mutableListOf<Request>()

    override suspend fun execute(request: Request): AuthGatewayResult<KugouAuthHttpResponse> {
        requests += request
        return queued.removeFirst()
    }
}

private fun okhttp3.RequestBody.utf8(): String {
    val buffer = okio.Buffer()
    writeTo(buffer)
    return buffer.readUtf8()
}
