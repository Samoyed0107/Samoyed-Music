package com.wenking.samoyedmusic.data.remote.kugou.auth

import com.google.gson.JsonParser
import com.wenking.samoyedmusic.feature.account.auth.AccountCredentialEnvelope
import com.wenking.samoyedmusic.feature.account.auth.AccountIdentity
import com.wenking.samoyedmusic.feature.account.auth.AccountProvider
import com.wenking.samoyedmusic.feature.account.auth.InstallDeviceIdentity
import com.wenking.samoyedmusic.feature.cloud.provider.remote.KugouLiteCloudReadRequestFactory
import java.nio.charset.StandardCharsets
import okio.Buffer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class KugouLiteCloudReadAuthenticatedPolicyTest {
    private val device = InstallDeviceIdentity("lite-cloud-install", "lite-cloud-seed", "lite-cloud-mid", "lite-cloud-uuid", "lite-device-code", "lite-cloud-dfid")
    private val liteCredential = AccountCredentialEnvelope(
        accountIdentity = AccountIdentity(AccountProvider.KUGOU, "42"),
        token = "synthetic-lite-cloud-token",
        protocolProfile = LITE_CREDENTIAL_PROFILE,
        credentialVersion = 3,
    )

    @Test
    fun liteCloudPolicyUsesConceptAppClientEncryptedBodyAndCredentialProof() {
        assertEquals(
            "MIGfMA0GCSqGSIb3DQEBAQUAA4GNADCBiQKBgQDECi0Np2UR87scwrvTr72L6oO01rBbbBPriSDFPxr3Z5syug0O24QyQO8bg27+0+4kBzTBTBOZ/WWU0WryL1JSXRTXLgFVxtzIY41Pe7lPOgsfTCn5kZcvKhYKJesKnnJDNr5/abvTGf+rHG3YRwsCHcQ08/q6ifSioBszvb3QiwIDAQAB",
            LITE_RSA_PUBLIC_KEY_BASE64,
        )
        val policy = KugouLiteCloudReadAuthenticatedPolicy(clockSeconds = { 1_700_000_000L }, seedProvider = { "abcdef" })
        val prepared = policy.prepare(KugouLiteCloudReadRequestFactory().page(3, 30), liteCredential, device)
        val request = prepared.request
        assertEquals("https", request.url.scheme)
        assertEquals("mcloudservice.kugou.com", request.url.host)
        assertEquals("/v1/get_list", request.url.encodedPath)
        assertEquals("3116", request.url.queryParameter("appid"))
        assertEquals("11590", request.url.queryParameter("clientver"))
        assertEquals("1700000000", request.url.queryParameter("clienttime"))
        assertEquals(device.mid, request.url.queryParameter("mid"))
        assertEquals(
            1_048_576L,
            request.tag(KugouAuthResponseLimit::class.java)?.maximumBytes,
        )
        assertTrue(requireNotNull(request.url.queryParameter("p")).matches(Regex("[0-9A-F]{256}")))
        assertEquals("788a671d7cde3604665564fc00edfd60", request.url.queryParameter("key"))
        assertFalse(request.url.toString().contains(liteCredential.token))
        val encrypted = Buffer().also { requireNotNull(request.body).writeTo(it) }.readByteArray()
        val decrypted = standardCloudAesDecrypt(encrypted, "abcdef")
        val body = JsonParser.parseString(String(requireNotNull(decrypted), StandardCharsets.UTF_8)).asJsonObject
        assertEquals(3, body["page"].asInt)
        assertEquals(30, body["pagesize"].asInt)
        assertEquals(1, body["getkmr"].asInt)
    }

    @Test
    fun liteCloudPolicyRejectsStandardProfileBeforeWirePreparation() {
        val standardCredential = liteCredential.copy(protocolProfile = AuthPlatformProfile.repositoryStandardEvidenceBacked().id)
        val policy = KugouLiteCloudReadAuthenticatedPolicy(clockSeconds = { 1_700_000_000L }, seedProvider = { "abcdef" })
        assertThrows(UnacceptedAuthProviderWireException::class.java) {
            policy.prepare(KugouLiteCloudReadRequestFactory().page(1, 30), standardCredential, device)
        }
    }

    @Test
    fun liteCloudPolicyRejectsProtectedFieldAndQueryInjection() {
        val policy = KugouLiteCloudReadAuthenticatedPolicy(
            clockSeconds = { 1_700_000_000L },
            seedProvider = { "abcdef" },
        )
        val base = KugouLiteCloudReadRequestFactory().page(1, 30)

        assertThrows(UnacceptedAuthProviderWireException::class.java) {
            policy.prepare(
                base.copy(body = """{"page":1,"pagesize":30,"getkmr":1,"userid":42}"""),
                liteCredential,
                device,
            )
        }
        assertThrows(UnacceptedAuthProviderWireException::class.java) {
            policy.prepare(
                base.copy(query = mapOf("token" to "injected")),
                liteCredential,
                device,
            )
        }
    }
}
