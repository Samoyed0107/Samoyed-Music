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
import com.wenking.samoyedmusic.data.remote.kugou.auth.LITE_DOWNLOAD_PRIVILEGE_PURPOSE
import com.wenking.samoyedmusic.data.remote.kugou.auth.LITE_DOWNLOAD_SOURCE_PURPOSE
import com.wenking.samoyedmusic.data.remote.kugou.auth.LITE_VIP_ENTITLEMENT_PURPOSE
import com.wenking.samoyedmusic.data.remote.kugou.auth.LITE_VIP_IDENTITY_PURPOSE
import com.wenking.samoyedmusic.data.remote.kugou.auth.LITE_VIP_SHORT_SONG_AUTH_PURPOSE
import com.wenking.samoyedmusic.data.remote.kugou.auth.LITE_VIP_SHORT_USER_VERIFY_PURPOSE
import com.wenking.samoyedmusic.diagnostics.FourIssuePadDiagnostics
import com.wenking.samoyedmusic.feature.account.auth.AccountIdentity
import com.wenking.samoyedmusic.feature.account.auth.AccountProvider
import com.wenking.samoyedmusic.feature.account.auth.AuthenticatedDeviceContext
import com.wenking.samoyedmusic.feature.account.auth.AuthenticatedRequest
import com.wenking.samoyedmusic.feature.account.auth.AuthenticatedRequestContext
import com.wenking.samoyedmusic.feature.account.auth.AuthenticatedRequestExecutor
import com.wenking.samoyedmusic.feature.account.auth.AuthenticatedRequestPurpose
import com.wenking.samoyedmusic.feature.account.auth.AuthenticatedResponse
import com.wenking.samoyedmusic.feature.account.auth.KugouSessionNamespace
import com.wenking.samoyedmusic.feature.account.auth.ProductionMediaAuthAvailability
import com.wenking.samoyedmusic.feature.account.auth.SessionGeneration
import com.wenking.samoyedmusic.feature.download.DownloadAccess
import com.wenking.samoyedmusic.feature.download.DownloadCapabilityQuery
import com.wenking.samoyedmusic.feature.download.DownloadCapabilityResult
import com.wenking.samoyedmusic.feature.download.DownloadTierCapabilityResult
import com.wenking.samoyedmusic.feature.download.DownloadRequestIdentity
import com.wenking.samoyedmusic.feature.download.DownloadSourceFailure
import com.wenking.samoyedmusic.feature.download.DownloadSourceResult
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class KugouLiteDownloadD1CounterexampleTest {
    @Test
    fun progressiveCapabilityQueryPublishesEarlyTierBeforeDelayedHiRes() = runTest {
        val hiResGate = CompletableDeferred<Unit>()
        val fixture = Fixture(
            access = Access.Free,
            privilegeShape = PrivilegeShape.FullRelateGoods,
            privilegeDelay = { quality -> if (quality == AudioQuality.HiRes) hiResGate.await() },
        )
        val updates = mutableListOf<AudioQuality>()
        val job = async {
            fixture.authority.queryCapabilitiesProgressive(
                requireNotNull(DownloadCapabilityQuery.fromSong(song())),
            ) { quality, _ -> updates += quality }
        }
        runCurrent()
        assertTrue("Standard should publish before delayed HiRes: $updates", AudioQuality.Standard in updates)
        assertFalse(AudioQuality.HiRes in updates)
        hiResGate.complete(Unit)
        val result = job.await()
        assertTrue(result is DownloadCapabilityResult.Success)
        assertEquals(AudioQuality.providerRequestable.toSet(), updates.toSet())
    }

    @Test
    fun progressiveCapabilityQueryUsesAtMostTwoConcurrentPrivilegeRequests() = runTest {
        val gate = CompletableDeferred<Unit>()
        val fixture = Fixture(
            access = Access.Free,
            privilegeShape = PrivilegeShape.FullRelateGoods,
            privilegeDelay = { gate.await() },
        )
        val job = async {
            fixture.authority.queryCapabilitiesProgressive(
                requireNotNull(DownloadCapabilityQuery.fromSong(song())),
            ) { _, _ -> }
        }
        runCurrent()
        assertEquals(2, fixture.maxPrivilegeInFlight)
        gate.complete(Unit)
        advanceUntilIdle()
        assertTrue(job.await() is DownloadCapabilityResult.Success)
        assertEquals(2, fixture.maxPrivilegeInFlight)
    }

    @Test
    fun progressiveAuthRequiredIsBatchFatalEvenWhenAnotherTierAlreadySucceeded() = runTest {
        val fixture = Fixture(
            access = Access.Free,
            privilegeShape = PrivilegeShape.FullRelateGoods,
            privilegeHttpStatus = { quality -> if (quality == AudioQuality.HighQuality) 401 else 200 },
        )
        val updates = mutableMapOf<AudioQuality, DownloadTierCapabilityResult>()
        val result = fixture.authority.queryCapabilitiesProgressive(
            requireNotNull(DownloadCapabilityQuery.fromSong(song())),
        ) { quality, tier -> updates[quality] = tier }

        assertTrue(updates[AudioQuality.Standard] is DownloadTierCapabilityResult.Available)
        assertTrue(updates[AudioQuality.HighQuality] is DownloadTierCapabilityResult.Failed)
        assertEquals(DownloadCapabilityResult.Failure(RemoteDataError.AuthRequired), result)
    }

    @Test
    fun d01_freeStandardPreservedWithoutVipEntitlement() = runBlocking {
        val fixture = Fixture(access = Access.Free)
        val admission = fixture.authority.prepareSong(song(), AudioQuality.Standard)

        assertTrue(admission is LiteDownloadAdmission.Accepted)
        admission as LiteDownloadAdmission.Accepted
        assertEquals(AudioQuality.Standard, admission.descriptor.requestedQuality)
        assertEquals(STD, admission.descriptor.providerRenditionHash)
        assertEquals(DownloadAccess.Free, admission.access)
        assertFalse(fixture.purposes.contains(LITE_VIP_ENTITLEMENT_PURPOSE))
        assertEquals(
            listOf(LITE_DOWNLOAD_PRIVILEGE_PURPOSE, LITE_VIP_IDENTITY_PURPOSE, LITE_DOWNLOAD_SOURCE_PURPOSE),
            fixture.purposes,
        )
    }

    @Test
    fun d02_freeHigherRenditionDoesNotInferVipFromQuality() = runBlocking {
        val fixture = Fixture(access = Access.Free)
        val admission = fixture.authority.prepareSong(song(), AudioQuality.HighQuality)

        assertTrue(admission is LiteDownloadAdmission.Accepted)
        admission as LiteDownloadAdmission.Accepted
        assertEquals(AudioQuality.HighQuality, admission.descriptor.resolvedQuality)
        assertEquals(HQ, admission.descriptor.providerRenditionHash)
        assertFalse(fixture.purposes.contains(LITE_VIP_ENTITLEMENT_PURPOSE))
    }

    @Test
    fun d03_d05_vipHqSqHiResPreserveExactTierHashAndContainer() = runBlocking {
        val cases = listOf(
            Triple(AudioQuality.HighQuality, HQ, "mp3"),
            Triple(AudioQuality.SuperQuality, SQ, "flac"),
            Triple(AudioQuality.HiRes, HI, "flac"),
        )
        for ((quality, hash, extension) in cases) {
            val fixture = Fixture(access = Access.Vip)
            val admission = fixture.authority.prepareSong(song(), quality)
            assertTrue(quality.toString() + ": " + admission, admission is LiteDownloadAdmission.Accepted)
            admission as LiteDownloadAdmission.Accepted
            assertEquals(DownloadAccess.VipRequired, admission.access)
            assertEquals(quality, admission.descriptor.requestedQuality)
            assertEquals(quality, admission.descriptor.resolvedQuality)
            assertEquals(hash, admission.descriptor.providerRenditionHash)
            assertEquals(extension, admission.descriptor.extension)
            assertFalse(admission.descriptor.providerFallback)
            assertEquals(
                listOf(
                    LITE_DOWNLOAD_PRIVILEGE_PURPOSE,
                    LITE_VIP_ENTITLEMENT_PURPOSE,
                    LITE_VIP_IDENTITY_PURPOSE,
                    LITE_DOWNLOAD_SOURCE_PURPOSE,
                ),
                fixture.purposes,
            )
        }
    }

    @Test
    fun d06_vipRequiredWithoutEntitlementReliesOnProviderSourceDenialWithoutPreblock() = runBlocking {
        val fixture = Fixture(access = Access.Vip, entitlementActive = false)
        val admission = fixture.authority.prepareSong(song(), AudioQuality.HighQuality)

        assertTrue(admission is LiteDownloadAdmission.Rejected)
        assertEquals(
            DownloadSourceFailure.AccessRestricted(DownloadAccess.VipRequired),
            (admission as LiteDownloadAdmission.Rejected).failure,
        )
        assertTrue(fixture.purposes.contains(LITE_VIP_ENTITLEMENT_PURPOSE))
        assertTrue(fixture.purposes.contains(LITE_DOWNLOAD_SOURCE_PURPOSE))
    }

    @Test
    fun d06b_providerCurrentVipFlagOutranksStaleLocalExpiryForExactSongAdmission() = runBlocking {
        val fixture = Fixture(
            access = Access.Vip,
            entitlementActive = true,
            entitlementBeginTime = "1999-01-01",
            entitlementEndTime = "2000-01-01",
        )
        val admission = fixture.authority.prepareSong(song(), AudioQuality.HighQuality)

        assertTrue("$admission", admission is LiteDownloadAdmission.Accepted)
        assertTrue(fixture.purposes.contains(LITE_VIP_ENTITLEMENT_PURPOSE))
        assertTrue(fixture.purposes.contains(LITE_DOWNLOAD_SOURCE_PURPOSE))
    }

    @Test
    fun d06c_providerCurrentVipAllowsIndependentlyScopedValidTimes() = runBlocking {
        val fixture = Fixture(
            access = Access.Vip,
            entitlementActive = true,
            entitlementBeginTime = "2035-01-01",
            entitlementEndTime = "2030-01-01",
        )
        val admission = fixture.authority.prepareSong(song(), AudioQuality.HighQuality)

        assertTrue("$admission", admission is LiteDownloadAdmission.Accepted)
        assertTrue(fixture.purposes.contains(LITE_VIP_ENTITLEMENT_PURPOSE))
        assertTrue(fixture.purposes.contains(LITE_DOWNLOAD_SOURCE_PURPOSE))
    }

    @Test
    fun d07_requestedHashMismatchIsTerminal() = runBlocking {
        val fixture = Fixture(access = Access.Free, sourceHashOverride = OTHER)
        val admission = fixture.authority.prepareSong(song(), AudioQuality.HighQuality)

        assertTrue(admission is LiteDownloadAdmission.Rejected)
        assertTrue((admission as LiteDownloadAdmission.Rejected).failure is DownloadSourceFailure.InvalidSource)
        assertEquals(LITE_DOWNLOAD_SOURCE_PURPOSE, fixture.purposes.last())
    }

    @Test
    fun d08_requestedSqRejectsStandardQualityMarkerWithoutFallback() = runBlocking {
        val fixture = Fixture(
            access = Access.Free,
            sourceQualityOverride = AudioQuality.Standard,
        )
        val admission = fixture.authority.prepareSong(song(), AudioQuality.SuperQuality)

        assertTrue(admission is LiteDownloadAdmission.Rejected)
        assertTrue((admission as LiteDownloadAdmission.Rejected).failure is DownloadSourceFailure.InvalidSource)
        assertEquals(listOf(SQ), fixture.sourceRequestedHashes)
    }

    @Test
    fun d08b_downloadBusinessDenialCannotBorrowSuccessfulVipPlaybackAuthorization() = runBlocking {
        val fixture = Fixture(access = Access.Vip, sourceStatusOverride = 3)
        val admission = fixture.authority.prepareSong(song(), AudioQuality.SuperQuality)

        assertTrue(admission is LiteDownloadAdmission.Rejected)
        assertTrue(
            (admission as LiteDownloadAdmission.Rejected).failure is DownloadSourceFailure.ProviderFailure,
        )
        assertEquals(LITE_DOWNLOAD_SOURCE_PURPOSE, fixture.purposes.last())
        assertEquals(listOf(SQ, SQ), fixture.sourceRequestedHashes)
        assertEquals(listOf(SQ), fixture.songAuthRequestedHashes)
    }

    @Test
    fun d08c_missingPrivilegeGrantHydratesExactSongAuthorizationBeforeDownloadSource() = runBlocking {
        val fixture = Fixture(access = Access.Vip, sourceRequiresGrant = true)
        val admission = fixture.authority.prepareSong(song(), AudioQuality.SuperQuality)

        assertTrue("$admission", admission is LiteDownloadAdmission.Accepted)
        assertEquals(
            listOf(
                LITE_DOWNLOAD_PRIVILEGE_PURPOSE,
                LITE_VIP_ENTITLEMENT_PURPOSE,
                LITE_VIP_IDENTITY_PURPOSE,
                LITE_DOWNLOAD_SOURCE_PURPOSE,
                LITE_VIP_SHORT_USER_VERIFY_PURPOSE,
                LITE_VIP_SHORT_SONG_AUTH_PURPOSE,
                LITE_DOWNLOAD_SOURCE_PURPOSE,
            ),
            fixture.purposes,
        )
        assertEquals(listOf(SQ), fixture.songAuthRequestedHashes)
        assertEquals(listOf(SQ, SQ), fixture.sourceRequestedHashes)
    }

    @Test
    fun d08d_songAuthorizationIdentityMismatchRejectsBeforeDownloadSource() = runBlocking {
        val fixture = Fixture(
            access = Access.Vip,
            sourceRequiresGrant = true,
            songAuthHashOverride = OTHER,
        )
        val admission = fixture.authority.prepareSong(song(), AudioQuality.HighQuality)

        assertTrue(admission is LiteDownloadAdmission.Rejected)
        assertEquals(listOf(HQ), fixture.sourceRequestedHashes)
        assertEquals(listOf(HQ), fixture.songAuthRequestedHashes)
    }

    @Test
    fun d09_staleSessionAtEveryAsyncBoundaryCannotEnterAdmission() = runBlocking {
        val boundaries = listOf(
            LITE_DOWNLOAD_PRIVILEGE_PURPOSE,
            LITE_VIP_ENTITLEMENT_PURPOSE,
            LITE_VIP_IDENTITY_PURPOSE,
            LITE_VIP_SHORT_USER_VERIFY_PURPOSE,
            LITE_VIP_SHORT_SONG_AUTH_PURPOSE,
            LITE_DOWNLOAD_SOURCE_PURPOSE,
        )
        for (boundary in boundaries) {
            val fixture = Fixture(
                access = Access.Vip,
                sourceRequiresGrant = true,
                staleAfterPurpose = boundary,
            )
            val admission = fixture.authority.prepareSong(song(), AudioQuality.HighQuality)
            assertTrue(boundary.value + ": " + admission, admission is LiteDownloadAdmission.Rejected)
            assertEquals(
                DownloadSourceFailure.AccessRestricted(DownloadAccess.AuthRequired),
                (admission as LiteDownloadAdmission.Rejected).failure,
            )
            assertFalse(boundary.value, fixture.current)
        }
    }

    @Test
    fun d10_backendFenceRejectsStandardAttemptWithoutProviderDispatch() = runBlocking {
        val fixture = Fixture(access = Access.Free)
        val request = DownloadRequestIdentity(
            songRef = REF,
            requestedQuality = AudioQuality.Standard,
            providerContentKey = STD,
            backendProvenance = KugouBackendProvenance.Known(KugouBackend.STANDARD),
        )
        val result = fixture.authority.resolve(request)

        assertTrue(result is DownloadSourceResult.Failure)
        assertTrue((result as DownloadSourceResult.Failure).failure is DownloadSourceFailure.InvalidSource)
        assertTrue(fixture.calls.isEmpty())
    }

    @Test
    fun r7_liteStandardPaidTupleRequiresRealEntitlementAndProtectedSource() = runBlocking {
        val fixture = Fixture(access = Access.R7PaidStandard)
        val queried = fixture.authority.queryCapabilities(requireNotNull(DownloadCapabilityQuery.fromSong(song())))
        assertTrue("$queried", queried is DownloadCapabilityResult.Success)
        val tier = (queried as DownloadCapabilityResult.Success).capabilities.single {
            it.quality == AudioQuality.Standard
        }
        assertEquals(DownloadAccess.VipRequired, tier.access)
        val result = fixture.authority.prepareSong(song(), AudioQuality.Standard)
        assertTrue("$result", result is LiteDownloadAdmission.Accepted)
        assertEquals(DownloadAccess.VipRequired, (result as LiteDownloadAdmission.Accepted).access)
        assertTrue(fixture.purposes.contains(LITE_VIP_ENTITLEMENT_PURPOSE))
        assertTrue(fixture.purposes.contains(LITE_DOWNLOAD_SOURCE_PURPOSE))
    }

    @Test
    fun r7_liteStandardPaidTupleWithoutEntitlementCannotObtainSource() = runBlocking {
        val fixture = Fixture(access = Access.R7PaidStandard, entitlementActive = false)
        val result = fixture.authority.prepareSong(song(), AudioQuality.Standard)
        assertEquals(
            LiteDownloadAdmission.Rejected(
                DownloadSourceFailure.AccessRestricted(DownloadAccess.VipRequired),
            ),
            result,
        )
        assertTrue(fixture.purposes.contains(LITE_VIP_ENTITLEMENT_PURPOSE))
        assertTrue(fixture.purposes.contains(LITE_DOWNLOAD_SOURCE_PURPOSE))
    }

    @Test
    fun r7_liteStandardPaidTupleCannotOverrideProviderSourceDenial() = runBlocking {
        val fixture = Fixture(access = Access.R7PaidStandard, sourceStatusOverride = 3)
        val admission = fixture.authority.prepareSong(song(), AudioQuality.Standard)
        assertTrue("$admission", admission is LiteDownloadAdmission.Rejected)
        assertTrue(fixture.purposes.contains(LITE_VIP_ENTITLEMENT_PURPOSE))
        assertTrue(fixture.purposes.contains(LITE_DOWNLOAD_SOURCE_PURPOSE))
    }

    @Test
    fun r9_payTypeOneExactTiersRemainSelectableForSubmitTimeVerification() = runBlocking {
        val fixture = Fixture(access = Access.Candidate, privilegeShape = PrivilegeShape.FullRelateGoods)
        val result = fixture.authority.queryCapabilities(requireNotNull(DownloadCapabilityQuery.fromSong(song())))
        assertTrue("$result", result is DownloadCapabilityResult.Success)
        val capabilities = (result as DownloadCapabilityResult.Success).capabilities
        assertEquals(AudioQuality.providerRequestable, capabilities.map { it.quality })
        assertTrue(capabilities.all { it.access == DownloadAccess.ExactSourceCandidate })
    }

    @Test
    fun r9_candidateFreeSourceSucceedsWithoutVipEntitlementAcrossAllTiers() = runBlocking {
        for (quality in AudioQuality.providerRequestable) {
            val fixture = Fixture(access = Access.Candidate)
            val admission = fixture.authority.prepareSong(song(), quality)
            assertTrue("$quality: $admission", admission is LiteDownloadAdmission.Accepted)
            assertEquals(DownloadAccess.Free, (admission as LiteDownloadAdmission.Accepted).access)
            assertFalse(fixture.purposes.contains(LITE_VIP_ENTITLEMENT_PURPOSE))
            assertEquals(1, fixture.purposes.count { it == LITE_DOWNLOAD_SOURCE_PURPOSE })
        }
    }

    @Test
    fun r9_candidateEscalatesToVipOnlyAfterExactSourceRightsDenial() = runBlocking {
        val fixture = Fixture(access = Access.Candidate, sourceRequiresVip = true)
        val admission = fixture.authority.prepareSong(song(), AudioQuality.SuperQuality)
        assertTrue("$admission", admission is LiteDownloadAdmission.Accepted)
        assertEquals(DownloadAccess.VipRequired, (admission as LiteDownloadAdmission.Accepted).access)
        assertTrue(fixture.purposes.contains(LITE_VIP_ENTITLEMENT_PURPOSE))
        assertTrue(fixture.purposes.count { it == LITE_DOWNLOAD_SOURCE_PURPOSE } >= 2)
    }

    @Test
    fun r9_candidateCannotBypassDeniedVipEntitlement() = runBlocking {
        val fixture = Fixture(access = Access.Candidate, sourceRequiresVip = true, entitlementActive = false)
        val admission = fixture.authority.prepareSong(song(), AudioQuality.HighQuality)
        assertEquals(
            LiteDownloadAdmission.Rejected(
                DownloadSourceFailure.AccessRestricted(DownloadAccess.VipRequired),
            ),
            admission,
        )
        assertTrue(fixture.purposes.contains(LITE_VIP_ENTITLEMENT_PURPOSE))
        assertTrue(fixture.purposes.count { it == LITE_DOWNLOAD_SOURCE_PURPOSE } >= 2)
    }

    @Test
    fun r9_candidateProviderDenialStillRejectsAfterVipEscalation() = runBlocking {
        val fixture = Fixture(access = Access.Candidate, sourceStatusOverride = 3)
        val admission = fixture.authority.prepareSong(song(), AudioQuality.SuperQuality)
        assertTrue("$admission", admission is LiteDownloadAdmission.Rejected)
        assertTrue(fixture.purposes.contains(LITE_VIP_ENTITLEMENT_PURPOSE))
        assertTrue(fixture.purposes.count { it == LITE_DOWNLOAD_SOURCE_PURPOSE } >= 2)
    }

    @Test
    fun r9_candidateHttp500MustNotEscalateToVip() = runBlocking {
        val fixture = Fixture(access = Access.Candidate, sourceFreeHttpStatus = 500)
        val admission = fixture.authority.prepareSong(song(), AudioQuality.HighQuality)
        assertTrue("$admission", admission is LiteDownloadAdmission.Rejected)
        assertEquals(1, fixture.purposes.count { it == LITE_DOWNLOAD_SOURCE_PURPOSE })
        assertFalse(fixture.purposes.contains(LITE_VIP_ENTITLEMENT_PURPOSE))
    }

    @Test
    fun r9_candidateOrdinaryBusinessFailureMustNotEscalateToVip() = runBlocking {
        val fixture = Fixture(access = Access.Candidate, sourceStatusOverride = 4)
        val admission = fixture.authority.prepareSong(song(), AudioQuality.SuperQuality)
        assertTrue("$admission", admission is LiteDownloadAdmission.Rejected)
        assertEquals(1, fixture.purposes.count { it == LITE_DOWNLOAD_SOURCE_PURPOSE })
        assertFalse(fixture.purposes.contains(LITE_VIP_ENTITLEMENT_PURPOSE))
    }

    @Test
    fun r9_candidateStatus3WithBusinessErrorMustNotEscalateToVip() = runBlocking {
        val fixture = Fixture(access = Access.Candidate, sourceStatusOverride = 3, sourceBusinessCode = 20018)
        val admission = fixture.authority.prepareSong(song(), AudioQuality.Standard)
        assertTrue("$admission", admission is LiteDownloadAdmission.Rejected)
        assertEquals(1, fixture.purposes.count { it == LITE_DOWNLOAD_SOURCE_PURPOSE })
        assertFalse(fixture.purposes.contains(LITE_VIP_ENTITLEMENT_PURPOSE))
    }

    @Test
    fun r9_candidateExplicitPaywallProofStillEscalatesToEntitlement() = runBlocking {
        val fixture = Fixture(access = Access.Candidate, sourceExplicitPaywall = true)
        val admission = fixture.authority.prepareSong(song(), AudioQuality.HighQuality)
        assertTrue("$admission", admission is LiteDownloadAdmission.Accepted)
        assertEquals(DownloadAccess.VipRequired, (admission as LiteDownloadAdmission.Accepted).access)
        assertEquals(2, fixture.purposes.count { it == LITE_DOWNLOAD_SOURCE_PURPOSE })
        assertTrue(fixture.purposes.contains(LITE_VIP_ENTITLEMENT_PURPOSE))
    }

    @Test
    fun r9_candidateCannotCreateAbsentExactHiResTier() = runBlocking {
        val fixture = Fixture(access = Access.Candidate, privilegeShape = PrivilegeShape.MissingHiRes)
        val result = fixture.authority.queryCapabilities(requireNotNull(DownloadCapabilityQuery.fromSong(song())))
        assertTrue(result is DownloadCapabilityResult.Success)
        assertFalse(
            (result as DownloadCapabilityResult.Success).capabilities.any {
                it.quality == AudioQuality.HiRes
            },
        )
        val admission = fixture.authority.prepareSong(song(), AudioQuality.HiRes)
        assertTrue(admission is LiteDownloadAdmission.Rejected)
    }

    @Test
    fun d11_unknownPrivilegeTupleWithExactRenditionReachesProviderSourceVerification() = runBlocking {
        val fixture = Fixture(access = Access.Invalid)
        val admission = fixture.authority.prepareSong(song(), AudioQuality.HighQuality)

        assertTrue("$admission", admission is LiteDownloadAdmission.Accepted)
        assertEquals(DownloadAccess.Free, (admission as LiteDownloadAdmission.Accepted).access)
        assertEquals(1, fixture.purposes.count { it == LITE_DOWNLOAD_SOURCE_PURPOSE })
        assertFalse(fixture.purposes.contains(LITE_VIP_ENTITLEMENT_PURPOSE))
    }

    @Test
    fun d09_resumeOfPersistedHighTierRehydratesStandardHashBeforePrivilege() = runBlocking {
        val fixture = Fixture(access = Access.Vip)
        val persisted = DownloadRequestIdentity(
            songRef = REF,
            requestedQuality = AudioQuality.HiRes,
            providerContentKey = HI,
            backendProvenance = KugouBackendProvenance.Known(KugouBackend.LITE),
        )

        val resolved = fixture.authority.resolve(persisted)

        assertTrue(resolved is DownloadSourceResult.Success)
        assertEquals(STD, fixture.privilegeRequestedHashes.single())
        assertEquals(HI, (resolved as DownloadSourceResult.Success).descriptor.providerRenditionHash)
        assertEquals(LITE_VIP_IDENTITY_PURPOSE, fixture.purposes.first())
        assertEquals(LITE_DOWNLOAD_PRIVILEGE_PURPOSE, fixture.purposes[1])
    }

    @Test
    fun d12_acceptedAdmissionIsConsumedOnceWithoutSecondPrivilegeAllowList() = runBlocking {
        val fixture = Fixture(access = Access.Vip)
        val admission = fixture.authority.prepareSong(song(), AudioQuality.HiRes) as LiteDownloadAdmission.Accepted
        val providerCallsBeforeDownstream = fixture.calls.size

        val repository = KugouDownloadSourceRepository(liteDownloadAuthority = fixture.authority)
        val resolved = repository.resolve(admission.descriptor.requestIdentity)

        assertTrue(resolved is DownloadSourceResult.Success)
        resolved as DownloadSourceResult.Success
        assertEquals(HI, resolved.descriptor.providerRenditionHash)
        assertEquals(providerCallsBeforeDownstream, fixture.calls.size)
        assertEquals(1, fixture.purposes.count { it == LITE_DOWNLOAD_PRIVILEGE_PURPOSE })
    }

    @Test
    fun d13_legalRelateGoodsAreSelectedPerRequestedQualityAcrossCapabilityQuery() = runBlocking {
        val fixture = Fixture(access = Access.Vip, privilegeShape = PrivilegeShape.FullRelateGoods)
        val query = requireNotNull(DownloadCapabilityQuery.fromSong(song()))

        val result = fixture.authority.queryCapabilities(query)

        assertTrue(result is DownloadCapabilityResult.Success)
        val capabilities = (result as DownloadCapabilityResult.Success).capabilities
        assertEquals(
            listOf(AudioQuality.Standard, AudioQuality.HighQuality, AudioQuality.SuperQuality, AudioQuality.HiRes),
            capabilities.map { it.quality },
        )
        assertEquals(listOf(STD, HQ, SQ, HI), capabilities.map { it.providerRenditionHash })
        assertTrue(capabilities.all { it.access == DownloadAccess.VipRequired })
        assertEquals(4, fixture.purposes.count { it == LITE_DOWNLOAD_PRIVILEGE_PURPOSE })
    }

    @Test
    fun d14_legalRequestedChildDrivesAdmissionAndUnrelatedRowsDoNotPoisonIt() = runBlocking {
        val fixture = Fixture(access = Access.Free, privilegeShape = PrivilegeShape.FullRelateGoods)

        val admission = fixture.authority.prepareSong(song(), AudioQuality.HighQuality)

        assertTrue(admission is LiteDownloadAdmission.Accepted)
        admission as LiteDownloadAdmission.Accepted
        assertEquals(HQ, admission.descriptor.providerRenditionHash)
        assertEquals(AudioQuality.HighQuality, admission.descriptor.resolvedQuality)
        assertEquals(listOf(HQ), fixture.sourceRequestedHashes)
    }

    @Test
    fun d15_conflictingRequestedRelateGoodsFailClosedBeforeEntitlementOrSource() = runBlocking {
        val fixture = Fixture(access = Access.Vip, privilegeShape = PrivilegeShape.ConflictingHighQuality)

        val admission = fixture.authority.prepareSong(song(), AudioQuality.HighQuality)

        assertTrue(admission is LiteDownloadAdmission.Rejected)
        assertTrue((admission as LiteDownloadAdmission.Rejected).failure is DownloadSourceFailure.InvalidResponse)
        assertEquals(listOf(LITE_DOWNLOAD_PRIVILEGE_PURPOSE), fixture.purposes)
    }

    @Test
    fun d16_eachRelatedTierKeepsItsOwnAccessAndUnrelatedUnknownDoesNotPoisonOthers() = runBlocking {
        val fixture = Fixture(access = Access.Free, privilegeShape = PrivilegeShape.MixedAccessRelateGoods)
        val query = requireNotNull(DownloadCapabilityQuery.fromSong(song()))

        val result = fixture.authority.queryCapabilities(query)

        assertTrue(result is DownloadCapabilityResult.Success)
        val byQuality = (result as DownloadCapabilityResult.Success).capabilities.associateBy { it.quality }
        assertEquals(DownloadAccess.Free, byQuality.getValue(AudioQuality.Standard).access)
        assertEquals(DownloadAccess.Unresolved, byQuality.getValue(AudioQuality.HighQuality).access)
        assertEquals(DownloadAccess.VipRequired, byQuality.getValue(AudioQuality.SuperQuality).access)
        assertEquals(DownloadAccess.Free, byQuality.getValue(AudioQuality.HiRes).access)
        assertEquals(STD, byQuality.getValue(AudioQuality.Standard).providerRenditionHash)
        assertEquals(HQ, byQuality.getValue(AudioQuality.HighQuality).providerRenditionHash)
        assertEquals(SQ, byQuality.getValue(AudioQuality.SuperQuality).providerRenditionHash)
        assertEquals(HI, byQuality.getValue(AudioQuality.HiRes).providerRenditionHash)
    }

    @Test
    fun d17_standardPrivilegeCannotReplaceCanonicalBaseHash() = runBlocking {
        val fixture = Fixture(access = Access.Free, privilegeShape = PrivilegeShape.WrongStandardHash)

        val admission = fixture.authority.prepareSong(song(), AudioQuality.Standard)

        assertTrue(admission is LiteDownloadAdmission.Rejected)
        assertTrue((admission as LiteDownloadAdmission.Rejected).failure is DownloadSourceFailure.InvalidResponse)
        assertEquals(listOf(LITE_DOWNLOAD_PRIVILEGE_PURPOSE), fixture.purposes)
    }

    @Test
    fun d18_duplicateAlbumIdentityConflictIsOrderIndependent() = runBlocking {
        listOf(
            PrivilegeShape.ConflictingAlbumForward,
            PrivilegeShape.ConflictingAlbumReverse,
        ).forEach { shape ->
            val fixture = Fixture(access = Access.Free, privilegeShape = shape)
            val admission = fixture.authority.prepareSong(song(), AudioQuality.HighQuality)
            assertTrue("shape=$shape admission=$admission", admission is LiteDownloadAdmission.Rejected)
            assertEquals(listOf(LITE_DOWNLOAD_PRIVILEGE_PURPOSE), fixture.purposes)
        }
    }

    @Test
    fun d19_duplicateGrantConflictIsOrderIndependent() = runBlocking {
        listOf(
            PrivilegeShape.IncompleteGrantForward,
            PrivilegeShape.IncompleteGrantReverse,
            PrivilegeShape.DifferentGrantForward,
            PrivilegeShape.DifferentGrantReverse,
        ).forEach { shape ->
            val fixture = Fixture(access = Access.Free, privilegeShape = shape)
            val admission = fixture.authority.prepareSong(song(), AudioQuality.HighQuality)
            assertTrue("shape=$shape admission=$admission", admission is LiteDownloadAdmission.Rejected)
            assertEquals(listOf(LITE_DOWNLOAD_PRIVILEGE_PURPOSE), fixture.purposes)
        }
    }

    @Test
    fun d20_sameQualityTopChildAdmissionEvidenceMustAgree() = runBlocking {
        listOf(
            PrivilegeShape.TopChildAlbumConflict,
            PrivilegeShape.TopChildIncompleteGrant,
        ).forEach { shape ->
            val fixture = Fixture(access = Access.Free, privilegeShape = shape)
            val admission = fixture.authority.prepareSong(song(), AudioQuality.HighQuality)
            assertTrue("shape=$shape admission=$admission", admission is LiteDownloadAdmission.Rejected)
            assertEquals(listOf(LITE_DOWNLOAD_PRIVILEGE_PURPOSE), fixture.purposes)
        }
    }

    @Test
    fun d21_caseEquivalentSameTierHashesRemainAccepted() = runBlocking {
        val fixture = Fixture(access = Access.Free, privilegeShape = PrivilegeShape.CaseEquivalentDuplicate)

        val admission = fixture.authority.prepareSong(song(), AudioQuality.HighQuality)

        assertTrue(admission is LiteDownloadAdmission.Accepted)
        assertEquals(HQ, (admission as LiteDownloadAdmission.Accepted).descriptor.providerRenditionHash)
    }

    @Test
    fun d22_noExactTierEmitsOnlyClosedRedactedMismatchEvidence() = runBlocking {
        val lines = mutableListOf<String>()
        FourIssuePadDiagnostics.setObserverForTesting(lines::add)
        lateinit var result: DownloadCapabilityResult
        try {
            val fixture = Fixture(access = Access.Free, privilegeShape = PrivilegeShape.NoExactRequestedTier)
            result = fixture.authority.queryCapabilities(requireNotNull(DownloadCapabilityQuery.fromSong(song())))
            assertTrue(result is DownloadCapabilityResult.Success)
        } finally {
            FourIssuePadDiagnostics.setObserverForTesting(null)
        }

        val capabilities = (result as DownloadCapabilityResult.Success).capabilities
        assertEquals(listOf(AudioQuality.HighQuality), capabilities.map { it.quality })
        val mismatch = lines.single {
            it.startsWith("event=DOWNLOAD_QUALITY_MISMATCH ") &&
                it.contains("tier_index=0 requested_quality=STANDARD")
        }
        assertTrue(mismatch.matches(Regex(".*query_id=[1-9][0-9]* tier_index=0 requested_quality=STANDARD.*")))
        assertTrue(mismatch.contains("mismatch_subtype=NO_EXACT_TIER"))
        assertTrue(mismatch.contains("top_quality_category=HQ"))
        assertTrue(mismatch.contains("top_provider_level_category=HQ_LEVEL_4"))
        assertTrue(mismatch.contains("exact_child_count=0 same_tier_row_count=0"))
        assertTrue(mismatch.contains("same_tier_signature_match=NOT_COMPARABLE"))
        assertTrue(mismatch.contains("hash_relation=MISSING"))
        assertTrue(mismatch.contains("raw_privilege_tuple_relation=MISSING"))
        assertTrue(mismatch.contains("same_tier_target_hash_match_count=0"))
        assertTrue(mismatch.contains("top_hash_vs_target=DIFFERENT"))
        assertTrue(mismatch.contains("target_rows_album_audio_id_relation=MISSING"))
        assertTrue(mismatch.contains("target_rows_content_grant_relation=MISSING"))
        assertTrue(mismatch.contains("target_rows_raw_privilege_tuple_relation=MISSING"))
        assertFalse(mismatch.contains(STD, ignoreCase = true))
        assertFalse(mismatch.contains(HQ, ignoreCase = true))
    }

    @Test
    fun d23_sameTierSignatureConflictClassifiesIndependentRelationsWithoutChangingRejection() = runBlocking {
        val lines = mutableListOf<String>()
        FourIssuePadDiagnostics.setObserverForTesting(lines::add)
        try {
            val fixture = Fixture(access = Access.Vip, privilegeShape = PrivilegeShape.ConflictingHighQuality)
            val result = fixture.authority.queryCapabilities(requireNotNull(DownloadCapabilityQuery.fromSong(song())))
            assertTrue("one conflicting tier must not poison independent tiers: $result", result is DownloadCapabilityResult.Success)
            val capabilities = (result as DownloadCapabilityResult.Success).capabilities
            assertFalse(capabilities.any { it.quality == AudioQuality.HighQuality })
            assertTrue(capabilities.any { it.quality == AudioQuality.Standard })
        } finally {
            FourIssuePadDiagnostics.setObserverForTesting(null)
        }

        val mismatch = lines.single {
            it.startsWith("event=DOWNLOAD_QUALITY_MISMATCH ") &&
                it.contains("tier_index=1 requested_quality=HQ")
        }
        assertTrue(mismatch.contains("tier_index=1 requested_quality=HQ"))
        assertTrue(mismatch.contains("mismatch_subtype=SAME_TIER_SIGNATURE_CONFLICT"))
        assertTrue(mismatch.contains("exact_child_count=2 same_tier_row_count=2"))
        assertTrue(mismatch.contains("distinct_provider_level_count=1"))
        assertTrue(mismatch.contains("same_tier_signature_match=FALSE"))
        assertTrue(mismatch.contains("hash_relation=DIFFERENT"))
        assertTrue(mismatch.contains("album_audio_id_relation=SAME"))
        assertTrue(mismatch.contains("content_grant_relation=MISSING"))
        assertTrue(mismatch.contains("raw_privilege_tuple_relation=SAME"))
        assertTrue(mismatch.contains("same_tier_target_hash_match_count=0"))
        assertTrue(mismatch.contains("top_hash_vs_target=SAME"))
        assertFalse(mismatch.contains(STD, ignoreCase = true))
        assertFalse(mismatch.contains(OTHER, ignoreCase = true))
    }

    @Test
    fun d24_canonicalStandardDuplicatesIgnoreNonCanonicalAliasIndependentOfOrder() = runBlocking {
        listOf(
            PrivilegeShape.CanonicalStandardWithAliasForward,
            PrivilegeShape.CanonicalStandardWithAliasReverse,
        ).forEach { shape ->
            val fixture = Fixture(access = Access.Free, privilegeShape = shape)
            val admission = fixture.authority.prepareSong(song(), AudioQuality.Standard)
            assertTrue("shape=$shape admission=$admission", admission is LiteDownloadAdmission.Accepted)
            assertEquals(STD, (admission as LiteDownloadAdmission.Accepted).descriptor.providerRenditionHash)
        }
    }

    @Test
    fun d25_capabilityDiscoveryOmitsMissingHiResButKeepsEarlierValidTiers() = runBlocking {
        val fixture = Fixture(access = Access.Free, privilegeShape = PrivilegeShape.MissingHiRes)
        val result = fixture.authority.queryCapabilities(requireNotNull(DownloadCapabilityQuery.fromSong(song())))
        assertTrue(result is DownloadCapabilityResult.Success)
        assertEquals(
            listOf(AudioQuality.Standard, AudioQuality.HighQuality, AudioQuality.SuperQuality),
            (result as DownloadCapabilityResult.Success).capabilities.map { it.quality },
        )
    }

    @Test
    fun d26_capabilityDiscoveryContinuesAfterMissingMiddleTier() = runBlocking {
        val fixture = Fixture(access = Access.Free, privilegeShape = PrivilegeShape.MissingHighQuality)
        val result = fixture.authority.queryCapabilities(requireNotNull(DownloadCapabilityQuery.fromSong(song())))
        assertTrue(result is DownloadCapabilityResult.Success)
        assertEquals(
            listOf(AudioQuality.Standard, AudioQuality.SuperQuality, AudioQuality.HiRes),
            (result as DownloadCapabilityResult.Success).capabilities.map { it.quality },
        )
    }

    @Test
    fun d27_explicitPrepareStillRejectsAbsentTier() = runBlocking {
        val fixture = Fixture(access = Access.Free, privilegeShape = PrivilegeShape.MissingHiRes)
        val admission = fixture.authority.prepareSong(song(), AudioQuality.HiRes)
        assertTrue(admission is LiteDownloadAdmission.Rejected)
        assertTrue((admission as LiteDownloadAdmission.Rejected).failure is DownloadSourceFailure.InvalidResponse)
    }

    @Test
    fun d28_conflictingCanonicalStandardRowsRemainFailClosed() = runBlocking {
        val fixture = Fixture(access = Access.Free, privilegeShape = PrivilegeShape.CanonicalStandardConflict)
        val admission = fixture.authority.prepareSong(song(), AudioQuality.Standard)
        assertTrue(admission is LiteDownloadAdmission.Rejected)
        assertTrue((admission as LiteDownloadAdmission.Rejected).failure is DownloadSourceFailure.InvalidResponse)
    }

    @Test
    fun d29_realProviderFailureStillFailsWholeCapabilityQuery() = runBlocking {
        val fixture = Fixture(access = Access.Free, privilegeShape = PrivilegeShape.ProviderFailure)
        val result = fixture.authority.queryCapabilities(requireNotNull(DownloadCapabilityQuery.fromSong(song())))
        assertTrue(result is DownloadCapabilityResult.Failure)
        assertTrue((result as DownloadCapabilityResult.Failure).error is RemoteDataError.ProviderFailure)
    }

    @Test
    fun d30_standardCanonicalRebindKeepsUnresolvedFreshPrivilegeProviderFirst() = runBlocking {
        val fixture = Fixture(
            access = Access.UnresolvedFreeCandidate,
            privilegeShape = PrivilegeShape.EchoRequestedStandardHash,
            identityStandardHashOverride = OTHER,
        )

        val admission = fixture.authority.prepareSong(song(), AudioQuality.Standard)

        assertTrue("admission=$admission", admission is LiteDownloadAdmission.Accepted)
        val accepted = admission as LiteDownloadAdmission.Accepted
        assertEquals(OTHER, accepted.descriptor.providerRenditionHash)
        assertEquals(listOf(STD, OTHER), fixture.privilegeRequestedHashes)
        assertEquals(listOf(OTHER), fixture.sourceRequestedHashes)
        assertFalse(fixture.purposes.contains(LITE_VIP_ENTITLEMENT_PURPOSE))
    }

    @Test
    fun d31_standardCanonicalRebindRefreshesStaleOldPrivilegeAlbumAudioId() = runBlocking {
        val fixture = Fixture(
            access = Access.UnresolvedFreeCandidate,
            privilegeShape = PrivilegeShape.EchoRequestedStandardHashWithStaleOldAlbumAudioId,
            identityStandardHashOverride = OTHER,
        )

        val admission = fixture.authority.prepareSong(song(), AudioQuality.Standard)

        assertTrue("admission=$admission", admission is LiteDownloadAdmission.Accepted)
        val accepted = admission as LiteDownloadAdmission.Accepted
        assertEquals(OTHER, accepted.descriptor.providerRenditionHash)
        assertEquals(listOf(STD, OTHER), fixture.privilegeRequestedHashes)
        assertEquals(listOf(OTHER), fixture.sourceRequestedHashes)
        assertFalse(fixture.purposes.contains(LITE_VIP_ENTITLEMENT_PURPOSE))
    }

    private enum class Access { Free, Vip, R7PaidStandard, Candidate, UnresolvedFreeCandidate, Invalid }
    private enum class PrivilegeShape {
        ExactTop,
        FullRelateGoods,
        ConflictingHighQuality,
        MixedAccessRelateGoods,
        WrongStandardHash,
        ConflictingAlbumForward,
        ConflictingAlbumReverse,
        IncompleteGrantForward,
        IncompleteGrantReverse,
        DifferentGrantForward,
        DifferentGrantReverse,
        TopChildAlbumConflict,
        TopChildIncompleteGrant,
        CaseEquivalentDuplicate,
        NoExactRequestedTier,
        ConflictingStandardWithTargetMatch,
        MissingHiRes,
        MissingHighQuality,
        CanonicalStandardWithAliasForward,
        CanonicalStandardWithAliasReverse,
        CanonicalStandardConflict,
        EchoRequestedStandardHash,
        EchoRequestedStandardHashWithStaleOldAlbumAudioId,
        ProviderFailure,
    }

    private class Fixture(
        private val access: Access,
        private val entitlementActive: Boolean = true,
        private val entitlementBeginTime: String = "2026-01-01",
        private val entitlementEndTime: String = "2030-01-01",
        private val sourceHashOverride: String? = null,
        private val sourceQualityOverride: AudioQuality? = null,
        private val sourceStatusOverride: Int = 1,
        private val sourceFreeHttpStatus: Int = 200,
        private val sourceBusinessCode: Int = 0,
        private val sourceExplicitPaywall: Boolean = false,
        private val sourceRequiresVip: Boolean = false,
        private val sourceRequiresGrant: Boolean = false,
        private val songAuthHashOverride: String? = null,
        private val staleAfterPurpose: AuthenticatedRequestPurpose? = null,
        private val privilegeShape: PrivilegeShape = PrivilegeShape.ExactTop,
        private val identityStandardHashOverride: String = STD,
        private val privilegeDelay: suspend (AudioQuality) -> Unit = {},
        private val privilegeHttpStatus: (AudioQuality) -> Int = { 200 },
    ) {
        var current = true
        val calls = mutableListOf<AuthenticatedRequest>()
        val sourceRequestedHashes = mutableListOf<String>()
        val songAuthRequestedHashes = mutableListOf<String>()
        val privilegeRequestedHashes = mutableListOf<String>()
        var privilegeInFlight = 0
            private set
        var maxPrivilegeInFlight = 0
            private set
        private val account = AccountIdentity(AccountProvider.KUGOU, "42")
        private val generation = SessionGeneration(7, KugouSessionNamespace.LITE)
        private val context: AuthenticatedRequestContext by lazy {
            AuthenticatedRequestContext(
                accountIdentity = account,
                sessionGeneration = generation,
                provider = AccountProvider.KUGOU,
                deviceContext = AuthenticatedDeviceContext("mid", "uuid", "dfid", "device"),
                executor = AuthenticatedRequestExecutor { request ->
                    calls += request
                    val response = responseFor(request)
                    if (request.purpose == staleAfterPurpose) current = false
                    response
                },
                sessionNamespace = KugouSessionNamespace.LITE,
            )
        }
        val authority: KugouLiteDownloadAuthority by lazy {
            KugouLiteDownloadAuthority(
                availability = { ProductionMediaAuthAvailability.Available(context) },
                isCurrent = {
                    current &&
                        it.accountIdentity == account &&
                        it.sessionGeneration == generation &&
                        it.sessionNamespace == KugouSessionNamespace.LITE
                },
            )
        }
        val purposes: List<AuthenticatedRequestPurpose>
            get() = calls.map { it.purpose }

        private suspend fun responseFor(request: AuthenticatedRequest): AuthenticatedResponse = when (request.purpose) {
            LITE_DOWNLOAD_PRIVILEGE_PURPOSE -> {
                val body = JsonParser.parseString(requireNotNull(request.body)).asJsonObject
                val requestedHash = body.getAsJsonArray("resource")[0].asJsonObject["hash"].asString
                privilegeRequestedHashes += requestedHash
                assertEquals("download", body["behavior"].asString)
                assertEquals(0, body["relate"].asInt)
                assertFalse(body.has("need_hash_offset"))
                assertFalse(body.has("support_verify"))
                val qualities = body.getAsJsonArray("qualities")
                assertEquals(1, qualities.size())
                val quality = fromWire(qualities[0].asString)
                privilegeInFlight += 1
                maxPrivilegeInFlight = maxOf(maxPrivilegeInFlight, privilegeInFlight)
                try {
                    privilegeDelay(quality)
                    val status = privilegeHttpStatus(quality)
                    if (status == 200) {
                        AuthenticatedResponse(200, privilege(quality, access, privilegeShape, requestedHash))
                    } else {
                        AuthenticatedResponse(status, "{}")
                    }
                } finally {
                    privilegeInFlight -= 1
                }
            }
            LITE_VIP_ENTITLEMENT_PURPOSE -> AuthenticatedResponse(200, entitlement(entitlementActive, entitlementEndTime, entitlementBeginTime))
            LITE_VIP_IDENTITY_PURPOSE -> AuthenticatedResponse(200, identity(identityStandardHashOverride))
            LITE_VIP_SHORT_USER_VERIFY_PURPOSE ->
                AuthenticatedResponse(200, """{"status":1,"error_code":0,"data":{"userid":42,"module_id":51,"auth":"user-auth"}}""")
            LITE_VIP_SHORT_SONG_AUTH_PURPOSE -> {
                val requestedHash = requireNotNull(request.query["hash"])
                songAuthRequestedHashes += requestedHash
                val returnedHash = songAuthHashOverride ?: requestedHash
                AuthenticatedResponse(
                    200,
                    """{"status":1,"error_code":0,"data":{"userid":42,"module_id":51,"album_audio_id":222,"hash":"$returnedHash","auth":"song-auth","open_time":1787673734}}""",
                )
            }
            LITE_DOWNLOAD_SOURCE_PURPOSE -> {
                assertEquals("download", request.query["behavior"] ?: "download")
                val requestedHash = requireNotNull(request.query["hash"])
                sourceRequestedHashes += requestedHash
                val requestedQuality = fromWire(requireNotNull(request.query["quality"]))
                val returnedQuality = sourceQualityOverride ?: requestedQuality
                val returnedHash = sourceHashOverride ?: requestedHash
                if (sourceFreeHttpStatus != 200 && request.query["vip_type"] == "0") {
                    AuthenticatedResponse(sourceFreeHttpStatus, "{}")
                } else if (sourceBusinessCode != 0 && request.query["vip_type"] == "0") {
                    AuthenticatedResponse(
                        200,
                        source(returnedHash, returnedQuality)
                            .replace("\"status\":1", "\"status\":$sourceStatusOverride")
                            .replace("\"error_code\":0", "\"error_code\":$sourceBusinessCode"),
                    )
                } else if (sourceExplicitPaywall && request.query["vip_type"] == "0") {
                    val paywall = JsonParser.parseString(source(returnedHash, returnedQuality)).asJsonObject
                    val processes = com.google.gson.JsonArray()
                    processes.add("pkg")
                    processes.add("buy")
                    paywall.addProperty("status", 2)
                    paywall.add("url", com.google.gson.JsonArray())
                    paywall.add("fail_process", processes)
                    AuthenticatedResponse(200, paywall.toString())
                } else if (!entitlementActive && (access == Access.Vip || access == Access.R7PaidStandard || sourceRequiresVip)) {
                    val paywall = JsonParser.parseString(source(returnedHash, returnedQuality)).asJsonObject
                    val processes = com.google.gson.JsonArray()
                    processes.add("pkg")
                    processes.add("buy")
                    paywall.addProperty("status", 2)
                    paywall.add("url", com.google.gson.JsonArray())
                    paywall.add("fail_process", processes)
                    AuthenticatedResponse(200, paywall.toString())
                } else if (sourceRequiresVip && request.query["vip_type"] == "0") {
                    AuthenticatedResponse(
                        200,
                        source(returnedHash, returnedQuality)
                            .replace("\"status\":1", "\"status\":3"),
                    )
                } else if (sourceRequiresGrant) {
                    val hasGrant = request.query["grant_kind"] == "auth" &&
                        request.query["grant_auth"] == "song-auth" &&
                        request.query["grant_module_id"] == "51" &&
                        request.query["grant_open_time"] == "1787673734"
                    if (!hasGrant) {
                        AuthenticatedResponse(
                            200,
                            source(returnedHash, returnedQuality).replace("\"status\":1", "\"status\":3"),
                        )
                    } else {
                        AuthenticatedResponse(
                            200,
                            source(returnedHash, returnedQuality)
                                .replace("\"status\":1", "\"status\":$sourceStatusOverride"),
                        )
                    }
                } else {
                    AuthenticatedResponse(
                        200,
                        source(returnedHash, returnedQuality)
                            .replace("\"status\":1", "\"status\":$sourceStatusOverride"),
                    )
                }
            }
            else -> error("Unexpected D1 request purpose " + request.purpose.value)
        }
    }

    private companion object {
        val REF = RemoteCatalogRef(RemoteCatalogProvider.Kugou, RemoteCatalogEntityKind.Song, "9001")
        const val STD = "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa"
        const val HQ = "bbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbb"
        const val SQ = "cccccccccccccccccccccccccccccccc"
        const val HI = "dddddddddddddddddddddddddddddddd"
        const val OTHER = "eeeeeeeeeeeeeeeeeeeeeeeeeeeeeeee"
        const val OTHER_2 = "ffffffffffffffffffffffffffffffff"

        fun song() = Song(
            id = REF.canonicalId(),
            hash = STD,
            title = "D1 Fixture",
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

        fun hash(quality: AudioQuality): String = when (quality) {
            AudioQuality.Standard -> STD
            AudioQuality.HighQuality -> HQ
            AudioQuality.SuperQuality -> SQ
            AudioQuality.HiRes -> HI
            AudioQuality.Unknown -> error("Unknown quality")
        }

        fun wire(quality: AudioQuality): String = when (quality) {
            AudioQuality.Standard -> "128"
            AudioQuality.HighQuality -> "320"
            AudioQuality.SuperQuality -> "flac"
            AudioQuality.HiRes -> "high"
            AudioQuality.Unknown -> error("Unknown quality")
        }

        fun level(quality: AudioQuality): Int = when (quality) {
            AudioQuality.Standard -> 2
            AudioQuality.HighQuality -> 4
            AudioQuality.SuperQuality -> 5
            AudioQuality.HiRes -> 6
            AudioQuality.Unknown -> error("Unknown quality")
        }

        fun fromWire(value: String): AudioQuality = when (value) {
            "128" -> AudioQuality.Standard
            "320" -> AudioQuality.HighQuality
            "flac" -> AudioQuality.SuperQuality
            "high" -> AudioQuality.HiRes
            else -> error("Unexpected quality " + value)
        }

        fun privilege(
            quality: AudioQuality,
            access: Access,
            shape: PrivilegeShape = PrivilegeShape.ExactTop,
            requestedHash: String = hash(quality),
        ): String {
            fun tuple(value: Access, rowQuality: AudioQuality): String = when (value) {
                Access.Free -> "\"status\":1,\"privilege\":0,\"fail_process\":0,\"pay_type\":0"
                Access.Vip -> "\"status\":0,\"privilege\":10,\"fail_process\":4,\"pay_type\":3"
                Access.R7PaidStandard -> "\"status\":0,\"privilege\":8,\"fail_process\":4,\"pay_type\":3"
                Access.Candidate -> if (rowQuality == AudioQuality.Standard) {
                    "\"status\":0,\"privilege\":8,\"fail_process\":4,\"pay_type\":1"
                } else {
                    "\"status\":0,\"privilege\":10,\"fail_process\":4,\"pay_type\":1"
                }
                Access.UnresolvedFreeCandidate -> "\"status\":0,\"privilege\":5,\"fail_process\":0,\"pay_type\":0"
                Access.Invalid -> "\"status\":0,\"privilege\":3,\"fail_process\":2,\"pay_type\":0"
            }
            fun row(
                rowQuality: AudioQuality,
                rowHash: String = hash(rowQuality),
                rowAccess: Access = access,
                albumAudioId: Int = 222,
                trackerJson: String? = null,
            ): String =
                "{\"quality\":\"" + wire(rowQuality) + "\",\"level\":" + level(rowQuality) +
                    ",\"hash\":\"" + rowHash + "\"," + tuple(rowAccess, rowQuality) +
                    ",\"album_audio_id\":" + albumAudioId +
                    (trackerJson?.let { ",\"tracker_info\":" + it } ?: "") + "}"
            fun related(top: String, children: List<String>): String =
                "{\"status\":1,\"error_code\":0,\"data\":[" +
                    top.dropLast(1) + ",\"relate_goods\":[" + children.joinToString(",") + "]}]}"
            return when (shape) {
                PrivilegeShape.ExactTop ->
                    "{\"status\":1,\"error_code\":0,\"data\":[" + row(quality) + "]}"
                PrivilegeShape.FullRelateGoods -> {
                    val children = listOf(
                        AudioQuality.HighQuality,
                        AudioQuality.SuperQuality,
                        AudioQuality.HiRes,
                    ).map { row(it) }
                    related(row(AudioQuality.Standard), children)
                }
                PrivilegeShape.ConflictingHighQuality ->
                    related(
                        row(AudioQuality.Standard),
                        listOf(row(AudioQuality.HighQuality), row(AudioQuality.HighQuality, OTHER)),
                    )
                PrivilegeShape.MixedAccessRelateGoods ->
                    related(
                        row(AudioQuality.Standard, rowAccess = Access.Free),
                        listOf(
                            row(AudioQuality.HighQuality, rowAccess = Access.Invalid),
                            row(AudioQuality.SuperQuality, rowAccess = Access.Vip),
                            row(AudioQuality.HiRes, rowAccess = Access.Free),
                        ),
                    )
                PrivilegeShape.WrongStandardHash ->
                    "{\"status\":1,\"error_code\":0,\"data\":[" +
                        row(AudioQuality.Standard, rowHash = OTHER) + "]}"
                PrivilegeShape.ConflictingAlbumForward ->
                    related(
                        row(AudioQuality.Standard),
                        listOf(
                            row(AudioQuality.HighQuality),
                            row(AudioQuality.HighQuality, albumAudioId = 999),
                        ),
                    )
                PrivilegeShape.ConflictingAlbumReverse ->
                    related(
                        row(AudioQuality.Standard),
                        listOf(
                            row(AudioQuality.HighQuality, albumAudioId = 999),
                            row(AudioQuality.HighQuality),
                        ),
                    )
                PrivilegeShape.IncompleteGrantForward ->
                    related(
                        row(AudioQuality.Standard),
                        listOf(
                            row(AudioQuality.HighQuality),
                            row(AudioQuality.HighQuality, trackerJson = "{\"auth\":\"only-incomplete\"}"),
                        ),
                    )
                PrivilegeShape.IncompleteGrantReverse ->
                    related(
                        row(AudioQuality.Standard),
                        listOf(
                            row(AudioQuality.HighQuality, trackerJson = "{\"auth\":\"only-incomplete\"}"),
                            row(AudioQuality.HighQuality),
                        ),
                    )
                PrivilegeShape.DifferentGrantForward ->
                    related(
                        row(AudioQuality.Standard),
                        listOf(
                            row(AudioQuality.HighQuality, trackerJson = "{\"ticket\":\"grant-A\",\"open_time\":\"1\"}"),
                            row(AudioQuality.HighQuality, trackerJson = "{\"ticket\":\"grant-B\",\"open_time\":\"1\"}"),
                        ),
                    )
                PrivilegeShape.DifferentGrantReverse ->
                    related(
                        row(AudioQuality.Standard),
                        listOf(
                            row(AudioQuality.HighQuality, trackerJson = "{\"ticket\":\"grant-B\",\"open_time\":\"1\"}"),
                            row(AudioQuality.HighQuality, trackerJson = "{\"ticket\":\"grant-A\",\"open_time\":\"1\"}"),
                        ),
                    )
                PrivilegeShape.TopChildAlbumConflict ->
                    related(
                        row(AudioQuality.HighQuality, albumAudioId = 999),
                        listOf(row(AudioQuality.HighQuality)),
                    )
                PrivilegeShape.TopChildIncompleteGrant ->
                    related(
                        row(AudioQuality.HighQuality, trackerJson = "{\"auth\":\"only-incomplete\"}"),
                        listOf(row(AudioQuality.HighQuality)),
                    )
                PrivilegeShape.CaseEquivalentDuplicate ->
                    related(
                        row(AudioQuality.Standard),
                        listOf(
                            row(AudioQuality.HighQuality, rowHash = HQ.uppercase()),
                            row(AudioQuality.HighQuality),
                        ),
                    )
                PrivilegeShape.NoExactRequestedTier ->
                    "{\"status\":1,\"error_code\":0,\"data\":[" +
                        row(AudioQuality.HighQuality) + "]}"
                PrivilegeShape.ConflictingStandardWithTargetMatch ->
                    related(
                        row(AudioQuality.Standard),
                        listOf(
                            row(AudioQuality.Standard, rowHash = OTHER),
                            row(AudioQuality.Standard, rowHash = OTHER_2),
                        ),
                    )
                PrivilegeShape.MissingHiRes ->
                    related(
                        row(AudioQuality.Standard),
                        listOf(
                            row(AudioQuality.HighQuality),
                            row(AudioQuality.SuperQuality),
                        ),
                    )
                PrivilegeShape.MissingHighQuality ->
                    related(
                        row(AudioQuality.Standard),
                        listOf(
                            row(AudioQuality.SuperQuality),
                            row(AudioQuality.HiRes),
                        ),
                    )
                PrivilegeShape.CanonicalStandardWithAliasForward ->
                    related(
                        row(AudioQuality.Standard),
                        listOf(
                            row(AudioQuality.Standard),
                            row(AudioQuality.Standard, rowHash = OTHER),
                        ),
                    )
                PrivilegeShape.CanonicalStandardWithAliasReverse ->
                    related(
                        row(AudioQuality.Standard),
                        listOf(
                            row(AudioQuality.Standard, rowHash = OTHER),
                            row(AudioQuality.Standard),
                        ),
                    )
                PrivilegeShape.CanonicalStandardConflict ->
                    related(
                        row(AudioQuality.Standard),
                        listOf(
                            row(AudioQuality.Standard, albumAudioId = 999),
                            row(AudioQuality.Standard, rowHash = OTHER),
                        ),
                    )
                PrivilegeShape.EchoRequestedStandardHash ->
                    "{\"status\":1,\"error_code\":0,\"data\":[" +
                        row(AudioQuality.Standard, rowHash = requestedHash) + "]}"
                PrivilegeShape.EchoRequestedStandardHashWithStaleOldAlbumAudioId ->
                    "{\"status\":1,\"error_code\":0,\"data\":[" +
                        row(
                            AudioQuality.Standard,
                            rowHash = requestedHash,
                            albumAudioId = if (requestedHash.equals(STD, ignoreCase = true)) 999 else 222,
                        ) + "]}"
                PrivilegeShape.ProviderFailure ->
                    """{"status":1,"error_code":45123,"error_msg":"provider denied","data":[]}"""
            }
        }

        fun entitlement(active: Boolean, endTime: String = "2030-01-01", beginTime: String = "2026-01-01"): String {
            val flag = if (active) 1 else 0
            val vipType = if (active) 7 else 0
            return "{\"status\":1,\"error_code\":0,\"data\":{\"userid\":42,\"vip_type\":" + vipType +
                ",\"busi_vip\":[{\"busi_type\":\"concept\",\"product_type\":\"svip\",\"is_vip\":" + flag +
                ",\"is_paid_vip\":" + flag + ",\"purchased_type\":1,\"userid\":42,\"vip_begin_time\":\"" + beginTime + "\",\"vip_end_time\":\"" + endTime + "\",\"y_type\":7}]}}"
        }

        fun identity(standardHash: String = STD): String =
            "{\"status\":1,\"error_code\":0,\"data\":[{\"base\":{\"album_audio_id\":222,\"audio_id\":333,\"album_id\":444}," +
                "\"audio_info\":{\"hash\":\"" + standardHash + "\",\"hash_320\":\"" + HQ + "\",\"hash_flac\":\"" + SQ +
                "\",\"hash_high\":\"" + HI + "\"}}]}"

        fun source(returnedHash: String, quality: AudioQuality): String {
            val ext = if (quality in listOf(AudioQuality.SuperQuality, AudioQuality.HiRes)) "flac" else "mp3"
            return "{\"status\":1,\"errcode\":0,\"error_code\":0,\"url\":[\"https://fsandroid.kugou.com/d1." + ext +
                "\"],\"hash\":\"" + returnedHash + "\",\"std_hash\":\"" +
                (if (quality == AudioQuality.Standard) returnedHash else STD) + "\",\"extName\":\"" + ext +
                "\",\"q\":\"" + wire(quality) + "\",\"timeLength\":210,\"bitRate\":1000000,\"fileSize\":123456}"
        }
    }
}
