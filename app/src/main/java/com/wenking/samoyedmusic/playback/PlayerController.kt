package com.wenking.samoyedmusic.playback

import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.wenking.samoyedmusic.core.model.AudioQuality
import com.wenking.samoyedmusic.core.model.PlaybackAccess
import com.wenking.samoyedmusic.core.model.Song

enum class PlaybackMode(val displayLabel: String) {
    Sequential("顺序播放"),
    Shuffle("列表随机"),
    SingleRepeat("单曲循环"),
}

fun playbackTraversalIndices(mode: PlaybackMode, queueSize: Int): List<Int> = when {
    queueSize <= 0 -> emptyList()
    mode != PlaybackMode.Shuffle || queueSize == 1 -> (0 until queueSize).toList()
    else -> (0 until queueSize step 2).toList() + (1 until queueSize step 2).toList()
}

fun nextPlaybackQueueIndex(mode: PlaybackMode, currentIndex: Int, queueSize: Int): Int? {
    val traversal = playbackTraversalIndices(mode, queueSize)
    val cursor = traversal.indexOf(currentIndex)
    return traversal.getOrNull(cursor + 1)
}

fun previousPlaybackQueueIndex(mode: PlaybackMode, currentIndex: Int, queueSize: Int): Int? {
    val traversal = playbackTraversalIndices(mode, queueSize)
    val cursor = traversal.indexOf(currentIndex)
    return traversal.getOrNull(cursor - 1)
}

enum class PlaybackQualityAvailability {
    Current,
    Unknown,
}

/** Explicit provenance retained with each entry in the root playback queue. */
enum class PlaybackQueueSource {
    RemoteCatalog,
    PrivateMusicCloud,
}

data class PlaybackQueueEntry(
    val song: Song,
    val source: PlaybackQueueSource,
)

data class PlaybackQualityCapability(
    val quality: AudioQuality,
    val availability: PlaybackQualityAvailability,
)

data class PlaybackQualityInfo(
    val currentQuality: AudioQuality,
    val capabilities: List<PlaybackQualityCapability>,
    val playbackAccess: PlaybackAccess,
    val manualSwitchSupported: Boolean = false,
) {
    companion object {
        fun forSong(song: Song): PlaybackQualityInfo = PlaybackQualityInfo(
            currentQuality = song.quality,
            capabilities = AudioQuality.entries.map { quality ->
                PlaybackQualityCapability(
                    quality = quality,
                    availability = if (quality == song.quality) {
                        PlaybackQualityAvailability.Current
                    } else {
                        PlaybackQualityAvailability.Unknown
                    },
                )
            },
            playbackAccess = song.playbackAccess,
        )
    }
}

data class PlayerUiState(
    val currentSong: Song?,
    val isPlaying: Boolean,
    val currentPositionMs: Long,
    val durationMs: Long,
    val playbackMode: PlaybackMode,
    val queue: List<Song>,
    val queueEntries: List<PlaybackQueueEntry>,
    val currentQueueIndex: Int,
    val qualityInfo: PlaybackQualityInfo?,
) {
    init {
        require(queue.size == queueEntries.size && queue.indices.all { queue[it] == queueEntries[it].song }) {
            "Playback queue songs and provenance entries must stay index-aligned"
        }
    }

    val currentQueueSource: PlaybackQueueSource
        get() = queueEntries.getOrNull(currentQueueIndex)?.source ?: PlaybackQueueSource.RemoteCatalog

    val progress: Float
        get() = if (durationMs > 0L) {
            (currentPositionMs.toDouble() / durationMs.toDouble())
                .coerceIn(0.0, 1.0)
                .toFloat()
        } else {
            0f
        }

    val hasPrevious: Boolean
        get() = previousPlaybackQueueIndex(playbackMode, currentQueueIndex, queueEntries.size) != null

    val hasNext: Boolean
        get() = nextPlaybackQueueIndex(playbackMode, currentQueueIndex, queueEntries.size) != null
}

interface PlayerController {
    val state: PlayerUiState

    fun playQueue(songs: List<Song>, startIndex: Int)
    fun playQueueFromSource(
        songs: List<Song>,
        startIndex: Int,
        source: PlaybackQueueSource,
    )
    fun enqueueNext(songs: List<Song>)
    fun enqueueNextFromSource(songs: List<Song>, source: PlaybackQueueSource)
    fun playQueueIndex(index: Int)
    fun removeQueueItem(index: Int)
    fun clearQueue()
    fun moveQueueItem(fromIndex: Int, toIndex: Int)
    fun togglePlayPause()
    fun seekTo(positionMs: Long)
    fun playPrevious()
    fun playNext()
    fun setPlaybackMode(mode: PlaybackMode)
    fun cyclePlaybackMode()
}

@Stable
class FakePlayerController(
    queue: List<Song>,
    initialQueueIndex: Int = 0,
    initialPositionMs: Long = 0L,
    initiallyPlaying: Boolean = false,
) : PlayerController {
    private val initialIndex = when {
        queue.isEmpty() -> -1
        else -> initialQueueIndex.coerceIn(queue.indices)
    }

    override var state by mutableStateOf(
        playerStateFor(
            queue = queue,
            queueEntries = queue.map { song -> PlaybackQueueEntry(song, PlaybackQueueSource.RemoteCatalog) },
            queueIndex = initialIndex,
            positionMs = initialPositionMs,
            isPlaying = initiallyPlaying && initialIndex >= 0,
            playbackMode = PlaybackMode.Sequential,
        ),
    )
        private set

    override fun playQueue(songs: List<Song>, startIndex: Int) {
        playQueueFromSource(songs, startIndex, PlaybackQueueSource.RemoteCatalog)
    }

    override fun playQueueFromSource(
        songs: List<Song>,
        startIndex: Int,
        source: PlaybackQueueSource,
    ) {
        if (songs.isEmpty()) return

        val queue = songs.toList()
        val queueEntries = queue.map { song -> PlaybackQueueEntry(song, source) }
        state = playerStateFor(
            queue = queue,
            queueEntries = queueEntries,
            queueIndex = startIndex.coerceIn(queueEntries.indices),
            positionMs = 0L,
            isPlaying = true,
            playbackMode = state.playbackMode,
        )
    }

    override fun enqueueNext(songs: List<Song>) {
        enqueueNextFromSource(songs, PlaybackQueueSource.RemoteCatalog)
    }

    override fun enqueueNextFromSource(songs: List<Song>, source: PlaybackQueueSource) {
        val additions = songs.map { song -> PlaybackQueueEntry(song, source) }
        if (additions.isEmpty()) return
        if (state.currentSong == null) {
            playQueueFromSource(songs, startIndex = 0, source = source)
            return
        }

        val insertIndex = (state.currentQueueIndex + 1).coerceAtMost(state.queueEntries.size)
        val updatedQueue = state.queueEntries.toMutableList().apply {
            addAll(insertIndex, additions)
        }
        state = state.copy(
            queue = updatedQueue.map(PlaybackQueueEntry::song),
            queueEntries = updatedQueue,
        )
    }

    override fun playQueueIndex(index: Int) {
        if (index !in state.queueEntries.indices) return

        if (index == state.currentQueueIndex) {
            state = state.copy(isPlaying = true)
            return
        }

        state = playerStateFor(
            queue = state.queue,
            queueEntries = state.queueEntries,
            queueIndex = index,
            positionMs = 0L,
            isPlaying = true,
            playbackMode = state.playbackMode,
        )
    }

    override fun removeQueueItem(index: Int) {
        if (index !in state.queueEntries.indices) return

        val updatedQueue = state.queueEntries.toMutableList().apply { removeAt(index) }
        if (updatedQueue.isEmpty()) {
            state = playerStateFor(
                queue = emptyList(),
                queueEntries = emptyList(),
                queueIndex = -1,
                positionMs = 0L,
                isPlaying = false,
                playbackMode = state.playbackMode,
            )
            return
        }

        val removedCurrentItem = index == state.currentQueueIndex
        val updatedCurrentIndex = when {
            index < state.currentQueueIndex -> state.currentQueueIndex - 1
            removedCurrentItem -> index.coerceAtMost(updatedQueue.lastIndex)
            else -> state.currentQueueIndex
        }
        state = playerStateFor(
            queue = updatedQueue.map(PlaybackQueueEntry::song),
            queueEntries = updatedQueue,
            queueIndex = updatedCurrentIndex,
            positionMs = if (removedCurrentItem) 0L else state.currentPositionMs,
            isPlaying = state.isPlaying,
            playbackMode = state.playbackMode,
        )
    }

    override fun clearQueue() {
        if (state.queueEntries.isEmpty()) return

        state = playerStateFor(
            queue = emptyList(),
            queueEntries = emptyList(),
            queueIndex = -1,
            positionMs = 0L,
            isPlaying = false,
            playbackMode = state.playbackMode,
        )
    }

    override fun moveQueueItem(fromIndex: Int, toIndex: Int) {
        if (fromIndex !in state.queueEntries.indices || toIndex !in state.queueEntries.indices) return
        if (fromIndex == toIndex) return

        val updatedQueue = state.queueEntries.toMutableList().apply {
            add(toIndex, removeAt(fromIndex))
        }
        val updatedCurrentIndex = when {
            state.currentQueueIndex == fromIndex -> toIndex
            fromIndex < state.currentQueueIndex && toIndex >= state.currentQueueIndex -> {
                state.currentQueueIndex - 1
            }
            fromIndex > state.currentQueueIndex && toIndex <= state.currentQueueIndex -> {
                state.currentQueueIndex + 1
            }
            else -> state.currentQueueIndex
        }
        state = playerStateFor(
            queue = updatedQueue.map(PlaybackQueueEntry::song),
            queueEntries = updatedQueue,
            queueIndex = updatedCurrentIndex,
            positionMs = state.currentPositionMs,
            isPlaying = state.isPlaying,
            playbackMode = state.playbackMode,
        )
    }

    override fun togglePlayPause() {
        if (state.currentSong == null) return
        state = state.copy(isPlaying = !state.isPlaying)
    }

    override fun seekTo(positionMs: Long) {
        if (state.currentSong == null) return
        state = state.copy(currentPositionMs = positionMs.coerceIn(0L, state.durationMs))
    }

    override fun playPrevious() {
        val previousIndex = previousPlaybackQueueIndex(
            mode = state.playbackMode,
            currentIndex = state.currentQueueIndex,
            queueSize = state.queueEntries.size,
        ) ?: return
        state = playerStateFor(
            queue = state.queue,
            queueEntries = state.queueEntries,
            queueIndex = previousIndex,
            positionMs = 0L,
            isPlaying = state.isPlaying,
            playbackMode = state.playbackMode,
        )
    }

    override fun playNext() {
        val nextIndex = nextPlaybackQueueIndex(
            mode = state.playbackMode,
            currentIndex = state.currentQueueIndex,
            queueSize = state.queueEntries.size,
        ) ?: return
        state = playerStateFor(
            queue = state.queue,
            queueEntries = state.queueEntries,
            queueIndex = nextIndex,
            positionMs = 0L,
            isPlaying = state.isPlaying,
            playbackMode = state.playbackMode,
        )
    }

    override fun setPlaybackMode(mode: PlaybackMode) {
        state = state.copy(playbackMode = mode)
    }

    override fun cyclePlaybackMode() {
        state = state.copy(
            playbackMode = when (state.playbackMode) {
                PlaybackMode.Sequential -> PlaybackMode.Shuffle
                PlaybackMode.Shuffle -> PlaybackMode.SingleRepeat
                PlaybackMode.SingleRepeat -> PlaybackMode.Sequential
            },
        )
    }

    private companion object {
        fun playerStateFor(
            queue: List<Song>,
            queueEntries: List<PlaybackQueueEntry>,
            queueIndex: Int,
            positionMs: Long,
            isPlaying: Boolean,
            playbackMode: PlaybackMode,
        ): PlayerUiState {
            val song = queueEntries.getOrNull(queueIndex)?.song
            val durationMs = song?.durationMs?.coerceAtLeast(0L) ?: 0L
            return PlayerUiState(
                currentSong = song,
                isPlaying = isPlaying,
                currentPositionMs = positionMs.coerceIn(0L, durationMs),
                durationMs = durationMs,
                playbackMode = playbackMode,
                queue = queue,
                queueEntries = queueEntries,
                currentQueueIndex = queueIndex,
                qualityInfo = song?.let(PlaybackQualityInfo::forSong),
            )
        }
    }
}
