package com.wenking.samoyedmusic.feature.player

import com.wenking.samoyedmusic.core.model.AudioQuality
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class PlayerQualityContractTest {
    @Test
    fun unknownSuppressesBadgeButHasNeutralMandatoryLabel() {
        assertNull(playerQualityBadgeLabel(AudioQuality.Unknown))
        assertEquals("未知", AudioQuality.Unknown.playerQualityLabel())
        assertEquals("HQ", playerQualityBadgeLabel(AudioQuality.HighQuality))
        assertEquals("SQ", playerQualityBadgeLabel(AudioQuality.SuperQuality))
        assertEquals("Hi-Res", playerQualityBadgeLabel(AudioQuality.HiRes))
    }
}
