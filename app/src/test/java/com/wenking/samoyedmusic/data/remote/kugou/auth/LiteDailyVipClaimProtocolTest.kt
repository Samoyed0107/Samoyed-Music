package com.wenking.samoyedmusic.data.remote.kugou.auth

import com.sun.net.httpserver.HttpServer
import com.wenking.samoyedmusic.core.remote.KugouBackend
import com.wenking.samoyedmusic.feature.account.auth.AccountCredentialEnvelope
import com.wenking.samoyedmusic.feature.account.auth.AccountIdentity
import com.wenking.samoyedmusic.feature.account.auth.AccountProvider
import com.wenking.samoyedmusic.feature.account.auth.AuthFailure
import com.wenking.samoyedmusic.feature.account.auth.AuthGatewayResult
import com.wenking.samoyedmusic.feature.account.auth.AuthenticatedResponse
import com.wenking.samoyedmusic.feature.account.auth.InstallDeviceIdentity
import java.net.InetSocketAddress
import java.security.MessageDigest
import java.time.LocalDate
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.test.runTest
import okhttp3.OkHttpClient
import okhttp3.Request
import okio.Buffer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LiteDailyVipClaimProtocolTest {
    private val device = InstallDeviceIdentity("install", "seed", "123", "uuid", "fixture", null)
    private val credential = AccountCredentialEnvelope(
        accountIdentity = AccountIdentity(AccountProvider.KUGOU, "42"),
        token = "synthetic-lite-token",
        protocolProfile = LITE_CREDENTIAL_PROFILE,
        credentialVersion = 1,
    )
    private val logical = liteDailyVipClaimRequest(LocalDate.of(2026, 11, 25))
    private val factory = KugouLiteVipWireFactory { 1_795_574_400L }

    @Test
    fun liteGatewaySendsOneClosedFormPostUsingTheInstalledDeviceAndIndependentSignature() = runTest {
        val seen = mutableListOf<Request>()
        val gateway = KugouLiteAuthProviderGateway(
            transport = KugouAuthTransport { request ->
                seen += request
                AuthGatewayResult.Success(KugouAuthHttpResponse(200, """{"status":1}"""))
            },
            vipWireFactory = factory,
        )
        val response = gateway.authenticatedExecutor(credential, device).execute(logical)
        assertEquals(LiteDailyVipClaimOutcome.CLAIMED, parseLiteDailyVipClaim(response))

        val request = seen.single()
        val body = requireNotNull(request.body)
        val buffer = Buffer()
        body.writeTo(buffer)
        assertEquals("", buffer.readUtf8())
        assertEquals("application/x-www-form-urlencoded", body.contentType().toString())
        assertTrue(body.isOneShot())
        assertNotNull(request.tag(KugouNoAutomaticReplay::class.java))
        assertNotNull(request.tag(KugouAuthResponseLimit::class.java))
        assertEquals("POST", request.method)
        assertEquals("https", request.url.scheme)
        assertEquals("gateway.kugou.com", request.url.host)
        assertEquals("/youth/v1/recharge/receive_vip_listen_song", request.url.encodedPath)
        val expected = mapOf(
            "appid" to "3116", "clientver" to "11440", "clienttime" to "1795574400",
            "source_id" to "90139", "receive_day" to "2026-11-25", "userid" to "42",
            "token" to "synthetic-lite-token", "mid" to "123", "dfid" to "-", "uuid" to "-",
        )
        val query = request.url.queryParameterNames.associateWith(request.url::queryParameter)
        assertEquals(expected, query - "signature")
        assertEquals(independentSignature(expected), query["signature"])
        assertEquals("token=synthetic-lite-token; userid=42; dfid=-; KUGOU_API_MID=123", request.header("Cookie"))
    }

    @Test
    fun malformedLogicalRequestsAndCrossBackendClaimsNeverReachTransport() = runTest {
        val gateway = KugouLiteAuthProviderGateway(
            transport = KugouAuthTransport { error("Out-of-contract request reached transport.") },
            vipWireFactory = factory,
        )
        val executor = gateway.authenticatedExecutor(credential, device)
        val unsupported = listOf(
            logical.copy(endpoint = "/youth/v1/listen_song/upgrade_vip_reward"),
            logical.copy(endpoint = "https://other.example/"),
            logical.copy(method = "GET"),
            logical.copy(query = logical.query + ("source_id" to "90137")),
            logical.copy(query = logical.query + ("token" to "other-token")),
            logical.copy(query = mapOf("receive_day" to "2026-02-30")),
            logical.copy(query = mapOf("receive_day" to "+02026-11-25")),
            logical.copy(body = ""),
            logical.copy(binaryBody = byteArrayOf()),
        )
        for (request in unsupported) assertEquals(400, executor.execute(request).statusCode)
        assertEquals(409, executor.execute(logical.copy(backend = KugouBackend.STANDARD)).statusCode)
        assertEquals(
            409,
            gateway.authenticatedExecutor(credential.copy(protocolProfile = "kugou-standard-android"), device)
                .execute(logical).statusCode,
        )
    }

    @Test
    fun oneShotPostIsNeverReplayedByOkHttpOnRetryAfterZeroOrRedirect() = runTest {
        for (status in listOf(503, 307)) {
            val exchanges = AtomicInteger()
            val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
            server.createContext("/") { exchange ->
                exchanges.incrementAndGet()
                exchange.requestBody.use { it.readBytes() }
                exchange.responseHeaders.set("Retry-After", "0")
                exchange.responseHeaders.set("Location", "/redirected")
                exchange.sendResponseHeaders(status, -1)
                exchange.close()
            }
            server.start()
            try {
                val request = factory.prepare(logical, credential, device).newBuilder()
                    .url("http://127.0.0.1:${server.address.port}/claim")
                    .build()
                val rejectedCleartext = OkHttpKugouAuthTransport().execute(request)
                assertTrue(rejectedCleartext is AuthGatewayResult.Failure)
                assertEquals(0, exchanges.get())
                val response = OkHttpKugouAuthTransport(OkHttpClient()).execute(request) as AuthGatewayResult.Success
                assertEquals(status, response.value.statusCode)
                assertEquals(1, exchanges.get())
            } finally {
                server.stop(0)
            }
        }
    }

    @Test
    fun onlyExplicitProviderConfirmationCountsAsClaimed() {
        val cases = listOf(
            """{"status":1}""" to LiteDailyVipClaimOutcome.CLAIMED,
            """{"status":"1","error_code":0}""" to LiteDailyVipClaimOutcome.CLAIMED,
            """{"status":0,"error_code":131001}""" to LiteDailyVipClaimOutcome.ALREADY_CLAIMED,
            """{"status":0,"error_code":"20028"}""" to LiteDailyVipClaimOutcome.RESTRICTED,
            """{"status":0,"error_code":34139}""" to LiteDailyVipClaimOutcome.RESTRICTED,
            """{"status":0,"error_code":20017}""" to LiteDailyVipClaimOutcome.AUTH_REJECTED,
            """{"status":0,"error_code":999}""" to LiteDailyVipClaimOutcome.PROVIDER_REJECTED,
            """{"status":1,"error_code":999}""" to LiteDailyVipClaimOutcome.UNKNOWN_RESPONSE,
            """{"status":1.5}""" to LiteDailyVipClaimOutcome.UNKNOWN_RESPONSE,
            """{"status":1,"status":1}""" to LiteDailyVipClaimOutcome.UNKNOWN_RESPONSE,
            """{"status":1}garbage""" to LiteDailyVipClaimOutcome.UNKNOWN_RESPONSE,
            """{status:1}""" to LiteDailyVipClaimOutcome.UNKNOWN_RESPONSE,
            """{"data":{"status":1}}""" to LiteDailyVipClaimOutcome.UNKNOWN_RESPONSE,
        )
        for ((body, outcome) in cases) assertEquals(body, outcome, parseLiteDailyVipClaim(AuthenticatedResponse(200, body)))
        assertEquals(
            LiteDailyVipClaimOutcome.AUTH_REJECTED,
            parseLiteDailyVipClaim(AuthenticatedResponse(401, """{"status":1}""")),
        )
        assertEquals(
            LiteDailyVipClaimOutcome.ALREADY_CLAIMED,
            parseLiteDailyVipClaim(AuthenticatedResponse(409, """{"status":0,"error_code":131001}""")),
        )
        assertEquals(
            LiteDailyVipClaimOutcome.PROVIDER_REJECTED,
            parseLiteDailyVipClaim(AuthenticatedResponse(409, """{"status":1}""")),
        )
        assertEquals(
            LiteDailyVipClaimOutcome.RESTRICTED,
            parseLiteDailyVipClaim(AuthenticatedResponse(200, """{"status":1}""", safeProviderHeaders = mapOf("SsaCode" to "fixture"))),
        )
        assertEquals(
            LiteDailyVipClaimOutcome.TRANSPORT_FAILURE,
            parseLiteDailyVipClaim(AuthenticatedResponse(599, "", transportFailure = AuthFailure.Network)),
        )
        assertEquals(
            LiteDailyVipClaimOutcome.UNKNOWN_RESPONSE,
            parseLiteDailyVipClaim(AuthenticatedResponse(503, """{"status":1}""")),
        )
    }

    private fun independentSignature(params: Map<String, String>): String {
        val salt = "LnT6xpN3khm36zse0QzvmgTZ3waWdRSA"
        val canonical = params.toSortedMap().entries.joinToString("") { (key, value) -> "$key=$value" }
        return MessageDigest.getInstance("MD5").digest("$salt$canonical$salt".toByteArray())
            .joinToString("") { "%02x".format(it.toInt() and 0xff) }
    }
}
