package com.kugouconcept.pad.feature.entitydetail

import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

data class VideoPlaybackUiState(
    val videoId: String? = null,
    val isPlaying: Boolean = true,
    val positionMs: Long = 83_000L,
    val controlsVisible: Boolean = true,
    val isFavorite: Boolean = true,
)

@Stable
class FakeVideoPlaybackController {
    var state by mutableStateOf(VideoPlaybackUiState())
        private set

    fun prepare(video: VideoDetail) {
        if (state.videoId != video.id) {
            state = VideoPlaybackUiState(
                videoId = video.id,
                positionMs = minOf(83_000L, video.durationMs),
            )
        }
    }

    fun togglePlayPause() {
        if (state.videoId != null) state = state.copy(isPlaying = !state.isPlaying, controlsVisible = true)
    }

    fun toggleFavorite() {
        if (state.videoId != null) state = state.copy(isFavorite = !state.isFavorite, controlsVisible = true)
    }

    fun showControls() { if (state.videoId != null) state = state.copy(controlsVisible = true) }
    fun hideControls() { if (state.videoId != null) state = state.copy(controlsVisible = false) }
}
