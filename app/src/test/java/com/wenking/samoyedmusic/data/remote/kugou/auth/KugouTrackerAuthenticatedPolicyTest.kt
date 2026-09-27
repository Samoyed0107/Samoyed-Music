package com.wenking.samoyedmusic.data.remote.kugou.auth

import com.wenking.samoyedmusic.core.model.AudioQuality
import com.wenking.samoyedmusic.data.remote.kugou.KugouRequestSigner
import com.wenking.samoyedmusic.data.remote.kugou.KugouTrackerBehavior
import com.wenking.samoyedmusic.feature.account.auth.AccountCredentialEnvelope
import com.wenking.samoyedmusic.feature.account.auth.AccountIdentity
import com.wenking.samoyedmusic.feature.account.auth.AccountProvider
import com.wenking.samoyedmusic.feature.account.auth.AuthenticatedRequest
import com.wenking.samoyedmusic.feature.account.auth.InstallDeviceIdentity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class KugouTrackerAuthenticatedPolicyTest {
    private val credential = AccountCredentialEnvelope(
        accountIdentity = AccountIdentity(AccountProvider.KUGOU, "424242"),
        token = "synthetic-token",
        credentialVersion = 1,
    )
    private val device = InstallDeviceIdentity(
        installationId = "install-1",
        providerSeed = "provider-seed",
        mid = "0123456789abcdef0123456789abcdef",
        uuid = "uuid-1",
        deviceCode = "android-test",
        dfid = "dfid-1",
    )

    @Test
    fun productionPolicy_preparesFrozenSecureStandardTrackerWireFromCanonicalCredentialAndDevice() {
        val policy = productionAuthenticatedRequestPolicies().getValue(KUGOU_TRACKER_SOURCE_AUTHENTICATED_PURPOSE)
        val prepared = policy.prepare(
            kugouAuthenticatedTrackerRequest(
                fileHash = HASH.uppercase(),
                requestedQuality = AudioQuality.HighQuality,
                behavior = KugouTrackerBehavior.Play,
            ),
            credential,
            device,
        ).request

        assertEquals("GET", prepared.method)
        assertEquals("https", prepared.url.scheme)
        assertEquals("gateway.kugou.com", prepared.url.host)
        assertEquals("/v5/url", prepared.url.encodedPath)
        assertEquals("trackercdn.kugou.com", prepared.header("x-router"))
        assertEquals("424242", prepared.url.queryParameter("userid"))
        assertEquals("synthetic-token", prepared.url.queryParameter("token"))
        assertEquals(device.mid, prepared.url.queryParameter("mid"))
        assertEquals(device.uuid, prepared.url.queryParameter("uuid"))
        assertEquals(device.dfid, prepared.url.queryParameter("dfid"))
        assertEquals(HASH, prepared.url.queryParameter("hash"))
        assertEquals("320", prepared.url.queryParameter("quality"))
        assertEquals("play", prepared.url.queryParameter("behavior"))
        assertFalse(prepared.url.toString().startsWith("http://"))

        val unsigned = prepared.url.queryParameterNames
            .filterNot { it == "signature" }
            .associateWith { name -> requireNotNull(prepared.url.queryParameter(name)) }
        assertEquals(prepared.url.queryParameter("signature"), KugouRequestSigner.sign(unsigned))
    }

    @Test
    fun authenticatedTrackerLogicalRequest_isNarrowAndPolicyRejectsWrongEndpoint() {
        val logical = kugouAuthenticatedTrackerRequest(HASH, AudioQuality.HiRes, KugouTrackerBehavior.Download)
        assertEquals(KUGOU_TRACKER_SOURCE_AUTHENTICATED_PURPOSE, logical.purpose)
        assertEquals(KUGOU_TRACKER_SOURCE_ENDPOINT, logical.endpoint)
        assertEquals("GET", logical.method)
        assertEquals(setOf("hash", "quality", "behavior"), logical.query.keys)
        assertEquals("download", logical.query.getValue("behavior"))

        val policy = productionAuthenticatedRequestPolicies().getValue(KUGOU_TRACKER_SOURCE_AUTHENTICATED_PURPOSE)
        val error = assertThrows(UnacceptedAuthProviderWireException::class.java) {
            policy.prepare(
                AuthenticatedRequest(
                    purpose = KUGOU_TRACKER_SOURCE_AUTHENTICATED_PURPOSE,
                    endpoint = "https://tracker.kugou.com/v5/url",
                    query = logical.query,
                ),
                credential,
                device,
            )
        }
        assertTrue(error.message.orEmpty().contains("endpoint", ignoreCase = true))
    }

    private companion object {
        const val HASH = "e255c7511aed08294d531664b0be6805"
    }
}
