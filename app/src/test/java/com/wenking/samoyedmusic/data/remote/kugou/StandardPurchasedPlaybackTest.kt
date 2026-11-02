package com.wenking.samoyedmusic.data.remote.kugou

import com.wenking.samoyedmusic.core.model.AudioQuality
import com.wenking.samoyedmusic.core.model.PlaybackAccess
import com.wenking.samoyedmusic.core.model.RemoteCatalogEntityKind
import com.wenking.samoyedmusic.core.model.RemoteCatalogProvider
import com.wenking.samoyedmusic.core.model.RemoteCatalogRef
import com.wenking.samoyedmusic.core.remote.KugouBackend
import com.wenking.samoyedmusic.core.remote.KugouBackendProvenance
import com.wenking.samoyedmusic.core.remote.KugouNativeIdentity
import com.wenking.samoyedmusic.core.remote.KugouNativeIdentityRole
import com.wenking.samoyedmusic.core.remote.KugouRemoteBinding
import com.wenking.samoyedmusic.core.remote.RemoteDataResult
import com.wenking.samoyedmusic.core.remote.RemotePlaybackQualityIntent
import com.wenking.samoyedmusic.core.remote.RemotePlaybackSourceFailure
import com.wenking.samoyedmusic.core.remote.RemotePlaybackSourceIdentity
import com.wenking.samoyedmusic.core.remote.RemotePlaybackSourceRequest
import com.wenking.samoyedmusic.core.remote.RemotePlaybackSourceResult
import com.wenking.samoyedmusic.data.remote.kugou.auth.KugouAuthenticatedResolutionBinding
import com.wenking.samoyedmusic.data.remote.kugou.auth.KugouAuthenticatedTrackerDataResult
import com.wenking.samoyedmusic.feature.account.auth.AccountIdentity
import com.wenking.samoyedmusic.feature.account.auth.AccountProvider
import com.wenking.samoyedmusic.feature.account.auth.AuthenticatedDeviceContext
import com.wenking.samoyedmusic.feature.account.auth.AuthenticatedRequestContext
import com.wenking.samoyedmusic.feature.account.auth.AuthenticatedResponse
import com.wenking.samoyedmusic.feature.account.auth.KugouSessionNamespace
import com.wenking.samoyedmusic.feature.account.auth.SessionGeneration
import com.wenking.samoyedmusic.feature.account.purchased.PurchasedCatalogSnapshot
import com.wenking.samoyedmusic.feature.account.purchased.PurchasedContentEvidence
import com.wenking.samoyedmusic.feature.account.purchased.PurchasedEvidenceState
import com.wenking.samoyedmusic.feature.account.purchased.PurchasedPlaybackEvidenceResult
import com.wenking.samoyedmusic.feature.account.purchased.PurchasedPlaybackEvidenceSource
import com.wenking.samoyedmusic.feature.account.purchased.PurchasedPurchaseScope
import com.wenking.samoyedmusic.feature.account.purchased.PurchasedReadFailure
import com.wenking.samoyedmusic.feature.account.purchased.PurchasedSongRecord
import com.wenking.samoyedmusic.feature.account.purchased.PurchasedTrackIdentity
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class StandardPurchasedPlaybackTest {
    @Test
    fun baselineFreeFullSourceIsTerminalAndSkipsPurchasedLookup() = runBlocking {
        var lookups = 0
        val h = harness(
            privilege = privilege(PlaybackAccess.Free),
            evidenceSource = PurchasedPlaybackEvidenceSource { _, _ ->
                lookups++
                error("Baseline Free success must not query Purchased")
            },
            authenticated = { _, _, _ -> error("Free source must remain anonymous") },
        )

        assertTrue(h.repository.resolve(request(playbackAccess = PlaybackAccess.Free)) is RemotePlaybackSourceResult.Success)
        assertEquals(0, lookups)
        assertEquals(1, h.anonymousQualities.size)
    }

    @Test
    fun baselineVipFullSourceIsTerminalAndSkipsPurchasedLookup() = runBlocking {
        var lookups = 0
        val h = harness(
            evidenceSource = PurchasedPlaybackEvidenceSource { _, _ ->
                lookups++
                error("Baseline VIP success must not query Purchased")
            },
            authenticated = { _, hash, _ -> fullSource(hash) },
        )

        assertTrue(h.repository.resolve(request()) is RemotePlaybackSourceResult.Success)
        assertEquals(0, lookups)
        assertEquals(1, h.authenticatedQualities.size)
    }

    @Test
    fun currentStandardPurchasedNonVipMayRetryExactAuthenticatedFullSource() = runBlocking {
        var sourceCall = 0
        var lookupQuality: AudioQuality? = null
        var lookupHash: String? = null
        val h = harness(
            evidenceSource = PurchasedPlaybackEvidenceSource { _, probe ->
                lookupQuality = probe.renditionQuality
                lookupHash = probe.renditionHash
                PurchasedPlaybackEvidenceResult.Current(evidence())
            },
            authenticated = { _, hash, _ ->
                sourceCall++
                if (sourceCall == 1) restrictedSource() else fullSource(hash)
            },
        )

        val result = h.repository.resolve(request())

        assertTrue("$result", result is RemotePlaybackSourceResult.Success)
        assertEquals(AudioQuality.HighQuality, lookupQuality)
        assertEquals(HQ_HASH, lookupHash)
        assertEquals(2, h.authenticatedQualities.size)
    }

    @Test
    fun unknownAlbumIdMayBeEnrichedFromMatchedSinglePurchasedEvidence() = runBlocking {
        var sourceCall = 0
        val h = harness(
            evidenceSource = catalogEvidenceSource(evidence(albumId = 444)),
            authenticated = { _, hash, _ ->
                sourceCall++
                if (sourceCall == 1) restrictedSource() else fullSource(hash)
            },
        )

        val result = h.repository.resolve(providerNativeRequest(albumId = null))

        assertTrue("$result", result is RemotePlaybackSourceResult.Success)
        assertEquals(listOf(null, "444"), h.authenticatedAlbumIds)
        assertEquals(2, h.authenticatedQualities.size)
        assertTrue(requireNotNull((result as RemotePlaybackSourceResult.Success).source.guard).isCurrent())
    }

    @Test
    fun knownAlbumIdMatchingPurchasedEvidenceKeepsExactIdentity() = runBlocking {
        var sourceCall = 0
        val h = harness(
            evidenceSource = catalogEvidenceSource(evidence(albumId = 444)),
            authenticated = { _, hash, _ ->
                sourceCall++
                if (sourceCall == 1) restrictedSource() else fullSource(hash)
            },
        )

        val result = h.repository.resolve(providerNativeRequest(albumId = "444"))

        assertTrue("$result", result is RemotePlaybackSourceResult.Success)
        assertEquals(listOf("444", "444"), h.authenticatedAlbumIds)
    }

    @Test
    fun unknownAlbumIdStaysUnknownWhenPurchasedEvidenceIsAlsoUnknown() = runBlocking {
        var sourceCall = 0
        val h = harness(
            evidenceSource = catalogEvidenceSource(evidence(albumId = null)),
            authenticated = { _, hash, _ ->
                sourceCall++
                if (sourceCall == 1) restrictedSource() else fullSource(hash)
            },
        )

        val result = h.repository.resolve(providerNativeRequest(albumId = null))

        assertTrue("$result", result is RemotePlaybackSourceResult.Success)
        assertEquals(listOf(null, null), h.authenticatedAlbumIds)
    }

    @Test
    fun knownAlbumIdConflictCannotAuthorizePurchasedRetry() = runBlocking {
        val h = harness(
            evidenceSource = catalogEvidenceSource(evidence(albumId = 444)),
            authenticated = { _, _, _ -> restrictedSource() },
        )

        val result = h.repository.resolve(providerNativeRequest(albumId = "555"))

        assertEquals(vipFailure(), result)
        assertEquals(listOf("555"), h.authenticatedAlbumIds)
    }

    @Test
    fun purchasedRetryRejectsRenditionDriftBeforeSecondSourceDispatch() = runBlocking {
        var sourceCall = 0
        val h = harness(
            privilegeForCall = { call ->
                if (call == 1) privilege(PlaybackAccess.VipRequired)
                else privilege(PlaybackAccess.VipRequired, hqHash = OTHER_HASH)
            },
            evidenceSource = PurchasedPlaybackEvidenceSource { _, _ ->
                PurchasedPlaybackEvidenceResult.Current(evidence())
            },
            authenticated = { _, hash, _ ->
                sourceCall++
                if (sourceCall == 1) restrictedSource() else fullSource(hash)
            },
        )

        val result = h.repository.resolve(request()) as RemotePlaybackSourceResult.Failure

        assertTrue(result.failure is RemotePlaybackSourceFailure.InvalidSource)
        assertEquals(listOf(HQ_HASH), h.authenticatedHashes)
    }

    @Test
    fun purchasedRetryRejectsBaseHashDriftBeforeSecondSourceDispatch() = runBlocking {
        var sourceCall = 0
        val h = harness(
            privilegeForCall = { call ->
                if (call == 1) privilege(PlaybackAccess.VipRequired)
                else privilege(PlaybackAccess.VipRequired, standardHash = OTHER_HASH)
            },
            evidenceSource = PurchasedPlaybackEvidenceSource { _, _ ->
                PurchasedPlaybackEvidenceResult.Current(evidence())
            },
            authenticated = { _, hash, _ ->
                sourceCall++
                if (sourceCall == 1) restrictedSource() else fullSource(hash)
            },
        )

        val result = h.repository.resolve(request()) as RemotePlaybackSourceResult.Failure

        assertTrue(result.failure is RemotePlaybackSourceFailure.InvalidSource)
        assertEquals(listOf(HQ_HASH), h.authenticatedHashes)
    }

    @Test
    fun purchasedSourceGuardRejectsPostResolutionSessionReplacementAndNeverRevives() = runBlocking {
        var current = true
        val h = harness(
            current = { current },
            evidenceSource = PurchasedPlaybackEvidenceSource { _, _ ->
                PurchasedPlaybackEvidenceResult.Current(evidence())
            },
            authenticated = { _, hash, call ->
                if (call == 1) restrictedSource() else fullSource(hash)
            },
        )

        val source = (h.repository.resolve(request()) as RemotePlaybackSourceResult.Success).source
        val guard = requireNotNull(source.guard)
        assertEquals(source.uri, guard.exactUri)
        assertTrue(guard.isCurrent())

        current = false
        assertFalse(guard.isCurrent())
        assertFalse(guard.activateForPlayback())
        current = true
        assertFalse(guard.isCurrent())
    }

    @Test
    fun purchasedSourceGuardLeaseOnlyBoundsPreActivationAndRetireIsPermanent() = runBlocking {
        var elapsed = 0L
        val expiredHarness = harness(
            elapsedMs = { elapsed },
            evidenceSource = PurchasedPlaybackEvidenceSource { _, _ ->
                PurchasedPlaybackEvidenceResult.Current(evidence())
            },
            authenticated = { _, hash, call ->
                if (call == 1) restrictedSource() else fullSource(hash)
            },
        )
        val expiredGuard = requireNotNull(
            (expiredHarness.repository.resolve(request()) as RemotePlaybackSourceResult.Success).source.guard,
        )
        elapsed = 10L * 60_000L
        assertFalse(expiredGuard.activateForPlayback())
        assertFalse(expiredGuard.isCurrent())

        elapsed = 0L
        val activeHarness = harness(
            elapsedMs = { elapsed },
            evidenceSource = PurchasedPlaybackEvidenceSource { _, _ ->
                PurchasedPlaybackEvidenceResult.Current(evidence())
            },
            authenticated = { _, hash, call ->
                if (call == 1) restrictedSource() else fullSource(hash)
            },
        )
        val activeGuard = requireNotNull(
            (activeHarness.repository.resolve(request()) as RemotePlaybackSourceResult.Success).source.guard,
        )
        assertTrue(activeGuard.activateForPlayback())
        elapsed = 30L * 60_000L
        assertTrue(activeGuard.isCurrent())
        activeGuard.retire()
        assertFalse(activeGuard.isCurrent())
        assertFalse(activeGuard.activateForPlayback())
    }

    @Test
    fun baselineVipSourceKeepsHistoricalNullGuard() = runBlocking {
        val h = harness(
            evidenceSource = PurchasedPlaybackEvidenceSource { _, _ ->
                error("Baseline VIP success must not query Purchased")
            },
            authenticated = { _, hash, _ -> fullSource(hash) },
        )

        val source = (h.repository.resolve(request()) as RemotePlaybackSourceResult.Success).source

        assertEquals(null, source.guard)
    }

    @Test
    fun evidenceFromAnotherAccountCannotAuthorizeStandardSource() = runBlocking {
        val h = restrictedHarness {
            PurchasedPlaybackEvidenceResult.Current(evidence(account = AccountIdentity(AccountProvider.KUGOU, "other")))
        }
        assertEquals(vipFailure(), h.repository.resolve(request()))
        assertEquals(1, h.authenticatedQualities.size)
    }

    @Test
    fun evidenceFromOldSessionGenerationCannotAuthorizeStandardSource() = runBlocking {
        val h = restrictedHarness {
            PurchasedPlaybackEvidenceResult.Current(evidence(generation = SessionGeneration(6, KugouSessionNamespace.STANDARD)))
        }
        assertEquals(vipFailure(), h.repository.resolve(request()))
        assertEquals(1, h.authenticatedQualities.size)
    }

    @Test
    fun liteEvidenceCannotAuthorizeStandardSource() = runBlocking {
        val h = restrictedHarness {
            PurchasedPlaybackEvidenceResult.Current(
                evidence(
                    generation = SessionGeneration(7, KugouSessionNamespace.LITE),
                    namespace = KugouSessionNamespace.LITE,
                ),
            )
        }
        assertEquals(vipFailure(), h.repository.resolve(request()))
        assertEquals(1, h.authenticatedQualities.size)
    }


    @Test
    fun canonicalMixSongConflictWithExplicitAlbumAudioIdCannotAuthorizePurchasedSource() = runBlocking {
        var lookups = 0
        val h = harness(
            hydratedAlbumAudioId = 223,
            evidenceSource = PurchasedPlaybackEvidenceSource { _, _ ->
                lookups++
                PurchasedPlaybackEvidenceResult.Current(evidence())
            },
            authenticated = { _, _, _ -> restrictedSource() },
        )

        assertEquals(vipFailure(), h.repository.resolve(request()))
        assertEquals(0, lookups)
        assertEquals(1, h.authenticatedQualities.size)
    }

    @Test
    fun sameNamedOtherAlbumAudioIdHasNoPurchasedAuthority() = runBlocking {
        val h = restrictedHarness {
            PurchasedPlaybackEvidenceResult.Current(evidence(albumAudioId = 223))
        }
        assertEquals(vipFailure(), h.repository.resolve(request()))
        assertEquals(1, h.authenticatedQualities.size)
    }

    @Test
    fun knownAlbumIdConflictRejectsPurchasedCandidate() = runBlocking {
        val h = restrictedHarness {
            PurchasedPlaybackEvidenceResult.Current(evidence(albumId = 445))
        }
        assertEquals(vipFailure(), h.repository.resolve(request()))
        assertEquals(1, h.authenticatedQualities.size)
    }

    @Test
    fun knownRenditionHashConflictRejectsPurchasedCandidate() = runBlocking {
        val h = restrictedHarness {
            PurchasedPlaybackEvidenceResult.Current(evidence(hqHash = OTHER_HASH))
        }
        assertEquals(vipFailure(), h.repository.resolve(request()))
        assertEquals(1, h.authenticatedQualities.size)
    }


    @Test
    fun purchasedFullSourceDoesNotRequireOptionalReturnedHashWhenQualityMarkerProvesTier() = runBlocking {
        var sourceCall = 0
        val h = harness(
            evidenceSource = PurchasedPlaybackEvidenceSource { _, _ -> PurchasedPlaybackEvidenceResult.Current(evidence()) },
            authenticated = { _, hash, _ ->
                sourceCall++
                if (sourceCall == 1) restrictedSource()
                else fullSource(hash, returnedHash = null, qualityMarker = "320")
            },
        )

        val result = h.repository.resolve(request()) as RemotePlaybackSourceResult.Success

        assertEquals(AudioQuality.HighQuality, result.source.resolvedQuality)
    }

    @Test
    fun albumChildProviderSuccessMayUseHashAndQualityAlias() = runBlocking {
        var sourceCall = 0
        val albumRef = RemoteCatalogRef(
            RemoteCatalogProvider.Kugou,
            RemoteCatalogEntityKind.Album,
            "444",
        )
        val h = harness(
            evidenceSource = PurchasedPlaybackEvidenceSource { _, _ ->
                PurchasedPlaybackEvidenceResult.Current(
                    evidence(scope = PurchasedPurchaseScope.AlbumChild(albumRef)),
                )
            },
            authenticated = { _, _, _ ->
                sourceCall++
                if (sourceCall == 1) restrictedSource()
                else fullSource(
                    OTHER_HASH,
                    returnedHash = OTHER_HASH,
                    extName = "flac",
                    bitRate = 999_999,
                )
            },
        )

        val result = h.repository.resolve(request())

        assertTrue("$result", result is RemotePlaybackSourceResult.Success)
        assertEquals(
            AudioQuality.HighQuality,
            (result as RemotePlaybackSourceResult.Success).source.resolvedQuality,
        )
    }

    @Test
    fun singlePurchasedProviderHashAliasRemainsRejected() = runBlocking {
        var sourceCall = 0
        val h = harness(
            evidenceSource = PurchasedPlaybackEvidenceSource { _, _ ->
                PurchasedPlaybackEvidenceResult.Current(evidence())
            },
            authenticated = { _, _, _ ->
                sourceCall++
                if (sourceCall == 1) restrictedSource()
                else fullSource(OTHER_HASH, returnedHash = OTHER_HASH)
            },
        )

        val result = h.repository.resolve(request())

        assertTrue("$result", result is RemotePlaybackSourceResult.Failure)
    }

    @Test
    fun purchasedCandidateWithHashOffsetIsNotAdmittedAsFullSource() = runBlocking {
        var sourceCall = 0
        val h = harness(
            evidenceSource = PurchasedPlaybackEvidenceSource { _, _ -> PurchasedPlaybackEvidenceResult.Current(evidence()) },
            authenticated = { _, hash, _ ->
                sourceCall++
                if (sourceCall == 1) restrictedSource() else fullSource(hash, hasHashOffset = true)
            },
        )

        val result = h.repository.resolve(request()) as RemotePlaybackSourceResult.Failure
        assertEquals(RemotePlaybackSourceFailure.AccessDenied, result.failure)
    }

    @Test
    fun purchasedLookupFailuresPreserveOriginalBaselineFailure() = runBlocking {
        val failures = listOf(
            PurchasedReadFailure.Transport,
            PurchasedReadFailure.RateLimited,
            PurchasedReadFailure.ProviderFailure(503, "HTTP 503"),
        )
        failures.forEach { lookupFailure ->
            val h = restrictedHarness { PurchasedPlaybackEvidenceResult.Unavailable(lookupFailure) }
            assertEquals("lookup=$lookupFailure", vipFailure(), h.repository.resolve(request()))
            assertEquals(1, h.authenticatedQualities.size)
        }
    }

    @Test
    fun exactManualHiResPurchasedSourceMissingNeverSubstitutesLowerQuality() = runBlocking {
        var sourceCall = 0
        val h = harness(
            evidenceSource = PurchasedPlaybackEvidenceSource { _, _ -> PurchasedPlaybackEvidenceResult.Current(evidence()) },
            authenticated = { _, _, _ ->
                sourceCall++
                if (sourceCall == 1) restrictedSource() else missingSource()
            },
        )

        val result = h.repository.resolve(request(AudioQuality.HiRes, RemotePlaybackQualityIntent.EXACT_MANUAL))

        assertEquals(RemotePlaybackSourceResult.Failure(RemotePlaybackSourceFailure.SourceMissing), result)
        assertEquals(listOf(AudioQuality.HiRes, AudioQuality.HiRes), h.authenticatedQualities)
    }

    @Test
    fun preferencePurchasedSourceMissingUsesOnlyExistingLowerQualityFallback() = runBlocking {
        var sourceCall = 0
        val h = harness(
            evidenceSource = PurchasedPlaybackEvidenceSource { _, _ -> PurchasedPlaybackEvidenceResult.Current(evidence()) },
            authenticated = { _, hash, _ ->
                sourceCall++
                when (sourceCall) {
                    1 -> restrictedSource()
                    2 -> missingSource()
                    3 -> restrictedSource()
                    else -> fullSource(hash)
                }
            },
        )

        val result = h.repository.resolve(request(AudioQuality.HiRes, RemotePlaybackQualityIntent.PREFERENCE_WITH_FALLBACK))

        assertTrue("$result", result is RemotePlaybackSourceResult.Success)
        assertEquals(
            listOf(AudioQuality.HiRes, AudioQuality.HiRes, AudioQuality.SuperQuality, AudioQuality.SuperQuality),
            h.authenticatedQualities,
        )
    }

    @Test
    fun sessionReplacementAfterPurchasedLookupRejectsStaleAdmission() = runBlocking {
        var current = true
        val h = harness(
            current = { current },
            evidenceSource = PurchasedPlaybackEvidenceSource { _, _ ->
                current = false
                PurchasedPlaybackEvidenceResult.Current(evidence())
            },
            authenticated = { _, _, _ -> restrictedSource() },
        )

        assertEquals(
            RemotePlaybackSourceResult.Failure(RemotePlaybackSourceFailure.AuthRequired),
            h.repository.resolve(request()),
        )
        assertEquals(1, h.authenticatedQualities.size)
    }

    @Test
    fun sessionReplacementAfterAuthenticatedRequestCannotFallIntoPurchased() = runBlocking {
        var current = true
        var lookups = 0
        val h = harness(
            current = { current },
            evidenceSource = PurchasedPlaybackEvidenceSource { _, _ ->
                lookups++
                PurchasedPlaybackEvidenceResult.Current(evidence())
            },
            authenticated = { _, _, _ ->
                current = false
                restrictedSource()
            },
        )

        assertEquals(
            RemotePlaybackSourceResult.Failure(RemotePlaybackSourceFailure.AuthRequired),
            h.repository.resolve(request()),
        )
        assertEquals(0, lookups)
    }

    @Test
    fun noPurchasedEvidenceKeepsOriginalStandardFailureSemantics() = runBlocking {
        val h = restrictedHarness { PurchasedPlaybackEvidenceResult.NotPurchased }
        assertEquals(vipFailure(), h.repository.resolve(request()))
        assertEquals(1, h.authenticatedQualities.size)
    }

    @Test
    fun providerBuyDenialCanConsultPurchasedEvidenceWhenPrivilegeWasUnresolved() = runBlocking {
        var lookups = 0
        val h = harness(
            privilege = privilege(PlaybackAccess.Unresolved),
            evidenceSource = PurchasedPlaybackEvidenceSource { _, _ ->
                lookups++
                PurchasedPlaybackEvidenceResult.Current(evidence())
            },
            anonymous = { _, _ -> restrictedSource() },
            authenticated = { _, hash, _ -> fullSource(hash) },
        )

        val result = h.repository.resolve(
            request(
                quality = AudioQuality.Standard,
                intent = RemotePlaybackQualityIntent.EXACT_MANUAL,
                playbackAccess = PlaybackAccess.Unresolved,
            ),
        )

        assertTrue(result is RemotePlaybackSourceResult.Success)
        assertEquals(1, lookups)
        assertEquals(listOf(AudioQuality.Standard), h.anonymousQualities)
        assertEquals(listOf(AudioQuality.Standard), h.authenticatedQualities)
    }

    private fun restrictedHarness(
        lookup: suspend () -> PurchasedPlaybackEvidenceResult,
    ): Harness = harness(
        evidenceSource = PurchasedPlaybackEvidenceSource { _, _ -> lookup() },
        authenticated = { _, _, _ -> restrictedSource() },
    )

    private fun catalogEvidenceSource(
        bought: PurchasedContentEvidence,
    ): PurchasedPlaybackEvidenceSource {
        val snapshot = PurchasedCatalogSnapshot(
            accountIdentity = bought.accountIdentity,
            sessionGeneration = bought.sessionGeneration,
            backendNamespace = bought.backendNamespace,
            songs = listOf(PurchasedSongRecord("g-1", bought, "Song", "Artist", null, null)),
            albums = emptyList(),
        )
        return PurchasedPlaybackEvidenceSource { _, probe ->
            when (val matched = snapshot.evidenceFor(probe.trackIdentity())) {
                is PurchasedEvidenceState.CurrentPurchased ->
                    PurchasedPlaybackEvidenceResult.Current(matched.evidence)
                PurchasedEvidenceState.InvalidIdentity -> PurchasedPlaybackEvidenceResult.InvalidIdentity
                PurchasedEvidenceState.NotPurchased -> PurchasedPlaybackEvidenceResult.NotPurchased
                else -> error("Unexpected catalog evidence state: $matched")
            }
        }
    }

    private fun harness(
        privilege: KugouPrivilegeEvidence = privilege(PlaybackAccess.VipRequired),
        privilegeForCall: ((Int) -> KugouPrivilegeEvidence)? = null,
        current: () -> Boolean = { true },
        evidenceSource: PurchasedPlaybackEvidenceSource,
        hydratedAlbumAudioId: Long = 222,
        elapsedMs: () -> Long = { 0L },
        anonymous: (String, AudioQuality?) -> KugouSourceEvidence = { hash, _ -> fullSource(hash) },
        authenticated: suspend (AudioQuality?, String, Int) -> KugouSourceEvidence,
    ): Harness {
        val binding = KugouAuthenticatedResolutionBinding(context(hydratedAlbumAudioId), current)
        var privilegeCall = 0
        var authenticatedCall = 0
        val authenticatedQualities = mutableListOf<AudioQuality?>()
        val authenticatedHashes = mutableListOf<String>()
        val authenticatedAlbumIds = mutableListOf<String?>()
        val anonymousQualities = mutableListOf<AudioQuality?>()
        val repository = KugouRemotePlaybackSourceRepository(
            privilegeDataSource = KugouPrivilegeDataSource {
                privilegeCall++
                RemoteDataResult.Success(privilegeForCall?.invoke(privilegeCall) ?: privilege)
            },
            sourceDataSource = KugouSourceDataSource { hash, quality ->
                anonymousQualities += quality
                RemoteDataResult.Success(anonymous(hash, quality))
            },
            authenticatedSourceDataSource = object : KugouAuthenticatedSourceDataSource {
                override fun captureResolutionBinding() = binding

                override suspend fun fetch(
                    albumAudioId: String,
                    albumId: String?,
                    fileHash: String,
                    requestedQuality: AudioQuality?,
                ): KugouAuthenticatedTrackerDataResult<KugouSourceEvidence> =
                    error("Bound source resolution is required")

                override suspend fun fetchBound(
                    albumAudioId: String,
                    albumId: String?,
                    fileHash: String,
                    requestedQuality: AudioQuality?,
                    binding: KugouAuthenticatedResolutionBinding,
                ): KugouAuthenticatedTrackerDataResult<KugouSourceEvidence> {
                    authenticatedCall++
                    authenticatedQualities += requestedQuality
                    authenticatedHashes += fileHash
                    authenticatedAlbumIds += albumId
                    return KugouAuthenticatedTrackerDataResult.Success(
                        authenticated(requestedQuality, fileHash, authenticatedCall),
                    )
                }
            },
            purchasedPlaybackEvidenceSource = evidenceSource,
            elapsedMs = elapsedMs,
        )
        return Harness(repository, authenticatedQualities, authenticatedHashes, authenticatedAlbumIds, anonymousQualities)
    }

    private data class Harness(
        val repository: KugouRemotePlaybackSourceRepository,
        val authenticatedQualities: List<AudioQuality?>,
        val authenticatedHashes: List<String>,
        val authenticatedAlbumIds: List<String?>,
        val anonymousQualities: List<AudioQuality?>,
    )

    private fun request(
        quality: AudioQuality = AudioQuality.HighQuality,
        intent: RemotePlaybackQualityIntent = RemotePlaybackQualityIntent.EXACT_MANUAL,
        playbackAccess: PlaybackAccess = PlaybackAccess.VipRequired,
    ) = RemotePlaybackSourceRequest(
        identity = RemotePlaybackSourceIdentity.CanonicalCatalog(
            catalogRef = RemoteCatalogRef(RemoteCatalogProvider.Kugou, RemoteCatalogEntityKind.Song, "9001"),
            albumAudioId = "222",
            albumId = "444",
        ),
        fileHash = STD_HASH,
        playbackAccess = playbackAccess,
        requestedQuality = quality,
        remoteBinding = KugouRemoteBinding(
            KugouBackendProvenance.Known(KugouBackend.STANDARD),
            KugouNativeIdentity(KugouNativeIdentityRole.MIX_SONG_ID, "9001"),
        ),
        qualityIntent = intent,
    )

    private fun providerNativeRequest(
        albumId: String?,
        quality: AudioQuality = AudioQuality.HighQuality,
    ) = RemotePlaybackSourceRequest(
        identity = RemotePlaybackSourceIdentity.KugouProviderNative(
            albumAudioId = "222",
            albumId = albumId,
        ),
        fileHash = STD_HASH,
        playbackAccess = PlaybackAccess.VipRequired,
        requestedQuality = quality,
        remoteBinding = KugouRemoteBinding(
            KugouBackendProvenance.Known(KugouBackend.STANDARD),
            KugouNativeIdentity(KugouNativeIdentityRole.MIX_SONG_ID, "9001"),
        ),
        qualityIntent = RemotePlaybackQualityIntent.EXACT_MANUAL,
    )

    private fun context(hydratedAlbumAudioId: Long) = AuthenticatedRequestContext(
        accountIdentity = ACCOUNT,
        sessionGeneration = GENERATION,
        provider = AccountProvider.KUGOU,
        deviceContext = AuthenticatedDeviceContext("mid", "uuid", "dfid", "device"),
        executor = { request ->
            if (request.endpoint == KUGOU_AUDIO_IDENTITY_ENDPOINT) {
                AuthenticatedResponse(200, identityResponse(hydratedAlbumAudioId))
            } else {
                AuthenticatedResponse(500, "unused")
            }
        },
        sessionNamespace = KugouSessionNamespace.STANDARD,
    )

    private fun identityResponse(albumAudioId: Long): String =
        """{"status":1,"error_code":0,"data":[{"base":{"album_audio_id":$albumAudioId,"audio_id":333,"album_id":444},"audio_info":{"hash":"$STD_HASH","hash_320":"$HQ_HASH","hash_flac":"$SQ_HASH","hash_high":"$HIRES_HASH"}}]}"""

    private fun evidence(
        account: AccountIdentity = ACCOUNT,
        generation: SessionGeneration = GENERATION,
        namespace: KugouSessionNamespace = KugouSessionNamespace.STANDARD,
        albumAudioId: Long = 222,
        albumId: Long? = 444,
        hqHash: String = HQ_HASH,
        scope: PurchasedPurchaseScope = PurchasedPurchaseScope.Single,
    ) = PurchasedContentEvidence(
        accountIdentity = account,
        sessionGeneration = generation,
        backendNamespace = namespace,
        trackIdentity = PurchasedTrackIdentity(
            providerCatalogRef = RemoteCatalogRef(
                RemoteCatalogProvider.Kugou,
                RemoteCatalogEntityKind.Song,
                albumAudioId.toString(),
            ),
            baseHash = STD_HASH,
            renditionHashes = mapOf(
                AudioQuality.Standard to STD_HASH,
                AudioQuality.HighQuality to hqHash,
                AudioQuality.SuperQuality to SQ_HASH,
                AudioQuality.HiRes to HIRES_HASH,
            ),
            albumAudioId = albumAudioId,
            albumId = albumId,
        ),
        purchaseScope = scope,
    )

    private fun privilege(
        access: PlaybackAccess,
        standardHash: String = STD_HASH,
        hqHash: String = HQ_HASH,
        sqHash: String = SQ_HASH,
        hiResHash: String = HIRES_HASH,
    ) = KugouPrivilegeEvidence(
        playbackAccess = access,
        qualityHashes = mapOf(
            AudioQuality.Standard to standardHash,
            AudioQuality.HighQuality to hqHash,
            AudioQuality.SuperQuality to sqHash,
            AudioQuality.HiRes to hiResHash,
        ),
        qualityPlaybackAccesses = listOf(
            KugouQualityPlaybackAccessEvidence(AudioQuality.Standard, access, standardHash),
            KugouQualityPlaybackAccessEvidence(AudioQuality.HighQuality, access, hqHash),
            KugouQualityPlaybackAccessEvidence(AudioQuality.SuperQuality, access, sqHash),
            KugouQualityPlaybackAccessEvidence(AudioQuality.HiRes, access, hiResHash),
        ),
    )

    private fun fullSource(
        hash: String,
        hasHashOffset: Boolean = false,
        returnedHash: String? = hash,
        qualityMarker: String? = null,
        extName: String = "mp3",
        bitRate: Int = 320_000,
    ) = KugouSourceEvidence(
        status = 1,
        errcode = 0,
        errorCode = 0,
        error = null,
        urls = listOf("https://fsandroid.kugou.com/$hash.mp3"),
        backupUrls = emptyList(),
        extName = extName,
        timeLength = 210_000,
        bitRate = bitRate,
        fileSize = 123_456,
        hash = returnedHash,
        privilegeStatus = null,
        qualityMarker = qualityMarker,
        failProcess = emptyList(),
        hasHashOffset = hasHashOffset,
    )

    private fun restrictedSource() = KugouSourceEvidence(
        status = 2,
        errcode = null,
        errorCode = null,
        error = "purchase required",
        urls = emptyList(),
        backupUrls = emptyList(),
        extName = null,
        timeLength = null,
        bitRate = null,
        fileSize = null,
        hash = null,
        privilegeStatus = null,
        qualityMarker = null,
        failProcess = listOf("buy"),
    )

    private fun missingSource() = restrictedSource().copy(
        status = 0,
        errorCode = 35104,
        error = "source missing",
        failProcess = emptyList(),
    )

    private fun vipFailure() =
        RemotePlaybackSourceResult.Failure(RemotePlaybackSourceFailure.CatalogRestricted)

    private companion object {
        val ACCOUNT = AccountIdentity(AccountProvider.KUGOU, "101")
        val GENERATION = SessionGeneration(7, KugouSessionNamespace.STANDARD)
        const val STD_HASH = "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa"
        const val HQ_HASH = "bbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbb"
        const val SQ_HASH = "cccccccccccccccccccccccccccccccc"
        const val HIRES_HASH = "dddddddddddddddddddddddddddddddd"
        const val OTHER_HASH = "eeeeeeeeeeeeeeeeeeeeeeeeeeeeeeee"
    }
}
