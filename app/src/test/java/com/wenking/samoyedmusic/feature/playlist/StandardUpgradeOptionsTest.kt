package com.wenking.samoyedmusic.feature.playlist

import com.wenking.samoyedmusic.core.model.AudioQuality
import com.wenking.samoyedmusic.core.model.PlaybackAccess
import com.wenking.samoyedmusic.feature.download.DownloadAccess
import com.wenking.samoyedmusic.feature.download.DownloadQualityCapability
import com.wenking.samoyedmusic.core.model.Song
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class StandardUpgradeOptionsTest {
    private fun advertised(quality: AudioQuality, privilege: Boolean = false) =
        PlaylistDownloadOption(quality, quality.name, null, privilege)

    @Test fun providerPermissionMatrixIsConservative() {
        val song = Song(
            id = "canonical", hash = "aabbcc", title = "Test", artist = "Artist",
            album = null, artworkUrl = null, durationMs = null,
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
    }

    @Test fun existingHqDisablesLowerAndSameButAllowsFreeSq() {
        val choices = standardUpgradeOptions(
            listOf(
                advertised(AudioQuality.Standard),
                advertised(AudioQuality.HighQuality),
                advertised(AudioQuality.SuperQuality),
                advertised(AudioQuality.HiRes, privilege = true),
            ),
            setOf(AudioQuality.HighQuality),
        ).associateBy { it.quality }
        assertFalse(choices.getValue(AudioQuality.Standard).enabled)
        assertFalse(choices.getValue(AudioQuality.HighQuality).enabled)
        assertTrue(choices.getValue(AudioQuality.SuperQuality).enabled)
        assertFalse(choices.getValue(AudioQuality.HiRes).enabled)
    }

    @Test fun requestedHiResFallbackToStandardDoesNotClaimHiResCompleted() {
        val choices = standardUpgradeOptions(
            listOf(advertised(AudioQuality.Standard), advertised(AudioQuality.SuperQuality)),
            setOf(AudioQuality.Standard),
            completedRequestedQualities = setOf(AudioQuality.HiRes),
        ).associateBy { it.quality }
        assertTrue(choices.getValue(AudioQuality.SuperQuality).enabled)
        assertFalse(choices.getValue(AudioQuality.HiRes).enabled)
        assertEquals("该请求曾降级为其他音质，需先管理原完成记录", choices.getValue(AudioQuality.HiRes).unavailableReason)
    }

    @Test fun existingActiveSqTaskCannotBeResubmitted() {
        val choices = standardUpgradeOptions(
            listOf(advertised(AudioQuality.SuperQuality)),
            setOf(AudioQuality.HighQuality),
            activeRequestedQualities = setOf(AudioQuality.SuperQuality),
        )
        assertFalse(choices.single { it.quality == AudioQuality.SuperQuality }.enabled)
    }

    @Test fun highestAdvertisedFreeQualityAlreadyLocalDisablesAllChoices() {
        val choices = standardUpgradeOptions(
            listOf(advertised(AudioQuality.Standard), advertised(AudioQuality.HighQuality)),
            setOf(AudioQuality.HighQuality),
        )
        assertTrue(choices.none { it.enabled })
    }
}
