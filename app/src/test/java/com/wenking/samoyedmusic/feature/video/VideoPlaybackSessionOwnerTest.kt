package com.wenking.samoyedmusic.feature.video

import androidx.media3.common.MediaItem
import androidx.media3.common.Timeline
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.source.SinglePeriodTimeline
import com.wenking.samoyedmusic.core.model.RemoteCatalogEntityKind
import com.wenking.samoyedmusic.core.model.RemoteCatalogProvider
import com.wenking.samoyedmusic.core.model.RemoteCatalogRef
import com.wenking.samoyedmusic.core.model.Video
import com.wenking.samoyedmusic.core.model.VideoRendition
import com.wenking.samoyedmusic.feature.video.download.VideoDownloadOperationId
import com.wenking.samoyedmusic.feature.video.download.VideoDownloadRenditionIdentity
import com.wenking.samoyedmusic.feature.recent.PlaybackHistoryAudioCommand
import com.wenking.samoyedmusic.feature.recent.PlaybackHistoryPersistentState
import com.wenking.samoyedmusic.feature.recent.PlaybackHistoryRepository
import com.wenking.samoyedmusic.feature.recent.PlaybackHistorySnapshot
import com.wenking.samoyedmusic.feature.recent.PlaybackHistoryVideo
import com.wenking.samoyedmusic.feature.recent.PlaybackHistoryWriteResult
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.yield
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@UnstableApi
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class VideoPlaybackSessionOwnerTest {
    @Test
    fun freshAutoplayWaitsForResolution_thenPlaysOnlyAfterPreparation() = runBlocking {
        val engine = FakeEngine()
        val pending = CompletableDeferred<VideoSourceResolutionResult>()
        val video = video("fresh-autoplay")
        val rendition = rendition(video.remoteRef)
        val owner = VideoPlaybackSessionOwner(
            engine = engine,
            sourceRepository = VideoSourceRepository { pending.await() },
            pauseCanonicalAudio = {},
            requestScope = this,
        )

        owner.open(video, listOf(rendition), autoPlay = true)
        yield()

        assertEquals(VideoPlaybackPhase.ResolvingSource, owner.state.phase)
        assertTrue(owner.state.userPlayIntent)
        assertEquals(0, engine.prepareCount)
        assertEquals(0, engine.playCount)

        pending.complete(resolved(rendition))
        yield()

        assertEquals(1, engine.prepareCount)
        assertEquals(1, engine.playCount)
        assertEquals(VideoPlaybackPhase.Playing, owner.state.phase)
        assertTrue(owner.state.userPlayIntent)
    }

    @Test
    fun manualPauseSurvivesSingleFullscreenTransitions_withoutReprepareOrAutoplay() = runBlocking {
        val engine = FakeEngine()
        val owner = owner(engine) {}
        val video = video("pause-continuity")

        owner.open(video, listOf(rendition(video.remoteRef)), autoPlay = true)
        yield()
        assertEquals(1, engine.playCount)

        owner.pause()
        owner.enterFullscreen()
        owner.enterSingle()

        assertFalse(owner.state.userPlayIntent)
        assertEquals(VideoPlaybackPhase.Paused, owner.state.phase)
        assertEquals(1, engine.playCount)
        assertEquals(1, engine.prepareCount)
    }

    @Test
    fun backgroundPauseWhileFreshSourceResolves_preventsLateAutoplay() = runBlocking {
        val engine = FakeEngine()
        val pending = CompletableDeferred<VideoSourceResolutionResult>()
        val video = video("background-race")
        val rendition = rendition(video.remoteRef)
        val owner = VideoPlaybackSessionOwner(
            engine = engine,
            sourceRepository = VideoSourceRepository { pending.await() },
            pauseCanonicalAudio = {},
            requestScope = this,
        )

        owner.open(video, listOf(rendition), autoPlay = true)
        yield()
        owner.pause()
        assertFalse(owner.state.userPlayIntent)

        pending.complete(resolved(rendition))
        yield()

        assertEquals(1, engine.prepareCount)
        assertEquals(0, engine.playCount)
        assertFalse(owner.state.userPlayIntent)
        assertEquals(VideoPlaybackPhase.Ready, owner.state.phase)
    }

    @Test
    fun manualPauseRemainsAuthoritativeAcrossLifecycleEvents() = runBlocking {
        val engine = FakeEngine()
        val owner = owner(engine) {}
        val video = video("manual-lifecycle")
        owner.open(video, listOf(rendition(video.remoteRef)), autoPlay = true)
        yield()
        owner.pause()
        val plays = engine.playCount
        val pauses = engine.pauseCount

        owner.suspendForLifecycle()
        owner.resumeFromLifecycle()

        assertFalse(owner.state.userPlayIntent)
        assertEquals(plays, engine.playCount)
        assertEquals(pauses, engine.pauseCount)
    }

    @Test
    fun lifecycleEventsWithoutRemoteIdentityDoNothing() {
        val engine = FakeEngine()
        val owner = VideoPlaybackSessionOwner(
            engine = engine,
            sourceRepository = VideoSourceRepository { error("No source is expected") },
            pauseCanonicalAudio = {},
        )
        owner.suspendForLifecycle()
        owner.resumeFromLifecycle()
        assertEquals(VideoPlaybackSessionState(), owner.state)
        assertEquals(0, engine.pauseCount)
        assertEquals(0, engine.playCount)
    }

    @Test
    fun lifecycleSuspendAndResumePreservePreparedSessionAndAreIdempotent() = runBlocking {
        val engine = FakeEngine()
        val owner = owner(engine) {}
        val video = video("lifecycle-session")
        owner.open(video, listOf(rendition(video.remoteRef)), autoPlay = true)
        yield()
        engine.emitPlaybackChangedForPrepared(0, isPlaying = true, positionMs = 1_000L)
        engine.advanceRealPositionTo(4_321L)
        val source = owner.state.preparedSource
        val generation = engine.preparedGeneration(0)
        val pauses = engine.pauseCount

        owner.suspendForLifecycle()
        owner.suspendForLifecycle()
        assertEquals(pauses + 1, engine.pauseCount)
        assertEquals(4_321L, owner.state.positionMs)
        assertTrue(owner.state.userPlayIntent)
        assertEquals(1, engine.playCount)
        engine.emitPlaybackChangedForPrepared(0, isPlaying = true, positionMs = 4_321L)
        assertEquals(VideoPlaybackPhase.Ready, owner.state.phase)

        owner.resumeFromLifecycle()
        owner.resumeFromLifecycle()
        assertEquals(2, engine.playCount)
        assertEquals(1, engine.prepareCount)
        assertSame(source, owner.state.preparedSource)
        assertEquals(generation, engine.preparedGeneration(0))
        assertEquals(video.remoteRef, owner.state.video?.remoteRef)
    }

    @Test
    fun lateResolutionPreparesInBackgroundAndPlaysOnceOnForeground() = runBlocking {
        val engine = FakeEngine()
        val pending = CompletableDeferred<VideoSourceResolutionResult>()
        val video = video("late-resolution")
        val rendition = rendition(video.remoteRef)
        val owner = VideoPlaybackSessionOwner(engine, VideoSourceRepository { pending.await() }, {}, requestScope = this)
        owner.open(video, listOf(rendition), autoPlay = true)
        yield()
        owner.suspendForLifecycle()
        pending.complete(resolved(rendition))
        yield()

        assertEquals(1, engine.prepareCount)
        assertEquals(0, engine.playCount)
        assertTrue(owner.state.userPlayIntent)
        owner.play()
        assertEquals(0, engine.playCount)
        owner.resumeFromLifecycle()
        assertEquals(1, engine.playCount)
        assertEquals(1, engine.prepareCount)
    }

    @Test
    fun foregroundBeforeResolutionAllowsOneNormalAutoplay() = runBlocking {
        val engine = FakeEngine()
        val pending = CompletableDeferred<VideoSourceResolutionResult>()
        val video = video("foreground-before-resolution")
        val rendition = rendition(video.remoteRef)
        val owner = VideoPlaybackSessionOwner(engine, VideoSourceRepository { pending.await() }, {}, requestScope = this)
        owner.open(video, listOf(rendition), autoPlay = true)
        yield()
        owner.suspendForLifecycle()
        owner.resumeFromLifecycle()
        assertEquals(0, engine.playCount)
        pending.complete(resolved(rendition))
        yield()
        assertEquals(1, engine.playCount)
        assertEquals(1, engine.prepareCount)
    }

    @Test
    fun failuresAndRouteExitCancelLifecycleResume() = runBlocking {
        val resolvingEngine = FakeEngine()
        val pending = CompletableDeferred<VideoSourceResolutionResult>()
        val video = video("failure-lifecycle")
        val resolving = VideoPlaybackSessionOwner(resolvingEngine, VideoSourceRepository { pending.await() }, {}, requestScope = this)
        resolving.open(video, listOf(rendition(video.remoteRef)), autoPlay = true)
        yield()
        resolving.suspendForLifecycle()
        pending.complete(VideoSourceResolutionResult.Failure(VideoSourceResolutionFailure.SourceUnavailable(40002, "missing")))
        yield()
        resolving.resumeFromLifecycle()
        assertEquals(VideoPlaybackPhase.Error, resolving.state.phase)
        assertEquals(0, resolvingEngine.playCount)

        val engine = FakeEngine()
        val owner = owner(engine) {}
        owner.open(video, listOf(rendition(video.remoteRef)), autoPlay = true)
        yield()
        owner.suspendForLifecycle()
        engine.emitPlayerErrorForPrepared(0, "decoder")
        owner.resumeFromLifecycle()
        assertEquals(VideoPlaybackPhase.Error, owner.state.phase)
        assertEquals(1, engine.playCount)
        owner.suspendForLifecycle()
        owner.leaveVideoRouteFamily()
        owner.resumeFromLifecycle()
        assertEquals(VideoPlaybackSessionState(), owner.state)
        assertEquals(1, engine.playCount)
    }

    @Test
    fun routeExitClearsEligibleLifecycleSuspendedResumeAuthority() = runBlocking {
        val engine = FakeEngine()
        val owner = owner(engine) {}
        val video = video("route-exit-lifecycle")
        owner.open(video, listOf(rendition(video.remoteRef)), autoPlay = true)
        yield()

        val preparedBeforeExit = owner.state.preparedSource
        assertTrue(owner.state.userPlayIntent)
        assertEquals(video.remoteRef, owner.state.video?.remoteRef)
        assertTrue(preparedBeforeExit != null)
        assertEquals(1, engine.playCount)
        val pausesBeforeSuspend = engine.pauseCount

        owner.suspendForLifecycle()

        assertTrue(owner.state.userPlayIntent)
        assertEquals(video.remoteRef, owner.state.video?.remoteRef)
        assertSame(preparedBeforeExit, owner.state.preparedSource)
        assertEquals(pausesBeforeSuspend + 1, engine.pauseCount)
        val playsBeforeExit = engine.playCount

        owner.leaveVideoRouteFamily()

        assertEquals(VideoPlaybackSessionState(), owner.state)
        assertNull(owner.state.video)
        assertNull(owner.state.preparedSource)

        owner.resumeFromLifecycle()

        assertEquals(playsBeforeExit, engine.playCount)
        assertEquals(VideoPlaybackSessionState(), owner.state)
        assertNull(owner.state.video)
        assertNull(owner.state.preparedSource)
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun explicitEndedSignalStopsProjectionAndPreventsLifecycleResume() = runTest {
        val engine = FakeEngine()
        val owner = owner(engine, positionProjectionScope = this) {}
        val video = video("ended-lifecycle")
        owner.open(video, listOf(rendition(video.remoteRef)), autoPlay = true)
        runCurrent()
        engine.emitPlaybackChangedForPrepared(0, isPlaying = true, positionMs = 1_000L)
        engine.emitEndedForPrepared(0, 7_000L)
        assertEquals(VideoPlaybackPhase.Ended, owner.state.phase)
        assertFalse(owner.state.userPlayIntent)
        assertEquals(7_000L, owner.state.positionMs)
        val reads = engine.currentPositionReadCount
        engine.advanceRealPositionTo(9_000L)
        advanceTimeBy(VIDEO_PLAYBACK_POSITION_PROJECTION_INTERVAL_MS * 2)
        runCurrent()
        assertEquals(reads, engine.currentPositionReadCount)
        owner.suspendForLifecycle()
        owner.resumeFromLifecycle()
        assertEquals(1, engine.playCount)
        assertEquals(VideoPlaybackPhase.Ended, owner.state.phase)
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun playingPositionProjectionUses350msEngineTruth_andNeverCreatesDuplicateLoop() = runTest {
        val engine = FakeEngine()
        val owner = owner(engine, positionProjectionScope = this) {}
        val video = video("position-projection")

        owner.open(video, listOf(rendition(video.remoteRef)), autoPlay = true)
        runCurrent()
        engine.emitPlaybackChangedForPrepared(0, isPlaying = true, positionMs = 1_000L)
        engine.emitPlaybackChangedForPrepared(0, isPlaying = true, positionMs = 1_000L)
        engine.advanceRealPositionTo(4_000L)
        val readsBeforeTick = engine.currentPositionReadCount
        val preparesBeforeTick = engine.prepareCount
        val playsBeforeTick = engine.playCount
        val renditionBeforeTick = owner.state.selectedRendition

        advanceTimeBy(VIDEO_PLAYBACK_POSITION_PROJECTION_INTERVAL_MS - 1L)
        runCurrent()
        assertEquals(1_000L, owner.state.positionMs)

        advanceTimeBy(1L)
        runCurrent()
        assertEquals(4_000L, owner.state.positionMs)
        assertEquals(readsBeforeTick + 1, engine.currentPositionReadCount)
        assertEquals(preparesBeforeTick, engine.prepareCount)
        assertEquals(playsBeforeTick, engine.playCount)
        assertEquals(renditionBeforeTick, owner.state.selectedRendition)

        owner.pause()
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun pauseFailureClearAndGenerationReplacementStopPositionProjection() = runTest {
        val engine = FakeEngine()
        val owner = owner(engine, positionProjectionScope = this) {}
        val first = video("sampler-first")

        owner.open(first, listOf(rendition(first.remoteRef).copy(providerHash = "FIRST")), autoPlay = true)
        runCurrent()
        engine.emitPlaybackChangedForPrepared(0, isPlaying = true, positionMs = 2_000L)
        engine.advanceRealPositionTo(5_000L)
        advanceTimeBy(VIDEO_PLAYBACK_POSITION_PROJECTION_INTERVAL_MS)
        runCurrent()
        assertEquals(5_000L, owner.state.positionMs)

        owner.pause()
        val pausedPosition = owner.state.positionMs
        engine.advanceRealPositionTo(9_000L)
        advanceTimeBy(VIDEO_PLAYBACK_POSITION_PROJECTION_INTERVAL_MS * 2)
        runCurrent()
        assertEquals(pausedPosition, owner.state.positionMs)

        owner.play()
        engine.emitPlaybackChangedForPrepared(0, isPlaying = true, positionMs = 9_000L)
        engine.emitPlayerErrorForPrepared(0, "terminal")
        engine.advanceRealPositionTo(12_000L)
        advanceTimeBy(VIDEO_PLAYBACK_POSITION_PROJECTION_INTERVAL_MS * 2)
        runCurrent()
        assertEquals(VideoPlaybackPhase.Error, owner.state.phase)
        assertFalse(owner.state.positionMs == 12_000L)

        val second = video("sampler-second")
        owner.open(second, listOf(rendition(second.remoteRef).copy(providerHash = "SECOND")), autoPlay = false)
        runCurrent()
        assertEquals(second.remoteRef, owner.state.video?.remoteRef)
        engine.advanceRealPositionTo(19_000L)
        advanceTimeBy(VIDEO_PLAYBACK_POSITION_PROJECTION_INTERVAL_MS * 2)
        runCurrent()
        assertEquals(0L, owner.state.positionMs)

        owner.leaveVideoRouteFamily()
        val readsAfterClear = engine.currentPositionReadCount
        engine.advanceRealPositionTo(25_000L)
        advanceTimeBy(VIDEO_PLAYBACK_POSITION_PROJECTION_INTERVAL_MS * 2)
        runCurrent()
        assertEquals(VideoPlaybackSessionState(), owner.state)
        assertEquals(readsAfterClear, engine.currentPositionReadCount)
    }

    @Test
    fun singleFullscreenShareOneLogicalRuntime_withoutReprepareOrPositionReset() = runBlocking {
        val engine = FakeEngine()
        var audioPauseRequests = 0
        val owner = owner(engine) { audioPauseRequests++ }
        val video = video()
        val rendition = rendition(video.remoteRef)

        owner.open(video, listOf(rendition), autoPlay = true)
        yield()
        assertEquals(1, engine.prepareCount)
        assertEquals(1, audioPauseRequests)
        assertTrue(owner.state.userPlayIntent)

        owner.seekTo(41_000L)
        owner.enterFullscreen()
        assertEquals(VideoPresentation.Fullscreen, owner.state.presentation)
        assertEquals(41_000L, owner.state.positionMs)
        assertEquals(1, engine.prepareCount)
        assertEquals(video.remoteRef, owner.state.video?.remoteRef)
        assertEquals(rendition, owner.state.selectedRendition)

        owner.enterSingle()
        assertEquals(VideoPresentation.Single, owner.state.presentation)
        assertEquals(1, engine.prepareCount)
    }

    @Test
    fun staleSurfaceDetachCannotClearNewerSurface() {
        val first = Any()
        val second = Any()
        val gate = VideoSurfaceAttachmentGate<Any>()
        val detached = mutableListOf<Any>()

        gate.attach(first) {}
        gate.attach(second) {}
        gate.detach(first) { detached += it }

        assertTrue(gate.current === second)
        assertTrue(detached.isEmpty())

        gate.detach(second) { detached += it }
        assertNull(gate.current)
        assertEquals(listOf(second), detached)
    }

    @Test
    fun bufferingPreservesPlayIntentPositionAndPreparedGenerationWithoutReprepare() = runBlocking {
        val engine = FakeEngine()
        val owner = owner(engine) {}
        val video = video()

        owner.open(video, listOf(rendition(video.remoteRef)), autoPlay = true)
        yield()
        assertEquals(1, engine.prepareCount)

        engine.emitPlaybackStateChangedForPrepared(
            index = 0,
            isPlaying = false,
            isBuffering = true,
            positionMs = 37_000L,
        )

        assertEquals(VideoPlaybackPhase.Buffering, owner.state.phase)
        assertTrue(owner.state.userPlayIntent)
        assertEquals(37_000L, owner.state.positionMs)
        assertEquals(1, engine.prepareCount)

        engine.emitPlaybackChangedForPrepared(index = 0, isPlaying = false, positionMs = 37_000L)
        assertEquals(VideoPlaybackPhase.Buffering, owner.state.phase)

        engine.emitPlaybackStateChangedForPrepared(
            index = 0,
            isPlaying = false,
            isBuffering = false,
            positionMs = 37_000L,
        )
        assertEquals(VideoPlaybackPhase.Ready, owner.state.phase)
        assertTrue(owner.state.userPlayIntent)
        assertEquals(1, engine.prepareCount)
    }

    @Test
    fun videoPlayPausesAudioButPauseAndExitNeverRequestResumeOrQueueMutation() = runBlocking {
        val engine = FakeEngine()
        var audioPauseRequests = 0
        val owner = owner(engine) { audioPauseRequests++ }
        val video = video()

        owner.open(video, listOf(rendition(video.remoteRef)), autoPlay = true)
        yield()
        owner.pause()
        assertFalse(owner.state.userPlayIntent)
        assertEquals(1, audioPauseRequests)

        owner.play()
        assertEquals(2, audioPauseRequests)
        owner.leaveVideoRouteFamily()
        assertEquals(2, audioPauseRequests)
        assertFalse(engine.released)
        assertEquals(1, engine.clearCount)

        owner.open(video, listOf(rendition(video.remoteRef)), autoPlay = false)
        yield()
        assertEquals(2, engine.prepareCount)
    }

    @Test
    fun sourceResolutionFailureProducesTruthfulVideoError_withoutPreparingOrPausingAudio() = runBlocking {
        val engine = FakeEngine()
        var audioPauseRequests = 0
        val owner = VideoPlaybackSessionOwner(
            engine = engine,
            sourceRepository = VideoSourceRepository {
                VideoSourceResolutionResult.Failure(
                    VideoSourceResolutionFailure.SourceUnavailable(40002, "Not found"),
                )
            },
            pauseCanonicalAudio = { audioPauseRequests++ },
            requestScope = this,
        )
        val video = video()

        owner.open(video, listOf(rendition(video.remoteRef)), autoPlay = true)
        yield()

        assertEquals(VideoPlaybackPhase.Error, owner.state.phase)
        assertTrue(owner.state.failure is VideoPlaybackFailure.SourceResolution)
        assertEquals(0, engine.prepareCount)
        assertEquals(0, audioPauseRequests)
    }

    @Test
    fun h264AndH265DeterministicallySelectsH264() = runBlocking {
        val engine = FakeEngine()
        val owner = owner(engine) {}
        val video = video()

        owner.open(
            video,
            listOf(
                h265Rendition(video.remoteRef, "h265-higher", height = 2160),
                rendition(video.remoteRef),
            ),
        )
        yield()

        assertEquals("AVC_H264", owner.state.selectedRendition?.codecFamily)
        assertEquals("BF743B9D631F8E0F920E0B42A3EB3C3C", owner.state.selectedRendition?.providerHash)
        assertEquals(1, engine.prepareCount)
    }

    @Test
    fun h265OnlyWithoutCapabilityEvidenceIsNotPrepared() = runBlocking {
        val engine = FakeEngine()
        var sourceCalls = 0
        val owner = VideoPlaybackSessionOwner(
            engine = engine,
            sourceRepository = VideoSourceRepository { rendition ->
                sourceCalls += 1
                resolved(rendition)
            },
            pauseCanonicalAudio = {},
            requestScope = this,
        )
        val video = video()

        owner.open(video, listOf(h265Rendition(video.remoteRef, "h265-only")))
        yield()

        assertEquals(null, owner.state.selectedRendition)
        assertEquals(VideoPlaybackPhase.Error, owner.state.phase)
        assertEquals("NoSupportedRendition", owner.state.failure?.javaClass?.simpleName)
        assertEquals(0, sourceCalls)
        assertEquals(0, engine.prepareCount)
    }

    @Test
    fun unknownCodecOnlyIsNotPromotedToPlayable() = runBlocking {
        val engine = FakeEngine()
        var sourceCalls = 0
        val owner = VideoPlaybackSessionOwner(
            engine = engine,
            sourceRepository = VideoSourceRepository { rendition ->
                sourceCalls += 1
                resolved(rendition)
            },
            pauseCanonicalAudio = {},
            requestScope = this,
        )
        val video = video()
        val unknown = rendition(video.remoteRef).copy(codecFamily = "FUTURE_CODEC", providerHash = "UNKNOWN")

        owner.open(video, listOf(unknown))
        yield()

        assertEquals(null, owner.state.selectedRendition)
        assertEquals(VideoPlaybackPhase.Error, owner.state.phase)
        assertEquals("NoSupportedRendition", owner.state.failure?.javaClass?.simpleName)
        assertEquals(0, sourceCalls)
        assertEquals(0, engine.prepareCount)
    }

    @Test
    fun staleSourceResolutionCannotPrepareOlderVideoAfterNewerVideoWins() = runBlocking {
        val engine = FakeEngine()
        val pendingA = CompletableDeferred<VideoSourceResolutionResult>()
        val pendingB = CompletableDeferred<VideoSourceResolutionResult>()
        val videoA = video("A")
        val videoB = video("B")
        val renditionA = rendition(videoA.remoteRef).copy(providerHash = "HASH-A")
        val renditionB = rendition(videoB.remoteRef).copy(providerHash = "HASH-B")
        val owner = VideoPlaybackSessionOwner(
            engine = engine,
            sourceRepository = VideoSourceRepository { requested ->
                when (requested.videoRef) {
                    videoA.remoteRef -> pendingA.await()
                    videoB.remoteRef -> pendingB.await()
                    else -> error("unexpected Video")
                }
            },
            pauseCanonicalAudio = {},
            requestScope = this,
        )

        owner.open(videoA, listOf(renditionA))
        yield()
        owner.open(videoB, listOf(renditionB))
        yield()
        pendingB.complete(resolved(renditionB))
        yield()
        assertEquals(videoB.remoteRef, owner.state.video?.remoteRef)
        assertEquals(listOf(videoB.remoteRef), engine.preparedVideoRefs)

        pendingA.complete(resolved(renditionA))
        yield()
        assertEquals(videoB.remoteRef, owner.state.video?.remoteRef)
        assertEquals(listOf(videoB.remoteRef), engine.preparedVideoRefs)
    }

    @Test
    fun stalePreparedMediaPlaybackAndErrorEventsAreIgnoredButCurrentGenerationIsAccepted() = runBlocking {
        val engine = FakeEngine()
        val owner = owner(engine) {}
        val videoA = video("A")
        val videoB = video("B")

        owner.open(videoA, listOf(rendition(videoA.remoteRef).copy(providerHash = "HASH-A")))
        yield()
        owner.open(videoB, listOf(rendition(videoB.remoteRef).copy(providerHash = "HASH-B")))
        yield()
        assertEquals(2, engine.prepareCount)

        engine.emitPlaybackChangedForPrepared(index = 0, isPlaying = true, positionMs = 9_000L)
        engine.emitPlayerErrorForPrepared(index = 0, message = "stale-A")
        assertEquals(videoB.remoteRef, owner.state.video?.remoteRef)
        assertTrue(owner.state.failure !is VideoPlaybackFailure.PlayerFailure)
        assertFalse(owner.state.positionMs == 9_000L)

        engine.emitPlaybackChangedForPrepared(index = 1, isPlaying = true, positionMs = 12_000L)
        assertEquals(VideoPlaybackPhase.Playing, owner.state.phase)
        assertEquals(12_000L, owner.state.positionMs)
        engine.emitPlayerErrorForPrepared(index = 1, message = "current-B")
        assertEquals(VideoPlaybackPhase.Error, owner.state.phase)
        assertEquals("current-B", (owner.state.failure as VideoPlaybackFailure.PlayerFailure).message)

        engine.emitPlaybackChangedForPrepared(index = 1, isPlaying = false, positionMs = 13_000L)
        engine.emitPlaybackStateChangedForPrepared(
            index = 1,
            isPlaying = false,
            isBuffering = false,
            positionMs = 13_500L,
        )
        assertEquals(VideoPlaybackPhase.Error, owner.state.phase)
        assertEquals("current-B", (owner.state.failure as VideoPlaybackFailure.PlayerFailure).message)
    }

    @Test
    fun clearAndReleaseInvalidateFurtherPreparedMediaEvents() = runBlocking {
        val engine = FakeEngine()
        val owner = owner(engine) {}
        val video = video()

        owner.open(video, listOf(rendition(video.remoteRef)))
        yield()
        owner.leaveVideoRouteFamily()
        engine.emitPlayerErrorForPrepared(index = 0, message = "after-clear")
        engine.emitPlaybackChangedForPrepared(index = 0, isPlaying = true, positionMs = 1_000L)
        assertEquals(VideoPlaybackSessionState(), owner.state)

        owner.open(video, listOf(rendition(video.remoteRef)))
        yield()
        val stateBeforeRelease = owner.state
        engine.release()
        engine.emitPlayerErrorForPrepared(index = 1, message = "after-release")
        engine.emitPlaybackChangedForPrepared(index = 1, isPlaying = true, positionMs = 2_000L)
        assertEquals(stateBeforeRelease, owner.state)
    }

    @Test
    fun clearingConcreteViewModelStoreReleasesFeatureLocalEngine() {
        val engine = FakeEngine()
        val store = ViewModelStore()
        val factory = object : ViewModelProvider.Factory {
            @Suppress("UNCHECKED_CAST")
            override fun <T : ViewModel> create(modelClass: Class<T>): T = VideoPlaybackSessionOwner(
                engine = engine,
                sourceRepository = VideoSourceRepository {
                    error("source resolution must not run during lifecycle-only test")
                },
                pauseCanonicalAudio = {},
            ) as T
        }

        ViewModelProvider(store, factory)[VideoPlaybackSessionOwner::class.java]
        assertFalse(engine.released)
        store.clear()
        assertTrue(engine.released)
    }

    @Test
    fun eventMediaGenerationUsesEventTimelineWindowTag_forBothAAndB() {
        val generationA = VideoPlaybackMediaGeneration(sequence = 1L, videoRef = video("A").remoteRef)
        val generationB = VideoPlaybackMediaGeneration(sequence = 2L, videoRef = video("B").remoteRef)
        val currentLogicalGeneration = generationB

        assertEquals(generationA, eventMediaGeneration(timelineWithTag(generationA), 0))
        assertEquals(currentLogicalGeneration, eventMediaGeneration(timelineWithTag(generationB), 0))
    }

    @Test
    fun eventMediaGenerationReturnsNullForEmptyOrInvalidWindow() {
        val timeline = timelineWithTag(VideoPlaybackMediaGeneration(sequence = 1L, videoRef = video("A").remoteRef))

        assertNull(eventMediaGeneration(Timeline.EMPTY, 0))
        assertNull(eventMediaGeneration(timeline, -1))
        assertNull(eventMediaGeneration(timeline, timeline.windowCount))
    }

    @Test
    fun eventMediaGenerationReturnsNullWithoutExpectedGenerationTag() {
        val noLocalConfiguration = MediaItem.Builder()
            .setMediaId("event-no-local-configuration")
            .build()
        val noTag = MediaItem.Builder()
            .setMediaId("event-no-tag")
            .setUri("https://example.invalid/no-tag.mp4")
            .build()
        val wrongTag = MediaItem.Builder()
            .setMediaId("event-wrong-tag")
            .setUri("https://example.invalid/wrong-tag.mp4")
            .setTag("not-a-video-generation")
            .build()

        assertNull(eventMediaGeneration(timelineWithMediaItem(noLocalConfiguration), 0))
        assertNull(eventMediaGeneration(timelineWithMediaItem(noTag), 0))
        assertNull(eventMediaGeneration(timelineWithMediaItem(wrongTag), 0))
    }

    @Test
    fun eventTimelineGenerationAIsRejectedAfterOwnerAdvancesToSessionB() = runBlocking {
        val engine = FakeEngine()
        val owner = owner(engine) {}
        val videoA = video("A")
        val videoB = video("B")

        owner.open(videoA, listOf(rendition(videoA.remoteRef).copy(providerHash = "HASH-A")))
        yield()
        owner.open(videoB, listOf(rendition(videoB.remoteRef).copy(providerHash = "HASH-B")))
        yield()

        val staleEventGeneration = eventMediaGeneration(
            timelineWithTag(engine.preparedGeneration(0)),
            0,
        )
        assertEquals(engine.preparedGeneration(0), staleEventGeneration)

        engine.emitPlaybackChanged(staleEventGeneration!!, isPlaying = true, positionMs = 9_000L)

        assertEquals(videoB.remoteRef, owner.state.video?.remoteRef)
        assertFalse(owner.state.positionMs == 9_000L)
        assertTrue(owner.state.failure !is VideoPlaybackFailure.PlayerFailure)
    }

    @Test
    fun recentAdmissionOccursOnlyOnceAcrossRepeatedCallbacksAndPauseResumeInLogicalSession() = runBlocking {
        val engine = FakeEngine()
        val history = RecordingHistoryRepository()
        val owner = owner(engine, history) {}
        val video = video().copy(artistDisplayNames = listOf("Video Artist"))
        val songRef = RemoteCatalogRef(RemoteCatalogProvider.Kugou, RemoteCatalogEntityKind.Song, "related-song")

        owner.open(video, listOf(rendition(video.remoteRef)), relationSongRef = songRef)
        yield()
        assertEquals(0, history.videoWrites.size)

        engine.emitPlaybackChangedForPrepared(0, isPlaying = false, positionMs = 0L)
        engine.emitPlaybackChangedForPrepared(0, isPlaying = true, positionMs = 100L)
        engine.emitPlaybackChangedForPrepared(0, isPlaying = true, positionMs = 200L)
        owner.pause()
        engine.emitPlaybackChangedForPrepared(0, isPlaying = false, positionMs = 300L)
        owner.play()
        engine.emitPlaybackChangedForPrepared(0, isPlaying = true, positionMs = 400L)

        assertEquals(1, history.videoWrites.size)
        assertEquals(video.remoteRef.canonicalId(), history.videoWrites.single().key)
        assertEquals(songRef.canonicalId(), history.videoWrites.single().relationSongKey)
    }

    @Test
    fun renditionReplacementKeepsLogicalRecentAdmissionWhileStaleGenerationCannotWrite() = runBlocking {
        val engine = FakeEngine()
        val history = RecordingHistoryRepository()
        val owner = owner(engine, history) {}
        val video = video().copy(artistDisplayNames = listOf("Video Artist"))
        val songRef = RemoteCatalogRef(RemoteCatalogProvider.Kugou, RemoteCatalogEntityKind.Song, "related-song")
        val first = rendition(video.remoteRef)
        val second = first.copy(providerHash = "SECOND-HASH", width = 1920, height = 1080)

        owner.open(video, listOf(first, second), relationSongRef = songRef)
        yield()
        engine.emitPlaybackChangedForPrepared(0, isPlaying = true, positionMs = 1_000L)
        assertEquals(1, history.videoWrites.size)

        owner.selectRendition(first)
        yield()
        assertEquals(2, engine.prepareCount)
        engine.emitPlaybackChangedForPrepared(0, isPlaying = true, positionMs = 2_000L)
        assertEquals(1, history.videoWrites.size)
        engine.emitPlaybackChangedForPrepared(1, isPlaying = true, positionMs = 2_000L)
        assertEquals(1, history.videoWrites.size)
    }

    @Test
    fun newLogicalVideoSessionCanAdmitAgainForSameCanonicalVideo() = runBlocking {
        val engine = FakeEngine()
        val history = RecordingHistoryRepository()
        val owner = owner(engine, history) {}
        val video = video().copy(artistDisplayNames = listOf("Video Artist"))
        val songRef = RemoteCatalogRef(RemoteCatalogProvider.Kugou, RemoteCatalogEntityKind.Song, "related-song")
        val first = rendition(video.remoteRef)

        owner.open(video, listOf(first), relationSongRef = songRef)
        yield()
        engine.emitPlaybackChangedForPrepared(0, isPlaying = true, positionMs = 1_000L)
        assertEquals(1, history.videoWrites.size)

        owner.leaveVideoRouteFamily()
        owner.open(video, listOf(first), relationSongRef = songRef)
        yield()
        engine.emitPlaybackChangedForPrepared(1, isPlaying = true, positionMs = 2_000L)

        assertEquals(2, history.videoWrites.size)
        assertEquals(
            listOf(video.remoteRef.canonicalId(), video.remoteRef.canonicalId()),
            history.videoWrites.map { it.key },
        )
    }

    @Test
    fun replacingWithDifferentVideoStartsNewLogicalRecentSession() = runBlocking {
        val engine = FakeEngine()
        val history = RecordingHistoryRepository()
        val owner = owner(engine, history) {}
        val videoA = video("A").copy(artistDisplayNames = listOf("Video Artist A"))
        val videoB = video("B").copy(artistDisplayNames = listOf("Video Artist B"))
        val songA = RemoteCatalogRef(RemoteCatalogProvider.Kugou, RemoteCatalogEntityKind.Song, "related-song-A")
        val songB = RemoteCatalogRef(RemoteCatalogProvider.Kugou, RemoteCatalogEntityKind.Song, "related-song-B")

        owner.open(videoA, listOf(rendition(videoA.remoteRef).copy(providerHash = "HASH-A")), relationSongRef = songA)
        yield()
        engine.emitPlaybackChangedForPrepared(0, isPlaying = true, positionMs = 1_000L)
        assertEquals(1, history.videoWrites.size)

        owner.open(videoB, listOf(rendition(videoB.remoteRef).copy(providerHash = "HASH-B")), relationSongRef = songB)
        yield()
        engine.emitPlaybackChangedForPrepared(1, isPlaying = true, positionMs = 2_000L)

        assertEquals(2, history.videoWrites.size)
        assertEquals(
            listOf(videoA.remoteRef.canonicalId(), videoB.remoteRef.canonicalId()),
            history.videoWrites.map { it.key },
        )
    }

    @Test
    fun downloadedOpenBypassesProviderResolverAndRemoteHistory_andUsesExactPreparedSource() = runBlocking {
        val engine = FakeEngine()
        val history = RecordingHistoryRepository()
        var providerCalls = 0
        var audioPauseRequests = 0
        val source = downloadedSource(operationId("8888888888888888"), video("offline").remoteRef)
        val owner = VideoPlaybackSessionOwner(
            engine = engine,
            sourceRepository = VideoSourceRepository {
                providerCalls += 1
                error("Downloaded playback must never resolve a provider source")
            },
            pauseCanonicalAudio = { audioPauseRequests += 1 },
            requestScope = this,
            historyRepository = history,
            downloadedResolver = DownloadedVideoPlaybackResolver { DownloadedVideoPlaybackResolution.Ready(source) },
        )

        owner.openDownloaded(DownloadedVideoPlaybackRequest(source.operationId), autoPlay = true)
        yield()

        assertEquals(0, providerCalls)
        assertEquals(1, engine.prepareCount)
        assertEquals(source, engine.preparedSources.single())
        assertEquals(source.operationId, owner.state.downloadedOperationId)
        assertEquals(source.presentation, owner.state.downloadedVideo)
        assertEquals(1, audioPauseRequests)
        engine.emitPlaybackChangedForPrepared(0, isPlaying = true, positionMs = 500L)
        assertTrue(history.videoWrites.isEmpty())
    }

    @Test
    fun downloadedAssetFailureNeverPreparesAndNeverFallsBackToProvider() = runBlocking {
        val engine = FakeEngine()
        var providerCalls = 0
        val operationId = operationId("9999999999999999")
        val owner = VideoPlaybackSessionOwner(
            engine = engine,
            sourceRepository = VideoSourceRepository {
                providerCalls += 1
                error("provider fallback forbidden")
            },
            pauseCanonicalAudio = {},
            requestScope = this,
            downloadedResolver = DownloadedVideoPlaybackResolver {
                DownloadedVideoPlaybackResolution.Failure(DownloadedVideoPlaybackFailure.AssetMissing)
            },
        )

        owner.openDownloaded(DownloadedVideoPlaybackRequest(operationId))
        yield()

        assertEquals(0, providerCalls)
        assertEquals(0, engine.prepareCount)
        assertEquals(VideoPlaybackPhase.Error, owner.state.phase)
        val failure = owner.state.failure as VideoPlaybackFailure.Downloaded
        assertEquals(DownloadedVideoPlaybackFailure.AssetMissing, failure.reason)
    }

    @Test
    fun remoteGenerationCannotOverwriteNewDownloadedGeneration() = runBlocking {
        val engine = FakeEngine()
        val pendingRemote = CompletableDeferred<VideoSourceResolutionResult>()
        val remote = video("remote-A")
        val downloaded = downloadedSource(operationId("aaaaaaaaaaaaaaaa"), video("offline-B").remoteRef)
        val owner = VideoPlaybackSessionOwner(
            engine = engine,
            sourceRepository = VideoSourceRepository { pendingRemote.await() },
            pauseCanonicalAudio = {},
            requestScope = this,
            downloadedResolver = DownloadedVideoPlaybackResolver { DownloadedVideoPlaybackResolution.Ready(downloaded) },
        )

        owner.openRemote(remote, listOf(rendition(remote.remoteRef).copy(providerHash = "REMOTE-A")))
        yield()
        owner.openDownloaded(DownloadedVideoPlaybackRequest(downloaded.operationId))
        yield()
        assertEquals(listOf(downloaded), engine.preparedSources)

        pendingRemote.complete(resolved(rendition(remote.remoteRef).copy(providerHash = "REMOTE-A")))
        yield()

        assertEquals(downloaded.operationId, owner.state.downloadedOperationId)
        assertEquals(listOf(downloaded), engine.preparedSources)
    }

    @Test
    fun olderDownloadedOperationCannotOverwriteNewerOperationEvenForSameVideoRef() = runBlocking {
        val engine = FakeEngine()
        val videoRef = video("same-offline-video").remoteRef
        val o1 = operationId("bbbbbbbbbbbbbbbb")
        val o2 = operationId("cccccccccccccccc")
        val pending1 = CompletableDeferred<DownloadedVideoPlaybackResolution>()
        val pending2 = CompletableDeferred<DownloadedVideoPlaybackResolution>()
        val owner = VideoPlaybackSessionOwner(
            engine = engine,
            sourceRepository = VideoSourceRepository { error("provider resolution forbidden") },
            pauseCanonicalAudio = {},
            requestScope = this,
            downloadedResolver = DownloadedVideoPlaybackResolver { request ->
                when (request.operationId) {
                    o1 -> pending1.await()
                    o2 -> pending2.await()
                    else -> error("unexpected operation")
                }
            },
        )

        owner.openDownloaded(DownloadedVideoPlaybackRequest(o1))
        yield()
        owner.openDownloaded(DownloadedVideoPlaybackRequest(o2))
        yield()
        val source2 = downloadedSource(o2, videoRef)
        pending2.complete(DownloadedVideoPlaybackResolution.Ready(source2))
        yield()
        assertEquals(listOf(source2), engine.preparedSources)

        pending1.complete(DownloadedVideoPlaybackResolution.Ready(downloadedSource(o1, videoRef)))
        yield()
        assertEquals(o2, owner.state.downloadedOperationId)
        assertEquals(listOf(source2), engine.preparedSources)
    }

    @Test
    fun downloadedSingleAndFullscreenReuseSameOwnerStateAndPrepareOnlyOnce() = runBlocking {
        val engine = FakeEngine()
        val source = downloadedSource(operationId("dddddddddddddddd"), video("continuity").remoteRef)
        val owner = VideoPlaybackSessionOwner(
            engine = engine,
            sourceRepository = VideoSourceRepository { error("provider resolution forbidden") },
            pauseCanonicalAudio = {},
            requestScope = this,
            downloadedResolver = DownloadedVideoPlaybackResolver { DownloadedVideoPlaybackResolution.Ready(source) },
        )

        owner.openDownloaded(DownloadedVideoPlaybackRequest(source.operationId))
        yield()
        assertEquals(1, engine.prepareCount)
        owner.seekTo(12_345L)
        owner.enterFullscreen()
        owner.play()
        owner.pause()
        assertEquals(VideoPresentation.Fullscreen, owner.state.presentation)
        assertEquals(12_345L, owner.state.positionMs)
        assertEquals(source.operationId, owner.state.downloadedOperationId)
        assertEquals(1, engine.prepareCount)

        owner.enterSingle()
        owner.openDownloaded(DownloadedVideoPlaybackRequest(source.operationId))
        yield()
        assertEquals(VideoPresentation.Single, owner.state.presentation)
        assertEquals(1, engine.prepareCount)
    }

    @Test
    fun sameParentViewModelStoreReturnsSameDownloadedOwnerAndClearingStoreReleasesIt() {
        val engine = FakeEngine()
        val store = ViewModelStore()
        val factory = object : ViewModelProvider.Factory {
            @Suppress("UNCHECKED_CAST")
            override fun <T : ViewModel> create(modelClass: Class<T>): T = VideoPlaybackSessionOwner(
                engine = engine,
                sourceRepository = VideoSourceRepository { error("provider resolution forbidden") },
                pauseCanonicalAudio = {},
                downloadedResolver = DownloadedVideoPlaybackResolver {
                    DownloadedVideoPlaybackResolution.Failure(DownloadedVideoPlaybackFailure.CompletedRecordMissing)
                },
            ) as T
        }
        val provider = ViewModelProvider(store, factory)
        val singleSide = provider[VideoPlaybackSessionOwner::class.java]
        val fullscreenSide = provider[VideoPlaybackSessionOwner::class.java]

        assertSame(singleSide, fullscreenSide)
        store.clear()
        assertTrue(engine.released)
    }

    @Test
    fun downloadedPlayerErrorStaysLocalAndDoesNotMutateRemoteHistory() = runBlocking {
        val engine = FakeEngine()
        val history = RecordingHistoryRepository()
        val source = downloadedSource(operationId("eeeeeeeeeeeeeeee"), video("error").remoteRef)
        val owner = VideoPlaybackSessionOwner(
            engine = engine,
            sourceRepository = VideoSourceRepository { error("provider resolution forbidden") },
            pauseCanonicalAudio = {},
            requestScope = this,
            historyRepository = history,
            downloadedResolver = DownloadedVideoPlaybackResolver { DownloadedVideoPlaybackResolution.Ready(source) },
        )

        owner.openDownloaded(DownloadedVideoPlaybackRequest(source.operationId))
        yield()
        engine.emitPlayerErrorForPrepared(0, "corrupt local bytes")

        val failure = owner.state.failure as VideoPlaybackFailure.Downloaded
        assertEquals(DownloadedVideoPlaybackFailure.PlayerFailure("corrupt local bytes"), failure.reason)
        assertTrue(history.videoWrites.isEmpty())
    }

    private fun CoroutineScope.owner(
        engine: FakeEngine,
        historyRepository: PlaybackHistoryRepository? = null,
        positionProjectionScope: CoroutineScope? = null,
        pauseAudio: () -> Unit,
    ) = VideoPlaybackSessionOwner(
        engine = engine,
        sourceRepository = VideoSourceRepository { rendition ->
            VideoSourceResolutionResult.Success(
                ResolvedVideoSource(
                    videoRef = rendition.videoRef,
                    rendition = rendition,
                    primaryUrl = "https://fsmvpc.kugou.com/${rendition.providerHash}.mp4",
                    backupUrls = emptyList(),
                    expectedFileSize = rendition.filesize,
                    containerFamily = "mp4",
                ),
            )
        },
        pauseCanonicalAudio = pauseAudio,
        requestScope = this,
        positionProjectionScope = positionProjectionScope,
        historyRepository = historyRepository,
    )

    private fun video(nativeId: String = "17737761") = Video(
        remoteRef = RemoteCatalogRef(RemoteCatalogProvider.Kugou, RemoteCatalogEntityKind.Video, nativeId),
        title = "Video-$nativeId",
        durationMs = 233_600L,
    )

    private fun rendition(videoRef: RemoteCatalogRef) = VideoRendition(
        videoRef = videoRef,
        providerFamily = RemoteCatalogProvider.Kugou,
        codecFamily = "AVC_H264",
        providerTier = "hd",
        width = 1280,
        height = 720,
        providerHash = "BF743B9D631F8E0F920E0B42A3EB3C3C",
        containerFamily = "mp4",
    )

    private fun h265Rendition(videoRef: RemoteCatalogRef, hash: String, height: Int? = null) = VideoRendition(
        videoRef = videoRef,
        providerFamily = RemoteCatalogProvider.Kugou,
        codecFamily = "HEVC_H265",
        providerTier = "hd",
        width = null,
        height = height,
        providerHash = hash,
        containerFamily = "mp4",
    )

    private fun resolved(rendition: VideoRendition) = VideoSourceResolutionResult.Success(
        ResolvedVideoSource(
            videoRef = rendition.videoRef,
            rendition = rendition,
            primaryUrl = "https://fsmvpc.kugou.com/${rendition.providerHash}.mp4",
            backupUrls = emptyList(),
            expectedFileSize = rendition.filesize,
            containerFamily = "mp4",
        ),
    )

    private fun operationId(suffix: String) = VideoDownloadOperationId("vdo_$suffix")

    private fun downloadedSource(
        operationId: VideoDownloadOperationId,
        videoRef: RemoteCatalogRef,
    ) = VideoPlaybackPreparedSource.Downloaded(
        operationId = operationId,
        videoRef = videoRef,
        contentUri = "content://media/external_primary/video/media/${operationId.value.hashCode().toLong().let { if (it < 0) -it else it }}",
        mimeType = "video/mp4",
        presentation = DownloadedVideoPlaybackPresentation(
            operationId = operationId,
            videoRef = videoRef,
            title = "Downloaded-${operationId.value}",
            durationMs = 120_000L,
            rendition = VideoDownloadRenditionIdentity(
                providerFamily = videoRef.provider,
                codecFamily = "AVC_H264",
                providerTier = "hd",
                width = 1280,
                height = 720,
                bitrate = null,
                declaredFileSize = 8_000L,
                providerHash = "HASH-${operationId.value}",
                containerFamily = "mp4",
            ),
        ),
    )

    private fun timelineWithTag(tag: Any): Timeline = timelineWithMediaItem(
        MediaItem.Builder()
            .setMediaId("event-${tag.hashCode()}")
            .setUri("https://example.invalid/event.mp4")
            .setTag(tag)
            .build(),
    )

    private fun timelineWithMediaItem(mediaItem: MediaItem): Timeline = SinglePeriodTimeline(
        1_000_000L,
        true,
        false,
        false,
        null,
        mediaItem,
    )

    private class FakeEngine : VideoPlaybackEngine {
        var prepareCount = 0
        var playCount = 0
        var pauseCount = 0
        var released = false
        var clearCount = 0
        var currentPositionReadCount = 0
            private set
        val preparedVideoRefs = mutableListOf<RemoteCatalogRef>()
        val preparedSources = mutableListOf<VideoPlaybackPreparedSource>()
        private val preparedGenerations = mutableListOf<VideoPlaybackMediaGeneration>()
        private var listener: VideoPlaybackEngineListener? = null
        private var realPositionMs: Long = 0L
        override val currentPositionMs: Long
            get() {
                currentPositionReadCount += 1
                return realPositionMs
            }

        override fun prepare(
            source: VideoPlaybackPreparedSource,
            startPositionMs: Long,
            mediaGeneration: VideoPlaybackMediaGeneration,
        ) {
            prepareCount++
            preparedVideoRefs += source.videoRef
            preparedSources += source
            preparedGenerations += mediaGeneration
            realPositionMs = startPositionMs
        }

        override fun play() { playCount += 1 }
        override fun pause() { pauseCount += 1 }
        override fun seekTo(positionMs: Long) { realPositionMs = positionMs }
        override fun clear() { clearCount++ }
        override fun release() {
            released = true
            listener = null
        }
        override fun setListener(listener: VideoPlaybackEngineListener) { this.listener = listener }

        fun preparedGeneration(index: Int): VideoPlaybackMediaGeneration = preparedGenerations[index]

        fun emitPlaybackChanged(
            mediaGeneration: VideoPlaybackMediaGeneration,
            isPlaying: Boolean,
            positionMs: Long,
        ) {
            realPositionMs = positionMs
            listener?.onPlaybackChanged(mediaGeneration, isPlaying, positionMs)
        }

        fun advanceRealPositionTo(positionMs: Long) {
            realPositionMs = positionMs
        }

        fun emitPlaybackChangedForPrepared(index: Int, isPlaying: Boolean, positionMs: Long) {
            require(index in preparedVideoRefs.indices)
            emitPlaybackChanged(preparedGenerations[index], isPlaying, positionMs)
        }

        fun emitPlaybackStateChangedForPrepared(
            index: Int,
            isPlaying: Boolean,
            isBuffering: Boolean,
            positionMs: Long,
        ) {
            require(index in preparedVideoRefs.indices)
            realPositionMs = positionMs
            listener?.onPlaybackStateChanged(
                preparedGenerations[index],
                isPlaying = isPlaying,
                isBuffering = isBuffering,
                positionMs = positionMs,
            )
        }

        fun emitPlayerErrorForPrepared(index: Int, message: String) {
            require(index in preparedVideoRefs.indices)
            listener?.onPlayerError(preparedGenerations[index], message, realPositionMs)
        }

        fun emitEndedForPrepared(index: Int, positionMs: Long) {
            require(index in preparedVideoRefs.indices)
            realPositionMs = positionMs
            listener?.onPlaybackStateChanged(
                preparedGenerations[index],
                isPlaying = false,
                isBuffering = false,
                positionMs = positionMs,
                isEnded = true,
            )
        }
    }

    private class RecordingHistoryRepository : PlaybackHistoryRepository {
        val videoWrites = mutableListOf<PlaybackHistoryVideo>()
        private var sequence = 0L

        override fun snapshot() = PlaybackHistorySnapshot(PlaybackHistoryPersistentState())

        override fun recordAudio(command: PlaybackHistoryAudioCommand) =
            PlaybackHistoryWriteResult.Applied(sequence = ++sequence)

        override fun recordVideo(video: PlaybackHistoryVideo): PlaybackHistoryWriteResult {
            videoWrites += video
            return PlaybackHistoryWriteResult.Applied(sequence = ++sequence)
        }

        override fun removeSongs(keys: Collection<String>) = PlaybackHistoryWriteResult.Applied(removedCount = 0)

        override fun observe(observer: (PlaybackHistorySnapshot) -> Unit) = AutoCloseable { }
    }
}
