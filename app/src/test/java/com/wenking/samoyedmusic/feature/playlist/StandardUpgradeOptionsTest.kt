package com.wenking.samoyedmusic.feature.playlist

import com.wenking.samoyedmusic.core.model.AudioQuality
import com.wenking.samoyedmusic.core.model.PlaybackAccess
import com.wenking.samoyedmusic.core.model.Song
import com.wenking.samoyedmusic.feature.download.DownloadAccess
import com.wenking.samoyedmusic.feature.download.DownloadQualityCapability
import com.wenking.samoyedmusic.feature.download.StandardDownloadQualityAdmission
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class StandardUpgradeOptionsTest {
    private fun advertised(
        quality: AudioQuality,
        access: DownloadAccess = DownloadAccess.Free,
    ) = PlaylistDownloadOption(
        quality = quality,
        label = quality.name,
        estimatedBytes = null,
        requiresPrivilege = access == DownloadAccess.VipRequired,
        downloadAccess = access,
    )

    private fun authorized(vararg qualities: AudioQuality) = qualities.associateWith { quality ->
        StandardDownloadQualityAdmission.Authorized(quality, exactFileSizeBytes = null)
    }

    @Test fun providerPermissionMatrixIsConservativeAndDoesNotEstimateFilesize() {
        val song = Song(
            id = "canonical", hash = "aabbcc", title = "Test", artist = "Artist",
            album = null, artworkUrl = null, durationMs = 300_000,
            quality = AudioQuality.Standard, playbackAccess = PlaybackAccess.Free,
        )
        val byId = mapOf(song.id to listOf(
            DownloadQualityCapability(AudioQuality.Standard, "hash-standard", DownloadAccess.Free),
            DownloadQualityCapability(AudioQuality.HighQuality, "hash-hq", DownloadAccess.VipRequired),
            DownloadQualityCapability(AudioQuality.SuperQuality, "hash-sq", DownloadAccess.AuthRequired),
            DownloadQualityCapability(AudioQuality.HiRes, "hash-hires", DownloadAccess.Unavailable()),
        ))
        val choices = playlistDownloadOptions(
            listOf(song), byId, PlaylistDownloadQualityPolicy.StandardAuthorizedSingle,
        ).associateBy { it.quality }

        assertTrue(choices.getValue(AudioQuality.Standard).enabled)
        assertFalse(choices.getValue(AudioQuality.HighQuality).enabled)
        assertFalse(choices.getValue(AudioQuality.SuperQuality).enabled)
        assertFalse(choices.getValue(AudioQuality.HiRes).enabled)
        assertTrue(choices.values.all { it.estimatedBytes == null })
    }

    @Test fun legitimatelyFreeStandardRemainsSelectableAfterExactAdmission() {
        val choices = standardUpgradeOptions(
            advertised = listOf(advertised(AudioQuality.Standard)),
            downloadedResolvedQualities = emptySet(),
            admissions = mapOf(
                AudioQuality.Standard to StandardDownloadQualityAdmission.Authorized(
                    AudioQuality.Standard,
                    exactFileSizeBytes = 12_345L,
                ),
            ),
        ).associateBy { it.quality }

        val standard = choices.getValue(AudioQuality.Standard)
        assertTrue(standard.enabled)
        assertEquals(12_345L, standard.estimatedBytes)
    }

    @Test fun verifiedAccountAuthorizedRestrictedQualityCanBeAdmitted() {
        val choices = standardUpgradeOptions(
            advertised = listOf(advertised(AudioQuality.HighQuality, DownloadAccess.VipRequired)),
            downloadedResolvedQualities = emptySet(),
            admissions = mapOf(
                AudioQuality.HighQuality to StandardDownloadQualityAdmission.Authorized(
                    AudioQuality.HighQuality,
                    exactFileSizeBytes = 98_765L,
                ),
            ),
        ).associateBy { it.quality }

        val hq = choices.getValue(AudioQuality.HighQuality)
        assertTrue(hq.enabled)
        assertEquals(98_765L, hq.estimatedBytes)
    }

    @Test fun vipMarkerAloneDoesNotEnableDownload() {
        val choices = standardUpgradeOptions(
            advertised = listOf(advertised(AudioQuality.HighQuality, DownloadAccess.VipRequired)),
            downloadedResolvedQualities = emptySet(),
            admissions = mapOf(
                AudioQuality.HighQuality to
                    StandardDownloadQualityAdmission.Restricted(DownloadAccess.VipRequired),
            ),
        ).associateBy { it.quality }

        assertFalse(choices.getValue(AudioQuality.HighQuality).enabled)
    }

    @Test fun r32ConfirmedPreparationSelectableOnlyWithSupportedCurrentStandardVip() {
        val hq = advertised(AudioQuality.HighQuality, DownloadAccess.VipRequired)
        val unknown = mapOf(AudioQuality.HighQuality to StandardDownloadQualityAdmission.Unresolved)
        val disabled = standardUpgradeOptions(listOf(hq), emptySet(), admissions = unknown)
        assertFalse(disabled.single { it.quality == AudioQuality.HighQuality }.enabled)
        val enabled = standardUpgradeOptions(
            listOf(hq), emptySet(), admissions = unknown, vipPreparationSupported = true,
        )
        val selected = enabled.single { it.quality == AudioQuality.HighQuality }
        assertTrue(selected.enabled)
        assertTrue(selected.label.contains("会员确认后准备"))
        assertFalse(standardUpgradeOptions(
            listOf(hq), emptySet(), admissions = mapOf(
                AudioQuality.HighQuality to StandardDownloadQualityAdmission.Restricted(
                    DownloadAccess.Unavailable("no entitlement"),
                ),
            ), vipPreparationSupported = true,
        ).single { it.quality == AudioQuality.HighQuality }.enabled)
        assertFalse(standardUpgradeOptions(
            listOf(advertised(AudioQuality.SuperQuality, DownloadAccess.Unresolved)), emptySet(),
            admissions = mapOf(AudioQuality.SuperQuality to StandardDownloadQualityAdmission.Unresolved),
            vipPreparationSupported = true,
        ).single { it.quality == AudioQuality.SuperQuality }.enabled)
    }

    @Test fun deniedLoggedOutAndUnresolvedAuthorityRemainDisabled() {
        val choices = standardUpgradeOptions(
            advertised = listOf(
                advertised(AudioQuality.Standard, DownloadAccess.AuthRequired),
                advertised(AudioQuality.HighQuality, DownloadAccess.VipRequired),
                advertised(AudioQuality.SuperQuality, DownloadAccess.Unresolved),
            ),
            downloadedResolvedQualities = emptySet(),
            admissions = mapOf(
                AudioQuality.Standard to
                    StandardDownloadQualityAdmission.Restricted(DownloadAccess.AuthRequired),
                AudioQuality.HighQuality to
                    StandardDownloadQualityAdmission.Restricted(DownloadAccess.Unavailable("denied")),
                AudioQuality.SuperQuality to StandardDownloadQualityAdmission.Unresolved,
            ),
        ).associateBy { it.quality }

        assertFalse(choices.getValue(AudioQuality.Standard).enabled)
        assertFalse(choices.getValue(AudioQuality.HighQuality).enabled)
        assertFalse(choices.getValue(AudioQuality.SuperQuality).enabled)
    }

    @Test fun invalidOrUnresolvedSourceNeverPublishesFilesizeOrConfirmedAbsenceMessage() {
        val advertised = advertised(AudioQuality.Standard).copy(estimatedBytes = 9_999L)
        val unresolved = standardUpgradeOptions(
            advertised = listOf(advertised),
            downloadedResolvedQualities = emptySet(),
            admissions = mapOf(AudioQuality.Standard to StandardDownloadQualityAdmission.Unresolved),
        ).single { it.quality == AudioQuality.Standard }
        val missing = standardUpgradeOptions(
            advertised = listOf(advertised),
            downloadedResolvedQualities = emptySet(),
            admissions = mapOf(AudioQuality.Standard to StandardDownloadQualityAdmission.SourceMissing),
        ).single { it.quality == AudioQuality.Standard }

        assertFalse(unresolved.enabled)
        assertNull(unresolved.estimatedBytes)
        assertFalse(unresolved.unavailableReason == missing.unavailableReason)
    }

    @Test fun sqOnlyEvidenceNeverManufacturesHiResAvailabilityOrFilesize() {
        val choices = standardUpgradeOptions(
            advertised = listOf(
                advertised(AudioQuality.SuperQuality),
                PlaylistDownloadOption(
                    AudioQuality.HiRes,
                    AudioQuality.HiRes.name,
                    null,
                    requiresPrivilege = false,
                    enabled = false,
                    downloadAccess = null,
                ),
            ),
            downloadedResolvedQualities = emptySet(),
            admissions = mapOf(
                AudioQuality.SuperQuality to
                    StandardDownloadQualityAdmission.Authorized(AudioQuality.SuperQuality, 77_777L),
                AudioQuality.HiRes to StandardDownloadQualityAdmission.NotAdvertised,
            ),
        ).associateBy { it.quality }

        assertTrue(choices.getValue(AudioQuality.SuperQuality).enabled)
        assertEquals(77_777L, choices.getValue(AudioQuality.SuperQuality).estimatedBytes)
        assertFalse(choices.getValue(AudioQuality.HiRes).enabled)
        assertNull(choices.getValue(AudioQuality.HiRes).estimatedBytes)
    }

    @Test fun existingHqDisablesLowerAndSameButAllowsAuthorizedSq() {
        val choices = standardUpgradeOptions(
            advertised = listOf(
                advertised(AudioQuality.Standard),
                advertised(AudioQuality.HighQuality),
                advertised(AudioQuality.SuperQuality),
                advertised(AudioQuality.HiRes, DownloadAccess.VipRequired),
            ),
            downloadedResolvedQualities = setOf(AudioQuality.HighQuality),
            admissions = authorized(
                AudioQuality.Standard,
                AudioQuality.HighQuality,
                AudioQuality.SuperQuality,
            ) + mapOf(
                AudioQuality.HiRes to
                    StandardDownloadQualityAdmission.Restricted(DownloadAccess.VipRequired),
            ),
        ).associateBy { it.quality }

        assertFalse(choices.getValue(AudioQuality.Standard).enabled)
        assertFalse(choices.getValue(AudioQuality.HighQuality).enabled)
        assertTrue(choices.getValue(AudioQuality.SuperQuality).enabled)
        assertFalse(choices.getValue(AudioQuality.HiRes).enabled)
    }

    @Test fun requestedHiResFallbackToStandardDoesNotClaimHiResCompleted() {
        val choices = standardUpgradeOptions(
            advertised = listOf(advertised(AudioQuality.Standard), advertised(AudioQuality.SuperQuality)),
            downloadedResolvedQualities = setOf(AudioQuality.Standard),
            completedRequestedQualities = setOf(AudioQuality.HiRes),
            admissions = authorized(AudioQuality.Standard, AudioQuality.SuperQuality) + mapOf(
                AudioQuality.HiRes to StandardDownloadQualityAdmission.Fallback(AudioQuality.Standard),
            ),
        ).associateBy { it.quality }

        assertTrue(choices.getValue(AudioQuality.SuperQuality).enabled)
        assertFalse(choices.getValue(AudioQuality.HiRes).enabled)
        assertEquals(
            "该请求曾降级为其他音质，需先管理原完成记录",
            choices.getValue(AudioQuality.HiRes).unavailableReason,
        )
    }

    @Test fun existingActiveSqTaskCannotBeResubmitted() {
        val choices = standardUpgradeOptions(
            advertised = listOf(advertised(AudioQuality.SuperQuality)),
            downloadedResolvedQualities = setOf(AudioQuality.HighQuality),
            activeRequestedQualities = setOf(AudioQuality.SuperQuality),
            admissions = authorized(AudioQuality.SuperQuality),
        )
        assertFalse(choices.single { it.quality == AudioQuality.SuperQuality }.enabled)
    }

    @Test fun highestAdvertisedFreeQualityAlreadyLocalDisablesAllChoices() {
        val choices = standardUpgradeOptions(
            advertised = listOf(advertised(AudioQuality.Standard), advertised(AudioQuality.HighQuality)),
            downloadedResolvedQualities = setOf(AudioQuality.HighQuality),
            admissions = authorized(AudioQuality.Standard, AudioQuality.HighQuality),
        )
        assertTrue(choices.none { it.enabled })
    }
}
