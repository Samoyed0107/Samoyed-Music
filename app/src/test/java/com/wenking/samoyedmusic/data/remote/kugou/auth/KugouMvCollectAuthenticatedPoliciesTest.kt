package com.wenking.samoyedmusic.data.remote.kugou.auth

import com.sun.net.httpserver.HttpServer
import com.wenking.samoyedmusic.core.remote.KugouBackend
import com.wenking.samoyedmusic.feature.account.auth.AccountCredentialEnvelope
import com.wenking.samoyedmusic.feature.account.auth.AccountIdentity
import com.wenking.samoyedmusic.feature.account.auth.AccountProvider
import com.wenking.samoyedmusic.feature.account.auth.AuthenticatedRequest
import com.wenking.samoyedmusic.feature.account.auth.InstallDeviceIdentity
import com.wenking.samoyedmusic.feature.account.mvcollect.MV_CANCEL_ENDPOINT
import com.wenking.samoyedmusic.feature.account.mvcollect.MV_CANCEL_MUTATE_PURPOSE
import com.wenking.samoyedmusic.feature.account.mvcollect.MV_COLLECT_ENDPOINT
import com.wenking.samoyedmusic.feature.account.mvcollect.MV_COLLECT_LIST_ENDPOINT
import com.wenking.samoyedmusic.feature.account.mvcollect.MV_COLLECT_MUTATE_PURPOSE
import com.wenking.samoyedmusic.feature.account.mvcollect.MV_COLLECT_READ_PURPOSE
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

class KugouMvCollectAuthenticatedPoliciesTest {
    @Test
    fun allMvMutationPoliciesDecodePlaintextAndEncryptedAcksWithoutChangingBusinessSemantics() {
        val policies = listOf(
            Triple(KugouMvCollectStandardCollectPolicy(seedProvider = { "abcdef" }), standardCredential, MV_COLLECT_ENDPOINT),
            Triple(KugouMvCollectStandardCancelPolicy(seedProvider = { "abcdef" }), standardCredential, MV_CANCEL_ENDPOINT),
            Triple(KugouMvCollectLiteCollectPolicy(seedProvider = { "abcdef" }), liteCredential, MV_COLLECT_ENDPOINT),
            Triple(KugouMvCollectLiteCancelPolicy(seedProvider = { "abcdef" }), liteCredential, MV_CANCEL_ENDPOINT),
        )
        for ((policy, credential, endpoint) in policies) {
            val backend = if (credential === liteCredential) KugouBackend.LITE else KugouBackend.STANDARD
            val purpose = if (endpoint == MV_COLLECT_ENDPOINT) MV_COLLECT_MUTATE_PURPOSE else MV_CANCEL_MUTATE_PURPOSE
            val prepared = policy.prepare(mutationRequest(purpose, endpoint, backend), credential, device)
            for (ack in listOf("""{"status":1,"error_code":0}""", """{"status":0,"error_code":9}""", "{}")) {
                val plaintext = " \n$ack"
                assertEquals(plaintext, prepared.responseBodyTransformer(KugouAuthHttpResponse(200, plaintext, plaintext.toByteArray())))
                val encrypted = standardCloudAesEncrypt(ack.toByteArray(), "abcdef")
                assertEquals(ack, prepared.responseBodyTransformer(KugouAuthHttpResponse(200, "", encrypted)))
            }
            assertNull(prepared.responseBodyTransformer(KugouAuthHttpResponse(200, "", byteArrayOf(1, 2, 3))))
        }
    }

    private val standardCredential = AccountCredentialEnvelope(
        accountIdentity = AccountIdentity(AccountProvider.KUGOU, "42"),
        token = "standard-token",
        protocolProfile = AuthPlatformProfile.repositoryStandardEvidenceBacked().id,
        credentialVersion = 1,
    )
    private val liteCredential = AccountCredentialEnvelope(
        accountIdentity = AccountIdentity(AccountProvider.KUGOU, "42"),
        token = "lite-token",
        protocolProfile = LITE_CREDENTIAL_PROFILE,
        credentialVersion = 1,
    )
    private val device = InstallDeviceIdentity("i", "s", "12345", "uuid", "android", "dfid")

    @Test
    fun liteMvRegistryIsProductionRoutedAndContainsAllThreeScopedPurposes() {
        val policies = productionLiteMvCollectPolicies()
        val expected = setOf(MV_COLLECT_READ_PURPOSE, MV_COLLECT_MUTATE_PURPOSE, MV_CANCEL_MUTATE_PURPOSE)
        assertEquals(expected, policies.keys)
        assertTrue(policies.values.all { it.backend == KugouBackend.LITE })
    }

    @Test
    fun standardAndLiteReadPoliciesUseSeparateFixedProfiles() {
        val standard = KugouMvCollectStandardReadPolicy(clockSeconds = { 1700000000L })
            .prepare(readRequest(KugouBackend.STANDARD), standardCredential, device).request
        val lite = KugouMvCollectLiteReadPolicy(clockSeconds = { 1700000000L })
            .prepare(readRequest(KugouBackend.LITE), liteCredential, device).request

        assertEquals("1005", standard.url.queryParameter("appid"))
        assertEquals("20489", standard.url.queryParameter("clientver"))
        assertEquals("3116", lite.url.queryParameter("appid"))
        assertEquals("11440", lite.url.queryParameter("clientver"))
        assertEquals("1", standard.url.queryParameter("plat"))
        assertEquals("1", lite.url.queryParameter("plat"))
        for (request in listOf(standard, lite)) {
            assertNotNull(request.url.queryParameter("userid"))
            assertNotNull(request.url.queryParameter("token"))
            assertEquals("-", request.url.queryParameter("uuid"))
            assertNotNull(request.url.queryParameter("signature"))
        }
        assertTrue(standard.bodyText().contains("\"userid\":42"))
        assertTrue(standard.bodyText().contains("\"token\":\"standard-token\""))
        assertTrue(lite.bodyText().contains("\"token\":\"lite-token\""))
    }

    @Test
    fun mutationPoliciesAreOneShotEncryptedAndPurposeSeparated() {
        val collect = KugouMvCollectStandardCollectPolicy(
            clockSeconds = { 1700000000L },
            seedProvider = { "abcdef" },
        ).prepare(mutationRequest(MV_COLLECT_MUTATE_PURPOSE, MV_COLLECT_ENDPOINT), standardCredential, device).request
        val cancel = KugouMvCollectStandardCancelPolicy(
            clockSeconds = { 1700000000L },
            seedProvider = { "abcdef" },
        ).prepare(mutationRequest(MV_CANCEL_MUTATE_PURPOSE, MV_CANCEL_ENDPOINT), standardCredential, device).request

        assertEquals("collectservice.kugou.com", collect.url.host)
        assertEquals(MV_COLLECT_ENDPOINT, collect.url.encodedPath)
        assertEquals(MV_CANCEL_ENDPOINT, cancel.url.encodedPath)
        assertNotNull(collect.tag(KugouNoAutomaticReplay::class.java))
        assertTrue(requireNotNull(collect.body).isOneShot())
        assertFalse(collect.bodyText().contains("\"ctype\":2"))
        assertNull(collect.url.queryParameter("signature"))
        assertEquals("1005", collect.url.queryParameter("appid"))
        assertNotNull(collect.url.queryParameter("userid"))
        assertNotNull(collect.url.queryParameter("token"))
        assertEquals("-", collect.url.queryParameter("uuid"))
        assertTrue(requireNotNull(collect.header("User-Agent")).contains("/Care-wifi"))
        assertNotNull(collect.header("KG-THash"))
        assertNotNull(collect.header("clienttime"))
        assertTrue(requireNotNull(cancel.header("User-Agent")).contains("/UnCare-wifi"))
        val semantic = String(requireNotNull(standardCloudAesDecrypt(collect.bodyBytes(), "abcdef")))
        assertEquals("""{"ctype":2,"data":[{"obj_id":3520}]}""", semantic)
        assertTrue(requireNotNull(collect.url.queryParameter("p")).isNotBlank())
        assertTrue(requireNotNull(collect.url.queryParameter("key")).isNotBlank())
    }

    @Test
    fun liteMutationUses11440AndLiteCredentialAuthority() {
        val request = KugouMvCollectLiteCollectPolicy(
            clockSeconds = { 1700000000L },
            seedProvider = { "abcdef" },
        ).prepare(
            mutationRequest(MV_COLLECT_MUTATE_PURPOSE, MV_COLLECT_ENDPOINT, KugouBackend.LITE),
            liteCredential,
            device,
        ).request
        assertEquals("3116", request.url.queryParameter("appid"))
        assertEquals("11440", request.url.queryParameter("clientver"))
        assertNotNull(request.tag(KugouNoAutomaticReplay::class.java))
    }

    @Test
    fun liteMvCancelRequestConstructionAllowsPlaceholderDfidWithoutClaimingProviderAcceptance() {
        val request = KugouMvCollectLiteCancelPolicy(
            clockSeconds = { 1700000000L },
            seedProvider = { "abcdef" },
        ).prepare(
            mutationRequest(MV_CANCEL_MUTATE_PURPOSE, MV_CANCEL_ENDPOINT, KugouBackend.LITE),
            liteCredential,
            device.copy(dfid = null),
        ).request

        assertEquals("-", request.url.queryParameter("dfid"))
        assertEquals(MV_CANCEL_ENDPOINT, request.url.encodedPath)
        assertNotNull(request.tag(KugouNoAutomaticReplay::class.java))
    }

    @Test
    fun mvReadAndWritePoliciesAreRegisteredWithoutBuildTypeGate() {
        val production = productionAuthenticatedRequestPolicies()
        assertTrue(production.containsKey(MV_COLLECT_READ_PURPOSE))
        listOf(MV_COLLECT_MUTATE_PURPOSE, MV_CANCEL_MUTATE_PURPOSE).forEach {
            assertTrue(production.containsKey(it))
        }
    }

    @Test
    fun featureLayerCannotInjectCredentialsOrCrossBackendProfile() {
        val standardRead = KugouMvCollectStandardReadPolicy(clockSeconds = { 1700000000L })
        expectRejected {
            standardRead.prepare(
                readRequest(KugouBackend.STANDARD).copy(
                    body = """{"page":1,"pagesize":100,"token":"feature-token"}""",
                ),
                standardCredential,
                device,
            )
        }
        val standardCollect = KugouMvCollectStandardCollectPolicy(
            clockSeconds = { 1700000000L },
            seedProvider = { "abcdef" },
        )
        expectRejected {
            standardCollect.prepare(
                mutationRequest(MV_COLLECT_MUTATE_PURPOSE, MV_COLLECT_ENDPOINT).copy(
                    body = """{"ctype":2,"data":[{"obj_id":3520}],"token":"feature-token"}""",
                ),
                standardCredential,
                device,
            )
        }
        expectRejected {
            standardCollect.prepare(
                mutationRequest(MV_COLLECT_MUTATE_PURPOSE, MV_COLLECT_ENDPOINT, KugouBackend.LITE),
                standardCredential,
                device,
            )
        }
        expectRejected {
            KugouMvCollectLiteCollectPolicy(
                clockSeconds = { 1700000000L },
                seedProvider = { "abcdef" },
            ).prepare(
                mutationRequest(MV_COLLECT_MUTATE_PURPOSE, MV_COLLECT_ENDPOINT, KugouBackend.LITE),
                standardCredential,
                device,
            )
        }
    }

    @Test
    fun realOkHttpLoopbackNeverReplaysMutation() = runBlocking {
        for (mode in listOf("503", "307", "308", "421", "disconnect", "200")) {
            val prepared = KugouMvCollectStandardCollectPolicy(
                clockSeconds = { 1700000000L },
                seedProvider = { "abcdef" },
            ).prepare(mutationRequest(MV_COLLECT_MUTATE_PURPOSE, MV_COLLECT_ENDPOINT), standardCredential, device)
            val hits = AtomicInteger()
            val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0).apply {
                createContext(MV_COLLECT_ENDPOINT) { exchange ->
                    hits.incrementAndGet()
                    exchange.requestBody.readBytes()
                    when (mode) {
                        "503" -> {
                            exchange.responseHeaders.set("Retry-After", "0")
                            exchange.sendResponseHeaders(503, -1)
                        }
                        "307", "308" -> {
                            exchange.responseHeaders.set("Location", "http://127.0.0.1:${address.port}$MV_COLLECT_ENDPOINT")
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
                    .url("http://127.0.0.1:${server.address.port}$MV_COLLECT_ENDPOINT")
                    .build()
                OkHttpKugouAuthTransport(OkHttpClient()).execute(local)
                assertEquals("mode=$mode", 1, hits.get())
            } finally {
                server.stop(0)
            }
        }
    }

    private fun readRequest(backend: KugouBackend) = AuthenticatedRequest(
        backend = backend,
        purpose = MV_COLLECT_READ_PURPOSE,
        endpoint = MV_COLLECT_LIST_ENDPOINT,
        method = "POST",
        body = """{"page":1,"pagesize":100}""",
    )

    private fun mutationRequest(
        purpose: com.wenking.samoyedmusic.feature.account.auth.AuthenticatedRequestPurpose,
        endpoint: String,
        backend: KugouBackend = KugouBackend.STANDARD,
    ) = AuthenticatedRequest(
        backend = backend,
        purpose = purpose,
        endpoint = endpoint,
        method = "POST",
        body = """{"ctype":2,"data":[{"obj_id":3520}]}""",
    )

    private fun okhttp3.Request.bodyText(): String =
        Buffer().also { requireNotNull(body).writeTo(it) }.readUtf8()

    private fun okhttp3.Request.bodyBytes(): ByteArray =
        Buffer().also { requireNotNull(body).writeTo(it) }.readByteArray()

    private fun expectRejected(block: () -> Unit) {
        try {
            block()
            fail("Expected MV provider-wire rejection")
        } catch (_: UnacceptedAuthProviderWireException) {
            // expected
        }
    }
}
