package com.wenking.samoyedmusic.feature.video.download.library

import com.wenking.samoyedmusic.feature.video.download.CompletedVideoDownload
import com.wenking.samoyedmusic.feature.video.download.VideoDownloadAttempt
import com.wenking.samoyedmusic.feature.video.download.VideoDownloadPersistentState
import com.wenking.samoyedmusic.feature.video.download.publicationMimeType

fun interface VideoDownloadAssetInspector {
    fun inspect(completed: CompletedVideoDownload): VideoDownloadAssetAvailability
}

internal data class ExactVideoDownloadAssetRow(
    val mediaStoreId: Long,
    val byteSize: Long?,
    val mimeType: String?,
    val displayName: String?,
)

internal sealed interface ExactVideoDownloadAssetQueryResult {
    data object Missing : ExactVideoDownloadAssetQueryResult
    data class Found(val row: ExactVideoDownloadAssetRow) : ExactVideoDownloadAssetQueryResult
    data class Inconsistent(val detail: String) : ExactVideoDownloadAssetQueryResult
    data class Failed(val detail: String) : ExactVideoDownloadAssetQueryResult
}

internal sealed interface ExactVideoDownloadReadability {
    data object Readable : ExactVideoDownloadReadability
    data class Unreadable(val detail: String? = null) : ExactVideoDownloadReadability
}

/** Narrow test seam preserving exact MediaStore identity/query/open semantics. */
internal interface ExactVideoDownloadAssetQuery {
    fun canonicalContentUri(volumeName: String, mediaStoreId: Long): String
    fun queryExact(contentUri: String): ExactVideoDownloadAssetQueryResult
    fun openReadOnly(contentUri: String): ExactVideoDownloadReadability
}

internal class ExactVideoDownloadAssetInspector(
    private val query: ExactVideoDownloadAssetQuery,
) : VideoDownloadAssetInspector {
    override fun inspect(completed: CompletedVideoDownload): VideoDownloadAssetAvailability {
        val persisted = completed.asset
        val canonicalUri = try {
            query.canonicalContentUri(persisted.volumeName, persisted.mediaStoreId)
        } catch (failure: Throwable) {
            if (failure is Error) throw failure
            return VideoDownloadAssetAvailability.Inconsistent(
                "Persisted MediaStore Video volume/id could not be canonicalized: ${failure.message ?: failure::class.java.simpleName}",
            )
        }
        if (persisted.contentUri != canonicalUri) {
            return VideoDownloadAssetAvailability.Inconsistent(
                "Persisted MediaStore Video contentUri does not match its volumeName/mediaStoreId identity.",
            )
        }

        return when (val current = query.queryExact(canonicalUri)) {
            ExactVideoDownloadAssetQueryResult.Missing -> VideoDownloadAssetAvailability.Missing
            is ExactVideoDownloadAssetQueryResult.Failed -> VideoDownloadAssetAvailability.InspectionError(current.detail)
            is ExactVideoDownloadAssetQueryResult.Inconsistent -> VideoDownloadAssetAvailability.Inconsistent(current.detail)
            is ExactVideoDownloadAssetQueryResult.Found -> inspectFound(completed, canonicalUri, current.row)
        }
    }

    private fun inspectFound(
        completed: CompletedVideoDownload,
        canonicalUri: String,
        row: ExactVideoDownloadAssetRow,
    ): VideoDownloadAssetAvailability {
        val persisted = completed.asset
        if (row.mediaStoreId != persisted.mediaStoreId) {
            return VideoDownloadAssetAvailability.Inconsistent(
                "Exact MediaStore Video URI returned a different _ID than durable Completed truth.",
            )
        }

        val trustworthySize = row.byteSize?.takeIf { it > 0L }
        if (trustworthySize != null && trustworthySize != persisted.byteSize) {
            return VideoDownloadAssetAvailability.Inconsistent(
                "Exact MediaStore Video SIZE contradicts durable published byteSize.",
            )
        }

        val metadata = VideoDownloadCurrentAssetMetadata(
            mediaStoreId = row.mediaStoreId,
            byteSize = trustworthySize,
            mimeType = row.mimeType?.takeIf(String::isNotBlank) ?: completed.identity.publicationMimeType(),
            displayName = row.displayName,
        )
        return when (val readability = query.openReadOnly(canonicalUri)) {
            ExactVideoDownloadReadability.Readable -> VideoDownloadAssetAvailability.Available(metadata)
            is ExactVideoDownloadReadability.Unreadable -> VideoDownloadAssetAvailability.Unreadable(
                metadata = metadata,
                detail = readability.detail,
            )
        }
    }
}

class VideoDownloadLibraryProjector(
    private val assetInspector: VideoDownloadAssetInspector,
) {
    fun project(state: VideoDownloadPersistentState): VideoDownloadLibraryState {
        if (state.activeAttemptsById.isEmpty() && state.completedById.isEmpty()) return VideoDownloadLibraryState.Empty

        val activeRows = state.activeAttemptsById.values
            .map(::projectActive)
            .sortedWith(compareByDescending<VideoDownloadActiveItem> { it.updatedAtEpochMillis }.thenBy { it.operationId.value })

        val rows = state.completedById.values
            .map(::projectCompleted)
            .sortedWith(
                compareByDescending<DownloadedVideoLibraryItem> { it.completedAtEpochMillis }
                    .thenBy { it.operationId.value },
            )
        return VideoDownloadLibraryState.Content(rows, activeRows)
    }

    private fun projectActive(attempt: VideoDownloadAttempt): VideoDownloadActiveItem =
        VideoDownloadActiveItem(
            operationId = attempt.operationId,
            title = attempt.presentation.title,
            rendition = attempt.identity.rendition,
            phase = attempt.phase,
            bytesStored = attempt.partial?.bytesStored,
            totalBytes = attempt.identity.expectedTotalBytes?.takeIf { it > 0L },
            updatedAtEpochMillis = attempt.updatedAtEpochMillis,
            failureDetail = attempt.failureDetail,
        )

    private fun projectCompleted(completed: CompletedVideoDownload): DownloadedVideoLibraryItem =
        DownloadedVideoLibraryItem(
            operationId = completed.operationId,
            videoRef = completed.identity.videoRef,
            title = completed.presentation.title,
            durationMs = completed.presentation.durationMs,
            rendition = completed.identity.rendition,
            expectedTotalBytes = completed.identity.expectedTotalBytes,
            publishedAsset = completed.asset,
            completedAtEpochMillis = completed.completedAtEpochMillis,
            assetAvailability = inspectSafely(completed),
        )

    private fun inspectSafely(completed: CompletedVideoDownload): VideoDownloadAssetAvailability = try {
        assetInspector.inspect(completed)
    } catch (failure: Throwable) {
        if (failure is Error) throw failure
        VideoDownloadAssetAvailability.InspectionError(
            failure.message?.takeIf(String::isNotBlank) ?: failure.toString(),
        )
    }
}
