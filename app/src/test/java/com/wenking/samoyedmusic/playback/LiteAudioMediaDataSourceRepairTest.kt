package com.wenking.samoyedmusic.playback

import android.net.Uri
import androidx.media3.common.C
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.common.util.Util
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.ExoPlaybackException
import com.wenking.samoyedmusic.core.model.AudioQuality
import com.wenking.samoyedmusic.core.model.PlaybackAccess
import com.wenking.samoyedmusic.core.model.RemoteCatalogEntityKind
import com.wenking.samoyedmusic.core.model.RemoteCatalogProvider
import com.wenking.samoyedmusic.core.model.RemoteCatalogRef
import com.wenking.samoyedmusic.core.model.Song
import com.wenking.samoyedmusic.core.remote.KugouBackend
import com.wenking.samoyedmusic.core.remote.KugouBackendProvenance
import com.wenking.samoyedmusic.core.remote.KugouNativeIdentity
import com.wenking.samoyedmusic.core.remote.KugouNativeIdentityRole
import com.wenking.samoyedmusic.core.remote.KugouRemoteBinding
import com.wenking.samoyedmusic.core.remote.RemotePlayableSource
import com.wenking.samoyedmusic.core.remote.RemotePlaybackSourceFailure
import com.wenking.samoyedmusic.core.remote.RemotePlaybackSourceGuard
import com.wenking.samoyedmusic.core.remote.RemotePlaybackSourceRequest
import com.wenking.samoyedmusic.core.remote.RemotePlaybackSourceResult
import com.wenking.samoyedmusic.diagnostics.LiteAudioPlaybackDiagnostics
import com.wenking.samoyedmusic.diagnostics.PlaybackDiagnosticAttempt
import com.wenking.samoyedmusic.diagnostics.PlaybackVipRankDiagnostics
import com.wenking.samoyedmusic.playback.oem.ColorOsSessionMetadataPlayer
import java.io.BufferedReader
import java.io.IOException
import java.io.InputStreamReader
import java.net.ConnectException
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.SocketException
import java.net.SocketTimeoutException
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.charset.StandardCharsets
import java.time.Duration
import java.util.Locale
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference
import kotlin.concurrent.thread
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import okhttp3.Interceptor
import okhttp3.OkHttpClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowLooper

@RunWith(RobolectricTestRunner::class)
@Config(manifest = Config.NONE, sdk = [33])
@UnstableApi
class LiteAudioMediaDataSourceRepairTest {
    @Test
    fun headerEofReplacementResumesRealMedia3AtNonzeroCheckpoint() =
        assertHeaderEofRecovery(HeaderEofRecovery.Delayed)

    @Test
    fun headerEofWithImmediateResolutionKeepsCurrentWindowInShuffle() =
        assertHeaderEofRecovery(HeaderEofRecovery.Immediate)

    @Test
    fun realHeaderEofOnRangeReopenResumesAfterImmediateResolution() =
        assertHeaderEofRecovery(HeaderEofRecovery.TransportEof)

    @Test
    fun realHeaderEofOnSeekToZeroNeverRetriesTheOldExtractorOffset() =
        assertHeaderEofRecovery(HeaderEofRecovery.TransportEofSeekZero)

    @Test
    fun headerEofRecoveryKeepsUserPausedAtTheNewSeekPosition() =
        assertHeaderEofRecovery(HeaderEofRecovery.PausedSeek)

    @Test
    fun manualSessionPlayWhileHeaderEofIsResolvingKeepsTheCheckpoint() =
        assertHeaderEofRecovery(HeaderEofRecovery.ManualDuringResolution)

    @Test
    fun manualSessionPlayAfterIdleAndFailedHeaderEofRefreshKeepsTheCheckpoint() =
        assertHeaderEofRecovery(HeaderEofRecovery.ManualAfterFailure)

    @Test
    fun manualSessionPlayAfterFailedHeaderEofWithEndedNativeStateDoesNotRestartAtZero() =
        assertHeaderEofRecovery(HeaderEofRecovery.ManualAfterEndedFailure)

    @Test
    fun headerEofSeekThenStopWaitsForPlayAndRecreatesTheReleasedPlaceholder() =
        assertHeaderEofRecovery(HeaderEofRecovery.ManualAfterStoppedSeek)

    @Test
    fun nativePauseDuringHeaderEofRecoveryKeepsFreshSourcePaused() =
        assertHeaderEofRecovery(HeaderEofRecovery.NativePause)

    private enum class HeaderEofRecovery {
        Delayed, Immediate, TransportEof, TransportEofSeekZero, PausedSeek, ManualDuringResolution, ManualAfterFailure,
        ManualAfterEndedFailure, ManualAfterStoppedSeek, NativePause,
    }

    private fun assertHeaderEofRecovery(scenario: HeaderEofRecovery) {
        val seekZero = scenario == HeaderEofRecovery.TransportEofSeekZero
        val transportEof = scenario == HeaderEofRecovery.TransportEof || seekZero
        val immediate = transportEof || scenario == HeaderEofRecovery.Immediate
        val wave = silentWave(seconds = 180, sampleRate = if (transportEof) 48_000 else 8_000)
        val failZeroReopen = AtomicBoolean(false)
        TestServer { socket, request, headers ->
            val start = headers["range"]?.substringAfter("bytes=")?.substringBefore('-')?.toIntOrNull() ?: 0
            if (transportEof) println("RANGE_PROOF start=$start")
            if (transportEof && request.contains("/initial.wav") &&
                ((!seekZero && start >= 16_000_000) || (seekZero && start <= 44 && failZeroReopen.compareAndSet(true, false)))) return@TestServer
            val range = if (start > 0) "Content-Range: bytes $start-${wave.lastIndex}/${wave.size}\r\n" else ""
            val status = if (start > 0) "206 Partial Content" else "200 OK"
            socket.getOutputStream().apply {
                write(("HTTP/1.1 $status\r\nContent-Length: ${wave.size - start}\r\n" +
                    "${range}Connection: close\r\n\r\n").toByteArray())
                write(wave, start, wave.size - start)
                flush()
            }
        }.use { server ->
            val context = RuntimeEnvironment.getApplication()
            val registry = DeferredRemoteMediaSourceRegistry()
            val player = ExoPlayer.Builder(context)
                .setMediaSourceFactory(createPlaybackMediaSourceFactory(DefaultDataSource.Factory(context), registry))
                .setLoadControl(
                    DefaultLoadControl.Builder().setBufferDurationsMs(5_000, 10_000, 250, 500).build(),
                )
                .build()
            val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
            val resolutions = mutableListOf<CompletableDeferred<RemotePlaybackSourceResult>>()
            fun resolvedSource(name: String): RemotePlaybackSourceResult.Success {
                val uri = server.uri.replace("synthetic.mp3", "$name.wav")
                return RemotePlaybackSourceResult.Success(
                    RemotePlayableSource(uri, AudioQuality.Standard, guard = CurrentGuard(uri)),
                )
            }
            val owner = RemotePlaybackSourceStateMachine(scope, repository = {
                val result = CompletableDeferred<RemotePlaybackSourceResult>().also(resolutions::add)
                if (immediate && resolutions.size == 2) {
                    result.complete(resolvedSource("immediate"))
                }
                result.await()
            })
            val coordinator = ServicePlaybackCoordinator(
                Media3PlaybackEngine(player),
                shuffleOrderGenerator = ShuffleOrderGenerator { it },
                remoteSourceStateMachine = owner,
                remoteMaterializationRegistry = registry,
            )
            val sessionPlayer = ColorOsSessionMetadataPlayer(
                player, deferPrepare = coordinator::shouldDeferNativePrepare,
                onPauseRequested = coordinator::onPauseRequested, pauseBeforeStop = coordinator::isOrdinaryRemotePlayback,
                onStopRequested = coordinator::onStopRequested,
            )
            coordinator.setSnapshotObserver {
                sessionPlayer.updateRecoveringRemoteOccurrence(
                    coordinator.freshRemoteRecoveryOccurrenceId()?.value,
                    coordinator.isFreshRemoteRecoveryInProgress(),
                )
            }
            val session = PlaybackMediaSessionCallback(
                "header-eof-recovery", 1, PlaybackDomainCommandDispatcher(coordinator),
                { coordinator.snapshot }, coordinator::onPlayRequested,
            )
            fun clickSessionPlay() {
                assertTrue(Util.handlePlayButtonAction(sessionPlayer))
                session.onPlayerInteractionFinished(setOf(Player.COMMAND_PLAY_PAUSE), sessionPlayer.playWhenReady)
            }
            fun await(label: String, condition: () -> Boolean) {
                val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10)
                while (!condition()) {
                    assertTrue("$label state=${player.playbackState} error=${player.playerError} " +
                        "position=${player.currentPosition} pwr=${player.playWhenReady} playing=${player.isPlaying} " +
                            "requests=${resolutions.size} hits=${server.hits} " +
                            org.robolectric.shadows.ShadowLog.getLogsForTag("SamoyedPeriod").takeLast(8).map { it.msg },
                        System.nanoTime() < deadline)
                    ShadowLooper.getAllLoopers().forEach {
                        runCatching { Shadows.shadowOf(it).idleFor(Duration.ofMillis(10)) }
                    }
                    Thread.sleep(5)
                }
            }
            try {
                val entry = interruptedEntry(KugouBackend.LITE, durationMs = 180_000L)
                if (scenario == HeaderEofRecovery.Immediate) {
                    assertTrue(coordinator.replaceQueue(listOf(entry, entry), 0, false))
                    assertTrue(coordinator.setPlaybackMode(PlaybackMode.Shuffle))
                } else {
                    assertTrue(coordinator.replaceQueue(listOf(entry), 0, false))
                    assertTrue(coordinator.setPlaybackMode(PlaybackMode.SingleRepeat))
                }
                val queue = coordinator.snapshot.queueEntries
                val occurrence = requireNotNull(coordinator.snapshot.currentOccurrence).occurrenceId
                resolutions.single().complete(resolvedSource("initial"))
                await("initial source ready") { player.playbackState == Player.STATE_READY && registry.isAttached(occurrence) }
                player.seekTo(120_000L)
                await("nonzero checkpoint ready") { player.playbackState == Player.STATE_READY && player.currentPosition >= 120_000L }
                player.play()
                await("initial source playing") { player.isPlaying }
                coordinator.sampleAndExpireRemoteSources()

                if (transportEof) {
                    // Seek beyond the old buffer so the guarded source reopens and gets a socket EOF.
                    assertTrue(player.bufferedPosition < 175_000L)
                    if (seekZero) {
                        player.pause()
                        failZeroReopen.set(true)
                    }
                    player.seekTo(if (seekZero) 0L else 175_000L)
                    await("transport EOF starts a fresh attempt") { resolutions.size == 2 }
                    if (seekZero) {
                        assertFalse(player.playWhenReady)
                    }
                } else {
                    // Control admission so the test can hold the resolver through the native ENDED state.
                    registry.reportSourceOpenFailure(
                        RemoteSourceOpenFailureEvent(
                            RemoteSourceOpenAttemptContext(occurrence, 1L, 0L),
                            RemoteSourceOpenFailureKind.PRE_RESPONSE_HEADER_EOF,
                        ),
                    )
                }
                assertEquals(1L, registry.generationFor(occurrence))
                assertEquals(2, resolutions.size)
                var expectedAttempt = 2L
                if (!immediate) {
                    assertEquals(C.TIME_UNSET, player.duration)
                    assertFalse(registry.isAttached(occurrence))
                    await("replacement reaches native ENDED") { player.playbackState == Player.STATE_ENDED }
                    when (scenario) {
                        HeaderEofRecovery.ManualDuringResolution -> {
                            sessionPlayer.pause()
                            assertTrue(coordinator.playOccurrence(occurrence))
                            assertTrue(player.playWhenReady)
                            sessionPlayer.pause()
                            clickSessionPlay()
                            assertEquals(2, resolutions.size)
                        }
                        HeaderEofRecovery.ManualAfterFailure -> {
                            sessionPlayer.stop()
                            assertEquals(Player.STATE_IDLE, player.playbackState)
                        }
                        HeaderEofRecovery.ManualAfterStoppedSeek -> {
                            sessionPlayer.seekTo(75_000L)
                            await("unmaterialized placeholder registered after Seek") {
                                registry.hasActiveHandle(occurrence)
                            }
                            sessionPlayer.stop()
                            await("Stop releases the prepared placeholder") {
                                player.playbackState == Player.STATE_IDLE && !registry.hasActiveHandle(occurrence)
                            }
                        }
                        HeaderEofRecovery.NativePause -> player.pause()
                        else -> Unit
                    }
                    if (scenario == HeaderEofRecovery.ManualAfterFailure ||
                        scenario == HeaderEofRecovery.ManualAfterEndedFailure
                    ) {
                        resolutions[1].complete(
                            RemotePlaybackSourceResult.Failure(RemotePlaybackSourceFailure.Unavailable("Synthetic source offline")),
                        )
                        if (scenario == HeaderEofRecovery.ManualAfterEndedFailure) {
                            assertEquals(Player.STATE_ENDED, player.playbackState)
                            assertEquals(Player.STATE_IDLE, sessionPlayer.playbackState)
                        }
                        clickSessionPlay()
                        assertEquals(3, resolutions.size)
                        expectedAttempt = 3L
                    }
                    // Exhaustion is tested without healthy playback; otherwise real >=1s
                    // progress legitimately rearms the budget before the next injected failure.
                    if (scenario == HeaderEofRecovery.Delayed) sessionPlayer.pause()
                    resolutions[expectedAttempt.toInt() - 1].complete(resolvedSource("fresh"))
                    if (scenario == HeaderEofRecovery.ManualAfterStoppedSeek) {
                        assertEquals(null, registry.acceptedSourceAttemptIdFor(occurrence))
                        assertFalse(player.playWhenReady)
                        clickSessionPlay()
                        sessionPlayer.pause()
                    }
                }
                if (scenario == HeaderEofRecovery.PausedSeek) {
                    assertTrue(coordinator.freshRemoteRecoveryOccurrenceId() == occurrence)
                    sessionPlayer.pause()
                    assertTrue(sessionPlayer.isCommandAvailable(Player.COMMAND_SEEK_IN_CURRENT_MEDIA_ITEM))
                    sessionPlayer.seekTo(75_000L)
                    sessionPlayer.setPlaybackSpeed(1.25f)
                }

                await("fresh accepted generation leaves fault-induced ENDED") {
                    registry.acceptedSourceAttemptIdFor(occurrence) == expectedAttempt &&
                        player.playbackState != Player.STATE_ENDED
                }
                assertEquals(queue, coordinator.snapshot.queueEntries)
                assertEquals(occurrence.value, player.currentMediaItem?.mediaId)
                assertEquals(0, player.currentMediaItemIndex)
                assertEquals(expectedAttempt - 1, player.currentMediaItem?.deferredRemoteGeneration())
                assertEquals(expectedAttempt, registry.acceptedSourceAttemptIdFor(occurrence))
                if (scenario == HeaderEofRecovery.PausedSeek ||
                    scenario == HeaderEofRecovery.NativePause ||
                    scenario == HeaderEofRecovery.ManualAfterStoppedSeek ||
                    scenario == HeaderEofRecovery.Delayed || seekZero
                ) {
                    await("fresh source prepared while paused") {
                        player.playbackState == Player.STATE_READY && registry.isAttached(occurrence)
                    }
                    assertFalse(player.playWhenReady)
                    assertFalse(player.isPlaying)
                    if (scenario == HeaderEofRecovery.PausedSeek) assertEquals(75_000L, player.currentPosition)
                    if (scenario == HeaderEofRecovery.PausedSeek) assertEquals(1.25f, player.playbackParameters.speed, 0f)
                    if (scenario == HeaderEofRecovery.Delayed) {
                        assertTrue("paused fresh source preserves the nonzero checkpoint", player.currentPosition >= 120_000L)
                        assertEquals("paused recovery has no healthy progress to rearm Fresh", 1,
                            owner.automaticFreshSourceRetryCountFor(occurrence))
                        println("PAUSED_EXHAUSTION_PROOF position=${player.currentPosition} attempt=$expectedAttempt " +
                            "count=${owner.automaticFreshSourceRetryCountFor(occurrence)} pwr=${player.playWhenReady}")
                        registry.reportSourceOpenFailure(
                            RemoteSourceOpenFailureEvent(
                                RemoteSourceOpenAttemptContext(occurrence, expectedAttempt, expectedAttempt - 1),
                                RemoteSourceOpenFailureKind.PRE_RESPONSE_HEADER_EOF,
                            ),
                        )
                        await("exhausted budget projects native ENDED as session IDLE") {
                            player.playbackState == Player.STATE_ENDED && sessionPlayer.playbackState == Player.STATE_IDLE
                        }
                        assertEquals(2, resolutions.size)
                        clickSessionPlay()
                        assertEquals(3, resolutions.size)
                        resolutions[2].complete(resolvedSource("after-exhaustion"))
                        await("manual retry after exhaustion preserves the checkpoint") {
                            player.isPlaying && registry.isAttached(occurrence) && player.currentPosition >= 120_000L
                        }
                        val manualRestored = player.currentPosition
                        println("MANUAL_PROGRESS_PROOF restored=$manualRestored generation=${registry.generationFor(occurrence)} " +
                            "attempt=${registry.acceptedSourceAttemptIdFor(occurrence)}")
                        await("manual fresh source advances restored=$manualRestored") {
                            player.currentPosition > manualRestored && player.isPlaying && registry.isAttached(occurrence)
                        }
                        assertTrue(coordinator.setPlaybackMode(PlaybackMode.Sequential))
                        player.seekTo(179_999L)
                        await("natural end") { player.playbackState == Player.STATE_ENDED }
                        clickSessionPlay()
                        assertEquals(0L, player.currentPosition)
                        await("native replay plays again") { player.isPlaying }
                        assertEquals(3, resolutions.size)
                        return
                    }
                    clickSessionPlay()
                }
                await("fresh source playing") { player.isPlaying && registry.isAttached(occurrence) }
                val checkpoint = when (scenario) {
                    HeaderEofRecovery.TransportEof -> 175_000L
                    HeaderEofRecovery.TransportEofSeekZero -> 0L
                    HeaderEofRecovery.PausedSeek, HeaderEofRecovery.ManualAfterStoppedSeek -> 75_000L
                    else -> 120_000L
                }
                assertTrue("Fresh source must restore the nonzero checkpoint", player.currentPosition >= checkpoint)
                if (seekZero) assertTrue("Seek to zero must start new audio near zero", player.currentPosition < 5_000L)
                val restored = player.currentPosition
                println("RESTORED_PROGRESS_PROOF scenario=$scenario restored=$restored state=${player.playbackState} " +
                    "generation=${registry.generationFor(occurrence)} attempt=$expectedAttempt")
                await("fresh source advancing restored=$restored scenario=$scenario") { player.currentPosition > restored }

            } finally {
                session.release()
                coordinator.release()
                player.release()
                scope.cancel()
            }
        }
    }

    @Test
    fun standardAndLiteResumeTheSameOccurrenceAfterARealInterruptedHttpBody() {
        assertSharedPlayerRecovers(KugouBackend.STANDARD, guarded = false)
        assertSharedPlayerRecovers(KugouBackend.STANDARD, guarded = true)
        assertSharedPlayerRecovers(KugouBackend.LITE, guarded = true)
    }

    @Test
    fun mediaErrorRecoveryDistinguishesTimeoutExpiryAndTerminalFailures() {
        fun sourceError(exception: IOException, code: Int = PlaybackException.ERROR_CODE_IO_UNSPECIFIED) =
            ExoPlaybackException.createForSource(exception, code).remoteMediaLoadFailure()

        assertEquals(RemoteMediaLoadFailure.Timeout, sourceError(SocketTimeoutException()))
        assertEquals(RemoteMediaLoadFailure.Network, sourceError(SocketException()))
        assertEquals(RemoteMediaLoadFailure.ExpiredUrl, sourceError(RemoteMediaHttpException(410)))
        for (status in listOf(401, 403)) {
            assertEquals(RemoteMediaLoadFailure.HttpAccessRejected, sourceError(RemoteMediaHttpException(status)))
        }
        for (status in listOf(404, 416, 429)) {
            assertEquals(null, sourceError(RemoteMediaHttpException(status)))
        }
        assertEquals(null, sourceError(java.io.InterruptedIOException()))
        assertEquals(null, sourceError(java.net.ProtocolException()))
        assertEquals(null, sourceError(javax.net.ssl.SSLHandshakeException("Synthetic TLS handshake rejection")))
        assertEquals(null, sourceError(IOException(), PlaybackException.ERROR_CODE_PARSING_CONTAINER_UNSUPPORTED))
        assertEquals(null, sourceError(IOException(), PlaybackException.ERROR_CODE_REMOTE_ERROR))
    }

    private fun assertSharedPlayerRecovers(backend: KugouBackend, guarded: Boolean) {
        val wave = silentWave()
        val breakFirstBody = CountDownLatch(1)
        val firstResponse = AtomicBoolean(true)
        val networkRestored = AtomicBoolean(false)
        TestServer { socket, _, headers ->
            when {
                firstResponse.getAndSet(false) -> {
                    socket.getOutputStream().apply {
                        write("HTTP/1.1 200 OK\r\nContent-Length: ${wave.size}\r\nConnection: close\r\n\r\n".toByteArray())
                        write(wave, 0, 192_044)
                        flush()
                    }
                    breakFirstBody.await(20, TimeUnit.SECONDS)
                    if (guarded) socket.setSoLinger(true, 0)
                }
                !networkRestored.get() -> reply(socket, 503, "", "")
                else -> {
                    val start = headers["range"]?.substringAfter("bytes=")?.substringBefore('-')?.toIntOrNull() ?: 0
                    val range = if (start > 0) "Content-Range: bytes $start-${wave.lastIndex}/${wave.size}\r\n" else ""
                    val status = if (start > 0) "206 Partial Content" else "200 OK"
                    socket.getOutputStream().apply {
                        write(("HTTP/1.1 $status\r\nContent-Length: ${wave.size - start}\r\n" +
                            "Connection: close\r\n$range\r\n").toByteArray())
                        write(wave, start, wave.size - start)
                        flush()
                    }
                }
            }
        }.use { server ->
            val context = RuntimeEnvironment.getApplication()
            val registry = DeferredRemoteMediaSourceRegistry()
            val player = ExoPlayer.Builder(context).setMediaSourceFactory(
                createPlaybackMediaSourceFactory(DefaultDataSource.Factory(context), registry),
            ).build()
            val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
            val requests = mutableListOf<RemotePlaybackSourceRequest>()
            val guards = mutableListOf<CurrentGuard>()
            val owner = RemotePlaybackSourceStateMachine(scope, repository = { request ->
                requests += request
                val uri = server.uri.replace("synthetic.mp3", "source-${requests.size}.wav")
                val guard = if (guarded) CurrentGuard(uri).also(guards::add) else null
                RemotePlaybackSourceResult.Success(RemotePlayableSource(uri, AudioQuality.Standard, guard = guard))
            })
            val engine = Media3PlaybackEngine(player)
            val coordinator = ServicePlaybackCoordinator(
                engine,
                shuffleOrderGenerator = ShuffleOrderGenerator { ids -> listOf(ids[3], ids[0], ids[2], ids[1]) },
                remoteSourceStateMachine = owner,
                remoteMaterializationRegistry = registry,
            )
            val sessionPlayer = ColorOsSessionMetadataPlayer(
                player, deferPrepare = coordinator::shouldDeferNativePrepare, onPauseRequested = coordinator::onPauseRequested,
                pauseBeforeStop = coordinator::isOrdinaryRemotePlayback,
            )
            val session = PlaybackMediaSessionCallback(
                "network-recovery-test", 1, PlaybackDomainCommandDispatcher(coordinator),
                { coordinator.snapshot }, coordinator::onPlayRequested,
            )
            try {
                val entry = interruptedEntry(backend)
                assertTrue(coordinator.replaceQueue(List(4) { entry }, startIndex = 0, playWhenReady = false))
                assertTrue(coordinator.setPlaybackMode(PlaybackMode.Shuffle))
                val queue = coordinator.snapshot.queueEntries
                val occurrence = queue.first().occurrenceId
                fun await(label: String, condition: () -> Boolean) {
                    val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(14)
                    while (!condition()) {
                        assertTrue("$backend guarded=$guarded $label state=${player.playbackState} error=${player.playerError} " +
                            "position=${player.currentPosition} requests=${requests.size} hits=${server.hits}",
                            System.nanoTime() < deadline)
                        ShadowLooper.getAllLoopers().forEach {
                            runCatching { Shadows.shadowOf(it).idleFor(java.time.Duration.ofMillis(10)) }
                        }
                        coordinator.sampleAndExpireRemoteSources()
                        Thread.sleep(5)
                    }
                }
                await("initial preparation") { player.playbackState == Player.STATE_READY }
                fun nativeShuffleOrder(): List<Int> {
                    val timeline = player.currentTimeline
                    return generateSequence(timeline.getFirstWindowIndex(true)) { window ->
                        timeline.getNextWindowIndex(window, Player.REPEAT_MODE_OFF, true)
                            .takeUnless { it == C.INDEX_UNSET }
                    }.toList()
                }
                val shuffleOrder = nativeShuffleOrder()
                assertEquals(listOf(0, 2, 1, 3), shuffleOrder)
                player.seekTo(5_000)
                await("valid checkpoint") { player.playbackState == Player.STATE_READY && player.currentPosition >= 5_000 }
                coordinator.sampleAndExpireRemoteSources()
                player.play()
                await("initial playback") { player.isPlaying }
                breakFirstBody.countDown()
                await("terminal network failure") { player.playerError != null }
                assertEquals(RemoteMediaLoadFailure.Network, engine.remoteMediaLoadFailure)
                assertEquals(1, requests.size)
                assertTrue(guards.none(CurrentGuard::isCurrent))

                if (guarded && backend == KugouBackend.STANDARD) {
                    assertTrue(player.playWhenReady)
                    sessionPlayer.stop()
                    assertFalse(player.playWhenReady)
                    assertNotNull(player.playerError)
                    coordinator.onValidatedNetworkAvailable()
                    assertEquals(1, requests.size)
                }
                networkRestored.set(true)
                // The app controller and the MediaSession play button both prepare before Play.
                sessionPlayer.prepare()
                assertNotNull(player.playerError)
                sessionPlayer.play()
                session.onPlayerInteractionFinished(setOf(Player.COMMAND_PLAY_PAUSE), sessionPlayer.playWhenReady)
                await("resumed audio") { player.isPlaying && player.currentPosition >= 5_000 }
                assertEquals(queue, coordinator.snapshot.queueEntries)
                assertEquals(PlaybackMode.Shuffle, coordinator.snapshot.playbackMode)
                assertTrue(player.shuffleModeEnabled)
                assertEquals(shuffleOrder, nativeShuffleOrder())
                assertEquals(occurrence.value, player.currentMediaItem?.mediaId)
                assertEquals(1L, registry.generationFor(occurrence))
                assertEquals(if (guarded) 2 else 1, requests.size)
                assertTrue(requests.all { it.remoteBinding?.provenance == KugouBackendProvenance.Known(backend) })
            } finally {
                breakFirstBody.countDown()
                session.release()
                coordinator.release()
                owner.release()
                scope.cancel()
                player.release()
            }
        }
    }

    private fun interruptedEntry(backend: KugouBackend, durationMs: Long = 60_000L): PlaybackQueueEntry {
        val nativeId = "test-$backend"
        val ref = RemoteCatalogRef(RemoteCatalogProvider.Kugou, RemoteCatalogEntityKind.Song, nativeId)
        return PlaybackQueueEntry(
            occurrenceId = PlaybackQueueEntryId(nativeId),
            song = Song(
                id = ref.canonicalId(),
                hash = "0123456789abcdef0123456789abcdef",
                title = "Interrupted audio",
                artist = "Test",
                album = null,
                artworkUrl = null,
                durationMs = durationMs,
                quality = AudioQuality.Standard,
                playbackAccess = PlaybackAccess.Free,
            ),
            source = PlaybackQueueSource.RemoteCatalog,
            sourceContext = PlaybackSourceContext.RemoteResolution,
            remoteBinding = KugouRemoteBinding(
                KugouBackendProvenance.Known(backend),
                KugouNativeIdentity(KugouNativeIdentityRole.MIX_SONG_ID, nativeId),
            ),
        )
    }

    private fun silentWave(seconds: Int = 60, sampleRate: Int = 8_000): ByteArray {
        val pcmBytes = seconds * sampleRate * 2
        return ByteBuffer.allocate(44 + pcmBytes).order(ByteOrder.LITTLE_ENDIAN)
            .put("RIFF".toByteArray()).putInt(36 + pcmBytes).put("WAVEfmt ".toByteArray())
            .putInt(16).putShort(1).putShort(1).putInt(sampleRate).putInt(sampleRate * 2)
            .putShort(2).putShort(16).put("data".toByteArray()).putInt(pcmBytes).array()
    }

    @Test
    fun d01CurrentGuardActivatesAndOpensWithoutChangingSuccessSemantics() {
        TestServer { socket, _, _ -> reply(socket, 200, "", "abc") }.use { server ->
            val guard = CurrentGuard(server.uri)
            assertTrue(guard.activateForPlayback())
            val lines = captureDiagnostics { attempt ->
                val source = LiteAudioMediaDataSource(guard, attempt)
                assertEquals(3L, source.open(spec(server.uri)))
                assertEquals(1, source.read(ByteArray(1), 0, 1))
                source.close()
            }
            assertTrue(lines.any { it.contains("stage=GUARD_OPEN_CHECK_CURRENT") })
            assertTrue(lines.any { it.contains("stage=SOURCE_OPEN_SUCCESS") })
            assertTrue(lines.any { it.contains("stage=FIRST_BYTE_SUCCESS") })
        }
    }

    @Test
    fun d02GuardRetiredAfterAttachBeforeOpenIsTypedStaleBeforeOpen() {
        val current = AtomicBoolean(true)
        TestServer { socket, _, _ -> reply(socket, 200, "", "abc") }.use { server ->
            val guard = CurrentGuard(server.uri, current)
            assertTrue(guard.activateForPlayback())
            guard.retire()
            val lines = captureDiagnostics { attempt ->
                val source = LiteAudioMediaDataSource(guard, attempt)
                val failure = runCatching { source.open(spec(server.uri)) }.exceptionOrNull()
                assertTrue(failure is IOException)
                source.close()
            }
            assertTrue(lines.any { it.contains("stage=GUARD_OPEN_CHECK_STALE") })
            assertTrue(lines.any { it.contains("stage=GUARD_STALE_BEFORE_OPEN") })
            assertEquals(0, server.hits)
        }
    }

    @Test
    fun d03Http403IsTypedWithoutChangingRejection() {
        TestServer { socket, _, _ -> reply(socket, 403, "", "denied") }.use { server ->
            val lines = captureDiagnostics { attempt ->
                val source = LiteAudioMediaDataSource(CurrentGuard(server.uri), attempt)
                val failure = runCatching { source.open(spec(server.uri)) }.exceptionOrNull()
                assertTrue(failure is IOException)
                source.close()
            }
            assertTrue(lines.any { it.contains("stage=HTTP_403") && it.contains("http_status=403") })
        }
    }

    @Test
    fun d04Http302IsTypedWithoutFollowingRedirect() {
        TestServer { socket, _, _ -> reply(socket, 302, "Location: https://example.invalid/next\r\n", "") }.use { server ->
            val lines = captureDiagnostics { attempt ->
                val source = LiteAudioMediaDataSource(CurrentGuard(server.uri), attempt)
                val failure = runCatching { source.open(spec(server.uri)) }.exceptionOrNull()
                assertTrue(failure is IOException)
                source.close()
            }
            assertTrue(lines.any { it.contains("stage=HTTP_3XX") && it.contains("http_status=302") })
            assertEquals(1, server.hits)
        }
    }

    @Test
    fun d05ConnectFailureIsTypedNetworkConnect() {
        val uri = "https://fsandroid.kugou.com/synthetic.mp3"
        val client = OkHttpClient.Builder()
            .addInterceptor(Interceptor { throw ConnectException("synthetic") })
            .build()
        val lines = captureDiagnostics { attempt ->
            val source = LiteAudioMediaDataSource(CurrentGuard(uri), attempt, client)
            val failure = runCatching { source.open(spec(uri)) }.exceptionOrNull()
            assertTrue(failure is ConnectException)
            source.close()
        }
        assertTrue(lines.any { it.contains("stage=NETWORK_CONNECT") })
        assertFalse(lines.joinToString("\n").contains(uri))
    }

    @Test
    fun d06Valid200BodyEmitsOpenAndFirstByteSuccess() {
        TestServer { socket, _, _ -> reply(socket, 200, "", "abcdef") }.use { server ->
            val lines = captureDiagnostics { attempt ->
                val source = LiteAudioMediaDataSource(CurrentGuard(server.uri), attempt)
                assertEquals(6L, source.open(spec(server.uri)))
                val bytes = ByteArray(6)
                assertEquals(6, source.read(bytes, 0, bytes.size))
                assertEquals("abcdef", String(bytes, StandardCharsets.US_ASCII))
                source.close()
            }
            assertTrue(lines.any { it.contains("stage=HTTP_200") })
            assertTrue(lines.any { it.contains("stage=SOURCE_OPEN_SUCCESS") })
            assertTrue(lines.any { it.contains("stage=FIRST_BYTE_SUCCESS") })
        }
    }

    @Test
    fun sourceRelationIsAttemptScopedEqualityOnlyAndNeverLogsUri() {
        val first = PlaybackDiagnosticAttempt(9101)
        val second = PlaybackDiagnosticAttempt(9102)
        val third = PlaybackDiagnosticAttempt(9103)
        val lines = mutableListOf<String>()
        LiteAudioPlaybackDiagnostics.clearEphemeralSourceRelationsForTesting()
        PlaybackVipRankDiagnostics.setObserverForTesting { lines += it.render() }
        try {
            val uriA = "https://fsandroid.kugou.com/private-a.mp3?secret=one"
            val uriB = "https://fsandroid.kugou.com/private-b.mp3?secret=two"
            LiteAudioPlaybackDiagnostics.emitSourceRelation(first, "occurrence", uriA)
            LiteAudioPlaybackDiagnostics.emitSourceRelation(second, "occurrence", uriA)
            LiteAudioPlaybackDiagnostics.emitSourceRelation(third, "occurrence", uriB)
            assertTrue(lines.any { it.contains("same_as_previous_for_song=TRUE") })
            assertTrue(lines.any { it.contains("same_as_previous_for_song=FALSE") })
            val rendered = lines.joinToString("\n")
            assertFalse(rendered.contains(uriA))
            assertFalse(rendered.contains(uriB))
            assertFalse(rendered.contains("secret="))
        } finally {
            PlaybackVipRankDiagnostics.setObserverForTesting(null)
            LiteAudioPlaybackDiagnostics.clearEphemeralSourceRelationsForTesting()
        }
    }

    @Test
    fun healthyProgressiveStreamSurvivesTwentySecondBoundary() {
        TestServer { socket, _, _ ->
            val output = socket.getOutputStream()
            output.write(
                "HTTP/1.1 200 OK\r\nContent-Length: 21\r\nConnection: close\r\n\r\n"
                    .toByteArray(StandardCharsets.US_ASCII),
            )
            output.flush()
            repeat(21) {
                output.write('x'.code)
                output.flush()
                Thread.sleep(1_000)
            }
        }.use { server ->
            val source = LiteAudioMediaDataSource(CurrentGuard(server.uri))
            val started = System.nanoTime()
            assertEquals(21L, source.open(spec(server.uri)))
            val buffer = ByteArray(1)
            var count = 0
            while (count < 21) {
                val read = source.read(buffer, 0, 1)
                if (read == C.RESULT_END_OF_INPUT) break
                count += read
            }
            val elapsedMs = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - started)
            assertEquals(21, count)
            assertTrue("stream must cross former 20s callTimeout", elapsedMs >= 20_000)
            assertEquals(C.RESULT_END_OF_INPUT, source.read(buffer, 0, 1))
            source.close()
        }
    }

    @Test
    fun idleReadStillTimesOutAndCloseCancelsBlockedRead() {
        TestServer { socket, _, _ ->
            val output = socket.getOutputStream()
            output.write(
                "HTTP/1.1 200 OK\r\nContent-Length: 1\r\nConnection: close\r\n\r\n"
                    .toByteArray(StandardCharsets.US_ASCII),
            )
            output.flush()
            Thread.sleep(30_000)
        }.use { server ->
            val source = LiteAudioMediaDataSource(CurrentGuard(server.uri))
            source.open(spec(server.uri))
            val failure = runCatching { source.read(ByteArray(1), 0, 1) }.exceptionOrNull()
            assertTrue(failure is IOException)
            source.close()
        }

        val handlerStarted = CountDownLatch(1)
        TestServer { socket, _, _ ->
            val output = socket.getOutputStream()
            output.write(
                "HTTP/1.1 200 OK\r\nContent-Length: 1\r\nConnection: close\r\n\r\n"
                    .toByteArray(StandardCharsets.US_ASCII),
            )
            output.flush()
            handlerStarted.countDown()
            Thread.sleep(30_000)
        }.use { server ->
            val source = LiteAudioMediaDataSource(CurrentGuard(server.uri))
            source.open(spec(server.uri))
            assertTrue(handlerStarted.await(2, TimeUnit.SECONDS))
            val readFailure = AtomicReference<Throwable?>()
            val done = CountDownLatch(1)
            thread(isDaemon = true) {
                try {
                    source.read(ByteArray(1), 0, 1)
                } catch (t: Throwable) {
                    readFailure.set(t)
                } finally {
                    done.countDown()
                }
            }
            Thread.sleep(200)
            source.close()
            assertTrue("close must cancel a blocked read", done.await(2, TimeUnit.SECONDS))
            assertTrue(readFailure.get() is IOException)
        }
    }

    @Test
    fun rangeAdmissionRejectsMissingWrongAndIgnoredRanges() {
        val cases = listOf(
            ResponseCase(206, "", "efgh"),
            ResponseCase(206, "Content-Range: bytes 0-3/8\r\n", "abcd"),
            ResponseCase(206, "Content-Range: bytes 4-7/7\r\n", "efgh"),
            ResponseCase(200, "", "abcdefgh"),
        )
        cases.forEach { response ->
            TestServer { socket, _, _ -> reply(socket, response.status, response.extra, response.body) }.use { server ->
                val source = LiteAudioMediaDataSource(CurrentGuard(server.uri))
                val failure = runCatching { source.open(spec(server.uri, position = 4)) }.exceptionOrNull()
                assertTrue("case=$response", failure is IOException)
                source.close()
            }
        }
    }

    @Test
    fun validRangeReopenEofAndLengthStayAligned() {
        TestServer { socket, _, headers ->
            if (headers["range"] == "bytes=4-") {
                reply(socket, 206, "Content-Range: bytes 4-7/8\r\n", "efgh")
            } else {
                reply(socket, 200, "", "abcdefgh")
            }
        }.use { server ->
            val source = LiteAudioMediaDataSource(CurrentGuard(server.uri))
            assertEquals(8L, source.open(spec(server.uri)))
            val all = ByteArray(8)
            assertEquals(8, source.read(all, 0, all.size))
            assertEquals(C.RESULT_END_OF_INPUT, source.read(all, 0, all.size))
            source.close()

            assertEquals(4L, source.open(spec(server.uri, position = 4)))
            val tail = ByteArray(8)
            assertEquals(4, source.read(tail, 0, tail.size))
            assertEquals("efgh", String(tail, 0, 4, StandardCharsets.US_ASCII))
            assertEquals(C.RESULT_END_OF_INPUT, source.read(tail, 0, tail.size))
            source.close()
        }
    }


    @Test
    fun declaredRangePrematureEofFailsClosed() {
        TestServer { socket, _, _ ->
            val output = socket.getOutputStream()
            output.write("HTTP/1.1 206 Partial Content\r\nContent-Range: bytes 4-7/8\r\nConnection: close\r\n\r\nefg".toByteArray(StandardCharsets.US_ASCII))
            output.flush()
        }.use { server ->
            val source = LiteAudioMediaDataSource(CurrentGuard(server.uri))
            assertEquals(4L, source.open(spec(server.uri, 4, 4)))
            val bytes = ByteArray(4)
            assertEquals(3, source.read(bytes, 0, 4))
            val failure = runCatching { source.read(bytes, 0, 4) }.exceptionOrNull()
            assertTrue("truncated declared 206 must fail", failure is IOException)
            assertEquals(null, source.getUri())
            source.close()
        }
    }

    @Test
    fun legalSmaller206AndUnknownTotalAreAccepted() {
        listOf("Content-Range: bytes 4-6/8\r\n" to "efg", "Content-Range: bytes 4-7/*\r\n" to "efgh").forEach { (range, body) ->
            TestServer { socket, _, _ -> reply(socket, 206, range, body) }.use { server ->
                val source = LiteAudioMediaDataSource(CurrentGuard(server.uri))
                assertEquals(body.length.toLong(), source.open(spec(server.uri, 4, 4)))
                val bytes = ByteArray(4)
                assertEquals(body.length, source.read(bytes, 0, 4))
                assertEquals(C.RESULT_END_OF_INPUT, source.read(bytes, 0, 4))
                source.close()
            }
        }
    }

    @Test
    fun trulyUnknownResponseLengthCanEndNormally() {
        TestServer { socket, _, _ ->
            val output = socket.getOutputStream()
            output.write("HTTP/1.1 200 OK\r\nConnection: close\r\n\r\nabc".toByteArray(StandardCharsets.US_ASCII))
            output.flush()
        }.use { server ->
            val source = LiteAudioMediaDataSource(CurrentGuard(server.uri))
            assertEquals(C.LENGTH_UNSET.toLong(), source.open(spec(server.uri)))
            assertEquals(3, source.read(ByteArray(8), 0, 8))
            assertEquals(C.RESULT_END_OF_INPUT, source.read(ByteArray(8), 0, 8))
            source.close()
        }
    }

    @Test
    fun exactUriAndCallerCredentialsFailBeforeDispatch() {
        TestServer { socket, _, _ -> reply(socket, 200, "", "abcd") }.use { server ->
            val source = LiteAudioMediaDataSource(CurrentGuard(server.uri))
            val headerFailure = runCatching {
                source.open(
                    DataSpec.Builder()
                        .setUri(Uri.parse(server.uri))
                        .setHttpRequestHeaders(mapOf("Authorization" to "forbidden"))
                        .build(),
                )
            }.exceptionOrNull()
            assertTrue(headerFailure is IOException)

            val uriFailure = runCatching {
                source.open(spec(server.uri + "?different=1"))
            }.exceptionOrNull()
            assertTrue(uriFailure is IOException)
            assertEquals(0, server.hits)
            source.close()
        }
    }

    @Test
    fun sessionRevocationStopsSubsequentRead() {
        val current = AtomicBoolean(true)
        TestServer { socket, _, _ -> reply(socket, 200, "", "abcdefgh") }.use { server ->
            val source = LiteAudioMediaDataSource(CurrentGuard(server.uri, current))
            source.open(spec(server.uri))
            assertEquals(1, source.read(ByteArray(1), 0, 1))
            current.set(false)
            val failure = runCatching { source.read(ByteArray(1), 0, 1) }.exceptionOrNull()
            assertTrue(failure is IOException)
            assertFalse(source.getUri() != null)
            source.close()
        }
    }

    @Test
    fun preResponseHeaderEofCarriesTypedFailureThroughTheNativeLoad() {
        TestServer { socket, _, _ ->
            // Accept the request and close before writing any HTTP status line or response header.
            socket.shutdownOutput()
        }.use { server ->
            val context = RemoteSourceOpenAttemptContext(
                occurrenceId = PlaybackQueueEntryId("pre-response-eof"),
                sourceAttemptId = 7L,
                deferredGeneration = 3L,
            )
            val lines = captureDiagnostics { attempt ->
                val source = LiteAudioMediaDataSource(
                    guard = CurrentGuard(server.uri),
                    diagnosticAttempt = attempt,
                    sourceOpenFailureContext = context,
                )
                val failure = runCatching { source.open(spec(server.uri)) }.exceptionOrNull()
                assertTrue(failure is RemoteSourceOpenException)
                assertEquals(RemoteSourceOpenFailureEvent(context, RemoteSourceOpenFailureKind.PRE_RESPONSE_HEADER_EOF),
                    failure?.remoteSourceOpenFailure())
                source.close()
            }
            assertTrue(lines.any { it.contains("stage=PRE_RESPONSE_HEADER_EOF") })
        }
    }

    @Test
    fun headerEofAtZeroAfterSuccessfulOpenCannotRetryAnOldExtractorInPlace() {
        val failOpen = AtomicBoolean(false)
        TestServer { socket, _, _ ->
            if (!failOpen.get()) reply(socket, 200, "", "abcd")
        }.use { server ->
            val context = RemoteSourceOpenAttemptContext(PlaybackQueueEntryId("reopened-zero"), 1L, 0L)
            val source = LiteAudioMediaDataSource(CurrentGuard(server.uri), sourceOpenFailureContext = context)
            assertEquals(4L, source.open(spec(server.uri)))
            assertEquals(1, source.read(ByteArray(1), 0, 1))
            source.close()
            failOpen.set(true)
            val failure = runCatching { source.open(spec(server.uri)) }.exceptionOrNull()
            assertTrue(failure is RemoteSourceOpenException)
            assertFalse("zero byte offset does not prove a new period", (failure as RemoteSourceOpenException).canRetryInPlace)
            assertEquals(context, failure.event.context)
            source.close()
        }
    }

    @Test
    fun httpAndPolicyFailuresNeverReportFreshSourceFailure() {
        listOf(403, 404, 429, 500).forEach { status ->
            TestServer { socket, _, _ -> reply(socket, status, "", "rejected") }.use { server ->
                val context = RemoteSourceOpenAttemptContext(PlaybackQueueEntryId("http-$status"), 1L, 0L)
                val source = LiteAudioMediaDataSource(
                    guard = CurrentGuard(server.uri),
                    sourceOpenFailureContext = context,
                )
                val failure = runCatching { source.open(spec(server.uri)) }.exceptionOrNull()
                assertTrue(failure is IOException)
                source.close()
                assertNull(failure?.remoteSourceOpenFailure())
            }
        }

        TestServer { socket, _, _ -> reply(socket, 200, "", "ok") }.use { server ->
            val context = RemoteSourceOpenAttemptContext(PlaybackQueueEntryId("policy"), 1L, 0L)
            val source = LiteAudioMediaDataSource(
                guard = CurrentGuard(server.uri),
                sourceOpenFailureContext = context,
            )
            val badSpec = DataSpec.Builder()
                .setUri(Uri.parse(server.uri))
                .setHttpRequestHeaders(mapOf("Authorization" to "forbidden"))
                .build()
            val failure = runCatching { source.open(badSpec) }.exceptionOrNull()
            assertTrue(failure is IOException)
            source.close()
            assertEquals(0, server.hits)
            assertNull(failure?.remoteSourceOpenFailure())
        }
    }

    @Test
    fun staleGuardConnectFailureAndPost200EofNeverReportFreshSourceFailure() {
        val staleContext = RemoteSourceOpenAttemptContext(PlaybackQueueEntryId("stale"), 1L, 0L)
        val staleSource = LiteAudioMediaDataSource(
            guard = CurrentGuard("https://fsandroid.kugou.com/stale.mp3", AtomicBoolean(false)),
            sourceOpenFailureContext = staleContext,
        )
        val staleFailure = runCatching { staleSource.open(spec("https://fsandroid.kugou.com/stale.mp3")) }.exceptionOrNull()
        assertTrue(staleFailure is IOException)
        assertNull(staleFailure?.remoteSourceOpenFailure())

        val connectUri = "https://fsandroid.kugou.com/connect.mp3"
        val connectSource = LiteAudioMediaDataSource(
            guard = CurrentGuard(connectUri),
            client = OkHttpClient.Builder().addInterceptor(Interceptor { throw ConnectException("synthetic") }).build(),
            sourceOpenFailureContext = RemoteSourceOpenAttemptContext(PlaybackQueueEntryId("connect"), 1L, 0L),
        )
        val connectFailure = runCatching { connectSource.open(spec(connectUri)) }.exceptionOrNull()
        assertTrue(connectFailure is ConnectException)
        assertNull(connectFailure?.remoteSourceOpenFailure())

        TestServer { socket, _, _ ->
            val output = socket.getOutputStream()
            output.write(
                "HTTP/1.1 206 Partial Content\r\nContent-Range: bytes 4-7/8\r\nConnection: close\r\n\r\nefg"
                    .toByteArray(StandardCharsets.US_ASCII),
            )
            output.flush()
        }.use { server ->
            val source = LiteAudioMediaDataSource(
                guard = CurrentGuard(server.uri),
                sourceOpenFailureContext = RemoteSourceOpenAttemptContext(PlaybackQueueEntryId("post-200"), 1L, 0L),
            )
            assertEquals(4L, source.open(spec(server.uri, 4, 4)))
            assertEquals(3, source.read(ByteArray(4), 0, 4))
            val failure = runCatching { source.read(ByteArray(4), 0, 4) }.exceptionOrNull()
            assertTrue(failure is IOException)
            source.close()
            assertNull(failure?.remoteSourceOpenFailure())
        }
    }

    private fun spec(uri: String, position: Long = 0L, length: Long = C.LENGTH_UNSET.toLong()): DataSpec =
        DataSpec.Builder()
            .setUri(Uri.parse(uri))
            .setPosition(position)
            .setLength(length)
            .build()

    private fun captureDiagnostics(block: (PlaybackDiagnosticAttempt) -> Unit): List<String> {
        val lines = mutableListOf<String>()
        LiteAudioPlaybackDiagnostics.clearEphemeralSourceRelationsForTesting()
        PlaybackVipRankDiagnostics.setObserverForTesting { lines += it.render() }
        try {
            block(PlaybackDiagnosticAttempt(9001))
        } finally {
            PlaybackVipRankDiagnostics.setObserverForTesting(null)
            LiteAudioPlaybackDiagnostics.clearEphemeralSourceRelationsForTesting()
        }
        return lines
    }

    private class CurrentGuard(
        override val exactUri: String,
        private val current: AtomicBoolean = AtomicBoolean(true),
    ) : RemotePlaybackSourceGuard {
        override fun isCurrent(): Boolean = current.get()
        override fun retire() {
            current.set(false)
        }
    }

    private data class ResponseCase(val status: Int, val extra: String, val body: String)

    private class TestServer(
        private val handler: (Socket, String, Map<String, String>) -> Unit,
    ) : AutoCloseable {
        private val socket = ServerSocket(0, 8, InetAddress.getByName("127.0.0.1"))
        private val closed = AtomicBoolean(false)
        @Volatile var hits: Int = 0
            private set
        val uri: String = "http://127.0.0.1:${socket.localPort}/synthetic.mp3"
        private val worker = thread(isDaemon = true, name = "lite-audio-repair-server") {
            while (!closed.get()) {
                try {
                    socket.accept().use { client ->
                        hits += 1
                        val reader = BufferedReader(InputStreamReader(client.getInputStream(), StandardCharsets.US_ASCII))
                        val first = reader.readLine().orEmpty()
                        val headers = linkedMapOf<String, String>()
                        while (true) {
                            val line = reader.readLine() ?: break
                            if (line.isEmpty()) break
                            val colon = line.indexOf(':')
                            if (colon > 0) {
                                headers[line.substring(0, colon).lowercase(Locale.ROOT)] =
                                    line.substring(colon + 1).trim()
                            }
                        }
                        handler(client, first, headers)
                    }
                } catch (e: Exception) {
                    if (!closed.get() && e !is SocketException) {
                        throw e
                    }
                }
            }
        }

        override fun close() {
            closed.set(true)
            runCatching { socket.close() }
            worker.interrupt()
            worker.join(1_000)
        }
    }

    private fun reply(socket: Socket, status: Int, extra: String, body: String) {
        val bytes = body.toByteArray(StandardCharsets.US_ASCII)
        val output = socket.getOutputStream()
        output.write(
            ("HTTP/1.1 $status Synthetic\r\n" +
                "Content-Length: ${bytes.size}\r\n" +
                "Connection: close\r\n" +
                extra +
                "\r\n").toByteArray(StandardCharsets.US_ASCII),
        )
        output.write(bytes)
        output.flush()
    }
}
