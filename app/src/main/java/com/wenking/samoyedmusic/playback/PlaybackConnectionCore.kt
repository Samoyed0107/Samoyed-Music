package com.wenking.samoyedmusic.playback

import com.wenking.samoyedmusic.core.model.AudioQuality
import com.wenking.samoyedmusic.core.model.Song

internal data class PlaybackControllerTiming(
    val connected: Boolean = false,
    val isPlaying: Boolean = false,
    val positionMs: Long = 0L,
    val durationMs: Long = 0L,
    val bufferedPositionMs: Long = 0L,
    val phase: PlaybackPhase = PlaybackPhase.Idle,
    val error: PlaybackError.EngineFailure? = null,
    val hasPrevious: Boolean = false,
    val hasNext: Boolean = false,
)

internal fun mergePlaybackControllerState(
    structural: PlaybackStructuralSnapshot?,
    timing: PlaybackControllerTiming,
    previous: PlayerUiState,
    facadeError: PlaybackError? = null,
): PlayerUiState {
    val entries = structural?.queueEntries ?: previous.queueEntries
    val currentIndex = structural?.currentQueueIndex
        ?.takeIf { it == -1 || it in entries.indices }
        ?: previous.currentQueueIndex.takeIf { it == -1 || it in entries.indices }
        ?: -1
    val currentEntry = entries.getOrNull(currentIndex)
    val currentSong = currentEntry?.song
    val duration = timing.durationMs.takeIf { it > 0L }
        ?: currentEntry?.presentation?.durationMs?.coerceAtLeast(0L)
        ?: previous.durationMs.coerceAtLeast(0L)
    val position = timing.positionMs.coerceAtLeast(0L).let { value ->
        if (duration > 0L) value.coerceAtMost(duration) else value
    }
    val buffered = timing.bufferedPositionMs.coerceAtLeast(0L).let { value ->
        if (duration > 0L) value.coerceAtMost(duration) else value
    }
    val structuralError = structural?.error
    val effectiveError = facadeError ?: structuralError ?: timing.error
    val phase = when {
        effectiveError != null -> PlaybackPhase.Error
        structural?.phase == PlaybackPhase.Preparing && timing.phase == PlaybackPhase.Idle -> PlaybackPhase.Preparing
        else -> timing.phase
    }
    return PlayerUiState(
        queueEntries = entries,
        currentQueueIndex = currentIndex,
        isPlaying = timing.connected && timing.isPlaying && currentEntry != null,
        positionMs = position,
        durationMs = duration,
        bufferedPositionMs = buffered,
        playbackMode = structural?.playbackMode ?: previous.playbackMode,
        playbackPhase = phase,
        playbackError = effectiveError?.takeIf { phase == PlaybackPhase.Error },
        hasPrevious = if (timing.connected) timing.hasPrevious else previous.hasPrevious,
        hasNext = if (timing.connected) timing.hasNext else previous.hasNext,
        qualityInfo = currentEntry?.let { entry ->
            if (entry.requiresPrivateMusicCloudResolution()) {
                PlaybackQualityInfo(AudioQuality.Unknown,
                    listOf(PlaybackQualityCapability(AudioQuality.Unknown, PlaybackQualityAvailability.Current)),
                    com.wenking.samoyedmusic.core.model.PlaybackAccess.Unresolved)
            } else if (entry.requiresRemoteCatalogResolution()) {
                PlaybackQualityInfo.forResolvedPlayback(
                    song = requireNotNull(entry.song),
                    resolvedQuality = structural?.resolvedPlaybackQuality,
                    manualSwitchSupported = structural?.qualitySwitchAvailable == true,
                )
            } else if (entry.requiresProviderNativeRemoteResolution()) {
                PlaybackQualityInfo.forProviderNativeResolvedPlayback(
                    resolvedQuality = structural?.takeIf { it.currentOccurrenceId == entry.occurrenceId }
                        ?.resolvedPlaybackQuality,
                    manualSwitchSupported = structural?.currentOccurrenceId == entry.occurrenceId &&
                        structural.qualitySwitchAvailable && entry.isEligibleForCurrentRemoteQualitySwitch(),
                )
            } else {
                entry.song?.let(PlaybackQualityInfo::forSong)
            }
        },
        hasCurrentResolvedRemoteSourceAuthority = structural
            ?.takeIf { snapshot ->
                currentEntry?.requiresRemoteSourceResolution() == true &&
                    snapshot.currentOccurrenceId == currentEntry.occurrenceId
            }
            ?.hasResolvedRemoteSourceAuthority == true,
        currentFavoriteWriteMetadata = structural
            ?.takeIf { snapshot ->
                currentEntry?.requiresRemoteSourceResolution() == true &&
                    snapshot.currentOccurrenceId == currentEntry.occurrenceId
            }
            ?.favoriteWriteMetadata,
    )
}

internal fun emptyPlaybackControllerState(): PlayerUiState = PlayerUiState(
    queueEntries = emptyList(),
    currentQueueIndex = -1,
    isPlaying = false,
    positionMs = 0L,
    durationMs = 0L,
    bufferedPositionMs = 0L,
    playbackMode = PlaybackMode.Sequential,
    playbackPhase = PlaybackPhase.Idle,
    playbackError = null,
    hasPrevious = false,
    hasNext = false,
    qualityInfo = null,
    hasCurrentResolvedRemoteSourceAuthority = false,
    currentFavoriteWriteMetadata = null,
)

internal fun isPlaybackConnectionOriginCurrent(
    originatingGeneration: Long,
    originatingController: Any,
    currentGeneration: Long,
    currentController: Any?,
    released: Boolean,
): Boolean =
    !released &&
        originatingGeneration == currentGeneration &&
        originatingController === currentController

internal sealed interface PlaybackControllerDomainCommand {
    data class PlayQueue(
        val entries: List<PlaybackQueueSeed>,
        val startIndex: Int,
        val diagnosticSource: PlaybackQueueDiagnosticSource = PlaybackQueueDiagnosticSource.NONE,
    ) : PlaybackControllerDomainCommand
    data class EnqueueNext(val entries: List<PlaybackQueueSeed>) : PlaybackControllerDomainCommand
    data class PlayOccurrence(val occurrenceId: PlaybackQueueEntryId) : PlaybackControllerDomainCommand
    data class RemoveOccurrence(val occurrenceId: PlaybackQueueEntryId) : PlaybackControllerDomainCommand
    data object ClearQueue : PlaybackControllerDomainCommand
    data class SetPlaybackMode(val mode: PlaybackMode) : PlaybackControllerDomainCommand
    data class RequestPlaybackQuality(
        val occurrenceId: PlaybackQueueEntryId,
        val requestedQuality: AudioQuality,
    ) : PlaybackControllerDomainCommand
}

internal interface PlaybackControllerCommandSurface {
    fun play(): Boolean
    fun pause(): Boolean
    fun seekTo(positionMs: Long): Boolean
    fun next(): Boolean
    fun previous(): Boolean
    fun sendDomainCommand(command: PlaybackControllerDomainCommand, onResult: (Boolean) -> Unit): Boolean
}

internal class PlaybackControllerCommandRouter(
    private val stateProvider: () -> PlayerUiState,
    private val surface: PlaybackControllerCommandSurface,
    private val onRejected: (String) -> Unit,
    private val shouldPauseOnToggle: () -> Boolean = { stateProvider().isPlaying },
) {
    fun play() = standard("play", surface::play)

    fun pause() = standard("pause", surface::pause)

    fun togglePlayPause() {
        if (shouldPauseOnToggle()) pause() else play()
    }

    fun playQueue(songs: List<Song>, startIndex: Int) =
        playQueue(songs, startIndex, PlaybackQueueDiagnosticSource.NONE)

    fun playQueue(songs: List<Song>, startIndex: Int, diagnosticSource: PlaybackQueueDiagnosticSource) =
        playQueueFromSource(songs, startIndex, PlaybackQueueSource.RemoteCatalog, diagnosticSource)

    fun playQueueFromSource(songs: List<Song>, startIndex: Int, source: PlaybackQueueSource) {
        playQueueFromSource(songs, startIndex, source, PlaybackQueueDiagnosticSource.NONE)
    }

    private fun playQueueFromSource(
        songs: List<Song>,
        startIndex: Int,
        source: PlaybackQueueSource,
        diagnosticSource: PlaybackQueueDiagnosticSource,
    ) {
        if (songs.isEmpty()) return
        custom(
            PlaybackControllerDomainCommand.PlayQueue(
                entries = songs.map { song ->
                    PlaybackQueueSeed(
                        song = song,
                        source = source,
                        sourceContext = PlaybackSourceContext.RemoteResolution,
                    )
                },
                startIndex = startIndex.coerceIn(songs.indices),
                diagnosticSource = diagnosticSource,
            ),
        )
    }

    fun playQueueEntries(entries: List<PlaybackQueueEntry>, startIndex: Int) =
        playQueueEntries(entries, startIndex, PlaybackQueueDiagnosticSource.NONE)

    fun playQueueEntries(
        entries: List<PlaybackQueueEntry>,
        startIndex: Int,
        diagnosticSource: PlaybackQueueDiagnosticSource,
    ) {
        if (entries.isEmpty()) return
        custom(
            PlaybackControllerDomainCommand.PlayQueue(
                entries = entries.map(PlaybackQueueSeed::from),
                startIndex = startIndex.coerceIn(entries.indices),
                diagnosticSource = diagnosticSource,
            ),
        )
    }

    fun enqueueNext(songs: List<Song>) = enqueueNextFromSource(songs, PlaybackQueueSource.RemoteCatalog)

    fun enqueueNextFromSource(songs: List<Song>, source: PlaybackQueueSource) {
        if (songs.isEmpty()) return
        custom(
            PlaybackControllerDomainCommand.EnqueueNext(
                songs.map { song ->
                    PlaybackQueueSeed(
                        song = song,
                        source = source,
                        sourceContext = PlaybackSourceContext.RemoteResolution,
                    )
                },
            ),
        )
    }

    fun enqueueNextEntries(entries: List<PlaybackQueueEntry>) {
        if (entries.isEmpty()) return
        custom(PlaybackControllerDomainCommand.EnqueueNext(entries.map(PlaybackQueueSeed::from)))
    }

    fun playQueueIndex(index: Int) {
        stateProvider().queueEntries.getOrNull(index)?.let { playQueueOccurrence(it.occurrenceId) }
    }

    fun playQueueOccurrence(occurrenceId: PlaybackQueueEntryId) {
        custom(PlaybackControllerDomainCommand.PlayOccurrence(occurrenceId))
    }

    fun removeQueueItem(index: Int) {
        stateProvider().queueEntries.getOrNull(index)?.let { entry ->
            custom(PlaybackControllerDomainCommand.RemoveOccurrence(entry.occurrenceId))
        }
    }

    fun clearQueue() {
        custom(PlaybackControllerDomainCommand.ClearQueue)
    }

    fun seekTo(positionMs: Long) = standard("seek", { surface.seekTo(positionMs.coerceAtLeast(0L)) })

    fun previous() = standard("previous", surface::previous)

    fun next() = standard("next", surface::next)

    fun setPlaybackMode(mode: PlaybackMode) {
        custom(PlaybackControllerDomainCommand.SetPlaybackMode(mode))
    }

    fun requestPlaybackQuality(occurrenceId: PlaybackQueueEntryId, requestedQuality: AudioQuality) {
        if (requestedQuality !in AudioQuality.providerRequestable) return
        custom(PlaybackControllerDomainCommand.RequestPlaybackQuality(occurrenceId, requestedQuality))
    }

    fun cyclePlaybackMode() {
        setPlaybackMode(
            when (stateProvider().playbackMode) {
                PlaybackMode.Sequential -> PlaybackMode.Shuffle
                PlaybackMode.Shuffle -> PlaybackMode.SingleRepeat
                PlaybackMode.SingleRepeat -> PlaybackMode.Sequential
            },
        )
    }

    /** Automatic completion is owned by the service Player timeline; the app must not issue a second transition. */
    fun onCurrentItemEnded() = Unit

    /** Stage 2 has no approved production reorder command. */
    fun moveQueueItem(fromIndex: Int, toIndex: Int) = Unit

    private fun standard(name: String, action: () -> Boolean) {
        if (!action()) onRejected("Playback command unavailable: $name")
    }

    private fun custom(command: PlaybackControllerDomainCommand) {
        val accepted = surface.sendDomainCommand(command) { success ->
            if (!success) onRejected("Playback domain command rejected: ${command::class.simpleName}")
        }
        if (!accepted) onRejected("Playback domain command unavailable: ${command::class.simpleName}")
    }
}

internal fun interface PlaybackSamplingHandle {
    fun cancel()
}

internal fun interface PlaybackSamplingScheduler {
    fun schedule(delayMs: Long, block: () -> Unit): PlaybackSamplingHandle
}

internal class PlaybackPositionSampler(
    private val intervalMs: Long,
    private val scheduler: PlaybackSamplingScheduler,
    private val shouldSample: () -> Boolean,
    private val sample: () -> Unit,
) {
    private var pending: PlaybackSamplingHandle? = null
    private var executing = false
    private var active = false
    private var generation = 0L

    init {
        require(intervalMs > 0L)
    }

    fun sync() {
        if (!shouldSample()) {
            stop()
            return
        }
        active = true
        // The executing callback owns the next tick, including reentrant sample -> sync calls.
        if (pending == null && !executing) scheduleNext()
    }

    fun stop() {
        active = false
        generation += 1
        pending?.cancel()
        pending = null
    }

    private fun scheduleNext() {
        val scheduledGeneration = generation
        pending = scheduler.schedule(intervalMs) {
            // A cancelled callback must not sample or clear a newer lifecycle's pending handle.
            if (scheduledGeneration != generation || !active) return@schedule
            pending = null
            if (!shouldSample()) {
                stop()
                return@schedule
            }
            executing = true
            try {
                sample()
            } finally {
                executing = false
            }
            if (active) sync()
        }
    }
}
