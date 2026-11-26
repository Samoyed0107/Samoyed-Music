package com.wenking.samoyedmusic.data.remote.kugou.auth

import com.google.gson.JsonParser
import com.sun.net.httpserver.HttpServer
import com.wenking.samoyedmusic.core.remote.KugouBackend
import com.wenking.samoyedmusic.data.remote.kugou.KugouRequestProfiles
import com.wenking.samoyedmusic.feature.account.artist.ARTIST_FOLLOW_EXACT_READ_PURPOSE
import com.wenking.samoyedmusic.feature.account.artist.ARTIST_FOLLOW_INFO_ENDPOINT
import com.wenking.samoyedmusic.feature.account.artist.ARTIST_FOLLOW_LIST_ENDPOINT
import com.wenking.samoyedmusic.feature.account.artist.ARTIST_FOLLOW_LIST_READ_PURPOSE
import com.wenking.samoyedmusic.feature.account.artist.ARTIST_FOLLOW_SINGER_ENDPOINT
import com.wenking.samoyedmusic.feature.account.artist.ARTIST_FOLLOW_SINGER_PURPOSE
import com.wenking.samoyedmusic.feature.account.artist.ARTIST_UNFOLLOW_SINGER_ENDPOINT
import com.wenking.samoyedmusic.feature.account.artist.ARTIST_UNFOLLOW_SINGER_PURPOSE
import com.wenking.samoyedmusic.feature.account.auth.AccountCredentialEnvelope
import com.wenking.samoyedmusic.feature.account.auth.AccountIdentity
import com.wenking.samoyedmusic.feature.account.auth.AccountProvider
import com.wenking.samoyedmusic.feature.account.auth.AuthenticatedRequest
import com.wenking.samoyedmusic.feature.account.auth.InstallDeviceIdentity
import java.net.InetSocketAddress
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okio.Buffer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class KugouArtistFollowAuthenticatedPolicyTest {
    @Test
    fun exactMutationRsaAuthority_isBackendSpecificPkcs1() {
        assertEquals(
            ArtistExactRsaAuthority.StandardPkcs1,
            artistExactRsaAuthority(KugouRequestProfiles.STANDARD_MAIN_1005_20489),
        )
        assertEquals(
            ArtistExactRsaAuthority.LitePkcs1,
            artistExactRsaAuthority(KugouRequestProfiles.ACCEPTED_RECOGNITION_LITE_3116_11440),
        )
    }

    private val credential = AccountCredentialEnvelope(
        accountIdentity = AccountIdentity(AccountProvider.KUGOU, "42"),
        token = "artist-secret-token",
        protocolProfile = AuthPlatformProfile.repositoryStandardEvidenceBacked().id,
        credentialVersion = 1,
    )
    private val device = InstallDeviceIdentity(
        installationId = "artist-install",
        providerSeed = "artist-seed",
        mid = "artist-mid",
        uuid = "artist-uuid",
        dfid = "artist-dfid",
        deviceCode = "android",
    )

    @Test
    fun liteArtistPoliciesAreProductionRoutedUseLiteSignerAndRejectStandardCredential() {
        val policies = productionLiteArtistFollowPolicies()
        val expected = setOf(
            ARTIST_FOLLOW_EXACT_READ_PURPOSE, ARTIST_FOLLOW_LIST_READ_PURPOSE,
            ARTIST_FOLLOW_SINGER_PURPOSE, ARTIST_UNFOLLOW_SINGER_PURPOSE,
        )
        assertEquals(expected, policies.keys)
        assertTrue(policies.values.all { it.backend == KugouBackend.LITE })
        val liteCredential = credential.copy(protocolProfile = LITE_CREDENTIAL_PROFILE)
        val exact = KugouArtistLiteExactPolicy(
            clockSeconds = { 1_700_000_000L }, tempKeyProvider = { "abcdefghijklmnop" },
        ).prepare(
            logical(ARTIST_FOLLOW_EXACT_READ_PURPOSE, ARTIST_FOLLOW_INFO_ENDPOINT).copy(backend = KugouBackend.LITE),
            liteCredential, device,
        ).request
        val follow = KugouArtistLiteMutationPolicy(
            follow = true, clockSeconds = { 1_700_000_000L },
            tempKeyProvider = { "abcdefghijklmnop" },
        ).prepare(
            logical(ARTIST_FOLLOW_SINGER_PURPOSE, ARTIST_FOLLOW_SINGER_ENDPOINT).copy(backend = KugouBackend.LITE),
            liteCredential, device,
        ).request
        val unfollow = KugouArtistLiteMutationPolicy(
            follow = false, clockSeconds = { 1_700_000_000L },
            tempKeyProvider = { "abcdefghijklmnop" },
        ).prepare(
            logical(ARTIST_UNFOLLOW_SINGER_PURPOSE, ARTIST_UNFOLLOW_SINGER_ENDPOINT).copy(backend = KugouBackend.LITE),
            liteCredential, device,
        ).request
        val list = KugouArtistLiteListPolicy(clockSeconds = { 1_700_000_000L }).prepare(
            AuthenticatedRequest(
                backend = KugouBackend.LITE,
                purpose = ARTIST_FOLLOW_LIST_READ_PURPOSE,
                endpoint = ARTIST_FOLLOW_LIST_ENDPOINT,
                method = "POST",
                body = """{"page":1,"page_size":30}""",
            ),
            liteCredential, device,
        ).request
        for (request in listOf(exact, follow, unfollow, list)) {
            assertEquals("3116", request.url.queryParameter("appid"))
            assertEquals("11440", request.url.queryParameter("clientver"))
            val unsigned = request.url.queryParameterNames
                .filterNot { it == "signature" }
                .associateWith { requireNotNull(request.url.queryParameter(it)) }
            assertEquals(
                KugouRequestProfiles.ACCEPTED_RECOGNITION_LITE_3116_11440.sign(unsigned, request.bodyText()),
                request.url.queryParameter("signature"),
            )
            assertFalse(request.bodyText().contains("artist-secret-token"))
        }
        assertTrue(requireNotNull(follow.body).isOneShot())
        assertNotNull(follow.tag(KugouNoAutomaticReplay::class.java))
        assertTrue(requireNotNull(unfollow.body).isOneShot())
        assertNotNull(unfollow.tag(KugouNoAutomaticReplay::class.java))
        expectRejected {
            KugouArtistLiteMutationPolicy(
                follow = true, clockSeconds = { 1_700_000_000L },
                tempKeyProvider = { "abcdefghijklmnop" },
            ).prepare(
                logical(ARTIST_FOLLOW_SINGER_PURPOSE, ARTIST_FOLLOW_SINGER_ENDPOINT).copy(backend = KugouBackend.LITE),
                credential, device,
            )
        }
    }

    @Test
    fun liteUnfollowRequestConstructionAllowsPlaceholderDfidWithoutClaimingProviderAcceptance() {
        val liteCredential = credential.copy(protocolProfile = LITE_CREDENTIAL_PROFILE)
        val request = KugouArtistLiteMutationPolicy(
            follow = false,
            clockSeconds = { 1_700_000_000L },
            tempKeyProvider = { "abcdefghijklmnop" },
        ).prepare(
            logical(
                ARTIST_UNFOLLOW_SINGER_PURPOSE,
                ARTIST_UNFOLLOW_SINGER_ENDPOINT,
            ).copy(backend = KugouBackend.LITE),
            liteCredential,
            device.copy(dfid = null),
        ).request

        assertEquals("-", request.url.queryParameter("dfid"))
        assertEquals(ARTIST_UNFOLLOW_SINGER_ENDPOINT, request.url.encodedPath)
    }

    @Test
    fun liteFollowList_usesConceptRsaKey_andNoExtraUnprovenPageWireFields() {
        val liteCredential = credential.copy(protocolProfile = LITE_CREDENTIAL_PROFILE)
        val wire = KugouArtistLiteListPolicy(clockSeconds = { 1_700_000_000L }).prepare(
            AuthenticatedRequest(
                backend = KugouBackend.LITE,
                purpose = ARTIST_FOLLOW_LIST_READ_PURPOSE,
                endpoint = ARTIST_FOLLOW_LIST_ENDPOINT,
                method = "POST",
                body = """{"page":1,"page_size":30}""",
            ),
            liteCredential, device,
        ).request
        val body = JsonParser.parseString(wire.bodyText()).asJsonObject
        assertFalse(body.has("page"))
        assertFalse(body.has("page_size"))
        val plaintext = com.google.gson.JsonObject().apply {
            addProperty("clienttime", 1_700_000_000L)
            addProperty("token", liteCredential.token)
        }.toString().toByteArray(Charsets.UTF_8)
        val liteProof = liteRawRsaNoPaddingProof(plaintext)
            .joinToString("") { "%02X".format(it.toInt() and 0xff) }
        val standardProof = standardRawRsaNoPaddingProof(plaintext)
            .joinToString("") { "%02X".format(it.toInt() and 0xff) }
        assertEquals(liteProof, body.get("p").asString)
        assertFalse(liteProof == standardProof)
        assertEquals("3116", wire.url.queryParameter("appid"))
    }

    @Test
    fun exactFollowAndUnfollow_areDistinctStandardCredentialOwnedPolicies() {
        val exact = KugouArtistFollowInfoAuthenticatedPolicy(
            clockSeconds = { 1_700_000_000L },
            tempKeyProvider = { "abcdefghijklmnop" },
        ).prepare(logical(ARTIST_FOLLOW_EXACT_READ_PURPOSE, ARTIST_FOLLOW_INFO_ENDPOINT), credential, device).request
        val follow = KugouArtistFollowSingerAuthenticatedPolicy(
            clockSeconds = { 1_700_000_000L },
            tempKeyProvider = { "abcdefghijklmnop" },
        ).prepare(logical(ARTIST_FOLLOW_SINGER_PURPOSE, ARTIST_FOLLOW_SINGER_ENDPOINT), credential, device).request
        val unfollow = KugouArtistUnfollowSingerAuthenticatedPolicy(
            clockSeconds = { 1_700_000_000L },
            tempKeyProvider = { "abcdefghijklmnop" },
        ).prepare(logical(ARTIST_UNFOLLOW_SINGER_PURPOSE, ARTIST_UNFOLLOW_SINGER_ENDPOINT), credential, device).request

        assertStandard(exact, ARTIST_FOLLOW_INFO_ENDPOINT, mutation = false)
        assertStandard(follow, ARTIST_FOLLOW_SINGER_ENDPOINT, mutation = true)
        assertStandard(unfollow, ARTIST_UNFOLLOW_SINGER_ENDPOINT, mutation = true)
        assertFalse(exact.bodyText().contains("artist-secret-token"))
        assertFalse(follow.bodyText().contains("artist-secret-token"))
        assertFalse(unfollow.bodyText().contains("artist-secret-token"))
        assertEquals(7, JsonParser.parseString(follow.bodyText()).asJsonObject["source"].asInt)
        assertEquals(7, JsonParser.parseString(unfollow.bodyText()).asJsonObject["source"].asInt)
    }

    @Test
    fun followList_usesMixedRelationContract_andRemainsReadOnlyTransport() {
        val logical = AuthenticatedRequest(
            backend = KugouBackend.STANDARD,
            purpose = ARTIST_FOLLOW_LIST_READ_PURPOSE,
            endpoint = ARTIST_FOLLOW_LIST_ENDPOINT,
            method = "POST",
            body = """{"page":2,"page_size":30}""",
        )
        val request = KugouArtistFollowListAuthenticatedPolicy(
            clockSeconds = { 1_700_000_000L },
        ).prepare(logical, credential, device).request
        val body = JsonParser.parseString(request.bodyText()).asJsonObject

        assertEquals(ARTIST_FOLLOW_LIST_ENDPOINT, request.url.encodedPath)
        assertEquals("relationuser.kugou.com", request.header("x-router"))
        assertEquals("1", request.url.queryParameter("plat"))
        assertNull(request.tag(KugouNoAutomaticReplay::class.java))
        assertFalse(requireNotNull(request.body).isOneShot())
        assertEquals(2, body["merge"].asInt)
        assertEquals(1, body["need_iden_type"].asInt)
        assertEquals("k_pic,jumptype,singerid,score", body["ext_params"].asString)
        assertEquals(42L, body["userid"].asLong)
        assertEquals(2, body["page"].asInt)
        assertEquals(30, body["page_size"].asInt)
        assertFalse(request.bodyText().contains("artist-secret-token"))
    }

    @Test
    fun artistReadAndWritePoliciesAreRegistered_RejectWrongAuthorityOrInjectedFields() {
        val production = productionAuthenticatedRequestPolicies()
        listOf(
            ARTIST_FOLLOW_EXACT_READ_PURPOSE,
            ARTIST_FOLLOW_LIST_READ_PURPOSE,
            ARTIST_FOLLOW_SINGER_PURPOSE,
            ARTIST_UNFOLLOW_SINGER_PURPOSE,
        ).forEach {
            assertTrue(production.containsKey(it))
        }
        val follow = KugouArtistFollowSingerAuthenticatedPolicy(
            clockSeconds = { 1_700_000_000L },
            tempKeyProvider = { "abcdefghijklmnop" },
        )
        expectRejected {
            follow.prepare(
                logical(ARTIST_FOLLOW_SINGER_PURPOSE, ARTIST_FOLLOW_SINGER_ENDPOINT).copy(backend = KugouBackend.LITE),
                credential,
                device,
            )
        }
        expectRejected {
            follow.prepare(
                logical(ARTIST_FOLLOW_SINGER_PURPOSE, ARTIST_FOLLOW_SINGER_ENDPOINT).copy(
                    query = mapOf("token" to "feature-token"),
                ),
                credential,
                device,
            )
        }
        expectRejected {
            follow.prepare(
                logical(ARTIST_FOLLOW_SINGER_PURPOSE, ARTIST_FOLLOW_SINGER_ENDPOINT).copy(
                    body = """{"singerid":3520,"token":"feature-token"}""",
                ),
                credential,
                device,
            )
        }
        expectRejected {
            follow.prepare(
                logical(ARTIST_UNFOLLOW_SINGER_PURPOSE, ARTIST_FOLLOW_SINGER_ENDPOINT),
                credential,
                device,
            )
        }
    }

    @Test
    fun realOkHttpLoopback_neverReplaysSingleMutation_for503Redirect421DisconnectOr200() = runBlocking {
        for (mode in listOf("503", "307", "308", "421", "disconnect", "200")) {
            assertOneWireMutation(mode)
        }
    }

    private suspend fun assertOneWireMutation(mode: String) {
        val prepared = KugouArtistFollowSingerAuthenticatedPolicy(
            clockSeconds = { 1_700_000_000L },
            tempKeyProvider = { "abcdefghijklmnop" },
        ).prepare(logical(ARTIST_FOLLOW_SINGER_PURPOSE, ARTIST_FOLLOW_SINGER_ENDPOINT), credential, device)
        val hits = AtomicInteger(0)
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0).apply {
            createContext(ARTIST_FOLLOW_SINGER_ENDPOINT) { exchange ->
                hits.incrementAndGet()
                exchange.requestBody.readBytes()
                when (mode) {
                    "503" -> {
                        exchange.responseHeaders.set("Retry-After", "0")
                        exchange.sendResponseHeaders(503, -1)
                    }
                    "307", "308" -> {
                        exchange.responseHeaders.set(
                            "Location",
                            "http://127.0.0.1:${address.port}$ARTIST_FOLLOW_SINGER_ENDPOINT",
                        )
                        exchange.sendResponseHeaders(mode.toInt(), -1)
                    }
                    "421" -> exchange.sendResponseHeaders(421, -1)
                    "disconnect" -> Unit
                    "200" -> exchange.sendResponseHeaders(200, -1)
                }
                exchange.close()
            }
            start()
        }
        try {
            val local = prepared.request.newBuilder()
                .url("http://127.0.0.1:${server.address.port}$ARTIST_FOLLOW_SINGER_ENDPOINT")
                .build()
            OkHttpKugouAuthTransport(OkHttpClient()).execute(local)
            assertEquals("mode=$mode", 1, hits.get())
        } finally {
            server.stop(0)
        }
    }

    private fun assertStandard(request: okhttp3.Request, endpoint: String, mutation: Boolean) {
        assertEquals("POST", request.method)
        assertEquals("https", request.url.scheme)
        assertEquals("gateway.kugou.com", request.url.host)
        assertEquals(endpoint, request.url.encodedPath)
        assertEquals("1005", request.url.queryParameter("appid"))
        assertEquals("20489", request.url.queryParameter("clientver"))
        assertEquals("artist-mid", request.url.queryParameter("mid"))
        assertEquals("artist-uuid", request.url.queryParameter("uuid"))
        assertEquals("artist-dfid", request.url.queryParameter("dfid"))
        assertNull(request.url.queryParameter("token"))
        assertNull(request.url.queryParameter("userid"))
        val unsigned = request.url.queryParameterNames
            .filterNot { it == "signature" }
            .associateWith { requireNotNull(request.url.queryParameter(it)) }
        assertEquals(
            KugouRequestProfiles.STANDARD_MAIN_1005_20489.sign(unsigned, request.bodyText()),
            request.url.queryParameter("signature"),
        )
        val body = JsonParser.parseString(request.bodyText()).asJsonObject
        assertEquals(42L, body["userid"].asLong)
        assertEquals(3520L, body["singerid"].asLong)
        assertFalse(body.has("token"))
        if (mutation) {
            assertNotNull(request.tag(KugouNoAutomaticReplay::class.java))
            assertTrue(requireNotNull(request.body).isOneShot())
        } else {
            assertNull(request.tag(KugouNoAutomaticReplay::class.java))
            assertFalse(requireNotNull(request.body).isOneShot())
        }
    }

    private fun logical(
        purpose: com.wenking.samoyedmusic.feature.account.auth.AuthenticatedRequestPurpose,
        endpoint: String,
    ) = AuthenticatedRequest(
        backend = KugouBackend.STANDARD,
        purpose = purpose,
        endpoint = endpoint,
        method = "POST",
        body = """{"singerid":3520}""",
    )

    private fun expectRejected(block: () -> Unit) {
        try {
            block()
            fail("Expected Artist provider-wire rejection")
        } catch (_: UnacceptedAuthProviderWireException) {
            // expected
        }
    }

    private fun okhttp3.Request.bodyText(): String = Buffer().also { buffer ->
        requireNotNull(body).writeTo(buffer)
    }.readUtf8()
}
