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

class LiteR08SafeTransferRegressionTest {
    @Test
    fun logoutAfterSourceResolutionMustStopPrivateFileWrites() = runBlocking {
        val fixture = Fixture()
        val accepted = fixture.authority.prepareSong(song(), AudioQuality.Standard) as LiteDownloadAdmission.Accepted
        val partial = java.io.File.createTempFile("reviewer-r08-session", ".partial")
        try {
            val runtime = com.wenking.samoyedmusic.feature.download.DownloadTransferRuntime(
                KugouDownloadSourceRepository(liteDownloadAuthority = fixture.authority),
                com.wenking.samoyedmusic.feature.download.DownloadTransferEngine(
                    com.wenking.samoyedmusic.feature.download.DownloadTransferTransport { _, _ ->
                        // This boundary is after authenticated resolution and before the first byte.
                        fixture.current = false
                        com.wenking.samoyedmusic.feature.download.DownloadTransferResponse(
                            200, java.io.ByteArrayInputStream(ByteArray(123456)),
                            contentLength = 123456, contentRangeStart = null,
                        )
                    },
                ),
            )
            val result = runtime.executeAttempt(accepted.descriptor.requestIdentity, partial)
            assertTrue("Revoked Lite source wrote ${partial.length()} bytes; result=$result",
                partial.length() == 0L)
        } finally { partial.delete() }
    }

    @Test
    fun discardedReboundPreparationMustNotAuthorizeAnOldHashRequest() = runBlocking {
        val fixture = Fixture()
        val accepted = fixture.authority.prepareSong(song(), AudioQuality.Standard) as LiteDownloadAdmission.Accepted
        fixture.authority.discard(accepted.descriptor.requestIdentity)
        val old = com.wenking.samoyedmusic.feature.download.DownloadRequestIdentity(REF, AudioQuality.Standard, STALE,
            backendProvenance = com.wenking.samoyedmusic.core.remote.KugouBackendProvenance.Known(com.wenking.samoyedmusic.core.remote.KugouBackend.LITE),
            canonicalBaseContentKey = STALE)
        val result = fixture.authority.resolve(old)
        assertTrue("Old hash request must fail canonical hydration after discard, not consume fresh descriptor: $result",
            result is com.wenking.samoyedmusic.feature.download.DownloadSourceResult.Failure)
    }

    @Test
    fun poisonedOldTaskMustNotOpenTransportOrPublish() = runBlocking {
        val fixture = Fixture()
        val accepted = fixture.authority.prepareSong(song(), AudioQuality.Standard) as LiteDownloadAdmission.Accepted
        val fresh = accepted.descriptor.requestIdentity
        val old = com.wenking.samoyedmusic.feature.download.DownloadRequestIdentity(REF, AudioQuality.Standard, STALE,
            backendProvenance = fresh.backendProvenance, canonicalBaseContentKey = STALE)
        val repo = com.wenking.samoyedmusic.feature.download.data.persistence.AtomicFileManagedDownloadRepository(object : com.wenking.samoyedmusic.feature.download.data.persistence.ManagedDownloadStateFile {
            private var payload: String? = null
            override fun read() = payload
            override fun write(payload: String) { this.payload = payload }
        })
        val gateway = object : com.wenking.samoyedmusic.feature.download.ManagedDownloadMediaStoreGateway {
            override fun insertPending(request: com.wenking.samoyedmusic.feature.download.ManagedDownloadPublicationRequest): com.wenking.samoyedmusic.feature.download.MediaStorePublicationTicket = error("Must not publish")
            override fun copyFromPrivateFile(ticket: com.wenking.samoyedmusic.feature.download.MediaStorePublicationTicket, privatePartial: java.io.File): Long = error("Must not publish")
            override fun finalize(ticket: com.wenking.samoyedmusic.feature.download.MediaStorePublicationTicket): Int = error("Must not publish")
            override fun inspect(assetKey: com.wenking.samoyedmusic.feature.localmusic.domain.MediaStoreAssetKey): com.wenking.samoyedmusic.feature.download.MediaStoreAssetInspection = com.wenking.samoyedmusic.feature.download.MediaStoreAssetInspection.Missing
            override fun delete(assetKey: com.wenking.samoyedmusic.feature.localmusic.domain.MediaStoreAssetKey): com.wenking.samoyedmusic.feature.download.MediaStoreDeleteResult = com.wenking.samoyedmusic.feature.download.MediaStoreDeleteResult.Missing
            override fun cleanupOwnedPendingOrphans(knownTickets: Set<com.wenking.samoyedmusic.feature.localmusic.domain.MediaStoreAssetKey>) = 0
        }
        val coordinator = com.wenking.samoyedmusic.feature.download.ManagedDownloadCoordinator(repo, gateway)
        val partial = java.io.File.createTempFile("reviewer-r08", ".partial")
        try {
            val presentation = com.wenking.samoyedmusic.feature.download.ManagedDownloadPresentationMetadata("title", "artist", "album", null, 210000)
            coordinator.admitTransfer(old, presentation, partial, 1L)
            repo.putAttempt(repo.getAttempt(old.stableId)!!.copy(phase = com.wenking.samoyedmusic.feature.download.ManagedDownloadAttemptPhase.Paused))
            assertTrue(coordinator.admitTransfer(fresh, presentation, partial, 2L) is com.wenking.samoyedmusic.feature.download.ManagedDownloadAdmission.SongAlreadyManaged)
            // Controller reports AlreadyManaged; production VM then discards the fresh request.
            fixture.authority.discard(fresh)
            assertEquals(old, coordinator.prepareExplicitTransfer(old.stableId, 3L)!!.requestIdentity)
            var opened = false
            val runtime = com.wenking.samoyedmusic.feature.download.DownloadTransferRuntime(
                KugouDownloadSourceRepository(liteDownloadAuthority = fixture.authority),
                com.wenking.samoyedmusic.feature.download.DownloadTransferEngine(com.wenking.samoyedmusic.feature.download.DownloadTransferTransport { _, _ ->
                    opened = true
                    com.wenking.samoyedmusic.feature.download.DownloadTransferResponse(200, java.io.ByteArrayInputStream(ByteArray(123456)), contentLength = 123456, contentRangeStart = null)
                }),
            )
            val result = runtime.executeAttempt(old, partial)
            assertTrue("Wrong task source must be rejected before transport: $result",
                result is com.wenking.samoyedmusic.feature.download.DownloadTransferAttemptResult.SourceFailure)
            assertTrue("Wrong task must never open HTTP transport", !opened)
            assertEquals(0L, partial.length())
            coordinator.settleTransferAttempt(old.stableId, result, partial, 3L)
        } finally { partial.delete() }
        Unit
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
