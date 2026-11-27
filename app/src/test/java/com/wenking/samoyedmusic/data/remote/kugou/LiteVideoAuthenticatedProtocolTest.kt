package com.wenking.samoyedmusic.data.remote.kugou

import com.google.gson.JsonParser
import com.wenking.samoyedmusic.core.remote.KugouBackend
import com.wenking.samoyedmusic.data.remote.kugou.auth.*
import com.wenking.samoyedmusic.feature.account.auth.*
import kotlinx.coroutines.test.runTest
import okio.Buffer
import org.junit.Assert.*
import org.junit.Test

class LiteVideoAuthenticatedProtocolTest {
    private val hash = "0123456789ABCDEF0123456789ABCDEF"
    private val id = LiteSearchMvId(LiteVideoBackend.LITE, LiteVideoLeafPolicy.REAL_SEARCH_ID_PROOF, "117613")
    private val device = InstallDeviceIdentity("install", "seed", "12345678901234567890", "uuid", "lite", "DFID123456789")
    private val credential = AccountCredentialEnvelope(AccountIdentity(AccountProvider.KUGOU, "12345"), "account-token", protocolProfile = LITE_CREDENTIAL_PROFILE, credentialVersion = 1)
    private val ctx = LiteVideoDeviceContext(LiteVideoBackend.LITE, LiteVideoContextKind.REGISTERED_LITE_529, LiteVideoEndpointProfile.ACCEPTED_LITE_529_FOREGROUND, device.mid, device.dfid!!)
    private fun body(request: okhttp3.Request) = Buffer().also { request.body!!.writeTo(it) }.readUtf8()

    @Test fun authenticatedDownloadUsesActualIdentityAndSignsFinalBody() {
        val logical = liteVideoAuthenticatedRequest(LiteVideoAuthenticatedOperation.DOWNLOAD_PRIVILEGE, id.value, hash, vip = 7)
        val wire = LiteVideoAuthenticatedPolicy { 1790000000L }.prepare(logical, credential, device).request
        val json = JsonParser.parseString(body(wire)).asJsonObject
        assertEquals("download", json["behavior"].asString)
        assertEquals(12345L, json["userid"].asLong)
        assertEquals("account-token", json["token"].asString)
        assertEquals(7, json["vip"].asInt)
        assertEquals(device.mid, json["mid"].asString)
        assertEquals(device.dfid, json["dfid"].asString)
        val query = wire.url.queryParameterNames.filter { it != "signature" }.associateWith { wire.url.queryParameter(it)!! }
        assertEquals(KugouSigningProfile.LITE_ANDROID.sign(query, body(wire)), wire.url.queryParameter("signature"))
        assertFalse(wire.url.queryParameter("signature") == KugouSigningProfile.LITE_ANDROID.sign(query, body(wire).replace("account-token", "")))
    }

    @Test fun sourceKeyIncludesCurrentUserAndUnknownVipIsOmitted() {
        val factory = LiteVideoAuthenticatedPolicy { 1790000000L }
        val source = factory.prepare(liteVideoAuthenticatedRequest(LiteVideoAuthenticatedOperation.DOWNLOAD_SOURCE, id.value, hash), credential, device).request
        assertEquals("12345", source.url.queryParameter("userid"))
        assertEquals("account-token", source.url.queryParameter("token"))
        assertEquals(LiteVideoLeafPolicy.md5(hash + LiteVideoLeafPolicy.SOURCE_KEY_SALT + "3116" + device.mid + "12345"), source.url.queryParameter("key"))
        val privilege = factory.prepare(liteVideoAuthenticatedRequest(LiteVideoAuthenticatedOperation.PLAY_PRIVILEGE, id.value, hash), credential, device.copy(dfid = null)).request
        val json = JsonParser.parseString(body(privilege)).asJsonObject
        assertFalse(json.has("vip"))
        assertEquals("-", json["dfid"].asString)
    }

    @Test fun rejectsStandardCredentialAndForeignRequestDestination() {
        val logical = liteVideoAuthenticatedRequest(LiteVideoAuthenticatedOperation.DOWNLOAD_PRIVILEGE, id.value, hash)
        val factory = LiteVideoAuthenticatedPolicy { 1790000000L }
        assertThrows(IllegalArgumentException::class.java) { factory.prepare(logical, credential.copy(protocolProfile = "kugou-standard-android"), device) }
        assertThrows(IllegalArgumentException::class.java) { factory.prepare(logical.copy(backend = KugouBackend.STANDARD), credential, device) }
        assertThrows(IllegalArgumentException::class.java) { factory.prepare(logical.copy(endpoint = "https://evil.example/"), credential, device) }
    }

    @Test fun defaultLiteGatewayActuallyRegistersMvAuthenticatedPolicy() = runTest {
        var sent: okhttp3.Request? = null
        val gateway = KugouLiteAuthProviderGateway(transport = KugouAuthTransport { request ->
            sent = request
            AuthGatewayResult.Success(KugouAuthHttpResponse(200, "provider-download-response"))
        })
        val response = gateway.authenticatedExecutor(credential, device).execute(
            liteVideoAuthenticatedRequest(LiteVideoAuthenticatedOperation.DOWNLOAD_PRIVILEGE, id.value, hash, 7),
        )
        assertEquals(200, response.statusCode)
        assertEquals("provider-download-response", response.body)
        val json = JsonParser.parseString(body(requireNotNull(sent))).asJsonObject
        assertEquals("account-token", json["token"].asString)
        assertEquals("download", json["behavior"].asString)
    }

    @Test fun accountProjectionFencesLogoutAndGenerationChange() {
        val original = LiteVideoRealPlaybackAuthority(ctx, "device", 0, "install", 0)
        val a = context(1)
        val b = context(2)
        val bound = original.withLiteAccount(a)
        assertNotEquals(original, bound)
        assertNotEquals(bound, original.withLiteAccount(b))
        assertEquals(a, bound.deviceContext.authenticatedContext)
        assertEquals(original, original.withLiteAccount(null))
    }

    @Test fun equivalentRepublishedAccountContextDoesNotRetireSameSession() {
        val original = LiteVideoRealPlaybackAuthority(ctx, "device", 0, "install", 0)
        val first = context(1)
        val republished = first.copy(executor = AuthenticatedRequestExecutor { AuthenticatedResponse(409, "republished executor") })
        assertNotSame(first.executor, republished.executor)
        assertEquals(original.withLiteAccount(first), original.withLiteAccount(republished))
        assertNotEquals(original.withLiteAccount(first), original.withLiteAccount(republished.copy(
            deviceContext = republished.deviceContext.copy(mid = "9876543210"),
        )))
    }

    @Test fun productionExecutorRoutesCapturedAccountThroughExistingAuthAndHydratesVip() = runTest {
        val requests = mutableListOf<AuthenticatedRequest>()
        val account = context(1, AuthenticatedRequestExecutor { logical ->
            requests += logical
            if (logical.purpose == LITE_VIP_ENTITLEMENT_PURPOSE) AuthenticatedResponse(200, """{"status":1,"error_code":0,"data":{"userid":12345,"vip_type":7}}""")
            else AuthenticatedResponse(200, "download-reply")
        })
        val current = ctx.copy(authenticatedContext = account)
        val prepared = LiteVideoDirectSourceLeaf { 1790000000L }.downloadPrivilege(current,
            LiteVideoQualifiedHash.Privilege(LiteVideoBackend.LITE, hash, current.endpointProfile, LiteVideoHashQualification.PROVIDER_DETAIL_RENDITION), id)
        val reply = OkHttpLiteVideoProviderHttpExecutor().execute(prepared.request)
        assertEquals("download-reply", reply.body)
        assertEquals(listOf(LITE_VIP_ENTITLEMENT_PURPOSE, LITE_VIDEO_AUTHENTICATED_PURPOSE), requests.map { it.purpose })
        assertEquals("7", requests.last().query["vip"])
        assertEquals("DOWNLOAD_PRIVILEGE", requests.last().query["operation"])
    }

    @Test fun authenticatedPlaybackPreservesExistingRequestCountWithoutEntitlementRoundTrip() {
        val requests = mutableListOf<AuthenticatedRequest>()
        val account = context(1, AuthenticatedRequestExecutor { request ->
            requests += request
            AuthenticatedResponse(200, "play-reply")
        })
        val current = ctx.copy(authenticatedContext = account)
        val request = LiteVideoDirectSourceLeaf { 1790000000L }.privilege(current,
            LiteVideoQualifiedHash.Privilege(LiteVideoBackend.LITE, hash, current.endpointProfile, LiteVideoHashQualification.PROVIDER_DETAIL_RENDITION), id)
        assertEquals("play-reply", OkHttpLiteVideoProviderHttpExecutor().execute(request.request).body)
        assertEquals(1, requests.size)
        assertEquals("PLAY_PRIVILEGE", requests.single().query["operation"])
        assertFalse(requests.single().query.containsKey("vip"))
    }

    private fun context(generation: Long, executor: AuthenticatedRequestExecutor = AuthenticatedRequestExecutor { AuthenticatedResponse(409, "stale") }) = AuthenticatedRequestContext(
        credential.accountIdentity, SessionGeneration(generation, KugouSessionNamespace.LITE), AccountProvider.KUGOU,
        device.authenticatedDeviceContext(), executor, KugouSessionNamespace.LITE,
    )
}
