package com.wenking.samoyedmusic.data.remote.kugou.auth

import com.google.gson.JsonParser
import com.wenking.samoyedmusic.core.model.AudioQuality
import com.wenking.samoyedmusic.core.remote.KugouBackend
import com.wenking.samoyedmusic.feature.account.auth.*
import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import okio.Buffer
import org.junit.Assert.*
import org.junit.Test

class KugouLiteVipAuthenticatedPolicyTest {
    private val device = InstallDeviceIdentity(
        "lite-vip-install", "legacy-provider-seed-must-not-drive-wire", "281949768489412648962353822266799178366",
        "lite-vip-uuid", "standard-device-code-must-not-leak", "lite-vip-dfid",
    )
    private val credential = AccountCredentialEnvelope(
        accountIdentity = AccountIdentity(AccountProvider.KUGOU, "42"),
        token = "synthetic-lite-token",
        protocolProfile = LITE_CREDENTIAL_PROFILE,
        credentialVersion = 9,
    )
    private val factory = KugouLiteVipWireFactory { NOW }

    @Test fun missingDfidUsesSignedPlaceholderAcrossVipShortAndDownloadWithoutChangingAuthority() {
        val requests = listOf(
            liteVipEntitlementRequest(),
            liteVipPrivilegeRequest(HASH_128, "444", 7),
            liteVipIdentityRequest("9001"),
            liteVipShortIdentityRequest("9001"),
            liteVipShortUserVerifyRequest(),
            liteVipShortSongAuthRequest("222", HASH_128, "user-authorization"),
            liteVipChargedSourceRequest(LiteVipChargedSourceLogical("222", "444", HASH_HIGH, AudioQuality.HiRes, 7)),
            liteDownloadPrivilegeRequest(HASH_HIGH, "444", AudioQuality.HiRes),
            liteDownloadSourceRequest(LiteDownloadSourceLogical("222", "444", HASH_HIGH, AudioQuality.HiRes, 7)),
        )
        for ((dfid, expectedDfid) in listOf(
            null to "-", "-" to "-", " - " to "-",
            "lite-vip-dfid" to "lite-vip-dfid", " lite-vip-dfid " to "lite-vip-dfid",
        )) {
            for (logical in requests) {
                val wire = factory.prepare(logical, credential, device.copy(dfid = dfid))
                val query = wire.url.queryMap()
                assertEquals(expectedDfid, query["dfid"])
                assertEquals(device.mid, query["mid"])
                assertEquals(independentLiteSign(query - "signature", wire.body?.let { wire.bodyText() }.orEmpty()), query["signature"])
                if (logical.purpose != LITE_VIP_SHORT_IDENTITY_PURPOSE) {
                    assertEquals("42", query["userid"])
                    assertEquals("synthetic-lite-token", query["token"])
                }
            }
        }
    }

    @Test fun entitlementWireMatchesOfficialConceptGetAndIndependentSignatureVector() {
        val request = factory.prepare(liteVipEntitlementRequest(), credential, device)
        val query = request.url.queryMap()
        assertEquals("GET", request.method)
        assertEquals("kugouvip.kugou.com", request.url.host)
        assertEquals("/v1/get_union_vip", request.url.encodedPath)
        assertEquals("concept", query["busi_type"])
        assertEquals("dvip,qvip,wvip,evip", query["opt_product_types"])
        assertEquals("3116", query["appid"])
        assertEquals("11430", query["clientver"])
        assertEquals("42", query["userid"])
        assertEquals("synthetic-lite-token", query["token"])
        assertEquals(device.mid, query["mid"])
        assertEquals(independentLiteSign(query - "signature"), query["signature"])
        assertFalse(request.toString().contains(device.providerSeed))
    }

    @Test fun privilegeWireUsesCompleteCurrentLiteV2ProfileInsteadOfMixedV1V2Contract() {
        val logical = liteVipPrivilegeRequest(HASH_128, "444", 7)
        assertFalse(logical.body.orEmpty().contains("synthetic-lite-token"))
        assertEquals(setOf("vip_type"), logical.query.keys)

        val request = factory.prepare(logical, credential, device)
        val query = request.url.queryMap()
        val bodyText = request.bodyText()
        val body = JsonParser.parseString(bodyText).asJsonObject

        assertEquals("POST", request.method)
        assertEquals("gateway.kugou.com", request.url.host)
        assertEquals("/v2/get_res_privilege/lite", request.url.encodedPath)
        assertEquals("media.store.kugou.com", request.header("x-router"))
        assertTrue(request.header("Content-Type").orEmpty().startsWith("application/json"))
        assertEquals("11440", query["clientver"])
        assertEquals("3116", query["appid"])
        assertEquals(device.mid, query["mid"])
        assertEquals(device.dfid, query["dfid"])
        assertEquals("-", query["uuid"])
        assertEquals("42", query["userid"])
        assertEquals("synthetic-lite-token", query["token"])
        assertEquals(NOW.toString(), query["clienttime"])
        assertEquals(independentLiteSign(query - "signature", bodyText), query["signature"])

        assertEquals(3116L, body["appid"].asLong)
        assertEquals(11440L, body["clientver"].asLong)
        assertFalse(body.has("userid"))
        assertFalse(body.has("token"))
        assertFalse(body.has("vip"))
        assertFalse(body.has("need_userinfo"))
        assertEquals(1, body["support_verify"].asInt)
        assertEquals("play", body["behavior"].asString)
        assertEquals(
            listOf("128", "320", "flac", "high", "viper_atmos", "viper_tape", "viper_clear", "super", "multitrack"),
            body["qualities"].asJsonArray.map { it.asString },
        )
        assertEquals(HASH_128, body["resource"].asJsonArray.single().asJsonObject["hash"].asString)
        assertNotEquals("11430", query["clientver"])
        assertNotEquals("application/x-www-form-urlencoded; charset=UTF-8", request.header("Content-Type"))
    }

    @Test fun chargedWireSignsExactTransmittedQueryAndSupportsOfficialGrantBranches() {
        listOf<LiteVipContentGrantWire?>(
            null,
            LiteVipContentGrantWire.Auth("grant-auth", 12, "1700000000"),
            LiteVipContentGrantWire.Ticket("grant-ticket", "1700000001"),
        ).forEach { grant ->
            val logical = liteVipChargedSourceRequest(
                LiteVipChargedSourceLogical("222", "444", HASH_HIGH, AudioQuality.HiRes, 7, grant = grant),
            )
            assertFalse(logical.query.containsKey("token"))
            assertFalse(logical.query.containsKey("userid"))
            val request = factory.prepare(logical, credential, device)
            val query = request.url.queryMap()
            assertEquals("/v5/url", request.url.encodedPath)
            assertEquals("trackercdn.kugou.com", request.header("x-router"))
            assertEquals("26", query["cmd"])
            assertEquals("411", query["pid"])
            assertEquals("high", query["quality"])
            assertEquals("1", query["need_ogg"])
            assertEquals(HASH_HIGH, query["hash"])
            assertEquals("42", query["userid"])
            assertEquals("synthetic-lite-token", query["token"])
            assertEquals("7", query["vipType"])
            assertFalse(query.containsKey("vipdl"))
            assertEquals("lite-vip-uuid", query["uuid"])
            assertFalse(query.containsKey("page_id"))
            assertFalse(query.containsKey("ppage_id"))
            assertEquals(
                md5(HASH_HIGH + KEY_SALT + "3116" + device.mid + "42"),
                query["key"],
            )
            if (grant == null) {
                assertEquals("5593f85a23eaf72e7964136299cd4c82", query["key"])
                assertEquals("6563147db948b5fa19ec6576303739ad", query["signature"])
            }
            when (grant) {
                is LiteVipContentGrantWire.Auth -> {
                    assertEquals(grant.auth, query["auth"])
                    assertEquals(grant.moduleId.toString(), query["module_id"])
                    assertEquals(grant.openTime, query["open_time"])
                    assertFalse(query.containsKey("ticket"))
                }
                is LiteVipContentGrantWire.Ticket -> {
                    assertEquals(grant.ticket, query["ticket"])
                    assertEquals(grant.openTime, query["open_time"])
                    assertFalse(query.containsKey("auth"))
                }
                null -> {
                    assertFalse(query.containsKey("auth"))
                    assertFalse(query.containsKey("ticket"))
                    assertFalse(query.containsKey("open_time"))
                }
            }
            assertEquals(independentLiteSign(query - "signature"), query["signature"])
        }
    }

    @Test fun chargedPageContextIsOnlyTransmittedWhenCallerOwnsRealPageKey() {
        val logical = liteVipChargedSourceRequest(
            LiteVipChargedSourceLogical(
                "222", "444", HASH_HIGH, AudioQuality.HiRes, 7,
                pageId = "967177915",
                parentPageIds = "356753938,823673182",
            ),
        )
        val query = factory.prepare(logical, credential, device).url.queryMap()
        assertEquals("967177915", query["page_id"])
        assertEquals("356753938,823673182", query["ppage_id"])
        assertEquals(independentLiteSign(query - "signature"), query["signature"])
        assertTrue(
            runCatching {
                LiteVipChargedSourceLogical(
                    "222", "444", HASH_HIGH, AudioQuality.HiRes, 7,
                    pageId = "810079944",
                    parentPageIds = "356753938",
                )
            }.isFailure,
        )
    }

    @Test fun standardShortProfileCanOmitOggWithoutChangingHighProfile() {
        val standard = factory.prepare(
            liteVipChargedSourceRequest(
                LiteVipChargedSourceLogical(
                    "222",
                    "444",
                    HASH_128,
                    AudioQuality.Standard,
                    7,
                    grant = LiteVipContentGrantWire.Auth("grant-auth", 51, "1700000000"),
                    needOgg = false,
                ),
            ),
            credential,
            device,
        ).url.queryMap()
        assertFalse(standard.containsKey("need_ogg"))
        assertEquals("128", standard["quality"])

        val high = factory.prepare(
            liteVipChargedSourceRequest(
                LiteVipChargedSourceLogical("222", "444", HASH_HIGH, AudioQuality.HiRes, 7),
            ),
            credential,
            device,
        ).url.queryMap()
        assertEquals("1", high["need_ogg"])
        assertEquals("high", high["quality"])
    }

    @Test fun identityWireUsesLiteAuthorityAndPreservesLocator() {
        val request = factory.prepare(liteVipIdentityRequest("9001"), credential, device)
        val query = request.url.queryMap()
        assertEquals("/kmr/v2/audio", request.url.encodedPath)
        assertEquals("openapi.kugou.com", request.header("x-router"))
        assertEquals("238", request.header("kg-tid"))
        assertEquals("42", query["userid"])
        assertEquals("9001", JsonParser.parseString(request.bodyText()).asJsonObject
            .getAsJsonArray("data").single().asJsonObject["entity_id"].asString)
        assertEquals(independentLiteSign(query - "signature", request.bodyText()), query["signature"])
    }

    @Test fun shortIdentityWireMatchesConcept529GenericOpenapiEnvelope() {
        val request = factory.prepare(liteVipShortIdentityRequest("9001"), credential, device)
        val query = request.url.queryMap()
        val body = JsonParser.parseString(request.bodyText()).asJsonObject
        val row = body.getAsJsonArray("data").single().asJsonObject

        assertEquals("/openapi/kmr/v2/audio", request.url.encodedPath)
        assertEquals(null, request.header("x-router"))
        assertEquals(null, request.header("kg-tid"))
        assertEquals("base", body["fields"].asString)
        assertTrue(row["entity_id"].asJsonPrimitive.isNumber)
        assertEquals("9001", row["entity_id"].asString)
        assertEquals(setOf("entity_id"), row.keySet())
        assertEquals("3116", query["appid"])
        assertEquals("11590", query["clientver"])
        assertFalse(query.containsKey("userid"))
        assertFalse(query.containsKey("token"))
        assertEquals(device.mid, query["mid"])
        assertEquals(device.uuid, query["uuid"])
        assertEquals(device.dfid, query["dfid"])
        assertEquals(independentLiteSign(query - "signature", request.bodyText()), query["signature"])
    }

    @Test fun shortPathUserAndSongAuthorizationUseCurrentLiteAuthorityOnly() {
        val verify = factory.prepare(liteVipShortUserVerifyRequest(), credential, device)
        val verifyQuery = verify.url.queryMap()
        assertEquals("gateway.kugou.com", verify.url.host)
        assertEquals("/v1/user_verify", verify.url.encodedPath)
        assertEquals("trackercdngz.kugou.com", verify.header("x-router"))
        assertEquals("3116", verifyQuery["appid"])
        assertEquals("11440", verifyQuery["clientver"])
        assertEquals("51", verifyQuery["module_id"])
        assertEquals("42", verifyQuery["userid"])
        assertEquals("synthetic-lite-token", verifyQuery["token"])
        assertEquals(device.mid, verifyQuery["mid"])
        assertEquals(device.dfid, verifyQuery["dfid"])
        assertEquals(independentLiteSign(verifyQuery - "signature"), verifyQuery["signature"])

        val logical = liteVipShortSongAuthRequest("222", HASH_128, "user-authorization")
        assertFalse(logical.query.containsKey("token"))
        assertFalse(logical.query.containsKey("userid"))
        val songAuth = factory.prepare(logical, credential, device)
        val authQuery = songAuth.url.queryMap()
        assertEquals("/v1/authorization", songAuth.url.encodedPath)
        assertEquals("trackercdngz.kugou.com", songAuth.header("x-router"))
        assertEquals("3116", authQuery["appid"])
        assertEquals("11561", authQuery["clientver"])
        assertEquals("51", authQuery["module_id"])
        assertEquals("222", authQuery["album_audio_id"])
        assertEquals(HASH_128, authQuery["hash"])
        assertEquals("user-authorization", authQuery["authorization"])
        assertEquals("42", authQuery["userid"])
        assertEquals("synthetic-lite-token", authQuery["token"])
        assertEquals(independentLiteSign(authQuery - "signature"), authQuery["signature"])
    }

    @Test fun standardCredentialAndWrongBackendCannotEnterLiteWire() {
        assertTrue(runCatching {
            factory.prepare(liteVipEntitlementRequest(), credential.copy(protocolProfile = "kugou-standard-android"), device)
        }.isFailure)
        assertTrue(runCatching {
            factory.prepare(liteVipEntitlementRequest().copy(backend = KugouBackend.STANDARD), credential, device)
        }.isFailure)
    }

    private fun okhttp3.HttpUrl.queryMap(): Map<String, String> =
        queryParameterNames.associateWith { requireNotNull(queryParameter(it)) }

    private fun okhttp3.Request.bodyText(): String =
        Buffer().also { requireNotNull(body).writeTo(it) }.readUtf8()

    private fun independentLiteSign(params: Map<String, String>, body: String = ""): String {
        val canonical = params.toSortedMap().entries.joinToString("") { (key, value) -> "$key=$value" }
        return md5(APP_KEY + canonical + body + APP_KEY)
    }

    private fun md5(value: String): String = md5Bytes(value).joinToString("") { "%02x".format(it.toInt() and 0xff) }
    private fun md5Bytes(value: String) =
        MessageDigest.getInstance("MD5").digest(value.toByteArray(StandardCharsets.UTF_8))

    private companion object {
        const val NOW = 1_800_000_000L
        const val APP_KEY = "LnT6xpN3khm36zse0QzvmgTZ3waWdRSA"
        const val KEY_SALT = "185672dd44712f60bb1736df5a377e82"
        const val HASH_128 = "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa"
        const val HASH_HIGH = "dddddddddddddddddddddddddddddddd"
    }
}
