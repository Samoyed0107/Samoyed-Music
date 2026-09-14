package com.wenking.samoyedmusic.feature.localmusic.data.persistence

import android.content.Context
import android.util.AtomicFile
import com.google.gson.Gson
import com.google.gson.JsonObject
import com.google.gson.JsonParseException
import com.google.gson.JsonParser
import com.wenking.samoyedmusic.feature.localmusic.domain.DiscoveredAsset
import com.wenking.samoyedmusic.feature.localmusic.domain.FolderCategory
import com.wenking.samoyedmusic.feature.localmusic.domain.FolderScopeOverride
import com.wenking.samoyedmusic.feature.localmusic.domain.ImportedAssetRecord
import com.wenking.samoyedmusic.feature.localmusic.domain.ImportedMetadataSnapshot
import com.wenking.samoyedmusic.feature.localmusic.domain.LocalImportPersistentState
import com.wenking.samoyedmusic.feature.localmusic.domain.MediaStoreAssetKey
import com.wenking.samoyedmusic.feature.localmusic.domain.ReconciliationResult
import com.wenking.samoyedmusic.feature.localmusic.domain.StoredAssetAvailability
import com.wenking.samoyedmusic.feature.localmusic.domain.toImportedMetadataSnapshot
import com.wenking.samoyedmusic.feature.localmusic.domain.toStoredAvailability
import java.io.File
import java.io.FileNotFoundException
import java.io.IOException
import java.nio.charset.StandardCharsets
import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.withLock

private const val CURRENT_SCHEMA_VERSION = 1
private const val LEGACY_SCHEMA_VERSION = 0
private const val STATE_DIRECTORY = "local_import"
private const val STATE_FILE = "local_import_state.json"

class LocalImportStorageException(message: String, cause: Throwable? = null) : IOException(message, cause)

/** Blocking disk-backed API. Callers must use an IO/background execution context. */
interface LocalImportRepository {
    fun loadState(): LocalImportPersistentState
    fun getImported(key: MediaStoreAssetKey): ImportedAssetRecord?
    fun listImported(): List<ImportedAssetRecord>
    fun listImportedByVolume(volumeName: String): List<ImportedAssetRecord>
    fun confirmImports(
        assets: Collection<DiscoveredAsset>,
        importedAtEpochMillis: Long,
        reconciledAtEpochMillis: Long = importedAtEpochMillis,
    )
    fun removeImport(key: MediaStoreAssetKey)
    fun applyReconciliation(result: ReconciliationResult, reconciledAtEpochMillis: Long)
    fun getFolderOverride(volumeName: String, normalizedRelativePath: String): FolderScopeOverride?
    fun putFolderOverride(override: FolderScopeOverride)
    fun removeFolderOverride(volumeName: String, normalizedRelativePath: String)
}

class AtomicFileLocalImportRepository private constructor(
    private val stateFile: LocalImportStateFile,
    private val codec: LocalImportDiskCodec,
) : LocalImportRepository {
    constructor(context: Context, gson: Gson = Gson()) : this(
        stateFile = AndroidAtomicLocalImportStateFile(
            File(File(context.filesDir, STATE_DIRECTORY), STATE_FILE),
        ),
        codec = LocalImportDiskCodec(gson),
    )

    internal constructor(stateFile: LocalImportStateFile, gson: Gson = Gson()) : this(
        stateFile = stateFile,
        codec = LocalImportDiskCodec(gson),
    )

    override fun loadState(): LocalImportPersistentState = processStateLock.withLock { readStateLocked() }

    override fun getImported(key: MediaStoreAssetKey): ImportedAssetRecord? =
        processStateLock.withLock { readStateLocked().importedAssets[key] }

    override fun listImported(): List<ImportedAssetRecord> = processStateLock.withLock {
        readStateLocked().importedAssets.values.sortedWith(importedRecordComparator)
    }

    override fun listImportedByVolume(volumeName: String): List<ImportedAssetRecord> = processStateLock.withLock {
        readStateLocked().importedAssets.values
            .filter { it.key.volumeName == volumeName }
            .sortedWith(importedRecordComparator)
    }

    override fun confirmImports(
        assets: Collection<DiscoveredAsset>,
        importedAtEpochMillis: Long,
        reconciledAtEpochMillis: Long,
    ) {
        require(importedAtEpochMillis >= 0L) { "importedAtEpochMillis must not be negative" }
        require(reconciledAtEpochMillis >= 0L) { "reconciledAtEpochMillis must not be negative" }
        mutate { state ->
            val updated = state.importedAssets.toMutableMap()
            assets.forEach { asset ->
                val existing = updated[asset.key]
                updated[asset.key] = ImportedAssetRecord(
                    key = asset.key,
                    importedAtEpochMillis = existing?.importedAtEpochMillis ?: importedAtEpochMillis,
                    metadata = asset.toImportedMetadataSnapshot(),
                    lastKnownAvailability = StoredAssetAvailability.Available,
                    lastReconciledAtEpochMillis = reconciledAtEpochMillis,
                )
            }
            state.copy(importedAssets = updated)
        }
    }

    override fun removeImport(key: MediaStoreAssetKey) {
        mutate { state -> state.copy(importedAssets = state.importedAssets - key) }
    }

    override fun applyReconciliation(result: ReconciliationResult, reconciledAtEpochMillis: Long) {
        require(reconciledAtEpochMillis >= 0L) { "reconciledAtEpochMillis must not be negative" }
        mutate { state ->
            val updated = state.importedAssets.toMutableMap()
            result.importedAssets.forEach { reconciled ->
                val key = reconciled.membership.assetKey
                val existing = updated[key] ?: return@forEach
                updated[key] = existing.copy(
                    metadata = reconciled.discoveredAsset?.toImportedMetadataSnapshot() ?: existing.metadata,
                    lastKnownAvailability = reconciled.availability.toStoredAvailability(),
                    lastReconciledAtEpochMillis = reconciledAtEpochMillis,
                )
            }
            state.copy(importedAssets = updated)
        }
    }

    override fun getFolderOverride(volumeName: String, normalizedRelativePath: String): FolderScopeOverride? =
        processStateLock.withLock { readStateLocked().folderOverrides[volumeName to normalizedRelativePath] }

    override fun putFolderOverride(override: FolderScopeOverride) {
        mutate { state ->
            state.copy(
                folderOverrides = state.folderOverrides +
                    ((override.volumeName to override.normalizedRelativePath) to override),
            )
        }
    }

    override fun removeFolderOverride(volumeName: String, normalizedRelativePath: String) {
        mutate { state ->
            state.copy(folderOverrides = state.folderOverrides - (volumeName to normalizedRelativePath))
        }
    }

    private fun mutate(transform: (LocalImportPersistentState) -> LocalImportPersistentState) {
        processStateLock.withLock {
            val current = readStateLocked()
            stateFile.write(codec.encode(transform(current)))
        }
    }

    private fun readStateLocked(): LocalImportPersistentState {
        val payload = stateFile.read() ?: return LocalImportPersistentState()
        return codec.decode(payload)
    }

    private companion object {
        // Same-process Local import state has one read/modify/write serialization boundary.
        // This is intentionally process-scoped rather than an OS file lock: Samoyed Music
        // does not currently access this state from multiple application processes.
        val processStateLock = ReentrantLock()

        val importedRecordComparator = compareBy<ImportedAssetRecord>(
            { it.key.volumeName },
            { it.key.mediaStoreId },
        )
    }
}

internal interface LocalImportStateFile {
    fun read(): String?
    fun write(payload: String)
}

internal class AndroidAtomicLocalImportStateFile(private val baseFile: File) : LocalImportStateFile {
    private val atomicFile = AtomicFile(baseFile)

    override fun read(): String? {
        return try {
            atomicFile.openRead().bufferedReader(StandardCharsets.UTF_8).use { it.readText() }
        } catch (error: FileNotFoundException) {
            null
        } catch (error: IOException) {
            throw LocalImportStorageException("Unable to read local import state", error)
        }
    }

    override fun write(payload: String) {
        baseFile.parentFile?.let { parent ->
            if (!parent.exists() && !parent.mkdirs() && !parent.exists()) {
                throw LocalImportStorageException("Unable to create local import state directory")
            }
        }
        val stream = try {
            atomicFile.startWrite()
        } catch (error: IOException) {
            throw LocalImportStorageException("Unable to start local import state write", error)
        }
        try {
            stream.write(payload.toByteArray(StandardCharsets.UTF_8))
            stream.flush()
            atomicFile.finishWrite(stream)
        } catch (error: Throwable) {
            runCatching { atomicFile.failWrite(stream) }
            if (error is Error) throw error
            throw LocalImportStorageException("Unable to commit local import state", error)
        }
    }
}

internal class LocalImportDiskCodec(private val gson: Gson) {
    fun encode(state: LocalImportPersistentState): String = gson.toJson(
        LocalImportDiskState(
            schemaVersion = CURRENT_SCHEMA_VERSION,
            importedAssets = state.importedAssets.values
                .sortedWith(compareBy({ it.key.volumeName }, { it.key.mediaStoreId }))
                .map(ImportedAssetRecord::toDisk),
            folderOverrides = state.folderOverrides.values
                .sortedWith(compareBy({ it.volumeName }, { it.normalizedRelativePath }))
                .map(FolderScopeOverride::toDisk),
        ),
    )

    fun decode(payload: String): LocalImportPersistentState {
        val root = try {
            JsonParser.parseString(payload).asJsonObject
        } catch (error: Exception) {
            throw LocalImportStorageException("Malformed local import state", error)
        }
        val schemaVersion = root.intField("schemaVersion")
            ?: throw LocalImportStorageException("Local import state has no schemaVersion")
        val disk = when (schemaVersion) {
            CURRENT_SCHEMA_VERSION -> parseV1(root)
            LEGACY_SCHEMA_VERSION -> migrateV0(root)
            else -> {
                if (schemaVersion > CURRENT_SCHEMA_VERSION) {
                    throw LocalImportStorageException("Unsupported newer local import schema: $schemaVersion")
                }
                throw LocalImportStorageException("Unsupported local import schema: $schemaVersion")
            }
        }
        return disk.toDomain()
    }

    private fun parseV1(root: JsonObject): LocalImportDiskState = try {
        gson.fromJson(root, LocalImportDiskState::class.java)
            ?: throw LocalImportStorageException("Malformed local import state")
    } catch (error: LocalImportStorageException) {
        throw error
    } catch (error: JsonParseException) {
        throw LocalImportStorageException("Malformed local import state", error)
    }

    private fun migrateV0(root: JsonObject): LocalImportDiskState {
        val legacy = try {
            gson.fromJson(root, LegacyLocalImportDiskStateV0::class.java)
        } catch (error: JsonParseException) {
            throw LocalImportStorageException("Malformed legacy local import state", error)
        }
        return LocalImportDiskState(
            schemaVersion = CURRENT_SCHEMA_VERSION,
            importedAssets = legacy.importedAssets,
            folderOverrides = legacy.folderOverrides,
        )
    }
}

private data class LocalImportDiskState(
    val schemaVersion: Int,
    val importedAssets: List<ImportedAssetDiskRecord>?,
    val folderOverrides: List<FolderOverrideDiskRecord>?,
)

private data class LegacyLocalImportDiskStateV0(
    val schemaVersion: Int,
    val importedAssets: List<ImportedAssetDiskRecord>?,
    val folderOverrides: List<FolderOverrideDiskRecord>?,
)

private data class ImportedAssetDiskRecord(
    val volumeName: String?,
    val mediaStoreId: Long?,
    val importedAtEpochMillis: Long?,
    val title: String?,
    val artist: String?,
    val album: String?,
    val fileName: String?,
    val durationMs: Long?,
    val declaredFormat: String?,
    val folderCategory: String?,
    val normalizedRelativePath: String?,
    val lastKnownAvailability: String?,
    val lastReconciledAtEpochMillis: Long?,
)

private data class FolderOverrideDiskRecord(
    val volumeName: String?,
    val normalizedRelativePath: String?,
    val enabled: Boolean?,
    val policyVersion: Int?,
)

private fun ImportedAssetRecord.toDisk() = ImportedAssetDiskRecord(
    volumeName = key.volumeName,
    mediaStoreId = key.mediaStoreId,
    importedAtEpochMillis = importedAtEpochMillis,
    title = metadata.title,
    artist = metadata.artist,
    album = metadata.album,
    fileName = metadata.fileName,
    durationMs = metadata.durationMs,
    declaredFormat = metadata.declaredFormat,
    folderCategory = metadata.folderCategory.persistenceCode,
    normalizedRelativePath = metadata.normalizedRelativePath,
    lastKnownAvailability = lastKnownAvailability.persistenceCode,
    lastReconciledAtEpochMillis = lastReconciledAtEpochMillis,
)

private fun FolderScopeOverride.toDisk() = FolderOverrideDiskRecord(
    volumeName = volumeName,
    normalizedRelativePath = normalizedRelativePath,
    enabled = enabled,
    policyVersion = policyVersion,
)

private fun LocalImportDiskState.toDomain(): LocalImportPersistentState {
    if (schemaVersion != CURRENT_SCHEMA_VERSION) {
        throw LocalImportStorageException("Unexpected decoded schemaVersion: $schemaVersion")
    }
    val imports = importedAssets
        ?: throw LocalImportStorageException("importedAssets is missing")
    val overrides = folderOverrides
        ?: throw LocalImportStorageException("folderOverrides is missing")
    val importedByKey = linkedMapOf<MediaStoreAssetKey, ImportedAssetRecord>()
    imports.forEach { disk ->
        val record = disk.toDomain()
        if (importedByKey.put(record.key, record) != null) {
            throw LocalImportStorageException("Duplicate imported asset identity: ${record.key}")
        }
    }
    val overridesByKey = linkedMapOf<Pair<String, String>, FolderScopeOverride>()
    overrides.forEach { disk ->
        val override = disk.toDomain()
        val key = override.volumeName to override.normalizedRelativePath
        if (overridesByKey.put(key, override) != null) {
            throw LocalImportStorageException("Duplicate folder override identity: $key")
        }
    }
    return LocalImportPersistentState(importedByKey, overridesByKey)
}

private fun ImportedAssetDiskRecord.toDomain(): ImportedAssetRecord {
    val volume = volumeName.requireText("volumeName")
    val id = mediaStoreId.requireNonNegative("mediaStoreId")
    val importedAt = importedAtEpochMillis.requireNonNegative("importedAtEpochMillis")
    val reconciledAt = lastReconciledAtEpochMillis.requireNonNegative("lastReconciledAtEpochMillis")
    return ImportedAssetRecord(
        key = MediaStoreAssetKey(volume, id),
        importedAtEpochMillis = importedAt,
        metadata = ImportedMetadataSnapshot(
            title = title,
            artist = artist,
            album = album,
            fileName = fileName,
            durationMs = durationMs,
            declaredFormat = declaredFormat,
            folderCategory = folderCategory.toFolderCategory(),
            normalizedRelativePath = normalizedRelativePath,
        ),
        lastKnownAvailability = lastKnownAvailability.toStoredAvailability(),
        lastReconciledAtEpochMillis = reconciledAt,
    )
}

private fun FolderOverrideDiskRecord.toDomain(): FolderScopeOverride = FolderScopeOverride(
    volumeName = volumeName.requireText("volumeName"),
    normalizedRelativePath = normalizedRelativePath.requireText("normalizedRelativePath"),
    enabled = enabled ?: throw LocalImportStorageException("enabled is missing"),
    policyVersion = policyVersion?.takeIf { it >= 0 }
        ?: throw LocalImportStorageException("policyVersion is missing or invalid"),
)

private val FolderCategory.persistenceCode: String
    get() = when (this) {
        FolderCategory.Music -> "MUSIC"
        FolderCategory.Download -> "DOWNLOAD"
        FolderCategory.Ringtones -> "RINGTONES"
        FolderCategory.Notifications -> "NOTIFICATIONS"
        FolderCategory.Alarms -> "ALARMS"
        FolderCategory.Recordings -> "RECORDINGS"
        FolderCategory.Audiobooks -> "AUDIOBOOKS"
        FolderCategory.Podcasts -> "PODCASTS"
        FolderCategory.Other -> "OTHER"
    }

private fun String?.toFolderCategory(): FolderCategory = when (this) {
    "MUSIC" -> FolderCategory.Music
    "DOWNLOAD" -> FolderCategory.Download
    "RINGTONES" -> FolderCategory.Ringtones
    "NOTIFICATIONS" -> FolderCategory.Notifications
    "ALARMS" -> FolderCategory.Alarms
    "RECORDINGS" -> FolderCategory.Recordings
    "AUDIOBOOKS" -> FolderCategory.Audiobooks
    "PODCASTS" -> FolderCategory.Podcasts
    "OTHER" -> FolderCategory.Other
    else -> throw LocalImportStorageException("Unknown folder category code: $this")
}

private val StoredAssetAvailability.persistenceCode: String
    get() = when (this) {
        StoredAssetAvailability.Available -> "AVAILABLE"
        StoredAssetAvailability.VolumeUnavailable -> "VOLUME_UNAVAILABLE"
        StoredAssetAvailability.Missing -> "MISSING"
        StoredAssetAvailability.IneligibleDuration -> "INELIGIBLE_DURATION"
        StoredAssetAvailability.UnsupportedFormat -> "UNSUPPORTED_FORMAT"
        StoredAssetAvailability.UnknownFormatSupport -> "UNKNOWN_FORMAT_SUPPORT"
        StoredAssetAvailability.PlaybackFailed -> "PLAYBACK_FAILED"
    }

private fun String?.toStoredAvailability(): StoredAssetAvailability = when (this) {
    "AVAILABLE" -> StoredAssetAvailability.Available
    "VOLUME_UNAVAILABLE" -> StoredAssetAvailability.VolumeUnavailable
    "MISSING" -> StoredAssetAvailability.Missing
    "INELIGIBLE_DURATION" -> StoredAssetAvailability.IneligibleDuration
    "UNSUPPORTED_FORMAT" -> StoredAssetAvailability.UnsupportedFormat
    "UNKNOWN_FORMAT_SUPPORT" -> StoredAssetAvailability.UnknownFormatSupport
    "PLAYBACK_FAILED" -> StoredAssetAvailability.PlaybackFailed
    else -> throw LocalImportStorageException("Unknown availability code: $this")
}

private fun JsonObject.intField(name: String): Int? = try {
    get(name)?.takeUnless { it.isJsonNull }?.asInt
} catch (_: Exception) {
    null
}

private fun String?.requireText(field: String): String =
    this?.takeIf(String::isNotBlank) ?: throw LocalImportStorageException("$field is missing or blank")

private fun Long?.requireNonNegative(field: String): Long =
    this?.takeIf { it >= 0L } ?: throw LocalImportStorageException("$field is missing or negative")
