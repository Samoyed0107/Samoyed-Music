package com.wenking.samoyedmusic.feature.playlist

import com.wenking.samoyedmusic.core.model.AudioQuality
import com.wenking.samoyedmusic.feature.download.DownloadAccess
import com.wenking.samoyedmusic.feature.download.DownloadQualityDurableState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LiteDurableQualityOptionsTest {
    @Test
    fun completedLiteQualityIsMarkedAndDisabledWhileOtherEligibleTierRemainsSelectable() {
        val options = listOf(
            option(AudioQuality.Standard, DownloadAccess.Free),
            option(AudioQuality.HighQuality, DownloadAccess.VipRequired),
            option(AudioQuality.SuperQuality, DownloadAccess.Unavailable("no entitlement"), enabled = false),
        )

        val projected = liteDurableQualityOptions(
            options,
            DownloadQualityDurableState(
                completedResolvedQualities = setOf(AudioQuality.Standard),
                completedRequestedQualities = setOf(AudioQuality.Standard),
            ),
        )

        assertFalse(projected.single { it.quality == AudioQuality.Standard }.enabled)
        assertEquals("该音质已下载", projected.single { it.quality == AudioQuality.Standard }.unavailableReason)
        assertTrue(projected.single { it.quality == AudioQuality.HighQuality }.enabled)
        assertFalse(projected.single { it.quality == AudioQuality.SuperQuality }.enabled)
        assertEquals("no entitlement", projected.single { it.quality == AudioQuality.SuperQuality }.unavailableReason)
    }

    @Test
    fun activeAndCompletedRemainDistinct() {
        val projected = liteDurableQualityOptions(
            listOf(option(AudioQuality.Standard, DownloadAccess.Free), option(AudioQuality.HighQuality, DownloadAccess.Free)),
            DownloadQualityDurableState(
                completedRequestedQualities = setOf(AudioQuality.Standard),
                activeRequestedQualities = setOf(AudioQuality.HighQuality),
            ),
        )

        assertEquals("该音质已下载", projected[0].unavailableReason)
        assertTrue(projected[1].unavailableReason!!.contains("进行中"))
        assertTrue(projected.none { it.enabled })
    }

    private fun option(
        quality: AudioQuality,
        access: DownloadAccess,
        enabled: Boolean = true,
    ) = PlaylistDownloadOption(
        quality = quality,
        label = playlistDownloadQualityLabel(quality),
        estimatedBytes = null,
        requiresPrivilege = access == DownloadAccess.VipRequired,
        enabled = enabled,
        unavailableReason = (access as? DownloadAccess.Unavailable)?.reason,
        downloadAccess = access,
    )
}
