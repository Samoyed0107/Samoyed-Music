package com.wenking.samoyedmusic.feature.localmusic.data.mediastore

import com.wenking.samoyedmusic.feature.localmusic.domain.DiscoveredAsset

sealed interface VolumeDiscoveryResult {
    val volumeName: String

    data class Success(
        override val volumeName: String,
        val assets: List<DiscoveredAsset>,
        val rowIssues: List<RowDiscoveryIssue> = emptyList(),
    ) : VolumeDiscoveryResult

    data class Failure(
        override val volumeName: String,
        val kind: VolumeFailureKind,
    ) : VolumeDiscoveryResult

    data class Unavailable(
        override val volumeName: String,
    ) : VolumeDiscoveryResult
}

enum class VolumeFailureKind {
    PermissionDenied,
    QueryFailed,
}

sealed interface RowDiscoveryIssue {
    data class MalformedRow(val rowIndex: Int) : RowDiscoveryIssue
}

data class MediaStoreDiscoveryResult(
    val volumes: List<VolumeDiscoveryResult>,
) {
    val discoveredAssets: List<DiscoveredAsset>
        get() = volumes.filterIsInstance<VolumeDiscoveryResult.Success>()
            .flatMap(VolumeDiscoveryResult.Success::assets)

    val unavailableVolumes: Set<String>
        get() = volumes.filterIsInstance<VolumeDiscoveryResult.Unavailable>()
            .mapTo(linkedSetOf(), VolumeDiscoveryResult.Unavailable::volumeName)

    val isPartialSuccess: Boolean
        get() = volumes.any { it is VolumeDiscoveryResult.Success } &&
            volumes.any { it !is VolumeDiscoveryResult.Success }
}

internal data class MediaStoreAudioRows(
    val rows: List<MediaStoreAudioRow>,
    val rowIssues: List<RowDiscoveryIssue> = emptyList(),
)

internal data class MediaStoreAudioRow(
    val mediaStoreId: Long,
    val title: String?,
    val artist: String?,
    val album: String?,
    val displayName: String?,
    val durationMs: Long?,
    val mimeType: String?,
    val sizeBytes: Long?,
    val relativePath: String?,
    val isMusic: Boolean?,
    val isRingtone: Boolean?,
    val isNotification: Boolean?,
    val isAlarm: Boolean?,
    val isRecording: Boolean?,
    val isAudiobook: Boolean?,
    val isPodcast: Boolean?,
)
