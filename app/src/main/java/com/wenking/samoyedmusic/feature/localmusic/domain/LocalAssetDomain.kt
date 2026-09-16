package com.wenking.samoyedmusic.feature.localmusic.domain

import com.wenking.samoyedmusic.feature.localmusic.ProtectedContainerProbeResult

const val MINIMUM_LOCAL_AUDIO_DURATION_MS: Long = 60_000L

/** Stable identity of one MediaStore row on one storage volume. */
data class MediaStoreAssetKey(
    val volumeName: String,
    val mediaStoreId: Long,
) {
    init {
        require(volumeName.isNotBlank()) { "volumeName must not be blank" }
        require(mediaStoreId >= 0L) { "mediaStoreId must not be negative" }
    }
}

/** Physical read authority. It is deliberately separate from [MediaStoreAssetKey]. */
@JvmInline
value class ContentUri(val value: String) {
    init {
        require(value.isNotBlank()) { "content URI must not be blank" }
    }
}

enum class FolderCategory {
    Music,
    Download,
    Ringtones,
    Notifications,
    Alarms,
    Recordings,
    Audiobooks,
    Podcasts,
    Other,
}

/** RELATIVE_PATH is grouping metadata only; it is never used as asset identity. */
data class FolderScope(
    val category: FolderCategory,
    val relativePath: String? = null,
)

data class FolderPolicy(
    val enabledCategories: Set<FolderCategory>,
) {
    fun includes(scope: FolderScope): Boolean = scope.category in enabledCategories

    companion object {
        val Default = FolderPolicy(
            enabledCategories = setOf(
                FolderCategory.Music,
                FolderCategory.Download,
            ),
        )
    }
}

sealed interface DurationRejection {
    data object Unknown : DurationRejection
    data class Invalid(val durationMs: Long) : DurationRejection
    data class TooShort(
        val durationMs: Long,
        val minimumDurationMs: Long = MINIMUM_LOCAL_AUDIO_DURATION_MS,
    ) : DurationRejection
}

sealed interface DurationEligibility {
    data object Eligible : DurationEligibility
    data class Rejected(val reason: DurationRejection) : DurationEligibility
}

fun durationEligibility(durationMs: Long?): DurationEligibility = when {
    durationMs == null -> DurationEligibility.Rejected(DurationRejection.Unknown)
    durationMs <= 0L -> DurationEligibility.Rejected(DurationRejection.Invalid(durationMs))
    durationMs < MINIMUM_LOCAL_AUDIO_DURATION_MS ->
        DurationEligibility.Rejected(DurationRejection.TooShort(durationMs))
    else -> DurationEligibility.Eligible
}

enum class FormatEligibility {
    Supported,
    Unsupported,
    Unknown,
    PlaybackFailed,
}

sealed interface FormatRejection {
    data object Unsupported : FormatRejection
    data object Unknown : FormatRejection
    data object PlaybackFailed : FormatRejection
}

fun FormatEligibility.rejectionOrNull(): FormatRejection? = when (this) {
    FormatEligibility.Supported -> null
    FormatEligibility.Unsupported -> FormatRejection.Unsupported
    FormatEligibility.Unknown -> FormatRejection.Unknown
    FormatEligibility.PlaybackFailed -> FormatRejection.PlaybackFailed
}

data class DiscoveredAsset(
    val key: MediaStoreAssetKey,
    val contentUri: ContentUri,
    val durationMs: Long?,
    val folderScope: FolderScope,
    val formatEligibility: FormatEligibility,
    val declaredFormat: String? = null,
    val mimeType: String? = null,
    val sizeBytes: Long? = null,
    val title: String? = null,
    val artist: String? = null,
    val album: String? = null,
    val fileName: String? = null,
    /** Ephemeral discovery compatibility truth; never part of durable imported membership. */
    val protectedContainerProbe: ProtectedContainerProbeResult? = null,
)

data class EligibilityResult(
    val folderIncluded: Boolean,
    val duration: DurationEligibility,
    val formatRejection: FormatRejection?,
) {
    val isEligible: Boolean
        get() = folderIncluded &&
            duration == DurationEligibility.Eligible &&
            formatRejection == null
}

fun evaluateEligibility(
    asset: DiscoveredAsset,
    folderPolicy: FolderPolicy = FolderPolicy.Default,
): EligibilityResult = EligibilityResult(
    folderIncluded = folderPolicy.includes(asset.folderScope),
    duration = durationEligibility(asset.durationMs),
    formatRejection = asset.formatEligibility.rejectionOrNull(),
)

data class ImportedMembership(val assetKey: MediaStoreAssetKey)

/** Immutable selection state. Every discovery/reconciliation starts from [empty]. */
@ConsistentCopyVisibility
data class CandidateSelection private constructor(
    val selectedAssetKeys: Set<MediaStoreAssetKey>,
) {
    fun select(assetKey: MediaStoreAssetKey): CandidateSelection =
        copy(selectedAssetKeys = selectedAssetKeys + assetKey)

    fun deselect(assetKey: MediaStoreAssetKey): CandidateSelection =
        copy(selectedAssetKeys = selectedAssetKeys - assetKey)

    fun toggle(assetKey: MediaStoreAssetKey): CandidateSelection =
        if (assetKey in selectedAssetKeys) deselect(assetKey) else select(assetKey)

    fun retainCandidates(candidateKeys: Set<MediaStoreAssetKey>): CandidateSelection =
        copy(selectedAssetKeys = selectedAssetKeys intersect candidateKeys)

    companion object {
        fun empty(): CandidateSelection = CandidateSelection(emptySet())
    }
}
