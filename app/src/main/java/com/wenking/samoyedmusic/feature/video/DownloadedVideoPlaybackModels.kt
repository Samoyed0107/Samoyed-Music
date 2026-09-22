package com.wenking.samoyedmusic.feature.video

import com.wenking.samoyedmusic.core.model.RemoteCatalogRef
import com.wenking.samoyedmusic.feature.video.download.VideoDownloadOperationId
import com.wenking.samoyedmusic.feature.video.download.VideoDownloadRenditionIdentity

/** O1-only request reconstructed from the Downloaded Video parent route. */
data class DownloadedVideoPlaybackRequest(
    val operationId: VideoDownloadOperationId,
)

/** Truthful presentation carried by durable Completed download evidence. */
data class DownloadedVideoPlaybackPresentation(
    val operationId: VideoDownloadOperationId,
    val videoRef: RemoteCatalogRef,
    val title: String,
    val durationMs: Long?,
    val rendition: VideoDownloadRenditionIdentity,
) {
    init {
        require(title.isNotBlank())
        require(durationMs == null || durationMs >= 0L)
    }
}

sealed interface DownloadedVideoPlaybackFailure {
    data object CompletedRecordMissing : DownloadedVideoPlaybackFailure
    data class CompletedRecordFailure(val detail: String) : DownloadedVideoPlaybackFailure {
        init { require(detail.isNotBlank()) }
    }
    data object AssetMissing : DownloadedVideoPlaybackFailure
    data class AssetUnreadable(val detail: String? = null) : DownloadedVideoPlaybackFailure
    data class AssetInconsistent(val detail: String) : DownloadedVideoPlaybackFailure {
        init { require(detail.isNotBlank()) }
    }
    data class AssetInspectionFailure(val detail: String) : DownloadedVideoPlaybackFailure {
        init { require(detail.isNotBlank()) }
    }
    data class UnsupportedOrCorruptMedia(val detail: String? = null) : DownloadedVideoPlaybackFailure
    data class PlayerFailure(val detail: String? = null) : DownloadedVideoPlaybackFailure
}

sealed interface VideoPlaybackPreparedSource {
    val videoRef: RemoteCatalogRef

    data class Remote(
        val resolvedSource: ResolvedVideoSource,
    ) : VideoPlaybackPreparedSource {
        override val videoRef: RemoteCatalogRef get() = resolvedSource.videoRef
    }

    data class Downloaded(
        val operationId: VideoDownloadOperationId,
        override val videoRef: RemoteCatalogRef,
        val contentUri: String,
        val mimeType: String?,
        val presentation: DownloadedVideoPlaybackPresentation,
    ) : VideoPlaybackPreparedSource {
        init {
            require(contentUri.startsWith("content://")) {
                "Downloaded Video playback requires an exact persisted content URI."
            }
            require(mimeType == null || mimeType.isNotBlank())
            require(presentation.operationId == operationId)
            require(presentation.videoRef == videoRef)
        }
    }
}

sealed interface DownloadedVideoPlaybackResolution {
    data class Ready(val source: VideoPlaybackPreparedSource.Downloaded) : DownloadedVideoPlaybackResolution
    data class Failure(val reason: DownloadedVideoPlaybackFailure) : DownloadedVideoPlaybackResolution
}

fun interface DownloadedVideoPlaybackResolver {
    suspend fun resolve(request: DownloadedVideoPlaybackRequest): DownloadedVideoPlaybackResolution
}
