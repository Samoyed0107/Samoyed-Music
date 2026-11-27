package com.wenking.samoyedmusic.data.remote.kugou.download

import com.google.gson.JsonParser
import com.wenking.samoyedmusic.core.model.AudioQuality
import com.wenking.samoyedmusic.core.model.PlaybackAccess
import com.wenking.samoyedmusic.core.model.RemoteCatalogEntityKind
import com.wenking.samoyedmusic.core.model.RemoteCatalogProvider
import com.wenking.samoyedmusic.core.model.RemoteCatalogRef
import com.wenking.samoyedmusic.data.remote.kugou.auth.LITE_DOWNLOAD_PRIVILEGE_PURPOSE
import com.wenking.samoyedmusic.data.remote.kugou.auth.LITE_DOWNLOAD_SOURCE_PURPOSE
import com.wenking.samoyedmusic.data.remote.kugou.auth.LITE_VIP_ENTITLEMENT_PURPOSE
import com.wenking.samoyedmusic.data.remote.kugou.auth.LITE_VIP_IDENTITY_PURPOSE
import com.wenking.samoyedmusic.data.remote.kugou.auth.LITE_VIP_SHORT_SONG_AUTH_PURPOSE
import com.wenking.samoyedmusic.data.remote.kugou.auth.LITE_VIP_SHORT_USER_VERIFY_PURPOSE
import com.wenking.samoyedmusic.feature.account.auth.*
import com.wenking.samoyedmusic.feature.account.purchased.*
import com.wenking.samoyedmusic.feature.download.*
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class LitePurchasedDownloadR1Test {
    @Test
    fun purchasedSingleReachesLiteProviderBeforeVipMembership() = runBlocking {
        val f = Fixture(entitlementActive = false)
        val admission = f.authority(f.purchasedSingle()).prepareSong(song(), AudioQuality.HighQuality)
        assertTrue("$admission", admission is LiteDownloadAdmission.Accepted)
        admission as LiteDownloadAdmission.Accepted
        assertEquals(AudioQuality.HighQuality, admission.descriptor.resolvedQuality)
        assertEquals(HQ, admission.descriptor.providerRenditionHash)
        assertEquals(1, f.sourceCalls)
        assertFalse(f.purposes.contains(LITE_VIP_ENTITLEMENT_PURPOSE))
    }

    @Test
    fun purchasedSingleCanDeriveMissingPrivilegeAlbumAudioIdFromLiteIdentity() = runBlocking {
        val f = Fixture(entitlementActive = false, privilegeAlbumAudioId = null)
        val admission = f.authority(f.purchasedSingle()).prepareSong(song(), AudioQuality.HighQuality)
        assertTrue("$admission", admission is LiteDownloadAdmission.Accepted)
        assertEquals(1, f.sourceCalls)
        assertFalse(f.purposes.contains(LITE_VIP_ENTITLEMENT_PURPOSE))
        assertTrue(f.purposes.count { it == LITE_VIP_IDENTITY_PURPOSE } >= 1)
    }

    @Test
    fun purchasedAlbumChildWithAuxiliaryUnknownReachesLiteProvider() = runBlocking {
        val f = Fixture(entitlementActive = false)
        val admission = f.authority(f.purchasedAlbumChild())
            .prepareNativeAlbum(albumCandidate(), AudioQuality.Standard)
        assertTrue("$admission", admission is LiteDownloadAdmission.Accepted)
        assertEquals(1, f.sourceCalls)
        assertFalse(f.purposes.contains(LITE_VIP_ENTITLEMENT_PURPOSE))
    }

    @Test
    fun purchasedEvidenceIsNotGrant_providerExplicitDenialStillFails() = runBlocking {
        val f = Fixture(entitlementActive = false, sourceMode = SourceMode.ExplicitPaywall)
        val admission = f.authority(f.purchasedSingle()).prepareSong(song(), AudioQuality.HighQuality)
        assertTrue("$admission", admission is LiteDownloadAdmission.Rejected)
        assertTrue(f.sourceCalls >= 1)
    }

    @Test
    fun noPurchasedEvidencePreservesExistingVipRoute() = runBlocking {
        val f = Fixture(entitlementActive = true)
        val admission = f.authority(PurchasedDownloadEvidenceSource { _, _ ->
            PurchasedPlaybackEvidenceResult.NotPurchased
        }).prepareSong(song(), AudioQuality.HighQuality)
        assertTrue("$admission", admission is LiteDownloadAdmission.Accepted)
        assertTrue(f.purposes.contains(LITE_VIP_ENTITLEMENT_PURPOSE))
        assertEquals(1, f.sourceCalls)
    }

    @Test
    fun purchasedEvidenceUnavailableIsUnknownNotDenialAndDoesNotGrant() = runBlocking {
        val f = Fixture(entitlementActive = false)
        val admission = f.authority(PurchasedDownloadEvidenceSource { _, _ ->
            PurchasedPlaybackEvidenceResult.Unavailable(PurchasedReadFailure.Transport)
        }).prepareSong(song(), AudioQuality.HighQuality)
        assertEquals(
            LiteDownloadAdmission.Rejected(DownloadSourceFailure.AccessRestricted(DownloadAccess.VipRequired)),
            admission,
        )
        assertTrue(f.purposes.contains(LITE_VIP_ENTITLEMENT_PURPOSE))
        assertTrue(f.sourceCalls >= 1)
    }

    @Test
    fun crossAccountAndWrongBackendEvidenceCannotAuthorizeLite() = runBlocking {
        val invalidEvidence = listOf(
            PurchasedContentEvidence(
                AccountIdentity(AccountProvider.KUGOU, "99"),
                SessionGeneration(7, KugouSessionNamespace.LITE),
                KugouSessionNamespace.LITE,
                purchasedIdentity(222L, 444L, HQ),
                PurchasedPurchaseScope.Single,
            ),
            PurchasedContentEvidence(
                AccountIdentity(AccountProvider.KUGOU, "42"),
                SessionGeneration(7, KugouSessionNamespace.STANDARD),
                KugouSessionNamespace.STANDARD,
                purchasedIdentity(222L, 444L, HQ),
                PurchasedPurchaseScope.Single,
            ),
        )
        for (evidence in invalidEvidence) {
            val f = Fixture(entitlementActive = false)
            val admission = f.authority(PurchasedDownloadEvidenceSource { _, _ ->
                PurchasedPlaybackEvidenceResult.Current(evidence)
            }).prepareSong(song(), AudioQuality.HighQuality)
            assertEquals(
                "$evidence -> $admission",
                LiteDownloadAdmission.Rejected(DownloadSourceFailure.AccessRestricted(DownloadAccess.VipRequired)),
                admission,
            )
            assertTrue(f.purposes.contains(LITE_VIP_ENTITLEMENT_PURPOSE))
            assertTrue(f.sourceCalls >= 1)
        }
    }

    @Test
    fun staleGenerationAfterPurchasedLookupTerminatesOldAttempt() = runBlocking {
        val f = Fixture(entitlementActive = false)
        val admission = f.authority(PurchasedDownloadEvidenceSource { context, probe ->
            f.generation++
            PurchasedPlaybackEvidenceResult.Current(
                f.evidence(context, probe.albumAudioId, probe.albumId, probe.providerContentHash),
            )
        }).prepareSong(song(), AudioQuality.HighQuality)
        assertTrue("$admission", admission is LiteDownloadAdmission.Rejected)
        assertEquals(
            DownloadSourceFailure.AccessRestricted(DownloadAccess.AuthRequired),
            (admission as LiteDownloadAdmission.Rejected).failure,
        )
        assertEquals(0, f.sourceCalls)
    }

    @Test
    fun genericProviderFailuresRemainFailuresAndNeverBecomeEntitlement() = runBlocking {
        for (mode in listOf(SourceMode.Http503, SourceMode.Timeout599, SourceMode.Network599, SourceMode.BusinessFailure)) {
            val f = Fixture(entitlementActive = false, sourceMode = mode)
            val admission = f.authority(f.purchasedSingle()).prepareSong(song(), AudioQuality.HighQuality)
            assertTrue("$mode -> $admission", admission is LiteDownloadAdmission.Rejected)
            assertEquals(1, f.sourceCalls)
            assertFalse("$mode must not entitlement-upgrade", f.purposes.contains(LITE_VIP_ENTITLEMENT_PURPOSE))
        }
    }

    @Test
    fun purchasedNegativeIdentityControlsRemainClosed() = runBlocking {
        val albumRef = RemoteCatalogRef(RemoteCatalogProvider.Kugou, RemoteCatalogEntityKind.Album, "999")
        val cases = listOf(
            PurchasedContentEvidence(
                AccountIdentity(AccountProvider.KUGOU, "42"),
                SessionGeneration(7, KugouSessionNamespace.LITE),
                KugouSessionNamespace.LITE,
                purchasedIdentity(223L, 444L, HQ),
                PurchasedPurchaseScope.Single,
            ),
            PurchasedContentEvidence(
                AccountIdentity(AccountProvider.KUGOU, "42"),
                SessionGeneration(7, KugouSessionNamespace.LITE),
                KugouSessionNamespace.LITE,
                purchasedIdentity(222L, 999L, HQ),
                PurchasedPurchaseScope.Single,
            ),
            PurchasedContentEvidence(
                AccountIdentity(AccountProvider.KUGOU, "42"),
                SessionGeneration(7, KugouSessionNamespace.LITE),
                KugouSessionNamespace.LITE,
                purchasedIdentity(222L, 999L, HQ),
                PurchasedPurchaseScope.AlbumChild(albumRef),
            ),
        )
        for (evidence in cases) {
            val f = Fixture(entitlementActive = false)
            val admission = f.authority(PurchasedDownloadEvidenceSource { _, _ ->
                PurchasedPlaybackEvidenceResult.Current(evidence)
            }).prepareSong(song(), AudioQuality.HighQuality)
            assertEquals(
                "$evidence -> $admission",
                LiteDownloadAdmission.Rejected(DownloadSourceFailure.AccessRestricted(DownloadAccess.VipRequired)),
                admission,
            )
            assertTrue(f.purposes.contains(LITE_VIP_ENTITLEMENT_PURPOSE))
            assertTrue(f.sourceCalls >= 1)
        }
    }

    @Test
    fun wrongExactRenditionStillFailsAfterPurchasedCandidate() = runBlocking {
        val f = Fixture(entitlementActive = false, sourceMode = SourceMode.WrongHash)
        val admission = f.authority(f.purchasedSingle()).prepareSong(song(), AudioQuality.HighQuality)
        assertTrue("$admission", admission is LiteDownloadAdmission.Rejected)
        assertEquals(1, f.sourceCalls)
    }

    private enum class SourceMode { Success, ExplicitPaywall, Http503, Timeout599, Network599, BusinessFailure, WrongHash }

    private class Fixture(
        private val entitlementActive: Boolean,
        private val sourceMode: SourceMode = SourceMode.Success,
        private val privilegeAlbumAudioId: Int? = 222,
    ) {
        var current = true
        var generation = 7L
        var sourceCalls = 0
        val calls = mutableListOf<AuthenticatedRequest>()
        val purposes: List<AuthenticatedRequestPurpose> get() = calls.map { it.purpose }
        private val account = AccountIdentity(AccountProvider.KUGOU, "42")

        private val context: AuthenticatedRequestContext
            get() = AuthenticatedRequestContext(
                accountIdentity = account,
                sessionGeneration = SessionGeneration(generation, KugouSessionNamespace.LITE),
                provider = AccountProvider.KUGOU,
                deviceContext = AuthenticatedDeviceContext("mid", "uuid", "dfid", "device"),
                executor = AuthenticatedRequestExecutor { request ->
                    calls += request
                    responseFor(request)
                },
                sessionNamespace = KugouSessionNamespace.LITE,
            )

        fun authority(purchased: PurchasedDownloadEvidenceSource) = KugouLiteDownloadAuthority(
            availability = { ProductionMediaAuthAvailability.Available(context) },
            isCurrent = { candidate ->
                current &&
                    candidate.accountIdentity == account &&
                    candidate.sessionGeneration == SessionGeneration(generation, KugouSessionNamespace.LITE) &&
                    candidate.sessionNamespace == KugouSessionNamespace.LITE
            },
            purchasedEvidenceSource = purchased,
        )

        fun purchasedSingle() = PurchasedDownloadEvidenceSource { context, probe ->
            PurchasedPlaybackEvidenceResult.Current(
                evidence(context, probe.albumAudioId, probe.albumId, probe.providerContentHash),
            )
        }

        fun purchasedAlbumChild() = PurchasedDownloadEvidenceSource { context, probe ->
            val albumId = requireNotNull(probe.albumId)
            PurchasedPlaybackEvidenceResult.Current(
                evidence(
                    context,
                    probe.albumAudioId,
                    albumId,
                    probe.providerContentHash,
                    PurchasedPurchaseScope.AlbumChild(
                        RemoteCatalogRef(RemoteCatalogProvider.Kugou, RemoteCatalogEntityKind.Album, albumId.toString()),
                    ),
                ),
            )
        }

        fun evidence(
            context: AuthenticatedRequestContext,
            albumAudioId: Long,
            albumId: Long?,
            renditionHash: String,
            scope: PurchasedPurchaseScope = PurchasedPurchaseScope.Single,
        ) = PurchasedContentEvidence(
            accountIdentity = context.accountIdentity,
            sessionGeneration = context.sessionGeneration,
            backendNamespace = KugouSessionNamespace.LITE,
            trackIdentity = purchasedIdentity(albumAudioId, albumId, renditionHash),
            purchaseScope = scope,
        )

        private fun responseFor(request: AuthenticatedRequest): AuthenticatedResponse = when (request.purpose) {
            LITE_DOWNLOAD_PRIVILEGE_PURPOSE -> {
                val body = JsonParser.parseString(requireNotNull(request.body)).asJsonObject
                val quality = body.getAsJsonArray("qualities")[0].asString
                val requestedHash = body.getAsJsonArray("resource")[0].asJsonObject["hash"].asString
                val hash = when (quality) {
                    "128" -> requestedHash
                    "320" -> HQ
                    "flac" -> SQ
                    "high" -> HI
                    else -> error("Unexpected quality $quality")
                }
                val privilege = if (quality == "128") 8 else 10
                val albumAudio = privilegeAlbumAudioId?.let { ",\"album_audio_id\":$it" }.orEmpty()
                AuthenticatedResponse(
                    200,
                    """{"status":1,"error_code":0,"data":[{"quality":"$quality","level":${level(quality)},"hash":"$hash","status":0,"privilege":$privilege,"fail_process":4,"pay_type":3$albumAudio}]}""",
                )
            }
            LITE_VIP_ENTITLEMENT_PURPOSE -> AuthenticatedResponse(200, entitlement(entitlementActive))
            LITE_VIP_IDENTITY_PURPOSE -> AuthenticatedResponse(200, identity())
            LITE_VIP_SHORT_USER_VERIFY_PURPOSE ->
                AuthenticatedResponse(200, """{"status":1,"error_code":0,"data":{"userid":42,"module_id":51,"auth":"user-auth"}}""")
            LITE_VIP_SHORT_SONG_AUTH_PURPOSE -> {
                val requestedHash = requireNotNull(request.query["hash"])
                AuthenticatedResponse(
                    200,
                    """{"status":1,"error_code":0,"data":{"userid":42,"module_id":51,"album_audio_id":222,"hash":"$requestedHash","auth":"song-auth","open_time":1787673734}}""",
                )
            }
            LITE_DOWNLOAD_SOURCE_PURPOSE -> {
                sourceCalls++
                val requestedHash = requireNotNull(request.query["hash"])
                val quality = requireNotNull(request.query["quality"])
                when (sourceMode) {
                    SourceMode.Success -> if (!entitlementActive && calls.any { it.purpose == LITE_VIP_ENTITLEMENT_PURPOSE }) {
                        AuthenticatedResponse(
                            200,
                            source(requestedHash, quality)
                                .replace("\"status\":1", "\"status\":2")
                                .replace("\"url\":[\"https://fsandroid.kugou.com/purchased-lite.mp3\"]", "\"url\":[],\"fail_process\":[\"pkg\",\"buy\"]"),
                        )
                    } else {
                        AuthenticatedResponse(200, source(requestedHash, quality))
                    }
                    SourceMode.ExplicitPaywall -> AuthenticatedResponse(
                        200,
                        source(requestedHash, quality)
                            .replace("\"status\":1", "\"status\":2")
                            .replace("\"url\":[\"https://fsandroid.kugou.com/purchased-lite.mp3\"]", "\"url\":[],\"fail_process\":[\"pkg\",\"buy\"]"),
                    )
                    SourceMode.Http503 -> AuthenticatedResponse(503, "{}")
                    SourceMode.Timeout599 -> AuthenticatedResponse(599, "Timeout")
                    SourceMode.Network599 -> AuthenticatedResponse(599, "{}")
                    SourceMode.BusinessFailure -> AuthenticatedResponse(
                        200,
                        source(requestedHash, quality).replace("\"error_code\":0", "\"error_code\":45123"),
                    )
                    SourceMode.WrongHash -> AuthenticatedResponse(200, source(OTHER, quality))
                }
            }
            else -> error("Unexpected Lite Purchased request purpose ${request.purpose.value}")
        }
    }

    companion object {
        private val REF = RemoteCatalogRef(RemoteCatalogProvider.Kugou, RemoteCatalogEntityKind.Song, "9001")
        private const val STD = "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa"
        private const val HQ = "bbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbb"
        private const val SQ = "cccccccccccccccccccccccccccccccc"
        private const val HI = "dddddddddddddddddddddddddddddddd"
        private const val OTHER = "eeeeeeeeeeeeeeeeeeeeeeeeeeeeeeee"

        private fun song() = com.wenking.samoyedmusic.core.model.Song(
            id = REF.canonicalId(),
            hash = STD,
            title = "Purchased Lite Fixture",
            artist = "Fixture Artist",
            album = "Fixture Album",
            artworkUrl = null,
            durationMs = 210_000,
            quality = AudioQuality.HiRes,
            playbackAccess = PlaybackAccess.VipRequired,
            providerAlbumAudioId = null,
            providerAudioId = null,
            providerAlbumId = "444",
        )

        private fun albumCandidate() = LiteAlbumDownloadCandidate(
            identity = ProviderNativeAlbumDownloadIdentity(albumId = 444L, albumAudioId = 222L, audioId = 333L),
            candidateHash = STD,
            presentation = ManagedDownloadPresentationMetadata(
                title = "Purchased Album Child",
                artist = "Fixture Artist",
                album = "Fixture Album",
                artworkUrl = null,
                durationMs = 210_000L,
            ),
        )

        private fun purchasedIdentity(
            albumAudioId: Long,
            albumId: Long?,
            renditionHash: String,
        ) = PurchasedTrackIdentity(
            providerCatalogRef = RemoteCatalogRef(
                RemoteCatalogProvider.Kugou,
                RemoteCatalogEntityKind.Song,
                albumAudioId.toString(),
            ),
            baseHash = STD,
            renditionHashes = mapOf(AudioQuality.HighQuality to renditionHash),
            albumAudioId = albumAudioId,
            albumId = albumId,
        )

        private fun level(quality: String): Int = when (quality) {
            "128" -> 2
            "320" -> 4
            "flac" -> 5
            "high" -> 6
            else -> error("Unexpected quality $quality")
        }

        private fun entitlement(active: Boolean): String {
            val flag = if (active) 1 else 0
            val vipType = if (active) 7 else 0
            return """{"status":1,"error_code":0,"data":{"userid":42,"vip_type":$vipType,"busi_vip":[{"busi_type":"concept","product_type":"svip","is_vip":$flag,"is_paid_vip":$flag,"purchased_type":1,"userid":42,"vip_begin_time":"2026-01-01","vip_end_time":"2030-01-01","y_type":7}]}}"""
        }

        private fun identity(): String =
            """{"status":1,"error_code":0,"data":[{"base":{"album_audio_id":222,"audio_id":333,"album_id":444},"audio_info":{"hash":"$STD","hash_320":"$HQ","hash_flac":"$SQ","hash_high":"$HI"}}]}"""

        private fun source(hash: String, quality: String): String {
            val ext = if (quality == "flac" || quality == "high") "flac" else "mp3"
            return """{"status":1,"errcode":0,"error_code":0,"url":["https://fsandroid.kugou.com/purchased-lite.mp3"],"hash":"$hash","std_hash":"$STD","extName":"$ext","q":"$quality","timeLength":210,"bitRate":1000000,"fileSize":123456}"""
        }
    }
}
