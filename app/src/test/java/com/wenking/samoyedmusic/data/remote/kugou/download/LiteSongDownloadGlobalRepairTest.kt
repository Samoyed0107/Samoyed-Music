package com.wenking.samoyedmusic.data.remote.kugou.download

import com.google.gson.JsonParser
import com.wenking.samoyedmusic.core.model.AudioQuality
import com.wenking.samoyedmusic.core.model.PlaybackAccess
import com.wenking.samoyedmusic.core.model.RemoteCatalogEntityKind
import com.wenking.samoyedmusic.core.model.RemoteCatalogProvider
import com.wenking.samoyedmusic.core.model.RemoteCatalogRef
import com.wenking.samoyedmusic.core.model.Song
import com.wenking.samoyedmusic.core.remote.KugouBackend
import com.wenking.samoyedmusic.core.remote.KugouBackendProvenance
import com.wenking.samoyedmusic.core.remote.RemoteDataError
import com.wenking.samoyedmusic.core.remote.RemoteDataResult
import com.wenking.samoyedmusic.data.remote.kugou.KugouAudioIdentityLookup
import com.wenking.samoyedmusic.data.remote.kugou.auth.KugouAuthenticatedTrackerDataResult
import com.wenking.samoyedmusic.data.remote.kugou.auth.LITE_DOWNLOAD_PRIVILEGE_PURPOSE
import com.wenking.samoyedmusic.data.remote.kugou.auth.LITE_DOWNLOAD_SOURCE_PURPOSE
import com.wenking.samoyedmusic.data.remote.kugou.auth.LITE_VIP_ENTITLEMENT_PURPOSE
import com.wenking.samoyedmusic.data.remote.kugou.auth.LITE_VIP_IDENTITY_PURPOSE
import com.wenking.samoyedmusic.data.remote.kugou.auth.LITE_VIP_SHORT_SONG_AUTH_PURPOSE
import com.wenking.samoyedmusic.data.remote.kugou.auth.LITE_VIP_SHORT_USER_VERIFY_PURPOSE
import com.wenking.samoyedmusic.data.remote.kugou.auth.STANDARD_DOWNLOAD_PRIVILEGE_ENDPOINT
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
import com.wenking.samoyedmusic.feature.account.purchased.PurchasedDownloadEvidenceSource
import com.wenking.samoyedmusic.feature.account.purchased.PurchasedPlaybackEvidenceResult
import com.wenking.samoyedmusic.feature.download.DownloadAccess
import com.wenking.samoyedmusic.feature.download.DownloadContainerFamily
import com.wenking.samoyedmusic.feature.download.DownloadRequestIdentity
import com.wenking.samoyedmusic.feature.download.DownloadSourceFailure
import com.wenking.samoyedmusic.feature.download.DownloadSourceResult
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class LiteSongDownloadGlobalRepairTest {
    @Test
    fun vipType6EmptyBusiVipAndFailingUnionVipReachAuthorizationWithoutPreblock() = runBlocking {
        val scenarios = listOf(
            "vip_type_6_empty_busi" to """{"status":1,"error_code":0,"data":{"userid":42,"vip_type":6,"busi_vip":[]}}""",
            "union_vip_inactive_advisory" to """{"status":1,"error_code":0,"data":{"userid":42,"vip_type":0,"busi_vip":[{"busi_type":"concept","product_type":"qvip","is_vip":0,"is_paid_vip":0}]}}""",
            "union_vip_http_503" to null,
        )
        for ((name, unionBody) in scenarios) {
            val fixture = LiteFixture(
                unionResponse = unionBody?.let { AuthenticatedResponse(200, it) } ?: AuthenticatedResponse(503, "{}"),
            )
            val admission = fixture.authority.prepareSong(song(), AudioQuality.HighQuality)
            assertTrue("$name expected Accepted but got $admission", admission is LiteDownloadAdmission.Accepted)
            assertTrue("$name should reach /v1/get_union_vip", fixture.purposes.contains(LITE_VIP_ENTITLEMENT_PURPOSE))
            assertTrue("$name should reach /v1/download", fixture.purposes.contains(LITE_DOWNLOAD_SOURCE_PURPOSE))
        }

        val retryWithGrant = LiteFixture(
            includePrivilegeGrant = false,
            requireSongGrantForSuccess = true,
        )
        val grantedAdmission = retryWithGrant.authority.prepareSong(song(), AudioQuality.HighQuality)
        assertTrue("$grantedAdmission", grantedAdmission is LiteDownloadAdmission.Accepted)
        assertTrue(retryWithGrant.purposes.contains(LITE_VIP_SHORT_USER_VERIFY_PURPOSE))
        assertTrue(retryWithGrant.purposes.contains(LITE_VIP_SHORT_SONG_AUTH_PURPOSE))
    }

    @Test
    fun serverAuthorizationDenialMapsTruthfullyWithoutMaskingProviderFailure() = runBlocking {
        val missingGrant = LiteFixture(
            requireSongGrantForSuccess = true,
            songAuthBody = """{"status":1,"error_code":0,"data":{"userid":42,"module_id":51,"album_audio_id":222,"hash":"$HQ"}}""",
        )
        assertEquals(
            LiteDownloadAdmission.Rejected(DownloadSourceFailure.AccessRestricted(DownloadAccess.VipRequired)),
            missingGrant.authority.prepareSong(song(), AudioQuality.HighQuality),
        )

        val code35002 = LiteFixture(
            sourceBody = """{"status":2,"errcode":35002,"error_code":35002,"url":[]}""",
        )
        assertEquals(
            LiteDownloadAdmission.Rejected(DownloadSourceFailure.AccessRestricted(DownloadAccess.VipRequired)),
            code35002.authority.prepareSong(song(), AudioQuality.HighQuality),
        )

        val paywall = LiteFixture(
            sourceBody = """{"status":2,"errcode":0,"error_code":0,"url":[],"fail_process":["pkg","buy"]}""",
        )
        assertEquals(
            LiteDownloadAdmission.Rejected(DownloadSourceFailure.AccessRestricted(DownloadAccess.VipRequired)),
            paywall.authority.prepareSong(song(), AudioQuality.HighQuality),
        )

        val transientStatus3 = LiteFixture(
            includeSongGrantOnRetry = false,
            sourceBody = """{"status":3,"errcode":0,"error_code":0,"url":[]}""",
        )
        val status3Rejected = transientStatus3.authority.prepareSong(song(), AudioQuality.HighQuality) as LiteDownloadAdmission.Rejected
        assertTrue("status=3 without paywall markers must stay ProviderFailure, got $status3Rejected", status3Rejected.failure is DownloadSourceFailure.ProviderFailure)
    }

    @Test
    fun opaqueUrlHashBackupEmptyExtAndHttpAudioCdnAreAdmittedWhileBadUrlAndMarkerReject() = runBlocking {
        val opaqueHttpFixture = LiteFixture(
            includePrivilegeGrant = true,
            sourceBody = """{"status":1,"errcode":0,"error_code":0,"url":["http://fs.youthandroid2.kugou.com/stream?expires=123"],"hash":"$HQ","std_hash":"$STD","q":"0","isHashBackup":1,"extName":""}""",
        )
        val accepted = opaqueHttpFixture.authority.prepareSong(song(), AudioQuality.HighQuality) as LiteDownloadAdmission.Accepted
        assertEquals("http://fs.youthandroid2.kugou.com/stream?expires=123", accepted.descriptor.sourceCandidates.single())
        assertEquals(DownloadContainerFamily.Unknown, accepted.descriptor.containerFamily)
        assertEquals("", accepted.descriptor.extension)

        val badHost = LiteFixture(
            includePrivilegeGrant = true,
            sourceBody = """{"status":1,"errcode":0,"error_code":0,"url":["https://evil.invalid/track.mp3"],"hash":"$HQ","std_hash":"$STD"}""",
        )
        assertTrue(badHost.authority.prepareSong(song(), AudioQuality.HighQuality) is LiteDownloadAdmission.Rejected)

        val badMarker = LiteFixture(
            includePrivilegeGrant = true,
            sourceBody = """{"status":1,"errcode":0,"error_code":0,"url":["https://fsandroid.kugou.com/a.mp3"],"hash":"$STD","std_hash":"$STD","q":"garbage"}""",
        )
        assertTrue(badMarker.authority.prepareSong(song(), AudioQuality.Standard) is LiteDownloadAdmission.Rejected)

        val wrongRenditionHash = LiteFixture(
            includePrivilegeGrant = true,
            sourceBody = """{"status":1,"errcode":0,"error_code":0,"url":["https://fsandroid.kugou.com/a.mp3"],"hash":"$OTHER","std_hash":"$STD"}""",
        )
        assertTrue(wrongRenditionHash.authority.prepareSong(song(), AudioQuality.HighQuality) is LiteDownloadAdmission.Rejected)
    }

    @Test
    fun standardBackendAllowsAlbumIdZeroAndVipTypeMismatchWhileKeepingTrustedHttpCdn() = runBlocking {
        val account = AccountIdentity(AccountProvider.KUGOU, "42")
        val generation = SessionGeneration(1L, KugouSessionNamespace.STANDARD)
        val context = AuthenticatedRequestContext(
            accountIdentity = account,
            sessionGeneration = generation,
            provider = AccountProvider.KUGOU,
            deviceContext = AuthenticatedDeviceContext("mid", "uuid", "-", "android"),
            executor = AuthenticatedRequestExecutor { request ->
                when (request.endpoint) {
                    "/kmr/v2/audio" -> AuthenticatedResponse(
                        200,
                        """{"status":1,"data":[{"base":{"album_audio_id":222},"audio_info":{"hash":"$STD"}}]}""",
                    )
                    "/v3/get_my_info" -> AuthenticatedResponse(200, """{"status":1,"error_code":0,"data":{"userid":42,"vip_type":0}}""")
                    STANDARD_DOWNLOAD_PRIVILEGE_ENDPOINT -> AuthenticatedResponse(
                        200,
                        """{"status":1,"error_code":0,"userinfo":{"vip_type":6},"data":[{"quality":"128","hash":"$STD","album_id":"0","album_audio_id":222,"status":0,"privilege":10,"fail_process":4,"pay_type":3,"relate_goods":[]}]}""",
                    )
                    else -> error("Unexpected endpoint ${request.endpoint}")
                }
            },
            sessionNamespace = KugouSessionNamespace.STANDARD,
        )
        var purchasedLookups = 0
        val authority = KugouStandardDownloadPrivilegeAuthority(
            { context },
            { it.accountIdentity == account && it.sessionGeneration == generation },
            {},
            purchasedEvidenceSource = PurchasedDownloadEvidenceSource { _, _ ->
                purchasedLookups++
                PurchasedPlaybackEvidenceResult.NotPurchased
            },
        )
        val repository = KugouDownloadSourceRepository(
            privilegeDataSource = KugouDownloadPrivilegeDataSource { error("Must use authenticated privilege authority") },
            sourceDataSource = KugouDownloadSourceDataSource { _, _ -> error("Must use authenticated source") },
            standardPrivilegeAuthority = authority,
            authenticatedSourceDataSource = object : KugouAuthenticatedDownloadSourceDataSource {
                override suspend fun fetch(albumAudioId: String, fileHash: String, requestedQuality: AudioQuality) =
                    error("Unused")

                override suspend fun fetchWithIdentity(
                    fileHash: String,
                    requestedQuality: AudioQuality,
                    identityLookup: KugouAudioIdentityLookup,
                ): KugouAuthenticatedTrackerDataResult<KugouDownloadSourceEvidence> =
                    KugouAuthenticatedTrackerDataResult.Success(
                        KugouDownloadSourceEvidence(
                            status = 1,
                            errcode = 0,
                            errorCode = 0,
                            error = null,
                            urls = listOf("http://fsandroid.kugou.com/standard.mp3"),
                            backupUrls = emptyList(),
                            extName = "mp3",
                            timeLength = 210,
                            bitRate = 128000,
                            fileSize = 1024L,
                            hash = STD,
                            privilegeStatus = 1,
                            qualityMarker = "0",
                            failProcess = emptyList(),
                            isHashBackup = 0,
                        ),
                    )
            },
        )
        val request = DownloadRequestIdentity(
            songRef = REF,
            requestedQuality = AudioQuality.Standard,
            providerContentKey = STD,
            backendProvenance = KugouBackendProvenance.Known(KugouBackend.STANDARD),
        )
        val result = repository.resolve(request) as DownloadSourceResult.Success
        assertEquals(listOf("http://fsandroid.kugou.com/standard.mp3"), result.descriptor.sourceCandidates)
        assertEquals(DownloadContainerFamily.Mp3, result.descriptor.containerFamily)
        assertEquals(0, purchasedLookups)
    }

    private class LiteFixture(
        private val unionResponse: AuthenticatedResponse = AuthenticatedResponse(
            200,
            """{"status":1,"error_code":0,"data":{"userid":42,"vip_type":6,"busi_vip":[]}}""",
        ),
        private val includePrivilegeGrant: Boolean = false,
        private val includeSongGrantOnRetry: Boolean = true,
        private val requireSongGrantForSuccess: Boolean = false,
        private val songAuthBody: String =
            """{"status":1,"error_code":0,"data":{"userid":42,"module_id":51,"album_audio_id":222,"hash":"$HQ","auth":"song-auth","open_time":1787673734}}""",
        private val sourceBody: String =
            """{"status":1,"errcode":0,"error_code":0,"url":["https://fsandroid.kugou.com/ok.mp3"],"hash":"$HQ","std_hash":"$STD","extName":"mp3","timeLength":210,"bitRate":320000,"fileSize":4096}""",
    ) {
        val calls = mutableListOf<AuthenticatedRequest>()
        val purposes: List<com.wenking.samoyedmusic.feature.account.auth.AuthenticatedRequestPurpose> get() = calls.map { it.purpose }
        private val account = AccountIdentity(AccountProvider.KUGOU, "42")
        private val generation = SessionGeneration(9L, KugouSessionNamespace.LITE)
        private val context = AuthenticatedRequestContext(
            accountIdentity = account,
            sessionGeneration = generation,
            provider = AccountProvider.KUGOU,
            deviceContext = AuthenticatedDeviceContext("mid", "uuid", "-", "android"),
            executor = AuthenticatedRequestExecutor { request ->
                calls += request
                when (request.purpose) {
                    LITE_DOWNLOAD_PRIVILEGE_PURPOSE -> {
                        val requestedQuality = JsonParser.parseString(requireNotNull(request.body)).asJsonObject
                            .getAsJsonArray("qualities")[0].asString
                        val tracker = if (includePrivilegeGrant) {
                            ""","tracker_info":{"auth":"priv-auth","module_id":51,"open_time":1787673734}"""
                        } else {
                            ""
                        }
                        val targetHash = if (requestedQuality == "128") STD else HQ
                        AuthenticatedResponse(
                            200,
                            """{"status":1,"error_code":0,"data":[{"quality":"128","level":2,"hash":"$STD","status":0,"privilege":8,"fail_process":4,"pay_type":3,"album_audio_id":222,"relate_goods":[{"quality":"$requestedQuality","level":${if (requestedQuality == "128") 2 else 4},"hash":"$targetHash","status":0,"privilege":10,"fail_process":4,"pay_type":3,"album_audio_id":222$tracker}]}]}""",
                        )
                    }
                    LITE_VIP_ENTITLEMENT_PURPOSE -> unionResponse
                    LITE_VIP_IDENTITY_PURPOSE -> AuthenticatedResponse(
                        200,
                        """{"status":1,"data":[{"base":{"album_audio_id":222,"album_id":444},"audio_info":{"hash":"$STD","hash_320":"$HQ"}}]}""",
                    )
                    LITE_VIP_SHORT_USER_VERIFY_PURPOSE -> AuthenticatedResponse(
                        200,
                        """{"status":1,"error_code":0,"data":{"userid":42,"module_id":51,"auth":"user-auth"}}""",
                    )
                    LITE_VIP_SHORT_SONG_AUTH_PURPOSE -> AuthenticatedResponse(200, songAuthBody)
                    LITE_DOWNLOAD_SOURCE_PURPOSE -> {
                        val hasGrant = request.query["grant_kind"] == "auth"
                        if ((!includeSongGrantOnRetry && !includePrivilegeGrant) || (requireSongGrantForSuccess && !hasGrant)) {
                            AuthenticatedResponse(200, """{"status":3,"errcode":0,"error_code":0,"url":[]}""")
                        } else {
                            AuthenticatedResponse(200, sourceBody)
                        }
                    }
                    else -> error("Unexpected Lite request purpose ${request.purpose.value}")
                }
            },
            sessionNamespace = KugouSessionNamespace.LITE,
        )
        val authority = KugouLiteDownloadAuthority(
            availability = { ProductionMediaAuthAvailability.Available(context) },
            isCurrent = { it.accountIdentity == account && it.sessionGeneration == generation },
        )
    }

    private companion object {
        val REF = RemoteCatalogRef(RemoteCatalogProvider.Kugou, RemoteCatalogEntityKind.Song, "9001")
        const val STD = "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa"
        const val HQ = "bbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbb"
        const val OTHER = "cccccccccccccccccccccccccccccccc"

        fun song() = Song(
            id = REF.canonicalId(),
            hash = STD,
            title = "Global Repair Song",
            artist = "Repair Artist",
            album = "Repair Album",
            artworkUrl = null,
            durationMs = 210_000,
            quality = AudioQuality.HighQuality,
            playbackAccess = PlaybackAccess.VipRequired,
            providerAlbumId = "444",
        )
    }
}
