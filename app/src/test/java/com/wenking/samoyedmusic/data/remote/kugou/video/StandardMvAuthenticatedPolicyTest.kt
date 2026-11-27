package com.wenking.samoyedmusic.data.remote.kugou.video

import com.google.gson.JsonParser
import com.wenking.samoyedmusic.core.remote.KugouBackend
import com.wenking.samoyedmusic.data.remote.kugou.auth.*
import com.wenking.samoyedmusic.feature.account.auth.*
import okio.Buffer
import org.junit.Assert.*
import org.junit.Test

class StandardMvAuthenticatedPolicyTest {
    private val claim = StandardMvClaim("123", 2, "0123456789abcdef0123456789abcdef", StandardMvBehavior.PLAY, 10)
    private val credential = AccountCredentialEnvelope(AccountIdentity(AccountProvider.KUGOU, "42"), "synthetic-token", credentialVersion = 1)
    private val device = InstallDeviceIdentity("install", "seed", "test-mid", "test-uuid", "test-device", "test-dfid")
    private val policy get() = StandardMvAuthenticatedPolicy { 1700000000L }

    @Test fun exactProvenEndpointBodyContentTypeAndCanonicalSignatureInput() {
        val wire = policy.prepare(StandardMvPrivilegeContract.request(claim), credential, device).request
        assertEquals("https://goodsmstore.kugou.com/v1/get_video_privilege", wire.url.newBuilder().query(null).build().toString())
        assertEquals("POST", wire.method)
        assertEquals("application/x-www-form-urlencoded; charset=UTF-8", wire.body!!.contentType().toString())
        val body = Buffer().also { wire.body!!.writeTo(it) }.readUtf8()
        assertEquals("""{"appid":1005,"clientver":"20489","userid":42,"token":"synthetic-token","vip":65530,"behavior":"play","area_code":"1","relate":"1","resource":[{"id":123,"hash":"0123456789abcdef0123456789abcdef"}]}""", body)
        assertEquals(setOf("clienttime", "mid", "dfid", "uuid", "appid", "clientver", "token", "userid", "signature"), wire.url.queryParameterNames)
        assertEquals("1700000000", wire.url.queryParameter("clienttime"))
        assertEquals("test-mid", wire.url.queryParameter("mid"))
        assertEquals("test-uuid", wire.url.queryParameter("uuid"))
        assertEquals("test-dfid", wire.url.queryParameter("dfid"))
        assertEquals("42", wire.url.queryParameter("userid"))
        assertEquals("synthetic-token", wire.url.queryParameter("token"))
        // Independent vector checked by Python hashlib over literal sorted key=value + exact body.
        assertEquals(SYNTHETIC_PLAY_SIGNATURE, wire.url.queryParameter("signature"))
        assertNull(wire.header("x-router"))
        assertNotNull(wire.tag(KugouNoAutomaticReplay::class.java))
    }

    @Test fun bothPurposesAreRegisteredAndDownloadHasSeparateSignedBehavior() {
        val policies = productionAuthenticatedRequestPolicies()
        for (behavior in StandardMvBehavior.entries) {
            val logical = StandardMvPrivilegeContract.request(claim.copy(behavior = behavior))
            val wire = requireNotNull(policies[behavior.purpose]).prepare(logical, credential, device).request
            val body = Buffer().also { wire.body!!.writeTo(it) }.readUtf8()
            assertEquals(behavior.wireValue, JsonParser.parseString(body).asJsonObject["behavior"].asString)
        }
        val play = policy.prepare(StandardMvPrivilegeContract.request(claim), credential, device).request
        val download = policy.prepare(StandardMvPrivilegeContract.request(claim.copy(behavior = StandardMvBehavior.DOWNLOAD)), credential, device).request
        assertNotEquals(play.url.queryParameter("signature"), download.url.queryParameter("signature"))
    }

    @Test fun refusesUnverifiedOriginsPortsPathsQueriesAndCanonicalizationAliases() {
        val logical = StandardMvPrivilegeContract.request(claim)
        for (endpoint in listOf(
            "http://goodsmstore.kugou.com/v1/get_video_privilege",
            "https://goodsmstore.kugou.com.evil.test/v1/get_video_privilege",
            "https://goodsmstore.kugou.com:444/v1/get_video_privilege",
            "https://user@goodsmstore.kugou.com/v1/get_video_privilege",
            "https://gateway.kugou.com/v2/get_res_privilege/lite",
            "https://goodsmstore.kugou.com/v2/get_video_privilege",
            "https://goodsmstore.kugou.com/v1/get_video_privilege?token=x",
            "https://goodsmstore.kugou.com/v1/get_video_privilege#x",
            "https://goodsmstore.kugou.com/v1/a/../get_video_privilege",
        )) rejected { policy.prepare(logical.copy(endpoint = endpoint), credential, device) }
    }

    @Test fun rejectsCallerCredentialsAndExtraFieldsInsteadOfCreatingAuthenticatedTunnel() {
        val logical = StandardMvPrivilegeContract.request(claim)
        for (bad in listOf(
            logical.copy(method = "GET"), logical.copy(query = mapOf("token" to "caller-token")),
            logical.copy(body = logical.body!!.dropLast(1) + ",\"token\":\"caller-token\"}"),
            logical.copy(body = logical.body!!.replace("\"id\":123", "\"id\":\"123\"")),
            logical.copy(binaryBody = byteArrayOf(1)),
            logical.copy(purpose = AuthenticatedRequestPurpose("cloud-read")),
            logical.copy(backend = KugouBackend.LITE),
        )) rejected { policy.prepare(bad, credential, device) }
        rejected { policy.prepare(logical, credential.copy(protocolProfile = "synthetic-lite-profile"), device) }
        val withoutDfid = policy.prepare(logical, credential, device.copy(dfid = null)).request
        assertEquals("-", withoutDfid.url.queryParameter("dfid"))
        assertThrows(IllegalArgumentException::class.java) { device.copy(mid = "") }
    }

    private fun rejected(action: () -> Any) {
        try { action(); fail("Unverified authenticated wire was accepted") } catch (_: UnacceptedAuthProviderWireException) { }
    }

    companion object { private const val SYNTHETIC_PLAY_SIGNATURE = "9343e1356728f6129355120dee010380" }
}
