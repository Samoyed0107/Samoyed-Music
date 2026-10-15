package com.wenking.samoyedmusic.feature.video.download

import android.content.Context
import android.util.AtomicFile
import com.google.gson.Gson
import com.google.gson.JsonParseException
import com.google.gson.JsonParser
import com.wenking.samoyedmusic.core.model.RemoteCatalogProvider
import com.wenking.samoyedmusic.core.model.RemoteCatalogRef
import com.wenking.samoyedmusic.core.remote.KugouBackend
import java.io.File
import java.io.FileNotFoundException
import java.io.IOException
import java.nio.charset.StandardCharsets
import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.withLock

private const val VIDEO_DOWNLOAD_SCHEMA_VERSION = 3
private const val VIDEO_DOWNLOAD_LEGACY_SCHEMA_VERSION = 2
private const val VIDEO_DOWNLOAD_DIRECTORY = "video_download"
private const val VIDEO_DOWNLOAD_STATE_FILE = "managed_video_download_state.json"
private const val VIDEO_DOWNLOAD_PARTIAL_DIRECTORY = "partials"

class VideoDownloadStorageException(message: String, cause: Throwable? = null) : IOException(message, cause)

class VideoDownloadStorageLayout(noBackupFilesDir: File) {
    private val root = File(noBackupFilesDir, VIDEO_DOWNLOAD_DIRECTORY)
    val stateFile: File = File(root, VIDEO_DOWNLOAD_STATE_FILE)

    fun partialFile(managedVideoDownloadId: String): File {
        require(managedVideoDownloadId.matches(Regex("[A-Za-z0-9._-]+"))) {
            "Managed Video Download identity is not safe for private storage."
        }
        return File(File(root, VIDEO_DOWNLOAD_PARTIAL_DIRECTORY), "$managedVideoDownloadId.part")
    }
}

internal interface VideoDownloadStateFile {
    fun read(): String?
    fun write(payload: String)
}

interface VideoDownloadRepository {
    fun loadState(): VideoDownloadPersistentState
    fun getAttempt(managedVideoDownloadId: String): VideoDownloadAttempt?
    fun getCompleted(managedVideoDownloadId: String): CompletedVideoDownload?
    fun getAttemptByOperationId(operationId: VideoDownloadOperationId): VideoDownloadAttempt?
    fun getCompletedByOperationId(operationId: VideoDownloadOperationId): CompletedVideoDownload?
    fun getOperationSnapshot(operationId: VideoDownloadOperationId): VideoDownloadOperationSnapshot
    fun getCurrentManagedVideoDownloadId(operationId: VideoDownloadOperationId): String?
    fun putAttempt(attempt: VideoDownloadAttempt)
    fun replaceAttempt(previousManagedVideoDownloadId: String, attempt: VideoDownloadAttempt)
    fun replaceAttemptIfCurrent(expected: VideoDownloadAttempt, attempt: VideoDownloadAttempt): Boolean
    fun removeAttempt(managedVideoDownloadId: String): Boolean
    fun removeAttemptIfCurrent(expected: VideoDownloadAttempt): Boolean
    fun removeCompletedIfCurrent(expected: CompletedVideoDownload): Boolean
    fun commitCompleted(attemptId: String, completed: CompletedVideoDownload)
    fun commitCompletedIfCurrent(expected: VideoDownloadAttempt, completed: CompletedVideoDownload): Boolean
}

sealed interface VideoDownloadOperationSnapshot {
    data class Active(val attempt: VideoDownloadAttempt) : VideoDownloadOperationSnapshot
    data class Completed(val completed: CompletedVideoDownload) : VideoDownloadOperationSnapshot
    data object Missing : VideoDownloadOperationSnapshot
}

class AtomicFileVideoDownloadRepository private constructor(
    private val stateFile: VideoDownloadStateFile,
    private val codec: VideoDownloadDiskCodec,
) : VideoDownloadRepository {
    constructor(context: Context, gson: Gson = Gson()) : this(
        stateFile = AndroidAtomicVideoDownloadStateFile(VideoDownloadStorageLayout(context.noBackupFilesDir).stateFile),
        codec = VideoDownloadDiskCodec(gson),
    )

    internal constructor(stateFile: VideoDownloadStateFile, gson: Gson = Gson()) : this(
        stateFile = stateFile,
        codec = VideoDownloadDiskCodec(gson),
    )

    override fun loadState(): VideoDownloadPersistentState = processLock.withLock { readLocked() }

    override fun getAttempt(managedVideoDownloadId: String): VideoDownloadAttempt? =
        processLock.withLock { readLocked().activeAttemptsById[managedVideoDownloadId] }

    override fun getCompleted(managedVideoDownloadId: String): CompletedVideoDownload? =
        processLock.withLock { readLocked().completedById[managedVideoDownloadId] }

    override fun getAttemptByOperationId(operationId: VideoDownloadOperationId): VideoDownloadAttempt? =
        processLock.withLock { readLocked().activeAttemptsById.values.singleOrNull { it.operationId == operationId } }

    override fun getCompletedByOperationId(operationId: VideoDownloadOperationId): CompletedVideoDownload? =
        processLock.withLock { readLocked().completedById.values.singleOrNull { it.operationId == operationId } }

    override fun getOperationSnapshot(operationId: VideoDownloadOperationId): VideoDownloadOperationSnapshot =
        processLock.withLock {
            val state = readLocked()
            val active = state.activeAttemptsById.values.singleOrNull { it.operationId == operationId }
            val completed = state.completedById.values.singleOrNull { it.operationId == operationId }
            check(active == null || completed == null) {
                "A Video Download operation cannot be active and completed simultaneously."
            }
            when {
                active != null -> VideoDownloadOperationSnapshot.Active(active)
                completed != null -> VideoDownloadOperationSnapshot.Completed(completed)
                else -> VideoDownloadOperationSnapshot.Missing
            }
        }

    override fun getCurrentManagedVideoDownloadId(operationId: VideoDownloadOperationId): String? = processLock.withLock {
        val state = readLocked()
        state.activeAttemptsById.values.singleOrNull { it.operationId == operationId }?.managedVideoDownloadId
            ?: state.completedById.values.singleOrNull { it.operationId == operationId }?.managedVideoDownloadId
    }

    override fun putAttempt(attempt: VideoDownloadAttempt) = mutate { state ->
        val existingForManagedIdentity = state.activeAttemptsById[attempt.managedVideoDownloadId]
        require(existingForManagedIdentity == null || existingForManagedIdentity.operationId == attempt.operationId) {
            "Cannot replace a managed Video Download identity with a different logical operation."
        }
        val existingForOperation = state.activeAttemptsById.values.singleOrNull { it.operationId == attempt.operationId }
        require(existingForOperation == null || existingForOperation.managedVideoDownloadId == attempt.managedVideoDownloadId) {
            "A Video Download operation must be rekeyed atomically instead of inserted under a second managed identity."
        }
        require(state.completedById.values.none { it.operationId == attempt.operationId }) {
            "Cannot reactivate a completed Video Download operation."
        }
        state.copy(activeAttemptsById = state.activeAttemptsById + (attempt.managedVideoDownloadId to attempt))
    }

    override fun replaceAttempt(previousManagedVideoDownloadId: String, attempt: VideoDownloadAttempt) = mutate { state ->
        val previous = state.activeAttemptsById[previousManagedVideoDownloadId]
        require(previous != null) {
            "Cannot replace unknown Video Download attempt."
        }
        require(previous.operationId == attempt.operationId) {
            "Managed Video Download rekey must preserve the stable operation identity."
        }
        require(attempt.managedVideoDownloadId !in state.completedById) {
            "Cannot replace a Video Download attempt with a completed identity."
        }
        require(state.completedById.values.none { it.operationId == attempt.operationId }) {
            "Cannot replace an active Video Download over a completed operation."
        }
        require(
            state.activeAttemptsById.values.none {
                it.operationId == attempt.operationId && it.managedVideoDownloadId != previousManagedVideoDownloadId
            },
        ) {
            "A Video Download operation already has another active managed identity."
        }
        require(
            attempt.managedVideoDownloadId == previousManagedVideoDownloadId ||
                attempt.managedVideoDownloadId !in state.activeAttemptsById
        ) {
            "Cannot replace a Video Download attempt over another active identity."
        }
        state.copy(
            activeAttemptsById = (state.activeAttemptsById - previousManagedVideoDownloadId) +
                (attempt.managedVideoDownloadId to attempt),
        )
    }

    override fun replaceAttemptIfCurrent(
        expected: VideoDownloadAttempt,
        attempt: VideoDownloadAttempt,
    ): Boolean = processLock.withLock {
        val state = readLocked()
        val previous = state.activeAttemptsById[expected.managedVideoDownloadId]
        if (previous != expected) return@withLock false
        require(previous.operationId == attempt.operationId) {
            "Managed Video Download transition must preserve the stable operation identity."
        }
        require(attempt.managedVideoDownloadId !in state.completedById) {
            "Cannot replace a Video Download attempt with a completed identity."
        }
        require(state.completedById.values.none { it.operationId == attempt.operationId }) {
            "Cannot replace an active Video Download over a completed operation."
        }
        require(
            state.activeAttemptsById.values.none {
                it.operationId == attempt.operationId && it.managedVideoDownloadId != expected.managedVideoDownloadId
            },
        ) {
            "A Video Download operation already has another active managed identity."
        }
        require(
            attempt.managedVideoDownloadId == expected.managedVideoDownloadId ||
                attempt.managedVideoDownloadId !in state.activeAttemptsById
        ) {
            "Cannot replace a Video Download attempt over another active identity."
        }
        writeLocked(
            state.copy(
                activeAttemptsById = (state.activeAttemptsById - expected.managedVideoDownloadId) +
                    (attempt.managedVideoDownloadId to attempt),
            ),
        )
        true
    }

    override fun removeAttempt(managedVideoDownloadId: String): Boolean = processLock.withLock {
        val state = readLocked()
        if (managedVideoDownloadId !in state.activeAttemptsById) return@withLock false
        writeLocked(state.copy(activeAttemptsById = state.activeAttemptsById - managedVideoDownloadId))
        true
    }

    override fun removeAttemptIfCurrent(expected: VideoDownloadAttempt): Boolean = processLock.withLock {
        val state = readLocked()
        if (state.activeAttemptsById[expected.managedVideoDownloadId] != expected) return@withLock false
        writeLocked(state.copy(activeAttemptsById = state.activeAttemptsById - expected.managedVideoDownloadId))
        true
    }

    override fun removeCompletedIfCurrent(expected: CompletedVideoDownload): Boolean = processLock.withLock {
        val state = readLocked()
        if (state.completedById[expected.managedVideoDownloadId] != expected) return@withLock false
        writeLocked(state.copy(completedById = state.completedById - expected.managedVideoDownloadId))
        true
    }

    override fun commitCompleted(attemptId: String, completed: CompletedVideoDownload) = mutate { state ->
        require(attemptId == completed.managedVideoDownloadId)
        val attempt = state.activeAttemptsById[attemptId]
            ?: throw IllegalArgumentException("Cannot complete unknown Video Download attempt.")
        require(attempt.operationId == completed.operationId) {
            "Completed Video Download must preserve the stable operation identity."
        }
        require(state.completedById.values.none { it.operationId == completed.operationId }) {
            "Video Download operation is already completed."
        }
        state.copy(
            activeAttemptsById = state.activeAttemptsById - attemptId,
            completedById = state.completedById + (completed.managedVideoDownloadId to completed),
        )
    }

    override fun commitCompletedIfCurrent(
        expected: VideoDownloadAttempt,
        completed: CompletedVideoDownload,
    ): Boolean = processLock.withLock {
        val state = readLocked()
        val attempt = state.activeAttemptsById[expected.managedVideoDownloadId]
        if (attempt != expected) return@withLock false
        require(completed.managedVideoDownloadId == expected.managedVideoDownloadId)
        require(expected.operationId == completed.operationId) {
            "Completed Video Download must preserve the stable operation identity."
        }
        require(state.completedById.values.none { it.operationId == completed.operationId }) {
            "Video Download operation is already completed."
        }
        writeLocked(
            state.copy(
                activeAttemptsById = state.activeAttemptsById - expected.managedVideoDownloadId,
                completedById = state.completedById + (completed.managedVideoDownloadId to completed),
            ),
        )
        true
    }

    private fun mutate(transform: (VideoDownloadPersistentState) -> VideoDownloadPersistentState) {
        processLock.withLock { writeLocked(transform(readLocked())) }
    }

    private fun readLocked(): VideoDownloadPersistentState {
        val payload = stateFile.read() ?: return VideoDownloadPersistentState()
        return try {
            val decoded = codec.decode(payload)
            validateVideoDownloadState(decoded.state)
            if (decoded.requiresMigration) {
                writeLocked(decoded.state)
            }
            decoded.state
        } catch (error: VideoDownloadStorageException) {
            throw error
        } catch (error: RuntimeException) {
            throw VideoDownloadStorageException("Managed Video Download state failed validation.", error)
        }
    }

    private fun writeLocked(state: VideoDownloadPersistentState) {
        validateVideoDownloadState(state)
        stateFile.write(codec.encode(state))
    }

    private companion object {
        val processLock = ReentrantLock()
    }
}

private class AndroidAtomicVideoDownloadStateFile(baseFile: File) : VideoDownloadStateFile {
    private val baseFile = baseFile
    private val atomicFile = AtomicFile(baseFile)

    override fun read(): String? = try {
        atomicFile.openRead().bufferedReader(StandardCharsets.UTF_8).use { it.readText() }
    } catch (_: FileNotFoundException) {
        null
    } catch (error: IOException) {
        throw VideoDownloadStorageException("Unable to read managed Video Download state.", error)
    }

    override fun write(payload: String) {
        baseFile.parentFile?.let { parent ->
            if (!parent.exists() && !parent.mkdirs() && !parent.exists()) {
                throw VideoDownloadStorageException("Unable to create Video Download state directory.")
            }
        }
        val stream = try {
            atomicFile.startWrite()
        } catch (error: IOException) {
            throw VideoDownloadStorageException("Unable to start Video Download state write.", error)
        }
        try {
            stream.write(payload.toByteArray(StandardCharsets.UTF_8))
            stream.flush()
            atomicFile.finishWrite(stream)
        } catch (error: Throwable) {
            runCatching { atomicFile.failWrite(stream) }
            if (error is Error) throw error
            throw VideoDownloadStorageException("Unable to commit Video Download state.", error)
        }
    }
}

private fun validateVideoDownloadState(state: VideoDownloadPersistentState) {
    state.activeAttemptsById.forEach { (key, attempt) ->
        check(key == attempt.managedVideoDownloadId)
        check(key == attempt.identity.managedVideoDownloadId)
    }
    state.completedById.forEach { (key, completed) ->
        check(key == completed.managedVideoDownloadId)
        check(key == completed.identity.managedVideoDownloadId)
    }
    val activeOperationIds = state.activeAttemptsById.values.map(VideoDownloadAttempt::operationId)
    check(activeOperationIds.size == activeOperationIds.toSet().size) {
        "A Video Download operation cannot own multiple active managed identities."
    }
    val completedOperationIds = state.completedById.values.map(CompletedVideoDownload::operationId)
    check(completedOperationIds.size == completedOperationIds.toSet().size) {
        "A Video Download operation cannot own multiple completed managed identities."
    }
    check(activeOperationIds.toSet().intersect(completedOperationIds.toSet()).isEmpty()) {
        "A Video Download operation cannot be active and completed simultaneously."
    }
    check(state.activeAttemptsById.keys.intersect(state.completedById.keys).isEmpty()) {
        "A Video Download identity cannot be active and completed simultaneously."
    }
}

private class VideoDownloadDiskCodec(private val gson: Gson) {
    fun encode(state: VideoDownloadPersistentState): String = gson.toJson(
        VideoDownloadDiskState(
            schemaVersion = VIDEO_DOWNLOAD_SCHEMA_VERSION,
            activeAttempts = state.activeAttemptsById.values.sortedBy(VideoDownloadAttempt::managedVideoDownloadId).map(::attemptToDisk),
            completed = state.completedById.values.sortedBy(CompletedVideoDownload::managedVideoDownloadId).map(::completedToDisk),
        ),
    )

    fun decode(payload: String): VideoDownloadDecodedState {
        val root = try {
            JsonParser.parseString(payload).asJsonObject
        } catch (error: RuntimeException) {
            throw VideoDownloadStorageException("Managed Video Download state is malformed.", error)
        }
        val schema = root.get("schemaVersion")?.takeIf { it.isJsonPrimitive }?.asInt
            ?: throw VideoDownloadStorageException("Managed Video Download schemaVersion is missing.")
        if (schema != VIDEO_DOWNLOAD_SCHEMA_VERSION && schema != VIDEO_DOWNLOAD_LEGACY_SCHEMA_VERSION) {
            throw VideoDownloadStorageException("Unsupported managed Video Download schema version: $schema")
        }
        val disk = try {
            gson.fromJson(root, VideoDownloadDiskState::class.java)
        } catch (error: JsonParseException) {
            throw VideoDownloadStorageException("Managed Video Download state is malformed.", error)
        } catch (error: RuntimeException) {
            throw VideoDownloadStorageException("Managed Video Download state is malformed.", error)
        }
        return try {
            val attempts = disk.activeAttempts ?: throw VideoDownloadStorageException("activeAttempts is missing.")
            val completed = disk.completed ?: throw VideoDownloadStorageException("completed is missing.")
            val decoded = VideoDownloadPersistentState(
                activeAttemptsById = attempts.map { attemptFromDisk(it, schema) }
                    .associateUniqueBy(VideoDownloadAttempt::managedVideoDownloadId),
                completedById = completed.map { completedFromDisk(it, schema) }
                    .associateUniqueBy(CompletedVideoDownload::managedVideoDownloadId),
            )
            VideoDownloadDecodedState(
                state = if (schema == VIDEO_DOWNLOAD_LEGACY_SCHEMA_VERSION) {
                    disambiguateLegacyOperationIds(decoded)
                } else {
                    decoded
                },
                requiresMigration = schema == VIDEO_DOWNLOAD_LEGACY_SCHEMA_VERSION,
            )
        } catch (error: VideoDownloadStorageException) {
            throw error
        } catch (error: RuntimeException) {
            throw VideoDownloadStorageException("Managed Video Download state contains invalid values.", error)
        }
    }
}

private data class VideoDownloadDecodedState(
    val state: VideoDownloadPersistentState,
    val requiresMigration: Boolean,
)

private fun disambiguateLegacyOperationIds(state: VideoDownloadPersistentState): VideoDownloadPersistentState {
    val operationCounts = buildMap<VideoDownloadOperationId, Int> {
        (state.activeAttemptsById.values.map(VideoDownloadAttempt::operationId) +
            state.completedById.values.map(CompletedVideoDownload::operationId)).forEach { operationId ->
            put(operationId, getOrDefault(operationId, 0) + 1)
        }
    }
    val ambiguous = operationCounts.filterValues { it > 1 }.keys
    if (ambiguous.isEmpty()) return state
    return state.copy(
        activeAttemptsById = state.activeAttemptsById.mapValues { (_, attempt) ->
            if (attempt.operationId in ambiguous) attempt.copy(operationId = VideoDownloadOperationId.new()) else attempt
        },
        completedById = state.completedById.mapValues { (_, completed) ->
            if (completed.operationId in ambiguous) completed.copy(operationId = VideoDownloadOperationId.new()) else completed
        },
    )
}

private data class VideoDownloadDiskState(
    val schemaVersion: Int? = null,
    val activeAttempts: List<VideoDownloadAttemptDisk>? = null,
    val completed: List<CompletedVideoDownloadDisk>? = null,
)

private data class VideoIdentityDisk(
    val videoRefCanonicalId: String? = null,
    val providerFamily: String? = null,
    val codecFamily: String? = null,
    val providerTier: String? = null,
    val width: Int? = null,
    val height: Int? = null,
    val bitrate: Long? = null,
    val declaredFileSize: Long? = null,
    val providerHash: String? = null,
    val containerFamily: String? = null,
    val expectedTotalBytes: Long? = null,
    val backend: String? = null,
    val liteSearchMvHash: String? = null,
)

private data class VideoPresentationDisk(val title: String? = null, val durationMs: Long? = null)
private data class VideoPartialDisk(val identity: VideoIdentityDisk? = null, val expectedTotalBytes: Long? = null, val bytesStored: Long? = null)
private data class VideoPublicationIntentDisk(
    val managedVideoDownloadId: String? = null,
    val publicationToken: String? = null,
    val collectionUri: String? = null,
    val volumeName: String? = null,
    val relativePath: String? = null,
    val pendingDisplayName: String? = null,
    val finalDisplayName: String? = null,
    val containerFamily: String? = null,
    val extension: String? = null,
    val mimeType: String? = null,
    val presentation: VideoPresentationDisk? = null,
    val expectedTotalBytes: Long? = null,
)
private data class VideoAssetDisk(
    val volumeName: String? = null,
    val mediaStoreId: Long? = null,
    val contentUri: String? = null,
    val byteSize: Long? = null,
)

private data class VideoDownloadAttemptDisk(
    val operationId: String? = null,
    val managedVideoDownloadId: String? = null,
    val identity: VideoIdentityDisk? = null,
    val presentation: VideoPresentationDisk? = null,
    val partialPath: String? = null,
    val phase: String? = null,
    val partial: VideoPartialDisk? = null,
    val publicationIntent: VideoPublicationIntentDisk? = null,
    val ownedMediaStoreAsset: VideoAssetDisk? = null,
    val publishedAsset: VideoAssetDisk? = null,
    val updatedAtEpochMillis: Long? = null,
    val failureDetail: String? = null,
    val sourceRefreshFailures: Int? = null,
)

private data class CompletedVideoDownloadDisk(
    val operationId: String? = null,
    val managedVideoDownloadId: String? = null,
    val identity: VideoIdentityDisk? = null,
    val presentation: VideoPresentationDisk? = null,
    val asset: VideoAssetDisk? = null,
    val completedAtEpochMillis: Long? = null,
)

private fun identityToDisk(identity: VideoDownloadIdentity) = VideoIdentityDisk(
    videoRefCanonicalId = identity.videoRef.canonicalId(),
    providerFamily = identity.rendition.providerFamily.name,
    codecFamily = identity.rendition.codecFamily,
    providerTier = identity.rendition.providerTier,
    width = identity.rendition.width,
    height = identity.rendition.height,
    bitrate = identity.rendition.bitrate,
    declaredFileSize = identity.rendition.declaredFileSize,
    providerHash = identity.rendition.providerHash,
    containerFamily = identity.rendition.containerFamily,
    expectedTotalBytes = identity.expectedTotalBytes,
    backend = identity.rendition.backend.name,
    liteSearchMvHash = identity.rendition.liteSearchMvHash,
)

private fun identityFromDisk(disk: VideoIdentityDisk): VideoDownloadIdentity {
    val videoRef = disk.videoRefCanonicalId?.let(RemoteCatalogRef::parseCanonicalId)
        ?: throw VideoDownloadStorageException("Canonical Video identity is missing or malformed.")
    val provider = enumValueOrNull<RemoteCatalogProvider>(disk.providerFamily)
        ?: throw VideoDownloadStorageException("Video provider family is missing or malformed.")
    return VideoDownloadIdentity(
        videoRef = videoRef,
        rendition = VideoDownloadRenditionIdentity(
            providerFamily = provider,
            codecFamily = disk.codecFamily,
            providerTier = disk.providerTier,
            width = disk.width,
            height = disk.height,
            bitrate = disk.bitrate,
            declaredFileSize = disk.declaredFileSize,
            providerHash = disk.providerHash,
            containerFamily = disk.containerFamily,
            backend = if (disk.backend == null) KugouBackend.STANDARD else
                enumValueOrNull<KugouBackend>(disk.backend)
                    ?: throw VideoDownloadStorageException("Video download backend is malformed."),
            liteSearchMvHash = disk.liteSearchMvHash,
        ),
        expectedTotalBytes = disk.expectedTotalBytes,
    )
}

private fun presentationToDisk(value: VideoDownloadPresentation) = VideoPresentationDisk(value.title, value.durationMs)
private fun presentationFromDisk(value: VideoPresentationDisk) = VideoDownloadPresentation(
    value.title ?: throw VideoDownloadStorageException("Video presentation title is missing."),
    value.durationMs,
)

private fun partialToDisk(value: VideoDownloadPartialDescriptor) = VideoPartialDisk(
    identity = identityToDisk(value.identity),
    expectedTotalBytes = value.expectedTotalBytes,
    bytesStored = value.bytesStored,
)

private fun partialFromDisk(value: VideoPartialDisk) = VideoDownloadPartialDescriptor(
    identity = identityFromDisk(value.identity ?: throw VideoDownloadStorageException("Partial Video identity is missing.")),
    expectedTotalBytes = value.expectedTotalBytes,
    bytesStored = value.bytesStored ?: throw VideoDownloadStorageException("Partial byte count is missing."),
)

private fun publicationIntentToDisk(value: VideoDownloadPublicationIntent) = VideoPublicationIntentDisk(
    managedVideoDownloadId = value.managedVideoDownloadId,
    publicationToken = value.publicationToken,
    collectionUri = value.collectionUri,
    volumeName = value.volumeName,
    relativePath = value.relativePath,
    pendingDisplayName = value.pendingDisplayName,
    finalDisplayName = value.finalDisplayName,
    containerFamily = value.containerFamily,
    extension = value.extension,
    mimeType = value.mimeType,
    presentation = presentationToDisk(value.presentation),
    expectedTotalBytes = value.expectedTotalBytes,
)

private fun publicationIntentFromDisk(value: VideoPublicationIntentDisk) = VideoDownloadPublicationIntent(
    managedVideoDownloadId = value.managedVideoDownloadId
        ?: throw VideoDownloadStorageException("Publication intent managed id is missing."),
    publicationToken = value.publicationToken
        ?: throw VideoDownloadStorageException("Publication intent token is missing."),
    collectionUri = value.collectionUri
        ?: throw VideoDownloadStorageException("Publication intent collection is missing."),
    volumeName = value.volumeName
        ?: throw VideoDownloadStorageException("Publication intent volume is missing."),
    relativePath = value.relativePath
        ?: throw VideoDownloadStorageException("Publication intent relative path is missing."),
    pendingDisplayName = value.pendingDisplayName
        ?: throw VideoDownloadStorageException("Publication intent pending display name is missing."),
    finalDisplayName = value.finalDisplayName
        ?: throw VideoDownloadStorageException("Publication intent final display name is missing."),
    containerFamily = value.containerFamily
        ?: throw VideoDownloadStorageException("Publication intent container is missing."),
    extension = value.extension
        ?: throw VideoDownloadStorageException("Publication intent extension is missing."),
    mimeType = value.mimeType
        ?: throw VideoDownloadStorageException("Publication intent MIME type is missing."),
    presentation = presentationFromDisk(
        value.presentation ?: throw VideoDownloadStorageException("Publication intent presentation is missing."),
    ),
    expectedTotalBytes = value.expectedTotalBytes
        ?: throw VideoDownloadStorageException("Publication intent expected byte count is missing."),
)

private fun ownedAssetToDisk(value: VideoOwnedMediaStoreAsset) = VideoAssetDisk(
    value.volumeName,
    value.mediaStoreId,
    value.contentUri,
    null,
)

private fun ownedAssetFromDisk(value: VideoAssetDisk) = VideoOwnedMediaStoreAsset(
    volumeName = value.volumeName ?: throw VideoDownloadStorageException("Owned Video asset volume is missing."),
    mediaStoreId = value.mediaStoreId,
    contentUri = value.contentUri ?: throw VideoDownloadStorageException("Owned Video asset URI is missing."),
)

private fun assetToDisk(value: VideoPublishedAsset) = VideoAssetDisk(value.volumeName, value.mediaStoreId, value.contentUri, value.byteSize)
private fun assetFromDisk(value: VideoAssetDisk) = VideoPublishedAsset(
    volumeName = value.volumeName ?: throw VideoDownloadStorageException("Video asset volume is missing."),
    mediaStoreId = value.mediaStoreId ?: throw VideoDownloadStorageException("Video asset id is missing."),
    contentUri = value.contentUri ?: throw VideoDownloadStorageException("Video asset URI is missing."),
    byteSize = value.byteSize ?: throw VideoDownloadStorageException("Video asset byte size is missing."),
)

private fun attemptToDisk(value: VideoDownloadAttempt) = VideoDownloadAttemptDisk(
    operationId = value.operationId.value,
    managedVideoDownloadId = value.managedVideoDownloadId,
    identity = identityToDisk(value.identity),
    presentation = presentationToDisk(value.presentation),
    partialPath = value.partialPath,
    phase = value.phase.name,
    partial = value.partial?.let(::partialToDisk),
    publicationIntent = value.publicationIntent?.let(::publicationIntentToDisk),
    ownedMediaStoreAsset = value.ownedMediaStoreAsset?.let(::ownedAssetToDisk),
    publishedAsset = value.publishedAsset?.let(::assetToDisk),
    updatedAtEpochMillis = value.updatedAtEpochMillis,
    failureDetail = value.failureDetail,
    sourceRefreshFailures = value.sourceRefreshFailures,
)

private fun attemptFromDisk(value: VideoDownloadAttemptDisk, schema: Int): VideoDownloadAttempt {
    val identity = identityFromDisk(value.identity ?: throw VideoDownloadStorageException("Video Download identity is missing."))
    return VideoDownloadAttempt(
        operationId = operationIdFromDisk(value.operationId, schema, identity),
        managedVideoDownloadId = value.managedVideoDownloadId ?: throw VideoDownloadStorageException("Managed Video Download id is missing."),
        identity = identity,
        presentation = presentationFromDisk(value.presentation ?: throw VideoDownloadStorageException("Video presentation is missing.")),
        partialPath = value.partialPath ?: throw VideoDownloadStorageException("Video partial path is missing."),
        phase = enumValueOrNull<VideoDownloadAttemptPhase>(value.phase)
            ?: throw VideoDownloadStorageException("Video Download phase is missing or malformed."),
        partial = value.partial?.let(::partialFromDisk),
        publicationIntent = value.publicationIntent?.let(::publicationIntentFromDisk),
        ownedMediaStoreAsset = value.ownedMediaStoreAsset?.let(::ownedAssetFromDisk),
        publishedAsset = value.publishedAsset?.let(::assetFromDisk),
        updatedAtEpochMillis = value.updatedAtEpochMillis ?: throw VideoDownloadStorageException("Video Download timestamp is missing."),
        failureDetail = value.failureDetail,
        sourceRefreshFailures = value.sourceRefreshFailures ?: 0,
    )
}

private fun completedToDisk(value: CompletedVideoDownload) = CompletedVideoDownloadDisk(
    operationId = value.operationId.value,
    managedVideoDownloadId = value.managedVideoDownloadId,
    identity = identityToDisk(value.identity),
    presentation = presentationToDisk(value.presentation),
    asset = assetToDisk(value.asset),
    completedAtEpochMillis = value.completedAtEpochMillis,
)

private fun completedFromDisk(value: CompletedVideoDownloadDisk, schema: Int): CompletedVideoDownload {
    val identity = identityFromDisk(value.identity ?: throw VideoDownloadStorageException("Completed Video identity is missing."))
    return CompletedVideoDownload(
        operationId = operationIdFromDisk(value.operationId, schema, identity),
        managedVideoDownloadId = value.managedVideoDownloadId ?: throw VideoDownloadStorageException("Completed Video Download id is missing."),
        identity = identity,
        presentation = presentationFromDisk(value.presentation ?: throw VideoDownloadStorageException("Completed Video presentation is missing.")),
        asset = assetFromDisk(value.asset ?: throw VideoDownloadStorageException("Completed Video asset is missing.")),
        completedAtEpochMillis = value.completedAtEpochMillis ?: throw VideoDownloadStorageException("Completed Video timestamp is missing."),
    )
}

private fun operationIdFromDisk(
    encoded: String?,
    schema: Int,
    identity: VideoDownloadIdentity,
): VideoDownloadOperationId = when (schema) {
    VIDEO_DOWNLOAD_SCHEMA_VERSION -> encoded?.let(::VideoDownloadOperationId)
        ?: throw VideoDownloadStorageException("Video Download operation id is missing.")
    VIDEO_DOWNLOAD_LEGACY_SCHEMA_VERSION -> VideoDownloadOperationId.legacyFromIdentity(identity)
    else -> throw VideoDownloadStorageException("Unsupported managed Video Download schema version: $schema")
}

private fun <T, K> List<T>.associateUniqueBy(selector: (T) -> K): Map<K, T> {
    val result = linkedMapOf<K, T>()
    forEach { value ->
        val key = selector(value)
        if (result.put(key, value) != null) throw VideoDownloadStorageException("Duplicate managed Video Download identity: $key")
    }
    return result
}

private inline fun <reified T : Enum<T>> enumValueOrNull(value: String?): T? =
    value?.let { runCatching { enumValueOf<T>(it) }.getOrNull() }
