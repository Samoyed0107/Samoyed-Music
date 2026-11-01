package com.wenking.samoyedmusic.feature.download.data.persistence

import android.content.Context
import android.util.AtomicFile
import com.google.gson.Gson
import com.google.gson.JsonParseException
import com.google.gson.JsonParser
import com.wenking.samoyedmusic.core.model.AudioQuality
import com.wenking.samoyedmusic.core.model.RemoteCatalogEntityKind
import com.wenking.samoyedmusic.core.model.RemoteCatalogProvider
import com.wenking.samoyedmusic.core.model.RemoteCatalogRef
import com.wenking.samoyedmusic.core.remote.KugouBackend
import com.wenking.samoyedmusic.core.remote.KugouBackendProvenance
import com.wenking.samoyedmusic.feature.account.auth.AccountIdentity
import com.wenking.samoyedmusic.feature.account.auth.AccountProvider
import com.wenking.samoyedmusic.feature.account.auth.KugouSessionNamespace
import com.wenking.samoyedmusic.feature.account.auth.RuntimeSessionIncarnation
import com.wenking.samoyedmusic.feature.account.auth.SessionGeneration
import com.wenking.samoyedmusic.feature.download.CompletedDownload
import com.wenking.samoyedmusic.feature.download.DownloadContainerFamily
import com.wenking.samoyedmusic.feature.download.DownloadPartialDescriptor
import com.wenking.samoyedmusic.feature.download.DownloadRequestIdentity
import com.wenking.samoyedmusic.feature.download.ManagedDownloadAttempt
import com.wenking.samoyedmusic.feature.download.ManagedDownloadAttemptPhase
import com.wenking.samoyedmusic.feature.download.ManagedDownloadAvailability
import com.wenking.samoyedmusic.feature.download.ManagedDownloadPersistentState
import com.wenking.samoyedmusic.feature.download.ManagedDownloadPresentationMetadata
import com.wenking.samoyedmusic.feature.localmusic.domain.MediaStoreAssetKey
import java.io.File
import java.io.FileNotFoundException
import java.io.IOException
import java.nio.charset.StandardCharsets
import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.withLock

private const val CURRENT_SCHEMA_VERSION = 4
private const val STATE_DIRECTORY = "managed_download"
private const val STATE_FILE = "managed_download_state.json"

class ManagedDownloadStorageException(message: String, cause: Throwable? = null) : IOException(message, cause)

internal interface ManagedDownloadStateFile {
    fun read(): String?
    fun write(payload: String)
}

interface ManagedDownloadRepository {
    fun loadState(): ManagedDownloadPersistentState
    fun getAttempt(managedDownloadId: String): ManagedDownloadAttempt?
    fun getCompleted(managedDownloadId: String): CompletedDownload?
    fun listAttempts(): List<ManagedDownloadAttempt>
    fun listCompleted(): List<CompletedDownload>
    fun hasBlockingIdentity(request: DownloadRequestIdentity): Boolean =
        if (request.nativeCloud != null) {
            // Cloud admission retires stale active generations before this guard is evaluated.
            // The durable repository therefore keeps one active owner per Cloud membership lane,
            // matching validatePersistentState instead of pretending a second generation can be
            // inserted beside the stale attempt.
            listAttempts().any { it.requestIdentity.ownershipKey == request.ownershipKey } ||
                listCompleted().any {
                    it.requestIdentity.nativeCloud != null &&
                        it.requestIdentity.ownershipKey == request.ownershipKey &&
                        it.requestIdentity.providerContentKey == request.providerContentKey &&
                        it.availability != ManagedDownloadAvailability.Missing
                }
        } else {
            listAttempts().any { it.requestIdentity.ownershipKey == request.ownershipKey } ||
                listCompleted().any {
                    it.requestIdentity.ownershipKey == request.ownershipKey &&
                        it.availability != ManagedDownloadAvailability.Missing
                }
        }
    fun hasBlockingSong(songRef: RemoteCatalogRef): Boolean
    fun putAttempt(attempt: ManagedDownloadAttempt)
    fun removeAttempt(managedDownloadId: String): Boolean
    fun putCompleted(completedDownload: CompletedDownload)
    fun commitCompleted(attemptId: String, completedDownload: CompletedDownload)
    fun replaceCompleted(completedDownload: CompletedDownload)
    fun removeCompleted(managedDownloadId: String): Boolean
    /** Atomically retire only the completion generation originally selected by the caller. */
    fun removeCompletedIfCurrent(expected: CompletedDownload): Boolean =
        getCompleted(expected.managedDownloadId) == expected && removeCompleted(expected.managedDownloadId)
}

class AtomicFileManagedDownloadRepository private constructor(
    private val stateFile: ManagedDownloadStateFile,
    private val codec: ManagedDownloadDiskCodec,
) : ManagedDownloadRepository {
    constructor(context: Context, gson: Gson = Gson()) : this(
        stateFile = AndroidAtomicManagedDownloadStateFile(
            File(File(context.filesDir, STATE_DIRECTORY), STATE_FILE),
        ),
        codec = ManagedDownloadDiskCodec(gson),
    )

    internal constructor(stateFile: ManagedDownloadStateFile, gson: Gson = Gson()) : this(
        stateFile = stateFile,
        codec = ManagedDownloadDiskCodec(gson),
    )

    override fun loadState(): ManagedDownloadPersistentState = processStateLock.withLock { readStateLocked() }

    override fun getAttempt(managedDownloadId: String): ManagedDownloadAttempt? =
        processStateLock.withLock { readStateLocked().activeAttemptsById[managedDownloadId] }

    override fun getCompleted(managedDownloadId: String): CompletedDownload? =
        processStateLock.withLock { readStateLocked().completedById[managedDownloadId] }

    override fun listAttempts(): List<ManagedDownloadAttempt> = processStateLock.withLock {
        readStateLocked().activeAttemptsById.values.sortedBy(ManagedDownloadAttempt::managedDownloadId)
    }

    override fun listCompleted(): List<CompletedDownload> = processStateLock.withLock {
        readStateLocked().completedById.values.sortedBy(CompletedDownload::managedDownloadId)
    }

    override fun hasBlockingSong(songRef: RemoteCatalogRef): Boolean = processStateLock.withLock {
        readStateLocked().hasBlockingSong(songRef)
    }

    override fun putAttempt(attempt: ManagedDownloadAttempt) {
        mutate { state ->
            state.copy(activeAttemptsById = state.activeAttemptsById + (attempt.managedDownloadId to attempt))
        }
    }

    override fun removeAttempt(managedDownloadId: String): Boolean = processStateLock.withLock {
        val current = readStateLocked()
        if (managedDownloadId !in current.activeAttemptsById) return@withLock false
        writeStateLocked(current.copy(activeAttemptsById = current.activeAttemptsById - managedDownloadId))
        true
    }

    override fun putCompleted(completedDownload: CompletedDownload) {
        mutate { state ->
            state.copy(completedById = state.completedById + (completedDownload.managedDownloadId to completedDownload))
        }
    }

    override fun commitCompleted(attemptId: String, completedDownload: CompletedDownload) {
        mutate { state ->
            state.copy(
                activeAttemptsById = state.activeAttemptsById - attemptId,
                completedById = state.completedById + (completedDownload.managedDownloadId to completedDownload),
            )
        }
    }

    override fun replaceCompleted(completedDownload: CompletedDownload) {
        mutate { state ->
            require(completedDownload.managedDownloadId in state.completedById) {
                "Cannot replace unknown CompletedDownload ${completedDownload.managedDownloadId}."
            }
            state.copy(completedById = state.completedById + (completedDownload.managedDownloadId to completedDownload))
        }
    }

    override fun removeCompleted(managedDownloadId: String): Boolean = processStateLock.withLock {
        val current = readStateLocked()
        if (managedDownloadId !in current.completedById) return@withLock false
        writeStateLocked(current.copy(completedById = current.completedById - managedDownloadId))
        true
    }

    override fun removeCompletedIfCurrent(expected: CompletedDownload): Boolean = processStateLock.withLock {
        val current = readStateLocked()
        if (current.completedById[expected.managedDownloadId] != expected) return@withLock false
        writeStateLocked(current.copy(completedById = current.completedById - expected.managedDownloadId))
        true
    }

    private fun mutate(transform: (ManagedDownloadPersistentState) -> ManagedDownloadPersistentState) {
        processStateLock.withLock {
            writeStateLocked(transform(readStateLocked()))
        }
    }

    private fun writeStateLocked(state: ManagedDownloadPersistentState) {
        validatePersistentState(state)
        stateFile.write(codec.encode(state))
    }

    private fun readStateLocked(): ManagedDownloadPersistentState {
        val payload = stateFile.read() ?: return ManagedDownloadPersistentState()
        val state = codec.decode(payload)
        validatePersistentState(state)
        return state
    }

    private companion object {
        val processStateLock = ReentrantLock()
    }
}

private fun ManagedDownloadPersistentState.hasBlockingSong(songRef: RemoteCatalogRef): Boolean =
    activeAttemptsById.values.any { it.songRef == songRef } ||
        completedById.values.any { it.songRef == songRef && it.availability != ManagedDownloadAvailability.Missing }

private fun validatePersistentState(state: ManagedDownloadPersistentState) {
    state.activeAttemptsById.forEach { (key, value) ->
        check(key == value.managedDownloadId) { "Active attempt key does not match managedDownloadId." }
    }
    state.completedById.forEach { (key, value) ->
        check(key == value.managedDownloadId) { "Completed key does not match managedDownloadId." }
    }
    check(state.activeAttemptsById.keys.intersect(state.completedById.keys).isEmpty()) {
        "A managed download identity cannot be both active and Completed."
    }

    val blockingByOwnership = linkedMapOf<String, String>()
    state.activeAttemptsById.values.forEach { attempt ->
        val previous = blockingByOwnership.putIfAbsent(attempt.requestIdentity.ownershipKey, attempt.managedDownloadId)
        check(previous == null || previous == attempt.managedDownloadId) {
            "Download ownership lane already has an active managed download: ${attempt.requestIdentity.ownershipKey}."
        }
    }
    state.completedById.values
        .filter { it.availability != ManagedDownloadAvailability.Missing }
        .forEach { completed ->
            val previous = blockingByOwnership.putIfAbsent(completed.requestIdentity.ownershipKey, completed.managedDownloadId)
            check(previous == null || previous == completed.managedDownloadId) {
                "Download ownership lane already has an available managed download: ${completed.requestIdentity.ownershipKey}."
            }
        }

    val keys = linkedMapOf<MediaStoreAssetKey, String>()
    state.activeAttemptsById.values.mapNotNull { attempt ->
        attempt.mediaStoreAssetKey?.let { it to attempt.managedDownloadId }
    }.plus(
        state.completedById.values.map { it.mediaStoreAssetKey to it.managedDownloadId },
    ).forEach { (assetKey, managedId) ->
        val previous = keys.putIfAbsent(assetKey, managedId)
        check(previous == null || previous == managedId) {
            "MediaStore asset $assetKey is already owned by managed download $previous."
        }
    }
}

private class AndroidAtomicManagedDownloadStateFile(private val baseFile: File) : ManagedDownloadStateFile {
    private val atomicFile = AtomicFile(baseFile)

    override fun read(): String? = try {
        atomicFile.openRead().bufferedReader(StandardCharsets.UTF_8).use { it.readText() }
    } catch (_: FileNotFoundException) {
        null
    } catch (error: IOException) {
        throw ManagedDownloadStorageException("Unable to read managed download state", error)
    }

    override fun write(payload: String) {
        baseFile.parentFile?.let { parent ->
            if (!parent.exists() && !parent.mkdirs() && !parent.exists()) {
                throw ManagedDownloadStorageException("Unable to create managed download state directory")
            }
        }
        val stream = try {
            atomicFile.startWrite()
        } catch (error: IOException) {
            throw ManagedDownloadStorageException("Unable to start managed download state write", error)
        }
        try {
            stream.write(payload.toByteArray(StandardCharsets.UTF_8))
            stream.flush()
            atomicFile.finishWrite(stream)
        } catch (error: Throwable) {
            runCatching { atomicFile.failWrite(stream) }
            if (error is Error) throw error
            throw ManagedDownloadStorageException("Unable to commit managed download state", error)
        }
    }
}

private class ManagedDownloadDiskCodec(private val gson: Gson) {
    fun encode(state: ManagedDownloadPersistentState): String = gson.toJson(
        ManagedDownloadDiskState(
            schemaVersion = CURRENT_SCHEMA_VERSION,
            activeAttempts = state.activeAttemptsById.values.sortedBy(ManagedDownloadAttempt::managedDownloadId).map(::attemptToDisk),
            completed = state.completedById.values.sortedBy(CompletedDownload::managedDownloadId).map(::completedToDisk),
        ),
    )

    fun decode(payload: String): ManagedDownloadPersistentState {
        val root = try {
            JsonParser.parseString(payload).asJsonObject
        } catch (error: RuntimeException) {
            throw ManagedDownloadStorageException("Managed download state is malformed", error)
        }
        val schema = root.get("schemaVersion")?.takeIf { it.isJsonPrimitive }?.asInt
            ?: throw ManagedDownloadStorageException("Managed download schemaVersion is missing")
        if (schema !in 1..CURRENT_SCHEMA_VERSION) {
            throw ManagedDownloadStorageException("Unsupported managed download schema version: $schema")
        }
        val disk = try {
            gson.fromJson(root, ManagedDownloadDiskState::class.java)
        } catch (error: JsonParseException) {
            throw ManagedDownloadStorageException("Managed download state is malformed", error)
        } catch (error: RuntimeException) {
            throw ManagedDownloadStorageException("Managed download state is malformed", error)
        }
        val attempts = disk.activeAttempts
            ?: throw ManagedDownloadStorageException("activeAttempts is missing")
        val completed = disk.completed
            ?: throw ManagedDownloadStorageException("completed is missing")
        return try {
            ManagedDownloadPersistentState(
                activeAttemptsById = attempts.map(::attemptFromDisk).associateUniqueBy(ManagedDownloadAttempt::managedDownloadId),
                completedById = completed.map(::completedFromDisk).associateUniqueBy(CompletedDownload::managedDownloadId),
            )
        } catch (error: ManagedDownloadStorageException) {
            throw error
        } catch (error: RuntimeException) {
            throw ManagedDownloadStorageException("Managed download state contains invalid values", error)
        }
    }
}

private data class ManagedDownloadDiskState(
    val schemaVersion: Int? = null,
    val activeAttempts: List<ManagedDownloadAttemptDisk>? = null,
    val completed: List<CompletedDownloadDisk>? = null,
)

private data class RequestDisk(
    val identityKind: String? = null,
    val backend: String? = null,
    val albumId: Long? = null,
    val albumAudioId: Long? = null,
    val audioId: Long? = null,
    val provider: String? = null,
    val entityKind: String? = null,
    val nativeId: String? = null,
    val requestedQuality: String? = null,
    val providerContentKey: String? = null,
    val canonicalBaseContentKey: String? = null,
    val cloudAccountProvider: String? = null,
    val cloudNativeUserId: String? = null,
    val cloudSessionNamespace: String? = null,
    val cloudSessionGeneration: Long? = null,
    val cloudRuntimeIncarnation: Long? = null,
    val cloudKvId: String? = null,
    val cloudProviderHash: String? = null,
    val cloudFileName: String? = null,
    val cloudExpectedFileSize: Long? = null,
    val cloudAudioId: String? = null,
    val cloudAlbumAudioId: String? = null,
    val cloudDurationMs: Long? = null,
    val cloudBitrate: Int? = null,
)

private data class PresentationDisk(
    val title: String? = null,
    val artist: String? = null,
    val album: String? = null,
    val artworkUrl: String? = null,
    val durationMs: Long? = null,
)

private data class PartialDisk(
    val providerRenditionHash: String? = null,
    val requestedQuality: String? = null,
    val resolvedQuality: String? = null,
    val containerFamily: String? = null,
    val extension: String? = null,
    val expectedFileSize: Long? = null,
    val bytesStored: Long? = null,
)

private data class AssetKeyDisk(
    val volumeName: String? = null,
    val mediaStoreId: Long? = null,
)

private data class ManagedDownloadAttemptDisk(
    val managedDownloadId: String? = null,
    val request: RequestDisk? = null,
    val presentation: PresentationDisk? = null,
    val partialPath: String? = null,
    val phase: String? = null,
    val resolvedQuality: String? = null,
    val providerRenditionHash: String? = null,
    val containerFamily: String? = null,
    val extension: String? = null,
    val expectedFileSize: Long? = null,
    val partial: PartialDisk? = null,
    val mediaStoreAssetKey: AssetKeyDisk? = null,
    val updatedAtEpochMillis: Long? = null,
    val failureDetail: String? = null,
    val accountNamespace: String? = null,
)

private data class CompletedDownloadDisk(
    val managedDownloadId: String? = null,
    val request: RequestDisk? = null,
    val resolvedQuality: String? = null,
    val providerRenditionHash: String? = null,
    val containerFamily: String? = null,
    val extension: String? = null,
    val mimeType: String? = null,
    val mediaStoreAssetKey: AssetKeyDisk? = null,
    val byteSize: Long? = null,
    val completedAtEpochMillis: Long? = null,
    val presentation: PresentationDisk? = null,
    val availability: String? = null,
)

private fun requestToDisk(request: DownloadRequestIdentity) = RequestDisk(
    identityKind = when {
        request.nativeCloud != null -> "ProviderNativeCloud"
        request.nativeAlbum != null -> "ProviderNativeAlbum"
        else -> "CanonicalSong"
    },
    backend = (request.backendProvenance as? KugouBackendProvenance.Known)?.backend?.name,
    albumId = request.nativeAlbum?.albumId,
    albumAudioId = request.nativeAlbum?.albumAudioId,
    audioId = request.nativeAlbum?.audioId,
    provider = request.songRef?.provider?.name,
    entityKind = request.songRef?.entityKind?.name,
    nativeId = request.songRef?.nativeId,
    requestedQuality = request.requestedQuality.name,
    providerContentKey = request.providerContentKey,
    canonicalBaseContentKey = request.canonicalBaseContentKey,
    cloudAccountProvider = request.nativeCloud?.accountIdentity?.provider?.name,
    cloudNativeUserId = request.nativeCloud?.accountIdentity?.nativeUserId,
    cloudSessionNamespace = request.nativeCloud?.sessionGeneration?.namespace?.storageToken,
    cloudSessionGeneration = request.nativeCloud?.sessionGeneration?.value,
    cloudRuntimeIncarnation = request.nativeCloud?.sessionGeneration?.runtimeIncarnation?.value,
    cloudKvId = request.nativeCloud?.providerKvId,
    cloudProviderHash = request.nativeCloud?.normalizedProviderHash,
    cloudFileName = request.nativeCloud?.fileName,
    cloudExpectedFileSize = request.nativeCloud?.expectedFileSize,
    cloudAudioId = request.nativeCloud?.audioId,
    cloudAlbumAudioId = request.nativeCloud?.albumAudioId,
    cloudDurationMs = request.nativeCloud?.durationMs,
    cloudBitrate = request.nativeCloud?.bitrate,
)

private fun requestFromDisk(disk: RequestDisk): DownloadRequestIdentity {
    if (disk.identityKind == "ProviderNativeCloud") {
        val backend = enumValue<KugouBackend>(requireField(disk.backend, "request.backend"), "request.backend")
        val namespace = KugouSessionNamespace.fromStorageToken(
            requireField(disk.cloudSessionNamespace, "request.cloudSessionNamespace"),
        ) ?: throw ManagedDownloadStorageException("Unknown request.cloudSessionNamespace")
        val native = com.wenking.samoyedmusic.feature.download.ProviderNativeCloudDownloadIdentity(
            backend = backend,
            accountIdentity = AccountIdentity(
                provider = enumValue<AccountProvider>(
                    requireField(disk.cloudAccountProvider, "request.cloudAccountProvider"),
                    "request.cloudAccountProvider",
                ),
                nativeUserId = requireField(disk.cloudNativeUserId, "request.cloudNativeUserId"),
            ),
            sessionGeneration = SessionGeneration(
                value = requireField(disk.cloudSessionGeneration, "request.cloudSessionGeneration"),
                namespace = namespace,
                runtimeIncarnation = RuntimeSessionIncarnation(
                    requireField(disk.cloudRuntimeIncarnation, "request.cloudRuntimeIncarnation"),
                ),
            ),
            providerKvId = requireField(disk.cloudKvId, "request.cloudKvId"),
            providerHash = requireField(disk.cloudProviderHash, "request.cloudProviderHash"),
            fileName = disk.cloudFileName,
            expectedFileSize = disk.cloudExpectedFileSize,
            audioId = disk.cloudAudioId,
            albumAudioId = disk.cloudAlbumAudioId,
            durationMs = disk.cloudDurationMs,
            bitrate = disk.cloudBitrate,
        )
        require(disk.provider == null && disk.entityKind == null && disk.nativeId == null)
        return DownloadRequestIdentity(
            songRef = null,
            requestedQuality = enumValue<AudioQuality>(
                requireField(disk.requestedQuality, "request.requestedQuality"),
                "request.requestedQuality",
            ),
            providerContentKey = requireField(disk.providerContentKey, "request.providerContentKey"),
            nativeCloud = native,
            backendProvenance = KugouBackendProvenance.Known(backend),
            canonicalBaseContentKey = disk.canonicalBaseContentKey,
        )
    }
    if (disk.identityKind == "ProviderNativeAlbum") {
        require(disk.backend == "LITE" && disk.provider == null && disk.entityKind == null && disk.nativeId == null)
        return DownloadRequestIdentity(
            songRef = null,
            requestedQuality = enumValue<AudioQuality>(requireField(disk.requestedQuality, "request.requestedQuality"), "request.requestedQuality"),
            providerContentKey = requireField(disk.providerContentKey, "request.providerContentKey"),
            nativeAlbum = com.wenking.samoyedmusic.feature.download.ProviderNativeAlbumDownloadIdentity(
                disk.albumId,
                requireField(disk.albumAudioId, "request.albumAudioId"),
                disk.audioId,
            ),
            backendProvenance = KugouBackendProvenance.Known(KugouBackend.LITE),
            canonicalBaseContentKey = disk.canonicalBaseContentKey,
        )
    }
    require(disk.identityKind == null || disk.identityKind == "CanonicalSong")
    require(disk.albumId == null && disk.albumAudioId == null && disk.audioId == null)
    val backendProvenance = when (val backend = disk.backend) {
        null -> KugouBackendProvenance.UnknownLegacy
        else -> KugouBackendProvenance.Known(
            enumValue<KugouBackend>(backend, "request.backend"),
        )
    }
    val ref = RemoteCatalogRef(
        provider = enumValue<RemoteCatalogProvider>(requireField(disk.provider, "request.provider"), "request.provider"),
        entityKind = enumValue<RemoteCatalogEntityKind>(requireField(disk.entityKind, "request.entityKind"), "request.entityKind"),
        nativeId = requireField(disk.nativeId, "request.nativeId"),
    )
    return DownloadRequestIdentity(
        songRef = ref,
        requestedQuality = enumValue<AudioQuality>(requireField(disk.requestedQuality, "request.requestedQuality"), "request.requestedQuality"),
        providerContentKey = requireField(disk.providerContentKey, "request.providerContentKey"),
        backendProvenance = backendProvenance,
        canonicalBaseContentKey = disk.canonicalBaseContentKey,
    )
}

private fun presentationToDisk(value: ManagedDownloadPresentationMetadata) = PresentationDisk(
    title = value.title,
    artist = value.artist,
    album = value.album,
    artworkUrl = value.artworkUrl,
    durationMs = value.durationMs,
)

private fun presentationFromDisk(disk: PresentationDisk) = ManagedDownloadPresentationMetadata(
    title = requireField(disk.title, "presentation.title"),
    artist = requireField(disk.artist, "presentation.artist"),
    album = disk.album,
    artworkUrl = disk.artworkUrl,
    durationMs = disk.durationMs,
)

private fun partialToDisk(value: DownloadPartialDescriptor) = PartialDisk(
    providerRenditionHash = value.providerRenditionHash,
    requestedQuality = value.requestedQuality.name,
    resolvedQuality = value.resolvedQuality.name,
    containerFamily = value.containerFamily.name,
    extension = value.extension,
    expectedFileSize = value.expectedFileSize,
    bytesStored = value.bytesStored,
)

private fun partialFromDisk(disk: PartialDisk, request: DownloadRequestIdentity) = DownloadPartialDescriptor(
    requestIdentity = request,
    providerRenditionHash = requireField(disk.providerRenditionHash, "partial.providerRenditionHash"),
    requestedQuality = enumValue<AudioQuality>(requireField(disk.requestedQuality, "partial.requestedQuality"), "partial.requestedQuality"),
    resolvedQuality = enumValue<AudioQuality>(requireField(disk.resolvedQuality, "partial.resolvedQuality"), "partial.resolvedQuality"),
    containerFamily = enumValue<DownloadContainerFamily>(requireField(disk.containerFamily, "partial.containerFamily"), "partial.containerFamily"),
    extension = requireField(disk.extension, "partial.extension"),
    expectedFileSize = disk.expectedFileSize,
    bytesStored = requireField(disk.bytesStored, "partial.bytesStored"),
)

private fun assetKeyToDisk(value: MediaStoreAssetKey) = AssetKeyDisk(value.volumeName, value.mediaStoreId)

private fun assetKeyFromDisk(disk: AssetKeyDisk) = MediaStoreAssetKey(
    volumeName = requireField(disk.volumeName, "assetKey.volumeName"),
    mediaStoreId = requireField(disk.mediaStoreId, "assetKey.mediaStoreId"),
)

private fun attemptToDisk(value: ManagedDownloadAttempt) = ManagedDownloadAttemptDisk(
    managedDownloadId = value.managedDownloadId,
    request = requestToDisk(value.requestIdentity),
    presentation = presentationToDisk(value.presentation),
    partialPath = value.partialPath,
    phase = value.phase.name,
    resolvedQuality = value.resolvedQuality?.name,
    providerRenditionHash = value.providerRenditionHash,
    containerFamily = value.containerFamily?.name,
    extension = value.extension,
    expectedFileSize = value.expectedFileSize,
    partial = value.partialDescriptor?.let(::partialToDisk),
    mediaStoreAssetKey = value.mediaStoreAssetKey?.let(::assetKeyToDisk),
    updatedAtEpochMillis = value.updatedAtEpochMillis,
    failureDetail = value.failureDetail,
    accountNamespace = value.accountNamespace,
)

private fun attemptFromDisk(disk: ManagedDownloadAttemptDisk): ManagedDownloadAttempt {
    val request = requestFromDisk(requireField(disk.request, "attempt.request"))
    return ManagedDownloadAttempt(
        managedDownloadId = requireField(disk.managedDownloadId, "attempt.managedDownloadId"),
        requestIdentity = request,
        presentation = presentationFromDisk(requireField(disk.presentation, "attempt.presentation")),
        partialPath = requireField(disk.partialPath, "attempt.partialPath"),
        phase = enumValue<ManagedDownloadAttemptPhase>(requireField(disk.phase, "attempt.phase"), "attempt.phase"),
        resolvedQuality = disk.resolvedQuality?.let { enumValue<AudioQuality>(it, "attempt.resolvedQuality") },
        providerRenditionHash = disk.providerRenditionHash,
        containerFamily = disk.containerFamily?.let { enumValue<DownloadContainerFamily>(it, "attempt.containerFamily") },
        extension = disk.extension,
        expectedFileSize = disk.expectedFileSize,
        partialDescriptor = disk.partial?.let { partialFromDisk(it, request) },
        mediaStoreAssetKey = disk.mediaStoreAssetKey?.let(::assetKeyFromDisk),
        updatedAtEpochMillis = requireField(disk.updatedAtEpochMillis, "attempt.updatedAtEpochMillis"),
        failureDetail = disk.failureDetail,
        accountNamespace = disk.accountNamespace,
    )
}

private fun completedToDisk(value: CompletedDownload) = CompletedDownloadDisk(
    managedDownloadId = value.managedDownloadId,
    request = requestToDisk(value.requestIdentity),
    resolvedQuality = value.resolvedQuality.name,
    providerRenditionHash = value.providerRenditionHash,
    containerFamily = value.containerFamily.name,
    extension = value.extension,
    mimeType = value.mimeType,
    mediaStoreAssetKey = assetKeyToDisk(value.mediaStoreAssetKey),
    byteSize = value.byteSize,
    completedAtEpochMillis = value.completedAtEpochMillis,
    presentation = presentationToDisk(value.presentation),
    availability = value.availability.name,
)

private fun completedFromDisk(disk: CompletedDownloadDisk): CompletedDownload {
    val request = requestFromDisk(requireField(disk.request, "completed.request"))
    return CompletedDownload(
        managedDownloadId = requireField(disk.managedDownloadId, "completed.managedDownloadId"),
        requestIdentity = request,
        songRef = request.songRef,
        requestedQuality = request.requestedQuality,
        resolvedQuality = enumValue<AudioQuality>(requireField(disk.resolvedQuality, "completed.resolvedQuality"), "completed.resolvedQuality"),
        providerRenditionHash = requireField(disk.providerRenditionHash, "completed.providerRenditionHash"),
        containerFamily = enumValue<DownloadContainerFamily>(requireField(disk.containerFamily, "completed.containerFamily"), "completed.containerFamily"),
        extension = requireField(disk.extension, "completed.extension"),
        mimeType = requireField(disk.mimeType, "completed.mimeType"),
        mediaStoreAssetKey = assetKeyFromDisk(requireField(disk.mediaStoreAssetKey, "completed.mediaStoreAssetKey")),
        byteSize = requireField(disk.byteSize, "completed.byteSize"),
        completedAtEpochMillis = requireField(disk.completedAtEpochMillis, "completed.completedAtEpochMillis"),
        presentation = presentationFromDisk(requireField(disk.presentation, "completed.presentation")),
        availability = enumValue<ManagedDownloadAvailability>(requireField(disk.availability, "completed.availability"), "completed.availability"),
    )
}

private fun <K, V> List<V>.associateUniqueBy(keySelector: (V) -> K): Map<K, V> {
    val result = linkedMapOf<K, V>()
    forEach { value ->
        val key = keySelector(value)
        if (result.put(key, value) != null) {
            throw ManagedDownloadStorageException("Duplicate managed download identity: $key")
        }
    }
    return result
}

private fun <T> requireField(value: T?, field: String): T =
    value ?: throw ManagedDownloadStorageException("$field is missing")

private inline fun <reified T : Enum<T>> enumValue(value: String, field: String): T =
    enumValues<T>().firstOrNull { it.name == value }
        ?: throw ManagedDownloadStorageException("Unknown $field value: $value")
