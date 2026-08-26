package com.kugouconcept.pad.playback

import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.kugouconcept.pad.core.model.Song

enum class RepeatMode {
    ListRepeat,
    SingleRepeat,
}

data class PlayerUiState(
    val currentSong: Song?,
    val isPlaying: Boolean,
    val currentPositionMs: Long,
    val durationMs: Long,
    val repeatMode: RepeatMode,
    val queue: List<Song>,
    val currentQueueIndex: Int,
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
    fun togglePlayPause()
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

    override fun togglePlayPause() {
        if (state.currentSong == null) return
        state = state.copy(isPlaying = !state.isPlaying)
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
            )
        }
    }
}
