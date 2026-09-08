package com.wenking.samoyedmusic.feature.entitydetail

import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

data class VideoPlaybackUiState(
    val videoId: String? = null,
    val isPlaying: Boolean = true,
    val positionMs: Long = 0L,
    val durationMs: Long = 0L,
    val controlsVisible: Boolean = true,
    val availableQualities: List<VideoQuality> = emptyList(),
    val selectedQuality: VideoQuality? = null,
    val qualityPickerVisible: Boolean = false,
)

enum class VideoQualityControlMode { Hidden, Passive, Selectable }

data class VideoQualityPickerContract(
    val mode: VideoQualityControlMode,
    val selectedQuality: VideoQuality?,
    val options: List<VideoQuality>,
)

fun videoQualityControlMode(qualities: List<VideoQuality>): VideoQualityControlMode = when (qualities.distinct().size) {
    0 -> VideoQualityControlMode.Hidden
    1 -> VideoQualityControlMode.Passive
    else -> VideoQualityControlMode.Selectable
}

fun videoQualityPickerContract(
    qualities: List<VideoQuality>,
    selectedQuality: VideoQuality?,
): VideoQualityPickerContract {
    val options = qualities.distinct()
    return VideoQualityPickerContract(
        mode = videoQualityControlMode(options),
        selectedQuality = selectedQuality?.takeIf { it in options } ?: options.lastOrNull(),
        options = options,
    )
}

@Stable
class FakeVideoPlaybackController {
    private var selectedQualityByVideo: Map<String, VideoQuality> = emptyMap()

    var state by mutableStateOf(VideoPlaybackUiState())
        private set

    fun selectedQualityFor(videoId: String): VideoQuality? = selectedQualityByVideo[videoId]

    fun prepare(video: VideoDetail) {
        if (state.videoId != video.id) {
            state = VideoPlaybackUiState(
                videoId = video.id,
                positionMs = minOf(83_000L, video.durationMs),
                durationMs = video.durationMs.coerceAtLeast(0L),
                availableQualities = video.availableQualities.distinct(),
                selectedQuality = selectedQualityByVideo[video.id]
                    ?.takeIf { it in video.availableQualities }
                    ?: video.defaultQuality
                    ?.takeIf { it in video.availableQualities }
                    ?: video.availableQualities.distinct().lastOrNull(),
            )
        }
    }

    fun togglePlayPause() {
        if (state.videoId != null) state = state.copy(isPlaying = !state.isPlaying, controlsVisible = true)
    }

    fun seekTo(positionMs: Long) {
        if (state.videoId != null) {
            state = state.copy(
                positionMs = positionMs.coerceIn(0L, state.durationMs),
                controlsVisible = true,
            )
        }
    }

    fun showControls() { if (state.videoId != null) state = state.copy(controlsVisible = true) }
    fun hideControls() { if (state.videoId != null) state = state.copy(controlsVisible = false) }

    fun openQualityPicker() {
        if (videoQualityControlMode(state.availableQualities) == VideoQualityControlMode.Selectable) {
            state = state.copy(qualityPickerVisible = true, controlsVisible = true)
        }
    }

    fun dismissQualityPicker() {
        if (state.qualityPickerVisible) state = state.copy(qualityPickerVisible = false)
    }

    fun selectQuality(quality: VideoQuality) {
        if (quality in state.availableQualities) {
            selectedQualityByVideo = selectedQualityByVideo + (requireNotNull(state.videoId) to quality)
            state = state.copy(
                selectedQuality = quality,
                qualityPickerVisible = false,
                controlsVisible = true,
            )
        }
    }
}
