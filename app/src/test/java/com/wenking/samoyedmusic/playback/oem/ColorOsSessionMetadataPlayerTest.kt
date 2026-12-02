package com.wenking.samoyedmusic.playback.oem

import android.media.MediaMetadata as PlatformMediaMetadata
import android.net.Uri
import android.os.Bundle
import androidx.media3.common.ForwardingPlayer
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.session.MediaController
import androidx.media3.session.MediaSession
import androidx.media3.session.PlatformLyricsMetadataBridge
import java.util.concurrent.TimeUnit
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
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

    @Test fun platformMediaControllerReceivesNonNullExtrasUpdatesAndLineProjectionsWithoutEngineMutation() {
        val context = RuntimeEnvironment.getApplication()
        val engine = ExoPlayer.Builder(context).build()
        var playingFlag = true
        val livePlayer = object : ForwardingPlayer(engine) {
            override fun isPlaying(): Boolean = playingFlag
        }
        val items = listOf("occ-0", "occ-1").mapIndexed { index, mediaId ->
            MediaItem.Builder()
                .setMediaId(mediaId)
                .setUri("asset:///not-opened-$index.wav")
                .setMediaMetadata(
                    MediaMetadata.Builder()
                        .setTitle("Song $index")
                        .setArtist("Artist $index")
                        .build(),
                )
                .build()
        }
        engine.setMediaItems(items, 0, 0L)
        val presentation = ColorOsSessionMetadataPlayer(livePlayer)
        presentation.setTitleProjectionEnabled(false)
        val session = MediaSession.Builder(context, presentation).build()
        presentation.setPlatformMetadataSyncListener { force ->
            val (item, metadata) = presentation.currentPresentedItemAndMetadata() ?: return@setPlatformMetadataSyncListener
            PlatformLyricsMetadataBridge.syncCurrentMetadata(session, item, metadata, force)
        }
        try {
            idleLoopers()
            // 1. Initial publish (null -> json1) reaches Android platform MediaMetadata.
            presentation.updateLyricDocument("occ-0", "{\"lyric\":\"[00:01.00]First\"}")
            awaitCondition {
                readPlatformMediaMetadata(session)?.getString("lyricInfo") == "{\"lyric\":\"[00:01.00]First\"}"
            }
            assertEquals("Song 0", readPlatformMediaMetadata(session)?.getString(PlatformMediaMetadata.METADATA_KEY_TITLE))
            assertEquals("Artist 0", readPlatformMediaMetadata(session)?.getString(PlatformMediaMetadata.METADATA_KEY_ARTIST))

            // 2. Subsequent non-null -> non-null extras change (bypassing MediaMetadata.equals) ALSO reaches platform!
            presentation.updateLyricDocument("occ-0", "{\"lyric\":\"[00:01.00]Updated\"}")
            awaitCondition {
                readPlatformMediaMetadata(session)?.getString("lyricInfo") == "{\"lyric\":\"[00:01.00]Updated\"}"
            }

            // 3. Non-invasive DISPLAY_DESCRIPTION updates current line while preserving song title/artist.
            presentation.updateDescriptionLyricLine("occ-0", "Line via description")
            awaitCondition {
                readPlatformMediaMetadata(session)?.getString(PlatformMediaMetadata.METADATA_KEY_DISPLAY_DESCRIPTION) ==
                    "Line via description"
            }
            assertEquals("Song 0", readPlatformMediaMetadata(session)?.getString(PlatformMediaMetadata.METADATA_KEY_TITLE))
            assertEquals("Artist 0", readPlatformMediaMetadata(session)?.getString(PlatformMediaMetadata.METADATA_KEY_ARTIST))

            // 4. Opt-in title projection activates current lyric immediately and restores on pause or toggle off.
            presentation.updateLyricLine("occ-0", "Projected line")
            assertEquals("Song 0", readPlatformMediaMetadata(session)?.getString(PlatformMediaMetadata.METADATA_KEY_TITLE))

            presentation.setTitleProjectionEnabled(true)
            awaitCondition {
                readPlatformMediaMetadata(session)?.getString(PlatformMediaMetadata.METADATA_KEY_TITLE) == "Projected line"
            }
            assertEquals(
                "Song 0 · Artist 0",
                readPlatformMediaMetadata(session)?.getString(PlatformMediaMetadata.METADATA_KEY_ARTIST),
            )
            assertEquals(
                "Song 0 · Artist 0",
                readPlatformMediaMetadata(session)?.getString(PlatformMediaMetadata.METADATA_KEY_DISPLAY_SUBTITLE),
            )
            assertEquals(
                "{\"lyric\":\"[00:01.00]Updated\"}",
                readPlatformMediaMetadata(session)?.getString("lyricInfo"),
            )

            // Pausing while toggle stays ON restores real song title/artist on platform MediaMetadata.
            playingFlag = false
            presentation.republishCurrentLyricDocument("occ-0")
            awaitCondition {
                readPlatformMediaMetadata(session)?.getString(PlatformMediaMetadata.METADATA_KEY_TITLE) == "Song 0"
            }
            assertEquals("Artist 0", readPlatformMediaMetadata(session)?.getString(PlatformMediaMetadata.METADATA_KEY_ARTIST))

            // Resuming re-projects, and toggling OFF restores immediately even while playing.
            playingFlag = true
            presentation.republishCurrentLyricDocument("occ-0")
            awaitCondition {
                readPlatformMediaMetadata(session)?.getString(PlatformMediaMetadata.METADATA_KEY_TITLE) == "Projected line"
            }
            presentation.setTitleProjectionEnabled(false)
            awaitCondition {
                readPlatformMediaMetadata(session)?.getString(PlatformMediaMetadata.METADATA_KEY_TITLE) == "Song 0"
            }
            assertEquals("Artist 0", readPlatformMediaMetadata(session)?.getString(PlatformMediaMetadata.METADATA_KEY_ARTIST))

            // 5. Track transition & clear keep ExoPlayer item intact and clear stale lyricInfo.
            engine.seekTo(1, 0L)
            presentation.updateLyricDocument("occ-1", "{\"lyric\":\"[00:02.00]Track1\"}")
            awaitCondition {
                readPlatformMediaMetadata(session)?.getString("lyricInfo") == "{\"lyric\":\"[00:02.00]Track1\"}"
            }
            presentation.updateLyricDocument(null, null)
            awaitCondition {
                readPlatformMediaMetadata(session)?.getString("lyricInfo") == null
            }
            assertNull(engine.mediaMetadata.extras?.getString("lyricInfo"))
            assertEquals("occ-1", engine.currentMediaItem?.mediaId)
        } finally {
            session.release()
            engine.release()
        }
    }

    @Test fun descriptionOverlayPreservesTitleArtistAndExtras() {
        val original = MediaMetadata.Builder()
            .setTitle("Song Title")
            .setArtist("Song Artist")
            .setExtras(Bundle().apply { putString("lyricInfo", "{\"ok\":true}") })
            .build()
        val projected = colorOsDescriptionMetadata(original, "Current line")
        assertEquals("Song Title", projected.title)
        assertEquals("Song Artist", projected.artist)
        assertEquals("Current line", projected.description)
        assertEquals("{\"ok\":true}", projected.extras?.getString("lyricInfo"))
    }

    private fun readPlatformMediaMetadata(session: MediaSession): PlatformMediaMetadata? {
        val impl = readField(session, "impl") ?: return null
        val stub = readField(impl, "sessionLegacyStub") ?: return null
        val compat = readField(stub, "sessionCompat") ?: return null
        val compatImpl = readField(compat, "impl") ?: return null
        val metadataCompat = readField(compatImpl, "metadata") ?: return null
        val getMediaMetadataMethod = metadataCompat.javaClass.getMethod("getMediaMetadata")
        return getMediaMetadataMethod.invoke(metadataCompat) as? PlatformMediaMetadata
    }

    private fun readField(target: Any, name: String): Any? {
        var current: Class<*>? = target.javaClass
        while (current != null) {
            val field = runCatching { current.getDeclaredField(name) }.getOrNull()
            if (field != null) {
                field.isAccessible = true
                return field.get(target)
            }
            current = current.superclass
        }
        error("Field '$name' not found on ${target.javaClass.name}")
    }

    private fun idleLoopers() {
        ShadowLooper.getAllLoopers().forEach { looper ->
            runCatching { Shadows.shadowOf(looper).idle() }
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
