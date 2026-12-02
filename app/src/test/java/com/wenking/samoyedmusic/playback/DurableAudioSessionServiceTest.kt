package com.wenking.samoyedmusic.playback

import androidx.media3.exoplayer.ExoPlayer
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowLooper

@RunWith(RobolectricTestRunner::class)
@Config(sdk=[35],shadows=[WindowsAtomicFileShadow::class])
class DurableAudioSessionServiceTest {
    @Test fun actualMediaControllerCanSeekColdRestoredRemoteWithoutPreparing()=runBlocking {
        val context=RuntimeEnvironment.getApplication()
        val p=AudioSessionPersistence.production(context)
        val original=traversalEntry("parked-remote")
        val entry=original.copy(sourceContext=PlaybackSourceContext.RemoteResolution,
            remoteBinding=legacyPlaybackRemoteBinding(original.song,PlaybackQueueSource.RemoteCatalog,PlaybackSourceContext.RemoteResolution))
        p.record(DurableAudioSession(listOf(entry),listOf(entry.occurrenceId),entry.occurrenceId,73_000),false,true);p.flush()
        val serviceController=Robolectric.buildService(PlaybackService::class.java).create()
        var mediaController:androidx.media3.session.MediaController?=null
        try {
            val service=serviceController.get()
            val coordinatorField=PlaybackService::class.java.getDeclaredField("coordinator").apply{isAccessible=true}
            val coordinator=coordinatorField.get(service) as ServicePlaybackCoordinator
            awaitPlayback {coordinator.snapshot.currentOccurrence!=null}
            val sessionField=PlaybackService::class.java.getDeclaredField("mediaSession").apply{isAccessible=true}
            val session=sessionField.get(service) as androidx.media3.session.MediaSession
            val future=androidx.media3.session.MediaController.Builder(context,session.token).buildAsync()
            awaitPlayback {future.isDone}
            val controller=future.get(5,java.util.concurrent.TimeUnit.SECONDS);mediaController=controller
            awaitPlayback {controller.currentMediaItem?.mediaId=="parked-remote"}
            assertTrue("Cold restored source must expose current-item Seek through the actual session",controller.isCommandAvailable(androidx.media3.common.Player.COMMAND_SEEK_IN_CURRENT_MEDIA_ITEM))
            controller.seekTo(91_000)
            awaitPlayback {coordinator.snapshot.positionMs==91_000L}
            assertEquals(androidx.media3.common.Player.STATE_IDLE,session.player.playbackState)
            assertFalse(session.player.playWhenReady)
            p.flush();assertEquals(91_000L,p.read()!!.positionMs)
        } finally {
            mediaController?.release();serviceController.destroy();p.flush()
            p.record(DurableAudioSession(emptyList(),emptyList(),null,0),false,true);p.flush()
        }
    }

    @Test fun actualServiceRecreationRestoresTheDiskSessionPaused()=runBlocking {
        val context=RuntimeEnvironment.getApplication()
        val p=AudioSessionPersistence.production(context)
        val entry=traversalEntry("persisted-service").copy(source=PlaybackQueueSource.LocalLibrary,
            sourceContext=PlaybackSourceContext.LocalMediaLocation("content://media/external/audio/media/7"))
        p.record(DurableAudioSession(listOf(entry),listOf(entry.occurrenceId),entry.occurrenceId,73_000),false,true)
        p.flush()
        repeat(2) {
            val controller=Robolectric.buildService(PlaybackService::class.java).create()
            try {
                val field=PlaybackService::class.java.getDeclaredField("coordinator").apply {isAccessible=true}
                val coordinator=field.get(controller.get()) as ServicePlaybackCoordinator
                val deadline=System.nanoTime()+5_000_000_000L
                while(coordinator.snapshot.currentOccurrence==null) {
                    assertTrue("service did not restore",System.nanoTime()<deadline)
                    ShadowLooper.getAllLoopers().forEach {runCatching{Shadows.shadowOf(it).idleFor(java.time.Duration.ofMillis(10))}}
                    Thread.sleep(5)
                }
                assertEquals("persisted-service",coordinator.snapshot.currentOccurrence!!.occurrenceId.value)
                assertEquals(73_000L,coordinator.snapshot.positionMs)
                assertFalse(coordinator.snapshot.isPlaying)
                val playerField=PlaybackService::class.java.getDeclaredField("player").apply {isAccessible=true}
                val player=playerField.get(controller.get()) as ExoPlayer
                assertFalse(player.playWhenReady)
                assertEquals(androidx.media3.common.Player.STATE_IDLE,player.playbackState)
            } finally {controller.destroy();p.flush()}
        }
        p.record(DurableAudioSession(emptyList(),emptyList(),null,0),false,true);p.flush()
    }
}
