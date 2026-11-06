package com.wenking.samoyedmusic.data.remote.kugou.auth

import com.wenking.samoyedmusic.data.remote.kugou.KUGOU_APP_ID
import com.wenking.samoyedmusic.data.remote.kugou.KUGOU_CLIENT_VERSION
import com.wenking.samoyedmusic.data.remote.kugou.standardAndroidSignature
import com.wenking.samoyedmusic.feature.account.auth.AccountCredentialEnvelope
import com.wenking.samoyedmusic.feature.account.auth.AccountIdentity
import com.wenking.samoyedmusic.feature.account.auth.AccountProvider
import com.wenking.samoyedmusic.feature.account.auth.AuthenticatedRequest
import com.wenking.samoyedmusic.feature.account.auth.InstallDeviceIdentity
import com.wenking.samoyedmusic.feature.account.write.remote.ACCOUNT_WRITE_ADD_SONGS_PURPOSE
import com.wenking.samoyedmusic.feature.account.write.remote.ACCOUNT_WRITE_DELETE_LIST_PURPOSE
import com.sun.net.httpserver.HttpServer
import java.net.InetSocketAddress
import java.util.concurrent.atomic.AtomicInteger
import okhttp3.OkHttpClient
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

class KugouAccountDeleteListAuthenticatedPolicyTest {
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
    fun secureDelete_buildsExactGatewayRouterQueryAndEncryptedBody_withoutLegacyFallback() {
        val seed = "aB3dE9"
        val prepared = policy(seed).prepare(logicalDelete(), credential, device)
        val provider = prepared.request

        assertEquals("POST", provider.method)
        assertEquals("https", provider.url.scheme)
        assertEquals("gateway.kugou.com", provider.url.host)
        assertEquals(443, provider.url.port)
        assertEquals("/v2/delete_list", provider.url.encodedPath)
        assertEquals("cloudlist.service.kugou.com", provider.header("x-router"))
        assertFalse(provider.url.toString().contains("/cloudlist.service/v3/delete_list"))
        assertFalse(provider.url.toString().startsWith("http://"))
        assertNotNull(provider.tag(KugouNoAutomaticReplay::class.java))
        assertTrue(requireNotNull(provider.body).isOneShot())

        val encodedBody = provider.bodyText()
        val encrypted = requireNotNull(encodedBody.decodeBase64()).toByteArray()
        val plaintext = String(
            requireNotNull(standardAccountDeleteAesDecrypt(encrypted, seed)),
            StandardCharsets.UTF_8,
        )
        assertEquals(DELETE_BODY, plaintext)
        assertEquals("application/json", provider.header("Accept"))

        val unsigned = provider.url.queryParameterNames
            .filterNot { it == "signature" }
            .associateWith { name -> requireNotNull(provider.url.queryParameter(name)) }
        assertEquals(setOf("appid", "clientver", "clienttime", "mid", "dfid", "key", "p"), unsigned.keys)
        assertEquals(KUGOU_APP_ID, unsigned["appid"])
        assertEquals(KUGOU_CLIENT_VERSION, unsigned["clientver"])
        assertEquals("1700000000", unsigned["clienttime"])
        assertEquals("authority-mid", unsigned["mid"])
        assertEquals("authority-dfid", unsigned["dfid"])
        assertEquals(standardSignParamsKey(KUGOU_APP_ID, KUGOU_CLIENT_VERSION, "1700000000"), unsigned["key"])
        assertTrue(requireNotNull(unsigned["p"]).matches(Regex("[0-9A-F]{256}")))
        assertEquals(standardAndroidSignature(unsigned, encodedBody), provider.url.queryParameter("signature"))
        assertNull(provider.url.queryParameter("uuid"))
        assertNull(provider.url.queryParameter("userid"))
        assertNull(provider.url.queryParameter("token"))
    }

    @Test
    fun secureDelete_oneShotBodyPrevents503RetryAfterReplay() {
        val provider = policy("aB3dE9").prepare(logicalDelete(), credential, device).request
        val hits = AtomicInteger(0)
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0).apply {
            createContext("/v2/delete_list") { exchange ->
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
                .url("http://127.0.0.1:${server.address.port}/v2/delete_list")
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
    fun secureDelete_responseDecryptUsesSameSeed_andValidatesSuccessfulRevisionBinding() {
        val seed = "Z9a0bC"
        val prepared = policy(seed).prepare(logicalDelete(), credential, device)
        val accepted = """{"status":1,"error_code":0,"data":{"userid":42,"pre_total_ver":43,"total_ver":44,"list_count":3}}"""
        val cipher = standardAccountDeleteAesEncrypt(accepted.toByteArray(StandardCharsets.UTF_8), seed)

        assertEquals(
            accepted,
            prepared.responseBodyTransformer(KugouAuthHttpResponse(200, "", bodyBytes = cipher)),
        )

        val canonicalStrings = """{"status":"1","error_code":"0","data":{"userid":"42","pre_total_ver":"43","total_ver":"44","list_count":"3"}}"""
        assertEquals(
            canonicalStrings,
            prepared.responseBodyTransformer(KugouAuthHttpResponse(
                200,
                "",
                bodyBytes = standardAccountDeleteAesEncrypt(canonicalStrings.toByteArray(StandardCharsets.UTF_8), seed),
            )),
        )

        val wrongRevision = """{"status":1,"error_code":0,"data":{"userid":42,"pre_total_ver":42,"total_ver":44,"list_count":3}}"""
        assertNull(prepared.responseBodyTransformer(KugouAuthHttpResponse(
            200,
            "",
            bodyBytes = standardAccountDeleteAesEncrypt(wrongRevision.toByteArray(StandardCharsets.UTF_8), seed),
        )))

        val rejected = """{"status":0,"error_code":42}"""
        assertEquals(
            rejected,
            prepared.responseBodyTransformer(KugouAuthHttpResponse(
                200,
                "",
                bodyBytes = standardAccountDeleteAesEncrypt(rejected.toByteArray(StandardCharsets.UTF_8), seed),
            )),
        )
    }

    @Test
    fun secureDelete_failsClosedForWrongRouteMethodAuthorityBodyOrSeed() {
        listOf(
            logicalDelete(endpoint = "http://gateway.kugou.com/v2/delete_list"),
            logicalDelete(endpoint = "https://gateway.kugou.com/cloudlist.service/v3/delete_list"),
            logicalDelete(endpoint = "https://cloudlist.service.kugou.com/v2/delete_list"),
            logicalDelete(method = "GET"),
            logicalDelete(query = mapOf("retry" to "1")),
            logicalDelete(body = """{"listid":"3003","total_ver":43,"type":0}"""),
            logicalDelete(body = """{"listid":3003,"total_ver":43,"type":0,"token":"feature-token"}"""),
            logicalDelete(body = """{"listid":3003,"total_ver":43,"type":0,"userid":999}"""),
            logicalDelete(body = """{"listid":3003,"total_ver":43,"type":0,"signature":"feature-signature"}"""),
            logicalDelete().copy(purpose = ACCOUNT_WRITE_ADD_SONGS_PURPOSE),
        ).forEach { request -> assertRejected(policy("aB3dE9"), request) }

        listOf("short", "abc-12", "abcdefg").forEach { seed ->
            assertRejected(policy(seed), logicalDelete())
        }
    }

    @Test
    fun productionRegistry_enablesOnlySecureDeleteListPolicy() {
        val policies = productionAuthenticatedRequestPolicies()
        val provider = requireNotNull(policies[ACCOUNT_WRITE_DELETE_LIST_PURPOSE])
            .prepare(logicalDelete(), credential, device)
            .request

        assertEquals("https", provider.url.scheme)
        assertEquals("gateway.kugou.com", provider.url.host)
        assertEquals("/v2/delete_list", provider.url.encodedPath)
        assertEquals("cloudlist.service.kugou.com", provider.header("x-router"))
        assertNotNull(provider.tag(KugouNoAutomaticReplay::class.java))
        assertFalse(provider.url.toString().contains("/cloudlist.service/v3/delete_list"))
        assertFalse(provider.url.toString().startsWith("http://"))
    }

    private fun policy(seed: String) = KugouAccountDeleteListAuthenticatedPolicy(
        clockSeconds = { 1_700_000_000L },
        seedProvider = { seed },
    )

    private fun logicalDelete(
        endpoint: String = "https://gateway.kugou.com/v2/delete_list",
        method: String = "POST",
        query: Map<String, String> = emptyMap(),
        body: String = DELETE_BODY,
    ) = AuthenticatedRequest(
        backend = com.wenking.samoyedmusic.core.remote.KugouBackend.STANDARD,
        purpose = ACCOUNT_WRITE_DELETE_LIST_PURPOSE,
        endpoint = endpoint,
        method = method,
        query = query,
        body = body,
    )

    private fun assertRejected(policy: KugouAuthenticatedRequestPolicy, request: AuthenticatedRequest) {
        try {
            policy.prepare(request, credential, device)
            fail("Expected secure DELETE_LIST policy rejection")
        } catch (_: UnacceptedAuthProviderWireException) {
            // expected
        } catch (_: IllegalArgumentException) {
            // invalid seed is also fail-closed before any provider request exists
        }
    }

    private fun okhttp3.Request.bodyText(): String = Buffer().also { buffer ->
        requireNotNull(body).writeTo(buffer)
    }.readUtf8()

    private companion object {
        const val DELETE_BODY = "{\"listid\":3003,\"total_ver\":43,\"type\":0}"
    }
}
