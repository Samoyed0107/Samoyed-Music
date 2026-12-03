package com.wenking.samoyedmusic.playback

import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.analytics.AnalyticsListener
import androidx.media3.exoplayer.source.LoadEventInfo
import androidx.media3.exoplayer.source.MediaLoadData
import com.wenking.samoyedmusic.core.model.*
import com.wenking.samoyedmusic.core.remote.*
import java.io.BufferedReader
import java.io.IOException
import java.io.InputStreamReader
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.time.Duration
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import kotlin.concurrent.thread
import kotlinx.coroutines.*
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowLooper

/** Actual ExoPlayer/ProgressiveMediaPeriod/Loader and TCP sockets; no fake playback engine. */
@RunWith(RobolectricTestRunner::class)
@Config(manifest = Config.NONE, sdk = [33])
@UnstableApi
class PlaybackPeriodIsolationTest {
    @Test
    fun freshBudgetReopensOnlyAfterAttachedPlaybackProgressAndSeekDoesNotCount() {
        Fixture(failRequest = { it <= 2 }).use { h ->
            h.server.allowFault.countDown()
            h.start(playWhenReady = false)
            h.await("fresh current source") { h.resolutions.get() == 2 && h.player.playbackState == Player.STATE_READY }
            assertEquals(1, h.owner.automaticFreshSourceRetryCountFor(h.id))
            h.player.pause()
            h.player.seekTo(1_000)
            h.await("paused seek READY") { !h.player.playWhenReady &&
                h.player.playbackState == Player.STATE_READY && h.player.currentPosition == 1_000L }
            h.coordinator.sampleAndExpireRemoteSources()
            assertEquals("seek and paused READY are not successful recovery", 1,
                h.owner.automaticFreshSourceRetryCountFor(h.id))
            h.player.play()
            h.await("recovered source actually plays") { h.player.isPlaying }
            val actualStart = h.player.currentPosition
            h.await("progress establishes recovery from actual start=$actualStart") {
                h.coordinator.sampleAndExpireRemoteSources()
                h.owner.automaticFreshSourceRetryCountFor(h.id) == 0 && h.player.currentPosition - actualStart >= 1_000L
            }
            assertTrue("actualStart=$actualStart actual=${h.player.currentPosition}",
                h.player.currentPosition - actualStart >= 1_000L)
            println("PROGRESS_PROOF start=$actualStart actual=${h.player.currentPosition} " +
                "generation=${h.registry.generationFor(h.id)} attempt=${h.owner.attemptIdFor(h.id)} " +
                "discontinuity=${h.engine.diagnosticDiscontinuityGeneration} state=${h.player.playbackState}")
            assertEquals(2, h.resolutions.get())
        }
    }

    @Test
    fun futureHeaderEofDoesNotReplaceHealthyCurrentAndRecoversInItsOwnPeriod() {
        Fixture(failRequest = { it == 2 }).use { h ->
            h.start(playWhenReady = false)
            h.await("buffered current and future load") { h.player.playbackState == Player.STATE_READY && h.server.requests.get() >= 2 }
            h.player.play()
            h.await("current playing before fault") { h.player.isPlaying && h.player.currentPosition >= 200 }
            val before = h.player.currentPosition
            h.server.allowFault.countDown()
            h.await("future fault while current playing", advanceMs = 0) { h.loadErrors.isNotEmpty() }
            assertTrue("fault must precede current boundary", h.failurePositions.first() < 7_000)
            h.await("future error and retry") { h.loadErrors.isNotEmpty() && h.completed.size >= 2 }
            assertTrue("failure must belong to a different real period", h.loadErrors.first() != h.firstPeriod)
            assertEquals("future failure must not replace current source", 0L, h.registry.generationFor(h.id))
            assertEquals("future failure must not spend fresh resolver budget", 1, h.resolutions.get())
            assertNull(h.player.playerError)
            assertTrue(h.player.playWhenReady)
            h.await("current position continues") { h.player.currentPosition >= before + 500 }
            assertEquals(0, h.audioReleases.get())
            println("PERIOD_PROOF intermittent current=${h.firstPeriod} failed=${h.loadErrors} " +
                "completed=${h.completed} position=${h.player.currentPosition} generation=${h.registry.generationFor(h.id)}")
        }
    }

    @Test
    fun intermittentHeaderEofAcrossThreeLoopsKeepsTheSameSourceAndBudget() {
        Fixture(failRequest = { it > 1 && it % 2 == 0 }).use { h ->
            h.start(playWhenReady = false)
            h.await("future created") { h.player.playbackState == Player.STATE_READY && h.server.requests.get() >= 2 }
            h.server.allowFault.countDown()
            h.await("first future recovered") { h.completed.size >= 2 }
            h.player.play()
            h.await("three repeats survive intermittent faults") { h.transitionPositions.size >= 3 && h.completed.size >= 4 }
            assertTrue(h.loadErrors.distinct().size >= 3)
            assertEquals(0L, h.registry.generationFor(h.id))
            assertEquals(1, h.resolutions.get())
            assertEquals(0, h.owner.automaticFreshSourceRetryCountFor(h.id))
            assertNull(h.player.playerError)
            assertTrue(h.player.playWhenReady)
            println("PERIOD_PROOF repeated errors=${h.loadErrors} completed=${h.completed} transitions=${h.transitionPositions}")
        }
    }

    @Test
    fun persistentFutureFailureIsBoundedAndManualPlayRecoversWithoutASecondClick() {
        val offline = AtomicBoolean(true)
        Fixture(failRequest = { it >= 2 && offline.get() }).use { h ->
            h.start(playWhenReady = false)
            h.await("future created") { h.player.playbackState == Player.STATE_READY && h.server.requests.get() >= 2 }
            h.server.allowFault.countDown()
            h.await("future task exhausts its one retry") { h.loadErrors.size >= 2 }
            assertEquals(0L, h.registry.generationFor(h.id))
            assertNull(h.player.playerError)
            assertEquals(3, h.server.requests.get())
            h.player.play()
            h.await("fresh budget eventually exhausted") { h.owner.stateFor(h.id) is RemotePlaybackSourceState.Failed }
            assertEquals(2, h.resolutions.get())
            assertEquals(5, h.server.requests.get())
            assertTrue("healthy current reached boundary", h.transitionPositions.any { it >= 7_900 })
            offline.set(false)
            h.coordinator.onPlayRequested()
            h.await("manual recovery attaches and plays") { h.registry.isAttached(h.id) && h.player.isPlaying }
            val position = h.player.currentPosition
            h.await("manual source advances") { h.player.currentPosition > position + 200 }
            assertEquals(3, h.resolutions.get())
            assertNull(h.player.playerError)
            println("PERIOD_PROOF bounded manual requests=${h.server.requests} resolutions=${h.resolutions} pos=${h.player.currentPosition}")
        }
    }

    @Test
    fun releasingFuturePeriodBeforeItsDelayedHeaderEofCannotReviveClearedQueue() {
        Fixture(failRequest = { it >= 2 }).use { h ->
            h.start(playWhenReady = false)
            h.await("pending future socket") { h.player.playbackState == Player.STATE_READY && h.server.requests.get() >= 2 }
            val oldId = h.id
            assertTrue(h.coordinator.clearQueue())
            h.server.allowFault.countDown()
            h.await("native release drains") { h.player.currentTimeline.isEmpty && !h.player.isPlaying }
            repeat(20) { h.pump(10) }
            assertNull(h.registry.generationFor(oldId))
            assertTrue(h.coordinator.snapshot.queueEntries.isEmpty())
            assertEquals(1, h.resolutions.get())
            assertFalse(h.player.isPlaying)
            assertNull(h.player.playerError)
        }
    }

    @Test
    fun freshRecoveryAtRepeatBoundaryUsesNewPeriodPositionAndKeepsLatestPause() {
        Fixture(failRequest = { it == 2 || it == 3 }, holdFresh = true).use { h ->
            h.start(playWhenReady = false)
            h.await("future created") { h.player.playbackState == Player.STATE_READY && h.server.requests.get() >= 2 }
            h.server.allowFault.countDown()
            h.await("future terminal load") { h.loadErrors.size == 2 }
            h.player.play()
            h.await("fresh resolution at repeat boundary", advanceMs = 1) {
                // Model PlaybackService's periodic checkpoint sampling throughout the old loop.
                h.coordinator.sampleAndExpireRemoteSources()
                h.resolutions.get() == 2
            }
            h.player.pause()
            h.coordinator.onPauseRequested()
            h.freshReady.complete(Unit)
            h.await("new source delivered while paused") {
                h.registry.isAttached(h.id) && h.coordinator.freshRemoteRecoveryOccurrenceId() == null
            }
            assertTrue("next loop must resume near zero, actual=${h.player.currentPosition}", h.player.currentPosition < 250)
            assertFalse(h.player.playWhenReady)
            assertEquals(1L, h.registry.generationFor(h.id))
        }
    }

    @Test
    fun nativeExhaustionOfFuturePrepareWaitsUntilCurrentAudioBoundary() {
        Fixture(failRequest = { it >= 2 }, observeApplicationFailure = false).use { h ->
            h.start(playWhenReady = false)
            h.await("buffered current and future load") { h.player.playbackState == Player.STATE_READY && h.server.requests.get() >= 2 }
            h.server.allowFault.countDown()
            h.await("native load failed") { h.loadErrors.isNotEmpty() }
            assertNull(h.player.playerError)
            h.player.play()
            h.await("native terminal failure at boundary") { h.player.playerError != null }
            assertTrue("future fault occurs while current has valid audio: ${h.failurePositions}",
                h.failurePositions.first() < 7_000)
            assertTrue("current must reach its natural repeat boundary: ${h.transitionPositions}",
                h.player.currentPosition >= 7_900 || h.transitionPositions.any { it >= 7_900 })
            assertEquals(0L, h.registry.generationFor(h.id))
            assertEquals(1, h.resolutions.get())
            println("PERIOD_PROOF native-final position=${h.player.currentPosition} failed=${h.loadErrors} " +
                "error=${h.player.playerError?.errorCodeName} requests=${h.server.requests.get()}")
        }
    }

    @Test
    fun currentTcpBreakThenResolverFailureRecoversWithoutAnyNewNetworkCallback() {
        Fixture(failRequest = { false }, bodyFault = true, resolverFailOnce = true, ordinaryAuto = true).use { h ->
            h.start(playWhenReady = false)
            h.await("partial current response ready") { h.player.playbackState == Player.STATE_READY }
            h.player.play()
            h.await("current playing before body interruption", advanceMs = 1) {
                h.coordinator.sampleAndExpireRemoteSources()
                h.player.isPlaying && h.player.currentPosition >= 400
            }
            val minimumCheckpoint = h.player.currentPosition
            h.server.allowFault.countDown()
            h.await("first app resolver actually failed") {
                h.coordinator.sampleAndExpireRemoteSources()
                h.resolutions.get() == 2 && h.owner.stateFor(h.id) is RemotePlaybackSourceState.Failed
            }
            assertTrue(h.player.playWhenReady)
            assertEquals(1L, h.registry.generationFor(h.id))
            h.await("second bounded recovery attaches") {
                h.coordinator.sampleAndExpireRemoteSources()
                h.resolutions.get() == 3 && h.registry.isAttached(h.id) && h.player.isPlaying
            }
            val resumed = h.player.currentPosition
            assertTrue("checkpoint minimum=$minimumCheckpoint resumed=$resumed", resumed >= minimumCheckpoint)
            h.await("actual recovered source progresses") {
                h.coordinator.sampleAndExpireRemoteSources()
                h.player.currentPosition >= resumed + 1_100L
            }
            assertEquals(3, h.resolutions.get())
            assertEquals(2L, h.registry.generationFor(h.id))
            assertEquals("initial cut plus the native retry rejection", 2, h.server.faults.get())
            assertNull(h.player.playerError)
            h.await("same occurrence actually repeats and stays healthy") {
                h.coordinator.sampleAndExpireRemoteSources()
                h.transitionPositions.isNotEmpty() && h.player.isPlaying && h.player.currentPosition >= 1_100L
            }
            assertEquals(3, h.resolutions.get())
            println("LIVENESS_TCP_PROOF minimum=$minimumCheckpoint resumed=$resumed actual=${h.player.currentPosition} " +
                "requests=${h.server.requests} faults=${h.server.faults} resolutions=${h.resolutions} " +
                "generation=${h.registry.generationFor(h.id)} attempt=${h.owner.attemptIdFor(h.id)} " +
                "periods=${h.completed} transitions=${h.transitionPositions}")
        }
    }

    @Test
    fun userPauseAfterActualTcpAndResolverFailureCancelsAutomaticRetry() {
        Fixture(failRequest = { false }, bodyFault = true, resolverFailOnce = true, ordinaryAuto = true).use { h ->
            h.start(playWhenReady = false)
            h.await("current partially buffered") { h.player.playbackState == Player.STATE_READY }
            h.player.play(); h.server.allowFault.countDown()
            h.await("resolver failed") {
                h.coordinator.sampleAndExpireRemoteSources()
                h.resolutions.get() == 2 && h.owner.stateFor(h.id) is RemotePlaybackSourceState.Failed
            }
            h.coordinator.onPauseRequested(); h.player.pause()
            repeat(400) { h.pump(10); h.coordinator.sampleAndExpireRemoteSources() }
            assertEquals(2, h.resolutions.get())
            assertFalse(h.player.playWhenReady)
            assertFalse(h.player.isPlaying)
            println("LIVENESS_PAUSE_PROOF resolutions=${h.resolutions} faults=${h.server.faults} " +
                "generation=${h.registry.generationFor(h.id)} pwr=${h.player.playWhenReady}")
        }
    }

    @Test
    fun nativeHeaderFreshResolverFailureFallsBackToBoundedOrdinaryRecovery() {
        Fixture(failRequest = { it <= 2 }, resolverFailOnce = true, ordinaryAuto = true).use { h ->
            h.server.allowFault.countDown(); h.start()
            h.await("Fresh resolver terminal failure") {
                h.resolutions.get() == 2 && h.owner.stateFor(h.id) is RemotePlaybackSourceState.Failed
            }
            h.await("ordinary recovery after Fresh failure attaches") {
                h.coordinator.sampleAndExpireRemoteSources()
                h.resolutions.get() == 3 && h.registry.isAttached(h.id) && h.player.isPlaying
            }
            val position = h.player.currentPosition
            h.await("real source advances after mixed recovery") {
                h.coordinator.sampleAndExpireRemoteSources()
                h.player.currentPosition >= position + 1_100L
            }
            assertEquals(3, h.resolutions.get())
            assertEquals(2L, h.registry.generationFor(h.id))
            assertNull(h.player.playerError)
            println("FRESH_FAILED_TCP_PROOF resolutions=${h.resolutions} generation=${h.registry.generationFor(h.id)} " +
                "attempt=${h.owner.attemptIdFor(h.id)} actual=${h.player.currentPosition} requests=${h.server.requests}")
        }
    }

    private class Fixture(
        failRequest: (Int) -> Boolean,
        observeApplicationFailure: Boolean = true,
        holdFresh: Boolean = false,
        bodyFault: Boolean = false,
        resolverFailOnce: Boolean = false,
        ordinaryAuto: Boolean = false,
    ) : AutoCloseable {
        val server = FaultServer(failRequest, bodyFault)
        val registry = DeferredRemoteMediaSourceRegistry()
        val context = RuntimeEnvironment.getApplication()
        val player = ExoPlayer.Builder(context)
            .setMediaSourceFactory(createPlaybackMediaSourceFactory(DefaultDataSource.Factory(context), registry))
            .setLoadControl(DefaultLoadControl.Builder().setBufferDurationsMs(2_000, 12_000, 100, 100).build())
            .build()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val resolutions = AtomicInteger()
        val freshReady = CompletableDeferred<Unit>()
        val owner = RemotePlaybackSourceStateMachine(scope, repository = {
            val resolution = resolutions.incrementAndGet()
            if (resolution > 1 && holdFresh) freshReady.await()
            if (resolverFailOnce && resolution == 2) return@RemotePlaybackSourceStateMachine RemotePlaybackSourceResult.Failure(
                RemotePlaybackSourceFailure.Transport(RemoteDataError.Network, automaticRecoveryAllowed = true))
            RemotePlaybackSourceResult.Success(RemotePlayableSource(server.uri, AudioQuality.Standard,
                guard = object : RemotePlaybackSourceGuard {
                    override val exactUri = server.uri
                    private var current = true
                    override fun isCurrent() = current
                    override fun retire() { current = false }
                }))
        })
        val engine = Media3PlaybackEngine(player)
        private var recoveryClockMs = 0L
        val coordinator = ServicePlaybackCoordinator(engine,
            remoteSourceStateMachine = owner, remoteMaterializationRegistry = registry,
            postRemoteRecovery = { action -> if (ordinaryAuto) android.os.Handler(player.applicationLooper).post { action() } },
            hasValidatedNetwork = { ordinaryAuto }, recoveryNowMs = { recoveryClockMs })
        val id get() = checkNotNull(coordinator.snapshot.currentOccurrence).occurrenceId
        val loadErrors = CopyOnWriteArrayList<Long>()
        val completed = CopyOnWriteArrayList<Long>()
        val audioReleases = AtomicInteger()
        val failurePositions = CopyOnWriteArrayList<Long>()
        val transitionPositions = CopyOnWriteArrayList<Long>()
        var firstPeriod: Long? = null

        init {
            if (!observeApplicationFailure) registry.setSourceOpenFailureObserver(null)
            player.addAnalyticsListener(object : AnalyticsListener {
                override fun onLoadStarted(eventTime: AnalyticsListener.EventTime, info: LoadEventInfo, data: MediaLoadData) {
                    if (firstPeriod == null) firstPeriod = eventTime.mediaPeriodId?.windowSequenceNumber
                }
                override fun onLoadCompleted(eventTime: AnalyticsListener.EventTime, info: LoadEventInfo, data: MediaLoadData) {
                    eventTime.mediaPeriodId?.windowSequenceNumber?.let(completed::add)
                }
                override fun onLoadError(eventTime: AnalyticsListener.EventTime, info: LoadEventInfo,
                    data: MediaLoadData, error: IOException, wasCanceled: Boolean) {
                    eventTime.mediaPeriodId?.windowSequenceNumber?.let(loadErrors::add)
                    failurePositions += eventTime.currentPlaybackPositionMs
                }
                override fun onAudioTrackReleased(eventTime: AnalyticsListener.EventTime,
                    config: androidx.media3.exoplayer.audio.AudioSink.AudioTrackConfig) { audioReleases.incrementAndGet() }
            })
            player.addListener(object : Player.Listener {
                override fun onPositionDiscontinuity(oldPosition: Player.PositionInfo,
                    newPosition: Player.PositionInfo, reason: Int) {
                    if (reason == Player.DISCONTINUITY_REASON_AUTO_TRANSITION) transitionPositions += oldPosition.positionMs
                }
            })
        }

        fun start(playWhenReady: Boolean = true) {
            val nativeId = "period-isolation"
            val ref = RemoteCatalogRef(RemoteCatalogProvider.Kugou, RemoteCatalogEntityKind.Song, nativeId)
            val entry = PlaybackQueueEntry(PlaybackQueueEntryId(nativeId), Song(
                id = ref.canonicalId(), hash = "0123456789abcdef0123456789abcdef", title = "Period isolation",
                artist = "Test", album = null, artworkUrl = null, durationMs = 8_000,
                quality = AudioQuality.Standard, playbackAccess = PlaybackAccess.Free),
                source = PlaybackQueueSource.RemoteCatalog, sourceContext = PlaybackSourceContext.RemoteResolution,
                remoteBinding = KugouRemoteBinding(KugouBackendProvenance.Known(KugouBackend.LITE),
                    KugouNativeIdentity(KugouNativeIdentityRole.MIX_SONG_ID, nativeId)))
            assertTrue(coordinator.replaceQueue(listOf(entry), 0, playWhenReady))
            assertTrue(coordinator.setPlaybackMode(PlaybackMode.SingleRepeat))
        }

        fun await(label: String, advanceMs: Long = 10, condition: () -> Boolean) {
            val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(20)
            while (!condition()) {
                assertTrue("$label state=${player.playbackState} pos=${player.currentPosition} " +
                    "error=${player.playerError} resolutions=$resolutions requests=${server.requests} " +
                    "generation=${coordinator.snapshot.currentOccurrence?.occurrenceId?.let(registry::generationFor)} " +
                    "discontinuity=${engine.diagnosticDiscontinuityGeneration} periods=$completed", System.nanoTime() < deadline)
                pump(advanceMs)
            }
        }

        fun pump(advanceMs: Long) {
            recoveryClockMs += advanceMs
            ShadowLooper.getAllLoopers().forEach { runCatching { Shadows.shadowOf(it).idleFor(Duration.ofMillis(advanceMs)) } }
            Thread.sleep(2)
        }

        override fun close() {
            server.allowFault.countDown()
            coordinator.release()
            owner.release()
            scope.cancel()
            player.release()
            server.close()
        }
    }

    private class FaultServer(private val failRequest: (Int) -> Boolean, private val bodyFault: Boolean = false) : AutoCloseable {
        private val socket = ServerSocket(0, 8, InetAddress.getByName("127.0.0.1"))
        private val closed = AtomicBoolean()
        val requests = AtomicInteger()
        val faults = AtomicInteger()
        val allowFault = CountDownLatch(1)
        val uri = "http://127.0.0.1:${socket.localPort}/period.wav"
        private val wave = ByteBuffer.allocate(44 + 8 * 8_000 * 2).order(ByteOrder.LITTLE_ENDIAN)
            .put("RIFF".toByteArray()).putInt(36 + 8 * 8_000 * 2).put("WAVEfmt ".toByteArray())
            .putInt(16).putShort(1).putShort(1).putInt(8_000).putInt(16_000)
            .putShort(2).putShort(16).put("data".toByteArray()).putInt(8 * 8_000 * 2).array()
        private val worker = thread(isDaemon = true, name = "period-http-fault") {
            while (!closed.get()) {
                val client = try { socket.accept() } catch (_: IOException) { break }
                client.use { serve(it) }
            }
        }
        private fun serve(client: Socket) {
            val reader = BufferedReader(InputStreamReader(client.getInputStream()))
            reader.readLine()
            var start = 0
            while (true) {
                val line = reader.readLine() ?: break
                if (line.isEmpty()) break
                if (line.startsWith("Range:", true)) start = line.substringAfter("bytes=").substringBefore('-').toInt()
            }
            val request = requests.incrementAndGet()
            if (request >= 2) allowFault.await(10, TimeUnit.SECONDS)
            if (bodyFault && request == 2) {
                faults.incrementAndGet()
                client.getOutputStream().apply {
                    write("HTTP/1.1 503 Service Unavailable\r\nContent-Length: 0\r\nConnection: close\r\n\r\n".toByteArray()); flush()
                }
                return
            }
            if (failRequest(request)) return // Real close before response headers.
            val range = if (start > 0) "Content-Range: bytes $start-${wave.lastIndex}/${wave.size}\r\n" else ""
            val status = if (start > 0) "206 Partial Content" else "200 OK"
            runCatching {
                client.getOutputStream().apply {
                    write("HTTP/1.1 $status\r\nContent-Length: ${wave.size - start}\r\n${range}Connection: close\r\n\r\n".toByteArray())
                    if (bodyFault && request == 1) {
                        write(wave, 0, 44 + 2 * 8_000 * 2); flush()
                        // The fixture releases this latch explicitly or in close(). A second
                        // wall-clock deadline must not inject the fault before the test is ready.
                        allowFault.await()
                        faults.incrementAndGet()
                        return
                    }
                    write(wave, start, wave.size - start)
                    flush()
                }
            }
        }
        override fun close() {
            closed.set(true)
            allowFault.countDown()
            socket.close()
            worker.interrupt()
            worker.join(1_000)
        }
    }
}
