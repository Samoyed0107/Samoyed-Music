package com.wenking.samoyedmusic.core.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AudioQualityContractTest {
    @Test
    fun unknownIsDistinctAndExistingProviderTierOrderRemainsStable() {
        assertEquals(
            listOf(
                AudioQuality.Standard,
                AudioQuality.HighQuality,
                AudioQuality.SuperQuality,
                AudioQuality.HiRes,
            ),
            AudioQuality.providerRequestable,
        )
        assertEquals(0, AudioQuality.Standard.ordinal)
        assertEquals(1, AudioQuality.HighQuality.ordinal)
        assertEquals(2, AudioQuality.SuperQuality.ordinal)
        assertEquals(3, AudioQuality.HiRes.ordinal)
        assertEquals(4, AudioQuality.Unknown.ordinal)
        assertEquals(
            listOf("Standard", "HighQuality", "SuperQuality", "HiRes", "Unknown"),
            AudioQuality.entries.map(AudioQuality::name),
        )
        assertFalse(AudioQuality.Unknown.isProviderRequestable)
        assertTrue(AudioQuality.providerRequestable.all(AudioQuality::isProviderRequestable))
    }

    @Test
    fun localSongCanCarryUnknownWithoutInventingProviderMetadata() {
        val song = Song(
            id = "local_mediastore_v1_external_primary_7",
            hash = null,
            title = "Local file",
            artist = "Unknown artist",
            album = null,
            artworkUrl = null,
            durationMs = 120_000L,
            quality = AudioQuality.Unknown,
            playbackAccess = PlaybackAccess.Free,
        )

        assertEquals(AudioQuality.Unknown, song.quality)
        assertEquals(null, song.hash)
    }
}
