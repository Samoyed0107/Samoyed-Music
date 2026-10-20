package com.wenking.samoyedmusic.feature.video

import com.wenking.samoyedmusic.core.model.RemoteCatalogEntityKind
import com.wenking.samoyedmusic.core.model.RemoteCatalogProvider
import com.wenking.samoyedmusic.core.model.RemoteCatalogRef
import com.wenking.samoyedmusic.core.model.Video
import com.wenking.samoyedmusic.core.model.VideoRendition
import com.wenking.samoyedmusic.core.remote.KugouBackend
import com.wenking.samoyedmusic.core.remote.RemoteDataError
import com.wenking.samoyedmusic.data.remote.kugou.video.StandardMvBehavior
import com.wenking.samoyedmusic.data.remote.kugou.video.StandardMvClaim
import com.wenking.samoyedmusic.data.remote.kugou.video.StandardMvDecision
import com.wenking.samoyedmusic.data.remote.kugou.video.StandardMvPrivilegeGateway
import com.wenking.samoyedmusic.data.remote.kugou.video.StandardMvPrivilegeResult
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.yield
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class StandardMvPlaybackProductOwnerTest {
    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    @Test
    fun higherTierDiscoveryTimeoutOnlyDisablesThatRow() = runTest {
        val gateway = DynamicPrivilegeGateway().apply { pendingLevel = 3; pending = CompletableDeferred() }
        val owner = owner(FakeEngine(), gateway, SourceWire(), this)
        owner.open(VIDEO, allRenditions(), autoPlay = true)
        runCurrent()
        assertEquals(VideoPlaybackPhase.Playing, owner.state.phase)
        advanceTimeBy(25_001L)
        runCurrent()
        assertEquals(VideoPlaybackPhase.Playing, owner.state.phase)
        assertEquals(StandardMvProductRole.SD, standardMvRoleFor(requireNotNull(owner.state.selectedRendition)))
        assertFalse(owner.state.qualityOptions[1].enabled)
        assertEquals("播放授权状态暂未验证", owner.state.qualityOptions[1].disabledReason)
        assertTrue(owner.state.qualityOptions[3].enabled)
    }

    @Test
    fun failedLatestOverlappingSwitchRestoresLastWorkingSource() = runBlocking {
        val wire = SourceWire()
        val engine = FakeEngine()
        val owner = owner(engine, DynamicPrivilegeGateway(), wire, this)
        owner.open(VIDEO, allRenditions(), autoPlay = true)
        repeat(8) { yield() }
        val original = remotePrepared(owner)
        engine.currentPosition = 19_000L
        val gate = CompletableDeferred<Unit>()
        wire.pendingRole = StandardMvProductRole.HD
        wire.pending = gate
        owner.selectRendition(requireNotNull(owner.state.qualityOptions[1].rendition))
        repeat(3) { yield() }
        wire.failRole = StandardMvProductRole.RQ
        owner.selectRendition(requireNotNull(owner.state.qualityOptions[3].rendition))
        repeat(8) { yield() }
        gate.complete(Unit)
        repeat(8) { yield() }
        assertEquals(VideoPlaybackPhase.Playing, owner.state.phase)
        assertEquals(original, remotePrepared(owner))
        assertEquals(StandardMvProductRole.SD, standardMvRoleFor(requireNotNull(owner.state.selectedRendition)))
        assertEquals(19_000L, owner.state.positionMs)
        assertTrue(owner.state.userPlayIntent)
    }

    @Test
    fun failedAsyncSwitchPreservesPauseRequestedWhileWaiting() = runBlocking {
        val wire = SourceWire()
        val engine = FakeEngine()
        val owner = owner(engine, DynamicPrivilegeGateway(), wire, this)
        owner.open(VIDEO, allRenditions(), autoPlay = true)
        repeat(8) { yield() }
        engine.currentPosition = 14_000L
        val gate = CompletableDeferred<Unit>()
        wire.pendingRole = StandardMvProductRole.RQ
        wire.pending = gate
        wire.failRole = StandardMvProductRole.RQ
        owner.selectRendition(requireNotNull(owner.state.qualityOptions.last().rendition))
        repeat(3) { yield() }
        owner.pause()
        gate.complete(Unit)
        repeat(8) { yield() }
        assertFalse(owner.state.userPlayIntent)
        assertEquals(VideoPlaybackPhase.Paused, owner.state.phase)
        assertEquals(14_000L, owner.state.positionMs)
        assertEquals(StandardMvProductRole.SD, standardMvRoleFor(requireNotNull(owner.state.selectedRendition)))
        assertEquals(1, engine.playCount)
    }

    @Test
    fun lateOlderSwitchCannotOverwriteNewerSelectionPositionOrIntent() = runBlocking {
        val wire = SourceWire()
        val engine = FakeEngine()
        val owner = owner(engine, DynamicPrivilegeGateway(), wire, this)
        owner.open(VIDEO, allRenditions(), autoPlay = true)
        repeat(8) { yield() }
        engine.currentPosition = 18_000L
        owner.pause()
        owner.enterFullscreen()
        val gate = CompletableDeferred<Unit>()
        wire.pendingRole = StandardMvProductRole.HD
        wire.pending = gate
        owner.selectRendition(requireNotNull(owner.state.qualityOptions[1].rendition))
        repeat(3) { yield() }
        owner.selectRendition(requireNotNull(owner.state.qualityOptions[3].rendition))
        repeat(8) { yield() }
        gate.complete(Unit)
        repeat(8) { yield() }
        assertEquals(StandardMvProductRole.RQ, standardMvRoleFor(requireNotNull(owner.state.selectedRendition)))
        assertEquals(18_000L, owner.state.positionMs)
        assertFalse(owner.state.userPlayIntent)
        assertEquals(VideoPresentation.Fullscreen, owner.state.presentation)
        owner.enterSingle()
        assertEquals(18_000L, owner.state.positionMs)
        assertEquals(VideoPresentation.Single, owner.state.presentation)
        assertEquals(listOf(0L, 18_000L), engine.preparePositions)
    }

    @Test
    fun lowTierStartsWhileHigherTierAuthorityIsPendingAndSurvivesItsFailure() = runBlocking {
        val gate = CompletableDeferred<Unit>()
        val gateway = DynamicPrivilegeGateway().apply { pendingLevel = 3; pending = gate }
        val engine = FakeEngine()
        val owner = owner(engine, gateway, SourceWire(), this)
        owner.open(VIDEO, allRenditions(), autoPlay = true)
        repeat(8) { yield() }
        try {
            assertEquals(VideoPlaybackPhase.Playing, owner.state.phase)
            assertEquals(StandardMvProductRole.SD, standardMvRoleFor(requireNotNull(owner.state.selectedRendition)))
            assertFalse(owner.state.qualityOptions.single { it.label == "高清" }.enabled)
            assertTrue(owner.state.qualityOptions.single { it.label == "蓝光" }.enabled)
        } finally {
            gateway.decisions[3] = StandardMvDecision.TRANSPORT_ERROR
            gate.complete(Unit)
        }
        repeat(8) { yield() }
        assertEquals(VideoPlaybackPhase.Playing, owner.state.phase)
        assertEquals("播放授权状态暂未验证", owner.state.qualityOptions.single { it.label == "高清" }.disabledReason)
        assertEquals(1, engine.playCount)
    }

    @Test
    fun unavailableLowSourceBootstrapsNextGrantedExactRole() = runBlocking {
        val wire = SourceWire().apply { failRole = StandardMvProductRole.SD }
        val owner = owner(FakeEngine(), DynamicPrivilegeGateway(), wire, this)
        owner.open(VIDEO, allRenditions(), autoPlay = true)
        repeat(8) { yield() }
        assertEquals(VideoPlaybackPhase.Playing, owner.state.phase)
        assertEquals(StandardMvProductRole.HD, standardMvRoleFor(requireNotNull(owner.state.selectedRendition)))
        assertFalse(owner.state.qualityOptions.first().enabled)
    }

    @Test
    fun defaultBootstrapUsesLowestGrantedNativeRoleAndBuildsFourRows() = runBlocking {
        val gateway = DynamicPrivilegeGateway()
        val engine = FakeEngine()
        val wire = SourceWire()
        val owner = owner(engine, gateway, wire, this)

        owner.open(VIDEO, allRenditions(), autoPlay = true)
        yield()
        yield()

        assertEquals(listOf("标清", "高清", "超清", "蓝光"), owner.state.qualityOptions.map { it.label })
        assertTrue(owner.state.qualityOptions.all { it.enabled })
        assertEquals(StandardMvProductRole.SD, standardMvRoleFor(requireNotNull(owner.state.selectedRendition)))
        assertEquals(StandardMvProductRole.SD, standardMvRoleFor(remotePrepared(owner).resolvedSource.rendition))
        assertEquals(VideoPlaybackPhase.Playing, owner.state.phase)
        assertTrue(owner.state.userPlayIntent)
        assertEquals(listOf(2, 3, 4, 5), gateway.claims.map { it.level })
        assertTrue(gateway.claims.all { it.behavior == StandardMvBehavior.PLAY })
        assertEquals(StandardMvProductRole.entries, wire.resolvedRoles)
        assertEquals(1, engine.playCount)
    }

    @Test
    fun deniedHighTierDoesNotBlockLowTierBootstrapAndRemainsDisabled() = runBlocking {
        val gateway = DynamicPrivilegeGateway().apply {
            decisions[StandardMvProductRole.RQ.level] = StandardMvDecision.DENIED
        }
        val engine = FakeEngine()
        val wire = SourceWire()
        val owner = owner(engine, gateway, wire, this)

        owner.open(VIDEO, allRenditions(), autoPlay = true)
        yield()
        yield()

        assertEquals(StandardMvProductRole.SD, standardMvRoleFor(requireNotNull(owner.state.selectedRendition)))
        val rq = owner.state.qualityOptions.single { it.label == "蓝光" }
        assertFalse(rq.enabled)
        assertEquals("当前账户无此清晰度播放权限", rq.disabledReason)
        assertEquals(VideoPlaybackPhase.Playing, owner.state.phase)
        assertEquals(listOf(StandardMvProductRole.SD, StandardMvProductRole.HD, StandardMvProductRole.SQ), wire.resolvedRoles)
        assertTrue(gateway.claims.all { it.behavior == StandardMvBehavior.PLAY })
    }

    @Test
    fun brokenHigherTierSwitchRestoresOldSourcePositionAndPlayIntent() = runBlocking {
        val gateway = DynamicPrivilegeGateway()
        val engine = FakeEngine()
        val wire = SourceWire()
        val owner = owner(engine, gateway, wire, this)

        owner.open(VIDEO, allRenditions(), autoPlay = true)
        yield()
        yield()
        val original = remotePrepared(owner)
        engine.currentPosition = 12_345L
        wire.failRole = StandardMvProductRole.RQ
        val rq = requireNotNull(owner.state.qualityOptions.single { it.label == "蓝光" }.rendition)

        owner.selectRendition(rq)
        yield()
        yield()

        assertEquals(StandardMvProductRole.SD, standardMvRoleFor(requireNotNull(owner.state.selectedRendition)))
        assertEquals(original, remotePrepared(owner))
        assertEquals(12_345L, owner.state.positionMs)
        assertTrue(owner.state.userPlayIntent)
        assertEquals(VideoPlaybackPhase.Playing, owner.state.phase)
        val disabledRq = owner.state.qualityOptions.single { it.label == "蓝光" }
        assertFalse(disabledRq.enabled)
        assertEquals("该清晰度视频源暂不可用", disabledRq.disabledReason)
        assertEquals(StandardMvProductRole.entries + StandardMvProductRole.RQ, wire.resolvedRoles)
        assertEquals(listOf(0L, 12_345L), engine.preparePositions)
        assertEquals(2, engine.playCount)
    }

    @Test
    fun asynchronousPlayerErrorDuringSwitchRestoresLastAuthorizedSource() = runBlocking {
        val gateway = DynamicPrivilegeGateway()
        val engine = FakeEngine()
        val owner = owner(engine, gateway, SourceWire(), this)

        owner.open(VIDEO, allRenditions(), autoPlay = true)
        repeat(8) { yield() }
        val original = remotePrepared(owner)
        engine.currentPosition = 12_000L
        val rq = requireNotNull(owner.state.qualityOptions.single { it.label == "蓝光" }.rendition)

        owner.selectRendition(rq)
        repeat(8) { yield() }
        val failedGeneration = requireNotNull(engine.latestGeneration)
        engine.engineListener!!.onPlayerError(failedGeneration, "async decoder failure", 12_345L)

        assertEquals(StandardMvProductRole.SD, standardMvRoleFor(requireNotNull(owner.state.selectedRendition)))
        assertEquals(original, remotePrepared(owner))
        assertEquals(12_345L, owner.state.positionMs)
        assertTrue(owner.state.userPlayIntent)
        assertEquals(VideoPlaybackPhase.Playing, owner.state.phase)
        assertEquals(listOf(0L, 12_000L, 12_345L), engine.preparePositions)
    }

    @Test
    fun asynchronousPlayerErrorPreservesPauseRequestedAfterSwitchPrepared() = runBlocking {
        val engine = FakeEngine()
        val owner = owner(engine, DynamicPrivilegeGateway(), SourceWire(), this)

        owner.open(VIDEO, allRenditions(), autoPlay = true)
        repeat(8) { yield() }
        engine.currentPosition = 14_000L
        val rq = requireNotNull(owner.state.qualityOptions.single { it.label == "蓝光" }.rendition)
        owner.selectRendition(rq)
        repeat(8) { yield() }
        val failedGeneration = requireNotNull(engine.latestGeneration)
        owner.pause()
        val playCountBeforeFailure = engine.playCount

        engine.engineListener!!.onPlayerError(failedGeneration, "async decoder failure", 14_500L)

        assertEquals(StandardMvProductRole.SD, standardMvRoleFor(requireNotNull(owner.state.selectedRendition)))
        assertFalse(owner.state.userPlayIntent)
        assertEquals(VideoPlaybackPhase.Paused, owner.state.phase)
        assertEquals(14_500L, owner.state.positionMs)
        assertEquals(playCountBeforeFailure, engine.playCount)
    }

    @Test
    fun lateAsyncErrorFromOlderSwitchCannotRestoreOverNewerSelection() = runBlocking {
        val engine = FakeEngine()
        val owner = owner(engine, DynamicPrivilegeGateway(), SourceWire(), this)

        owner.open(VIDEO, allRenditions(), autoPlay = true)
        repeat(8) { yield() }
        val hd = requireNotNull(owner.state.qualityOptions.single { it.label == "高清" }.rendition)
        owner.selectRendition(hd)
        repeat(8) { yield() }
        val olderGeneration = requireNotNull(engine.latestGeneration)

        val rq = requireNotNull(owner.state.qualityOptions.single { it.label == "蓝光" }.rendition)
        owner.selectRendition(rq)
        repeat(8) { yield() }
        val newerGeneration = requireNotNull(engine.latestGeneration)
        engine.engineListener!!.onPlayerError(olderGeneration, "late old error", 7_000L)

        assertEquals(newerGeneration, engine.latestGeneration)
        assertEquals(StandardMvProductRole.RQ, standardMvRoleFor(requireNotNull(owner.state.selectedRendition)))
        assertEquals(VideoPlaybackPhase.Playing, owner.state.phase)
    }

    @Test
    fun expiredAuthorityDuringAsyncSwitchFailureDoesNotReplayFallback() = runBlocking {
        val gateway = DynamicPrivilegeGateway()
        val engine = FakeEngine()
        val owner = owner(engine, gateway, SourceWire(), this)

        owner.open(VIDEO, allRenditions(), autoPlay = true)
        repeat(8) { yield() }
        val rq = requireNotNull(owner.state.qualityOptions.single { it.label == "蓝光" }.rendition)
        owner.selectRendition(rq)
        repeat(8) { yield() }
        val failedGeneration = requireNotNull(engine.latestGeneration)
        val preparesBeforeFailure = engine.preparePositions.size
        gateway.current = false

        engine.engineListener!!.onPlayerError(failedGeneration, "stale authority", 9_000L)

        assertEquals(preparesBeforeFailure, engine.preparePositions.size)
        assertNull(owner.state.preparedSource)
        assertFalse(owner.state.userPlayIntent)
        assertEquals(VideoPlaybackPhase.Error, owner.state.phase)
    }

    @Test
    fun errorFromRestoredFallbackDoesNotEnterRestorationLoop() = runBlocking {
        val engine = FakeEngine()
        val owner = owner(engine, DynamicPrivilegeGateway(), SourceWire(), this)

        owner.open(VIDEO, allRenditions(), autoPlay = true)
        repeat(8) { yield() }
        val rq = requireNotNull(owner.state.qualityOptions.single { it.label == "蓝光" }.rendition)
        owner.selectRendition(rq)
        repeat(8) { yield() }
        engine.engineListener!!.onPlayerError(requireNotNull(engine.latestGeneration), "switch failure", 10_000L)
        val restoredGeneration = requireNotNull(engine.latestGeneration)
        val preparesAfterRestore = engine.preparePositions.size

        engine.engineListener!!.onPlayerError(restoredGeneration, "fallback failure", 10_500L)

        assertEquals(preparesAfterRestore, engine.preparePositions.size)
        assertEquals(VideoPlaybackPhase.Error, owner.state.phase)
        assertFalse(owner.state.userPlayIntent)
    }

    @Test
    fun asyncErrorAfterRouteLeaveCannotRestoreOldSwitch() = runBlocking {
        val engine = FakeEngine()
        val owner = owner(engine, DynamicPrivilegeGateway(), SourceWire(), this)

        owner.open(VIDEO, allRenditions(), autoPlay = true)
        repeat(8) { yield() }
        val rq = requireNotNull(owner.state.qualityOptions.single { it.label == "蓝光" }.rendition)
        owner.selectRendition(rq)
        repeat(8) { yield() }
        val staleGeneration = requireNotNull(engine.latestGeneration)
        owner.leaveVideoRouteFamily()

        engine.engineListener!!.onPlayerError(staleGeneration, "late route error", 1_000L)

        assertNull(owner.state.video)
        assertNull(owner.state.preparedSource)
    }

    @Test
    fun sessionReplacementRetiresPreparedSourceBeforeSeek() = runBlocking {
        val gateway = DynamicPrivilegeGateway()
        val engine = FakeEngine()
        val wire = SourceWire()
        val owner = owner(engine, gateway, wire, this)

        owner.open(VIDEO, allRenditions(), autoPlay = true)
        yield()
        yield()
        assertTrue(owner.state.preparedSource != null)
        gateway.current = false

        owner.seekTo(22_000L)

        assertEquals(0, engine.seekCount)
        assertNull(owner.state.preparedSource)
        assertFalse(owner.state.userPlayIntent)
        assertEquals(VideoPlaybackPhase.Error, owner.state.phase)
        val failure = owner.state.failure as VideoPlaybackFailure.SourceResolution
        assertEquals(
            RemoteDataError.AuthRequired,
            (failure.reason as VideoSourceResolutionFailure.Transport).error,
        )
        assertTrue(owner.state.qualityOptions.filter { it.rendition != null }.all { !it.enabled })
        assertTrue(engine.clearCount >= 1)
    }

    private fun owner(
        engine: FakeEngine,
        gateway: DynamicPrivilegeGateway,
        wire: SourceWire,
        scope: kotlinx.coroutines.CoroutineScope,
    ): VideoPlaybackSessionOwner {
        val repository = StandardMvAuthorizedSourceRepository(
            privileges = gateway,
            behavior = StandardMvBehavior.PLAY,
            delegate = VideoSourceRepository(wire::resolve),
        )
        return VideoPlaybackSessionOwner(
            engine = engine,
            sourceRepository = repository,
            pauseCanonicalAudio = {},
            requestScope = scope,
        )
    }

    private fun remotePrepared(owner: VideoPlaybackSessionOwner): VideoPlaybackPreparedSource.Remote =
        owner.state.preparedSource as VideoPlaybackPreparedSource.Remote

    private class DynamicPrivilegeGateway : StandardMvPrivilegeGateway {
        val decisions = StandardMvProductRole.entries.associate { it.level to StandardMvDecision.GRANTED }.toMutableMap()
        val claims = mutableListOf<StandardMvClaim>()
        var current = true
        var pendingLevel: Int? = null
        var pending: CompletableDeferred<Unit>? = null

        override suspend fun check(
            videoId: String,
            level: Int,
            hash: String,
            behavior: StandardMvBehavior,
        ): StandardMvPrivilegeResult {
            val claim = StandardMvClaim(videoId, level, hash, behavior, sessionGeneration = 11L)
            claims += claim
            if (level == pendingLevel) pending?.await()
            return StandardMvPrivilegeResult(decisions[level] ?: StandardMvDecision.UNKNOWN, claim)
        }

        override fun isCurrent(result: StandardMvPrivilegeResult): Boolean =
            current && result.claim.sessionGeneration == 11L
    }

    private class SourceWire {
        val resolvedRoles = mutableListOf<StandardMvProductRole>()
        var failRole: StandardMvProductRole? = null
        var pendingRole: StandardMvProductRole? = null
        var pending: CompletableDeferred<Unit>? = null

        suspend fun resolve(rendition: VideoRendition): VideoSourceResolutionResult {
            val role = requireNotNull(standardMvRoleFor(rendition))
            resolvedRoles += role
            if (role == pendingRole) pending?.await()
            if (role == failRole) {
                return VideoSourceResolutionResult.Failure(
                    VideoSourceResolutionFailure.SourceUnavailable(2, "fixture unavailable"),
                )
            }
            return VideoSourceResolutionResult.Success(
                ResolvedVideoSource(
                    videoRef = rendition.videoRef,
                    rendition = rendition,
                    primaryUrl = "https://example.invalid/${role.nativeRole.lowercase()}.mp4",
                    backupUrls = emptyList(),
                    expectedFileSize = rendition.filesize,
                    containerFamily = "mp4",
                ),
            )
        }
    }

    private class FakeEngine : VideoPlaybackEngine {
        var currentPosition = 0L
        var playCount = 0
        var pauseCount = 0
        var seekCount = 0
        var clearCount = 0
        var engineListener: VideoPlaybackEngineListener? = null
        var latestGeneration: VideoPlaybackMediaGeneration? = null
        val preparePositions = mutableListOf<Long>()
        val prepareGenerations = mutableListOf<VideoPlaybackMediaGeneration>()

        override val currentPositionMs: Long get() = currentPosition

        override fun prepare(
            source: VideoPlaybackPreparedSource,
            startPositionMs: Long,
            mediaGeneration: VideoPlaybackMediaGeneration,
        ) {
            currentPosition = startPositionMs
            latestGeneration = mediaGeneration
            preparePositions += startPositionMs
            prepareGenerations += mediaGeneration
        }

        override fun setListener(listener: VideoPlaybackEngineListener) {
            this.engineListener = listener
        }

        override fun play() {
            playCount += 1
        }

        override fun pause() {
            pauseCount += 1
        }

        override fun seekTo(positionMs: Long) {
            seekCount += 1
            currentPosition = positionMs
        }

        override fun clear() {
            clearCount += 1
        }

        override fun release() = Unit
    }

    private fun allRenditions(): List<VideoRendition> = StandardMvProductRole.entries.map { role ->
        VideoRendition(
            videoRef = VIDEO_REF,
            providerFamily = RemoteCatalogProvider.Kugou,
            codecFamily = "AVC_H264",
            providerTier = role.providerTier,
            width = when (role) {
                StandardMvProductRole.SD -> 640
                StandardMvProductRole.HD -> 960
                StandardMvProductRole.SQ -> 1280
                StandardMvProductRole.RQ -> 1920
            },
            height = when (role) {
                StandardMvProductRole.SD -> 360
                StandardMvProductRole.HD -> 540
                StandardMvProductRole.SQ -> 720
                StandardMvProductRole.RQ -> 1080
            },
            bitrate = role.level * 1_000_000L,
            filesize = role.level * 10_000_000L,
            providerHash = role.level.toString().repeat(32),
            containerFamily = "mp4",
            backend = KugouBackend.STANDARD,
        )
    }

    private companion object {
        val VIDEO_REF = RemoteCatalogRef(
            RemoteCatalogProvider.Kugou,
            RemoteCatalogEntityKind.Video,
            "17737761",
        )
        val VIDEO = Video(
            remoteRef = VIDEO_REF,
            title = "Standard MV fixture",
            durationMs = 180_000L,
        )
    }
}
