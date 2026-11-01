package com.wenking.samoyedmusic.data.remote.kugou.download

import com.google.gson.JsonParser
import com.wenking.samoyedmusic.core.model.AudioQuality
import com.wenking.samoyedmusic.core.model.PlaybackAccess
import com.wenking.samoyedmusic.core.model.RemoteCatalogEntityKind
import com.wenking.samoyedmusic.core.model.RemoteCatalogProvider
import com.wenking.samoyedmusic.core.model.RemoteCatalogRef
import com.wenking.samoyedmusic.core.model.Song
import com.wenking.samoyedmusic.data.remote.kugou.auth.LITE_DOWNLOAD_PRIVILEGE_PURPOSE
import com.wenking.samoyedmusic.data.remote.kugou.auth.LITE_DOWNLOAD_SOURCE_PURPOSE
import com.wenking.samoyedmusic.data.remote.kugou.auth.LITE_VIP_ENTITLEMENT_PURPOSE
import com.wenking.samoyedmusic.data.remote.kugou.auth.LITE_VIP_IDENTITY_PURPOSE
import com.wenking.samoyedmusic.feature.account.auth.AccountIdentity
import com.wenking.samoyedmusic.feature.account.auth.AccountProvider
import com.wenking.samoyedmusic.feature.account.auth.AuthenticatedDeviceContext
import com.wenking.samoyedmusic.feature.account.auth.AuthenticatedRequest
import com.wenking.samoyedmusic.feature.account.auth.AuthenticatedRequestContext
import com.wenking.samoyedmusic.feature.account.auth.AuthenticatedRequestExecutor
import com.wenking.samoyedmusic.feature.account.auth.AuthenticatedResponse
import com.wenking.samoyedmusic.feature.account.auth.KugouSessionNamespace
import com.wenking.samoyedmusic.feature.account.auth.ProductionMediaAuthAvailability
import com.wenking.samoyedmusic.feature.account.auth.SessionGeneration
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class KugouLiteDownloadStandardRebindR08Test {
    @Test
    fun staleFavoriteStandardBaseRebindsOnlyAfterFreshPrivilegeAndCanonicalIdentity() = runBlocking {
        val fixture = Fixture()
        val result = fixture.authority.prepareSong(song(), AudioQuality.Standard)

        assertTrue("$result", result is LiteDownloadAdmission.Accepted)
        result as LiteDownloadAdmission.Accepted
        assertEquals(FRESH, result.descriptor.providerRenditionHash)
        assertEquals(FRESH, result.descriptor.requestIdentity.providerContentKey)
        assertEquals(FRESH, result.descriptor.requestIdentity.canonicalBaseContentKey)
        assertEquals(listOf(STALE, FRESH), fixture.privilegeHashes)
        assertEquals(2, fixture.identityCalls)
        assertEquals(listOf(FRESH), fixture.sourceHashes)
        assertEquals(2, fixture.entitlementCalls)
    }

    @Test
    fun staleFavoriteStandardBaseRejectsWhenFreshPrivilegeDoesNotBindFreshBase() = runBlocking {
        val fixture = Fixture(freshPrivilegeHash = STALE)
        val result = fixture.authority.prepareSong(song(), AudioQuality.Standard)

        assertTrue("$result", result is LiteDownloadAdmission.Rejected)
        assertEquals(listOf(STALE, FRESH), fixture.privilegeHashes)
        assertTrue(fixture.sourceHashes.isEmpty())
    }

    @Test
    fun staleFavoriteStandardBaseRejectsWhenCanonicalAaiChanges() = runBlocking {
        val fixture = Fixture(identityAlbumAudioId = 333)
        val result = fixture.authority.prepareSong(song(), AudioQuality.Standard)

        assertTrue("$result", result is LiteDownloadAdmission.Rejected)
        // Canonical rebind now performs the fresh privilege requery before rejecting
        // the changed AlbumAudioID. The security invariant is unchanged: no source runs.
        assertEquals(listOf(STALE, FRESH), fixture.privilegeHashes)
        assertTrue(fixture.sourceHashes.isEmpty())
    }

    @Test
    fun staleFavoriteStandardBaseRejectsWhenCanonicalAlbumChanges() = runBlocking {
        val fixture = Fixture(identityAlbumId = 999)
        val result = fixture.authority.prepareSong(song(), AudioQuality.Standard)

        assertTrue("$result", result is LiteDownloadAdmission.Rejected)
        assertEquals(listOf(STALE), fixture.privilegeHashes)
        assertTrue(fixture.sourceHashes.isEmpty())
    }

    private class Fixture(
        private val freshPrivilegeHash: String = FRESH,
        private val identityAlbumAudioId: Int = 222,
        private val identityAlbumId: Int = 444,
    ) {
        var current = true
        val privilegeHashes = mutableListOf<String>()
        val sourceHashes = mutableListOf<String>()
        var identityCalls = 0
        var entitlementCalls = 0

        private val account = AccountIdentity(AccountProvider.KUGOU, "42")
        private val generation = SessionGeneration(17, KugouSessionNamespace.LITE)
        private val context = AuthenticatedRequestContext(
            accountIdentity = account,
            sessionGeneration = generation,
            provider = AccountProvider.KUGOU,
            deviceContext = AuthenticatedDeviceContext("mid", "uuid", "dfid", "device"),
            executor = AuthenticatedRequestExecutor(::respond),
            sessionNamespace = KugouSessionNamespace.LITE,
        )
        val authority = KugouLiteDownloadAuthority(
            availability = { ProductionMediaAuthAvailability.Available(context) },
            isCurrent = { current && it == context },
        )

        private fun respond(request: AuthenticatedRequest): AuthenticatedResponse = when (request.purpose) {
            LITE_DOWNLOAD_PRIVILEGE_PURPOSE -> {
                val root = JsonParser.parseString(requireNotNull(request.body)).asJsonObject
                val target = root.getAsJsonArray("resource")[0].asJsonObject["hash"].asString
                privilegeHashes += target
                val returned = if (target == STALE) STALE else freshPrivilegeHash
                AuthenticatedResponse(
                    200,
                    """{"status":1,"error_code":0,"data":[{"quality":"128","level":2,"hash":"$returned","status":0,"privilege":10,"fail_process":4,"pay_type":3,"album_audio_id":222}]}""",
                )
            }
            LITE_VIP_ENTITLEMENT_PURPOSE -> {
                entitlementCalls++
                AuthenticatedResponse(
                    200,
                    """{"status":1,"error_code":0,"data":{"userid":42,"vip_type":7,"busi_vip":[{"busi_type":"concept","product_type":"svip","is_vip":1,"is_paid_vip":1,"userid":42,"vip_begin_time":"2026-01-01","vip_end_time":"2030-01-01"}]}}""",
                )
            }
            LITE_VIP_IDENTITY_PURPOSE -> {
                identityCalls++
                AuthenticatedResponse(
                    200,
                    """{"status":1,"error_code":0,"data":[{"base":{"album_audio_id":$identityAlbumAudioId,"audio_id":333,"album_id":$identityAlbumId},"audio_info":{"hash":"$FRESH"}}]}""",
                )
            }
            LITE_DOWNLOAD_SOURCE_PURPOSE -> {
                val hash = requireNotNull(request.query["hash"])
                sourceHashes += hash
                AuthenticatedResponse(
                    200,
                    """{"status":1,"errcode":0,"error_code":0,"url":["https://fsandroid.kugou.com/rebound.mp3"],"hash":"$hash","std_hash":"$hash","extName":"mp3","q":"128","timeLength":210,"bitRate":128000,"fileSize":123456}""",
                )
            }
            else -> error("Unexpected purpose " + request.purpose)
        }
    }

    private fun song() = Song(
        id = REF.canonicalId(),
        hash = STALE,
        title = "stale favorite standard",
        artist = "fixture",
        album = "fixture",
        artworkUrl = null,
        durationMs = 210_000,
        quality = AudioQuality.Standard,
        playbackAccess = PlaybackAccess.VipRequired,
        providerAlbumId = "444",
    )

    private companion object {
        val REF = RemoteCatalogRef(RemoteCatalogProvider.Kugou, RemoteCatalogEntityKind.Song, "9001")
        const val STALE = "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa"
        const val FRESH = "ffffffffffffffffffffffffffffffff"
    }
}
