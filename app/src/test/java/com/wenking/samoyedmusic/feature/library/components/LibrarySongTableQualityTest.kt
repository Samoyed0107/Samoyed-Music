package com.wenking.samoyedmusic.feature.library.components

import com.wenking.samoyedmusic.core.model.AudioQuality
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class LibrarySongTableQualityTest {
    @Test
    fun unknownSuppressesOptionalQualityBadge() {
        assertNull(libraryQualityBadgeLabel(AudioQuality.Unknown))
        assertNull(libraryQualityBadgeLabel(AudioQuality.Standard, showStandard = false))
        assertEquals("标准", libraryQualityBadgeLabel(AudioQuality.Standard))
        assertEquals("HQ", libraryQualityBadgeLabel(AudioQuality.HighQuality))
        assertEquals("SQ", libraryQualityBadgeLabel(AudioQuality.SuperQuality))
        assertEquals("Hi-Res", libraryQualityBadgeLabel(AudioQuality.HiRes))
    }
}
