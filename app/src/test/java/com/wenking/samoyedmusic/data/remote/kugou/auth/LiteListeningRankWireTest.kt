package com.wenking.samoyedmusic.data.remote.kugou.auth

import com.google.gson.JsonParser
import com.wenking.samoyedmusic.core.remote.KugouBackend
import com.wenking.samoyedmusic.data.remote.kugou.KugouSigningProfile
import com.wenking.samoyedmusic.feature.account.auth.AccountCredentialEnvelope
import com.wenking.samoyedmusic.feature.account.auth.AccountIdentity
import com.wenking.samoyedmusic.feature.account.auth.AccountProvider
import com.wenking.samoyedmusic.feature.account.auth.InstallDeviceIdentity
import com.wenking.samoyedmusic.feature.account.rank.ListeningRankPeriod
import com.wenking.samoyedmusic.feature.account.rank.remote.KugouListeningRankProtocol
import okio.Buffer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LiteListeningRankWireTest {
    private val device = InstallDeviceIdentity(
        installationId = "fixture-install",
        providerSeed = "fixture-seed",
        mid = "281949768489412648962353822266799178366",
        uuid = "fixture-lite-uuid",
        deviceCode = "lite",
        dfid = "registered-lite-dfid",
    )
    private val credential = AccountCredentialEnvelope(
        accountIdentity = AccountIdentity(AccountProvider.KUGOU, "42"),
        token = "synthetic-not-a-real-token",
        protocolProfile = LITE_CREDENTIAL_PROFILE,
        credentialVersion = 7,
    )

    @Test
    fun officialLiteListeningRankWireUses3116_11590_1070AndExactSignedBody() {
        val factory = KugouLiteAuthRequestFactory(clockMillis = { 1_700_000_000_123L })
        val logical = KugouListeningRankProtocol.request(ListeningRankPeriod.RecentWeek, KugouBackend.LITE)
        val request = factory.listeningRankRead(logical, credential, device)
        val bodyBuffer = Buffer().also { request.body!!.writeTo(it) }
        val bodyText = bodyBuffer.readUtf8()
        val body = JsonParser.parseString(bodyText).asJsonObject

        assertEquals("https", request.url.scheme)
        assertEquals("listenservice.kugou.com", request.url.host)
        assertEquals("/v3/get_list", request.url.encodedPath)
        assertEquals("POST", request.method)
        assertEquals("3116", request.url.queryParameter("appid"))
        assertEquals("11590", request.url.queryParameter("clientver"))
        assertEquals("1070", request.url.queryParameter("plat"))
        assertEquals("0", body.get("list_type").asString)
        assertEquals("42", body.get("userid").asString)
        assertEquals("42", body.get("t_userid").asString)
        assertEquals("1", body.get("area_code").asString)
        assertEquals("2", body.get("cover").asString)
        assertEquals("1", body.get("concept").asString)
        val proof = body.get("p").asString
        assertEquals(256, proof.length)
        assertTrue(proof.matches(Regex("[0-9A-F]{256}")))

        val signedQuery = request.url.queryParameterNames
            .filterNot { it == "signature" }
            .associateWith { requireNotNull(request.url.queryParameter(it)) }
        assertEquals(
            KugouSigningProfile.LITE_ANDROID.sign(signedQuery, bodyText),
            request.url.queryParameter("signature"),
        )
        assertNotNull(request.tag(KugouNoAutomaticReplay::class.java))
        assertEquals(
            1_048_576L,
            request.tag(KugouAuthResponseLimit::class.java)?.maximumBytes,
        )
        assertFalse(request.url.queryParameterNames.contains("token"))
        assertEquals(null, request.header("X-Router"))
        assertEquals(null, request.header("KG-TID"))
    }

    @Test
    fun bothPeriodsRemainSemanticOnlyAndStandardRequestStaysStandard() {
        val week = KugouListeningRankProtocol.request(ListeningRankPeriod.RecentWeek, KugouBackend.LITE)
        val all = KugouListeningRankProtocol.request(ListeningRankPeriod.Cumulative, KugouBackend.LITE)
        val standard = KugouListeningRankProtocol.request(ListeningRankPeriod.RecentWeek)
        assertEquals(mapOf("list_type" to "0"), week.query)
        assertEquals(mapOf("list_type" to "1"), all.query)
        assertEquals(KugouBackend.LITE, week.backend)
        assertEquals(KugouBackend.STANDARD, standard.backend)
        assertEquals("https://listenservice.kugou.com/v3/get_list", standard.endpoint)
    }
}
