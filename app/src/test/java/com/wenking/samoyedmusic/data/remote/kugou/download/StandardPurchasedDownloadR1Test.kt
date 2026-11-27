package com.wenking.samoyedmusic.data.remote.kugou.download

import com.wenking.samoyedmusic.core.model.*
import com.wenking.samoyedmusic.core.remote.*
import com.wenking.samoyedmusic.data.remote.kugou.KugouAudioIdentityLookup
import com.wenking.samoyedmusic.data.remote.kugou.auth.*
import com.wenking.samoyedmusic.feature.account.auth.*
import com.wenking.samoyedmusic.feature.account.purchased.*
import com.wenking.samoyedmusic.feature.download.*
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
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
        var identityAlbumId: String? = "444",
        var privilegeAlbumId: String? = "444",
        var privilegeResourceHash: String = STANDARD_HASH,
        var relateGoodsJson: String = "[]",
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
                        "/kmr/v2/audio" -> {
                            val albumField = identityAlbumId?.let { ""","album_id":$it""" }.orEmpty()
                            AuthenticatedResponse(
                                200,
                                """{"status":1,"data":[{"base":{"album_audio_id":222$albumField},"audio_info":{"hash":"$STANDARD_HASH","hash_320":"$HQ_HASH","hash_flac":"$SQ_HASH"}}]}""",
                            )
                        }
                        "/v3/get_my_info" -> AuthenticatedResponse(
                            200,
                            """{"status":1,"error_code":0,"data":{"userid":42,"vip_type":$vipType}}""",
                        )
                        STANDARD_DOWNLOAD_PRIVILEGE_ENDPOINT -> AuthenticatedResponse(
                            200,
                            privilegeBody(
                                tuple = tuple,
                                vipType = vipType,
                                albumId = privilegeAlbumId,
                                hash = privilegeResourceHash,
                                relateGoodsJson = relateGoodsJson,
                            ),
                        )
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

    @Test
    fun positiveAlbumFreeAndVipRoutesPreserveNoRegressionWithPurchasedSource() = runBlocking {
        var lookups = 0
        val purchased = PurchasedDownloadEvidenceSource { _, _ ->
            lookups++
            PurchasedPlaybackEvidenceResult.NotPurchased
        }

        val free = Session(vipType = 0, tuple = "1,0,0,0")
        val freeSnapshot = (free.authority(purchased).fetch(query) as RemoteDataResult.Success).value
        assertEquals(
            DownloadAccess.Free,
            freeSnapshot.evidence.capabilities.getValue(AudioQuality.Standard).access,
        )

        val vip10 = Session(vipType = 6, tuple = "0,10,4,3")
        val vip10Snapshot = (vip10.authority(purchased).fetch(query) as RemoteDataResult.Success).value
        assertEquals(
            DownloadAccess.VipRequired,
            vip10Snapshot.evidence.capabilities.getValue(AudioQuality.Standard).access,
        )

        val vip8 = Session(vipType = 6, tuple = "0,8,4,3")
        val vip8Snapshot = (vip8.authority(purchased).fetch(query) as RemoteDataResult.Success).value
        assertEquals(
            DownloadAccess.VipRequired,
            vip8Snapshot.evidence.capabilities.getValue(AudioQuality.Standard).access,
        )

        val vipExact = Session(
            vipType = 6,
            tuple = "2,10,0,0",
            relateGoodsJson = """[{"id":777,"album_id":444,"album_audio_id":222,"quality":"320","hash":"$HQ_HASH","status":2,"privilege":10,"fail_process":0,"pay_type":0}]""",
        )
        val vipExactSnapshot = (vipExact.authority(purchased).fetch(query) as RemoteDataResult.Success).value
        assertEquals(
            DownloadAccess.ExactSourceCandidate,
            vipExactSnapshot.evidence.capabilities.getValue(AudioQuality.Standard).access,
        )
        assertEquals(
            DownloadAccess.ExactSourceCandidate,
            vipExactSnapshot.evidence.capabilities.getValue(AudioQuality.HighQuality).access,
        )
        assertEquals(0, lookups)
    }

    @Test
    fun albumlessFreeAndVipRoutesSucceedWithoutInvalidResponseWithPurchasedSource() = runBlocking {
        var lookups = 0
        val purchased = PurchasedDownloadEvidenceSource { _, _ ->
            lookups++
            PurchasedPlaybackEvidenceResult.NotPurchased
        }

        val freeWithZeroAlbum = Session(
            vipType = 0,
            tuple = "1,0,0,0",
            identityAlbumId = null,
            privilegeAlbumId = "0",
        )
        val freeZeroSnapshot = (
            freeWithZeroAlbum.authority(purchased).fetch(query) as RemoteDataResult.Success
        ).value
        assertEquals(
            DownloadAccess.Free,
            freeZeroSnapshot.evidence.capabilities.getValue(AudioQuality.Standard).access,
        )

        val freeOmittedAlbum = Session(
            vipType = 0,
            tuple = "1,0,0,0",
            identityAlbumId = null,
            privilegeAlbumId = null,
        )
        val freeOmittedSnapshot = (
            freeOmittedAlbum.authority(purchased).fetch(query) as RemoteDataResult.Success
        ).value
        assertEquals(
            DownloadAccess.Free,
            freeOmittedSnapshot.evidence.capabilities.getValue(AudioQuality.Standard).access,
        )

        val vip10 = Session(
            vipType = 6,
            tuple = "0,10,4,3",
            identityAlbumId = null,
            privilegeAlbumId = "0",
        )
        val vip10Snapshot = (vip10.authority(purchased).fetch(query) as RemoteDataResult.Success).value
        assertEquals(
            DownloadAccess.VipRequired,
            vip10Snapshot.evidence.capabilities.getValue(AudioQuality.Standard).access,
        )

        val vip8 = Session(
            vipType = 6,
            tuple = "0,8,4,3",
            identityAlbumId = null,
            privilegeAlbumId = "0",
        )
        val vip8Snapshot = (vip8.authority(purchased).fetch(query) as RemoteDataResult.Success).value
        assertEquals(
            DownloadAccess.VipRequired,
            vip8Snapshot.evidence.capabilities.getValue(AudioQuality.Standard).access,
        )

        val vipExact = Session(
            vipType = 6,
            tuple = "2,10,0,0",
            identityAlbumId = null,
            privilegeAlbumId = "0",
            relateGoodsJson = """[
                {"id":777,"album_id":0,"album_audio_id":222,"quality":"320","hash":"$HQ_HASH","status":2,"privilege":10,"fail_process":0,"pay_type":0},
                {"id":778,"album_audio_id":222,"quality":"flac","hash":"$SQ_HASH","status":2,"privilege":10,"fail_process":0,"pay_type":0}
            ]""",
        )
        val vipExactSnapshot = (vipExact.authority(purchased).fetch(query) as RemoteDataResult.Success).value
        assertEquals(
            DownloadAccess.ExactSourceCandidate,
            vipExactSnapshot.evidence.capabilities.getValue(AudioQuality.Standard).access,
        )
        assertEquals(
            DownloadAccess.ExactSourceCandidate,
            vipExactSnapshot.evidence.capabilities.getValue(AudioQuality.HighQuality).access,
        )
        assertEquals(
            DownloadAccess.ExactSourceCandidate,
            vipExactSnapshot.evidence.capabilities.getValue(AudioQuality.SuperQuality).access,
        )
        assertEquals(0, lookups)
    }

    @Test
    fun albumlessPurchasedSingleStandardAndHigherTierReachExactSource() = runBlocking {
        for ((vipType, tuple) in listOf(0 to "0,2,4,1", 6 to "4,10,0,0")) {
            val parts = tuple.split(',')
            val relateGoods = """[
                {"id":777,"album_audio_id":222,"quality":"320","hash":"$HQ_HASH","status":${parts[0]},"privilege":${parts[1]},"fail_process":${parts[2]},"pay_type":${parts[3]}},
                {"id":778,"album_id":0,"album_audio_id":222,"quality":"flac","hash":"$SQ_HASH","status":${parts[0]},"privilege":${parts[1]},"fail_process":${parts[2]},"pay_type":${parts[3]}}
            ]"""
            val session = Session(
                vipType = vipType,
                tuple = tuple,
                identityAlbumId = null,
                privilegeAlbumId = "0",
                relateGoodsJson = relateGoods,
            )
            val probedQualities = mutableListOf<AudioQuality>()
            val purchased = PurchasedDownloadEvidenceSource { context, probe ->
                assertEquals(222L, probe.albumAudioId)
                assertNull(probe.albumId)
                probedQualities += probe.requestedQuality
                PurchasedPlaybackEvidenceResult.Current(
                    evidence(
                        context = context,
                        quality = probe.requestedQuality,
                        renditionHash = probe.providerContentHash,
                        albumId = null,
                        scope = PurchasedPurchaseScope.Single,
                    ),
                )
            }
            val authority = session.authority(purchased)
            val snapshot = (authority.fetch(query) as RemoteDataResult.Success).value
            assertEquals(
                setOf(AudioQuality.Standard, AudioQuality.HighQuality, AudioQuality.SuperQuality),
                probedQualities.toSet(),
            )
            assertEquals(
                DownloadAccess.ExactSourceCandidate,
                snapshot.evidence.capabilities.getValue(AudioQuality.Standard).access,
            )
            assertEquals(
                DownloadAccess.ExactSourceCandidate,
                snapshot.evidence.capabilities.getValue(AudioQuality.HighQuality).access,
            )
            assertEquals(
                DownloadAccess.ExactSourceCandidate,
                snapshot.evidence.capabilities.getValue(AudioQuality.SuperQuality).access,
            )

            val sourceHashes = mutableListOf<String>()
            val repo = sourceRepository(authority) { hash, requestedQuality ->
                sourceHashes += hash
                source(hash = hash, quality = requestedQuality)
            }
            assertTrue(repo.resolve(request()) is DownloadSourceResult.Success)
            assertTrue(repo.resolve(request(AudioQuality.HighQuality)) is DownloadSourceResult.Success)
            assertEquals(listOf(STANDARD_HASH, HQ_HASH), sourceHashes)
        }
    }

    @Test
    fun albumlessSongRejectsForeignAlbumGoodsAndAlbumChildOnlyEvidence() = runBlocking {
        // Foreign real album (999) on higher tier must never be admitted or probed on an albumless song.
        val foreignZeroTwo = Session(
            vipType = 0,
            tuple = "1,0,0,0",
            identityAlbumId = null,
            privilegeAlbumId = "0",
            relateGoodsJson = """[{"id":777,"album_id":999,"album_audio_id":222,"quality":"320","hash":"$HQ_HASH","status":0,"privilege":2,"fail_process":4,"pay_type":1}]""",
        )
        val probedForeignZeroTwo = mutableListOf<AudioQuality>()
        val singlePurchasedZeroTwo = PurchasedDownloadEvidenceSource { context, probe ->
            probedForeignZeroTwo += probe.requestedQuality
            PurchasedPlaybackEvidenceResult.Current(
                evidence(
                    context = context,
                    quality = probe.requestedQuality,
                    renditionHash = probe.providerContentHash,
                    albumId = null,
                    scope = PurchasedPurchaseScope.Single,
                ),
            )
        }
        val foreignAuthority = foreignZeroTwo.authority(singlePurchasedZeroTwo)
        val foreignSnapshot = (foreignAuthority.fetch(query) as RemoteDataResult.Success).value
        assertEquals(emptyList<AudioQuality>(), probedForeignZeroTwo)
        assertEquals(
            DownloadAccess.Free,
            foreignSnapshot.evidence.capabilities.getValue(AudioQuality.Standard).access,
        )
        assertTrue(
            foreignSnapshot.evidence.capabilities.getValue(AudioQuality.HighQuality).access
                is DownloadAccess.Unavailable,
        )
        var foreignSourceCalls = 0
        val foreignResult = sourceRepository(foreignAuthority) { hash, _ ->
            foreignSourceCalls++
            source(hash = hash)
        }.resolve(request(AudioQuality.HighQuality, HQ_HASH))
        assertTrue(foreignResult is DownloadSourceResult.Failure)
        assertEquals(0, foreignSourceCalls)

        val foreignObserved = Session(
            vipType = 6,
            tuple = "1,0,0,0",
            identityAlbumId = null,
            privilegeAlbumId = "0",
            relateGoodsJson = """[{"id":777,"album_id":999,"album_audio_id":222,"quality":"320","hash":"$HQ_HASH","status":4,"privilege":10,"fail_process":0,"pay_type":0}]""",
        )
        val probedForeignObserved = mutableListOf<AudioQuality>()
        val singlePurchasedObserved = PurchasedDownloadEvidenceSource { context, probe ->
            probedForeignObserved += probe.requestedQuality
            PurchasedPlaybackEvidenceResult.Current(
                evidence(
                    context = context,
                    quality = probe.requestedQuality,
                    renditionHash = probe.providerContentHash,
                    albumId = null,
                    scope = PurchasedPurchaseScope.Single,
                ),
            )
        }
        val foreignObservedSnapshot = (
            foreignObserved.authority(singlePurchasedObserved).fetch(query) as RemoteDataResult.Success
        ).value
        assertEquals(emptyList<AudioQuality>(), probedForeignObserved)
        assertNotEquals(
            DownloadAccess.ExactSourceCandidate,
            foreignObservedSnapshot.evidence.capabilities.getValue(AudioQuality.HighQuality).access,
        )

        // AlbumChild-only evidence must NOT be admitted when probe.albumId == null.
        val albumRef = RemoteCatalogRef(RemoteCatalogProvider.Kugou, RemoteCatalogEntityKind.Album, "444")
        val albumChildSession = Session(
            vipType = 0,
            tuple = "0,2,4,1",
            identityAlbumId = null,
            privilegeAlbumId = "0",
            relateGoodsJson = """[{"id":777,"album_id":0,"album_audio_id":222,"quality":"320","hash":"$HQ_HASH","status":0,"privilege":2,"fail_process":4,"pay_type":1}]""",
        )
        val probedChild = mutableListOf<AudioQuality>()
        val albumChildOnly = PurchasedDownloadEvidenceSource { context, probe ->
            assertNull(probe.albumId)
            probedChild += probe.requestedQuality
            PurchasedPlaybackEvidenceResult.Current(
                evidence(
                    context = context,
                    quality = probe.requestedQuality,
                    renditionHash = probe.providerContentHash,
                    albumId = 444L,
                    scope = PurchasedPurchaseScope.AlbumChild(albumRef),
                ),
            )
        }
        val childAuthority = albumChildSession.authority(albumChildOnly)
        val childSnapshot = (childAuthority.fetch(query) as RemoteDataResult.Success).value
        assertEquals(setOf(AudioQuality.Standard, AudioQuality.HighQuality), probedChild.toSet())
        assertTrue(
            childSnapshot.evidence.capabilities.getValue(AudioQuality.Standard).access
                is DownloadAccess.Unavailable,
        )
        assertTrue(
            childSnapshot.evidence.capabilities.getValue(AudioQuality.HighQuality).access
                is DownloadAccess.Unavailable,
        )
        var childSourceCalls = 0
        val childSourceResult = sourceRepository(childAuthority) { hash, _ ->
            childSourceCalls++
            source(hash = hash)
        }.resolve(request())
        assertTrue(childSourceResult is DownloadSourceResult.Failure)
        assertEquals(0, childSourceCalls)

        val albumChildObserved = Session(
            vipType = 6,
            tuple = "4,10,0,0",
            identityAlbumId = null,
            privilegeAlbumId = "0",
        )
        val childObservedSnapshot = (
            albumChildObserved.authority(albumChildOnly).fetch(query) as RemoteDataResult.Success
        ).value
        assertNotEquals(
            DownloadAccess.ExactSourceCandidate,
            childObservedSnapshot.evidence.capabilities.getValue(AudioQuality.Standard).access,
        )
    }

    @Test
    fun positiveAlbumMismatchAndWrongIdentityHashQualityRemainRejected() = runBlocking {
        var lookups = 0
        val singlePurchased = PurchasedDownloadEvidenceSource { context, probe ->
            lookups++
            PurchasedPlaybackEvidenceResult.Current(
                evidence(
                    context = context,
                    quality = probe.requestedQuality,
                    renditionHash = probe.providerContentHash,
                    albumId = probe.albumId,
                    scope = PurchasedPurchaseScope.Single,
                ),
            )
        }

        // Positive albumId = 444 vs goods.albumId = 999 -> rejected as InvalidResponse.
        val positiveVs999 = Session(
            vipType = 0,
            tuple = "1,0,0,0",
            identityAlbumId = "444",
            privilegeAlbumId = "444",
            relateGoodsJson = """[{"id":777,"album_id":999,"album_audio_id":222,"quality":"320","hash":"$HQ_HASH","status":0,"privilege":2,"fail_process":4,"pay_type":1}]""",
        )
        assertEquals(
            RemoteDataResult.Failure(RemoteDataError.InvalidResponse),
            positiveVs999.authority(singlePurchased).fetch(query),
        )
        assertEquals(0, lookups)

        // Positive albumId = 444 vs goods.albumId = 0 or null -> higher tier not probed and not admitted.
        for (goodsJson in listOf(
            """[{"id":777,"album_id":0,"album_audio_id":222,"quality":"320","hash":"$HQ_HASH","status":0,"privilege":2,"fail_process":4,"pay_type":1}]""",
            """[{"id":777,"album_audio_id":222,"quality":"320","hash":"$HQ_HASH","status":0,"privilege":2,"fail_process":4,"pay_type":1}]""",
        )) {
            val session = Session(
                vipType = 0,
                tuple = "1,0,0,0",
                identityAlbumId = "444",
                privilegeAlbumId = "444",
                relateGoodsJson = goodsJson,
            )
            val authority = session.authority(singlePurchased)
            val snapshot = (authority.fetch(query) as RemoteDataResult.Success).value
            assertEquals(
                DownloadAccess.Free,
                snapshot.evidence.capabilities.getValue(AudioQuality.Standard).access,
            )
            assertTrue(
                snapshot.evidence.capabilities.getValue(AudioQuality.HighQuality).access
                    is DownloadAccess.Unavailable,
            )
            assertTrue(
                sourceRepository(authority) { hash, _ -> source(hash = hash) }
                    .resolve(request(AudioQuality.HighQuality, HQ_HASH)) is DownloadSourceResult.Failure,
            )
        }
        assertEquals(0, lookups)

        // Wrong albumAudioId in relate_goods -> InvalidResponse.
        val wrongGoodsAlbumAudioId = Session(
            vipType = 0,
            tuple = "1,0,0,0",
            identityAlbumId = null,
            privilegeAlbumId = "0",
            relateGoodsJson = """[{"id":777,"album_id":0,"album_audio_id":223,"quality":"320","hash":"$HQ_HASH","status":0,"privilege":2,"fail_process":4,"pay_type":1}]""",
        )
        assertEquals(
            RemoteDataResult.Failure(RemoteDataError.InvalidResponse),
            wrongGoodsAlbumAudioId.authority(singlePurchased).fetch(query),
        )
        assertEquals(0, lookups)

        // Wrong albumAudioId in purchased evidence on albumless song -> stays Unavailable.
        val wrongEvidenceAlbumAudioId = PurchasedDownloadEvidenceSource { context, probe ->
            PurchasedPlaybackEvidenceResult.Current(
                evidence(
                    context = context,
                    quality = probe.requestedQuality,
                    renditionHash = probe.providerContentHash,
                    albumAudioId = 223L,
                    albumId = null,
                ),
            )
        }
        val wrongAudioSnapshot = (
            Session(vipType = 0, tuple = "0,2,4,1", identityAlbumId = null, privilegeAlbumId = "0")
                .authority(wrongEvidenceAlbumAudioId)
                .fetch(query) as RemoteDataResult.Success
        ).value
        assertTrue(
            wrongAudioSnapshot.evidence.capabilities.getValue(AudioQuality.Standard).access
                is DownloadAccess.Unavailable,
        )

        // Non-positive goodsId on albumless higher tier -> not probed, stays Unavailable.
        val zeroGoodsId = Session(
            vipType = 0,
            tuple = "1,0,0,0",
            identityAlbumId = null,
            privilegeAlbumId = "0",
            relateGoodsJson = """[{"id":0,"album_id":0,"album_audio_id":222,"quality":"320","hash":"$HQ_HASH","status":0,"privilege":2,"fail_process":4,"pay_type":1}]""",
        )
        val zeroGoodsSnapshot = (zeroGoodsId.authority(singlePurchased).fetch(query) as RemoteDataResult.Success).value
        assertTrue(
            zeroGoodsSnapshot.evidence.capabilities.getValue(AudioQuality.HighQuality).access
                is DownloadAccess.Unavailable,
        )
        assertEquals(0, lookups)

        // Wrong hash in privilege resource or relate_goods -> InvalidResponse.
        val wrongResourceHash = Session(
            vipType = 0,
            tuple = "0,2,4,1",
            identityAlbumId = null,
            privilegeAlbumId = "0",
            privilegeResourceHash = HQ_HASH,
        )
        assertEquals(
            RemoteDataResult.Failure(RemoteDataError.InvalidResponse),
            wrongResourceHash.authority(singlePurchased).fetch(query),
        )
        val malformedRelateHash = Session(
            vipType = 0,
            tuple = "1,0,0,0",
            identityAlbumId = null,
            privilegeAlbumId = "0",
            relateGoodsJson = """[{"id":777,"album_id":0,"album_audio_id":222,"quality":"320","hash":"bad-hash","status":0,"privilege":2,"fail_process":4,"pay_type":1}]""",
        )
        assertEquals(
            RemoteDataResult.Failure(RemoteDataError.InvalidResponse),
            malformedRelateHash.authority(singlePurchased).fetch(query),
        )
        assertEquals(0, lookups)

        // Wrong/unrecognized quality in relate_goods -> requesting HighQuality fails cleanly.
        val wrongQualitySession = Session(
            vipType = 0,
            tuple = "1,0,0,0",
            identityAlbumId = null,
            privilegeAlbumId = "0",
            relateGoodsJson = """[{"id":777,"album_id":0,"album_audio_id":222,"quality":"ogg","hash":"$HQ_HASH","status":0,"privilege":2,"fail_process":4,"pay_type":1}]""",
        )
        val wrongQualityResult = sourceRepository(wrongQualitySession.authority(singlePurchased)) { hash, requestedQuality ->
            source(hash = hash, quality = requestedQuality)
        }.resolve(request(AudioQuality.HighQuality))
        assertEquals(
            DownloadSourceResult.Failure(
                DownloadSourceFailure.InvalidSource("Requested Download rendition is not advertised."),
            ),
            wrongQualityResult,
        )
        assertEquals(0, lookups)
    }

    @Test
    fun albumlessPurchasedDenialsAndStaleSessionNeverAdmit() = runBlocking {
        val albumless = Session(vipType = 0, tuple = "0,2,4,1", identityAlbumId = null, privilegeAlbumId = "0")

        val notPurchased = PurchasedDownloadEvidenceSource { _, _ ->
            PurchasedPlaybackEvidenceResult.NotPurchased
        }
        val notPurchasedSnapshot = (albumless.authority(notPurchased).fetch(query) as RemoteDataResult.Success).value
        assertTrue(
            notPurchasedSnapshot.evidence.capabilities.getValue(AudioQuality.Standard).access
                is DownloadAccess.Unavailable,
        )

        val unavailable = PurchasedDownloadEvidenceSource { _, _ ->
            PurchasedPlaybackEvidenceResult.Unavailable(PurchasedReadFailure.Transport)
        }
        val unavailableSnapshot = (albumless.authority(unavailable).fetch(query) as RemoteDataResult.Success).value
        assertTrue(
            unavailableSnapshot.evidence.capabilities.getValue(AudioQuality.Standard).access
                is DownloadAccess.Unavailable,
        )

        val foreignAccount = PurchasedDownloadEvidenceSource { context, probe ->
            PurchasedPlaybackEvidenceResult.Current(
                evidence(
                    context = context,
                    quality = probe.requestedQuality,
                    renditionHash = probe.providerContentHash,
                    account = AccountIdentity(AccountProvider.KUGOU, "99"),
                    albumId = null,
                ),
            )
        }
        val foreignAccountSnapshot = (albumless.authority(foreignAccount).fetch(query) as RemoteDataResult.Success).value
        assertTrue(
            foreignAccountSnapshot.evidence.capabilities.getValue(AudioQuality.Standard).access
                is DownloadAccess.Unavailable,
        )

        val staleResult = PurchasedDownloadEvidenceSource { _, _ -> PurchasedPlaybackEvidenceResult.Stale }
        assertEquals(
            RemoteDataResult.Failure(RemoteDataError.AuthRequired),
            albumless.authority(staleResult).fetch(query),
        )

        val generationChanged = PurchasedDownloadEvidenceSource { context, probe ->
            albumless.generation++
            PurchasedPlaybackEvidenceResult.Current(
                evidence(context, probe.requestedQuality, probe.providerContentHash, albumId = null),
            )
        }
        assertEquals(
            RemoteDataResult.Failure(RemoteDataError.AuthRequired),
            albumless.authority(generationChanged).fetch(query),
        )
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun productionRuntimeConstructorExercisesRealPurchasedSourceOnAlbumlessSongs() = runTest {
        // 1. Real KugouStandardDownloadPrivilegeAuthority(runtime) with albumless purchased single:
        //    Standard & HighQuality (goods.albumId = 0) are admitted; foreign SuperQuality (goods.albumId = 999) is not.
        val purchasedEndpoints = mutableListOf<String>()
        val runtimePurchased = standardRuntime(this) { request ->
            purchasedEndpoints += request.endpoint
            when (request.endpoint) {
                "/kmr/v2/audio" -> AuthenticatedResponse(
                    200,
                    """{"status":1,"data":[{"base":{"album_audio_id":222},"audio_info":{"hash":"$STANDARD_HASH","hash_320":"$HQ_HASH","hash_flac":"$SQ_HASH"}}]}""",
                )
                "/v3/get_my_info" -> AuthenticatedResponse(
                    200,
                    """{"status":1,"error_code":0,"data":{"userid":42,"vip_type":0}}""",
                )
                STANDARD_DOWNLOAD_PRIVILEGE_ENDPOINT -> AuthenticatedResponse(
                    200,
                    privilegeBody(
                        tuple = "0,2,4,1",
                        vipType = 0,
                        albumId = "0",
                        relateGoodsJson = """[
                            {"id":777,"album_id":0,"album_audio_id":222,"quality":"320","hash":"$HQ_HASH","status":0,"privilege":2,"fail_process":4,"pay_type":1},
                            {"id":778,"album_id":999,"album_audio_id":222,"quality":"flac","hash":"$SQ_HASH","status":0,"privilege":2,"fail_process":4,"pay_type":1}
                        ]""",
                    ),
                )
                PURCHASED_SONGS_PATH -> AuthenticatedResponse(
                    200,
                    """{"status":1,"data":{"total":1,"goods":[{"type":"audio","id":184659,"name":"Albumless Single","author_name":"Artist","album_audio_id":222,"audio_info":{"hash":"$STANDARD_HASH","hash_128":"$STANDARD_HASH","hash_320":"$HQ_HASH"}}]}}""",
                )
                PURCHASED_ALBUMS_PATH -> AuthenticatedResponse(
                    200,
                    """{"status":1,"data":{"total":0,"goods":[]}}""",
                )
                else -> error("Unexpected endpoint: ${request.endpoint}")
            }
        }
        advanceUntilIdle()
        val realAuthority = KugouStandardDownloadPrivilegeAuthority(runtimePurchased)
        val purchasedSnapshot = (realAuthority.fetch(query) as RemoteDataResult.Success).value
        assertTrue(purchasedEndpoints.contains(PURCHASED_SONGS_PATH))
        assertTrue(purchasedEndpoints.contains(PURCHASED_ALBUMS_PATH))
        assertEquals(
            DownloadAccess.ExactSourceCandidate,
            purchasedSnapshot.evidence.capabilities.getValue(AudioQuality.Standard).access,
        )
        assertEquals(
            DownloadAccess.ExactSourceCandidate,
            purchasedSnapshot.evidence.capabilities.getValue(AudioQuality.HighQuality).access,
        )
        assertTrue(
            purchasedSnapshot.evidence.capabilities.getValue(AudioQuality.SuperQuality).access
                is DownloadAccess.Unavailable,
        )

        val sourceHashes = mutableListOf<String>()
        val repo = sourceRepository(realAuthority) { hash, requestedQuality ->
            sourceHashes += hash
            source(hash = hash, quality = requestedQuality)
        }
        assertTrue(repo.resolve(request()) is DownloadSourceResult.Success)
        assertTrue(repo.resolve(request(AudioQuality.HighQuality)) is DownloadSourceResult.Success)
        assertTrue(repo.resolve(request(AudioQuality.SuperQuality)) is DownloadSourceResult.Failure)
        assertEquals(listOf(STANDARD_HASH, HQ_HASH), sourceHashes)

        // 2. Real KugouStandardDownloadPrivilegeAuthority(runtime) with AlbumChild-only catalog does not admit albumless song.
        val runtimeAlbumOnly = standardRuntime(this) { request ->
            when (request.endpoint) {
                "/kmr/v2/audio" -> AuthenticatedResponse(
                    200,
                    """{"status":1,"data":[{"base":{"album_audio_id":222},"audio_info":{"hash":"$STANDARD_HASH"}}]}""",
                )
                "/v3/get_my_info" -> AuthenticatedResponse(
                    200,
                    """{"status":1,"error_code":0,"data":{"userid":42,"vip_type":0}}""",
                )
                STANDARD_DOWNLOAD_PRIVILEGE_ENDPOINT -> AuthenticatedResponse(
                    200,
                    privilegeBody(tuple = "0,2,4,1", vipType = 0, albumId = "0"),
                )
                PURCHASED_SONGS_PATH -> AuthenticatedResponse(200, """{"status":1,"data":{"total":0,"goods":[]}}""")
                PURCHASED_ALBUMS_PATH -> AuthenticatedResponse(
                    200,
                    """{"status":1,"data":{"total":1,"goods":[{"id":444,"album_id":444,"album_name":"Album","singer_name":"Artist"}]}}""",
                )
                else -> error("Unexpected endpoint: ${request.endpoint}")
            }
        }
        advanceUntilIdle()
        val albumOnlySnapshot = (
            KugouStandardDownloadPrivilegeAuthority(runtimeAlbumOnly).fetch(query) as RemoteDataResult.Success
        ).value
        assertTrue(
            albumOnlySnapshot.evidence.capabilities.getValue(AudioQuality.Standard).access
                is DownloadAccess.Unavailable,
        )

        // 3. Real KugouStandardDownloadPrivilegeAuthority(runtime) on albumless Free (1,0,0,0) succeeds with 0 purchased reads.
        val freeEndpoints = mutableListOf<String>()
        val runtimeFree = standardRuntime(this) { request ->
            freeEndpoints += request.endpoint
            when (request.endpoint) {
                "/kmr/v2/audio" -> AuthenticatedResponse(
                    200,
                    """{"status":1,"data":[{"base":{"album_audio_id":222},"audio_info":{"hash":"$STANDARD_HASH"}}]}""",
                )
                "/v3/get_my_info" -> AuthenticatedResponse(
                    200,
                    """{"status":1,"error_code":0,"data":{"userid":42,"vip_type":0}}""",
                )
                STANDARD_DOWNLOAD_PRIVILEGE_ENDPOINT -> AuthenticatedResponse(
                    200,
                    privilegeBody(tuple = "1,0,0,0", vipType = 0, albumId = "0"),
                )
                else -> error("Unexpected endpoint: ${request.endpoint}")
            }
        }
        advanceUntilIdle()
        val freeSnapshot = (
            KugouStandardDownloadPrivilegeAuthority(runtimeFree).fetch(query) as RemoteDataResult.Success
        ).value
        assertEquals(
            DownloadAccess.Free,
            freeSnapshot.evidence.capabilities.getValue(AudioQuality.Standard).access,
        )
        assertFalse(freeEndpoints.contains(PURCHASED_SONGS_PATH))
        assertFalse(freeEndpoints.contains(PURCHASED_ALBUMS_PATH))

        // 4. Real KugouStandardDownloadPrivilegeAuthority(runtime) handles transport failure / stale generation safely.
        lateinit var runtimeStale: ProductionAuthRuntime
        var songsStatus = 599
        runtimeStale = standardRuntime(this) { request ->
            when (request.endpoint) {
                "/kmr/v2/audio" -> AuthenticatedResponse(
                    200,
                    """{"status":1,"data":[{"base":{"album_audio_id":222},"audio_info":{"hash":"$STANDARD_HASH"}}]}""",
                )
                "/v3/get_my_info" -> AuthenticatedResponse(
                    200,
                    """{"status":1,"error_code":0,"data":{"userid":42,"vip_type":0}}""",
                )
                STANDARD_DOWNLOAD_PRIVILEGE_ENDPOINT -> AuthenticatedResponse(
                    200,
                    privilegeBody(tuple = "0,2,4,1", vipType = 0, albumId = "0"),
                )
                PURCHASED_SONGS_PATH -> {
                    if (songsStatus == 599) AuthenticatedResponse(599, "{}")
                    else {
                        runtimeStale.generationAuthority.advance()
                        AuthenticatedResponse(
                            200,
                            """{"status":1,"data":{"total":1,"goods":[{"type":"audio","id":184659,"name":"Albumless Single","author_name":"Artist","album_audio_id":222,"audio_info":{"hash":"$STANDARD_HASH","hash_128":"$STANDARD_HASH"}}]}}""",
                        )
                    }
                }
                PURCHASED_ALBUMS_PATH -> AuthenticatedResponse(200, """{"status":1,"data":{"total":0,"goods":[]}}""")
                else -> error("Unexpected endpoint: ${request.endpoint}")
            }
        }
        advanceUntilIdle()
        val staleAuthority = KugouStandardDownloadPrivilegeAuthority(runtimeStale)
        val transportUnavailable = (staleAuthority.fetch(query) as RemoteDataResult.Success).value
        assertTrue(
            transportUnavailable.evidence.capabilities.getValue(AudioQuality.Standard).access
                is DownloadAccess.Unavailable,
        )
        songsStatus = 200
        assertEquals(RemoteDataResult.Failure(RemoteDataError.AuthRequired), staleAuthority.fetch(query))
    }

    private fun standardRuntime(
        scope: CoroutineScope,
        execute: suspend (AuthenticatedRequest) -> AuthenticatedResponse,
    ): ProductionAuthRuntime {
        val credential = AccountCredentialEnvelope(
            AccountIdentity(AccountProvider.KUGOU, "42"),
            "synthetic-token",
            credentialVersion = 1,
        )
        val credentials = object : AccountCredentialStore {
            var value: AccountCredentialEnvelope? = credential
            override fun load() = value
            override fun replace(envelope: AccountCredentialEnvelope) { value = envelope }
            override fun clear() { value = null }
        }
        val device = object : InstallDeviceIdentityStore {
            var value = InstallDeviceIdentity("install", "seed", "mid", "uuid", "device", "dfid")
            override fun load() = value
            override fun replace(identity: InstallDeviceIdentity) { value = identity }
        }
        val gateway = object : AuthProviderGateway, SecureSessionValidator {
            override val isConfiguredByEvidence = true
            override suspend fun validate(
                credential: AccountCredentialEnvelope,
                device: InstallDeviceIdentity,
            ) = AuthGatewayResult.Success(credential)
            override suspend fun registerDevice(
                device: InstallDeviceIdentity,
                credential: AccountCredentialEnvelope?,
            ) = AuthGatewayResult.Failure(AuthFailure.Network)
            override suspend fun createQrChallenge(device: InstallDeviceIdentity) =
                AuthGatewayResult.Failure(AuthFailure.Network)
            override suspend fun pollQrChallenge(
                challenge: QrLoginChallenge,
                device: InstallDeviceIdentity,
            ) = AuthGatewayResult.Failure(AuthFailure.Network)
            override suspend fun sendSmsCode(
                phone: MainlandChinaPhone,
                device: InstallDeviceIdentity,
            ) = AuthGatewayResult.Failure(AuthFailure.Network)
            override suspend fun loginBySms(
                phone: MainlandChinaPhone,
                verificationCode: String,
                device: InstallDeviceIdentity,
            ) = AuthGatewayResult.Failure(AuthFailure.Network)
            override fun authenticatedExecutor(
                credential: AccountCredentialEnvelope,
                device: InstallDeviceIdentity,
            ) = AuthenticatedRequestExecutor { execute(it) }
        }
        val controller = ProductionAuthController(
            InstallDeviceIdentityOwner(device, InstallDeviceIdentityFactory()),
            credentials,
            gateway,
            gateway,
            SessionGenerationAuthority(),
            deviceRegistrationPolicy = AuthDeviceRegistrationPolicy.RequireProviderRegistration,
        )
        return ProductionAuthRuntime(controller, scope)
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

    private fun request(
        quality: AudioQuality = AudioQuality.Standard,
        hash: String = STANDARD_HASH,
    ) = DownloadRequestIdentity(
        songRef,
        quality,
        hash,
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
        quality: AudioQuality = AudioQuality.Standard,
    ): KugouDownloadSourceEvidence {
        val (ext, bitrate, providerQuality) = when (quality) {
            AudioQuality.Standard -> Triple("mp3", 128000, "128")
            AudioQuality.HighQuality -> Triple("mp3", 320000, "320")
            AudioQuality.SuperQuality -> Triple("flac", 900000, "flac")
            AudioQuality.HiRes -> Triple("flac", 1800000, "high")
            AudioQuality.Unknown -> Triple("mp3", 128000, "128")
        }
        return KugouDownloadSourceEvidence(
            status,
            null,
            null,
            null,
            listOf("https://fsandroid.kugou.com/purchased-fixture.$ext"),
            emptyList(),
            ext,
            1000,
            bitrate,
            456,
            hash,
            null,
            providerQuality,
            fail,
            0,
        )
    }

    companion object {
        private const val STANDARD_HASH = "bb3a52a28c6c0c00b25b1908c52f30f0"
        private const val HQ_HASH = "43df44a29889ace7a53fab2b5c4e1182"
        private const val SQ_HASH = "552095f97e8e382468b4475fd8777777"

        private fun privilegeBody(
            tuple: String,
            vipType: Int,
            albumId: String? = "444",
            hash: String = STANDARD_HASH,
            relateGoodsJson: String = "[]",
        ): String {
            val parts = tuple.split(',')
            val albumField = albumId?.let { ""","album_id":"$it"""" }.orEmpty()
            return """{"status":1,"error_code":0,"userinfo":{"vip_type":$vipType},"data":[{"quality":"128","hash":"$hash"$albumField,"album_audio_id":222,"status":""" +
                parts[0] + ""","privilege":""" + parts[1] + ""","fail_process":""" +
                parts[2] + ""","pay_type":""" + parts[3] + ""","relate_goods":$relateGoodsJson}]}"""
        }
    }
}
