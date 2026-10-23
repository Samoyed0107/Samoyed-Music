package com.wenking.samoyedmusic.playback

import com.wenking.samoyedmusic.core.model.AudioQuality
import com.wenking.samoyedmusic.core.remote.KugouBackend
import com.wenking.samoyedmusic.core.remote.KugouBackendProvenance
import org.junit.Assert.assertEquals
import org.junit.Test

class LiteQualityNegotiationTest {
    @Test
    fun allFourPreferencesReachTheUnifiedKnownLiteResolver() {
        val lite = KugouBackendProvenance.Known(KugouBackend.LITE)
        listOf(AudioQuality.Standard, AudioQuality.HighQuality, AudioQuality.SuperQuality, AudioQuality.HiRes)
            .forEach { preferred ->
                assertEquals(preferred, negotiatePlaybackQuality(preferred, lite))
            }
    }

    @Test
    fun standardAndUnknownBackendPreserveEveryQuality() {
        val standard = KugouBackendProvenance.Known(KugouBackend.STANDARD)
        listOf(AudioQuality.Standard, AudioQuality.HighQuality, AudioQuality.SuperQuality, AudioQuality.HiRes)
            .forEach { preferred ->
                assertEquals(preferred, negotiatePlaybackQuality(preferred, standard))
                assertEquals(preferred, negotiatePlaybackQuality(preferred, KugouBackendProvenance.UnknownLegacy))
                assertEquals(preferred, negotiatePlaybackQuality(preferred, null))
            }
    }
}
