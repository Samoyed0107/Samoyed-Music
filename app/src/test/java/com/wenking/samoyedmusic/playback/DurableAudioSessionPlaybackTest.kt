package com.wenking.samoyedmusic.playback

import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.*
import com.wenking.samoyedmusic.core.model.*
import com.wenking.samoyedmusic.core.remote.*
import kotlinx.coroutines.*
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowLooper

@UnstableApi
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], shadows = [WindowsAtomicFileShadow::class])
class DurableAudioSessionPlaybackTest {
    private fun saved(): DurableAudioSession {
        val a = traversalEntry("a").let { it.copy(source = PlaybackQueueSource.LocalLibrary, sourceContext = PlaybackSourceContext.LocalMediaLocation("content://media/external/audio/media/7")) }
        val b = a.copy(occurrenceId = PlaybackQueueEntryId("b"))
        val c = a.copy(occurrenceId = PlaybackQueueEntryId("c"))
        return DurableAudioSession(listOf(a,b,c), listOf(c.occurrenceId,a.occurrenceId,b.occurrenceId), b.occurrenceId, 73_000)
    }

    @Test fun restorePublishesMetadataAndNativeCursorPausedWithoutPreparingAudio() {
        Harness().use { h ->
            assertTrue(h.coordinator.restoreSessionIfEmpty(saved()))
            h.pump()
            assertEquals(listOf("a","b","c"), h.coordinator.snapshot.queueEntries.map { it.occurrenceId.value })
            assertEquals("b", h.player.currentMediaItem!!.mediaId)
            assertEquals(73_000L, h.player.currentPosition)
            assertEquals(73_000L, h.coordinator.snapshot.positionMs)
            assertFalse(h.player.playWhenReady)
            assertFalse(h.coordinator.snapshot.isPlaying)
            assertEquals(Player.STATE_IDLE, h.player.playbackState)
            assertEquals(0, h.createdPeriods)
            assertEquals(saved().entries[1].presentation.title, h.player.currentMediaItem!!.mediaMetadata.title)
        }
    }

    @Test fun explicitPlayActuallyAttachesAndAdvancesFromRestoredPosition() {
        Harness().use { h ->
            assertTrue(h.coordinator.restoreSessionIfEmpty(saved()))
            h.play()
            h.await { h.player.isPlaying && h.player.currentPosition >= 73_100 }
            assertEquals("b", h.player.currentMediaItem!!.mediaId)
            assertTrue(h.createdSources > 0)
            assertNull(h.player.playerError)
        }
    }

    @Test fun exactShuffleIsAppliedToNativeTimelineWithoutGeneratingNewOrder() {
        Harness(PlaybackMode.Shuffle).use { h ->
            assertTrue(h.coordinator.restoreSessionIfEmpty(saved()))
            val timeline = h.player.currentTimeline
            assertEquals(2, timeline.getFirstWindowIndex(true))
            assertEquals(0, timeline.getNextWindowIndex(2, Player.REPEAT_MODE_OFF, true))
            assertEquals(1, timeline.getNextWindowIndex(0, Player.REPEAT_MODE_OFF, true))
            assertTrue(h.coordinator.navigateManually(PlaybackTraversalCommand.ExplicitNext))
            assertEquals("c", h.coordinator.snapshot.currentOccurrence!!.occurrenceId.value)
        }
    }

    @Test fun liveNewSessionAndExplicitEmptyClearEachWinOverLateRestore() {
        Harness().use { h ->
            assertTrue(h.coordinator.replaceQueue(listOf(traversalEntry("new")), 0, false))
            val selected = h.player.currentMediaItem!!.mediaId
            assertFalse(h.coordinator.restoreSessionIfEmpty(saved()))
            assertEquals(selected, h.player.currentMediaItem!!.mediaId)
            assertTrue(h.coordinator.clearQueue())
            assertFalse(h.coordinator.restoreSessionIfEmpty(saved()))
        }
        Harness().use { h ->
            assertTrue(h.coordinator.clearQueue())
            assertFalse(h.coordinator.restoreSessionIfEmpty(saved()))
        }
    }

    @Test fun alreadyRestoredServiceDoesNotReloadOrPauseLivePlayback() {
        Harness().use { h ->
            assertTrue(h.coordinator.restoreSessionIfEmpty(saved()))
            h.play(); h.await { h.player.isPlaying }
            assertFalse(h.coordinator.restoreSessionIfEmpty(saved()))
            assertTrue(h.player.playWhenReady)
        }
    }

    @Test fun eachModeUsesExistingPreferenceAndManualWrappingWithoutAutomaticLooping() {
        for (mode in PlaybackMode.entries) Harness(mode).use { h ->
            assertTrue(h.coordinator.restoreSessionIfEmpty(saved()))
            assertEquals(mode, h.coordinator.snapshot.playbackMode)
            assertEquals(if (mode == PlaybackMode.SingleRepeat) Player.REPEAT_MODE_ONE else Player.REPEAT_MODE_OFF, h.player.repeatMode)
            assertTrue(h.coordinator.navigateManually(PlaybackTraversalCommand.ExplicitPrevious))
            assertTrue(h.coordinator.navigateManually(PlaybackTraversalCommand.ExplicitNext))
            assertEquals("b", h.coordinator.snapshot.currentOccurrence!!.occurrenceId.value)
        }
    }

    @Test fun removingAndEnqueueingAfterRestoreKeepOccurrenceIdentitiesDistinct() {
        Harness().use { h ->
            assertTrue(h.coordinator.restoreSessionIfEmpty(saved()))
            assertTrue(h.coordinator.removeOccurrence(PlaybackQueueEntryId("a")))
            assertTrue(h.coordinator.enqueueNext(listOf(saved().entries.first())))
            assertEquals(3, h.coordinator.snapshot.queueEntries.size)
            assertEquals(3, h.coordinator.snapshot.queueEntries.map { it.occurrenceId }.toSet().size)
            assertEquals("b", h.coordinator.snapshot.currentOccurrence!!.occurrenceId.value)
        }
    }

    @Test fun remoteRestoreDoesNoLookupUntilPlayThenUsesOriginalBackendAndCheckpoint() {
        for (backend in KugouBackend.entries) Harness(remoteBackend = backend).use { h ->
            val song = saved().entries.first().song!!.copy(id = RemoteCatalogRef(RemoteCatalogProvider.Kugou, RemoteCatalogEntityKind.Song,"7").canonicalId())
            val entry = PlaybackQueueEntry(PlaybackQueueEntryId("remote"), song, PlaybackQueueSource.RemoteCatalog,
                remoteBinding = KugouRemoteBinding(KugouBackendProvenance.Known(backend), KugouNativeIdentity(KugouNativeIdentityRole.MIX_SONG_ID,"7")))
            assertTrue(h.coordinator.restoreSessionIfEmpty(DurableAudioSession(listOf(entry), listOf(entry.occurrenceId), entry.occurrenceId,73_000)))
            h.pump()
            assertEquals(0, h.remoteCalls)
            assertEquals(0, h.createdSources)
            h.play()
            h.await { h.player.isPlaying && h.registry.isAttached(entry.occurrenceId) && h.player.currentPosition >= 73_100 }
            assertEquals(1, h.remoteCalls)
            assertEquals(backend, h.seenBackend)
            assertEquals("remote", h.player.currentMediaItem!!.mediaId)
        }
    }

    @Test fun pausedSeekBeforePlayUsesLatestNativePosition() {
        Harness().use { h ->
            assertTrue(h.coordinator.restoreSessionIfEmpty(saved()))
            h.player.seekTo(91_000); h.pump()
            h.play(); h.await { h.player.isPlaying && h.player.currentPosition >= 91_100 }
        }
    }

    @Test fun invalidRestoreLeavesNormalNewQueueUsable() {
        Harness().use { h ->
            assertFalse(h.coordinator.restoreSessionIfEmpty(saved().copy(entries = emptyList())))
            assertTrue(h.coordinator.replaceQueue(listOf(traversalEntry("new")),0,false))
            assertEquals(1,h.coordinator.snapshot.queueEntries.size)
        }
    }

    @Test fun failedNewQueueRollsBackRestoredIdleTimelineAndNonzeroPosition() {
        Harness().use { h ->
            assertTrue(h.coordinator.restoreSessionIfEmpty(saved()))
            h.failNextPolicy = true
            assertFalse(h.coordinator.replaceQueue(listOf(traversalEntry("replacement")),0,true))
            h.pump()
            assertEquals("b",h.player.currentMediaItem!!.mediaId)
            assertEquals(73_000L,h.player.currentPosition)
            assertEquals(Player.STATE_IDLE,h.player.playbackState)
            assertFalse(h.player.playWhenReady)
            assertEquals(0,h.createdPeriods)
        }
    }

    @Test fun privateCloudRestoresLazilyAndAttachesFromCheckpoint() {
        Harness(cloudEnabled=true).use { h ->
            val cloud=cloudTestEntry().copy(presentation=PlaybackPresentation("Cloud title","Cloud artist",durationMs=180_000))
            assertTrue(h.coordinator.restoreSessionIfEmpty(DurableAudioSession(listOf(cloud),listOf(cloud.occurrenceId),cloud.occurrenceId,73_000)))
            h.pump();assertEquals(0,h.cloudCalls)
            h.play();h.await{h.player.isPlaying && h.registry.isAttached(cloud.occurrenceId) && h.player.currentPosition>=73_100}
            assertEquals(1,h.cloudCalls)
        }
    }

    @Test fun differentCloudAccountNeverRequestsOriginalResourceOrDropsPublicEntries() {
        Harness(cloudEnabled=true).use { h ->
            val cloud=cloudTestEntry()
            h.cloudContext=h.cloudContext.copy(accountIdentity=com.wenking.samoyedmusic.feature.account.auth.AccountIdentity(
                com.wenking.samoyedmusic.feature.account.auth.AccountProvider.KUGOU,"different-user"))
            val local=saved().entries.first()
            assertTrue(h.coordinator.restoreSessionIfEmpty(DurableAudioSession(listOf(cloud,local),listOf(cloud.occurrenceId,local.occurrenceId),cloud.occurrenceId,100)))
            h.play();h.pump()
            assertEquals(0,h.cloudCalls)
            assertEquals(2,h.coordinator.snapshot.queueEntries.size)
            assertEquals(local,h.coordinator.snapshot.queueEntries[1])
            assertTrue(h.coordinator.snapshot.error is PlaybackError.SourceUnavailable)
        }
    }

    @Test fun latestPlayWinsAfterPauseWhileRestoredCloudIsResolving() {
        Harness(cloudEnabled=true, delayedCloud=true).use { h ->
            val cloud=cloudTestEntry().copy(presentation=PlaybackPresentation("Cloud title","Cloud artist",durationMs=180_000))
            assertTrue(h.coordinator.restoreSessionIfEmpty(DurableAudioSession(listOf(cloud),listOf(cloud.occurrenceId),cloud.occurrenceId,73_000)))
            h.play();h.pump()
            h.player.pause();h.coordinator.onPauseRequested();h.pump()
            h.play();h.resolveCloud()
            h.await { h.player.playbackState==Player.STATE_READY }
            assertTrue("Latest explicit Play must survive deferred position restoration",h.player.playWhenReady)
            h.await {h.player.isPlaying && h.player.currentPosition>=73_100}
        }
    }

    @Test fun pauseWhileCloudResolvesKeepsLatestSeekPaused() {
        Harness(cloudEnabled=true, delayedCloud=true).use { h ->
            val cloud=cloudTestEntry().copy(presentation=PlaybackPresentation("Cloud title","Cloud artist",durationMs=180_000))
            assertTrue(h.coordinator.restoreSessionIfEmpty(DurableAudioSession(listOf(cloud),listOf(cloud.occurrenceId),cloud.occurrenceId,73_000)))
            h.play();h.player.seekTo(91_000);h.pump()
            h.player.pause();h.coordinator.onPauseRequested();h.resolveCloud()
            h.await { h.player.playbackState==Player.STATE_READY && h.player.currentPosition>=91_000 }
            assertFalse(h.player.playWhenReady)
            assertFalse(h.player.isPlaying)
        }
    }

    @Test fun pendingCloudCheckpointSurvivesPauseAndFreshDiskStore()=runBlocking {
        val directory=kotlin.io.path.createTempDirectory("pending-audio-session").toFile()
        val scope=CoroutineScope(SupervisorJob()+Dispatchers.Default)
        val persistence=AudioSessionPersistence(AtomicAudioSessionStore(directory),scope)
        try {
            Harness(cloudEnabled=true,delayedCloud=true,persistence=persistence).use { h ->
                val cloud=cloudTestEntry().copy(presentation=PlaybackPresentation("Cloud title","Cloud artist",durationMs=180_000))
                assertTrue(h.coordinator.restoreSessionIfEmpty(DurableAudioSession(listOf(cloud),listOf(cloud.occurrenceId),cloud.occurrenceId,73_000)))
                persistence.flush()
                h.play();h.pump();h.player.pause();h.coordinator.onPauseRequested();h.pump();persistence.flush()
                println("PENDING_CLOUD_DISK native=${h.player.currentPosition} durable=${AtomicAudioSessionStore(directory).read()?.positionMs}")
                assertEquals(73_000L,AtomicAudioSessionStore(directory).read()!!.positionMs)
            }
        } finally {scope.cancel();directory.listFiles()?.forEach{it.delete()};directory.delete()}
    }

    private class Harness(mode: PlaybackMode = PlaybackMode.Sequential, remoteBackend: KugouBackend? = null,cloudEnabled:Boolean=false,
        delayedCloud:Boolean=false,persistence:AudioSessionPersistence?=null) : AutoCloseable {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val registry = DeferredRemoteMediaSourceRegistry()
        var createdSources = 0
        var createdPeriods = 0
        var remoteCalls = 0
        var seenBackend: KugouBackend? = null
        var failNextPolicy = false
        var cloudCalls=0
        var cloudContext=cloudTestContext()
        private val cloudDelivery=CompletableDeferred<CloudPlaybackSourceResult>()
        private val cloud=if(!cloudEnabled)null else CloudPlaybackSourceStateMachine(scope,CloudPlaybackSourceRepository{_,_->
            cloudCalls++
            if(delayedCloud) cloudDelivery.await() else CloudPlaybackSourceResult.Success(RemotePlayableSource("https://probe.invalid/cloud",null))
        },{cloudContext})
        private val server = if(remoteBackend == KugouBackend.LITE) TestWaveServer() else null
        private val remoteUri = server?.uri ?: "https://audio.invalid/fresh"
        private val factory = object : ForwardingMediaSourceFactory(DefaultMediaSourceFactory(RuntimeEnvironment.getApplication())) {
            override fun createMediaSource(mediaItem: MediaItem): MediaSource {
                createdSources++
                return object : WrappingMediaSource(SilenceMediaSource(240_000_000L)) {
                    override fun getMediaItem() = mediaItem
                    override fun createPeriod(id: MediaSource.MediaPeriodId, allocator: androidx.media3.exoplayer.upstream.Allocator, startPositionUs: Long): MediaPeriod {
                        createdPeriods++
                        return super.createPeriod(id, allocator, startPositionUs)
                    }
                    override fun onChildSourceInfoRefreshed(timeline: androidx.media3.common.Timeline) {
                        refreshSourceInfo(TimelineWithUpdatedMediaItem.create(timeline, mediaItem))
                    }
                }
            }
        }
        val player = ExoPlayer.Builder(RuntimeEnvironment.getApplication()).setMediaSourceFactory(DeferredRemoteMediaSourceFactory(factory, registry)).build()
        private val remote = if(remoteBackend == null) null else RemotePlaybackSourceStateMachine(scope, RemotePlaybackSourceRepository { request ->
            remoteCalls++; seenBackend = request.remoteBinding?.provenance?.backendOrNull
            RemotePlaybackSourceResult.Success(RemotePlayableSource(remoteUri,AudioQuality.Standard,
                guard = if(remoteBackend == KugouBackend.LITE) object : RemotePlaybackSourceGuard {
                    override val exactUri = remoteUri
                    override fun isCurrent() = true
                } else null))
        })
        var shuffleCalls = 0
        private val nativeEngine = Media3PlaybackEngine(player)
        private val engine = object : PlaybackEngine by nativeEngine {
            override fun applyTimelinePolicy(policy: Media3TimelinePolicy) {
                if(failNextPolicy) {failNextPolicy=false; error("synthetic timeline policy failure")}
                nativeEngine.applyTimelinePolicy(policy)
            }
        }
        val coordinator = ServicePlaybackCoordinator(engine, shuffleOrderGenerator = ShuffleOrderGenerator { shuffleCalls++; it.reversed() },
            remoteSourceStateMachine = remote, remoteMaterializationRegistry = registry,
            cloudSourceStateMachine=cloud,
            sessionPersistence=persistence,
            modePreferenceStore = object : PlaybackModePreferenceStore { override fun read()=mode; override fun write(mode: PlaybackMode)=true })
        fun play() { player.play(); coordinator.onPlayRequested() }
        fun resolveCloud(){cloudDelivery.complete(CloudPlaybackSourceResult.Success(RemotePlayableSource("https://probe.invalid/cloud",null)))}
        fun pump() { ShadowLooper.getAllLoopers().forEach { runCatching { Shadows.shadowOf(it).idleFor(java.time.Duration.ofMillis(10)) } } }
        fun await(condition: () -> Boolean) {
            val deadline = System.nanoTime() + 5_000_000_000L
            while(!condition()) { assertTrue("state=${player.playbackState} position=${player.currentPosition} error=${player.playerError} calls=$remoteCalls sources=$createdSources periods=$createdPeriods remote=${coordinator.snapshot.currentOccurrence?.let { remote?.stateFor(it.occurrenceId) }} attached=${coordinator.snapshot.currentOccurrence?.let { registry.isAttached(it.occurrenceId) }}",System.nanoTime()<deadline); pump(); Thread.sleep(5) }
        }
        override fun close() { coordinator.release(); remote?.release(); cloud?.release(); scope.cancel(); player.release(); server?.close() }
    }

    /** Real guarded Lite transport uses loopback WAV/Range, without invoking a live provider. */
    private class TestWaveServer : AutoCloseable {
        private val bytes = java.nio.ByteBuffer.allocate(44+180*8000*2).order(java.nio.ByteOrder.LITTLE_ENDIAN).apply {
            put("RIFF".toByteArray());putInt(capacity()-8);put("WAVEfmt ".toByteArray());putInt(16)
            putShort(1);putShort(1);putInt(8000);putInt(16000);putShort(2);putShort(16)
            put("data".toByteArray());putInt(capacity()-44)
        }.array()
        private val server = com.sun.net.httpserver.HttpServer.create(java.net.InetSocketAddress("127.0.0.1",0),0).apply {
            createContext("/audio.wav") { exchange ->
                val start=exchange.requestHeaders.getFirst("Range")?.substringAfter("bytes=")?.substringBefore('-')?.toIntOrNull() ?: 0
                runCatching {
                    exchange.responseHeaders.add("Content-Type","audio/wav")
                    exchange.responseHeaders.add("Accept-Ranges","bytes")
                    if(start>0)exchange.responseHeaders.add("Content-Range","bytes $start-${bytes.lastIndex}/${bytes.size}")
                    exchange.sendResponseHeaders(if(start>0)206 else 200,(bytes.size-start).toLong())
                    exchange.responseBody.use { it.write(bytes,start,bytes.size-start) }
                }
                exchange.close()
            };start()
        }
        val uri get()="http://127.0.0.1:${server.address.port}/audio.wav"
        override fun close() {server.stop(0)}
    }
}
