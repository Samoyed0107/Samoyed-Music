package com.wenking.samoyedmusic.feature.playlist

import com.wenking.samoyedmusic.core.model.AudioQuality
import com.wenking.samoyedmusic.core.model.PlaybackAccess
import com.wenking.samoyedmusic.core.model.RemoteCatalogEntityKind
import com.wenking.samoyedmusic.core.model.RemoteCatalogProvider
import com.wenking.samoyedmusic.core.model.RemoteCatalogRef
import com.wenking.samoyedmusic.core.model.Song
import com.wenking.samoyedmusic.core.remote.KugouBackend
import com.wenking.samoyedmusic.feature.account.auth.SessionGenerationAuthority
import com.wenking.samoyedmusic.feature.download.DownloadAccess
import com.wenking.samoyedmusic.feature.download.DownloadCapabilityResult
import com.wenking.samoyedmusic.feature.download.DownloadQualityCapability
import com.wenking.samoyedmusic.feature.download.DownloadQualityCapabilityRepository
import com.wenking.samoyedmusic.feature.download.DownloadSourceAuthorityScope
import com.wenking.samoyedmusic.feature.download.StandardDownloadAdmissionRepository
import com.wenking.samoyedmusic.feature.download.StandardDownloadAuthorityGeneration
import com.wenking.samoyedmusic.feature.download.StandardDownloadQualityAdmission
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Supported-domain R36 controls retained for R37. The audit-only G RED is retained in handoff evidence, not adopted as a supported production-domain contract. They do not identify the
 * actual Cruel Summer Provider response and do not execute the Compose UI effect.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class R37PickerSafetyRegressionTest {
    @Test
    fun unresolvedCurrentAuthorityReachesProviderVerificationWhileUnavailableDoesNot() = runTest {
        val authority = SessionGenerationAuthority()
        val options = listOf(
            option(AudioQuality.Standard, DownloadAccess.Unresolved),
            option(AudioQuality.HighQuality, DownloadAccess.Unavailable()),
        )
        val verified = mutableListOf<AudioQuality>()
        val batch = verifyStandardDownloadAdmissions(
            song(), options,
            StandardDownloadAdmissionRepository { _, quality ->
                verified += quality
                authorized(quality, 12_345L)
            },
            token(authority), current(authority),
        )
        val rows = standardUpgradeOptions(
            options, emptySet(), admissions = batch.admissions, vipPreparationSupported = true,
        ).associateBy(PlaylistDownloadOption::quality)

        assertEquals(listOf(AudioQuality.Standard), verified)
        assertTrue(rows.getValue(AudioQuality.Standard).enabled)
        assertNull(rows.getValue(AudioQuality.Standard).unavailableReason)
        assertEquals(12_345L, rows.getValue(AudioQuality.Standard).estimatedBytes)
        assertEquals("当前账户无该音质下载权限", rows.getValue(AudioQuality.HighQuality).unavailableReason)
        assertFalse(rows.getValue(AudioQuality.HighQuality).enabled)
        assertNull(rows.getValue(AudioQuality.HighQuality).estimatedBytes)
    }

    @Test
    fun oneDeniedTierDoesNotPoisonOtherExactAdmissions() = runTest {
        val authority = SessionGenerationAuthority()
        val options = listOf(
            option(AudioQuality.Standard, DownloadAccess.Free),
            option(AudioQuality.HighQuality, DownloadAccess.Unavailable()),
            option(AudioQuality.SuperQuality, DownloadAccess.VipRequired),
            option(AudioQuality.HiRes, DownloadAccess.AuthRequired),
        )
        val verified = mutableListOf<AudioQuality>()
        val batch = verifyStandardDownloadAdmissions(
            song(), options,
            StandardDownloadAdmissionRepository { _, quality ->
                verified += quality
                authorized(quality, (quality.ordinal + 1L) * 1_000L)
            }, token(authority), current(authority),
        )
        val rows = standardUpgradeOptions(options, emptySet(), admissions = batch.admissions)
            .associateBy(PlaylistDownloadOption::quality)

        assertEquals(listOf(AudioQuality.Standard, AudioQuality.SuperQuality, AudioQuality.HiRes), verified)
        assertFalse(rows.getValue(AudioQuality.HighQuality).enabled)
        assertEquals("当前账户无该音质下载权限", rows.getValue(AudioQuality.HighQuality).unavailableReason)
        for (quality in verified) {
            assertTrue(rows.getValue(quality).enabled)
            assertNull(rows.getValue(quality).unavailableReason)
            assertEquals((quality.ordinal + 1L) * 1_000L, rows.getValue(quality).estimatedBytes)
        }
    }

    @Test
    fun allFourUnavailableRowsSkipSourcesAndDoNotProveProviderDenial() = runTest {
        val authority = SessionGenerationAuthority()
        val options = AudioQuality.providerRequestable.map { option(it, DownloadAccess.Unavailable()) }
        var sourceReads = 0
        val batch = verifyStandardDownloadAdmissions(
            song(), options,
            StandardDownloadAdmissionRepository { _, _ ->
                sourceReads++
                error("An Unavailable row is not verified as a source candidate")
            }, token(authority), current(authority),
        )
        val rows = standardUpgradeOptions(
            options, emptySet(), admissions = batch.admissions, vipPreparationSupported = true,
        )

        assertEquals(4, rows.size)
        assertEquals(0, sourceReads)
        assertTrue(rows.all { !it.enabled && it.unavailableReason == "当前账户无该音质下载权限" })
        assertTrue(rows.all { it.estimatedBytes == null })
        assertFalse(hasRetryableStandardUnresolved(options, batch.admissions))
        // The injected access values establish the UI condition only; no live
        // authenticated Provider response or real song identity is claimed here.
    }

    @Test
    fun progressiveVerificationPublishesPreferredTierBeforeRemainingTiers() = runTest {
        val authority = SessionGenerationAuthority()
        val options = AudioQuality.providerRequestable.map { option(it, DownloadAccess.Free) }
        val verifyOrder = mutableListOf<AudioQuality>()
        val updates = mutableListOf<StandardDownloadAdmissionBatch>()
        val result = verifyStandardDownloadAdmissionsProgressive(
            song = song(),
            options = options,
            repository = StandardDownloadAdmissionRepository { _, quality ->
                verifyOrder += quality
                authorized(quality, 1_000L + quality.ordinal)
            },
            authorityGeneration = token(authority),
            isAuthorityCurrent = current(authority),
            preferredQuality = AudioQuality.HiRes,
            onUpdate = updates::add,
        )

        assertEquals(AudioQuality.HiRes, verifyOrder.first())
        assertTrue(updates.first().admissions[AudioQuality.HiRes] is StandardDownloadQualityAdmission.Authorized)
        assertEquals(StandardDownloadQualityAdmission.Unresolved, updates.first().admissions[AudioQuality.Standard])
        assertEquals(AudioQuality.providerRequestable.toSet(), result.admissions.keys)
        assertTrue(result.admissions.values.all { it is StandardDownloadQualityAdmission.Authorized })
    }

    @Test
    fun checkingSkeletonShowsFourSelectableButNotConfirmableTiers() {
        val rows = standardCheckingOptions()
        assertEquals(AudioQuality.providerRequestable, rows.map { it.quality })
        assertTrue(rows.all { !it.enabled })
        assertTrue(rows.all { it.unavailableReason?.contains("正在验证") == true })
    }

    @Test
    fun lateSameSessionDenialCannotReplaceFreshRetryAuthorization() = runTest {
        val authority = SessionGenerationAuthority()
        val generation = token(authority)
        val options = listOf(option(AudioQuality.HighQuality, DownloadAccess.VipRequired))
        val releaseOld = CompletableDeferred<Unit>()
        var latestAttempt = 1
        val oldAttempt = latestAttempt
        val old = async {
            verifyStandardDownloadAdmissions(
                song(), options,
                StandardDownloadAdmissionRepository { _, _ ->
                    releaseOld.await()
                    StandardDownloadQualityAdmission.Restricted(DownloadAccess.Unavailable())
                }, generation, current(authority),
            )
        }
        runCurrent()
        latestAttempt++
        val fresh = verifyStandardDownloadAdmissions(
            song(), options,
            StandardDownloadAdmissionRepository { _, quality -> authorized(quality, 32_000L) },
            generation, current(authority),
        )
        var published = publishStandardDownloadAdmissionBatch(null, fresh, generation, current(authority))
        releaseOld.complete(Unit)
        val late = old.await()
        // This is the production publication gate from the Compose effect; the
        // fixture tests the helper schedule, not Compose cancellation/lifecycle.
        if (isCurrentStandardAdmissionAttempt(oldAttempt, latestAttempt)) {
            published = publishStandardDownloadAdmissionBatch(published, late, generation, current(authority))
        }

        assertSame(fresh, published)
        val row = standardUpgradeOptions(options, emptySet(), admissions = published!!.admissions)
            .single { it.quality == AudioQuality.HighQuality }
        assertTrue(row.enabled)
        assertEquals(32_000L, row.estimatedBytes)
    }

    @Test
    fun explicitReloadRequeriesCapabilityAndExactSourceWithoutPreparationApi() = runTest {
        val authority = SessionGenerationAuthority()
        val selectedSong = song()
        val request = PlaylistDownloadRequest(PlaylistDownloadScope.Selection, listOf(selectedSong.id))
        var capabilityReads = 0
        var sourceReads = 0
        val owner = PlaylistDownloadQualityStateOwner(
            DownloadQualityCapabilityRepository {
                capabilityReads++
                DownloadCapabilityResult.Success(listOf(DownloadQualityCapability(
                    quality = AudioQuality.HighQuality,
                    providerRenditionHash = "bbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbb",
                    access = DownloadAccess.VipRequired,
                )))
            }, PlaylistDownloadQualityPolicy.StandardAuthorizedSingle,
        )
        val repository = StandardDownloadAdmissionRepository { _, quality ->
            sourceReads++
            if (sourceReads == 1) StandardDownloadQualityAdmission.Unresolved else authorized(quality, 32_000L)
        }
        suspend fun readBatch(): Pair<List<PlaylistDownloadOption>, StandardDownloadAdmissionBatch> {
            owner.load(request, listOf(selectedSong))
            val options = (owner.state as PlaylistDownloadQualityState.Content).options
            return options to verifyStandardDownloadAdmissions(
                selectedSong, options, repository, token(authority), current(authority),
            )
        }
        val (initialOptions, initial) = readBatch()
        assertTrue(hasRetryableStandardUnresolved(initialOptions, initial.admissions))
        val (freshOptions, fresh) = readBatch()
        val row = standardUpgradeOptions(freshOptions, emptySet(), admissions = fresh.admissions)
            .single { it.quality == AudioQuality.HighQuality }

        assertEquals(2, capabilityReads)
        assertEquals(2, sourceReads)
        assertTrue(row.enabled)
        assertEquals(32_000L, row.estimatedBytes)
        assertFalse(hasRetryableStandardUnresolved(freshOptions, fresh.admissions))
        // No confirmation/coordinator/ledger/operation port is part of these read
        // helpers; this fixture does not instrument the entire running app.
    }

    private fun token(authority: SessionGenerationAuthority) = StandardDownloadAuthorityGeneration(
        KugouBackend.STANDARD, authority.current(),
    )

    private fun current(authority: SessionGenerationAuthority): (StandardDownloadAuthorityGeneration) -> Boolean = {
        it.backend == KugouBackend.STANDARD && authority.isCurrent(it.sessionGeneration)
    }

    private fun option(quality: AudioQuality, access: DownloadAccess) = PlaylistDownloadOption(
        quality = quality,
        label = quality.name,
        estimatedBytes = null,
        requiresPrivilege = access == DownloadAccess.VipRequired,
        downloadAccess = access,
    )

    private fun authorized(quality: AudioQuality, bytes: Long) = StandardDownloadQualityAdmission.Authorized(
        resolvedQuality = quality,
        exactFileSizeBytes = bytes,
        authorityScope = DownloadSourceAuthorityScope.CurrentAccountSession,
    )

    private fun song() = Song(
        id = RemoteCatalogRef(RemoteCatalogProvider.Kugou, RemoteCatalogEntityKind.Song, "855700298").canonicalId(),
        hash = "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa",
        title = "R36 offline fixture",
        artist = "Fixture",
        album = null,
        artworkUrl = null,
        durationMs = 240_000L,
        quality = AudioQuality.Standard,
        playbackAccess = PlaybackAccess.Unresolved,
    )
}
