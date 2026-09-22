package com.wenking.samoyedmusic.feature.video.download.library

import com.wenking.samoyedmusic.core.model.RemoteCatalogRef
import com.wenking.samoyedmusic.feature.video.download.VideoDownloadOperationId
import com.wenking.samoyedmusic.feature.video.download.VideoDownloadRenditionIdentity
import com.wenking.samoyedmusic.feature.video.download.VideoPublishedAsset

data class VideoDownloadCurrentAssetMetadata(
    val mediaStoreId: Long,
    val byteSize: Long?,
    val mimeType: String?,
    val displayName: String?,
)

sealed interface VideoDownloadAssetAvailability {
    data class Available(val metadata: VideoDownloadCurrentAssetMetadata) : VideoDownloadAssetAvailability
    data object Missing : VideoDownloadAssetAvailability
    data class Unreadable(
        val metadata: VideoDownloadCurrentAssetMetadata,
        val detail: String? = null,
    ) : VideoDownloadAssetAvailability

    data class Inconsistent(val detail: String) : VideoDownloadAssetAvailability {
        init {
            require(detail.isNotBlank())
        }
    }

    /** Exact asset truth could not be inspected; this is deliberately distinct from proven Missing. */
    data class InspectionError(val detail: String) : VideoDownloadAssetAvailability {
        init {
            require(detail.isNotBlank())
        }
    }
}

/**
 * Read-only projection of one durable R1 Completed Video Download operation.
 * O1 is the row identity; no managed-id, provider-source, artwork, Song relation, or catalog metadata is invented here.
 */
data class DownloadedVideoLibraryItem(
    val operationId: VideoDownloadOperationId,
    val videoRef: RemoteCatalogRef,
    val title: String,
    val durationMs: Long?,
    val rendition: VideoDownloadRenditionIdentity,
    val expectedTotalBytes: Long?,
    val publishedAsset: VideoPublishedAsset,
    val completedAtEpochMillis: Long,
    val assetAvailability: VideoDownloadAssetAvailability,
)

sealed interface VideoDownloadLibraryState {
    data object Loading : VideoDownloadLibraryState
    data object Empty : VideoDownloadLibraryState

    data class Content(val rows: List<DownloadedVideoLibraryItem>) : VideoDownloadLibraryState {
        init {
            require(rows.isNotEmpty())
        }
    }

    data class RepositoryError(val diagnostic: String) : VideoDownloadLibraryState {
        init {
            require(diagnostic.isNotBlank())
        }
    }
}
