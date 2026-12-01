package com.wenking.samoyedmusic.playback

import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.wenking.samoyedmusic.core.model.AudioQuality
import com.wenking.samoyedmusic.core.model.Song

interface PlayerController {
    val state: PlayerUiState
    /** Null when the facade cannot verify its projection against the connected player. */
    val destructiveActionState: PlayerUiState? get() = null

    fun play()
    fun pause()
    fun togglePlayPause()
    fun playQueue(songs: List<Song>, startIndex: Int)
    fun playQueue(songs: List<Song>, startIndex: Int, diagnosticSource: PlaybackQueueDiagnosticSource) =
        playQueue(songs, startIndex)
    fun playQueueFromSource(songs: List<Song>, startIndex: Int, source: PlaybackQueueSource)
    fun playQueueEntries(entries: List<PlaybackQueueEntry>, startIndex: Int)
    fun playQueueEntries(entries: List<PlaybackQueueEntry>, startIndex: Int, diagnosticSource: PlaybackQueueDiagnosticSource) =
        playQueueEntries(entries, startIndex)
    fun enqueueNext(songs: List<Song>)
    fun enqueueNextFromSource(songs: List<Song>, source: PlaybackQueueSource)
    fun enqueueNextEntries(entries: List<PlaybackQueueEntry>)
    fun playQueueIndex(index: Int)
    fun playQueueOccurrence(occurrenceId: PlaybackQueueEntryId)
    fun removeQueueItem(index: Int)
    fun clearQueue()
    fun moveQueueItem(fromIndex: Int, toIndex: Int)
    fun seekTo(positionMs: Long)
    fun playPrevious()
    fun playNext()
    fun onCurrentItemEnded()
    fun setPlaybackMode(mode: PlaybackMode)
    fun cyclePlaybackMode()
    fun requestPlaybackQuality(occurrenceId: PlaybackQueueEntryId, requestedQuality: AudioQuality)
}

@Stable
class FakePlayerController(
    queue: List<Song>,
    initialQueueIndex: Int = 0,
    initialPositionMs: Long = 0L,
    initiallyPlaying: Boolean = false,
    private val shuffleOrderGenerator: ShuffleOrderGenerator = RandomShuffleOrderGenerator,
) : PlayerController {
    override val destructiveActionState: PlayerUiState get() = state
    private var traversalSession = PlaybackTraversalSession.Empty
    private val initialEntries = queue.map { song ->
        PlaybackQueueEntry(song = song, source = PlaybackQueueSource.RemoteCatalog)
    }
    private val initialIndex = if (initialEntries.isEmpty()) -1 else initialQueueIndex.coerceIn(initialEntries.indices)

    init {
        traversalSession = newTraversalSession(initialEntries, initialIndex)
    }

    override var state by mutableStateOf(
        buildState(
            entries = initialEntries,
            queueIndex = initialIndex,
            positionMs = initialPositionMs,
            bufferedPositionMs = initialPositionMs,
            isPlaying = initiallyPlaying && initialIndex >= 0,
            playbackMode = PlaybackMode.Sequential,
            phase = if (initialIndex >= 0) PlaybackPhase.Ready else PlaybackPhase.Idle,
            queueProjection = queue,
        ),
    )
        private set

    override fun play() {
        if (state.currentOccurrence == null) return
        state = state.copy(isPlaying = true, playbackPhase = PlaybackPhase.Ready, playbackError = null)
    }

    override fun pause() {
        if (state.currentOccurrence == null) return
        state = state.copy(isPlaying = false, playbackPhase = PlaybackPhase.Ready, playbackError = null)
    }

    override fun togglePlayPause() {
        if (state.isPlaying) pause() else play()
    }

    override fun playQueue(songs: List<Song>, startIndex: Int) =
        playQueueFromSource(songs, startIndex, PlaybackQueueSource.RemoteCatalog)

    override fun playQueueFromSource(songs: List<Song>, startIndex: Int, source: PlaybackQueueSource) {
        playQueueEntries(
            entries = songs.map { song -> PlaybackQueueEntry(song = song, source = source) },
            startIndex = startIndex,
        )
    }

    override fun playQueueEntries(entries: List<PlaybackQueueEntry>, startIndex: Int) {
        if (entries.isEmpty()) return
        val replacements = entries.map(PlaybackQueueEntry::asNewOccurrence)
        val replacementIndex = startIndex.coerceIn(replacements.indices)
        traversalSession = newTraversalSession(replacements, replacementIndex)
        state = buildState(
            entries = replacements,
            queueIndex = replacementIndex,
            positionMs = 0L,
            bufferedPositionMs = 0L,
            isPlaying = true,
            playbackMode = state.playbackMode,
            phase = PlaybackPhase.Ready,
        )
    }

    override fun enqueueNext(songs: List<Song>) =
        enqueueNextFromSource(songs, PlaybackQueueSource.RemoteCatalog)

    override fun enqueueNextFromSource(songs: List<Song>, source: PlaybackQueueSource) {
        enqueueNextEntries(songs.map { song -> PlaybackQueueEntry(song = song, source = source) })
    }

    override fun enqueueNextEntries(entries: List<PlaybackQueueEntry>) {
        val additions = entries.map(PlaybackQueueEntry::asNewOccurrence)
        if (additions.isEmpty()) return
        if (state.currentOccurrence == null) {
            playQueueEntries(additions, 0)
            return
        }
        val insertIndex = (state.currentQueueIndex + 1).coerceAtMost(state.queueEntries.size)
        val updatedEntries = state.queueEntries.toMutableList().apply { addAll(insertIndex, additions) }
        traversalSession = traversalSession.enqueueNext(
            currentOccurrenceId = state.currentOccurrence?.occurrenceId,
            additions = additions.map(PlaybackQueueEntry::occurrenceId),
        )
        state = buildState(
            entries = updatedEntries,
            queueIndex = state.currentQueueIndex,
            positionMs = state.positionMs,
            bufferedPositionMs = state.bufferedPositionMs,
            isPlaying = state.isPlaying,
            playbackMode = state.playbackMode,
            phase = state.playbackPhase,
            error = state.playbackError,
        )
    }

    override fun playQueueIndex(index: Int) {
        state.queueEntries.getOrNull(index)?.let { playQueueOccurrence(it.occurrenceId) }
    }

    override fun playQueueOccurrence(occurrenceId: PlaybackQueueEntryId) {
        val index = state.queueEntries.indexOfFirst { it.occurrenceId == occurrenceId }
        if (index < 0) return
        if (index == state.currentQueueIndex) play() else selectIndex(index, true)
    }

    override fun removeQueueItem(index: Int) {
        val removed = state.queueEntries.getOrNull(index) ?: return
        val wasCurrent = removed.occurrenceId == state.currentOccurrence?.occurrenceId
        val nextWhenCurrent = if (wasCurrent) decisionFor(PlaybackTraversalCommand.ExplicitNext, wrapManual = false) else null
        val previousWhenCurrent = if (wasCurrent && nextWhenCurrent == null) {
            decisionFor(PlaybackTraversalCommand.ExplicitPrevious, wrapManual = false)
        } else null
        val updatedEntries = state.queueEntries.toMutableList().apply { removeAt(index) }
        traversalSession = traversalSession.remove(removed.occurrenceId)
        if (updatedEntries.isEmpty()) {
            traversalSession = PlaybackTraversalSession.Empty
            state = emptyState(state.playbackMode)
            return
        }
        val currentId = when {
            !wasCurrent -> state.currentOccurrence?.occurrenceId
            nextWhenCurrent != null -> nextWhenCurrent.occurrenceId
            else -> previousWhenCurrent?.occurrenceId
        }
        val updatedIndex = updatedEntries.indexOfFirst { it.occurrenceId == currentId }
            .takeIf { it >= 0 } ?: index.coerceAtMost(updatedEntries.lastIndex)
        state = buildState(
            entries = updatedEntries,
            queueIndex = updatedIndex,
            positionMs = if (wasCurrent) 0L else state.positionMs,
            bufferedPositionMs = if (wasCurrent) 0L else state.bufferedPositionMs,
            isPlaying = state.isPlaying,
            playbackMode = state.playbackMode,
            phase = PlaybackPhase.Ready,
        )
    }

    override fun clearQueue() {
        if (state.queueEntries.isEmpty()) return
        traversalSession = PlaybackTraversalSession.Empty
        state = emptyState(state.playbackMode)
    }

    override fun moveQueueItem(fromIndex: Int, toIndex: Int) {
        if (fromIndex !in state.queueEntries.indices || toIndex !in state.queueEntries.indices || fromIndex == toIndex) return
        val currentId = state.currentOccurrence?.occurrenceId
        val updatedEntries = state.queueEntries.toMutableList().apply { add(toIndex, removeAt(fromIndex)) }
        state = buildState(
            entries = updatedEntries,
            queueIndex = updatedEntries.indexOfFirst { it.occurrenceId == currentId },
            positionMs = state.positionMs,
            bufferedPositionMs = state.bufferedPositionMs,
            isPlaying = state.isPlaying,
            playbackMode = state.playbackMode,
            phase = state.playbackPhase,
            error = state.playbackError,
        )
    }

    override fun seekTo(positionMs: Long) {
        if (state.currentOccurrence == null) return
        state = state.copy(positionMs = positionMs.coerceIn(0L, state.durationMs))
    }

    override fun playPrevious() = traverse(PlaybackTraversalCommand.ExplicitPrevious)
    override fun playNext() = traverse(PlaybackTraversalCommand.ExplicitNext)
    override fun onCurrentItemEnded() = traverse(PlaybackTraversalCommand.AutomaticCompletion)

    override fun setPlaybackMode(mode: PlaybackMode) {
        state = buildState(
            entries = state.queueEntries,
            queueIndex = state.currentQueueIndex,
            positionMs = state.positionMs,
            bufferedPositionMs = state.bufferedPositionMs,
            isPlaying = state.isPlaying,
            playbackMode = mode,
            phase = state.playbackPhase,
            error = state.playbackError,
        )
    }

    override fun cyclePlaybackMode() {
        setPlaybackMode(
            when (state.playbackMode) {
                PlaybackMode.Sequential -> PlaybackMode.Shuffle
                PlaybackMode.Shuffle -> PlaybackMode.SingleRepeat
                PlaybackMode.SingleRepeat -> PlaybackMode.Sequential
            },
        )
    }

    override fun requestPlaybackQuality(occurrenceId: PlaybackQueueEntryId, requestedQuality: AudioQuality) = Unit

    private fun decisionFor(command: PlaybackTraversalCommand, wrapManual: Boolean = true): PlaybackTraversalDecision.Play? =
        traversalSession.decide(command, state.playbackMode, state.queueEntries, state.currentOccurrence?.occurrenceId, wrapManual)
            as? PlaybackTraversalDecision.Play

    private fun traverse(command: PlaybackTraversalCommand) {
        val decision = traversalSession.decide(
            command,
            state.playbackMode,
            state.queueEntries,
            state.currentOccurrence?.occurrenceId,
        )
        when (decision) {
            is PlaybackTraversalDecision.Play -> selectIndex(
                state.queueEntries.indexOfFirst { it.occurrenceId == decision.occurrenceId },
                state.isPlaying,
            )
            PlaybackTraversalDecision.End -> if (command == PlaybackTraversalCommand.AutomaticCompletion) {
                state = state.copy(isPlaying = false, playbackPhase = PlaybackPhase.Ended, playbackError = null)
            }
        }
    }

    private fun selectIndex(index: Int, isPlaying: Boolean) {
        if (index !in state.queueEntries.indices) return
        state = buildState(state.queueEntries, index, 0L, 0L, isPlaying, state.playbackMode, PlaybackPhase.Ready)
    }

    private fun newTraversalSession(entries: List<PlaybackQueueEntry>, startIndex: Int) =
        PlaybackTraversalSession.create(entries, entries.getOrNull(startIndex)?.occurrenceId, shuffleOrderGenerator)

    private fun buildState(
        entries: List<PlaybackQueueEntry>,
        queueIndex: Int,
        positionMs: Long,
        bufferedPositionMs: Long,
        isPlaying: Boolean,
        playbackMode: PlaybackMode,
        phase: PlaybackPhase,
        error: PlaybackError? = null,
        queueProjection: List<Song> = entries.mapNotNull(PlaybackQueueEntry::song),
    ): PlayerUiState {
        val song = entries.getOrNull(queueIndex)?.song
        val durationMs = entries.getOrNull(queueIndex)?.presentation?.durationMs?.coerceAtLeast(0L) ?: 0L
        val base = PlayerUiState(
            queueEntries = entries,
            currentQueueIndex = queueIndex,
            isPlaying = isPlaying && entries.getOrNull(queueIndex) != null,
            positionMs = positionMs.coerceIn(0L, durationMs),
            durationMs = durationMs,
            bufferedPositionMs = bufferedPositionMs.coerceIn(0L, durationMs),
            playbackMode = playbackMode,
            playbackPhase = phase,
            playbackError = error,
            hasPrevious = false,
            hasNext = false,
            qualityInfo = if (entries.getOrNull(queueIndex)?.requiresPrivateMusicCloudResolution() == true) {
                PlaybackQualityInfo(AudioQuality.Unknown,
                    listOf(PlaybackQualityCapability(AudioQuality.Unknown, PlaybackQualityAvailability.Current)),
                    com.wenking.samoyedmusic.core.model.PlaybackAccess.Unresolved)
            } else song?.let(PlaybackQualityInfo::forSong),
            queueProjection = queueProjection,
        )
        return base.copy(
            hasPrevious = canTraverse(base, PlaybackTraversalCommand.ExplicitPrevious),
            hasNext = canTraverse(base, PlaybackTraversalCommand.ExplicitNext),
        )
    }

    private fun canTraverse(state: PlayerUiState, command: PlaybackTraversalCommand): Boolean =
        traversalSession.decide(command, state.playbackMode, state.queueEntries, state.currentOccurrence?.occurrenceId) is
            PlaybackTraversalDecision.Play

    private fun emptyState(mode: PlaybackMode) = PlayerUiState(
        queueEntries = emptyList(),
        currentQueueIndex = -1,
        isPlaying = false,
        positionMs = 0L,
        durationMs = 0L,
        bufferedPositionMs = 0L,
        playbackMode = mode,
        playbackPhase = PlaybackPhase.Idle,
        playbackError = null,
        hasPrevious = false,
        hasNext = false,
        qualityInfo = null,
    )
}
