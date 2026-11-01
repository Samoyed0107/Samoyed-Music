package com.wenking.samoyedmusic.data.remote.kugou.auth

import com.google.gson.JsonParser
import com.wenking.samoyedmusic.core.remote.KugouBackend
import com.wenking.samoyedmusic.feature.account.auth.AccountCredentialEnvelope
import com.wenking.samoyedmusic.feature.account.auth.AccountIdentity
import com.wenking.samoyedmusic.feature.account.auth.AccountProvider
import com.wenking.samoyedmusic.feature.account.auth.InstallDeviceIdentity
import com.wenking.samoyedmusic.feature.account.purchased.KugouPurchasedReadRequestFactory
import com.wenking.samoyedmusic.feature.account.purchased.PURCHASED_READ_PURPOSE
import okio.Buffer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class KugouPurchasedReadAuthenticatedPolicyTest {
    private val device = InstallDeviceIdentity(
        installationId = "purchased-install",
        providerSeed = "purchased-seed",
        mid = "0123456789abcdef0123456789abcdef",
        uuid = "abcdef0123456789abcdef0123456789",
        deviceCode = "android-test",
        dfid = "purchased-dfid",
    )
    private val standardCredential = AccountCredentialEnvelope(
        accountIdentity = AccountIdentity(AccountProvider.KUGOU, "42"),
        token = "standard-purchased-token",
        credentialVersion = 1,
    )
    private val liteCredential = AccountCredentialEnvelope(
        accountIdentity = AccountIdentity(AccountProvider.KUGOU, "42"),
        token = "lite-purchased-token",
        protocolProfile = LITE_CREDENTIAL_PROFILE,
        credentialVersion = 1,
    )
    private val logical = KugouPurchasedReadRequestFactory()

    @Test
    fun standardAndLitePurchasedSongsUseDistinctBackendAuthorityAndExactSignedBodies() {
        val standard = KugouPurchasedReadAuthenticatedPolicy(clockSeconds = { 1_700_000_000L })
            .prepare(logical.songs(2, 50, KugouBackend.STANDARD), standardCredential, device)
            .request
        val lite = KugouLiteAuthRequestFactory(clockMillis = { 1_700_000_000_000L })
            .purchasedRead(logical.songs(2, 50, KugouBackend.LITE), liteCredential, device)

        assertEquals("gateway.kugou.com", standard.url.host)
        assertEquals("gateway.kugou.com", lite.url.host)
        assertEquals("/openapi/copyright/v1/audio/get_goods", standard.url.encodedPath)
        assertEquals(standard.url.encodedPath, lite.url.encodedPath)
        assertEquals(null, standard.header("x-router"))
        assertEquals(null, lite.header("x-router"))
        assertEquals("480", standard.header("KG-TID"))
        assertEquals("480", lite.header("KG-TID"))

        assertEquals("1005", standard.url.queryParameter("appid"))
        assertEquals("20489", standard.url.queryParameter("clientver"))
        assertEquals(standardCredential.token, standard.url.queryParameter("token"))
        assertEquals("42", standard.url.queryParameter("userid"))
        assertEquals("3116", lite.url.queryParameter("appid"))
        assertEquals("11590", lite.url.queryParameter("clientver"))
        assertEquals(liteCredential.token, lite.url.queryParameter("token"))
        assertEquals("42", lite.url.queryParameter("userid"))
        assertNotEquals(standard.url.queryParameter("signature"), lite.url.queryParameter("signature"))

        val standardBodyText = standard.bodyText()
        val liteBodyText = lite.bodyText()
        val standardBody = JsonParser.parseString(standardBodyText).asJsonObject
        val liteBody = JsonParser.parseString(liteBodyText).asJsonObject
        assertEquals(1005, standardBody["appid"].asInt)
        assertEquals(3116, liteBody["appid"].asInt)
        listOf(standardBody, liteBody).forEach { body ->
            assertEquals(2, body["page"].asInt)
            assertEquals(50, body["pagesize"].asInt)
            assertEquals(1, body["need_audio_info"].asInt)
            assertEquals("1", body["area_code"].asString)
            assertEquals(0, body["deleted"].asInt)
        }
        assertEquals(
            com.wenking.samoyedmusic.data.remote.kugou.KugouSigningProfile.STANDARD_ANDROID.sign(
                standard.url.queryParameterNames
                    .filterNot { it == "signature" }
                    .associateWith { requireNotNull(standard.url.queryParameter(it)) },
                standardBodyText,
            ),
            standard.url.queryParameter("signature"),
        )
        assertEquals(
            com.wenking.samoyedmusic.data.remote.kugou.KugouSigningProfile.LITE_ANDROID.sign(
                lite.url.queryParameterNames
                    .filterNot { it == "signature" }
                    .associateWith { requireNotNull(lite.url.queryParameter(it)) },
                liteBodyText,
            ),
            lite.url.queryParameter("signature"),
        )
    }

    @Test
    fun albumsOmitSongOnlyFieldsAndProductionRegistryExposesPurchasedRead() {
        val standard = KugouPurchasedReadAuthenticatedPolicy(clockSeconds = { 1_700_000_000L })
            .prepare(logical.albums(1, 15, KugouBackend.STANDARD), standardCredential, device)
            .request
        val lite = KugouLiteAuthRequestFactory(clockMillis = { 1_700_000_000_000L })
            .purchasedRead(logical.albums(1, 15, KugouBackend.LITE), liteCredential, device)
        val body = JsonParser.parseString(standard.bodyText()).asJsonObject
        assertEquals("/openapi/v1/copyright/get_album_goods", standard.url.encodedPath)
        assertEquals(standard.url.encodedPath, lite.url.encodedPath)
        assertEquals("508", standard.header("KG-TID"))
        assertEquals("508", lite.header("KG-TID"))
        assertFalse(body.has("need_audio_info"))
        assertFalse(body.has("area_code"))
        assertTrue(productionAuthenticatedRequestPolicies().containsKey(PURCHASED_READ_PURPOSE))
    }

    @Test
    fun contradictoryBackendOrCredentialCannotCrossPurchasedNamespace() {
        val standardPolicy = KugouPurchasedReadAuthenticatedPolicy(clockSeconds = { 1_700_000_000L })
        assertThrows(UnacceptedAuthProviderWireException::class.java) {
            standardPolicy.prepare(
                logical.songs(1, 50, KugouBackend.LITE),
                standardCredential,
                device,
            )
        }
        assertThrows(IllegalArgumentException::class.java) {
            KugouLiteAuthRequestFactory(clockMillis = { 1_700_000_000_000L }).purchasedRead(
                logical.songs(1, 50, KugouBackend.STANDARD),
                liteCredential,
                device,
            )
        }
        assertThrows(IllegalArgumentException::class.java) {
            KugouLiteAuthRequestFactory(clockMillis = { 1_700_000_000_000L }).purchasedRead(
                logical.songs(1, 50, KugouBackend.LITE),
                standardCredential,
                device,
            )
        }
    }

    @Test
    fun providerWireNeverChangesLogicalRequestAuthority() {
        val request = logical.songs(1, 50, KugouBackend.STANDARD)
        assertTrue(request.query.isEmpty())
        assertFalse(request.body.orEmpty().contains("token", ignoreCase = true))
        assertFalse(request.body.orEmpty().contains("userid", ignoreCase = true))
        val provider = productionAuthenticatedRequestPolicies().getValue(PURCHASED_READ_PURPOSE)
            .prepare(request, standardCredential, device)
            .request
        assertNotNull(provider.url.queryParameter("signature"))
        assertEquals(standardCredential.token, provider.url.queryParameter("token"))
    }

    private fun okhttp3.Request.bodyText(): String =
        Buffer().also { requireNotNull(body).writeTo(it) }.readUtf8()
}
