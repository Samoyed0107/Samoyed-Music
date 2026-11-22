package com.wenking.samoyedmusic.playback.oem

import android.app.Notification
import android.app.NotificationManager
import android.content.Context
import android.os.Looper
import androidx.media3.common.FlagSet
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import androidx.test.core.app.ApplicationProvider
import com.wenking.samoyedmusic.core.model.AudioQuality
import com.wenking.samoyedmusic.core.model.PlaybackAccess
import com.wenking.samoyedmusic.core.model.RemoteCatalogEntityKind
import com.wenking.samoyedmusic.core.model.RemoteCatalogProvider
import com.wenking.samoyedmusic.core.model.RemoteCatalogRef
import com.wenking.samoyedmusic.core.model.Song
import com.wenking.samoyedmusic.core.remote.RemoteDataResult
import com.wenking.samoyedmusic.core.remote.KugouBackend
import com.wenking.samoyedmusic.core.remote.KugouBackendProvenance
import com.wenking.samoyedmusic.core.remote.KugouNativeIdentity
import com.wenking.samoyedmusic.core.remote.KugouNativeIdentityRole
import com.wenking.samoyedmusic.core.remote.KugouRemoteBinding
import com.wenking.samoyedmusic.feature.player.LyricsContent
import com.wenking.samoyedmusic.feature.player.PlayerLyrics
import com.wenking.samoyedmusic.feature.player.PlayerLyricsRepository
import com.wenking.samoyedmusic.feature.player.TimedLyricLine
import com.wenking.samoyedmusic.playback.Media3PlaybackEngine
import com.wenking.samoyedmusic.playback.MediaItemDescriptor
import com.wenking.samoyedmusic.playback.MediaItemDescriptorSource
import com.wenking.samoyedmusic.playback.PlaybackEngineSnapshot
import com.wenking.samoyedmusic.playback.PlaybackQueueEntry
import com.wenking.samoyedmusic.playback.PlaybackQueueEntryId
import com.wenking.samoyedmusic.playback.PlaybackQueueSource
import java.lang.reflect.Proxy
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.shadows.ShadowBuild

/** Exercises the real publisher and event bridge; only the audio device/position is controlled. */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
class Stage5LyricTimingR2Test {
    @Test fun normalSpeedPublishesAtBoundary() = runTest { assertBoundary(1f, 6_000L) }
    @Test fun speed125PublishesAtWallClockBoundary() = runTest { assertBoundary(1.25f, 4_800L) }
    @Test fun speed150PublishesAtWallClockBoundary() = runTest { assertBoundary(1.5f, 4_000L) }
    @Test fun speed200PublishesAtWallClockBoundary() = runTest { assertBoundary(2f, 3_000L) }

    private fun TestScope.assertBoundary(speed: Float, wallMs: Long) {
        Fixture(this, speed).use { f ->
            f.start()
            assertEquals("First", f.line())
            advanceTimeBy(wallMs - 1)
            runCurrent()
            assertEquals("First", f.line())
            advanceTimeBy(1)
            runCurrent()
            assertEquals("Second", f.line())
        }
    }

    @Test fun speedChangeReschedulesUsingLivePositionAndExistingPlayerEvents() = runTest {
        Fixture(this).use { f ->
            f.start()
            advanceTimeBy(2_000)
            f.changeSpeed(2f)
            advanceTimeBy(1_999)
            runCurrent()
            assertEquals("First", f.line())
            advanceTimeBy(1)
            runCurrent()
            assertEquals("Second", f.line())
        }
    }

    @Test fun pauseCancelsAndResumeSchedulesFromFrozenPosition() = runTest {
        Fixture(this, 2f).use { f ->
            f.start()
            advanceTimeBy(1_000)
            f.setPlaying(false)
            advanceTimeBy(10_000)
            runCurrent()
            assertEquals("First", f.line())
            f.setPlaying(true)
            advanceTimeBy(1_999)
            runCurrent()
            assertEquals("First", f.line())
            advanceTimeBy(1)
            runCurrent()
            assertEquals("Second", f.line())
        }
    }

    @Test fun seekImmediatelyPublishesAndSchedulesFromNewPosition() = runTest {
        Fixture(this, 1.5f).use { f ->
            f.start()
            f.seek(7_000)
            assertEquals("Second", f.line())
            advanceTimeBy(1_999)
            runCurrent()
            assertEquals("Second", f.line())
            advanceTimeBy(1)
            runCurrent()
            assertEquals("Third", f.line())
            f.setPlaying(false)
            f.seek(0)
            assertEquals("First", f.line())
        }
    }

    @Test fun rapidSwitchAndRepeatedSongOccurrenceRetireOldBoundaryJobs() = runTest {
        Fixture(this, 2f).use { f ->
            f.start()
            advanceTimeBy(1_000)
            f.select("b", "B")
            f.select("c", "C")
            runCurrent()
            assertEquals("C First", f.line())
            advanceTimeBy(2_000)
            runCurrent()
            assertEquals("C First", f.line())
            f.select("c-again", "C")
            runCurrent()
            advanceTimeBy(1_000)
            runCurrent()
            assertEquals("C First", f.line())
            advanceTimeBy(2_000)
            runCurrent()
            assertEquals("C Second", f.line())
        }
    }

    @Test fun closeCancelsPendingPublication() = runTest {
        val f = Fixture(this, 2f)
        f.start()
        f.close()
        advanceTimeBy(10_000)
        runCurrent()
        assertNull(f.line())
    }

    @Test fun vivoUsesSameSpeedCorrectedBoundaryWithoutProtocolChanges() = runTest {
        Fixture(this, 2f, "vivo").use { f ->
            f.start()
            assertEquals("First", f.line())
            advanceTimeBy(3_000)
            runCurrent()
            assertEquals("Second", f.line())
        }
    }

    @Test fun sameOccurrenceDeferredReplacementRestoresFullNativeLyrics() = runTest {
        Fixture(this).use { f ->
            f.start()
            val expected = f.lyricInfo()
            assertNotNull(expected)
            f.replaceDeferredSource()
            assertEquals(expected, f.lyricInfo())
            f.republishSnapshot()
            assertEquals(expected, f.lyricInfo())
        }
    }

    @Test fun sameOccurrenceRemoteRetryAndQualitySwitchRestoreWithoutExtraReplacements() = runTest {
        Fixture(this).use { f ->
            f.start()
            f.seek(750L)
            val expected = f.lyricInfo()
            assertNotNull(expected)
            val position = f.positionMs()
            val mediaId = f.currentItem().mediaId
            for (source in listOf(
                MediaItemDescriptorSource.Uri("https://example.com/quality.mp3"),
                MediaItemDescriptorSource.DeferredRemote,
                MediaItemDescriptorSource.Uri("https://example.com/retry.mp3"),
            )) {
                f.replaceSource(source)
                assertEquals(expected, f.lyricInfo())
                f.republishSnapshot()
                assertEquals(expected, f.lyricInfo())
                val restoredCount = f.replaceCount()
                f.republishSnapshot()
                assertEquals(restoredCount, f.replaceCount())
                assertEquals("A", f.currentItem().mediaMetadata.title)
                assertEquals("Artist", f.currentItem().mediaMetadata.artist)
                assertEquals("Album", f.currentItem().mediaMetadata.albumTitle)
                assertEquals("https://example.com/cover.jpg", f.currentItem().mediaMetadata.artworkUri.toString())
                assertEquals(mediaId, f.currentItem().mediaId)
                assertEquals(position, f.positionMs())
            }
        }
    }

    @Test fun sessionDocumentIsIndependentOfRealItemMetadataAfterSourceReplacement() = runTest {
        Fixture(this).use { f ->
            f.start()
            val expected = checkNotNull(f.lyricInfo())
            val before = f.replaceCount()
            f.republishSnapshot()
            assertEquals(before, f.replaceCount())
            f.replaceWithLyricInfo(expected)
            val goodReplacementCount = f.replaceCount()
            f.republishSnapshot()
            assertEquals(goodReplacementCount, f.replaceCount())
            f.replaceWithLyricInfo("{\"stale\":true}")
            f.republishSnapshot()
            assertEquals(expected, f.lyricInfo())
            assertEquals("{\"stale\":true}", f.currentItem().mediaMetadata.extras?.getString("lyricInfo"))
            val correctedCount = f.replaceCount()
            f.republishSnapshot()
            assertEquals(correctedCount, f.replaceCount())
        }
    }

    @Test fun rapidSwitchAndRepeatedSongOccurrencesNeverReuseOldWholeMetadata() = runTest {
        Fixture(this).use { f ->
            f.start()
            val first = checkNotNull(f.lyricInfo())
            f.select("b", "B")
            runCurrent()
            val b = checkNotNull(f.lyricInfo())
            assertNotEquals(first, b)
            f.select("c", "C")
            runCurrent()
            val c = checkNotNull(f.lyricInfo())
            assertNotEquals(b, c)
            f.select("c-again", "C")
            runCurrent()
            assertNotEquals(c, f.lyricInfo())
            f.replaceDeferredSource()
            f.republishSnapshot()
            assertNotEquals(c, f.lyricInfo())
        }
    }

    @Test fun noLyricsStateDoesNotRestorePreviousDocument() = runTest {
        Fixture(this).use { f ->
            f.start()
            assertNotNull(f.lyricInfo())
            f.select("silent", "NO-LYRICS")
            runCurrent()
            assertNull(f.lyricInfo())
            f.replaceDeferredSource()
            f.republishSnapshot()
            assertNull(f.lyricInfo())
        }
    }

    @Test fun oppoPresentationObserverDoesNotReplaceMediaItemPerLine() = runTest {
        val observed = mutableListOf<Pair<String?, String?>>()
        Fixture(
            scope = this,
            manufacturer = "OPPO",
            colorOsLineObserver = { occurrence, line -> observed += occurrence to line },
        ).use { fixture ->
            fixture.start()
            assertEquals("a" to "First", observed.last())
            val replacementsAfterWholeDocument = fixture.replaceCount()
            advanceTimeBy(6_000L)
            runCurrent()
            assertEquals("a" to "Second", observed.last())
            assertEquals(replacementsAfterWholeDocument, fixture.replaceCount())
            fixture.select("b", "B")
            runCurrent()
            assertEquals("b" to "B First", observed.last())
            assertEquals(true, observed.contains(null to null))
        }
    }

    private class Fixture(
        val scope: TestScope,
        initialSpeed: Float = 1f,
        manufacturer: String = "Xiaomi",
        colorOsLineObserver: ((String?, String?) -> Unit)? = null,
    ) : AutoCloseable {
        private val context = ApplicationProvider.getApplicationContext<Context>()
        private val notifications = context.getSystemService(NotificationManager::class.java)
        private val notificationId = if (manufacturer == "vivo") 0x53052 else 0x53051
        private val originalManufacturer = android.os.Build.MANUFACTURER
        private var speed = initialSpeed
        private var playing = true
        private var basePosition = 0L
        private var baseTime = 0L
        private var entry = entry("a", "")
        private var item = mediaItem(entry)
        private var replacementCount = 0
        private var presentedLyricInfo: String? = null
        private val listeners = mutableListOf<Player.Listener>()
        private fun position() = basePosition +
            if (playing) ((scope.testScheduler.currentTime - baseTime) * speed).toLong() else 0L

        // No second clock in production: virtual test time stands in for ExoPlayer's hardware clock.
        private val player = Proxy.newProxyInstance(
            ExoPlayer::class.java.classLoader, arrayOf(ExoPlayer::class.java),
        ) { _, method, args ->
            when (method.name) {
                "getApplicationLooper" -> Looper.getMainLooper()
                "getCurrentPosition" -> position()
                "getPlaybackParameters" -> PlaybackParameters(speed)
                "isPlaying", "getPlayWhenReady" -> playing
                "getCurrentMediaItem" -> item
                "getCurrentMediaItemIndex" -> 0
                "getPlaybackState" -> Player.STATE_READY
                "getPlayerError" -> null
                "addListener" -> { listeners += args!![0] as Player.Listener; null }
                "removeListener" -> { listeners -= args!![0] as Player.Listener; null }
                "replaceMediaItem" -> { item = args!![1] as MediaItem; replacementCount++; null }
                else -> error("Unexpected player call ${method.name}")
            }
        } as ExoPlayer
        private val lyrics = PlayerLyrics(
            PlayerLyricsRepository { evidence ->
                val title = evidence.canonicalSongRef!!.nativeId
                val prefix = if (title == "A") "" else "$title "
                RemoteDataResult.Success(if (title == "NO-LYRICS") LyricsContent.None else
                    LyricsContent.Timed(listOf(
                        TimedLyricLine("${prefix}First", 0),
                        TimedLyricLine("${prefix}Second", 6_000),
                        TimedLyricLine("${prefix}Third", 10_000),
                    )))
            }, scope,
        )
        private val publisher: MultiOemLyricsPublisher
        private val engine = Media3PlaybackEngine(player)

        init {
            ShadowBuild.setManufacturer(manufacturer)
            publisher = MultiOemLyricsPublisher(
                context, player, lyrics, scope, colorOsLineObserver,
                colorOsDocumentObserver = { occurrence, payload ->
                    presentedLyricInfo = payload?.takeIf { occurrence == entry.occurrenceId.value }
                },
            )
            engine.setObserver { publisher.onPlaybackSnapshot(snapshot()) }
        }

        private fun snapshot() = PlaybackEngineSnapshot(listOf(entry), 0)
        fun start() { publisher.onPlaybackSnapshot(snapshot()); scope.runCurrent() }
        fun positionMs() = position()
        fun republishSnapshot() = publisher.onPlaybackSnapshot(snapshot())
        fun lyricInfo(): String? = presentedLyricInfo
        fun replaceCount() = replacementCount
        fun currentItem(): MediaItem = item
        fun replaceDeferredSource() = replaceSource(MediaItemDescriptorSource.DeferredRemote)
        fun replaceWithLyricInfo(value: String) {
            replaceDeferredSource()
            item = checkNotNull(ColorOsMetadataPatch.attachIfCurrent(
                item = item,
                liveMediaId = entry.occurrenceId.value,
                capturedMediaId = entry.occurrenceId.value,
                lyricInfo = value,
            ))
        }
        fun replaceSource(source: MediaItemDescriptorSource) {
            engine.replaceItem(0, MediaItemDescriptor(
                occurrenceId = entry.occurrenceId,
                source = source,
                title = entry.presentation.title,
                artist = entry.presentation.artist,
                album = entry.presentation.album,
                durationMs = entry.presentation.durationMs,
                artworkUrl = entry.presentation.artworkUrl,
                deferredGeneration = 2L,
            ))
        }
        fun line(): String? = notifications.activeNotifications
            .firstOrNull { it.id == notificationId }?.notification?.extras
            ?.getCharSequence(Notification.EXTRA_TEXT)?.toString()

        private fun event(event: Int) {
            val events = Player.Events(FlagSet.Builder().add(event).build())
            listeners.toList().forEach { it.onEvents(player, events) }
        }
        fun changeSpeed(value: Float) {
            basePosition = position(); baseTime = scope.testScheduler.currentTime; speed = value
            event(Player.EVENT_PLAYBACK_PARAMETERS_CHANGED)
        }
        fun setPlaying(value: Boolean) {
            basePosition = position(); baseTime = scope.testScheduler.currentTime; playing = value
            event(Player.EVENT_IS_PLAYING_CHANGED)
        }
        fun seek(value: Long) {
            basePosition = value; baseTime = scope.testScheduler.currentTime
            event(Player.EVENT_POSITION_DISCONTINUITY)
        }
        fun select(occurrence: String, title: String) {
            entry = entry(occurrence, title); item = mediaItem(entry)
            basePosition = 0; baseTime = scope.testScheduler.currentTime
            event(Player.EVENT_MEDIA_ITEM_TRANSITION)
        }
        override fun close() {
            engine.setObserver(null)
            publisher.close()
            ShadowBuild.setManufacturer(originalManufacturer)
        }

        private fun entry(occurrence: String, title: String): PlaybackQueueEntry {
            val name = title.ifEmpty { "A" }
            return PlaybackQueueEntry(
                occurrenceId = PlaybackQueueEntryId(occurrence),
                song = Song(
                    id = RemoteCatalogRef(RemoteCatalogProvider.Kugou, RemoteCatalogEntityKind.Song, name).canonicalId(),
                    hash = "0123456789abcdef0123456789abcdef", title = name, artist = "Artist",
                    album = "Album", artworkUrl = "https://example.com/cover.jpg", durationMs = 20_000,
                    quality = AudioQuality.Standard, playbackAccess = PlaybackAccess.Free,
                ),
                source = PlaybackQueueSource.RemoteCatalog,
                remoteBinding = KugouRemoteBinding(
                    provenance = KugouBackendProvenance.Known(KugouBackend.STANDARD),
                    nativeIdentity = KugouNativeIdentity(KugouNativeIdentityRole.MIX_SONG_ID, name),
                ),
            )
        }
        private fun mediaItem(entry: PlaybackQueueEntry) = MediaItem.Builder()
            .setMediaId(entry.occurrenceId.value).setUri("https://example.com/audio.mp3").build()
    }
}
