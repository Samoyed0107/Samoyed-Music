package com.wenking.samoyedmusic.data.remote.kugou.download

import com.wenking.samoyedmusic.core.model.*
import com.wenking.samoyedmusic.core.remote.*
import com.wenking.samoyedmusic.data.remote.kugou.KugouAudioIdentityLookup
import com.wenking.samoyedmusic.data.remote.kugou.auth.*
import com.wenking.samoyedmusic.feature.account.auth.*
import com.wenking.samoyedmusic.feature.account.purchased.*
import com.wenking.samoyedmusic.feature.download.*
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class StandardPurchasedDownloadR1Test {
    private val songRef = RemoteCatalogRef(
        RemoteCatalogProvider.Kugou,
        RemoteCatalogEntityKind.Song,
        "179952251",
    )
    private val query = DownloadCapabilityQuery(songRef, STANDARD_HASH)

    private class Session(
        var vipType: Int = 0,
        var tuple: String = "0,2,4,1",
    ) {
        var current = true
        var generation = 1L
        var account = AccountIdentity(AccountProvider.KUGOU, "42")
        val calls = mutableListOf<AuthenticatedRequest>()

        val context: AuthenticatedRequestContext
            get() = AuthenticatedRequestContext(
                account,
                SessionGeneration(generation, KugouSessionNamespace.STANDARD),
                AccountProvider.KUGOU,
                AuthenticatedDeviceContext("mid", "uuid", "dfid", "device"),
                AuthenticatedRequestExecutor { request ->
                    calls += request
                    when (request.endpoint) {
                        "/kmr/v2/audio" -> AuthenticatedResponse(
                            200,
                            """{"status":1,"data":[{"base":{"album_audio_id":222,"album_id":444},"audio_info":{"hash":"$STANDARD_HASH","hash_320":"$HQ_HASH"}}]}""",
                        )
                        "/v3/get_my_info" -> AuthenticatedResponse(
                            200,
                            """{"status":1,"error_code":0,"data":{"userid":42,"vip_type":$vipType}}""",
                        )
                        STANDARD_DOWNLOAD_PRIVILEGE_ENDPOINT ->
                            AuthenticatedResponse(200, privilegeBody(tuple, vipType))
                        else -> error("Unexpected authenticated request: " + request.endpoint)
                    }
                },
                sessionNamespace = KugouSessionNamespace.STANDARD,
            )

        fun isCurrent(candidate: AuthenticatedRequestContext): Boolean =
            current &&
                candidate.sessionNamespace == KugouSessionNamespace.STANDARD &&
                candidate.accountIdentity == account &&
                candidate.sessionGeneration == SessionGeneration(
                    generation,
                    KugouSessionNamespace.STANDARD,
                )

        fun authority(purchased: PurchasedDownloadEvidenceSource? = null) =
            KugouStandardDownloadPrivilegeAuthority(
                currentContext = { context },
                isContextCurrent = ::isCurrent,
                purchasedEvidenceSource = purchased,
            )
    }

    @Test
    fun purchasedSingleCandidateReachesExactProviderSource() = runBlocking {
        val session = Session()
        var purchasedLookups = 0
        var sourceCalls = 0
        val purchased = PurchasedDownloadEvidenceSource { context, probe ->
            purchasedLookups++
            assertEquals(222L, probe.albumAudioId)
            assertEquals(444L, probe.albumId)
            assertEquals(AudioQuality.Standard, probe.requestedQuality)
            assertEquals(STANDARD_HASH, probe.providerContentHash)
            PurchasedPlaybackEvidenceResult.Current(
                evidence(context, probe.requestedQuality, probe.providerContentHash),
            )
        }
        val authority = session.authority(purchased)
        val snapshot = (authority.fetch(query) as RemoteDataResult.Success).value
        assertEquals(
            DownloadAccess.ExactSourceCandidate,
            snapshot.evidence.capabilities.getValue(AudioQuality.Standard).access,
        )

        val result = sourceRepository(authority) { _, _ ->
            sourceCalls++
            source()
        }.resolve(request())

        assertTrue(purchasedLookups > 0)
        assertEquals(1, sourceCalls)
        val success = result as DownloadSourceResult.Success
        assertEquals(
            DownloadSourceAuthorityScope.CurrentAccountSession,
            success.descriptor.authorityScope,
        )
    }

    @Test
    fun albumChildCandidateStillReachesExactProviderSource() = runBlocking {
        val session = Session()
        var sourceCalls = 0
        val albumRef = RemoteCatalogRef(
            RemoteCatalogProvider.Kugou,
            RemoteCatalogEntityKind.Album,
            "444",
        )
        val purchased = PurchasedDownloadEvidenceSource { context, probe ->
            PurchasedPlaybackEvidenceResult.Current(
                evidence(
                    context,
                    probe.requestedQuality,
                    probe.providerContentHash,
                    scope = PurchasedPurchaseScope.AlbumChild(albumRef),
                ),
            )
        }
        val result = sourceRepository(session.authority(purchased)) { _, _ ->
            sourceCalls++
            source()
        }.resolve(request())

        assertTrue(result is DownloadSourceResult.Success)
        assertEquals(1, sourceCalls)
    }

    @Test
    fun positiveVipPurchasedAlbumChildObservedTupleStillReachesExactProviderSource() = runBlocking {
        val session = Session(vipType = 6, tuple = "4,10,0,0")
        var sourceCalls = 0
        val albumRef = RemoteCatalogRef(
            RemoteCatalogProvider.Kugou,
            RemoteCatalogEntityKind.Album,
            "444",
        )
        val purchased = PurchasedDownloadEvidenceSource { context, probe ->
            PurchasedPlaybackEvidenceResult.Current(
                evidence(
                    context,
                    probe.requestedQuality,
                    probe.providerContentHash,
                    scope = PurchasedPurchaseScope.AlbumChild(albumRef),
                ),
            )
        }

        val authority = session.authority(purchased)
        val snapshot = (authority.fetch(query) as RemoteDataResult.Success).value
        assertEquals(
            DownloadAccess.ExactSourceCandidate,
            snapshot.evidence.capabilities.getValue(AudioQuality.Standard).access,
        )

        val denied = sourceRepository(authority) { _, _ ->
            sourceCalls++
            source(status = 2, fail = listOf("buy"))
        }.resolve(request())
        assertTrue(denied is DownloadSourceResult.Failure)
        assertEquals(1, sourceCalls)

        val result = sourceRepository(authority) { _, _ ->
            sourceCalls++
            source()
        }.resolve(request())
        assertTrue(result is DownloadSourceResult.Success)
        assertEquals(2, sourceCalls)
    }

    @Test
    fun purchasedAbsenceDoesNotChangeExistingFreeOrVipRoutes() = runBlocking {
        var lookups = 0
        val absent = PurchasedDownloadEvidenceSource { _, _ ->
            lookups++
            PurchasedPlaybackEvidenceResult.NotPurchased
        }

        val free = Session(vipType = 0, tuple = "1,0,0,0")
        val freeSnapshot = (free.authority(absent).fetch(query) as RemoteDataResult.Success).value
        assertEquals(
            DownloadAccess.Free,
            freeSnapshot.evidence.capabilities.getValue(AudioQuality.Standard).access,
        )

        val vip = Session(vipType = 6, tuple = "0,10,4,3")
        val vipSnapshot = (vip.authority(absent).fetch(query) as RemoteDataResult.Success).value
        assertEquals(
            DownloadAccess.VipRequired,
            vipSnapshot.evidence.capabilities.getValue(AudioQuality.Standard).access,
        )
        assertEquals(0, lookups)
    }

    @Test
    fun purchasedEvidenceUnavailableDoesNotGloballyDenyProviderCapability() = runBlocking {
        val unavailable = PurchasedDownloadEvidenceSource { _, _ ->
            PurchasedPlaybackEvidenceResult.Unavailable(PurchasedReadFailure.Transport)
        }
        val snapshot = (
            Session().authority(unavailable).fetch(query) as RemoteDataResult.Success
        ).value
        assertTrue(
            snapshot.evidence.capabilities.getValue(AudioQuality.Standard).access
                is DownloadAccess.Unavailable,
        )
    }

    @Test
    fun purchasedEvidenceIsCandidateNotGrant_providerDenialStillFails() = runBlocking {
        var sourceCalls = 0
        val authority = Session().authority(currentPurchased())
        val result = sourceRepository(authority) { _, _ ->
            sourceCalls++
            source(status = 2, fail = listOf("buy"))
        }.resolve(request())

        assertTrue(result is DownloadSourceResult.Failure)
        assertEquals(1, sourceCalls)
    }

    @Test
    fun crossAccountPurchasedEvidenceCannotCreateCandidate() = runBlocking {
        val session = Session()
        val foreign = PurchasedDownloadEvidenceSource { context, probe ->
            PurchasedPlaybackEvidenceResult.Current(
                evidence(
                    context,
                    probe.requestedQuality,
                    probe.providerContentHash,
                    account = AccountIdentity(AccountProvider.KUGOU, "99"),
                ),
            )
        }
        val snapshot = (session.authority(foreign).fetch(query) as RemoteDataResult.Success).value
        assertTrue(
            snapshot.evidence.capabilities.getValue(AudioQuality.Standard).access
                is DownloadAccess.Unavailable,
        )
    }

    @Test
    fun sessionGenerationChangeDuringPurchasedLookupRejectsOldCandidate() = runBlocking {
        val session = Session()
        val purchased = PurchasedDownloadEvidenceSource { context, probe ->
            session.generation++
            PurchasedPlaybackEvidenceResult.Current(
                evidence(context, probe.requestedQuality, probe.providerContentHash),
            )
        }
        assertEquals(
            RemoteDataResult.Failure(RemoteDataError.AuthRequired),
            session.authority(purchased).fetch(query),
        )
    }

    @Test
    fun explicitPurchasedIdentityConflictFailsClosed() = runBlocking {
        val session = Session()
        val conflicting = PurchasedDownloadEvidenceSource { context, probe ->
            PurchasedPlaybackEvidenceResult.Current(
                evidence(
                    context,
                    probe.requestedQuality,
                    probe.providerContentHash,
                    albumAudioId = 223L,
                ),
            )
        }
        val snapshot = (session.authority(conflicting).fetch(query) as RemoteDataResult.Success).value
        assertTrue(
            snapshot.evidence.capabilities.getValue(AudioQuality.Standard).access
                is DownloadAccess.Unavailable,
        )
    }

    @Test
    fun genericPurchasedCandidateSourceFailuresNeverBecomeEntitlement() = runBlocking {
        val failures = listOf(
            KugouAuthenticatedTrackerFailure.Transport,
            KugouAuthenticatedTrackerFailure.TransientAuthFailure(AuthFailure.Timeout),
            KugouAuthenticatedTrackerFailure.ProviderFailure(503),
        )
        for (failure in failures) {
            val result = sourceRepositoryFailure(
                Session().authority(currentPurchased()),
                failure,
            ).resolve(request()) as DownloadSourceResult.Failure
            assertNotEquals(
                DownloadSourceFailure.AccessRestricted(DownloadAccess.VipRequired),
                result.failure,
            )
        }
    }

    private fun currentPurchased() = PurchasedDownloadEvidenceSource { context, probe ->
        PurchasedPlaybackEvidenceResult.Current(
            evidence(context, probe.requestedQuality, probe.providerContentHash),
        )
    }

    private fun evidence(
        context: AuthenticatedRequestContext,
        quality: AudioQuality,
        renditionHash: String,
        account: AccountIdentity = context.accountIdentity,
        generation: SessionGeneration = context.sessionGeneration,
        albumAudioId: Long = 222L,
        albumId: Long? = 444L,
        scope: PurchasedPurchaseScope = PurchasedPurchaseScope.Single,
    ) = PurchasedContentEvidence(
        account,
        generation,
        KugouSessionNamespace.STANDARD,
        PurchasedTrackIdentity(
            RemoteCatalogRef(
                RemoteCatalogProvider.Kugou,
                RemoteCatalogEntityKind.Song,
                albumAudioId.toString(),
            ),
            STANDARD_HASH,
            mapOf(quality to renditionHash),
            albumAudioId,
            albumId,
        ),
        scope,
    )

    private fun request() = DownloadRequestIdentity(
        songRef,
        AudioQuality.Standard,
        STANDARD_HASH,
        backendProvenance = KugouBackendProvenance.Known(KugouBackend.STANDARD),
    )

    private fun sourceRepository(
        authority: StandardDownloadPrivilegeAuthority,
        response: (String, AudioQuality) -> KugouDownloadSourceEvidence,
    ) = KugouDownloadSourceRepository(
        privilegeDataSource = KugouDownloadPrivilegeDataSource {
            KugouDownloadPrivilegeResponseParser().parse(privilegeBody("0,8,4,3", 6))
        },
        sourceDataSource = KugouDownloadSourceDataSource { _, _ ->
            error("Purchased candidate must use authenticated source")
        },
        standardPrivilegeAuthority = authority,
        authenticatedSourceDataSource = object : KugouAuthenticatedDownloadSourceDataSource {
            override suspend fun fetch(
                albumAudioId: String,
                fileHash: String,
                requestedQuality: AudioQuality,
            ): KugouAuthenticatedTrackerDataResult<KugouDownloadSourceEvidence> =
                error("Purchased candidate must hydrate identity")

            override suspend fun fetchWithIdentity(
                fileHash: String,
                requestedQuality: AudioQuality,
                identityLookup: KugouAudioIdentityLookup,
            ) = KugouAuthenticatedTrackerDataResult.Success(response(fileHash, requestedQuality))
        },
    )

    private fun sourceRepositoryFailure(
        authority: StandardDownloadPrivilegeAuthority,
        failure: KugouAuthenticatedTrackerFailure,
    ) = KugouDownloadSourceRepository(
        privilegeDataSource = KugouDownloadPrivilegeDataSource {
            KugouDownloadPrivilegeResponseParser().parse(privilegeBody("0,8,4,3", 6))
        },
        sourceDataSource = KugouDownloadSourceDataSource { _, _ ->
            error("Purchased candidate must use authenticated source")
        },
        standardPrivilegeAuthority = authority,
        authenticatedSourceDataSource = object : KugouAuthenticatedDownloadSourceDataSource {
            override suspend fun fetch(
                albumAudioId: String,
                fileHash: String,
                requestedQuality: AudioQuality,
            ): KugouAuthenticatedTrackerDataResult<KugouDownloadSourceEvidence> =
                error("Purchased candidate must hydrate identity")

            override suspend fun fetchWithIdentity(
                fileHash: String,
                requestedQuality: AudioQuality,
                identityLookup: KugouAudioIdentityLookup,
            ) = KugouAuthenticatedTrackerDataResult.Failure(failure)
        },
    )

    private fun source(
        status: Int = 1,
        hash: String = STANDARD_HASH,
        fail: List<String> = emptyList(),
    ) = KugouDownloadSourceEvidence(
        status,
        null,
        null,
        null,
        listOf("https://fsandroid.kugou.com/purchased-fixture.mp3"),
        emptyList(),
        "mp3",
        1000,
        128000,
        456,
        hash,
        null,
        "128",
        fail,
        0,
    )

    companion object {
        private const val STANDARD_HASH = "bb3a52a28c6c0c00b25b1908c52f30f0"
        private const val HQ_HASH = "43df44a29889ace7a53fab2b5c4e1182"

        private fun privilegeBody(tuple: String, vipType: Int): String {
            val parts = tuple.split(',')
            return """{"status":1,"error_code":0,"userinfo":{"vip_type":$vipType},"data":[{"quality":"128","hash":"$STANDARD_HASH","album_id":"444","album_audio_id":222,"status":""" +
                parts[0] + ""","privilege":""" + parts[1] + ""","fail_process":""" +
                parts[2] + ""","pay_type":""" + parts[3] + ""","relate_goods":[]}]}"""
        }
    }
}
