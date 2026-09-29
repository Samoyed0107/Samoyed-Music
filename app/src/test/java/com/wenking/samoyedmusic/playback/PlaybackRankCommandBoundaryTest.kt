package com.wenking.samoyedmusic.playback

import android.os.Bundle
import android.os.Looper
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.session.MediaController
import androidx.media3.session.MediaSession
import androidx.media3.session.SessionCommand
import com.google.common.util.concurrent.ListenableFuture
import com.wenking.samoyedmusic.core.model.AudioQuality
import com.wenking.samoyedmusic.core.model.PlaybackAccess
import com.wenking.samoyedmusic.core.model.RemoteCatalogEntityKind
import com.wenking.samoyedmusic.core.model.RemoteCatalogProvider
import com.wenking.samoyedmusic.core.model.RemoteCatalogRef
import com.wenking.samoyedmusic.core.model.Song
import com.wenking.samoyedmusic.diagnostics.RankPlaybackDiagnosticRegistry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowLooper
import java.util.concurrent.TimeUnit

@UnstableApi
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class PlaybackRankCommandBoundaryTest {
    @Test
    fun disconnectedRankCommandLeavesNoProvenanceForLaterSearchOfExactSameQueue() {
        val song = remoteSong("same-song")
        val disconnected = Media3PlaybackController(
            context = RuntimeEnvironment.getApplication(),
            connectImmediately = false,
        )

        try {
            disconnected.playQueue(listOf(song), 0, PlaybackQueueDiagnosticSource.RANK)
            idleMainLooper()
        } finally {
            disconnected.release()
            idleMainLooper()
        }

        val coordinator = ServicePlaybackCoordinator(TestPlaybackEngine())
        val delivered = loopbackController(coordinator)
        try {
            delivered.playQueue(listOf(song), 0)
            idleMainLooper()

            val searchOccurrence = requireNotNull(coordinator.snapshot.currentOccurrence).occurrenceId
            assertFalse(RankPlaybackDiagnosticRegistry.containsOccurrence(searchOccurrence.value))
        } finally {
            delivered.release()
            coordinator.release()
            idleMainLooper()
        }
    }

    @Test
    fun deliveredRankMetadataCrossesRealMediaControllerSessionBoundaryAndMarksOnlyThatCommandOccurrences() {
        val song = remoteSong("delivered-rank")
        val coordinator = ServicePlaybackCoordinator(TestPlaybackEngine())
        val harness = realMedia3BoundaryHarness(coordinator)

        try {
            val playQueueCommand = SessionCommand(PlaybackSessionContract.PLAY_QUEUE, Bundle.EMPTY)
            assertTrue(harness.mediaController.isSessionCommandAvailable(playQueueCommand))

            harness.controller.playQueue(listOf(song), 0, PlaybackQueueDiagnosticSource.RANK)
            awaitCondition { coordinator.snapshot.currentOccurrence != null }

            val rankOccurrence = requireNotNull(coordinator.snapshot.currentOccurrence).occurrenceId
            assertTrue(RankPlaybackDiagnosticRegistry.containsOccurrence(rankOccurrence.value))

            harness.controller.playQueue(listOf(song), 0)
            awaitCondition {
                coordinator.snapshot.currentOccurrence?.occurrenceId?.let { it != rankOccurrence } == true
            }

            val searchOccurrence = requireNotNull(coordinator.snapshot.currentOccurrence).occurrenceId
            assertNotEquals(rankOccurrence, searchOccurrence)
            assertFalse(RankPlaybackDiagnosticRegistry.containsOccurrence(rankOccurrence.value))
            assertFalse(RankPlaybackDiagnosticRegistry.containsOccurrence(searchOccurrence.value))
        } finally {
            harness.close()
            coordinator.release()
            idleActiveLoopers()
        }
    }

    private fun loopbackController(
        coordinator: ServicePlaybackCoordinator,
        decodedSources: MutableList<PlaybackQueueDiagnosticSource> = mutableListOf(),
    ): Media3PlaybackController {
        val handler = PlaybackSessionCommandHandler(PlaybackDomainCommandDispatcher(coordinator))
        val transport = PlaybackSessionCommandTransport { action, args, onResult ->
            val decoded = PlaybackSessionBundleCodec.decodeCommand(action, args)
            if (decoded is PlaybackDomainCommandPayload.PlayQueue) decodedSources += decoded.diagnosticSource
            val accepted = handler.handle(action, args)
            onResult(accepted)
            true
        }
        return Media3PlaybackController(RuntimeEnvironment.getApplication(), transport)
    }

    private fun realMedia3BoundaryHarness(coordinator: ServicePlaybackCoordinator): RealMedia3BoundaryHarness {
        val context = RuntimeEnvironment.getApplication()
        val player = ExoPlayer.Builder(context).build()
        val callback = PlaybackMediaSessionCallback(
            ownPackageName = context.packageName,
            ownUid = context.applicationInfo.uid,
            dispatcher = PlaybackDomainCommandDispatcher(coordinator),
            snapshotProvider = { coordinator.snapshot },
        )
        val session = MediaSession.Builder(context, player)
            .setCallback(callback)
            .build()
        val mediaControllerFuture = MediaController.Builder(context, session.token).buildAsync()
        val mediaController = awaitFuture(mediaControllerFuture)
        val controller = Media3PlaybackController(context, connectImmediately = false)
        installConnectedMediaController(controller, mediaController)
        return RealMedia3BoundaryHarness(controller, mediaController, session, callback, player)
    }

    private fun installConnectedMediaController(
        controller: Media3PlaybackController,
        mediaController: MediaController,
    ) {
        controller.javaClass.getDeclaredField("mediaController").apply {
            isAccessible = true
            set(controller, mediaController)
        }
        controller.javaClass.getDeclaredField("connectionStatus").apply {
            isAccessible = true
            val connected = requireNotNull(type.enumConstants).single { (it as Enum<*>).name == "Connected" }
            set(controller, connected)
        }
    }

    private fun <T> awaitFuture(future: ListenableFuture<T>): T {
        awaitCondition { future.isDone }
        return future.get(5, TimeUnit.SECONDS)
    }

    private fun awaitCondition(condition: () -> Boolean) {
        val deadlineNanos = System.nanoTime() + TimeUnit.SECONDS.toNanos(5)
        while (!condition()) {
            check(System.nanoTime() < deadlineNanos) { "Timed out waiting for real Media3 session boundary" }
            idleActiveLoopers()
            Thread.sleep(5L)
        }
        idleActiveLoopers()
    }

    private fun idleMainLooper() {
        Shadows.shadowOf(Looper.getMainLooper()).idle()
    }

    private fun idleActiveLoopers() {
        ShadowLooper.getAllLoopers().forEach { looper ->
            runCatching { Shadows.shadowOf(looper).idle() }
        }
    }

    private data class RealMedia3BoundaryHarness(
        val controller: Media3PlaybackController,
        val mediaController: MediaController,
        val session: MediaSession,
        val callback: PlaybackMediaSessionCallback,
        val player: ExoPlayer,
    ) {
        fun close() {
            controller.release()
            mediaController.release()
            callback.release()
            session.release()
            player.release()
        }
    }

    private fun remoteSong(nativeId: String): Song {
        val ref = RemoteCatalogRef(RemoteCatalogProvider.Kugou, RemoteCatalogEntityKind.Song, nativeId)
        return Song(
            id = ref.canonicalId(),
            hash = "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa",
            title = nativeId,
            artist = "Samoyed",
            album = "Diagnostics",
            artworkUrl = null,
            durationMs = 60_000L,
            quality = AudioQuality.Standard,
            playbackAccess = PlaybackAccess.Unresolved,
            providerAlbumId = "24680",
        )
    }
}
