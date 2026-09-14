package com.wenking.samoyedmusic.feature.localmusic.domain

data class ImportedMetadataSnapshot(
    val title: String? = null,
    val artist: String? = null,
    val album: String? = null,
    val fileName: String? = null,
    val durationMs: Long? = null,
    val declaredFormat: String? = null,
    val folderCategory: FolderCategory,
    val normalizedRelativePath: String? = null,
)

enum class StoredAssetAvailability {
    Available,
    VolumeUnavailable,
    Missing,
    IneligibleDuration,
    UnsupportedFormat,
    UnknownFormatSupport,
    PlaybackFailed,
}

data class ImportedAssetRecord(
    val key: MediaStoreAssetKey,
    val importedAtEpochMillis: Long,
    val metadata: ImportedMetadataSnapshot,
    val lastKnownAvailability: StoredAssetAvailability,
    val lastReconciledAtEpochMillis: Long,
)

data class FolderScopeOverride(
    val volumeName: String,
    val normalizedRelativePath: String,
    val enabled: Boolean,
    val policyVersion: Int,
) {
    init {
        require(volumeName.isNotBlank()) { "volumeName must not be blank" }
        require(normalizedRelativePath.isNotBlank()) { "normalizedRelativePath must not be blank" }
        require(normalizeLocalRelativePath(normalizedRelativePath) == normalizedRelativePath) {
            "normalizedRelativePath must already be normalized"
        }
        require(policyVersion >= 0) { "policyVersion must not be negative" }
    }
}

data class LocalImportPersistentState(
    val importedAssets: Map<MediaStoreAssetKey, ImportedAssetRecord> = emptyMap(),
    val folderOverrides: Map<Pair<String, String>, FolderScopeOverride> = emptyMap(),
)

fun normalizeLocalRelativePath(relativePath: String?): String? {
    val normalized = relativePath
        ?.replace('\\', '/')
        ?.split('/')
        ?.filter(String::isNotBlank)
        ?.joinToString("/")
        ?.takeIf(String::isNotBlank)
        ?: return null
    return "$normalized/"
}

fun DiscoveredAsset.toImportedMetadataSnapshot(): ImportedMetadataSnapshot = ImportedMetadataSnapshot(
    title = title,
    artist = artist,
    album = album,
    fileName = fileName,
    durationMs = durationMs,
    declaredFormat = declaredFormat,
    folderCategory = folderScope.category,
    normalizedRelativePath = normalizeLocalRelativePath(folderScope.relativePath),
)

fun AssetAvailability.toStoredAvailability(): StoredAssetAvailability = when (this) {
    AssetAvailability.Available -> StoredAssetAvailability.Available
    AssetAvailability.VolumeUnavailable -> StoredAssetAvailability.VolumeUnavailable
    AssetAvailability.Missing -> StoredAssetAvailability.Missing
    is AssetAvailability.IneligibleDuration -> StoredAssetAvailability.IneligibleDuration
    AssetAvailability.UnsupportedFormat -> StoredAssetAvailability.UnsupportedFormat
    AssetAvailability.UnknownFormatSupport -> StoredAssetAvailability.UnknownFormatSupport
    AssetAvailability.PlaybackFailed -> StoredAssetAvailability.PlaybackFailed
}
