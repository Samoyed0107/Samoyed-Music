package com.wenking.samoyedmusic.data.remote.kugou.auth

import com.google.gson.JsonParser
import com.wenking.samoyedmusic.data.remote.kugou.KugouRequestProfiles
import com.wenking.samoyedmusic.feature.account.auth.AccountCredentialEnvelope
import com.wenking.samoyedmusic.feature.account.auth.AccountIdentity
import com.wenking.samoyedmusic.feature.account.auth.AccountProvider
import com.wenking.samoyedmusic.feature.account.auth.InstallDeviceIdentity
import com.wenking.samoyedmusic.feature.account.write.remote.AccountWriteRenameContext
import com.wenking.samoyedmusic.feature.account.write.remote.KugouAccountWriteRequestFactory
import java.nio.charset.StandardCharsets
import okio.Buffer
import okio.ByteString.Companion.decodeBase64
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class KugouAccountModifyListAuthenticatedPolicyTest {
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
    fun renamePolicy_buildsOfficialV4AuthWire_andNeverEnablesAutomaticReplay() {
        val logical = KugouAccountWriteRequestFactory().renamePlaylist(renameContext())
        val prepared = KugouAccountModifyListAuthenticatedPolicy(
            clockSeconds = { 1_700_000_000L },
            seedProvider = { "aB3dE9" },
        ).prepare(logical, credential, device)
        val provider = prepared.request

        assertEquals("POST", provider.method)
        assertEquals("https", provider.url.scheme)
        assertEquals("gateway.kugou.com", provider.url.host)
        assertEquals("/cloudlist.service/v4/modify_list", provider.url.encodedPath)
        assertNotNull(provider.tag(KugouNoAutomaticReplay::class.java))
        assertTrue(requireNotNull(provider.body).isOneShot())

        val unsigned = provider.url.queryParameterNames
            .filterNot { it == "signature" }
            .associateWith { name -> requireNotNull(provider.url.queryParameter(name)) }
        assertEquals(setOf("appid", "clientver", "mid", "clienttime", "dfid"), unsigned.keys)
        assertEquals("1005", unsigned["appid"])
        assertEquals("20809", unsigned["clientver"])
        assertEquals("authority-mid", unsigned["mid"])
        assertEquals("authority-dfid", unsigned["dfid"])
        assertNull(provider.url.queryParameter("uuid"))
        assertNull(provider.url.queryParameter("token"))

        val body = JsonParser.parseString(provider.bodyText()).asJsonObject
        assertEquals(
            setOf(
                "total_ver", "listid", "type", "name", "sort",
                "is_pri", "is_mutual", "support_pub", "tags", "intro",
                "userid", "enckey", "encstr",
            ),
            body.keySet(),
        )
        assertEquals(42L, body["userid"].asLong)
        assertFalse(body.has("token"))
        assertTrue(body["enckey"].asString.matches(Regex("[0-9A-F]{256}")))
        val encrypted = requireNotNull(body["encstr"].asString.decodeBase64()).toByteArray()
        val plaintext = String(
            requireNotNull(standardV4ModifyListAesDecrypt(encrypted, "aB3dE9")),
            StandardCharsets.UTF_8,
        )
        assertEquals("""{"token":"credential-token"}""", plaintext)
        assertEquals(
            KugouRequestProfiles.STANDARD_ACCOUNT_WRITE_1005_20809.sign(unsigned, provider.bodyText()),
            provider.url.queryParameter("signature"),
        )
    }

    @Test
    fun renamePolicy_rejectsWrongPurposeRouteInjectedAuthorityAndInvalidSeed() {
        val logical = KugouAccountWriteRequestFactory().renamePlaylist(renameContext())
        val policy = KugouAccountModifyListAuthenticatedPolicy(
            clockSeconds = { 1_700_000_000L },
            seedProvider = { "aB3dE9" },
        )
        listOf(
            logical.copy(endpoint = "/cloudlist.service/v1/modify_list"),
            logical.copy(method = "GET"),
            logical.copy(query = mapOf("token" to "feature-owned")),
            logical.copy(body = requireNotNull(logical.body).dropLast(1) + ""","token":"feature-owned"}"""),
        ).forEach { request ->
            try {
                policy.prepare(request, credential, device)
                fail("Expected fail-closed V4 Rename policy rejection")
            } catch (_: UnacceptedAuthProviderWireException) {
                // expected
            }
        }

        try {
            KugouAccountModifyListAuthenticatedPolicy(seedProvider = { "abcdefg" })
                .prepare(logical, credential, device)
            fail("Expected invalid V4 seed rejection")
        } catch (_: UnacceptedAuthProviderWireException) {
            // expected
        }
    }

    @Test
    fun productionRegistry_containsDedicatedRenamePurpose() {
        val policies = productionAuthenticatedRequestPolicies()
        assertTrue(policies.containsKey(com.wenking.samoyedmusic.feature.account.write.remote.ACCOUNT_WRITE_RENAME_PLAYLIST_PURPOSE))
        assertTrue(
            policies[com.wenking.samoyedmusic.feature.account.write.remote.ACCOUNT_WRITE_RENAME_PLAYLIST_PURPOSE]
                is KugouAccountModifyListAuthenticatedPolicy,
        )
    }

    private fun renameContext() = AccountWriteRenameContext(
        providerListId = 3003,
        totalVersion = 43,
        providerType = 0,
        newName = "Name B",
        sort = 7,
        tags = "经典,流行",
        intro = "  keep whitespace  ",
        isPrivate = true,
        isMutual = false,
    )

    private fun okhttp3.Request.bodyText(): String = Buffer().also { buffer ->
        requireNotNull(body).writeTo(buffer)
    }.readUtf8()
}
