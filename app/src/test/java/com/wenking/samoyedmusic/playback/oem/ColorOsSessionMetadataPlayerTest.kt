package com.wenking.samoyedmusic.playback.oem

import android.graphics.Bitmap
import android.media.MediaMetadata as PlatformMediaMetadata
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import androidx.media3.common.ForwardingPlayer
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.util.BitmapLoader
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.session.MediaController
import androidx.media3.session.MediaSession
import androidx.media3.session.PlatformLyricsMetadataBridge
import com.google.common.util.concurrent.ListenableFuture
import com.google.common.util.concurrent.SettableFuture
import java.util.concurrent.TimeUnit
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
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

            // 4. Opt-in title projection activates current lyric immediately, clears lyricInfo, and restores on pause or toggle off.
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
            assertNull(readPlatformMediaMetadata(session)?.getString("lyricInfo"))
            assertEquals(false, readPlatformMediaMetadata(session)?.containsKey("lyricInfo"))

            // Pausing while toggle stays ON restores real song title/artist on platform MediaMetadata without lyricInfo.
            playingFlag = false
            presentation.republishCurrentLyricDocument("occ-0")
            awaitCondition {
                readPlatformMediaMetadata(session)?.getString(PlatformMediaMetadata.METADATA_KEY_TITLE) == "Song 0"
            }
            assertEquals("Artist 0", readPlatformMediaMetadata(session)?.getString(PlatformMediaMetadata.METADATA_KEY_ARTIST))
            assertEquals(false, readPlatformMediaMetadata(session)?.containsKey("lyricInfo"))

            // Resuming re-projects without lyricInfo, and toggling OFF restores cached lyricInfo immediately.
            playingFlag = true
            presentation.republishCurrentLyricDocument("occ-0")
            awaitCondition {
                readPlatformMediaMetadata(session)?.getString(PlatformMediaMetadata.METADATA_KEY_TITLE) == "Projected line"
            }
            assertEquals(
                "Song 0 · Artist 0",
                readPlatformMediaMetadata(session)?.getString(PlatformMediaMetadata.METADATA_KEY_ARTIST),
            )
            assertEquals(false, readPlatformMediaMetadata(session)?.containsKey("lyricInfo"))
            presentation.setTitleProjectionEnabled(false)
            awaitCondition {
                readPlatformMediaMetadata(session)?.getString(PlatformMediaMetadata.METADATA_KEY_TITLE) == "Song 0"
            }
            assertEquals("Artist 0", readPlatformMediaMetadata(session)?.getString(PlatformMediaMetadata.METADATA_KEY_ARTIST))
            assertEquals(
                "{\"lyric\":\"[00:01.00]Updated\"}",
                readPlatformMediaMetadata(session)?.getString("lyricInfo"),
            )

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

    @Test fun titleProjectionIntroInterludeAndPauseNeverPublishLyricInfoWhilePreservingCache() {
        withPlatformSession(
            items = songItems(Triple("occ-0", "Song 0", "Artist 0")),
            initialTitleProjectionEnabled = true,
        ) { _, presentation, session, setPlaying ->
            // Intro (playing, no lyric line yet) with cached document: no lyricInfo, real title/artist.
            presentation.updateLyricDocument("occ-0", "{\"lyric\":\"[00:01.00]Cached\"}")
            presentation.republishCurrentLyricDocument("occ-0")
            idleLoopers()
            assertEquals("Song 0", readPlatformMediaMetadata(session)?.getString(PlatformMediaMetadata.METADATA_KEY_TITLE))
            assertEquals("Artist 0", readPlatformMediaMetadata(session)?.getString(PlatformMediaMetadata.METADATA_KEY_ARTIST))
            assertEquals(false, readPlatformMediaMetadata(session)?.containsKey("lyricInfo"))
            assertNull(readPlatformMediaMetadata(session)?.getString("lyricInfo"))

            // Playing with lyric line: title projection active, still no lyricInfo.
            presentation.updateLyricLine("occ-0", "Line 1")
            awaitCondition {
                readPlatformMediaMetadata(session)?.getString(PlatformMediaMetadata.METADATA_KEY_TITLE) == "Line 1"
            }
            assertEquals("Song 0 · Artist 0", readPlatformMediaMetadata(session)?.getString(PlatformMediaMetadata.METADATA_KEY_ARTIST))
            assertEquals(false, readPlatformMediaMetadata(session)?.containsKey("lyricInfo"))
            assertNull(readPlatformMediaMetadata(session)?.getString("lyricInfo"))

            // Interlude (line cleared to null): real title/artist restored, still no lyricInfo.
            presentation.updateLyricLine("occ-0", null)
            awaitCondition {
                readPlatformMediaMetadata(session)?.getString(PlatformMediaMetadata.METADATA_KEY_TITLE) == "Song 0"
            }
            assertEquals("Artist 0", readPlatformMediaMetadata(session)?.getString(PlatformMediaMetadata.METADATA_KEY_ARTIST))
            assertEquals(false, readPlatformMediaMetadata(session)?.containsKey("lyricInfo"))
            assertNull(readPlatformMediaMetadata(session)?.getString("lyricInfo"))

            // Pause while line is present: real title/artist restored, still no lyricInfo.
            presentation.updateLyricLine("occ-0", "Line 2")
            awaitCondition {
                readPlatformMediaMetadata(session)?.getString(PlatformMediaMetadata.METADATA_KEY_TITLE) == "Line 2"
            }
            assertEquals(false, readPlatformMediaMetadata(session)?.containsKey("lyricInfo"))
            setPlaying(false)
            presentation.republishCurrentLyricDocument("occ-0")
            awaitCondition {
                readPlatformMediaMetadata(session)?.getString(PlatformMediaMetadata.METADATA_KEY_TITLE) == "Song 0"
            }
            assertEquals("Artist 0", readPlatformMediaMetadata(session)?.getString(PlatformMediaMetadata.METADATA_KEY_ARTIST))
            assertEquals(false, readPlatformMediaMetadata(session)?.containsKey("lyricInfo"))
            assertNull(readPlatformMediaMetadata(session)?.getString("lyricInfo"))

            // Rapid toggles (true -> false -> true -> false): final mode wins and restores cached document without refetch.
            setPlaying(true)
            presentation.setTitleProjectionEnabled(false)
            presentation.setTitleProjectionEnabled(true)
            presentation.setTitleProjectionEnabled(false)
            awaitCondition {
                readPlatformMediaMetadata(session)?.getString("lyricInfo") == "{\"lyric\":\"[00:01.00]Cached\"}"
            }
            assertEquals("Song 0", readPlatformMediaMetadata(session)?.getString(PlatformMediaMetadata.METADATA_KEY_TITLE))
            assertEquals("Artist 0", readPlatformMediaMetadata(session)?.getString(PlatformMediaMetadata.METADATA_KEY_ARTIST))
        }
    }

    @Test fun titleProjectionStripsExistingBaseExtrasLyricInfoWhilePreservingOtherExtras() {
        val baseExtras = Bundle().apply {
            putString("lyricInfo", "{\"stale\":1}")
            putString("provider_key", "keep-me")
        }
        withPlatformSession(
            items = songItems(Triple("occ-0", "Song 0", "Artist 0"), extras = baseExtras),
            initialTitleProjectionEnabled = true,
        ) { engine, presentation, session, setPlaying ->
            // Playing with projected lyric line: base lyricInfo stripped, provider_key preserved, engine untouched.
            presentation.updateLyricLine("occ-0", "Projected line")
            awaitCondition {
                readPlatformMediaMetadata(session)?.getString(PlatformMediaMetadata.METADATA_KEY_TITLE) == "Projected line"
            }
            val presentedPlaying = presentation.currentPresentedItemAndMetadata()?.second
            assertEquals(false, presentedPlaying?.extras?.containsKey("lyricInfo"))
            assertEquals("keep-me", presentedPlaying?.extras?.getString("provider_key"))
            val platformPlaying = readPlatformMediaMetadata(session)
            assertEquals(false, platformPlaying?.containsKey("lyricInfo"))
            assertNull(platformPlaying?.getString("lyricInfo"))
            assertEquals("keep-me", platformPlaying?.getString("provider_key"))
            assertEquals("{\"stale\":1}", engine.mediaMetadata.extras?.getString("lyricInfo"))
            assertEquals("keep-me", engine.mediaMetadata.extras?.getString("provider_key"))

            // Paused with no active lyric line under titleProjectionEnabled = true: still stripped, provider_key kept.
            setPlaying(false)
            presentation.updateLyricLine("occ-0", null)
            awaitCondition {
                readPlatformMediaMetadata(session)?.getString(PlatformMediaMetadata.METADATA_KEY_TITLE) == "Song 0"
            }
            val presentedPaused = presentation.currentPresentedItemAndMetadata()?.second
            assertEquals(false, presentedPaused?.extras?.containsKey("lyricInfo"))
            assertEquals("keep-me", presentedPaused?.extras?.getString("provider_key"))
            val platformPaused = readPlatformMediaMetadata(session)
            assertEquals(false, platformPaused?.containsKey("lyricInfo"))
            assertNull(platformPaused?.getString("lyricInfo"))
            assertEquals("keep-me", platformPaused?.getString("provider_key"))
            assertEquals("{\"stale\":1}", engine.mediaMetadata.extras?.getString("lyricInfo"))

            // Toggling OFF exposes base lyricInfo (or cached doc) again and preserves provider_key.
            presentation.setTitleProjectionEnabled(false)
            awaitCondition {
                readPlatformMediaMetadata(session)?.getString("lyricInfo") == "{\"stale\":1}"
            }
            assertEquals("keep-me", readPlatformMediaMetadata(session)?.getString("provider_key"))
            assertEquals(
                "keep-me",
                presentation.currentPresentedItemAndMetadata()?.second?.extras?.getString("provider_key"),
            )
        }

        // Stripping the sole extra yields null extras instead of an empty bundle.
        val onlyLyricExtra = MediaMetadata.Builder()
            .setTitle("Solo")
            .setExtras(Bundle().apply { putString("lyricInfo", "{\"sole\":true}") })
            .build()
        val stripped = colorOsStripLyricDocumentMetadata(onlyLyricExtra)
        assertNull(stripped.extras)
        assertEquals("{\"sole\":true}", onlyLyricExtra.extras?.getString("lyricInfo"))
    }

    @Test fun delayedReapplyAndAsyncArtworkCallbackRespectLatestModeOnPlatformMetadata() {
        val prevCoverUri = Uri.parse("https://example.com/cover-prev.png")
        val coverUri = Uri.parse("https://example.com/cover.png")
        val staleBitmap = Bitmap.createBitmap(2, 2, Bitmap.Config.ARGB_8888).apply { eraseColor(0xFF112233.toInt()) }
        val expectedBitmap = Bitmap.createBitmap(4, 4, Bitmap.Config.ARGB_8888).apply { eraseColor(0xFF778899.toInt()) }

        // Case 1: false -> true while async artwork loads + 800ms delayed republishCurrentLyricDocument.
        val case1Futures = mutableListOf<SettableFuture<Bitmap>>()
        withPlatformSession(
            items = listOf(
                songItem("occ-prev", "Prev", "Prev Artist", index = 0, artworkUri = prevCoverUri),
                songItem("occ-0", "Song 0", "Artist 0", index = 1, artworkUri = coverUri),
            ),
            initialTitleProjectionEnabled = false,
            bitmapLoader = fakeBitmapLoader(case1Futures),
        ) { engine, presentation, session, _ ->
            engine.seekTo(1, 0L)
            awaitCondition {
                readPlatformMediaMetadata(session)?.getString(PlatformMediaMetadata.METADATA_KEY_TITLE) == "Song 0"
            }
            presentation.updateLyricLine("occ-0", "Projected line")
            presentation.updateLyricDocument("occ-0", "{\"lyric\":\"[00:01.00]Doc0\"}")
            awaitCondition {
                readPlatformMediaMetadata(session)?.getString("lyricInfo") == "{\"lyric\":\"[00:01.00]Doc0\"}"
            }
            assertEquals(2, case1Futures.size)

            // Switch to title projection before artwork completes, then fire 800ms delayed republish.
            presentation.setTitleProjectionEnabled(true)
            Handler(Looper.getMainLooper()).postDelayed(
                { presentation.republishCurrentLyricDocument("occ-0") },
                800L,
            )
            Shadows.shadowOf(Looper.getMainLooper()).idleFor(800L, TimeUnit.MILLISECONDS)
            idleLoopers()

            // Completing stale earlier future must NOT revert mode, publish lyricInfo, or set stale bitmap.
            case1Futures[0].set(staleBitmap)
            idleLoopers()
            assertEquals("Projected line", readPlatformMediaMetadata(session)?.getString(PlatformMediaMetadata.METADATA_KEY_TITLE))
            assertEquals(false, readPlatformMediaMetadata(session)?.containsKey("lyricInfo"))
            assertNull(readPlatformBitmap(readPlatformMediaMetadata(session)))

            // Completing current track's artwork future fires PlatformLyricsMetadataBridge in latest true mode.
            case1Futures[1].set(expectedBitmap)
            idleLoopers()

            val platformMeta = readPlatformMediaMetadata(session)
            assertNotNull(platformMeta)
            assertEquals("Projected line", platformMeta?.getString(PlatformMediaMetadata.METADATA_KEY_TITLE))
            assertEquals("Song 0 · Artist 0", platformMeta?.getString(PlatformMediaMetadata.METADATA_KEY_ARTIST))
            assertEquals(false, platformMeta?.containsKey("lyricInfo"))
            assertNull(platformMeta?.getString("lyricInfo"))
            val deliveredBitmap = readPlatformBitmap(platformMeta)
            assertNotNull(deliveredBitmap)
            assertTrue(expectedBitmap.sameAs(deliveredBitmap))
            assertNotNull(platformMeta?.getBitmap(PlatformMediaMetadata.METADATA_KEY_DISPLAY_ICON))
            assertNotNull(platformMeta?.getBitmap(PlatformMediaMetadata.METADATA_KEY_ALBUM_ART))
        }

        // Case 2: true -> false while async artwork loads restores song title + cached lyricInfo alongside bitmap.
        val case2Futures = mutableListOf<SettableFuture<Bitmap>>()
        withPlatformSession(
            items = listOf(
                songItem("occ-prev", "Prev", "Prev Artist", index = 0, artworkUri = prevCoverUri),
                songItem("occ-0", "Song 0", "Artist 0", index = 1, artworkUri = coverUri),
            ),
            initialTitleProjectionEnabled = true,
            bitmapLoader = fakeBitmapLoader(case2Futures),
        ) { engine, presentation, session, _ ->
            engine.seekTo(1, 0L)
            awaitCondition {
                readPlatformMediaMetadata(session)?.getString(PlatformMediaMetadata.METADATA_KEY_TITLE) == "Song 0"
            }
            presentation.updateLyricDocument("occ-0", "{\"lyric\":\"[00:01.00]Cached0\"}")
            presentation.updateLyricLine("occ-0", "Projected line")
            awaitCondition {
                readPlatformMediaMetadata(session)?.getString(PlatformMediaMetadata.METADATA_KEY_TITLE) == "Projected line"
            }
            assertEquals(false, readPlatformMediaMetadata(session)?.containsKey("lyricInfo"))
            assertEquals(2, case2Futures.size)

            presentation.setTitleProjectionEnabled(false)

            // Stale earlier future must NOT revert back to projected lyric title or drop lyricInfo.
            case2Futures[0].set(staleBitmap)
            idleLoopers()
            assertEquals("Song 0", readPlatformMediaMetadata(session)?.getString(PlatformMediaMetadata.METADATA_KEY_TITLE))
            assertEquals(
                "{\"lyric\":\"[00:01.00]Cached0\"}",
                readPlatformMediaMetadata(session)?.getString("lyricInfo"),
            )
            assertNull(readPlatformBitmap(readPlatformMediaMetadata(session)))

            case2Futures[1].set(expectedBitmap)
            idleLoopers()

            val platformMeta = readPlatformMediaMetadata(session)
            assertNotNull(platformMeta)
            assertEquals("Song 0", platformMeta?.getString(PlatformMediaMetadata.METADATA_KEY_TITLE))
            assertEquals("Artist 0", platformMeta?.getString(PlatformMediaMetadata.METADATA_KEY_ARTIST))
            assertEquals("{\"lyric\":\"[00:01.00]Cached0\"}", platformMeta?.getString("lyricInfo"))
            val deliveredBitmap = readPlatformBitmap(platformMeta)
            assertNotNull(deliveredBitmap)
            assertTrue(expectedBitmap.sameAs(deliveredBitmap))
            assertNotNull(platformMeta?.getBitmap(PlatformMediaMetadata.METADATA_KEY_DISPLAY_ICON))
            assertNotNull(platformMeta?.getBitmap(PlatformMediaMetadata.METADATA_KEY_ALBUM_ART))
        }
    }

    @Test fun trackSwitchAndRepeatedOccurrenceKeepNoStaleLyricOrDocumentAcrossModes() {
        withPlatformSession(
            items = songItems(
                Triple("occ-0", "Song 0", "Artist 0"),
                Triple("occ-1", "Song 1", "Artist 1"),
                Triple("occ-0-repeat", "Song 0", "Artist 0"),
            ),
            initialTitleProjectionEnabled = true,
        ) { engine, presentation, session, _ ->
            presentation.updateLyricDocument("occ-0", "{\"lyric\":\"Doc0\"}")
            presentation.updateLyricLine("occ-0", "Line 0")
            awaitCondition {
                readPlatformMediaMetadata(session)?.getString(PlatformMediaMetadata.METADATA_KEY_TITLE) == "Line 0"
            }
            assertEquals(false, readPlatformMediaMetadata(session)?.containsKey("lyricInfo"))

            // Switch to occ-1 under titleProjectionEnabled = true; reject stale occ-0 updates.
            engine.seekTo(1, 0L)
            awaitCondition {
                readPlatformMediaMetadata(session)?.getString(PlatformMediaMetadata.METADATA_KEY_TITLE) == "Song 1"
            }
            presentation.updateLyricLine("occ-0", "Stale Line 0")
            presentation.updateLyricDocument("occ-0", "{\"lyric\":\"StaleDoc0\"}")
            idleLoopers()
            assertEquals("Song 1", readPlatformMediaMetadata(session)?.getString(PlatformMediaMetadata.METADATA_KEY_TITLE))
            assertEquals("Artist 1", readPlatformMediaMetadata(session)?.getString(PlatformMediaMetadata.METADATA_KEY_ARTIST))
            assertEquals(false, readPlatformMediaMetadata(session)?.containsKey("lyricInfo"))

            // Toggling OFF on occ-1 must never leak occ-0's cached/stale document onto occ-1.
            presentation.setTitleProjectionEnabled(false)
            idleLoopers()
            assertEquals("Song 1", readPlatformMediaMetadata(session)?.getString(PlatformMediaMetadata.METADATA_KEY_TITLE))
            assertEquals("Artist 1", readPlatformMediaMetadata(session)?.getString(PlatformMediaMetadata.METADATA_KEY_ARTIST))
            assertEquals(false, readPlatformMediaMetadata(session)?.containsKey("lyricInfo"))
            assertNull(readPlatformMediaMetadata(session)?.getString("lyricInfo"))

            // Cache occ-1's own document while title projection is ON, then toggle OFF to publish occ-1 cleanly.
            presentation.setTitleProjectionEnabled(true)
            presentation.updateLyricDocument("occ-1", "{\"lyric\":\"Doc1\"}")
            presentation.updateLyricLine("occ-1", "Line 1")
            awaitCondition {
                readPlatformMediaMetadata(session)?.getString(PlatformMediaMetadata.METADATA_KEY_TITLE) == "Line 1"
            }
            assertEquals(false, readPlatformMediaMetadata(session)?.containsKey("lyricInfo"))

            presentation.setTitleProjectionEnabled(false)
            awaitCondition {
                readPlatformMediaMetadata(session)?.getString(PlatformMediaMetadata.METADATA_KEY_TITLE) == "Song 1"
            }
            assertEquals("Artist 1", readPlatformMediaMetadata(session)?.getString(PlatformMediaMetadata.METADATA_KEY_ARTIST))
            assertEquals("{\"lyric\":\"Doc1\"}", readPlatformMediaMetadata(session)?.getString("lyricInfo"))

            // Repeated occurrence of Song 0 (occ-0-repeat) starts clean across modes with no stale line or document.
            engine.seekTo(2, 0L)
            awaitCondition {
                readPlatformMediaMetadata(session)?.getString(PlatformMediaMetadata.METADATA_KEY_TITLE) == "Song 0"
            }
            assertEquals("Artist 0", readPlatformMediaMetadata(session)?.getString(PlatformMediaMetadata.METADATA_KEY_ARTIST))
            assertEquals(false, readPlatformMediaMetadata(session)?.containsKey("lyricInfo"))
            presentation.setTitleProjectionEnabled(true)
            idleLoopers()
            assertEquals("Song 0", readPlatformMediaMetadata(session)?.getString(PlatformMediaMetadata.METADATA_KEY_TITLE))
            assertEquals("Artist 0", readPlatformMediaMetadata(session)?.getString(PlatformMediaMetadata.METADATA_KEY_ARTIST))
            assertEquals(false, readPlatformMediaMetadata(session)?.containsKey("lyricInfo"))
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

    private fun withPlatformSession(
        items: List<MediaItem>,
        initialTitleProjectionEnabled: Boolean,
        bitmapLoader: BitmapLoader? = null,
        block: (
            engine: ExoPlayer,
            presentation: ColorOsSessionMetadataPlayer,
            session: MediaSession,
            setPlaying: (Boolean) -> Unit,
        ) -> Unit,
    ) {
        val context = RuntimeEnvironment.getApplication()
        val engine = ExoPlayer.Builder(context).build()
        var playingFlag = true
        val livePlayer = object : ForwardingPlayer(engine) {
            override fun isPlaying(): Boolean = playingFlag
        }
        engine.setMediaItems(items, 0, 0L)
        val presentation = ColorOsSessionMetadataPlayer(livePlayer)
        presentation.setTitleProjectionEnabled(initialTitleProjectionEnabled)
        val sessionBuilder = MediaSession.Builder(context, presentation)
        if (bitmapLoader != null) {
            sessionBuilder.setBitmapLoader(bitmapLoader)
        }
        val session = sessionBuilder.build()
        presentation.setPlatformMetadataSyncListener { force ->
            val (item, metadata) = presentation.currentPresentedItemAndMetadata() ?: return@setPlatformMetadataSyncListener
            PlatformLyricsMetadataBridge.syncCurrentMetadata(session, item, metadata, force)
        }
        try {
            idleLoopers()
            block(engine, presentation, session) { playingFlag = it }
        } finally {
            session.release()
            engine.release()
        }
    }

    private fun songItems(
        vararg specs: Triple<String, String, String>,
        artworkUri: Uri? = null,
        extras: Bundle? = null,
    ): List<MediaItem> = specs.mapIndexed { index, (mediaId, title, artist) ->
        songItem(mediaId, title, artist, index = index, artworkUri = artworkUri, extras = extras)
    }

    private fun songItem(
        mediaId: String,
        title: String,
        artist: String,
        index: Int = 0,
        artworkUri: Uri? = null,
        extras: Bundle? = null,
    ): MediaItem = MediaItem.Builder()
        .setMediaId(mediaId)
        .setUri("asset:///not-opened-$index.wav")
        .setMediaMetadata(
            MediaMetadata.Builder()
                .setTitle(title)
                .setArtist(artist)
                .apply {
                    if (artworkUri != null) setArtworkUri(artworkUri)
                    if (extras != null) setExtras(extras)
                }
                .build(),
        )
        .build()

    private fun fakeBitmapLoader(futures: MutableList<SettableFuture<Bitmap>>): BitmapLoader =
        object : BitmapLoader {
            override fun supportsMimeType(mimeType: String): Boolean = true

            override fun decodeBitmap(data: ByteArray): ListenableFuture<Bitmap> =
                SettableFuture.create<Bitmap>().also(futures::add)

            override fun loadBitmap(uri: Uri): ListenableFuture<Bitmap> =
                SettableFuture.create<Bitmap>().also(futures::add)
        }

    private fun readPlatformBitmap(metadata: PlatformMediaMetadata?): Bitmap? =
        metadata?.getBitmap(PlatformMediaMetadata.METADATA_KEY_DISPLAY_ICON)
            ?: metadata?.getBitmap(PlatformMediaMetadata.METADATA_KEY_ALBUM_ART)
            ?: metadata?.getBitmap(PlatformMediaMetadata.METADATA_KEY_ART)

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
