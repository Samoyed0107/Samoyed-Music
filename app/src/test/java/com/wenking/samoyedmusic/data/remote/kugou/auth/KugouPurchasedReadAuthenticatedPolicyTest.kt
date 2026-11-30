package com.wenking.samoyedmusic.data.remote.kugou.auth

import com.google.gson.JsonParser
import com.sun.net.httpserver.HttpServer
import com.wenking.samoyedmusic.core.remote.KugouBackend
import com.wenking.samoyedmusic.feature.account.auth.AccountCredentialEnvelope
import com.wenking.samoyedmusic.feature.account.auth.AccountIdentity
import com.wenking.samoyedmusic.feature.account.auth.AccountProvider
import com.wenking.samoyedmusic.feature.account.auth.AuthGatewayResult
import com.wenking.samoyedmusic.feature.account.auth.AuthenticatedDispatchCoordinator
import com.wenking.samoyedmusic.feature.account.auth.InstallDeviceIdentity
import com.wenking.samoyedmusic.feature.account.auth.SessionGenerationAuthority
import com.wenking.samoyedmusic.feature.account.purchased.KugouPurchasedReadRequestFactory
import com.wenking.samoyedmusic.feature.account.purchased.PURCHASED_READ_PURPOSE
import java.net.InetSocketAddress
import java.net.Proxy
import java.nio.charset.StandardCharsets
import java.util.concurrent.CopyOnWriteArrayList
import kotlinx.coroutines.runBlocking
import okhttp3.ConnectionSpec
import okhttp3.OkHttpClient
import okio.Buffer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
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

    @Test
    fun defaultAuthTransportDoesNotFollowRedirectsOrForwardPurchasedReadToken() = runBlocking {
        val defaultClient = OkHttpKugouAuthTransport.defaultAuthClient()
        assertFalse(defaultClient.followRedirects)
        assertFalse(defaultClient.followSslRedirects)

        val prepared = KugouPurchasedReadAuthenticatedPolicy(clockSeconds = { 1_700_000_000L })
            .prepare(logical.songs(1, 20, KugouBackend.STANDARD), standardCredential, device)
            .request
        assertNull(prepared.tag(KugouNoRedirects::class.java))
        assertNull(prepared.tag(KugouNoAutomaticReplay::class.java))
        assertEquals("POST", prepared.method)
        assertEquals(standardCredential.token, prepared.url.queryParameter("token"))
        assertTrue(prepared.bodyText().contains(standardCredential.token))

        // Inherit defaultAuthClient()'s redirect settings verbatim; allow cleartext only for local loopback.
        val loopbackClient = defaultClient.newBuilder()
            .connectionSpecs(listOf(ConnectionSpec.CLEARTEXT))
            .proxy(Proxy.NO_PROXY)
            .build()
        try {
            for (redirectStatus in listOf(301, 302, 303, 307, 308)) {
                val originRequests = CopyOnWriteArrayList<RecordedLoopbackRequest>()
                val targetRequests = CopyOnWriteArrayList<RecordedLoopbackRequest>()
                val target = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
                target.createContext("/") { exchange ->
                    val body = exchange.requestBody.use { String(it.readBytes(), StandardCharsets.UTF_8) }
                    targetRequests += RecordedLoopbackRequest(
                        method = exchange.requestMethod,
                        query = exchange.requestURI.rawQuery.orEmpty(),
                        body = body,
                    )
                    val payload = """{"leaked":true}""".toByteArray(StandardCharsets.UTF_8)
                    exchange.sendResponseHeaders(200, payload.size.toLong())
                    exchange.responseBody.use { it.write(payload) }
                }
                val origin = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
                origin.createContext("/") { exchange ->
                    val body = exchange.requestBody.use { String(it.readBytes(), StandardCharsets.UTF_8) }
                    originRequests += RecordedLoopbackRequest(
                        method = exchange.requestMethod,
                        query = exchange.requestURI.rawQuery.orEmpty(),
                        body = body,
                    )
                    exchange.responseHeaders.set("Location", "http://127.0.0.1:${target.address.port}/redirected")
                    exchange.sendResponseHeaders(redirectStatus, -1)
                    exchange.close()
                }
                target.start()
                origin.start()
                try {
                    val localUrl = prepared.url.newBuilder()
                        .scheme("http")
                        .host("127.0.0.1")
                        .port(origin.address.port)
                        .build()
                    val localRequest = prepared.newBuilder().url(localUrl).build()

                    val cleartextRejected = OkHttpKugouAuthTransport().execute(localRequest)
                    assertTrue(cleartextRejected is AuthGatewayResult.Failure)
                    assertTrue(originRequests.isEmpty())

                    val result = OkHttpKugouAuthTransport(loopbackClient).execute(localRequest)
                    assertTrue("Expected Success for HTTP $redirectStatus but got $result", result is AuthGatewayResult.Success)
                    val response = result as AuthGatewayResult.Success
                    assertEquals("HTTP $redirectStatus must not be followed", redirectStatus, response.value.statusCode)
                    assertEquals(1, originRequests.size)
                    assertEquals("POST", originRequests.single().method)
                    assertTrue(originRequests.single().query.contains(standardCredential.token))
                    assertTrue(originRequests.single().body.contains(standardCredential.token))
                    assertTrue(
                        "Redirect target must never receive HTTP $redirectStatus follow-up",
                        targetRequests.isEmpty(),
                    )
                } finally {
                    origin.stop(0)
                    target.stop(0)
                }
            }
        } finally {
            loopbackClient.connectionPool.evictAll()
            loopbackClient.dispatcher.executorService.shutdown()
        }
    }

    @Test
    fun authenticatedAdmissionDisablesRedirectsEvenOnCustomClient() = runBlocking {
        val prepared = KugouPurchasedReadAuthenticatedPolicy(clockSeconds = { 1_700_000_000L })
            .prepare(logical.songs(1, 20, KugouBackend.STANDARD), standardCredential, device)
            .request
        val originRequests = CopyOnWriteArrayList<RecordedLoopbackRequest>()
        val targetRequests = CopyOnWriteArrayList<RecordedLoopbackRequest>()
        val target = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        target.createContext("/") { exchange ->
            val body = exchange.requestBody.use { String(it.readBytes(), StandardCharsets.UTF_8) }
            targetRequests += RecordedLoopbackRequest(
                method = exchange.requestMethod,
                query = exchange.requestURI.rawQuery.orEmpty(),
                body = body,
            )
            exchange.sendResponseHeaders(200, -1)
            exchange.close()
        }
        val origin = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        origin.createContext("/") { exchange ->
            val body = exchange.requestBody.use { String(it.readBytes(), StandardCharsets.UTF_8) }
            originRequests += RecordedLoopbackRequest(
                method = exchange.requestMethod,
                query = exchange.requestURI.rawQuery.orEmpty(),
                body = body,
            )
            exchange.responseHeaders.set("Location", "http://127.0.0.1:${target.address.port}/redirected")
            exchange.sendResponseHeaders(307, -1)
            exchange.close()
        }
        target.start()
        origin.start()
        val redirectingCustomClient = OkHttpClient.Builder().proxy(Proxy.NO_PROXY).build()
        assertTrue(redirectingCustomClient.followRedirects)
        try {
            val localUrl = prepared.url.newBuilder()
                .scheme("http")
                .host("127.0.0.1")
                .port(origin.address.port)
                .build()
            val localRequest = prepared.newBuilder().url(localUrl).build()
            val authority = SessionGenerationAuthority()
            val coordinator = AuthenticatedDispatchCoordinator(Any(), authority)
            val admission = coordinator.binding(authority.advance(), KugouBackend.STANDARD)

            val response = OkHttpKugouAuthTransport(redirectingCustomClient)
                .executeAuthenticated(localRequest, admission) as AuthGatewayResult.Success
            assertEquals(307, response.value.statusCode)
            assertEquals(1, originRequests.size)
            assertTrue(targetRequests.isEmpty())
        } finally {
            redirectingCustomClient.connectionPool.evictAll()
            redirectingCustomClient.dispatcher.executorService.shutdown()
            origin.stop(0)
            target.stop(0)
        }
    }

    @Test
    fun purchasedReadOrdinary200OkFlowPassesThroughDefaultAuthTransport() = runBlocking {
        val prepared = KugouPurchasedReadAuthenticatedPolicy(clockSeconds = { 1_700_000_000L })
            .prepare(logical.songs(1, 20, KugouBackend.STANDARD), standardCredential, device)
            .request
        val expectedBody = """{"status":1,"errcode":0,"data":{"lists":[]}}"""
        val originRequests = CopyOnWriteArrayList<RecordedLoopbackRequest>()
        val origin = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        origin.createContext("/") { exchange ->
            val body = exchange.requestBody.use { String(it.readBytes(), StandardCharsets.UTF_8) }
            originRequests += RecordedLoopbackRequest(
                method = exchange.requestMethod,
                query = exchange.requestURI.rawQuery.orEmpty(),
                body = body,
            )
            val bytes = expectedBody.toByteArray(StandardCharsets.UTF_8)
            exchange.responseHeaders.set("Content-Type", "application/json; charset=UTF-8")
            exchange.sendResponseHeaders(200, bytes.size.toLong())
            exchange.responseBody.use { it.write(bytes) }
        }
        origin.start()
        val loopbackClient = OkHttpKugouAuthTransport.defaultAuthClient().newBuilder()
            .connectionSpecs(listOf(ConnectionSpec.CLEARTEXT))
            .proxy(Proxy.NO_PROXY)
            .build()
        try {
            val localUrl = prepared.url.newBuilder()
                .scheme("http")
                .host("127.0.0.1")
                .port(origin.address.port)
                .build()
            val result = OkHttpKugouAuthTransport(loopbackClient)
                .execute(prepared.newBuilder().url(localUrl).build()) as AuthGatewayResult.Success
            assertEquals(200, result.value.statusCode)
            assertEquals(expectedBody, result.value.body)
            assertEquals(1, originRequests.size)
            assertEquals("POST", originRequests.single().method)
        } finally {
            loopbackClient.connectionPool.evictAll()
            loopbackClient.dispatcher.executorService.shutdown()
            origin.stop(0)
        }
    }

    private data class RecordedLoopbackRequest(
        val method: String,
        val query: String,
        val body: String,
    )

    private fun okhttp3.Request.bodyText(): String =
        Buffer().also { requireNotNull(body).writeTo(it) }.readUtf8()
}
