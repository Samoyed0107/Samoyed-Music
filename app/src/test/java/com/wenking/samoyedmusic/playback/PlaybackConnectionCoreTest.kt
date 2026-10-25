package com.wenking.samoyedmusic.playback

import com.wenking.samoyedmusic.core.model.AudioQuality
import com.wenking.samoyedmusic.core.model.FakeMusicData
import com.wenking.samoyedmusic.core.model.PlaybackAccess
import com.wenking.samoyedmusic.core.model.RemoteCatalogEntityKind
import com.wenking.samoyedmusic.core.model.RemoteCatalogProvider
import com.wenking.samoyedmusic.core.model.RemoteCatalogRef
import com.wenking.samoyedmusic.core.model.Song
import com.wenking.samoyedmusic.core.remote.RemoteFavoriteWriteMetadata
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class PlaybackConnectionCoreTest {
    private val song = FakeMusicData.songs.first()
    private val entries = listOf(
        PlaybackQueueEntry(
            occurrenceId = PlaybackQueueEntryId("occurrence-1"),
            song = song,
            source = PlaybackQueueSource.RemoteCatalog,
        ),
        PlaybackQueueEntry(
            occurrenceId = PlaybackQueueEntryId("occurrence-2"),
            song = song,
            source = PlaybackQueueSource.PrivateMusicCloud,
            sourceContext = cloudCanonicalTestEntry(song).sourceContext,
        ),
    )

    @Test
    fun `state merge keeps structural queue mode and occurrence authoritative while timing advances`() {
        val structural = structuralSnapshot(mode = PlaybackMode.Shuffle)
        val first = mergePlaybackControllerState(
            structural = structural,
            timing = timing(positionMs = 1_000L, bufferedPositionMs = 4_000L),
            previous = emptyPlaybackControllerState(),
        )
        val second = mergePlaybackControllerState(
            structural = structural,
            timing = timing(positionMs = 2_500L, bufferedPositionMs = 5_000L),
            previous = first,
        )

        assertEquals(entries, second.queueEntries)
        assertEquals(listOf("occurrence-1", "occurrence-2"), second.queueEntries.map { it.occurrenceId.value })
        assertEquals(PlaybackMode.Shuffle, second.playbackMode)
        assertEquals(entries[1].occurrenceId, second.currentOccurrence?.occurrenceId)
        assertEquals(2_500L, second.positionMs)
        assertEquals(5_000L, second.bufferedPositionMs)
        assertTrue(second.isPlaying)
    }

    @Test
    fun `remote projection uses runtime resolved quality instead of catalog song quality`() {
        val remoteSong = song.copy(quality = AudioQuality.HiRes)
        val entry = PlaybackQueueEntry(
            occurrenceId = PlaybackQueueEntryId("resolved-quality"),
            song = remoteSong,
            source = PlaybackQueueSource.RemoteCatalog,
            sourceContext = PlaybackSourceContext.RemoteResolution,
        )
        val structural = PlaybackStructuralSnapshot(
            queueEntries = listOf(entry),
            currentQueueIndex = 0,
            currentOccurrenceId = entry.occurrenceId,
            resolvedPlaybackQuality = AudioQuality.Standard,
            playbackMode = PlaybackMode.Sequential,
            phase = PlaybackPhase.Ready,
            error = null,
        )

        val projected = mergePlaybackControllerState(
            structural = structural,
            timing = timing(),
            previous = emptyPlaybackControllerState(),
        )

        assertEquals(AudioQuality.Standard, projected.currentPlaybackQuality)
        assertEquals(
            PlaybackQualityAvailability.Current,
            projected.qualityInfo?.capabilities?.single { it.quality == AudioQuality.Standard }?.availability,
        )
    }

    @Test
    fun `remote projection keeps unknown runtime quality truthful instead of falling back to song metadata`() {
        val remoteSong = song.copy(quality = AudioQuality.HiRes)
        val entry = PlaybackQueueEntry(
            occurrenceId = PlaybackQueueEntryId("unknown-quality"),
            song = remoteSong,
            source = PlaybackQueueSource.RemoteCatalog,
            sourceContext = PlaybackSourceContext.RemoteResolution,
        )
        val structural = PlaybackStructuralSnapshot(
            queueEntries = listOf(entry),
            currentQueueIndex = 0,
            currentOccurrenceId = entry.occurrenceId,
            resolvedPlaybackQuality = null,
            hasResolvedRemoteSourceAuthority = true,
            playbackMode = PlaybackMode.Sequential,
            phase = PlaybackPhase.Ready,
            error = null,
        )

        val projected = mergePlaybackControllerState(
            structural = structural,
            timing = timing(),
            previous = emptyPlaybackControllerState(),
        )

        assertEquals(AudioQuality.Unknown, projected.currentPlaybackQuality)
        assertEquals(AudioQuality.Unknown, projected.qualityInfo?.capabilities?.single()?.quality)
        assertTrue(projected.hasCurrentResolvedRemoteSourceAuthority)
    }

    @Test
    fun `non remote projection preserves existing song quality behavior`() {
        val localSong = song.copy(quality = AudioQuality.HiRes)
        val entry = PlaybackQueueEntry(
            occurrenceId = PlaybackQueueEntryId("local-quality"),
            song = localSong,
            source = PlaybackQueueSource.LocalLibrary,
            sourceContext = PlaybackSourceContext.LocalMediaLocation("content://media/audio/local-quality"),
        )
        val structural = PlaybackStructuralSnapshot(
            queueEntries = listOf(entry),
            currentQueueIndex = 0,
            currentOccurrenceId = entry.occurrenceId,
            resolvedPlaybackQuality = null,
            playbackMode = PlaybackMode.Sequential,
            phase = PlaybackPhase.Ready,
            error = null,
        )

        val projected = mergePlaybackControllerState(
            structural = structural,
            timing = timing(),
            previous = emptyPlaybackControllerState(),
        )

        assertEquals(AudioQuality.HiRes, projected.currentPlaybackQuality)
    }

    @Test
    fun `current remote occurrence projects favorite metadata and transition clears stale authority`() {
        val first = remoteEntry("favorite-first", "same-native")
        val second = remoteEntry("favorite-second", "same-native")
        val metadata = favoriteMetadata("first")
        val firstStructural = PlaybackStructuralSnapshot(
            queueEntries = listOf(first, second),
            currentQueueIndex = 0,
            currentOccurrenceId = first.occurrenceId,
            hasResolvedRemoteSourceAuthority = true,
            favoriteWriteMetadata = metadata,
            playbackMode = PlaybackMode.Sequential,
            phase = PlaybackPhase.Ready,
            error = null,
        )
        val firstState = mergePlaybackControllerState(firstStructural, timing(), emptyPlaybackControllerState())
        assertEquals(metadata, firstState.currentFavoriteWriteMetadata)
        assertTrue(firstState.hasCurrentResolvedRemoteSourceAuthority)

        val transitioned = mergePlaybackControllerState(
            structural = firstStructural.copy(
                currentQueueIndex = 1,
                currentOccurrenceId = second.occurrenceId,
                hasResolvedRemoteSourceAuthority = false,
                favoriteWriteMetadata = null,
            ),
            timing = timing(),
            previous = firstState,
        )
        assertEquals(second.occurrenceId, transitioned.currentOccurrence?.occurrenceId)
        assertNull(transitioned.currentFavoriteWriteMetadata)
        assertFalse(transitioned.hasCurrentResolvedRemoteSourceAuthority)
    }

    @Test
    fun `local occurrence never accepts remote favorite write metadata`() {
        val local = PlaybackQueueEntry(
            occurrenceId = PlaybackQueueEntryId("local-favorite"),
            song = song,
            source = PlaybackQueueSource.LocalLibrary,
            sourceContext = PlaybackSourceContext.LocalMediaLocation("content://media/audio/local-favorite"),
        )
        val projected = mergePlaybackControllerState(
            structural = PlaybackStructuralSnapshot(
                queueEntries = listOf(local),
                currentQueueIndex = 0,
                currentOccurrenceId = local.occurrenceId,
                favoriteWriteMetadata = favoriteMetadata("invalid-local"),
                playbackMode = PlaybackMode.Sequential,
                phase = PlaybackPhase.Ready,
                error = null,
            ),
            timing = timing(),
            previous = emptyPlaybackControllerState(),
        )

        assertNull(projected.currentFavoriteWriteMetadata)
    }

    @Test
    fun `paused projection retains stable sampled position without structural replacement`() {
        val structural = structuralSnapshot()
        val paused = mergePlaybackControllerState(
            structural = structural,
            timing = timing(isPlaying = false, positionMs = 3_250L, phase = PlaybackPhase.Ready),
            previous = emptyPlaybackControllerState(),
        )
        val stillPaused = mergePlaybackControllerState(
            structural = structural,
            timing = timing(isPlaying = false, positionMs = paused.positionMs, phase = PlaybackPhase.Ready),
            previous = paused,
        )

        assertFalse(stillPaused.isPlaying)
        assertEquals(3_250L, stillPaused.positionMs)
        assertEquals(entries, stillPaused.queueEntries)
        assertEquals(PlaybackPhase.Ready, stillPaused.playbackPhase)
    }

    @Test
    fun `merge preserves preparing and projects buffering ready and stable errors`() {
        val preparing = mergePlaybackControllerState(
            structural = structuralSnapshot(phase = PlaybackPhase.Preparing),
            timing = timing(phase = PlaybackPhase.Idle),
            previous = emptyPlaybackControllerState(),
        )
        val buffering = mergePlaybackControllerState(
            structural = structuralSnapshot(),
            timing = timing(phase = PlaybackPhase.Buffering),
            previous = preparing,
        )
        val ready = mergePlaybackControllerState(
            structural = structuralSnapshot(),
            timing = timing(phase = PlaybackPhase.Ready),
            previous = buffering,
        )
        val failed = mergePlaybackControllerState(
            structural = structuralSnapshot(),
            timing = timing(phase = PlaybackPhase.Ready),
            previous = ready,
            facadeError = PlaybackError.EngineFailure("rejected"),
        )

        assertEquals(PlaybackPhase.Preparing, preparing.playbackPhase)
        assertEquals(PlaybackPhase.Buffering, buffering.playbackPhase)
        assertEquals(PlaybackPhase.Ready, ready.playbackPhase)
        assertEquals(PlaybackPhase.Error, failed.playbackPhase)
        assertTrue(failed.playbackError is PlaybackError.EngineFailure)
        assertEquals(entries, failed.queueEntries)
    }

    @Test
    fun `disconnect and reconnect preserve service queue mode and occurrence instead of fake defaults`() {
        val structural = structuralSnapshot(mode = PlaybackMode.SingleRepeat)
        val connected = mergePlaybackControllerState(
            structural = structural,
            timing = timing(positionMs = 4_000L),
            previous = emptyPlaybackControllerState(),
        )
        val disconnected = mergePlaybackControllerState(
            structural = structural,
            timing = timing(connected = false, isPlaying = false, positionMs = 4_000L),
            previous = connected,
        )
        val reconnected = mergePlaybackControllerState(
            structural = structural,
            timing = timing(positionMs = 7_000L),
            previous = disconnected,
        )

        assertEquals(entries, reconnected.queueEntries)
        assertEquals(PlaybackMode.SingleRepeat, reconnected.playbackMode)
        assertEquals(entries[1].occurrenceId, reconnected.currentOccurrence?.occurrenceId)
        assertEquals(7_000L, reconnected.positionMs)
    }

    @Test
    fun `router uses standard transport for play pause seek next and previous`() {
        val surface = RecordingCommandSurface()
        val router = router(surface)

        router.play()
        router.pause()
        router.seekTo(1_234L)
        router.next()
        router.previous()

        assertEquals(listOf("play", "pause", "seek:1234", "next", "previous"), surface.standardCalls)
        assertTrue(surface.domainCommands.isEmpty())
    }

    @Test
    fun `router sends approved queue mode and occurrence quality operations through domain commands`() {
        val surface = RecordingCommandSurface()
        val router = router(surface)

        router.playQueueEntries(entries, 1)
        router.enqueueNextEntries(entries.take(1))
        router.playQueueOccurrence(entries[1].occurrenceId)
        router.removeQueueItem(0)
        router.clearQueue()
        router.setPlaybackMode(PlaybackMode.Shuffle)
        router.requestPlaybackQuality(entries[1].occurrenceId, AudioQuality.HiRes)

        assertTrue(surface.standardCalls.isEmpty())
        assertEquals(
            listOf(
                PlaybackControllerDomainCommand.PlayQueue::class,
                PlaybackControllerDomainCommand.EnqueueNext::class,
                PlaybackControllerDomainCommand.PlayOccurrence::class,
                PlaybackControllerDomainCommand.RemoveOccurrence::class,
                PlaybackControllerDomainCommand.ClearQueue::class,
                PlaybackControllerDomainCommand.SetPlaybackMode::class,
                PlaybackControllerDomainCommand.RequestPlaybackQuality::class,
            ),
            surface.domainCommands.map { it::class },
        )
        val replacement = surface.domainCommands[0] as PlaybackControllerDomainCommand.PlayQueue
        assertEquals(listOf(song, song), replacement.entries.map(PlaybackQueueSeed::song))
        assertEquals(1, replacement.startIndex)
        val quality = surface.domainCommands.last() as PlaybackControllerDomainCommand.RequestPlaybackQuality
        assertEquals(entries[1].occurrenceId, quality.occurrenceId)
        assertEquals(AudioQuality.HiRes, quality.requestedQuality)
    }

    @Test
    fun `rejected custom result never fabricates local queue mutation`() {
        val surface = RecordingCommandSurface(domainResult = false)
        var authoritativeState = stateForRouter()
        val before = authoritativeState
        val rejections = mutableListOf<String>()
        val router = PlaybackControllerCommandRouter(
            stateProvider = { authoritativeState },
            surface = surface,
            onRejected = rejections::add,
        )

        router.removeQueueItem(0)

        assertSame(before, authoritativeState)
        assertEquals(entries, authoritativeState.queueEntries)
        assertEquals(1, rejections.size)
    }

    @Test
    fun `stale custom command rejection cannot overwrite newer generation state or error`() {
        var generation = 1L
        val generationOneController = Any()
        val generationTwoController = Any()
        var currentController: Any? = generationOneController
        var released = false
        var projectedState = stateForRouter()
        val surface = PendingFencedCommandSurface(
            generationProvider = { generation },
            controllerProvider = { currentController },
            releasedProvider = { released },
        )
        val router = routerWithProjectedError(
            surface = surface,
            stateProvider = { projectedState },
            stateConsumer = { projectedState = it },
        )

        router.removeQueueItem(0)

        generation += 1 // disconnect invalidates generation 1
        currentController = null
        generation += 1 // reconnect establishes the next active generation
        currentController = generationTwoController
        projectedState = mergePlaybackControllerState(
            structural = structuralSnapshot(),
            timing = timing(),
            previous = projectedState,
            facadeError = PlaybackError.EngineFailure("newer generation error"),
        )
        val newerGenerationState = projectedState

        surface.complete(false)

        assertSame(newerGenerationState, projectedState)
        assertEquals("newer generation error", (projectedState.playbackError as PlaybackError.EngineFailure).detail)
        assertEquals(entries, projectedState.queueEntries)
        assertFalse(released)
    }

    @Test
    fun `stale custom command success has no local structural side effect`() {
        var generation = 1L
        val generationOneController = Any()
        val generationTwoController = Any()
        var currentController: Any? = generationOneController
        var projectedState = stateForRouter()
        val surface = PendingFencedCommandSurface(
            generationProvider = { generation },
            controllerProvider = { currentController },
            releasedProvider = { false },
        )
        val router = routerWithProjectedError(
            surface = surface,
            stateProvider = { projectedState },
            stateConsumer = { projectedState = it },
        )

        router.clearQueue()

        generation += 1
        currentController = null
        generation += 1
        currentController = generationTwoController
        projectedState = mergePlaybackControllerState(
            structural = structuralSnapshot(mode = PlaybackMode.SingleRepeat),
            timing = timing(positionMs = 7_000L),
            previous = projectedState,
        )
        val newerGenerationState = projectedState

        surface.complete(true)

        assertSame(newerGenerationState, projectedState)
        assertEquals(entries, projectedState.queueEntries)
        assertEquals(PlaybackMode.SingleRepeat, projectedState.playbackMode)
        assertEquals(7_000L, projectedState.positionMs)
    }

    @Test
    fun `current custom command rejection still uses existing error path`() {
        val controller = Any()
        var projectedState = stateForRouter()
        val surface = PendingFencedCommandSurface(
            generationProvider = { 7L },
            controllerProvider = { controller },
            releasedProvider = { false },
        )
        val router = routerWithProjectedError(
            surface = surface,
            stateProvider = { projectedState },
            stateConsumer = { projectedState = it },
        )

        router.removeQueueItem(0)
        surface.complete(false)

        assertEquals(PlaybackPhase.Error, projectedState.playbackPhase)
        assertTrue(projectedState.playbackError is PlaybackError.EngineFailure)
        assertEquals(entries, projectedState.queueEntries)
    }

    @Test
    fun `current custom command success waits for authoritative structural snapshot`() {
        val controller = Any()
        var projectedState = stateForRouter()
        val before = projectedState
        val surface = PendingFencedCommandSurface(
            generationProvider = { 9L },
            controllerProvider = { controller },
            releasedProvider = { false },
        )
        val router = routerWithProjectedError(
            surface = surface,
            stateProvider = { projectedState },
            stateConsumer = { projectedState = it },
        )

        router.clearQueue()
        surface.complete(true)

        assertSame(before, projectedState)
        assertEquals(entries, projectedState.queueEntries)
        assertEquals(PlaybackPhase.Ready, projectedState.playbackPhase)
    }

    @Test
    fun `position sampler advances without duplicate loops and stops cleanly when disconnected`() {
        val scheduler = RecordingSamplingScheduler()
        var connectedAndPlaying = true
        var samples = 0
        val sampler = PlaybackPositionSampler(
            intervalMs = 350L,
            scheduler = scheduler,
            shouldSample = { connectedAndPlaying },
            sample = { samples += 1 },
        )

        sampler.sync()
        sampler.sync()
        assertEquals(1, scheduler.activeCount())

        scheduler.runNext()
        assertEquals(1, samples)
        assertEquals(1, scheduler.activeCount())

        connectedAndPlaying = false
        scheduler.runNext()
        assertEquals(1, samples)
        assertEquals(0, scheduler.activeCount())

        sampler.sync()
        assertEquals(0, scheduler.activeCount())
        sampler.stop()
        assertEquals(0, scheduler.activeCount())
    }


    @Test
    fun `production sample sync reentrancy keeps one future tick for 1000 ticks`() {
        val scheduler = RecordingSamplingScheduler()
        var samples = 0
        lateinit var sampler: PlaybackPositionSampler
        sampler = PlaybackPositionSampler(350L, scheduler, { true }) {
            samples += 1
            repeat(3) { sampler.sync() }
            assertEquals(0, scheduler.activeCount())
        }

        sampler.sync()
        assertEquals(1, scheduler.activeCount())
        repeat(1_000) { tick ->
            repeat(3) { sampler.sync() }
            assertEquals(1, scheduler.activeCount())
            scheduler.runNext()
            assertEquals(tick + 1, samples)
            assertEquals(1, scheduler.activeCount())
        }
    }

    @Test
    fun `inactive sync inside sample leaves no future ticks`() {
        val scheduler = RecordingSamplingScheduler()
        var active = true
        var samples = 0
        lateinit var sampler: PlaybackPositionSampler
        sampler = PlaybackPositionSampler(350L, scheduler, { active }) {
            samples += 1
            sampler.sync()
            active = false
            sampler.sync()
        }

        sampler.sync()
        scheduler.runNext()
        assertEquals(1, samples)
        assertEquals(0, scheduler.activeCount())
        scheduler.runNext()
        assertEquals(1, samples)
    }

    @Test
    fun `explicit stop inside sample cannot be undone by callback tail`() {
        val scheduler = RecordingSamplingScheduler()
        var samples = 0
        lateinit var sampler: PlaybackPositionSampler
        sampler = PlaybackPositionSampler(350L, scheduler, { true }) {
            samples += 1
            sampler.sync()
            sampler.stop()
        }

        sampler.sync()
        scheduler.runNext()
        assertEquals(0, scheduler.activeCount())
        scheduler.runNext()
        assertEquals(1, samples)
    }

    @Test
    fun `external stop fences cancelled callbacks and restart establishes one loop`() {
        val scheduler = RecordingSamplingScheduler()
        var samples = 0
        lateinit var sampler: PlaybackPositionSampler
        sampler = PlaybackPositionSampler(350L, scheduler, { true }) {
            samples += 1
            sampler.sync()
        }

        sampler.sync()
        repeat(5) { scheduler.runNext() }
        val stale = scheduler.nextBlock()
        sampler.stop()
        assertEquals(0, scheduler.activeCount())
        stale()
        scheduler.runNext()
        assertEquals(5, samples)
        assertEquals(0, scheduler.activeCount())

        repeat(10) { sampler.sync() }
        assertEquals(1, scheduler.activeCount())
        stale()
        assertEquals(5, samples)
        assertEquals(1, scheduler.activeCount())
        repeat(5) {
            scheduler.runNext()
            assertEquals(1, scheduler.activeCount())
        }
        assertEquals(10, samples)
        sampler.stop()
        assertEquals(0, scheduler.activeCount())
    }

    @Test
    fun `release or disconnect conditions prevent stale sampling and external resync`() {
        val scheduler = RecordingSamplingScheduler()
        var connected = true
        var released = false
        var samples = 0
        val sampler = PlaybackPositionSampler(350L, scheduler, { connected && !released }) {
            samples += 1
        }

        sampler.sync()
        val disconnectedTick = scheduler.nextBlock()
        sampler.stop()
        connected = false
        disconnectedTick()
        sampler.sync()
        assertEquals(0, scheduler.activeCount())

        connected = true
        sampler.sync()
        val releasedTick = scheduler.nextBlock()
        sampler.stop()
        released = true
        releasedTick()
        disconnectedTick()
        sampler.sync()
        assertEquals(0, scheduler.activeCount())
        assertEquals(0, samples)
    }

    @Test
    fun `stop and restart within sample defer one new loop until sample returns`() {
        val scheduler = RecordingSamplingScheduler()
        var samples = 0
        lateinit var sampler: PlaybackPositionSampler
        sampler = PlaybackPositionSampler(350L, scheduler, { true }) {
            samples += 1
            sampler.stop()
            repeat(3) { sampler.sync() }
            assertEquals(0, scheduler.activeCount())
        }

        sampler.sync()
        repeat(10) {
            scheduler.runNext()
            assertEquals(it + 1, samples)
            assertEquals(1, scheduler.activeCount())
        }
    }

    private fun router(surface: RecordingCommandSurface) = PlaybackControllerCommandRouter(
        stateProvider = ::stateForRouter,
        surface = surface,
        onRejected = { error("Unexpected rejection: $it") },
    )

    private fun routerWithProjectedError(
        surface: PlaybackControllerCommandSurface,
        stateProvider: () -> PlayerUiState,
        stateConsumer: (PlayerUiState) -> Unit,
    ) = PlaybackControllerCommandRouter(
        stateProvider = stateProvider,
        surface = surface,
        onRejected = { detail ->
            stateConsumer(
                mergePlaybackControllerState(
                    structural = structuralSnapshot(),
                    timing = timing(),
                    previous = stateProvider(),
                    facadeError = PlaybackError.EngineFailure(detail),
                ),
            )
        },
    )

    private fun stateForRouter(): PlayerUiState = mergePlaybackControllerState(
        structural = structuralSnapshot(),
        timing = timing(),
        previous = emptyPlaybackControllerState(),
    )

    private fun structuralSnapshot(
        mode: PlaybackMode = PlaybackMode.Sequential,
        phase: PlaybackPhase = PlaybackPhase.Ready,
    ) = PlaybackStructuralSnapshot(
        queueEntries = entries,
        currentQueueIndex = 1,
        currentOccurrenceId = entries[1].occurrenceId,
        playbackMode = mode,
        phase = phase,
        error = null,
    )

    private fun timing(
        connected: Boolean = true,
        isPlaying: Boolean = true,
        positionMs: Long = 1_000L,
        bufferedPositionMs: Long = 2_000L,
        phase: PlaybackPhase = PlaybackPhase.Ready,
    ) = PlaybackControllerTiming(
        connected = connected,
        isPlaying = isPlaying,
        positionMs = positionMs,
        durationMs = 60_000L,
        bufferedPositionMs = bufferedPositionMs,
        phase = phase,
        hasPrevious = true,
        hasNext = false,
    )

    private fun remoteEntry(occurrence: String, nativeId: String): PlaybackQueueEntry {
        val ref = RemoteCatalogRef(RemoteCatalogProvider.Kugou, RemoteCatalogEntityKind.Song, nativeId)
        return PlaybackQueueEntry(
            occurrenceId = PlaybackQueueEntryId(occurrence),
            song = Song(
                id = ref.canonicalId(),
                hash = "hash-$nativeId",
                title = nativeId,
                artist = "Samoyed",
                album = null,
                artworkUrl = null,
                durationMs = 60_000L,
                quality = AudioQuality.Standard,
                playbackAccess = PlaybackAccess.Unresolved,
            ),
            source = PlaybackQueueSource.RemoteCatalog,
            sourceContext = PlaybackSourceContext.RemoteResolution,
        )
    }

    private fun favoriteMetadata(tag: String) = RemoteFavoriteWriteMetadata(
        providerHash = "hash-$tag",
        timelenMs = 60_000L,
        sizeBytes = 1_000_000L,
        providerBitrate = 128_000,
    )

    private class RecordingCommandSurface(
        private val domainResult: Boolean = true,
    ) : PlaybackControllerCommandSurface {
        val standardCalls = mutableListOf<String>()
        val domainCommands = mutableListOf<PlaybackControllerDomainCommand>()

        override fun play(): Boolean = true.also { standardCalls += "play" }
        override fun pause(): Boolean = true.also { standardCalls += "pause" }
        override fun seekTo(positionMs: Long): Boolean = true.also { standardCalls += "seek:$positionMs" }
        override fun next(): Boolean = true.also { standardCalls += "next" }
        override fun previous(): Boolean = true.also { standardCalls += "previous" }
        override fun sendDomainCommand(
            command: PlaybackControllerDomainCommand,
            onResult: (Boolean) -> Unit,
        ): Boolean {
            domainCommands += command
            onResult(domainResult)
            return true
        }
    }

    private class PendingFencedCommandSurface(
        private val generationProvider: () -> Long,
        private val controllerProvider: () -> Any?,
        private val releasedProvider: () -> Boolean,
    ) : PlaybackControllerCommandSurface {
        private var pendingResult: ((Boolean) -> Unit)? = null

        override fun play(): Boolean = true
        override fun pause(): Boolean = true
        override fun seekTo(positionMs: Long): Boolean = true
        override fun next(): Boolean = true
        override fun previous(): Boolean = true

        override fun sendDomainCommand(
            command: PlaybackControllerDomainCommand,
            onResult: (Boolean) -> Unit,
        ): Boolean {
            val originatingGeneration = generationProvider()
            val originatingController = controllerProvider() ?: return false
            pendingResult = { success ->
                if (
                    isPlaybackConnectionOriginCurrent(
                        originatingGeneration = originatingGeneration,
                        originatingController = originatingController,
                        currentGeneration = generationProvider(),
                        currentController = controllerProvider(),
                        released = releasedProvider(),
                    )
                ) {
                    onResult(success)
                }
            }
            return true
        }

        fun complete(success: Boolean) {
            checkNotNull(pendingResult).invoke(success)
            pendingResult = null
        }
    }

    private class RecordingSamplingScheduler : PlaybackSamplingScheduler {
        private data class Task(val block: () -> Unit, var cancelled: Boolean = false)

        private val tasks = ArrayDeque<Task>()

        override fun schedule(delayMs: Long, block: () -> Unit): PlaybackSamplingHandle {
            assertEquals(350L, delayMs)
            val task = Task(block)
            tasks += task
            return PlaybackSamplingHandle { task.cancelled = true }
        }

        fun activeCount(): Int = tasks.count { !it.cancelled }

        fun nextBlock(): () -> Unit = tasks.first { !it.cancelled }.block

        fun runNext() {
            while (tasks.isNotEmpty()) {
                val task = tasks.removeFirst()
                if (!task.cancelled) {
                    task.block()
                    return
                }
            }
        }
    }
}
