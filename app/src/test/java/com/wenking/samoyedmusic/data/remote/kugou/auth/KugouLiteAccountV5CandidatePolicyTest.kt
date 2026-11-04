package com.wenking.samoyedmusic.data.remote.kugou.auth

import com.google.gson.JsonParser
import com.wenking.samoyedmusic.core.model.RemoteCatalogEntityKind
import com.wenking.samoyedmusic.core.model.RemoteCatalogProvider
import com.wenking.samoyedmusic.core.model.RemoteCatalogRef
import com.wenking.samoyedmusic.core.remote.KugouBackend
import com.wenking.samoyedmusic.data.remote.kugou.KugouSigningProfile
import com.wenking.samoyedmusic.feature.account.auth.AccountCredentialEnvelope
import com.wenking.samoyedmusic.feature.account.auth.AccountIdentity
import com.wenking.samoyedmusic.feature.account.auth.AccountProvider
import com.wenking.samoyedmusic.feature.account.auth.InstallDeviceIdentity
import com.wenking.samoyedmusic.feature.account.auth.LiteAccountCollectionWriteOperation
import com.wenking.samoyedmusic.feature.account.write.remote.KugouLiteAccountV5CandidateRequestFactory
import com.wenking.samoyedmusic.feature.account.write.remote.LiteV5CreateOwnedCandidate
import com.wenking.samoyedmusic.feature.account.write.remote.LiteV5SavePlaylistCandidate
import com.wenking.samoyedmusic.feature.account.write.remote.LiteV5SavedSourceIdentity
import com.sun.net.httpserver.HttpServer
import java.net.InetSocketAddress
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okio.Buffer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class KugouLiteAccountV5CandidatePolicyTest {
    private val credential = AccountCredentialEnvelope(
        accountIdentity = AccountIdentity(AccountProvider.KUGOU, "42"),
        token = "lite-token",
        protocolProfile = LITE_CREDENTIAL_PROFILE,
        credentialVersion = 7,
    )
    private val device = InstallDeviceIdentity(
        installationId = "install",
        providerSeed = "seed",
        mid = "mid",
        uuid = "uuid",
        dfid = "dfid",
        deviceCode = "android",
    )

    @Test
    fun v5CreateAndSaveLogicalCandidates_areDistinctTypedSourceBackedShapes() {
        val factory = KugouLiteAccountV5CandidateRequestFactory()
        val create = factory.createOwned(LiteV5CreateOwnedCandidate("Owned Test", 1))
        val createBody = JsonParser.parseString(requireNotNull(create.body)).asJsonObject

        assertEquals(KugouBackend.LITE, create.backend)
        assertEquals(LiteAccountCollectionWriteOperation.CreateOwned.purpose, create.purpose)
        assertEquals("/cloudlist.service/v5/add_list", create.endpoint)
        assertEquals(0, createBody["total_ver"].asInt)
        assertEquals(0, createBody["type"].asInt)
        assertEquals(1, createBody["source"].asInt)
        assertEquals(1, createBody["is_pri"].asInt)
        assertEquals(0, createBody["from_shupinmv"].asInt)
        assertFalse(createBody.has("userid"))
        assertFalse(createBody.has("token"))
        assertFalse(createBody.has("list_create_userid"))

        val source = LiteV5SavedSourceIdentity(
            canonicalPlaylist = RemoteCatalogRef(
                RemoteCatalogProvider.Kugou,
                RemoteCatalogEntityKind.Playlist,
                "global-source-id",
            ),
            creatorUserId = "99",
            sourceListId = "1234",
            sourceGlobalId = "global-source-id",
        )
        val save = factory.savePlaylist(LiteV5SavePlaylistCandidate("Remote Source", source))
        val saveBody = JsonParser.parseString(requireNotNull(save.body)).asJsonObject
        assertEquals(LiteAccountCollectionWriteOperation.SavePlaylist.purpose, save.purpose)
        assertEquals(1, saveBody["type"].asInt)
        assertEquals(1, saveBody["source"].asInt)
        assertEquals("99", saveBody["list_create_userid"].asString)
        assertEquals("1234", saveBody["list_create_listid"].asString)
        assertEquals("global-source-id", saveBody["list_create_gid"].asString)
        assertFalse(saveBody.has("userid"))
        assertFalse(saveBody.has("token"))

        val saveProvider = KugouLiteAccountV5CandidatePolicy(
            operation = LiteAccountCollectionWriteOperation.SavePlaylist,
            clockSeconds = { 1_700_000_000L },
        ).prepare(save, credential, device).request
        assertEquals("3116", saveProvider.url.queryParameter("appid"))
        assertEquals("11440", saveProvider.url.queryParameter("clientver"))
        assertEquals(null, saveProvider.url.queryParameter("last_time"))
        assertEquals(null, saveProvider.url.queryParameter("last_area"))
        assertTrue(requireNotNull(saveProvider.body).isOneShot())
    }

    @Test
    fun sourceBacked11440Policy_isOneShotCredentialOwned_andNotProductionRegistered() {
        val logical = KugouLiteAccountV5CandidateRequestFactory()
            .createOwned(LiteV5CreateOwnedCandidate("Owned Test", 0))
        val prepared = KugouLiteAccountV5CandidatePolicy(
            operation = LiteAccountCollectionWriteOperation.CreateOwned,
            clockSeconds = { 1_700_000_000L },
        ).prepare(logical, credential, device)
        val provider = prepared.request
        val body = provider.bodyText()

        assertEquals("3116", provider.url.queryParameter("appid"))
        assertEquals("11440", provider.url.queryParameter("clientver"))
        assertEquals("42", provider.url.queryParameter("userid"))
        assertEquals("lite-token", provider.url.queryParameter("token"))
        assertEquals("1700000000", provider.url.queryParameter("last_time"))
        assertEquals("gztx", provider.url.queryParameter("last_area"))
        assertTrue(requireNotNull(provider.body).isOneShot())
        assertNotNull(provider.tag(KugouNoAutomaticReplay::class.java))
        assertEquals(
            KugouSigningProfile.LITE_ANDROID.sign(
                provider.url.queryParameterNames
                    .filterNot { it == "signature" }
                    .associateWith { requireNotNull(provider.url.queryParameter(it)) },
                body,
            ),
            provider.url.queryParameter("signature"),
        )
        val providerBody = JsonParser.parseString(body).asJsonObject
        assertEquals(42L, providerBody["userid"].asLong)
        assertEquals("lite-token", providerBody["token"].asString)

        val production = productionAuthenticatedRequestPolicies()
        assertFalse(production.containsKey(LiteAccountCollectionWriteOperation.CreateOwned.purpose))
        assertFalse(production.containsKey(LiteAccountCollectionWriteOperation.SavePlaylist.purpose))
    }

    @Test
    fun candidatePolicy_rejectsWrongBackendProfilePurposeEndpointAndUnsafeFields() {
        val logical = KugouLiteAccountV5CandidateRequestFactory()
            .createOwned(LiteV5CreateOwnedCandidate("Owned Test", 0))
        val policy = KugouLiteAccountV5CandidatePolicy(
            operation = LiteAccountCollectionWriteOperation.CreateOwned,
            clockSeconds = { 1_700_000_000L },
        )

        val badCredential = credential.copy(protocolProfile = "kugou-standard-android")
        expectRejected { policy.prepare(logical, badCredential, device) }
        expectRejected { policy.prepare(logical.copy(backend = KugouBackend.STANDARD), credential, device) }
        expectRejected {
            policy.prepare(
                logical.copy(purpose = LiteAccountCollectionWriteOperation.SavePlaylist.purpose),
                credential,
                device,
            )
        }
        expectRejected { policy.prepare(logical.copy(endpoint = "/unsupported"), credential, device) }
        expectRejected {
            policy.prepare(
                logical.copy(body = requireNotNull(logical.body).dropLast(1) + ",\"unsafe\":1}"),
                credential,
                device,
            )
        }
    }

    @Test
    fun saveSourceIdentity_rejectsWrongResourceType() {
        try {
            LiteV5SavedSourceIdentity(
                canonicalPlaylist = RemoteCatalogRef(
                    RemoteCatalogProvider.Kugou,
                    RemoteCatalogEntityKind.Song,
                    "song-not-playlist",
                ),
                creatorUserId = "99",
                sourceListId = "1234",
                sourceGlobalId = "song-not-playlist",
            )
            fail("Expected wrong resource type rejection")
        } catch (_: IllegalArgumentException) {
            // expected
        }
    }

    @Test
    fun sourceBackedV5Candidate_realOkHttp503NeverReplaysMutation() = runBlocking {
        val logical = KugouLiteAccountV5CandidateRequestFactory()
            .createOwned(LiteV5CreateOwnedCandidate("Owned Test", 0))
        val prepared = KugouLiteAccountV5CandidatePolicy(
            operation = LiteAccountCollectionWriteOperation.CreateOwned,
            clockSeconds = { 1_700_000_000L },
        ).prepare(logical, credential, device)
        val hits = AtomicInteger(0)
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0).apply {
            createContext("/cloudlist.service/v5/add_list") { exchange ->
                val hit = hits.incrementAndGet()
                exchange.requestBody.readBytes()
                if (hit == 1) {
                    exchange.responseHeaders.set("Retry-After", "0")
                    exchange.sendResponseHeaders(503, -1)
                } else {
                    exchange.sendResponseHeaders(200, -1)
                }
                exchange.close()
            }
            start()
        }
        try {
            val local = prepared.request.newBuilder()
                .url("http://127.0.0.1:" + server.address.port + "/cloudlist.service/v5/add_list")
                .build()
            OkHttpKugouAuthTransport(OkHttpClient()).execute(local)
            assertEquals(1, hits.get())
        } finally {
            server.stop(0)
        }
    }

    private fun expectRejected(block: () -> Unit) {
        try {
            block()
            fail("Expected provider-gated candidate policy rejection")
        } catch (_: UnacceptedAuthProviderWireException) {
            // expected
        }
    }

    private fun okhttp3.Request.bodyText(): String = Buffer().also { buffer ->
        requireNotNull(body).writeTo(buffer)
    }.readUtf8()
}
