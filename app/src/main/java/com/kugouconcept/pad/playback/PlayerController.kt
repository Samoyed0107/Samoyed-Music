package com.kugouconcept.pad.playback

import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.kugouconcept.pad.core.model.AudioQuality
import com.kugouconcept.pad.core.model.PlaybackAccess
import com.kugouconcept.pad.core.model.Song

enum class RepeatMode {
    ListRepeat,
    SingleRepeat,
}

enum class PlaybackQualityAvailability {
    Current,
    Unknown,
}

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
    val repeatMode: RepeatMode,
    val queue: List<Song>,
    val currentQueueIndex: Int,
    val qualityInfo: PlaybackQualityInfo?,
) {
    val progress: Float
        get() = if (durationMs > 0L) {
            (currentPositionMs.toDouble() / durationMs.toDouble())
                .coerceIn(0.0, 1.0)
                .toFloat()
        } else {
            0f
        }

    val hasPrevious: Boolean
        get() = currentQueueIndex > 0

    val hasNext: Boolean
        get() = currentQueueIndex >= 0 && currentQueueIndex < queue.lastIndex
}

interface PlayerController {
    val state: PlayerUiState

    fun playQueue(songs: List<Song>, startIndex: Int)
    fun enqueueNext(songs: List<Song>)
    fun playQueueIndex(index: Int)
    fun removeQueueItem(index: Int)
    fun clearQueue()
    fun moveQueueItem(fromIndex: Int, toIndex: Int)
    fun togglePlayPause()
    fun seekTo(positionMs: Long)
    fun playPrevious()
    fun playNext()
    fun cycleRepeatMode()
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
            queueIndex = initialIndex,
            positionMs = initialPositionMs,
            isPlaying = initiallyPlaying && initialIndex >= 0,
            repeatMode = RepeatMode.ListRepeat,
        ),
    )
        private set

    override fun playQueue(songs: List<Song>, startIndex: Int) {
        if (songs.isEmpty()) return

        val queue = songs.toList()
        state = playerStateFor(
            queue = queue,
            queueIndex = startIndex.coerceIn(queue.indices),
            positionMs = 0L,
            isPlaying = true,
            repeatMode = state.repeatMode,
        )
    }

    override fun enqueueNext(songs: List<Song>) {
        val additions = songs.toList()
        if (additions.isEmpty()) return
        if (state.currentSong == null) {
            playQueue(additions, startIndex = 0)
            return
        }

        val insertIndex = (state.currentQueueIndex + 1).coerceAtMost(state.queue.size)
        val updatedQueue = state.queue.toMutableList().apply {
            addAll(insertIndex, additions)
        }
        state = state.copy(queue = updatedQueue)
    }

    override fun playQueueIndex(index: Int) {
        if (index !in state.queue.indices) return

        if (index == state.currentQueueIndex) {
            state = state.copy(isPlaying = true)
            return
        }

        state = playerStateFor(
            queue = state.queue,
            queueIndex = index,
            positionMs = 0L,
            isPlaying = true,
            repeatMode = state.repeatMode,
        )
    }

    override fun removeQueueItem(index: Int) {
        if (index !in state.queue.indices) return

        val updatedQueue = state.queue.toMutableList().apply { removeAt(index) }
        if (updatedQueue.isEmpty()) {
            state = playerStateFor(
                queue = emptyList(),
                queueIndex = -1,
                positionMs = 0L,
                isPlaying = false,
                repeatMode = state.repeatMode,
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
            queue = updatedQueue,
            queueIndex = updatedCurrentIndex,
            positionMs = if (removedCurrentItem) 0L else state.currentPositionMs,
            isPlaying = state.isPlaying,
            repeatMode = state.repeatMode,
        )
    }

    override fun clearQueue() {
        if (state.queue.isEmpty()) return

        state = playerStateFor(
            queue = emptyList(),
            queueIndex = -1,
            positionMs = 0L,
            isPlaying = false,
            repeatMode = state.repeatMode,
        )
    }

    override fun moveQueueItem(fromIndex: Int, toIndex: Int) {
        if (fromIndex !in state.queue.indices || toIndex !in state.queue.indices) return
        if (fromIndex == toIndex) return

        val updatedQueue = state.queue.toMutableList().apply {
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
            queue = updatedQueue,
            queueIndex = updatedCurrentIndex,
            positionMs = state.currentPositionMs,
            isPlaying = state.isPlaying,
            repeatMode = state.repeatMode,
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
        if (!state.hasPrevious) return
        state = playerStateFor(
            queue = state.queue,
            queueIndex = state.currentQueueIndex - 1,
            positionMs = 0L,
            isPlaying = state.isPlaying,
            repeatMode = state.repeatMode,
        )
    }

    override fun playNext() {
        if (!state.hasNext) return
        state = playerStateFor(
            queue = state.queue,
            queueIndex = state.currentQueueIndex + 1,
            positionMs = 0L,
            isPlaying = state.isPlaying,
            repeatMode = state.repeatMode,
        )
    }

    override fun cycleRepeatMode() {
        state = state.copy(
            repeatMode = when (state.repeatMode) {
                RepeatMode.ListRepeat -> RepeatMode.SingleRepeat
                RepeatMode.SingleRepeat -> RepeatMode.ListRepeat
            },
        )
    }

    private companion object {
        fun playerStateFor(
            queue: List<Song>,
            queueIndex: Int,
            positionMs: Long,
            isPlaying: Boolean,
            repeatMode: RepeatMode,
        ): PlayerUiState {
            val song = queue.getOrNull(queueIndex)
            val durationMs = song?.durationMs?.coerceAtLeast(0L) ?: 0L
            return PlayerUiState(
                currentSong = song,
                isPlaying = isPlaying,
                currentPositionMs = positionMs.coerceIn(0L, durationMs),
                durationMs = durationMs,
                repeatMode = repeatMode,
                queue = queue,
                currentQueueIndex = queueIndex,
                qualityInfo = song?.let(PlaybackQualityInfo::forSong),
            )
        }
    }
}
