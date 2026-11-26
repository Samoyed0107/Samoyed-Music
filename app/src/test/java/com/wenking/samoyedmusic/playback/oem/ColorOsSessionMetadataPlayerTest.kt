package com.wenking.samoyedmusic.playback.oem

import android.net.Uri
import android.os.Bundle
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.session.MediaController
import androidx.media3.session.MediaSession
import java.util.concurrent.TimeUnit
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotSame
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows
import org.robolectric.shadows.ShadowLooper

@RunWith(RobolectricTestRunner::class)
class ColorOsSessionMetadataPlayerTest {
    @Test fun realMediaControllerReadsCurrentOccurrenceDocumentWithoutEngineMutation() {
        val context = RuntimeEnvironment.getApplication()
        val engine = ExoPlayer.Builder(context).build()
        val items = (0..2).map { index ->
            MediaItem.Builder()
                .setMediaId("occ-$index")
                .setUri("asset:///not-opened-$index.wav")
                .setMediaMetadata(MediaMetadata.Builder().setTitle("Track $index").build())
                .build()
        }
        engine.setMediaItems(items, 1, 0L)
        val presentation = ColorOsSessionMetadataPlayer(engine)
        val session = MediaSession.Builder(context, presentation).build()
        var controller: MediaController? = null
        try {
            val future = MediaController.Builder(context, session.token).buildAsync()
            awaitCondition { future.isDone }
            controller = future.get(5, TimeUnit.SECONDS)
            awaitCondition { controller?.currentMediaItem?.mediaId == "occ-1" }
            assertEquals(1, engine.currentMediaItemIndex)
            assertEquals(null, engine.mediaMetadata.extras?.getString("lyricInfo"))

            presentation.updateLyricDocument("occ-1", "session-only-document")
            awaitCondition { controller?.mediaMetadata?.extras?.getString("lyricInfo") == "session-only-document" }
            assertEquals(1, engine.currentMediaItemIndex)
            assertEquals("occ-1", engine.currentMediaItem?.mediaId)
            assertEquals(null, engine.mediaMetadata.extras?.getString("lyricInfo"))

            presentation.updateLyricDocument("occ-0", "stale-other-occurrence")
            awaitCondition { controller?.mediaMetadata?.extras?.getString("lyricInfo") == null }
            assertEquals(1, engine.currentMediaItemIndex)
        } finally {
            controller?.release()
            session.release()
            engine.release()
        }
    }

    private fun awaitCondition(condition: () -> Boolean) {
        val deadlineNanos = System.nanoTime() + TimeUnit.SECONDS.toNanos(5)
        while (!condition()) {
            check(System.nanoTime() < deadlineNanos) { "Timed out waiting for real MediaController metadata" }
            ShadowLooper.getAllLoopers().forEach { looper ->
                runCatching { Shadows.shadowOf(looper).idle() }
            }
            Thread.sleep(5L)
        }
    }

    @Test fun fullDocumentOverlayPreservesOriginalFieldsAndOtherExtras() {
        val originalExtras = Bundle().apply { putString("provider_key", "untouched") }
        val original = MediaMetadata.Builder()
            .setTitle("Track").setArtist("Artist")
            .setExtras(originalExtras).build()

        val projected = colorOsDocumentMetadata(original, "{\"line\":\"one\"}")

        assertEquals("{\"line\":\"one\"}", projected.extras?.getString("lyricInfo"))
        assertEquals("untouched", projected.extras?.getString("provider_key"))
        assertEquals("Track", projected.title)
        assertEquals("Artist", projected.artist)
        assertEquals(null, original.extras?.getString("lyricInfo"))
    }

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
