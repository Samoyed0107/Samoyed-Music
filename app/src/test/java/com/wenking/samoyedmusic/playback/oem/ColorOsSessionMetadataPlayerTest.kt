package com.wenking.samoyedmusic.playback.oem

import android.net.Uri
import android.os.Bundle
import androidx.media3.common.MediaMetadata
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotSame
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class ColorOsSessionMetadataPlayerTest {
    @Test fun lyricOverlayChangesOnlyPresentationFields() {
        val originalExtras = Bundle().apply { putString("lyricInfo", "{\"song\":\"identity\"}") }
        val metadata = MediaMetadata.Builder()
            .setTitle("Original song")
            .setArtist("Original artist")
            .setAlbumTitle("Original album")
            .setDurationMs(120_000)
            .setArtworkUri(Uri.parse("https://example.com/cover.jpg"))
            .setExtras(originalExtras)
            .build()

        val projected = colorOsLyricMetadata(metadata, "Current lyric")

        assertNotSame(metadata, projected)
        assertEquals("Current lyric", projected.title)
        assertEquals("Current lyric", projected.displayTitle)
        assertEquals("Original song · Original artist", projected.artist)
        assertEquals("Original song · Original artist", projected.subtitle)
        assertEquals(metadata.albumTitle, projected.albumTitle)
        assertEquals(metadata.durationMs, projected.durationMs)
        assertEquals(metadata.artworkUri, projected.artworkUri)
        assertEquals(metadata.extras?.getString("lyricInfo"), projected.extras?.getString("lyricInfo"))
        assertEquals("Original song", metadata.title)
        assertEquals("Original artist", metadata.artist)
    }

    @Test fun lyricOverlayDoesNotInventMissingSongIdentity() {
        val projected = colorOsLyricMetadata(
            MediaMetadata.Builder().setTitle("Solo").build(),
            "Lyric",
        )
        assertEquals("Lyric", projected.title)
        assertEquals("Solo", projected.artist)
    }
}
