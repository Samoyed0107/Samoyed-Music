package com.wenking.samoyedmusic.data.remote.kugou.auth

import com.wenking.samoyedmusic.data.remote.kugou.standardAndroidSignature
import com.wenking.samoyedmusic.feature.account.auth.AccountCredentialEnvelope
import com.wenking.samoyedmusic.feature.account.auth.AccountIdentity
import com.wenking.samoyedmusic.feature.account.auth.AccountProvider
import com.wenking.samoyedmusic.feature.account.auth.AuthenticatedRequest
import com.wenking.samoyedmusic.feature.account.auth.AuthenticatedRequestPurpose
import com.wenking.samoyedmusic.feature.account.auth.InstallDeviceIdentity
import com.wenking.samoyedmusic.feature.account.library.remote.ACCOUNT_READ_PURPOSE
import com.wenking.samoyedmusic.feature.account.write.remote.ACCOUNT_WRITE_ADD_LIST_PURPOSE
import com.wenking.samoyedmusic.feature.account.write.remote.ACCOUNT_WRITE_ADD_SONGS_PURPOSE
import com.wenking.samoyedmusic.feature.account.write.remote.ACCOUNT_WRITE_DELETE_LIST_PURPOSE
import com.wenking.samoyedmusic.feature.account.write.remote.ACCOUNT_WRITE_DELETE_SONGS_PURPOSE
import com.sun.net.httpserver.HttpServer
import java.net.InetSocketAddress
import java.util.concurrent.atomic.AtomicInteger
import okhttp3.OkHttpClient
import okio.Buffer
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class KugouAccountCloudListAuthenticatedPolicyTest {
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
    fun accountRead_acceptsOnlyModernV8ListAndV5MembershipRoutes() {
        val policy = policy(ACCOUNT_READ_PURPOSE)

        val playlists = policy.prepare(accountRead(V8_GET_ALL_LIST), credential, device).request
        val membership = policy.prepare(
            accountRead(V5_GET_LIST_ALL_FILE, MEMBERSHIP_BODY, query = emptyMap()),
            credential,
            device,
        ).request

        assertStandardProviderWire(
            playlists,
            V8_GET_ALL_LIST,
            authenticatedBody(PLAYLISTS_BODY),
            expectedSemanticQuery = mapOf("plat" to "1"),
        )
        assertStandardProviderWire(
            membership,
            V5_GET_LIST_ALL_FILE,
            authenticatedBody(MEMBERSHIP_BODY),
            expectedSemanticQuery = emptyMap(),
        )
        assertNull(playlists.tag(KugouNoAutomaticReplay::class.java))
        assertNull(membership.tag(KugouNoAutomaticReplay::class.java))
    }

    @Test
    fun accountRead_rejectsLegacyV4UnrelatedAndPurposeEndpointMismatch() {
        val policy = policy(ACCOUNT_READ_PURPOSE)

        assertRejected(policy, accountRead("/cloudlist.service/v4/get_list_all_file", MEMBERSHIP_BODY))
        assertRejected(policy, accountRead("/cloudlist.service/v5/unrelated", MEMBERSHIP_BODY))
        assertRejected(policy, accountRead(V5_ADD_LIST, ADD_LIST_BODY))
        assertRejected(policy, accountRead(V8_GET_ALL_LIST, method = "GET"))
    }

    @Test
    fun addList_acceptsOnlyV5AddList_andIsNonReplayable() {
        val policy = policy(ACCOUNT_WRITE_ADD_LIST_PURPOSE)

        val provider = policy.prepare(addList(), credential, device).request

        val providerBody = authenticatedBody(ADD_LIST_BODY)
        assertStandardProviderWire(
            provider,
            V5_ADD_LIST,
            providerBody,
            expectedProviderQuery = mapOf(
                "last_area" to "gztx",
                "last_time" to "",
            ),
        )
        assertNotNull(provider.tag(KugouNoAutomaticReplay::class.java))
        assertTrue(requireNotNull(provider.body).isOneShot())
        assertTrue("last_time" in provider.url.queryParameterNames)
        assertEquals("", provider.url.queryParameter("last_time"))
        assertNotEquals(
            provider.url.queryParameter("clienttime"),
            provider.url.queryParameter("last_time"),
        )
        assertRejected(policy, addList(endpoint = "/cloudlist.service/v7/add_song"))
        assertRejected(policy, addList(endpoint = V5_DELETE_SONGS))
    }

    @Test
    fun addList_oneShotBodyPrevents503RetryAfterReplay() {
        val provider = policy(ACCOUNT_WRITE_ADD_LIST_PURPOSE).prepare(addList(), credential, device).request
        val hits = AtomicInteger(0)
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0).apply {
            createContext(V5_ADD_LIST) { exchange ->
                hits.incrementAndGet()
                exchange.requestBody.readBytes()
                exchange.responseHeaders.set("Retry-After", "0")
                exchange.sendResponseHeaders(503, -1)
                exchange.close()
            }
            start()
        }
        try {
            val local = provider.newBuilder()
                .url("http://127.0.0.1:${server.address.port}$V5_ADD_LIST")
                .build()
            OkHttpClient().newCall(local).execute().use { response ->
                assertEquals(503, response.code)
            }
            assertEquals(1, hits.get())
        } finally {
            server.stop(0)
        }
    }

    @Test
    fun addSongs_acceptsOnlyV7AddSong_andIsNonReplayable() {
        val policy = policy(ACCOUNT_WRITE_ADD_SONGS_PURPOSE)

        val provider = policy.prepare(addSongs(), credential, device).request

        assertStandardProviderWire(provider, V7_ADD_SONGS, authenticatedBody(ADD_SONGS_BODY))
        assertNotNull(provider.tag(KugouNoAutomaticReplay::class.java))
        assertRejected(policy, addSongs(endpoint = V5_ADD_LIST))
        assertRejected(policy, addSongs(endpoint = V5_DELETE_SONGS))
        assertRejected(policy, addSongs(method = "GET"))
        assertRejected(policy, addSongs().copy(purpose = ACCOUNT_WRITE_ADD_LIST_PURPOSE))
    }

    @Test
    fun addAndDeleteSongs_preserveRawResponseBytesWithoutBroadeningOtherAccountWritePolicies() {
        val raw = byteArrayOf(0x08, 0x01)
        val response = KugouAuthHttpResponse(
            statusCode = 200,
            body = "utf8-view-must-not-be-authoritative",
            bodyBytes = raw,
        )

        val addSongsPrepared = policy(ACCOUNT_WRITE_ADD_SONGS_PURPOSE).prepare(addSongs(), credential, device)
        assertArrayEquals(raw, addSongsPrepared.responseBodyBytesTransformer(response))

        val addListPrepared = policy(ACCOUNT_WRITE_ADD_LIST_PURPOSE).prepare(addList(), credential, device)
        val deleteSongsPrepared = policy(ACCOUNT_WRITE_DELETE_SONGS_PURPOSE).prepare(deleteSongs(), credential, device)
        assertNull(addListPrepared.responseBodyBytesTransformer(response))
        assertArrayEquals(raw, deleteSongsPrepared.responseBodyBytesTransformer(response))
    }

    @Test
    fun deleteSongs_acceptsOnlyModernV5_andRejectsLegacyV4() {
        val policy = policy(ACCOUNT_WRITE_DELETE_SONGS_PURPOSE)

        val provider = policy.prepare(deleteSongs(), credential, device).request

        assertStandardProviderWire(provider, V5_DELETE_SONGS, authenticatedBody(DELETE_SONGS_BODY))
        assertNotNull(provider.tag(KugouNoAutomaticReplay::class.java))
        assertRejected(policy, deleteSongs(endpoint = "/cloudlist.service/v4/delete_songs"))
        assertRejected(policy, deleteSongs(endpoint = V5_ADD_LIST))
    }

    @Test
    fun deleteSongs_enforcesOfficialShapeAndSignsExactlyTheBodyItSends() {
        val policy = policy(ACCOUNT_WRITE_DELETE_SONGS_PURPOSE)
        val prepared = policy.prepare(deleteSongs(), credential, device).request
        val exactBody = authenticatedBody(DELETE_SONGS_BODY)

        assertEquals(
            "{\"userid\":42,\"token\":\"credential-token\",\"listid\":3003,\"list_ver\":7,\"type\":0,\"scene\":\"false,2\",\"data\":[{\"fileid\":123}]}",
            prepared.bodyText(),
        )
        assertEquals(exactBody, prepared.bodyText())
        assertEquals("1005", prepared.url.queryParameter("appid"))
        assertEquals("20809", prepared.url.queryParameter("clientver"))
        val unsigned = prepared.url.queryParameterNames
            .filterNot { it == "signature" }
            .associateWith { name -> requireNotNull(prepared.url.queryParameter(name)) }
        val signature = requireNotNull(prepared.url.queryParameter("signature"))
        assertEquals(standardAndroidSignature(unsigned, prepared.bodyText()), signature)
        assertNotEquals(signature, standardAndroidSignature(unsigned + ("clientver" to "20489"), prepared.bodyText()))
        assertNotEquals(signature, standardAndroidSignature(unsigned, prepared.bodyText().replace("\"listid\":3003", "\"listid\":\"3003\"")))
        assertNotEquals(signature, standardAndroidSignature(unsigned, prepared.bodyText().replace("\"fileid\":123", "\"fileid\":\"123\"")))
        assertNotEquals(signature, standardAndroidSignature(unsigned, prepared.bodyText().replace(",\"scene\":\"false,2\"", "")))
        assertNotEquals(
            signature,
            standardAndroidSignature(
                unsigned,
                "{\"userid\":42,\"token\":\"credential-token\",\"list_ver\":7,\"listid\":3003,\"type\":0,\"scene\":\"false,2\",\"data\":[{\"fileid\":123}]}",
            ),
        )

        listOf(
            "{\"listid\":\"3003\",\"list_ver\":7,\"type\":0,\"scene\":\"false,2\",\"data\":[{\"fileid\":123}]}",
            "{\"listid\":0,\"list_ver\":7,\"type\":0,\"scene\":\"false,2\",\"data\":[{\"fileid\":123}]}",
            "{\"listid\":2147483648,\"list_ver\":7,\"type\":0,\"scene\":\"false,2\",\"data\":[{\"fileid\":123}]}",
            "{\"listid\":-2147483649,\"list_ver\":7,\"type\":0,\"scene\":\"false,2\",\"data\":[{\"fileid\":123}]}",
            "{\"listid\":3003,\"list_ver\":7,\"type\":0,\"data\":[{\"fileid\":123}]}",
            "{\"listid\":3003,\"list_ver\":7,\"type\":0,\"scene\":\"false;2\",\"data\":[{\"fileid\":123}]}",
            "{\"listid\":3003,\"list_ver\":7,\"type\":0,\"scene\":\"false,2\",\"data\":[]}",
            "{\"listid\":3003,\"list_ver\":7,\"type\":0,\"scene\":\"false,2\",\"data\":[{\"fileid\":\"123\"}]}",
            "{\"listid\":3003,\"list_ver\":7,\"type\":0,\"scene\":\"false,2\",\"data\":[{\"fileid\":0}]}",
            "{\"listid\":3003,\"list_ver\":7,\"type\":0,\"scene\":\"false,2\",\"data\":[{\"fileid\":-1}]}",
            "{\"listid\":3003,\"list_ver\":7,\"type\":0,\"scene\":\"false,2\",\"data\":[{\"fileid\":2147483648}]}",
            "{\"listid\":3003,\"type\":0,\"list_ver\":7,\"scene\":\"false,2\",\"data\":[{\"fileid\":123}]}",
            "{\"listid\":3003,\"list_ver\":7,\"type\":0,\"scene\":\"false,2\",\"mode\":1,\"data\":[{\"fileid\":123}]}",
        ).forEach { body -> assertRejected(policy, deleteSongs(body = body)) }
        assertRejected(policy, deleteSongs(query = mapOf("clientver" to "feature-owned")))
        assertRejected(policy, deleteSongs(body = "{\"listid\":3003,\"list_ver\":7,\"type\":0,\"scene\":\"false,2\",\"data\":[{\"fileid\":123,\"token\":\"feature-owned\"}]}"))
    }

    @Test
    fun featureCannotInjectCredentialSigningOrDeviceAuthority() {
        val readPolicy = policy(ACCOUNT_READ_PURPOSE)
        val addListPolicy = policy(ACCOUNT_WRITE_ADD_LIST_PURPOSE)
        val addSongsPolicy = policy(ACCOUNT_WRITE_ADD_SONGS_PURPOSE)

        listOf(
            "userid",
            "token",
            "signature",
            "key",
            "appid",
            "clientver",
            "mid",
            "uuid",
            "dfid",
            "clienttime",
            "last_area",
            "last_time",
        ).forEach { key ->
            assertRejected(readPolicy, accountRead(V8_GET_ALL_LIST, query = mapOf("plat" to "1", key to "feature-owned")))
            assertRejected(addListPolicy, addList(query = mapOf(key to "feature-owned")))
            assertRejected(addListPolicy, addList(body = "{\"$key\":\"feature-owned\"}"))
            assertRejected(addSongsPolicy, addSongs(query = mapOf(key to "feature-owned")))
            assertRejected(addSongsPolicy, addSongs(body = "{\"$key\":\"feature-owned\"}"))
        }

        val prepared = addListPolicy.prepare(addList(), credential, device).request
        assertNull(prepared.url.queryParameter("userid"))
        assertNull(prepared.url.queryParameter("token"))
        assertEquals("authority-mid", prepared.url.queryParameter("mid"))
        assertEquals("authority-uuid", prepared.url.queryParameter("uuid"))
        assertEquals("authority-dfid", prepared.url.queryParameter("dfid"))
        assertNotNull(prepared.url.queryParameter("clienttime"))
        assertNotNull(prepared.url.queryParameter("signature"))
        assertEquals("gztx", prepared.url.queryParameter("last_area"))
        assertTrue("last_time" in prepared.url.queryParameterNames)
        assertEquals("", prepared.url.queryParameter("last_time"))
        assertEquals(authenticatedBody(ADD_LIST_BODY), prepared.bodyText())
    }

    @Test
    fun featureCannotInjectProviderAuthorityThroughNestedObject() {
        val policy = policy(ACCOUNT_WRITE_ADD_LIST_PURPOSE)
        val addSongsPolicy = policy(ACCOUNT_WRITE_ADD_SONGS_PURPOSE)

        assertRejected(policy, addList(body = """{"nested":{"token":"feature-token"}}"""))
        assertRejected(policy, addList(body = """{"nested":{"userid":999}}"""))
        assertRejected(addSongsPolicy, addSongs(body = """{"nested":{"token":"feature-token"}}"""))
    }

    @Test
    fun featureCannotInjectProviderAuthorityThroughObjectInsideArray() {
        val policy = policy(ACCOUNT_WRITE_ADD_LIST_PURPOSE)
        val addSongsPolicy = policy(ACCOUNT_WRITE_ADD_SONGS_PURPOSE)

        assertRejected(policy, addList(body = """{"items":[{"signature":"feature-signature"}]}"""))
        assertRejected(addSongsPolicy, addSongs(body = """{"items":[{"signature":"feature-signature"}]}"""))
    }

    @Test
    fun productionRegistry_enablesOnlyEvidenceCompleteAccountCloudListPurposes() {
        val policies = productionAuthenticatedRequestPolicies()

        assertTrue(policies.containsKey(ACCOUNT_READ_PURPOSE))
        assertTrue(policies.containsKey(ACCOUNT_WRITE_ADD_LIST_PURPOSE))
        assertTrue(policies.containsKey(ACCOUNT_WRITE_DELETE_SONGS_PURPOSE))
        assertTrue(policies.containsKey(ACCOUNT_WRITE_ADD_SONGS_PURPOSE))
        assertTrue(policies.containsKey(ACCOUNT_WRITE_DELETE_LIST_PURPOSE))
        assertFalse(policies.containsKey(AuthenticatedRequestPurpose("arbitrary-cloudlist")))
    }

    private fun assertStandardProviderWire(
        provider: okhttp3.Request,
        expectedPath: String,
        expectedBody: String,
        expectedSemanticQuery: Map<String, String> = emptyMap(),
        expectedProviderQuery: Map<String, String> = emptyMap(),
    ) {
        assertEquals("POST", provider.method)
        assertEquals("https", provider.url.scheme)
        assertEquals("gateway.kugou.com", provider.url.host)
        assertEquals(443, provider.url.port)
        assertEquals(expectedPath, provider.url.encodedPath)
        assertNull(provider.header("x-router"))
        assertEquals(expectedBody, provider.bodyText())
        assertTrue(provider.body?.contentType().toString().startsWith("application/json"))

        val unsigned = provider.url.queryParameterNames
            .filterNot { it == "signature" }
            .associateWith { name -> requireNotNull(provider.url.queryParameter(name)) }
        val expectedKeys = expectedSemanticQuery.keys + expectedProviderQuery.keys + setOf(
            "appid",
            "clientver",
            "mid",
            "uuid",
            "dfid",
            "clienttime",
        )
        assertEquals(expectedKeys, unsigned.keys)
        expectedSemanticQuery.forEach { (name, value) -> assertEquals(value, unsigned[name]) }
        expectedProviderQuery.forEach { (name, value) -> assertEquals(value, unsigned[name]) }
        assertEquals("1005", unsigned["appid"])
        assertEquals(when (expectedPath) {
            V5_GET_LIST_ALL_FILE -> "20829"
            V7_ADD_SONGS -> "20809"
            V5_DELETE_SONGS -> "20809"
            else -> "20489"
        }, unsigned["clientver"])
        assertEquals("authority-mid", unsigned["mid"])
        assertEquals("authority-uuid", unsigned["uuid"])
        assertEquals("authority-dfid", unsigned["dfid"])
        assertNotNull(unsigned["clienttime"])
        assertNull(provider.url.queryParameter("userid"))
        assertNull(provider.url.queryParameter("token"))
        assertNull(provider.url.queryParameter("key"))
        assertNull(provider.url.queryParameter("accesskey"))
        assertEquals(standardAndroidSignature(unsigned, expectedBody), provider.url.queryParameter("signature"))

        assertEquals("authority-dfid", provider.header("dfid"))
        assertEquals("authority-mid", provider.header("mid"))
        assertEquals(unsigned["clienttime"], provider.header("clienttime"))
        assertEquals("1", provider.header("kg-rc"))
        assertEquals("5d816a0", provider.header("kg-thash"))
        assertEquals("1", provider.header("kg-rec"))
        assertNotNull(provider.header("kg-rf"))
    }

    private fun accountRead(
        endpoint: String,
        body: String = PLAYLISTS_BODY,
        method: String = "POST",
        query: Map<String, String> = mapOf("plat" to "1"),
    ) = AuthenticatedRequest(
        backend = com.wenking.samoyedmusic.core.remote.KugouBackend.STANDARD,
        purpose = ACCOUNT_READ_PURPOSE,
        endpoint = endpoint,
        method = method,
        query = query,
        body = body,
    )

    private fun addList(
        endpoint: String = V5_ADD_LIST,
        body: String = ADD_LIST_BODY,
        query: Map<String, String> = emptyMap(),
    ) = AuthenticatedRequest(
        backend = com.wenking.samoyedmusic.core.remote.KugouBackend.STANDARD,
        purpose = ACCOUNT_WRITE_ADD_LIST_PURPOSE,
        endpoint = endpoint,
        method = "POST",
        query = query,
        body = body,
    )

    private fun addSongs(
        endpoint: String = V7_ADD_SONGS,
        method: String = "POST",
        body: String = ADD_SONGS_BODY,
        query: Map<String, String> = emptyMap(),
    ) = AuthenticatedRequest(
        backend = com.wenking.samoyedmusic.core.remote.KugouBackend.STANDARD,
        purpose = ACCOUNT_WRITE_ADD_SONGS_PURPOSE,
        endpoint = endpoint,
        method = method,
        query = query,
        body = body,
    )

    private fun deleteSongs(
        endpoint: String = V5_DELETE_SONGS,
        body: String = DELETE_SONGS_BODY,
        query: Map<String, String> = emptyMap(),
    ) = AuthenticatedRequest(
        backend = com.wenking.samoyedmusic.core.remote.KugouBackend.STANDARD,
        purpose = ACCOUNT_WRITE_DELETE_SONGS_PURPOSE,
        endpoint = endpoint,
        method = "POST",
        query = query,
        body = body,
    )

    private fun assertRejected(policy: KugouAuthenticatedRequestPolicy, request: AuthenticatedRequest) {
        try {
            policy.prepare(request, credential, device)
            fail("Expected fail-closed Account CloudList authenticated policy rejection")
        } catch (_: UnacceptedAuthProviderWireException) {
            // expected
        }
    }

    private fun okhttp3.Request.bodyText(): String = Buffer().also { buffer ->
        requireNotNull(body).writeTo(buffer)
    }.readUtf8()

    private fun authenticatedBody(featureBody: String): String {
        val body = com.google.gson.JsonObject().apply {
            addProperty("userid", 42L)
            addProperty("token", "credential-token")
            com.google.gson.JsonParser.parseString(featureBody).asJsonObject.entrySet().forEach { (name, value) ->
                add(name, value.deepCopy())
            }
        }
        return body.toString()
    }

    private fun policy(purpose: AuthenticatedRequestPurpose): KugouAuthenticatedRequestPolicy =
        requireNotNull(productionAuthenticatedRequestPolicies()[purpose]) {
            "Expected production authenticated policy for ${purpose.value}"
        }

    private companion object {
        const val V8_GET_ALL_LIST = "/cloudlist.service/v8/get_all_list"
        const val V5_GET_LIST_ALL_FILE = "/cloudlist.service/v5/get_list_all_file"
        const val V5_ADD_LIST = "/cloudlist.service/v5/add_list"
        const val V7_ADD_SONGS = "/cloudlist.service/v7/add_song"
        const val V5_DELETE_SONGS = "/cloudlist.service/v5/delete_songs"
        const val PLAYLISTS_BODY = "{\"total_ver\":0,\"type\":2,\"page\":1,\"pagesize\":30}"
        const val MEMBERSHIP_BODY = "{\"listid\":3003,\"type\":0,\"page\":1,\"pagesize\":300,\"area_code\":\"1\"}"
        const val ADD_LIST_BODY = "{\"total_ver\":0,\"name\":\"Example\",\"type\":0,\"source\":1,\"is_pri\":0,\"list_create_userid\":0,\"list_create_listid\":0,\"list_create_gid\":\"\",\"from_shupinmv\":0}"
        const val ADD_SONGS_BODY = "{\"listid\":3003,\"list_ver\":7,\"type\":0,\"scene\":\"false;null\",\"mode\":1,\"slow_upload\":1,\"data\":[{\"name\":\"Example\",\"hash\":\"abcdef\",\"mixsongid\":123,\"timelen\":180000,\"size\":4567890,\"fsort\":1.5,\"bitrate\":320}]}"
        const val DELETE_SONGS_BODY = "{\"listid\":3003,\"list_ver\":7,\"type\":0,\"scene\":\"false,2\",\"data\":[{\"fileid\":123}]}"
    }
}
