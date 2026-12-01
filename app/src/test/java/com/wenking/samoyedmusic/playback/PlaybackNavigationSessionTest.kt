package com.wenking.samoyedmusic.playback

import androidx.media3.common.Player
import androidx.media3.common.C
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.session.MediaController
import androidx.media3.session.MediaSession
import com.wenking.samoyedmusic.playback.oem.ColorOsSessionMetadataPlayer
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.TimeUnit
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowLooper

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class PlaybackNavigationSessionTest {
    @Test fun appPreviousMediaItemWrapsForEveryMode() = boundary(previous = true, generic = false)
    @Test fun appNextMediaItemWrapsForEveryMode() = boundary(previous = false, generic = false)
    @Test fun systemPreviousWrapsForEveryMode() = boundary(previous = true, generic = true)
    @Test fun systemNextWrapsForEveryMode() = boundary(previous = false, generic = true)

    private fun boundary(previous: Boolean, generic: Boolean) {
        Harness().use { h ->
            for (mode in PlaybackMode.entries) {
                h.load(3, mode)
                val last = if (mode == PlaybackMode.Shuffle) 1 else 2
                if (!previous) h.player.seekTo(last, 0)
                h.pump()
                val command = when {
                    previous && generic -> Player.COMMAND_SEEK_TO_PREVIOUS
                    previous -> Player.COMMAND_SEEK_TO_PREVIOUS_MEDIA_ITEM
                    generic -> Player.COMMAND_SEEK_TO_NEXT
                    else -> Player.COMMAND_SEEK_TO_NEXT_MEDIA_ITEM
                }
                assertTrue("boundary command $command in $mode", h.controller.isCommandAvailable(command))
                assertTrue(h.coordinator.snapshot.hasPrevious)
                assertTrue(h.coordinator.snapshot.hasNext)
                val before = h.seekCount
                if (previous) {
                    if (generic) h.controller.seekToPrevious() else h.controller.seekToPreviousMediaItem()
                } else {
                    if (generic) h.controller.seekToNext() else h.controller.seekToNextMediaItem()
                }
                val target = h.coordinator.snapshot.queueEntries[if (previous) last else 0].occurrenceId.value
                try {
                    awaitPlayback { h.player.currentMediaItem?.mediaId == target && h.controller.currentMediaItem?.mediaId == target }
                } catch (failure: IllegalStateException) {
                    error("$mode target=$target native=${h.player.currentMediaItem?.mediaId} remote=${h.controller.currentMediaItem?.mediaId} snapshot=${h.coordinator.snapshot.currentOccurrence?.occurrenceId} error=${h.coordinator.snapshot.error}; ${failure.message}")
                }
                assertEquals("one standard command must issue one native seek", before + 1, h.seekCount)
                assertFalse(h.player.playWhenReady)
                assertEquals(if (mode == PlaybackMode.SingleRepeat) Player.REPEAT_MODE_ONE else Player.REPEAT_MODE_OFF, h.player.repeatMode)
            }
        }
    }

    @Test fun emptyAndClearedQueueDisableCommandsAndExternalMutationStaysDenied() {
        Harness().use { h ->
            for (command in navigationCommands) assertFalse(h.controller.isCommandAvailable(command))
            h.load(2, PlaybackMode.Sequential)
            awaitPlayback { h.controller.isCommandAvailable(Player.COMMAND_SEEK_TO_PREVIOUS_MEDIA_ITEM) }
            assertTrue(h.coordinator.clearQueue())
            awaitPlayback { h.controller.mediaItemCount == 0 }
            for (command in navigationCommands) assertFalse(h.controller.isCommandAvailable(command))
            for (command in listOf(Player.COMMAND_CHANGE_MEDIA_ITEMS, Player.COMMAND_SET_MEDIA_ITEM,
                Player.COMMAND_SEEK_TO_MEDIA_ITEM, Player.COMMAND_SET_REPEAT_MODE, Player.COMMAND_SET_SHUFFLE_MODE)) {
                assertFalse(h.controller.isCommandAvailable(command))
            }
        }
    }

    @Test fun singletonRestartsSamePreparedSourceWithoutQueueOrSessionRecreation() {
        Harness().use { h ->
            h.load(1, PlaybackMode.Sequential)
            val timeline = h.player.currentTimeline
            for (previous in listOf(true, false)) {
                h.player.seekTo(500)
                h.pump()
                assertTrue(h.controller.isCommandAvailable(if (previous) Player.COMMAND_SEEK_TO_PREVIOUS_MEDIA_ITEM else Player.COMMAND_SEEK_TO_NEXT_MEDIA_ITEM))
                val before = h.engine.diagnosticDiscontinuityGeneration
                if (previous) h.controller.seekToPreviousMediaItem() else h.controller.seekToNextMediaItem()
                awaitPlayback { h.player.currentPosition == 0L }
                assertEquals(before + 1, h.engine.diagnosticDiscontinuityGeneration)
                assertSame(timeline, h.player.currentTimeline)
                assertEquals(1, h.player.mediaItemCount)
                assertFalse(h.player.playWhenReady)
            }
        }
    }

    @Test fun shuffleRemovalsAndEnqueueNextStayConsistentThroughRealController() {
        Harness().use { h ->
            h.load(3, PlaybackMode.Shuffle)
            val original = h.coordinator.snapshot.queueEntries
            assertTrue(h.coordinator.removeOccurrence(original[2].occurrenceId))
            val added = h.localEntry("added")
            assertTrue(h.coordinator.enqueueNext(listOf(added)))
            val addedId = h.coordinator.snapshot.queueEntries[1].occurrenceId.value
            h.pump()
            h.controller.seekToNextMediaItem()
            awaitPlayback { h.player.currentMediaItem?.mediaId == addedId }
            h.controller.seekToNextMediaItem()
            awaitPlayback { h.player.currentMediaItem?.mediaId == original[1].occurrenceId.value }
            h.controller.seekToNextMediaItem()
            awaitPlayback { h.player.currentMediaItem?.mediaId == original[0].occurrenceId.value }
            assertEquals(listOf(original[0].occurrenceId.value, addedId, original[1].occurrenceId.value),
                h.coordinator.snapshot.queueEntries.map { it.occurrenceId.value })
        }
    }

    @Test fun restoredModeAppliesNativeAutomaticPolicyBeforeFirstSnapshotAndToNewQueue() {
        val context = RuntimeEnvironment.getApplication()
        val prefs = context.getSharedPreferences("navigation-persistence-test", android.content.Context.MODE_PRIVATE)
        val store = SharedPreferencesPlaybackModePreferenceStore(prefs)
        try {
            for (mode in PlaybackMode.entries) {
                assertTrue(store.write(mode))
                Harness(SharedPreferencesPlaybackModePreferenceStore(prefs)).use { h ->
                    assertEquals(mode, h.coordinator.snapshot.playbackMode)
                    assertEquals(if (mode == PlaybackMode.SingleRepeat) Player.REPEAT_MODE_ONE else Player.REPEAT_MODE_OFF, h.player.repeatMode)
                    assertEquals(mode == PlaybackMode.Shuffle, h.player.shuffleModeEnabled)
                    assertEquals(0, h.player.mediaItemCount)
                    assertFalse(h.player.playWhenReady)
                    h.load(3, mode)
                    val last = if (mode == PlaybackMode.Shuffle) 1 else 2
                    assertEquals(if (mode == PlaybackMode.SingleRepeat) last else C.INDEX_UNSET,
                        h.player.currentTimeline.getNextWindowIndex(last, h.player.repeatMode, h.player.shuffleModeEnabled))
                }
            }
        } finally { prefs.edit().clear().commit() }
    }

    @Test fun playingNavigationKeepsPlayIntentAndMetadataWrapper() {
        Harness().use { h ->
            h.load(3, PlaybackMode.Sequential)
            h.player.play()
            h.controller.seekToPreviousMediaItem()
            val target = h.coordinator.snapshot.queueEntries[2].occurrenceId.value
            awaitPlayback { h.player.currentMediaItem?.mediaId == target }
            assertTrue(h.player.playWhenReady)
        }
    }

    private class Harness(store: PlaybackModePreferenceStore? = null) : AutoCloseable {
        private val context = RuntimeEnvironment.getApplication()
        private val wav = File.createTempFile("navigation-", ".wav", context.cacheDir).apply {
            val pcmBytes = 16_000 * 2 * 3
            writeBytes(ByteBuffer.allocate(44 + pcmBytes).order(ByteOrder.LITTLE_ENDIAN)
                .put("RIFF".toByteArray()).putInt(36 + pcmBytes).put("WAVEfmt ".toByteArray())
                .putInt(16).putShort(1).putShort(1).putInt(16_000).putInt(32_000).putShort(2).putShort(16)
                .put("data".toByteArray()).putInt(pcmBytes).array())
        }
        val player = ExoPlayer.Builder(context).build()
        var seekCount = 0
            private set
        val engine = Media3PlaybackEngine(player)
        val coordinator = ServicePlaybackCoordinator(engine,
            modePreferenceStore = store,
            shuffleOrderGenerator = ShuffleOrderGenerator { ids -> ids.take(1) + ids.drop(1).reversed() })
        private val presentation = ColorOsSessionMetadataPlayer(player, manualNavigation = coordinator::navigateManually)
        private val session = MediaSession.Builder(context, presentation).setCallback(PlaybackMediaSessionCallback(
            ownPackageName = "external-controller-not-own-app", ownUid = -1,
            dispatcher = PlaybackDomainCommandDispatcher(coordinator), snapshotProvider = { coordinator.snapshot },
        )).build()
        val controller: MediaController
        init {
            player.addListener(object : Player.Listener {
                override fun onPositionDiscontinuity(oldPosition: Player.PositionInfo,
                    newPosition: Player.PositionInfo, reason: Int) {
                    if (reason == Player.DISCONTINUITY_REASON_SEEK) seekCount++
                }
            })
            val future = MediaController.Builder(context, session.token).buildAsync()
            awaitPlayback { future.isDone }
            controller = future.get(5, TimeUnit.SECONDS)
        }
        fun localEntry(id: String) = traversalEntry(id).copy(
            source = PlaybackQueueSource.LocalLibrary,
            sourceContext = PlaybackSourceContext.LocalMediaLocation(wav.toURI().toString()),
        )
        fun load(size: Int, mode: PlaybackMode) {
            assertTrue(coordinator.setPlaybackMode(mode))
            assertTrue(coordinator.replaceQueue((0 until size).map { localEntry("occ-$it") }, 0, false))
            awaitPlayback { player.playbackState == Player.STATE_READY && controller.mediaItemCount == size }
            pump()
        }
        fun pump() { repeat(4) { Shadows.shadowOf(android.os.Looper.getMainLooper()).idle(); Thread.sleep(5) } }
        override fun close() { controller.release(); session.release(); coordinator.release(); player.release(); wav.delete() }
    }

    companion object {
        private val navigationCommands = listOf(Player.COMMAND_SEEK_TO_PREVIOUS_MEDIA_ITEM,
            Player.COMMAND_SEEK_TO_NEXT_MEDIA_ITEM, Player.COMMAND_SEEK_TO_PREVIOUS, Player.COMMAND_SEEK_TO_NEXT)
    }
}

internal fun awaitPlayback(condition: () -> Boolean) {
    val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5)
    while (!condition()) {
        check(System.nanoTime() < deadline) { "Timed out waiting for real playback state" }
        ShadowLooper.getAllLoopers().forEach { runCatching { Shadows.shadowOf(it).idle() } }
        Thread.sleep(5)
    }
}
