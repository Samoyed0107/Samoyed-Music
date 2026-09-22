package com.wenking.samoyedmusic.feature.video

import com.wenking.samoyedmusic.feature.video.download.CompletedVideoDownload
import com.wenking.samoyedmusic.feature.video.download.VideoDownloadOperationId
import com.wenking.samoyedmusic.feature.video.download.VideoDownloadRepository
import com.wenking.samoyedmusic.feature.video.download.library.VideoDownloadAssetAvailability
import com.wenking.samoyedmusic.feature.video.download.library.VideoDownloadAssetInspector

internal fun interface DownloadedCompletedLookup {
    fun get(operationId: VideoDownloadOperationId): CompletedVideoDownload?
}

class DownloadedVideoPlaybackRuntime internal constructor(
    private val completedLookup: DownloadedCompletedLookup,
    private val assetInspector: VideoDownloadAssetInspector,
) : DownloadedVideoPlaybackResolver {
    constructor(
        repository: VideoDownloadRepository,
        assetInspector: VideoDownloadAssetInspector,
    ) : this(
        completedLookup = DownloadedCompletedLookup(repository::getCompletedByOperationId),
        assetInspector = assetInspector,
    )

    fun resolve(operationId: VideoDownloadOperationId): DownloadedVideoPlaybackResolution {
        val completed = try {
            completedLookup.get(operationId)
        } catch (failure: Throwable) {
            if (failure is Error) throw failure
            return DownloadedVideoPlaybackResolution.Failure(
                DownloadedVideoPlaybackFailure.CompletedRecordFailure(failure.localDiagnostic()),
            )
        } ?: return DownloadedVideoPlaybackResolution.Failure(
            DownloadedVideoPlaybackFailure.CompletedRecordMissing,
        )

        // The lookup authority is O1. Refuse any implementation bug that returns a different operation.
        if (completed.operationId != operationId) {
            return DownloadedVideoPlaybackResolution.Failure(
                DownloadedVideoPlaybackFailure.CompletedRecordFailure(
                    "Completed Video Download lookup returned a different operation identity.",
                ),
            )
        }

        val availability = try {
            assetInspector.inspect(completed)
        } catch (failure: Throwable) {
            if (failure is Error) throw failure
            return DownloadedVideoPlaybackResolution.Failure(
                DownloadedVideoPlaybackFailure.AssetInspectionFailure(failure.localDiagnostic()),
            )
        }

        return when (availability) {
            VideoDownloadAssetAvailability.Missing -> DownloadedVideoPlaybackResolution.Failure(
                DownloadedVideoPlaybackFailure.AssetMissing,
            )
            is VideoDownloadAssetAvailability.Unreadable -> DownloadedVideoPlaybackResolution.Failure(
                DownloadedVideoPlaybackFailure.AssetUnreadable(availability.detail),
            )
            is VideoDownloadAssetAvailability.Inconsistent -> DownloadedVideoPlaybackResolution.Failure(
                DownloadedVideoPlaybackFailure.AssetInconsistent(availability.detail),
            )
            is VideoDownloadAssetAvailability.InspectionError -> DownloadedVideoPlaybackResolution.Failure(
                DownloadedVideoPlaybackFailure.AssetInspectionFailure(availability.detail),
            )
            is VideoDownloadAssetAvailability.Available -> DownloadedVideoPlaybackResolution.Ready(
                VideoPlaybackPreparedSource.Downloaded(
                    operationId = completed.operationId,
                    videoRef = completed.identity.videoRef,
                    contentUri = completed.asset.contentUri,
                    mimeType = availability.metadata.mimeType?.takeIf(String::isNotBlank),
                    presentation = DownloadedVideoPlaybackPresentation(
                        operationId = completed.operationId,
                        videoRef = completed.identity.videoRef,
                        title = completed.presentation.title,
                        durationMs = completed.presentation.durationMs,
                        rendition = completed.identity.rendition,
                    ),
                ),
            )
        }
    }

    override suspend fun resolve(request: DownloadedVideoPlaybackRequest): DownloadedVideoPlaybackResolution =
        resolve(request.operationId)
}

private fun Throwable.localDiagnostic(): String =
    message?.takeIf(String::isNotBlank) ?: javaClass.simpleName.takeIf(String::isNotBlank) ?: "Local playback failure"
