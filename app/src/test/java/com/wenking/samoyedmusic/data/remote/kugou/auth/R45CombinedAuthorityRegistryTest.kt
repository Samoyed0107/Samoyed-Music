package com.wenking.samoyedmusic.data.remote.kugou.auth

import com.google.gson.JsonParser
import com.wenking.samoyedmusic.data.remote.kugou.video.StandardMvBehavior
import com.wenking.samoyedmusic.data.remote.kugou.video.StandardMvClaim
import com.wenking.samoyedmusic.data.remote.kugou.video.StandardMvPrivilegeContract
import com.wenking.samoyedmusic.feature.account.auth.*
import okio.Buffer
import org.junit.Assert.*
import org.junit.Test

class R45CombinedAuthorityRegistryTest {
    private val credential = AccountCredentialEnvelope(
        AccountIdentity(AccountProvider.KUGOU, "42"), "synthetic-token", credentialVersion = 1,
    )
    private val device = InstallDeviceIdentity("install", "seed", "test-mid", "test-uuid", "test-device", "test-dfid")
    private val hash = "0123456789abcdef0123456789abcdef"

    @Test fun audioDownloadAndBothMvPurposesRetainTheirOwnProductionHandlers() {
        val policies = productionAuthenticatedRequestPolicies()
        val purposes = listOf(STANDARD_DOWNLOAD_PRIVILEGE_PURPOSE,
            StandardMvBehavior.PLAY.purpose, StandardMvBehavior.DOWNLOAD.purpose)
        assertEquals(3, purposes.toSet().size)
        assertTrue(policies[STANDARD_DOWNLOAD_PRIVILEGE_PURPOSE] is KugouDownloadPrivilegeAuthenticatedPolicy)
        val audio = standardDownloadPrivilegeRequest(hash, "123", "456", 1)
        val audioWire = policies.getValue(audio.purpose).prepare(audio, credential, device).request
        assertEquals("/v1/get_res_privilege/lite", audioWire.url.encodedPath)
        assertEquals("download", body(audioWire)["behavior"].asString)
        assertEquals("audio", body(audioWire)["resource"].asJsonArray[0].asJsonObject["type"].asString)
        for (behavior in StandardMvBehavior.entries) {
            assertTrue(policies[behavior.purpose] is StandardMvAuthenticatedPolicy)
            val mv = StandardMvPrivilegeContract.request(StandardMvClaim("123", 2, hash, behavior, 10))
            val wire = policies.getValue(behavior.purpose).prepare(mv, credential, device).request
            assertEquals("/v1/get_video_privilege", wire.url.encodedPath)
            assertEquals(behavior.wireValue, body(wire)["behavior"].asString)
            rejected { policies.getValue(audio.purpose).prepare(mv, credential, device) }
            rejected { policies.getValue(behavior.purpose).prepare(audio, credential, device) }
        }
    }

    private fun body(request: okhttp3.Request) = JsonParser.parseString(
        Buffer().also { request.body!!.writeTo(it) }.readUtf8(),
    ).asJsonObject

    private fun rejected(action: () -> Any) {
        try { action(); fail("A different media authority contract was accepted") }
        catch (_: UnacceptedAuthProviderWireException) { }
    }
}
