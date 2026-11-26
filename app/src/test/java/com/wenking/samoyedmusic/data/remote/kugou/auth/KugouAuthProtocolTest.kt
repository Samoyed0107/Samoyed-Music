package com.wenking.samoyedmusic.data.remote.kugou.auth

import com.wenking.samoyedmusic.data.remote.kugou.standardAndroidSignature
import com.wenking.samoyedmusic.feature.account.auth.AccountCredentialEnvelope
import com.wenking.samoyedmusic.feature.account.auth.AccountIdentity
import com.wenking.samoyedmusic.feature.account.auth.AccountProvider
import com.wenking.samoyedmusic.feature.account.auth.InstallDeviceIdentity
import com.wenking.samoyedmusic.feature.account.auth.MainlandChinaPhone
import okhttp3.Request
import okio.Buffer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class KugouAuthProtocolTest {
    private val device = InstallDeviceIdentity(
        installationId = "install-1",
        providerSeed = "seed-1",
        mid = "mid-1",
        uuid = "uuid-1",
        deviceCode = "android-test",
        dfid = "dfid-1",
    )
    private val crypto = RecordingCrypto()
    private val factory = KugouAuthRequestFactory(
        crypto = crypto,
        clockMillis = { 1_700_000_000_123L },
    )

    @Test
    fun standardSignParamsKey_matchesAcceptedPublicReferenceVector() {
        assertEquals(
            "e3e86865c059fdec1dd020b6d640b8a5",
            standardSignParamsKey("1005", "20489", "1700000000123"),
        )
    }

    @Test
    fun webAndAndroidSignatures_matchAcceptedDeterministicVectors() {
        assertEquals(
            "92696af811fed7cb60c301a3e39ba55a",
            webAuthSignature(
                linkedMapOf(
                    "appid" to "1001",
                    "srcappid" to "2919",
                    "plat" to "4",
                    "type" to "1",
                    "qrcode_txt" to "https://h5.kugou.com/apps/loginQRCode/html/index.html?appid=1005&",
                ),
            ),
        )
        assertEquals(
            "93b0324aaa4a3be6407203a4e4aa1af1",
            standardAndroidSignature(
                params = mapOf(
                    "appid" to "1005",
                    "clientver" to "20489",
                    "clienttime" to "1700000000",
                ),
                body = "{\"plat\":1}",
            ),
        )
    }

    @Test
    fun loginParamsCrypto_matchesAcceptedAesVector_andPkShape() {
        val evidenceCrypto = JcaKugouAuthCrypto(
            loginTempKeyProvider = { "abcdefghijklmnop" },
            deviceAesKeyProvider = { "abcdef" },
        )
        val encrypted = evidenceCrypto.encryptLoginPayload(
            """{"mobile":"13800138000","code":"123456"}""",
            1_700_000_000_123L,
        )

        assertEquals(
            "c6dac6892d9b32a77fc2f9ada5c749b10f7fd9c0bb00920206732a534aaca71c6271382834f86dffa884cd12b1542c24",
            encrypted.params,
        )
        assertEquals("abcdefghijklmnop", encrypted.responseDecryptToken)
        assertEquals(256, encrypted.pk.length)
        assertTrue(encrypted.pk.all { it in '0'..'9' || it in 'A'..'F' })
    }

    @Test
    fun standardRawRsaNoPaddingProof_zeroPadsTail_isDeterministic_andFixedWidth() {
        val proof = standardRawRsaNoPaddingProof("standard-proof".toByteArray())

        assertEquals(128, proof.size)
        assertEquals(
            "0e0cbe833100d0de335097fb25b3de66e05c5718774860bfbd75ea23a6b36154377d8b5fce7da2b3d3e7ddc4919721a09760566803ce54efe72eea5d69553e6209d1a4a4f14b5415b25195722336bd6e2af197ba441467a796ffc81839c00928bfc5b45c7408449b3dc64931ae22cf68f1c86a5727791229bf56e57bc0b92776",
            proof.joinToString("") { "%02x".format(it.toInt() and 0xff) },
        )
        assertTrue(proof.contentEquals(standardRawRsaNoPaddingProof("standard-proof".toByteArray())))
    }

    @Test
    fun standardRawRsaNoPaddingProof_oversizeFailsClosed() {
        val failure = runCatching { standardRawRsaNoPaddingProof(ByteArray(129) { 1 }) }.exceptionOrNull()
        assertTrue(failure is IllegalArgumentException)
    }

    @Test
    fun repositoryProfile_isFrozenStandard1005_20489_andEvidenceBacked() {
        val profile = AuthPlatformProfile.repositoryStandardEvidenceBacked()

        assertEquals(AuthPlatformFlavor.StandardAndroid, profile.flavor)
        assertEquals("1005", profile.appId)
        assertEquals("20489", profile.clientVersion)
        assertTrue(profile.isProviderWireAccepted)
        assertEquals(AuthFingerprintMode.StandardT1T2T3, profile.fingerprintMode)
    }

    @Test
    fun qrCreateAndPoll_useEvidenceBackedWebShape_withoutFixedTtl() {
        val create = factory.createQrChallenge(device)
        val poll = factory.pollQrChallenge("qr-key", device)

        assertEquals("https", create.url.scheme)
        assertEquals("login-user.kugou.com", create.url.host)
        assertEquals("/v2/qrcode", create.url.encodedPath)
        assertEquals("1001", create.url.queryParameter("appid"))
        assertEquals("2919", create.url.queryParameter("srcappid"))
        assertEquals("4", create.url.queryParameter("plat"))
        assertEquals("1", create.url.queryParameter("type"))
        assertTrue(create.url.queryParameter("qrcode_txt")!!.contains("appid=1005"))
        assertTrue(!create.url.queryParameter("signature").isNullOrBlank())
        assertFalse(create.url.queryParameterNames.any { it.contains("ttl", ignoreCase = true) })

        assertEquals("https", poll.url.scheme)
        assertEquals("/v2/get_userinfo_qrcode", poll.url.encodedPath)
        assertEquals("1005", poll.url.queryParameter("appid"))
        assertEquals("2919", poll.url.queryParameter("srcappid"))
        assertEquals("4", poll.url.queryParameter("plat"))
        assertEquals("qr-key", poll.url.queryParameter("qrcode"))
        assertTrue(!poll.url.queryParameter("signature").isNullOrBlank())
    }

    @Test
    fun v7SmsLogin_usesStandardJsonCryptoAndAndroidSignature_withoutLiteFieldsOrSecrets() {
        val request = factory.smsLogin(
            phone = MainlandChinaPhone.parse("13800138000")!!,
            verificationCode = "123456",
            device = device,
            continuationUserId = "42",
        )
        val body = request.bodyTextForTest()

        assertEquals("POST", request.method)
        assertEquals("https", request.url.scheme)
        assertEquals("loginserviceretry.kugou.com", request.url.host)
        assertEquals("/v7/login_by_verifycode", request.url.encodedPath)
        assertEquals("1005", request.url.queryParameter("appid"))
        assertEquals("20489", request.url.queryParameter("clientver"))
        assertTrue(!request.url.queryParameter("signature").isNullOrBlank())
        assertTrue("\"plat\":1" in body)
        assertTrue("\"support_multi\":1" in body)
        assertTrue("\"t1\":0" in body)
        assertTrue("\"t2\":0" in body)
        assertTrue("\"t3\":\"MCwwLDAsMCwwLDAsMCwwLDA=\"" in body)
        assertTrue("\"userid\":\"42\"" in body)
        assertTrue("\"mobile\":\"13*****0\"" in body)
        assertTrue("encrypted-login-payload" in body)
        assertFalse("\"dev\"" in body)
        assertFalse("123456" in body)
        assertFalse("13800138000" in body)
        assertEquals(1_700_000_000_123L, crypto.loginClientTimes.single())
        assertTrue(crypto.loginPayloads.single().contains("123456"))
    }

    @Test
    fun unresolvedRequestKeyProfile_failsClosedBeforeBuildingV7Request() {
        val unresolved = KugouAuthRequestFactory(
            crypto = crypto,
            profile = AuthPlatformProfile.repositoryStandardUnaccepted(),
        )

        val failure = runCatching {
            unresolved.smsLogin(MainlandChinaPhone.parse("13800138000")!!, "123456", device)
        }.exceptionOrNull()

        assertTrue(failure is UnacceptedAuthProviderWireException)
    }

    @Test
    fun smsSend_buildsNativeV8RequestWithoutRegisteredDevice() {
        // Offline request construction only; never dispatch this fixture.
        val phone = MainlandChinaPhone.parse("13800138000")!!
        val prepared = factory.prepareSendSms(phone, device.copy(dfid = null))
        val request = prepared.request
        val body = request.bodyTextForTest()
        val json = com.google.gson.JsonParser.parseString(body).asJsonObject
        assertEquals("POST", request.method)
        assertEquals("https", request.url.scheme)
        assertEquals("loginservice.kugou.com", request.url.host)
        assertEquals("/v8/send_mobile_code", request.url.encodedPath)
        assertEquals("1005", request.url.queryParameter("appid"))
        assertEquals("20489", request.url.queryParameter("clientver"))
        assertEquals("1700000000", request.url.queryParameter("clienttime"))
        assertEquals("-", request.url.queryParameter("dfid"))
        assertEquals(device.mid, request.url.queryParameter("mid"))
        assertEquals(device.uuid, request.url.queryParameter("uuid"))
        assertEquals("138*****000", json["mobile"].asString)
        assertTrue(json["plat"].asJsonPrimitive.isString)
        assertEquals("1", json["plat"].asString)
        assertTrue(json["businessid"].asJsonPrimitive.isNumber)
        assertEquals(5, json["businessid"].asInt)
        assertTrue(json["clienttime_ms"].asJsonPrimitive.isNumber)
        assertEquals(1_700_000_000L, json["clienttime_ms"].asLong)
        assertEquals(1_700_000_000L, crypto.loginClientTimes.single())
        assertEquals(phone.digits, com.google.gson.JsonParser.parseString(crypto.loginPayloads.single()).asJsonObject["mobile"].asString)
        assertFalse(body.contains(phone.digits))
        assertFalse(request.url.toString().contains(phone.digits))
        assertTrue(request.body!!.isOneShot())
        assertEquals(KugouNoAutomaticReplay, request.tag(KugouNoAutomaticReplay::class.java))
        val unsigned = request.url.queryParameterNames.filterNot { it == "signature" }
            .associateWith { requireNotNull(request.url.queryParameter(it)) }
        assertEquals(standardAndroidSignature(unsigned, body), request.url.queryParameter("signature"))
    }

    @Test
    fun smsSend_nativeExchangeMatchesIndependentOfflineCryptoVector() {
        val seed = "00112233445566778899AABBCCDDEEFF"
        val nativeCrypto = JcaKugouAuthCrypto(smsSendSeedProvider = { seed })
        val prepared = KugouAuthRequestFactory(nativeCrypto, clockMillis = { 1_700_000_000_123L })
            .prepareSendSms(MainlandChinaPhone.parse("13800138000")!!, device.copy(dfid = null))
        val json = com.google.gson.JsonParser.parseString(prepared.request.bodyTextForTest()).asJsonObject
        assertEquals("52ff6ee0dfb6b7e4aef17bceef1f51371931ac479b18c6198c371843305c3f09", json["params"].asString)
        val pk = json["pk"].asString
        assertTrue(pk.matches(Regex("[0-9A-F]{256}")))
        // SHA-256 of the independent pinned-source raw RSA result.
        val pkDigest = java.security.MessageDigest.getInstance("SHA-256").digest(hexBytes(pk))
            .joinToString("") { "%02x".format(it.toInt() and 255) }
        assertEquals("91f8a40ad900e24849361227a5a90d3c3d32b83b1f33fc856f4b92e622d76502", pkDigest)
        // Independent Python port of the pinned upstream signer over the exact fixture bytes.
        assertEquals("7ff0c252deae2e282728e26bc8392ccc", prepared.request.url.queryParameter("signature"))
        assertEquals(seed, prepared.responseDecryptToken)
        assertEquals("""{"retry_after":45}""", nativeCrypto.decryptResponse(
            "463fc8380fa2f138010b7deeac489c27e5e6b3f184d07eda65193dca30706db9", seed,
        ))
    }

    @Test
    fun deviceRegistration_usesHttpsEncryptedBodySignedQuery_andNoClearCredential() {
        val credential = AccountCredentialEnvelope(
            AccountIdentity(AccountProvider.KUGOU, "42"),
            token = "secret-token",
            credentialVersion = 1,
        )
        val prepared = factory.prepareDeviceRegistration(device.copy(dfid = null), credential)
        val request = prepared.request

        assertEquals("https", request.url.scheme)
        assertEquals("userservice.kugou.com", request.url.host)
        assertEquals("/risk/v2/r_register_dev", request.url.encodedPath)
        assertEquals("1", request.url.queryParameter("part"))
        assertEquals("1", request.url.queryParameter("platid"))
        assertEquals("encrypted-device-p", request.url.queryParameter("p"))
        assertTrue(!request.url.queryParameter("signature").isNullOrBlank())
        assertEquals("text/plain; charset=utf-8", request.body?.contentType()?.toString())
        assertEquals("encrypted-device", request.bodyTextForTest())
        val unsigned = request.url.queryParameterNames
            .filterNot { it == "signature" }
            .associateWith { requireNotNull(request.url.queryParameter(it)) }
        assertEquals(
            standardAndroidSignature(unsigned, request.bodyTextForTest()),
            request.url.queryParameter("signature"),
        )
        assertFalse(request.url.toString().contains("secret-token"))
        assertFalse(request.bodyTextForTest().contains("secret-token"))
        assertEquals("device-response-key", prepared.responseDecryptToken)
    }

    @Test
    fun deviceRegistrationCrypto_matchesAcceptedPlaylistAesVector_andDecryptsRawResponseBytes() {
        val evidenceCrypto = JcaKugouAuthCrypto(
            loginTempKeyProvider = { "abcdefghijklmnop" },
            deviceAesKeyProvider = { "abcdef" },
        )
        val encrypted = evidenceCrypto.encryptDeviceRegistration(
            """{"uuid":"uuid-1","device":"android-test","clientver":"20489"}""",
            accountIdentity = "42",
            token = "secret-token",
        )

        assertEquals(
            "CB9Bsa7fXA6YQqFiMw+7oi16q9ud9wOYhx13LfbkDoSQhEQ9730N1hBSEs86K6NmW26PwfcB5X6kA1xA4ajkHQ==",
            encrypted.body,
        )
        assertEquals("abcdef", encrypted.responseDecryptToken)
        assertEquals(256, encrypted.p.length)
        assertTrue(encrypted.p.all { it in '0'..'9' || it in 'a'..'f' })
        assertFalse("secret-token" in encrypted.body)
        assertFalse("secret-token" in encrypted.p)

        val responseCiphertext = hexBytes(
            "f448d92e16aa87ad471fa74db76cd9e93c3ab90ec0b6efd54f66f455884284726ce449ec35f78f51be5209209f542cff",
        )
        assertEquals(
            """{"status":1,"data":{"dfid":"dfid-1"}}""",
            evidenceCrypto.decryptDeviceRegistrationResponse(responseCiphertext, "abcdef"),
        )
    }

    @Test
    fun productionFactory_hasNoExecutableTokenValidationMethod() {
        assertFalse(
            KugouAuthRequestFactory::class.java.declaredMethods.any {
                it.name.contains("tokenValidation", ignoreCase = true) ||
                    it.name.contains("prepareTokenValidation", ignoreCase = true)
            },
        )
    }

    @Test
    fun providerStatusMapping_keepsKnownExpiryAndRiskDistinct_andPreservesUnknownCodes() {
        assertEquals(KugouAuthFailure.SessionExpired, mapKugouAuthFailure(20017, "expired", null))
        assertEquals(
            KugouAuthFailure.RiskVerificationRequired("event-1"),
            mapKugouAuthFailure(20028, "risk", "event-1"),
        )
        assertEquals(
            KugouAuthFailure.ProviderFailure(29999, "mystery"),
            mapKugouAuthFailure(29999, "mystery", null),
        )
    }
}

private class RecordingCrypto : KugouAuthCrypto {
    override val wireAcceptance = AuthCryptoWireAcceptance.EvidenceBacked
    val loginPayloads = mutableListOf<String>()
    val loginClientTimes = mutableListOf<Long>()

    override fun encryptSmsSendPayload(plaintextJson: String, clientTimeSeconds: Long): KugouEncryptedLoginPayload =
        encryptLoginPayload(plaintextJson, clientTimeSeconds)

    override fun encryptLoginPayload(
        plaintextJson: String,
        clientTimeMillis: Long,
    ): KugouEncryptedLoginPayload {
        loginPayloads += plaintextJson
        loginClientTimes += clientTimeMillis
        return KugouEncryptedLoginPayload("encrypted-login-payload", "ENCRYPTEDPK", "response-secret")
    }

    override fun encryptDeviceRegistration(
        plaintextJson: String,
        accountIdentity: String?,
        token: String?,
    ): KugouEncryptedDeviceRegistration =
        KugouEncryptedDeviceRegistration("encrypted-device", "encrypted-device-p", "device-response-key")
}

private fun Request.bodyTextForTest(): String = Buffer().also { buffer ->
    requireNotNull(body).writeTo(buffer)
}.readUtf8()

private fun hexBytes(value: String): ByteArray = ByteArray(value.length / 2) { index ->
    value.substring(index * 2, index * 2 + 2).toInt(16).toByte()
}
