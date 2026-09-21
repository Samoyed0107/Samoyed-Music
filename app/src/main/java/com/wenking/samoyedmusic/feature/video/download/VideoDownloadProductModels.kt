package com.wenking.samoyedmusic.feature.video.download

import com.wenking.samoyedmusic.core.model.RemoteCatalogRef
import com.wenking.samoyedmusic.feature.video.download.platform.VideoDownloadScheduleRejection

enum class VideoDownloadProductPhase {
    Unavailable,
    Available,
    ChoosingRendition,
    Ready,
    Resolving,
    Downloading,
    Paused,
    ResumeScheduled,
    StartRejected,
    ResumeRejected,
    CleanupRequired,
    Error,
    Ambiguous,
    Downloaded,
}

data class VideoDownloadProductProgress(
    val bytesStored: Long? = null,
    val expectedTotalBytes: Long? = null,
    val fraction: Float? = null,
) {
    init {
        require(bytesStored == null || bytesStored >= 0L)
        require(expectedTotalBytes == null || expectedTotalBytes >= 0L)
        require(fraction == null || fraction in 0f..1f)
    }

    val indeterminate: Boolean get() = fraction == null
}

data class VideoDownloadProductState(
    val videoRef: RemoteCatalogRef? = null,
    val phase: VideoDownloadProductPhase = VideoDownloadProductPhase.Unavailable,
    val options: List<ExactRenditionOption> = emptyList(),
    val operationId: VideoDownloadOperationId? = null,
    val progress: VideoDownloadProductProgress? = null,
    val detail: String? = null,
    val schedulingRejection: VideoDownloadScheduleRejection? = null,
    val diagnostic: String? = null,
)
