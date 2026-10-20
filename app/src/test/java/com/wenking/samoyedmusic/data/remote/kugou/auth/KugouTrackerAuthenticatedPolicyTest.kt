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
    @Test
    fun downloadDoesNotRequestUnadvertisedOggTranscode() {
        val policy = productionAuthenticatedRequestPolicies().getValue(KUGOU_TRACKER_SOURCE_AUTHENTICATED_PURPOSE)
        AudioQuality.providerRequestable.forEach { quality ->
            val prepared = policy.prepare(
                kugouAuthenticatedTrackerRequest(
                    albumAudioId = "32100650", albumId = null, fileHash = HASH,
                    requestedQuality = quality, behavior = KugouTrackerBehavior.Download,
                    trackAuthorization = "synthetic-track-auth", openTime = "1700000000",
                ), credential, device,
            ).request
            assertEquals("download", prepared.url.queryParameter("behavior"))
            assertEquals("0", prepared.url.queryParameter("need_ogg"))
            assertEquals(HASH, prepared.url.queryParameter("hash"))
            val unsigned = prepared.url.queryParameterNames.filterNot { it == "signature" }
                .associateWith { requireNotNull(prepared.url.queryParameter(it)) }
            assertEquals(KugouRequestSigner.sign(unsigned), prepared.url.queryParameter("signature"))
        }
    }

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
                albumAudioId = "32100650",
                albumId = "966846",
                fileHash = HASH.uppercase(),
                requestedQuality = AudioQuality.HighQuality,
                behavior = KugouTrackerBehavior.Play,
                trackAuthorization = "synthetic-track-auth",
                openTime = "1700000000",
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
        assertEquals("32100650", prepared.url.queryParameter("album_audio_id"))
        assertEquals("966846", prepared.url.queryParameter("album_id"))
        assertEquals("synthetic-track-auth", prepared.url.queryParameter("auth"))
        assertEquals("1700000000", prepared.url.queryParameter("open_time"))
        assertEquals("51", prepared.url.queryParameter("module_id"))
        assertEquals("0", prepared.url.queryParameter("mtype"))
        assertEquals("0", prepared.url.queryParameter("ptype"))
        assertEquals("1", prepared.url.queryParameter("need_ogg"))
        assertEquals("0", prepared.url.queryParameter("need_m"))
        assertEquals("1005", prepared.url.queryParameter("appid"))
        assertEquals("2", prepared.url.queryParameter("pid"))
        assertEquals("11561", prepared.url.queryParameter("clientver"))
        assertEquals("11430", prepared.url.queryParameter("version"))
        assertFalse(prepared.url.toString().startsWith("http://"))

        val unsigned = prepared.url.queryParameterNames
            .filterNot { it == "signature" }
            .associateWith { name -> requireNotNull(prepared.url.queryParameter(name)) }
        assertEquals(prepared.url.queryParameter("signature"), KugouRequestSigner.sign(unsigned))
    }

    @Test
    fun authenticatedTrackerLogicalRequest_isNarrowAndPolicyRejectsWrongEndpoint() {
        val logical = kugouAuthenticatedTrackerRequest(
            albumAudioId = "32100650",
            albumId = null,
            fileHash = HASH,
            requestedQuality = AudioQuality.HiRes,
            behavior = KugouTrackerBehavior.Download,
            trackAuthorization = "synthetic-track-auth",
            openTime = "1700000000",
        )
        assertEquals(KUGOU_TRACKER_SOURCE_AUTHENTICATED_PURPOSE, logical.purpose)
        assertEquals(KUGOU_TRACKER_SOURCE_ENDPOINT, logical.endpoint)
        assertEquals("GET", logical.method)
        assertEquals(
            setOf("album_audio_id", "hash", "quality", "behavior", "auth", "open_time"),
            logical.query.keys,
        )
        assertEquals("download", logical.query.getValue("behavior"))

        val policy = productionAuthenticatedRequestPolicies().getValue(KUGOU_TRACKER_SOURCE_AUTHENTICATED_PURPOSE)
        val error = assertThrows(UnacceptedAuthProviderWireException::class.java) {
            policy.prepare(
                AuthenticatedRequest(
                    backend = com.wenking.samoyedmusic.core.remote.KugouBackend.STANDARD,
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

    @Test
    fun authenticatedTracker_doesNotFabricateZeroCatalogIds() {
        val prepared = productionAuthenticatedRequestPolicies()
            .getValue(KUGOU_TRACKER_SOURCE_AUTHENTICATED_PURPOSE)
            .prepare(
                kugouAuthenticatedTrackerRequest(
                    albumAudioId = "32100650",
                    albumId = null,
                    fileHash = HASH,
                    requestedQuality = AudioQuality.Standard,
                    behavior = KugouTrackerBehavior.Play,
                    trackAuthorization = "synthetic-track-auth",
                    openTime = "1700000000",
                ),
                credential,
                device,
            )
            .request

        assertEquals("32100650", prepared.url.queryParameter("album_audio_id"))
        assertFalse(
            "Authenticated album_id must be omitted when Search did not supply a real AlbumID.",
            prepared.url.queryParameterNames.contains("album_id"),
        )
    }

    @Test
    fun authorizationStages_useAcceptedStandardIdentityAndRealCanonicalTrackId() {
        val policy = productionAuthenticatedRequestPolicies().getValue(KUGOU_TRACKER_SOURCE_AUTHENTICATED_PURPOSE)
        val verify = policy.prepare(kugouTrackerUserVerifyRequest(), credential, device).request
        val authorize = policy.prepare(
            kugouTrackerAuthorizationRequest("32100650", HASH, "synthetic-user-auth"),
            credential,
            device,
        ).request

        assertEquals("trackercdngz.kugou.com", verify.url.host)
        assertEquals("/v1/user_verify", verify.url.encodedPath)
        assertEquals("20489", verify.url.queryParameter("clientver"))
        assertEquals("1005", verify.url.queryParameter("appid"))
        assertEquals("51", verify.url.queryParameter("module_id"))
        assertEquals("trackercdngz.kugou.com", authorize.url.host)
        assertEquals("/v1/authorization", authorize.url.encodedPath)
        assertEquals("11561", authorize.url.queryParameter("clientver"))
        assertEquals("32100650", authorize.url.queryParameter("album_audio_id"))
        assertEquals(HASH, authorize.url.queryParameter("hash"))
        assertEquals("synthetic-user-auth", authorize.url.queryParameter("authorization"))
    }

    @Test
    fun rejectedTrackerRequests_doNotExposeSecretsOrNativeIds() {
        val policy = productionAuthenticatedRequestPolicies().getValue(KUGOU_TRACKER_SOURCE_AUTHENTICATED_PURPOSE)
        val secret = "synthetic-sensitive-authorization"
        val nativeId = "32100650"
        val error = assertThrows(UnacceptedAuthProviderWireException::class.java) {
            policy.prepare(
                kugouTrackerAuthorizationRequest(nativeId, "bad-hash", secret),
                credential,
                device,
            )
        }

        assertFalse(error.message.orEmpty().contains(secret))
        assertFalse(error.message.orEmpty().contains(nativeId))
        assertFalse(error.message.orEmpty().contains(credential.token))
    }

    private companion object {
        const val HASH = "e255c7511aed08294d531664b0be6805"
    }
}
