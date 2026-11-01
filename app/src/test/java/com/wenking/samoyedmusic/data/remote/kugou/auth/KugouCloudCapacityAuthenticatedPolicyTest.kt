package com.wenking.samoyedmusic.data.remote.kugou.auth

import com.google.gson.JsonParser
import com.wenking.samoyedmusic.feature.account.auth.AccountCredentialEnvelope
import com.wenking.samoyedmusic.feature.account.auth.AccountIdentity
import com.wenking.samoyedmusic.feature.account.auth.AccountProvider
import com.wenking.samoyedmusic.feature.account.auth.InstallDeviceIdentity
import com.wenking.samoyedmusic.feature.cloud.provider.remote.CLOUD_CAPACITY_PURPOSE
import com.wenking.samoyedmusic.feature.cloud.provider.remote.KugouLiteCloudCapacityRequestFactory
import com.wenking.samoyedmusic.feature.cloud.provider.remote.KugouStandardCloudCapacityRequestFactory
import java.nio.charset.StandardCharsets
import okio.Buffer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class KugouCloudCapacityAuthenticatedPolicyTest {
    private val device = InstallDeviceIdentity(
        "capacity-install",
        "capacity-seed",
        "capacity-mid",
        "capacity-uuid",
        "android-test",
        "capacity-dfid",
    )

    @Test
    fun standardCapacityPolicyEncryptsExactGetVersionContractAndIsRegistered() {
        val credential = AccountCredentialEnvelope(
            accountIdentity = AccountIdentity(AccountProvider.KUGOU, "42"),
            token = "standard-capacity-token",
            credentialVersion = 1,
        )
        val policy = KugouCloudCapacityAuthenticatedPolicy(
            clockSeconds = { 1_700_000_000L },
            seedProvider = { "abcdef" },
        )
        val prepared = policy.prepare(
            KugouStandardCloudCapacityRequestFactory().request(17),
            credential,
            device,
        )
        val request = prepared.request
        assertEquals("/v1/get_version", request.url.encodedPath)
        assertEquals("https", request.url.scheme)
        assertEquals("mcloudservice.kugou.com", request.url.host)
        assertEquals(1_048_576L, request.tag(KugouAuthResponseLimit::class.java)?.maximumBytes)
        val encrypted = Buffer().also { requireNotNull(request.body).writeTo(it) }.readByteArray()
        val body = JsonParser.parseString(
            String(requireNotNull(standardCloudAesDecrypt(encrypted, "abcdef")), StandardCharsets.UTF_8),
        ).asJsonObject
        assertEquals(setOf("list_ver", "get_vip_type"), body.keySet())
        assertEquals(17, body["list_ver"].asInt)
        assertEquals(2, body["get_vip_type"].asInt)
        assertTrue(productionAuthenticatedRequestPolicies().containsKey(CLOUD_CAPACITY_PURPOSE))
    }

    @Test
    fun liteCapacityPolicyPreservesLiteRsaSigningAndOnlyEncryptsListVersion() {
        val credential = AccountCredentialEnvelope(
            accountIdentity = AccountIdentity(AccountProvider.KUGOU, "42"),
            token = "lite-capacity-token",
            protocolProfile = LITE_CREDENTIAL_PROFILE,
            credentialVersion = 1,
        )
        val policy = KugouLiteCloudCapacityAuthenticatedPolicy(
            clockSeconds = { 1_700_000_000L },
            seedProvider = { "abcdef" },
        )
        val prepared = policy.prepare(
            KugouLiteCloudCapacityRequestFactory().request(9),
            credential,
            device,
        )
        val request = prepared.request
        assertEquals("/v1/get_version", request.url.encodedPath)
        assertEquals("3116", request.url.queryParameter("appid"))
        assertEquals("11590", request.url.queryParameter("clientver"))
        assertEquals("1700000000", request.url.queryParameter("clienttime"))
        assertEquals("788a671d7cde3604665564fc00edfd60", request.url.queryParameter("key"))
        assertTrue(requireNotNull(request.url.queryParameter("p")).matches(Regex("[0-9A-F]{256}")))
        assertFalse(request.url.toString().contains(credential.token))
        val encrypted = Buffer().also { requireNotNull(request.body).writeTo(it) }.readByteArray()
        val body = JsonParser.parseString(
            String(requireNotNull(standardCloudAesDecrypt(encrypted, "abcdef")), StandardCharsets.UTF_8),
        ).asJsonObject
        assertEquals(setOf("list_ver"), body.keySet())
        assertEquals(9, body["list_ver"].asInt)
    }

    @Test
    fun capacityPoliciesRejectCrossProfileAndLogicalFieldInjection() {
        val liteCredential = AccountCredentialEnvelope(
            accountIdentity = AccountIdentity(AccountProvider.KUGOU, "42"),
            token = "lite-capacity-token",
            protocolProfile = LITE_CREDENTIAL_PROFILE,
            credentialVersion = 1,
        )
        val standardCredential = liteCredential.copy(
            protocolProfile = AuthPlatformProfile.repositoryStandardEvidenceBacked().id,
        )
        val litePolicy = KugouLiteCloudCapacityAuthenticatedPolicy(
            clockSeconds = { 1_700_000_000L },
            seedProvider = { "abcdef" },
        )
        val base = KugouLiteCloudCapacityRequestFactory().request(0)
        assertThrows(UnacceptedAuthProviderWireException::class.java) {
            litePolicy.prepare(base, standardCredential, device)
        }
        assertThrows(UnacceptedAuthProviderWireException::class.java) {
            litePolicy.prepare(base.copy(body = """{"list_ver":0,"userid":42}"""), liteCredential, device)
        }
        assertNotNull(liteCredential.protocolProfile)
    }
}
