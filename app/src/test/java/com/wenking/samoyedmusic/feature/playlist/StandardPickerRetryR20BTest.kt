package com.wenking.samoyedmusic.feature.playlist

import com.wenking.samoyedmusic.core.model.AudioQuality
import com.wenking.samoyedmusic.feature.download.DownloadAccess
import com.wenking.samoyedmusic.feature.download.StandardDownloadQualityAdmission
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class StandardPickerRetryR20BTest {
    private fun option(quality: AudioQuality, access: DownloadAccess) = PlaylistDownloadOption(
        quality = quality,
        label = quality.name,
        estimatedBytes = null,
        requiresPrivilege = access == DownloadAccess.VipRequired,
        downloadAccess = access,
    )

    @Test fun contentUnresolvedOffersRetryWithoutEnablingVip() {
        val options = listOf(option(AudioQuality.HighQuality, DownloadAccess.VipRequired))
        val unresolved = mapOf(AudioQuality.HighQuality to StandardDownloadQualityAdmission.Unresolved)
        assertTrue(hasRetryableStandardUnresolved(options, unresolved))
        assertFalse(standardUpgradeOptions(options, emptySet(), admissions = unresolved)
            .first { it.quality == AudioQuality.HighQuality }.enabled)
    }

    @Test fun recoveredExactAdmissionUsesFreshSize() {
        val options = listOf(option(AudioQuality.HighQuality, DownloadAccess.VipRequired))
        val recovered = mapOf(AudioQuality.HighQuality to
            StandardDownloadQualityAdmission.Authorized(AudioQuality.HighQuality, exactFileSizeBytes = 98765L))
        assertFalse(hasRetryableStandardUnresolved(options, recovered))
        val row = standardUpgradeOptions(options, emptySet(), admissions = recovered)
            .first { it.quality == AudioQuality.HighQuality }
        assertTrue(row.enabled)
        assertEquals(98765L, row.estimatedBytes)
    }

    @Test fun failedRetryRemainsDisabledAndSourceMissingDoesNotOfferRetry() {
        val options = listOf(option(AudioQuality.HighQuality, DownloadAccess.VipRequired))
        val unresolved = mapOf(AudioQuality.HighQuality to StandardDownloadQualityAdmission.Unresolved)
        val row = standardUpgradeOptions(options, emptySet(), admissions = unresolved)
            .first { it.quality == AudioQuality.HighQuality }
        assertFalse(row.enabled)
        assertNull(row.estimatedBytes)
        assertFalse(hasRetryableStandardUnresolved(options,
            mapOf(AudioQuality.HighQuality to StandardDownloadQualityAdmission.SourceMissing)))
    }

    @Test fun oldAttemptCannotPublishAfterRetry() {
        assertTrue(isCurrentStandardAdmissionAttempt(attempt = 2, latestAttempt = 2))
        assertFalse(isCurrentStandardAdmissionAttempt(attempt = 1, latestAttempt = 2))
    }

    @Test fun purchaseRestrictedRowAndAbsentRenditionStayRestricted() {
        val options = listOf(
            option(AudioQuality.Standard, DownloadAccess.Unavailable("需单独购买")),
            option(AudioQuality.HighQuality, DownloadAccess.VipRequired),
        )
        val admissions = mapOf(
            AudioQuality.Standard to StandardDownloadQualityAdmission.Restricted(DownloadAccess.Unavailable("需单独购买")),
            AudioQuality.HighQuality to StandardDownloadQualityAdmission.Unresolved,
        )
        assertTrue(hasRetryableStandardUnresolved(options, admissions))
        val rows = standardUpgradeOptions(options, emptySet(), admissions = admissions).associateBy { it.quality }
        assertFalse(rows.getValue(AudioQuality.Standard).enabled)
        assertTrue(rows.getValue(AudioQuality.Standard).unavailableReason!!.contains("单独购买"))
        assertFalse(rows.getValue(AudioQuality.HiRes).enabled)
        assertNull(rows.getValue(AudioQuality.HiRes).estimatedBytes)
    }
}
