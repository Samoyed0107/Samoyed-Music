package com.wenking.samoyedmusic.data.remote.kugou.auth

import com.google.gson.JsonParser
import com.wenking.samoyedmusic.core.model.AudioQuality
import com.wenking.samoyedmusic.core.remote.KugouBackend
import com.wenking.samoyedmusic.feature.account.auth.*
import java.math.BigInteger
import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import okio.Buffer
import org.junit.Assert.*
import org.junit.Test

class KugouLiteVipAuthenticatedPolicyTest {
    private val device = InstallDeviceIdentity(
        "lite-vip-install", "lite-vip-provider-seed", "standard-mid-must-not-leak",
        "lite-vip-uuid", "standard-device-code-must-not-leak", "lite-vip-dfid",
    )
    private val credential = AccountCredentialEnvelope(
        accountIdentity = AccountIdentity(AccountProvider.KUGOU, "42"),
        token = "synthetic-lite-token",
        protocolProfile = LITE_CREDENTIAL_PROFILE,
        credentialVersion = 9,
    )
    private val factory = KugouLiteVipWireFactory { NOW }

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
        assertEquals(expectedLiteMid(device.providerSeed), query["mid"])
        assertEquals(independentLiteSign(query - "signature"), query["signature"])
        assertFalse(request.toString().contains("standard-mid-must-not-leak"))
    }

    @Test fun privilegeWireInjectsCurrentLiteAuthorityWithoutLogicalCredentialFields() {
        val logical = liteVipPrivilegeRequest(HASH_128, "444", 7)
        assertFalse(logical.body.orEmpty().contains("synthetic-lite-token"))
        assertEquals(setOf("vip_type"), logical.query.keys)
        val request = factory.prepare(logical, credential, device)
        val body = JsonParser.parseString(request.bodyText()).asJsonObject
        assertEquals("/v2/get_res_privilege/lite", request.url.encodedPath)
        assertEquals(3116L, body["appid"].asLong)
        assertEquals("11430", body["clientver"].asString)
        assertEquals(42L, body["userid"].asLong)
        assertEquals("synthetic-lite-token", body["token"].asString)
        assertEquals(7, body["vip"].asInt)
        assertEquals("play", body["behavior"].asString)
        assertEquals(listOf("128", "320", "flac", "high"), body["qualities"].asJsonArray.map { it.asString })
        assertEquals(HASH_128, body["resource"].asJsonArray.single().asJsonObject["hash"].asString)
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
            assertEquals(HASH_HIGH, query["hash"])
            assertEquals("42", query["userid"])
            assertEquals("synthetic-lite-token", query["token"])
            assertEquals("7", query["vipType"])
            assertEquals("lite-vip-uuid", query["uuid"])
            assertFalse(query.containsKey("page_id"))
            assertFalse(query.containsKey("ppage_id"))
            assertEquals(
                md5(HASH_HIGH + KEY_SALT + "3116" + expectedLiteMid(device.providerSeed) + "42"),
                query["key"],
            )
            if (grant == null) {
                assertEquals("ca6fd51c5f04a302f64b950cd5dcb606", query["key"])
                assertEquals("a7b4a5dc498ed334c35897d90d810ecd", query["signature"])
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

    private fun expectedLiteMid(seed: String): String = BigInteger(1, md5Bytes(md5(seed))).toString(10)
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
