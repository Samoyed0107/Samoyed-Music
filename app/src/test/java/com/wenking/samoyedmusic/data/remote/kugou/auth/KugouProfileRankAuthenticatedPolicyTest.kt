package com.wenking.samoyedmusic.data.remote.kugou.auth

import com.google.gson.JsonParser
import com.wenking.samoyedmusic.data.remote.kugou.KUGOU_APP_ID
import com.wenking.samoyedmusic.data.remote.kugou.KUGOU_CLIENT_VERSION
import com.wenking.samoyedmusic.data.remote.kugou.standardAndroidSignature
import com.wenking.samoyedmusic.feature.account.auth.AccountCredentialEnvelope
import com.wenking.samoyedmusic.feature.account.auth.AccountIdentity
import com.wenking.samoyedmusic.feature.account.auth.AccountProvider
import com.wenking.samoyedmusic.feature.account.auth.AuthenticatedRequest
import com.wenking.samoyedmusic.feature.account.auth.AuthenticatedRequestPurpose
import com.wenking.samoyedmusic.feature.account.auth.InstallDeviceIdentity
import okio.Buffer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class KugouProfileRankAuthenticatedPolicyTest {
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
    fun profile_buildsExactProviderOwnedWire_andUses24HourFallback() {
        val prepared = KugouProfileReadAuthenticatedPolicy(
            clockMillis = { 1_700_000_000_123L },
            previousVisitSeconds = { null },
        ).prepare(profileLogical(), credential, device)
        val provider = prepared.request

        assertEquals("POST", provider.method)
        assertEquals("https", provider.url.scheme)
        assertEquals("gateway.kugou.com", provider.url.host)
        assertEquals(443, provider.url.port)
        assertEquals("/v3/get_my_info", provider.url.encodedPath)
        assertEquals(
            setOf("appid", "clientver", "mid", "uuid", "dfid", "clienttime", "plat", "signature"),
            provider.url.queryParameterNames,
        )
        assertEquals("1005", provider.url.queryParameter("appid"))
        assertEquals("20489", provider.url.queryParameter("clientver"))
        assertEquals("authority-mid", provider.url.queryParameter("mid"))
        assertEquals("authority-uuid", provider.url.queryParameter("uuid"))
        assertEquals("authority-dfid", provider.url.queryParameter("dfid"))
        assertEquals("1700000000", provider.url.queryParameter("clienttime"))
        assertEquals("1", provider.url.queryParameter("plat"))
        assertEquals("6de8426193b38161d87699fa874f334c", provider.url.queryParameter("signature"))
        assertEquals("usercenter.kugou.com", provider.header("x-router"))
        assertEquals("android-test", provider.header("KG-DEVID"))
        assertEquals("1700000000123", provider.header("KG-CLIENTTIMEMS"))
        assertNotNull(provider.tag(KugouNoAutomaticReplay::class.java))

        val body = provider.bodyText()
        assertEquals(PROFILE_BODY_VECTOR, body)
        val json = JsonParser.parseString(body).asJsonObject
        assertEquals(1699913600L, json["visit_time"].asLong)
        assertEquals(42L, json["userid"].asLong)
        assertEquals(1, json["usertype"].asInt)
        assertEquals(PROOF_VECTOR, json["p"].asString)
        assertEquals(1_700_000_000L - 86_400L, json["visit_time"].asLong)
        assertTrue(json["visit_time"].asLong != json["clienttime"]?.asLong)
    }

    @Test
    fun profile_usesPreviousVisitExtensionPoint_whenAvailable() {
        val prepared = KugouProfileReadAuthenticatedPolicy(
            clockMillis = { 1_700_000_000_123L },
            previousVisitSeconds = { identity ->
                assertEquals(credential.accountIdentity, identity)
                1_699_999_111L
            },
        ).prepare(profileLogical(), credential, device)

        assertEquals(1_699_999_111L, JsonParser.parseString(prepared.request.bodyText()).asJsonObject["visit_time"].asLong)
    }

    @Test
    fun profile_rawRsaProof_matchesAcceptedVector() {
        val plaintext = """{"clienttime":1700000000,"token":"credential-token"}""".toByteArray()
        val proof = standardRawRsaNoPaddingProof(plaintext).joinToString("") { "%02X".format(it.toInt() and 0xff) }

        assertEquals(PROOF_VECTOR, proof)
    }

    @Test
    fun profile_featureCannotInjectIdentityCredentialsDeviceOrSignature() {
        val policy = KugouProfileReadAuthenticatedPolicy(clockMillis = { 1_700_000_000_123L })
        listOf(
            profileLogical(query = mapOf("userid" to "999")),
            profileLogical(query = mapOf("token" to "feature-token")),
            profileLogical(query = mapOf("mid" to "feature-mid")),
            profileLogical(query = mapOf("signature" to "feature-signature")),
            profileLogical(body = "{}"),
            profileLogical(endpoint = "https://gateway.kugou.com/v3/get_my_info"),
            profileLogical(endpoint = "/v3/other"),
            profileLogical(method = "GET"),
        ).forEach { assertRejected(policy, it) }
    }

    @Test
    fun rank_buildsExactSignedV3Wire_forBothAcceptedSelectors() {
        listOf(0, 1).forEach { listType ->
            val prepared = KugouListeningRankReadAuthenticatedPolicy(clockSeconds = { 1_700_000_000L })
                .prepare(rankLogical(listType), credential, device)
            val provider = prepared.request

            assertEquals("POST", provider.method)
            assertEquals("https", provider.url.scheme)
            assertEquals("listenservice.kugou.com", provider.url.host)
            assertEquals(443, provider.url.port)
            assertEquals("/v3/get_list", provider.url.encodedPath)
            assertEquals(
                setOf("dfid", "appid", "mid", "uuid", "clientver", "clienttime", "plat", "signature"),
                provider.url.queryParameterNames,
            )
            assertEquals("authority-dfid", provider.url.queryParameter("dfid"))
            assertEquals(KUGOU_APP_ID, provider.url.queryParameter("appid"))
            assertEquals("authority-mid", provider.url.queryParameter("mid"))
            assertEquals("authority-uuid", provider.url.queryParameter("uuid"))
            assertEquals(KUGOU_CLIENT_VERSION, provider.url.queryParameter("clientver"))
            assertEquals("1700000000", provider.url.queryParameter("clienttime"))
            assertEquals("1", provider.url.queryParameter("plat"))
            assertNull(provider.header("x-router"))
            assertNotNull(provider.tag(KugouNoAutomaticReplay::class.java))
            assertEquals("application/json; charset=utf-8", provider.body?.contentType().toString())

            val body = provider.bodyText()
            val unsigned = provider.url.queryParameterNames
                .filterNot { it == "signature" }
                .associateWith { requireNotNull(provider.url.queryParameter(it)) }
            assertEquals(standardAndroidSignature(unsigned, body), provider.url.queryParameter("signature"))

            val json = JsonParser.parseString(body).asJsonObject
            assertEquals(
                setOf("t_userid", "userid", "p", "area_code", "list_type", "cover", "concept"),
                json.keySet(),
            )
            assertEquals(42L, json["t_userid"].asLong)
            assertEquals(42L, json["userid"].asLong)
            assertEquals(PROOF_VECTOR, json["p"].asString)
            assertEquals(1, json["area_code"].asInt)
            assertEquals(listType, json["list_type"].asInt)
            assertEquals(2, json["cover"].asInt)
            assertEquals("1", json["concept"].asString)

            assertNull(provider.url.queryParameter("token"))
            assertNull(provider.url.queryParameter("key"))
            assertFalse(body.contains("credential-token"))
            assertFalse(body.contains("\"appid\""))
            assertFalse(body.contains("\"clientver\""))
            assertFalse(body.contains("\"mid\""))
            assertFalse(body.contains("\"clienttime\""))
            assertFalse(body.contains("\"key\""))
            assertFalse(body.contains("\"page\""))
            assertFalse(body.contains("\"pagesize\""))
            assertFalse(body.contains("\"count\""))
        }
    }

    @Test
    fun rank_rejectsInvalidSelectorAndAllFeatureOwnedAuthorityFields() {
        val policy = KugouListeningRankReadAuthenticatedPolicy(clockSeconds = { 1_700_000_000L })
        listOf(-1, 2, 99).forEach { listType -> assertRejected(policy, rankLogical(listType)) }
        listOf(
            rankLogical(0, query = mapOf("list_type" to "0", "userid" to "999")),
            rankLogical(0, query = mapOf("list_type" to "0", "token" to "feature-token")),
            rankLogical(0, query = mapOf("list_type" to "0", "uuid" to "feature-uuid")),
            rankLogical(0, body = "{}"),
            rankLogical(0, endpoint = "http://listenservice.kugou.com/v3/get_list"),
            rankLogical(0, endpoint = "https://example.invalid/v3/get_list"),
            rankLogical(0, endpoint = "https://listenservice.kugou.com/v3/other"),
            rankLogical(0, method = "GET"),
        ).forEach { assertRejected(policy, it) }
    }

    @Test
    fun productionRegistry_preservesProfileRankWhileRegisteringEvidenceCompleteAccountPurposes() {
        val keys = productionAuthenticatedRequestPolicies().keys.map(AuthenticatedRequestPurpose::value).toSet()

        assertEquals(
            setOf(
                "cloud-read",
                "cloud-source-resolve",
                "cloud-write-upload-auth",
                "cloud-write-upload-initiate",
                "cloud-write-upload-part",
                "cloud-write-upload-complete",
                "cloud-write-add-files",
                "cloud-write-delete",
                "profile-read",
                "listening-rank-read",
                "account-read",
                "purchased-read",
                "account-write-cloudlist-add-list",
                "account-write-cloudlist-add-songs",
                "account-write-cloudlist-delete-songs",
                "account-write-cloudlist-delete-list",
                "tracker-source",
                "audio-identity",
                "standard-download-privilege",
                "standard-mv-privilege-play",
                "standard-mv-privilege-download",
            ),
            keys,
        )
        assertTrue("account-read" in keys)
        assertTrue("account-write-cloudlist-add-list" in keys)
        assertTrue("account-write-cloudlist-add-songs" in keys)
        assertTrue("account-write-cloudlist-delete-songs" in keys)
        assertTrue("account-write-cloudlist-delete-list" in keys)
        assertFalse("arbitrary" in keys)
    }

    private fun profileLogical(
        endpoint: String = "/v3/get_my_info",
        method: String = "POST",
        query: Map<String, String> = emptyMap(),
        body: String? = null,
    ) = AuthenticatedRequest(
        backend = com.wenking.samoyedmusic.core.remote.KugouBackend.STANDARD,
        purpose = AuthenticatedRequestPurpose("profile-read"),
        endpoint = endpoint,
        method = method,
        query = query,
        body = body,
    )

    private fun rankLogical(
        listType: Int,
        query: Map<String, String> = mapOf("list_type" to listType.toString()),
        endpoint: String = "https://listenservice.kugou.com/v3/get_list",
        method: String = "POST",
        body: String? = null,
    ) = AuthenticatedRequest(
        backend = com.wenking.samoyedmusic.core.remote.KugouBackend.STANDARD,
        purpose = AuthenticatedRequestPurpose("listening-rank-read"),
        endpoint = endpoint,
        method = method,
        query = query,
        body = body,
    )

    private fun assertRejected(policy: KugouAuthenticatedRequestPolicy, request: AuthenticatedRequest) {
        try {
            policy.prepare(request, credential, device)
            fail("Expected fail-closed authenticated policy rejection")
        } catch (_: UnacceptedAuthProviderWireException) {
            // expected
        }
    }

    private fun okhttp3.Request.bodyText(): String = Buffer().also { buffer ->
        requireNotNull(body).writeTo(buffer)
    }.readUtf8()

    private companion object {
        const val PROOF_VECTOR = "8488C20B690C0E647963930CE1FFE4782796F7AAFD7AA6FBB151041A2A50E827B74A287A045C3E5C92CA6B349FAC0ED9A08D4418CD46DF64B34EEAB7CE5265C9928B308F6A8E59FEF97939D434C4C6DB8E9BBAAFEE7231432DADE508C33A1463C1285CCC6DD8599B570FA77B7914901394BF5F508EFE5628EC2B6730773D150A"
        const val PROFILE_BODY_VECTOR = "{\"visit_time\":1699913600,\"userid\":42,\"usertype\":1,\"p\":\"$PROOF_VECTOR\"}"
    }
}
