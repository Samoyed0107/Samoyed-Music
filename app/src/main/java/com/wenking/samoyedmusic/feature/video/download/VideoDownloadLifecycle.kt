package com.wenking.samoyedmusic.feature.video.download

import com.wenking.samoyedmusic.core.model.VideoRendition
import com.wenking.samoyedmusic.core.remote.RemoteDataError
import com.wenking.samoyedmusic.core.remote.KugouBackend
import com.wenking.samoyedmusic.core.transfer.ByteTransferCommand
import com.wenking.samoyedmusic.core.transfer.ByteTransferControl
import com.wenking.samoyedmusic.feature.video.VideoSourceRepository
import com.wenking.samoyedmusic.feature.video.VideoSourceResolutionFailure
import java.io.File
import java.io.RandomAccessFile
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

interface VideoDownloadPartialStore {
    fun exists(file: File): Boolean
    fun length(file: File): Long
    fun delete(file: File): Boolean
    fun truncate(file: File, length: Long): Boolean
    fun copy(source: File, destination: File): Boolean
}

object SystemVideoDownloadPartialStore : VideoDownloadPartialStore {
    override fun exists(file: File): Boolean = try {
        file.exists()
    } catch (_: SecurityException) {
        false
    }

    override fun length(file: File): Long = try {
        if (file.exists()) file.length() else 0L
    } catch (_: SecurityException) {
        0L
    }

    override fun delete(file: File): Boolean = try {
        (!file.exists() || file.delete()) && !file.exists()
    } catch (_: SecurityException) {
        false
    }

    override fun truncate(file: File, length: Long): Boolean = try {
        require(length >= 0L)
        RandomAccessFile(file, "rw").use { it.setLength(length) }
        file.length() == length
    } catch (_: Exception) {
        false
    }

    override fun copy(source: File, destination: File): Boolean {
        var createdDestination = false
        return try {
            destination.parentFile?.let { parent ->
                if (!parent.exists() && !parent.mkdirs() && !parent.exists()) return false
            }
            if (!destination.createNewFile()) return false
            createdDestination = true
            source.inputStream().use { input ->
                destination.outputStream().use { output -> input.copyTo(output) }
            }
            val verified = destination.exists() && destination.length() == source.length()
            if (!verified) {
                destination.delete()
            }
            verified
        } catch (_: Exception) {
            if (createdDestination) runCatching { destination.delete() }
            false
        }
    }
}

sealed interface VideoDownloadCancellationResult {
    data object Cancelled : VideoDownloadCancellationResult
    data object NotFound : VideoDownloadCancellationResult
    data class CleanupRequired(val attempt: VideoDownloadAttempt) : VideoDownloadCancellationResult
}

/** Feature/storage-local durable lifecycle owner. No UI/root/runtime authority lives here. */
class VideoDownloadLifecycleCoordinator(
    private val repository: VideoDownloadRepository,
    private val storageLayout: VideoDownloadStorageLayout,
    sourceRepository: VideoSourceRepository,
    transferEngine: VideoDownloadTransferEngine,
    private val partialStore: VideoDownloadPartialStore = SystemVideoDownloadPartialStore,
    private val monotonicMillis: () -> Long = { System.nanoTime() / 1_000_000L },
    private val checkpointDispatcher: CoroutineDispatcher = Dispatchers.IO,
) {
    private val transferRuntime = VideoDownloadTransferRuntime(sourceRepository, transferEngine)

    fun admit(
        rendition: VideoRendition,
        presentation: VideoDownloadPresentation,
        nowEpochMillis: Long,
    ): VideoDownloadAttempt {
        val identity = VideoDownloadIdentity.from(rendition, rendition.filesize)
        val attempt = VideoDownloadAttempt(
            operationId = VideoDownloadOperationId.new(),
            managedVideoDownloadId = identity.managedVideoDownloadId,
            identity = identity,
            presentation = presentation,
            partialPath = storageLayout.partialFile(identity.managedVideoDownloadId).absolutePath,
            phase = VideoDownloadAttemptPhase.Ready,
            updatedAtEpochMillis = nowEpochMillis,
        )
        repository.putAttempt(attempt)
        return attempt
    }

    internal suspend fun execute(
        managedVideoDownloadId: String,
        rendition: VideoRendition,
        nowEpochMillis: Long,
        command: () -> ByteTransferCommand = { ByteTransferCommand.Continue },
        onProgress: (VideoDownloadTransferState) -> Unit = {},
        control: ByteTransferControl = ByteTransferControl(),
    ): VideoDownloadTransferAttemptResult {
        var current = reconcile(managedVideoDownloadId, nowEpochMillis)
            ?: return VideoDownloadTransferAttemptResult.InvalidResolvedSource("Unknown managed Video Download attempt.")
        if (current.phase == VideoDownloadAttemptPhase.CleanupRequired) {
            return VideoDownloadTransferAttemptResult.InvalidResolvedSource(
                "Managed Video Download requires cleanup before retry.",
            )
        }
        if (current.ownedMediaStoreAsset != null) {
            return VideoDownloadTransferAttemptResult.InvalidResolvedSource(
                "Managed Video Download owns a MediaStore asset that must be reconciled before transfer retry.",
            )
        }
        if (current.phase != VideoDownloadAttemptPhase.Ready) {
            return VideoDownloadTransferAttemptResult.InvalidResolvedSource(
                "Managed Video Download phase ${current.phase} is not transfer-executable; use phase-aware execution authority.",
            )
        }

        val resolving = current.copy(
            phase = VideoDownloadAttemptPhase.Resolving,
            updatedAtEpochMillis = nowEpochMillis,
            failureDetail = null,
        )
        if (!repository.replaceAttemptIfCurrent(current, resolving)) {
            return VideoDownloadTransferAttemptResult.Superseded
        }
        current = resolving

        when (val resolution = transferRuntime.resolveDescriptor(rendition)) {
            is VideoDownloadResolvedDescriptorResult.SourceFailure -> {
                val retryable = resolution.failure.isRetryableExecutionFailure()
                val next = current.copy(
                    phase = if (retryable) VideoDownloadAttemptPhase.Ready else VideoDownloadAttemptPhase.FailedSource,
                    updatedAtEpochMillis = nowEpochMillis,
                    failureDetail = resolution.failure.toDurableDetail(),
                )
                if (!repository.replaceAttemptIfCurrent(current, next)) {
                    return VideoDownloadTransferAttemptResult.Superseded
                }
                return VideoDownloadTransferAttemptResult.SourceFailure(resolution.failure)
            }
            is VideoDownloadResolvedDescriptorResult.InvalidResolvedSource -> {
                val next = current.copy(
                    phase = VideoDownloadAttemptPhase.FailedSource,
                    updatedAtEpochMillis = nowEpochMillis,
                    failureDetail = resolution.detail,
                )
                if (!repository.replaceAttemptIfCurrent(current, next)) {
                    return VideoDownloadTransferAttemptResult.Superseded
                }
                return VideoDownloadTransferAttemptResult.InvalidResolvedSource(resolution.detail)
            }
            is VideoDownloadResolvedDescriptorResult.Success -> {
                val source = resolution.source
                if (source.identity != current.identity) {
                    val oldPartial = File(current.partialPath)
                    val newPartial = storageLayout.partialFile(source.identity.managedVideoDownloadId)
                    val checkpoint = current.partial
                    var preparedTargetBytes = false
                    val migratedCheckpoint = checkpoint?.takeIf { saved ->
                        partialStore.exists(oldPartial) &&
                            partialStore.length(oldPartial) == saved.bytesStored &&
                            (source.expectedTotalBytes == null || saved.bytesStored <= source.expectedTotalBytes)
                    }?.let { saved ->
                        if (saved.bytesStored > 0L && !partialStore.copy(oldPartial, newPartial)) {
                            return VideoDownloadTransferAttemptResult.InvalidResolvedSource(
                                "Unable to prepare verified Video partial for managed identity rekey.",
                            )
                        }
                        preparedTargetBytes = saved.bytesStored > 0L
                        VideoDownloadPartialDescriptor(
                            identity = source.identity,
                            expectedTotalBytes = source.expectedTotalBytes,
                            bytesStored = saved.bytesStored,
                        )
                    }
                    val migrated = current.copy(
                        managedVideoDownloadId = source.identity.managedVideoDownloadId,
                        identity = source.identity,
                        partialPath = newPartial.absolutePath,
                        phase = VideoDownloadAttemptPhase.TransferInProgress,
                        partial = migratedCheckpoint,
                        updatedAtEpochMillis = nowEpochMillis,
                        failureDetail = null,
                    )
                    val replaced = try {
                        repository.replaceAttemptIfCurrent(current, migrated)
                    } catch (failure: Throwable) {
                        if (preparedTargetBytes) {
                            cleanupPreparedRekeyPartial(
                                current.operationId,
                                oldPartial,
                                newPartial,
                                requireNotNull(migratedCheckpoint),
                            )
                        }
                        throw failure
                    }
                    if (!replaced) {
                        if (preparedTargetBytes) {
                            cleanupPreparedRekeyPartial(
                                current.operationId,
                                oldPartial,
                                newPartial,
                                requireNotNull(migratedCheckpoint),
                            )
                        }
                        return VideoDownloadTransferAttemptResult.Superseded
                    }
                    if (newPartial.absolutePath != oldPartial.absolutePath) {
                        partialStore.delete(oldPartial)
                    }
                    current = migrated
                } else {
                    val transferring = current.copy(
                        phase = VideoDownloadAttemptPhase.TransferInProgress,
                        updatedAtEpochMillis = nowEpochMillis,
                        failureDetail = null,
                    )
                    if (!repository.replaceAttemptIfCurrent(current, transferring)) {
                        return VideoDownloadTransferAttemptResult.Superseded
                    }
                    current = transferring
                }

                val partialFile = File(current.partialPath)
                return coroutineScope {
                    val checkpointLock = Any()
                    var lastCheckpointMillis: Long? = null
                    var pendingProgress: VideoDownloadTransferState? = null
                    var delayedCheckpointJob: Job? = null
                    var terminalSettlementStarted = false

                    fun flushPendingCheckpoint(now: Long): Boolean {
                        val candidate = pendingProgress ?: return false
                        if (!checkpointTransferProgress(current, partialFile, candidate, nowEpochMillis)) return false
                        lastCheckpointMillis = now
                        val checkpointBytes = candidate.partial?.bytesStored ?: -1L
                        if ((pendingProgress?.partial?.bytesStored ?: -1L) <= checkpointBytes) {
                            pendingProgress = null
                        }
                        return true
                    }

                    fun ensureDelayedCheckpoint(deadlineMillis: Long) {
                        if (delayedCheckpointJob?.isActive == true) return
                        delayedCheckpointJob = launch(checkpointDispatcher, start = CoroutineStart.UNDISPATCHED) {
                            while (true) {
                                val remainingMillis = synchronized(checkpointLock) {
                                    if (
                                        terminalSettlementStarted ||
                                        pendingProgress == null ||
                                        lastCheckpointMillis?.plus(PROGRESS_CHECKPOINT_INTERVAL_MS) != deadlineMillis
                                    ) {
                                        null
                                    } else {
                                        (deadlineMillis - monotonicMillis()).coerceAtLeast(0L)
                                    }
                                } ?: return@launch
                                if (remainingMillis > 0L) {
                                    delay(remainingMillis)
                                    continue
                                }
                                val flushedOrObsolete = synchronized(checkpointLock) {
                                    if (
                                        terminalSettlementStarted ||
                                        lastCheckpointMillis?.plus(PROGRESS_CHECKPOINT_INTERVAL_MS) != deadlineMillis
                                    ) {
                                        true
                                    } else {
                                        val now = monotonicMillis()
                                        if (now < deadlineMillis) {
                                            false
                                        } else {
                                            flushPendingCheckpoint(now)
                                            delayedCheckpointJob = null
                                            true
                                        }
                                    }
                                }
                                if (flushedOrObsolete) return@launch
                            }
                        }
                    }

                    try {
                        val result = transferRuntime.transferResolved(
                            source = source,
                            partialFile = partialFile,
                            recordedPartial = current.partial,
                            command = command,
                            onProgress = { state ->
                                synchronized(checkpointLock) {
                                    if (!terminalSettlementStarted) {
                                        val pendingBytes = pendingProgress?.partial?.bytesStored ?: -1L
                                        if (state.partial != null && state.partial.bytesStored > pendingBytes) {
                                            pendingProgress = state
                                        }
                                        val now = monotonicMillis()
                                        val previousCheckpointMillis = lastCheckpointMillis
                                        if (
                                            previousCheckpointMillis == null ||
                                            now - previousCheckpointMillis >= PROGRESS_CHECKPOINT_INTERVAL_MS
                                        ) {
                                            delayedCheckpointJob?.cancel()
                                            delayedCheckpointJob = null
                                            flushPendingCheckpoint(now)
                                        } else if (pendingProgress != null) {
                                            ensureDelayedCheckpoint(
                                                previousCheckpointMillis + PROGRESS_CHECKPOINT_INTERVAL_MS,
                                            )
                                        }
                                    }
                                }
                                onProgress(state)
                            },
                            control = control,
                        )
                        val pendingJob = synchronized(checkpointLock) {
                            terminalSettlementStarted = true
                            delayedCheckpointJob.also { delayedCheckpointJob = null }
                        }
                        pendingJob?.cancelAndJoin()
                        persistTransferResult(current, partialFile, result, nowEpochMillis)
                    } finally {
                        val orphanedJob = synchronized(checkpointLock) {
                            terminalSettlementStarted = true
                            delayedCheckpointJob.also { delayedCheckpointJob = null }
                        }
                        orphanedJob?.cancel()
                    }
                }
            }
        }
    }

    fun reconcile(managedVideoDownloadId: String, nowEpochMillis: Long): VideoDownloadAttempt? {
        val current = repository.getAttempt(managedVideoDownloadId) ?: return null
        if (current.phase in PUBLICATION_PHASES || current.phase == VideoDownloadAttemptPhase.CleanupRequired) {
            return current
        }
        val file = File(current.partialPath)
        val recorded = current.partial
        if (recorded == null) {
            if (partialStore.exists(file) && partialStore.length(file) > 0L && !partialStore.delete(file)) {
                return persistCleanupRequired(current, nowEpochMillis, "Unable to remove unverified Video partial bytes.")
            }
            val phase = if (current.phase in STALE_ACTIVE_PHASES) VideoDownloadAttemptPhase.Ready else current.phase
            if (phase == current.phase) return current
            return transitionIfCurrent(current, current.copy(
                phase = phase,
                updatedAtEpochMillis = nowEpochMillis,
                failureDetail = null,
            ))
        }

        if (!partialStore.exists(file)) {
            return transitionIfCurrent(current, current.copy(
                phase = VideoDownloadAttemptPhase.FailedTransfer,
                partial = null,
                updatedAtEpochMillis = nowEpochMillis,
                failureDetail = "Verified Video partial is missing.",
            ))
        }
        val actual = partialStore.length(file)
        if (actual < recorded.bytesStored) {
            if (!partialStore.delete(file)) {
                return transitionIfCurrent(
                    current,
                    current.copy(
                        phase = VideoDownloadAttemptPhase.CleanupRequired,
                        partial = null,
                        updatedAtEpochMillis = nowEpochMillis,
                        failureDetail = "Video partial is shorter than durable verified bytes and could not be discarded.",
                    ),
                ) ?: current
            }
            return transitionIfCurrent(current, current.copy(
                phase = VideoDownloadAttemptPhase.FailedTransfer,
                partial = null,
                updatedAtEpochMillis = nowEpochMillis,
                failureDetail = "Video partial is shorter than durable verified bytes.",
            ))
        }
        if (actual > recorded.bytesStored && !partialStore.truncate(file, recorded.bytesStored)) {
            return persistCleanupRequired(
                current,
                nowEpochMillis,
                "Unable to truncate unverified Video partial bytes beyond durable checkpoint.",
            )
        }
        if (current.phase in STALE_ACTIVE_PHASES) {
            return transitionIfCurrent(current, current.copy(
                phase = VideoDownloadAttemptPhase.Ready,
                updatedAtEpochMillis = nowEpochMillis,
                failureDetail = null,
            ))
        }
        return current
    }

    internal fun persistTransferResult(
        initial: VideoDownloadAttempt,
        partialFile: File,
        result: VideoDownloadTransferResult,
        nowEpochMillis: Long,
    ): VideoDownloadTransferAttemptResult {
        val current = when (val snapshot = repository.getOperationSnapshot(initial.operationId)) {
            is VideoDownloadOperationSnapshot.Active -> {
                if (result is VideoDownloadTransferResult.Cancelled &&
                    snapshot.attempt.phase == VideoDownloadAttemptPhase.CleanupRequired
                ) return settleConcurrentCancellation(initial.operationId, partialFile, result)
                snapshot.attempt.takeIf { attempt ->
                    attempt.managedVideoDownloadId == initial.managedVideoDownloadId &&
                        attempt.identity == initial.identity &&
                        attempt.partialPath == initial.partialPath &&
                        (attempt.phase == VideoDownloadAttemptPhase.TransferInProgress ||
                            (result is VideoDownloadTransferResult.Paused && attempt.phase == VideoDownloadAttemptPhase.Paused) ||
                            (result is VideoDownloadTransferResult.Cancelled && attempt.phase == VideoDownloadAttemptPhase.Paused))
                } ?: return VideoDownloadTransferAttemptResult.Superseded
            }
            is VideoDownloadOperationSnapshot.Completed -> return VideoDownloadTransferAttemptResult.Superseded
            VideoDownloadOperationSnapshot.Missing -> return if (result is VideoDownloadTransferResult.Cancelled) {
                settleConcurrentCancellation(initial.operationId, partialFile, result)
            } else {
                VideoDownloadTransferAttemptResult.Superseded
            }
        }
        val terminalPartial = result.state.partial
        val lateAuthoritativeTotal = result is VideoDownloadTransferResult.BytesComplete &&
            current.identity.expectedTotalBytes == null &&
            result.state.expectedBytes != null &&
            result.state.expectedBytes > 0L &&
            result.state.identity == current.identity.copy(expectedTotalBytes = result.state.expectedBytes)
        if (terminalPartial != null && !lateAuthoritativeTotal && !validTransferProgress(current, partialFile, result.state)) {
            return VideoDownloadTransferAttemptResult.Superseded
        }
        when (result) {
            is VideoDownloadTransferResult.BytesComplete -> {
                val state = result.state
                val expected = current.identity.expectedTotalBytes
                    ?: state.expectedBytes?.takeIf { lateAuthoritativeTotal && it > 0L }
                val checkpoint = state.partial
                val actual = runCatching { partialStore.length(partialFile) }.getOrNull()
                val valid = expected != null &&
                    expected > 0L &&
                    (state.identity == current.identity || lateAuthoritativeTotal) &&
                    state.expectedBytes == expected &&
                    state.bytesTransferred == expected &&
                    checkpoint != null &&
                    checkpoint.identity == state.identity &&
                    checkpoint.expectedTotalBytes == expected &&
                    checkpoint.bytesStored == expected &&
                    actual == expected
                if (!valid) {
                    val failed = VideoDownloadTransferResult.Failed(
                        state = state,
                        failure = VideoDownloadTransferFailure.SizeMismatch(
                            expected = expected ?: -1L,
                            actual = actual ?: state.bytesTransferred,
                        ),
                    )
                    val next = current.copy(
                        phase = VideoDownloadAttemptPhase.FailedTransfer,
                        partial = if (lateAuthoritativeTotal) current.partial else checkpoint,
                        updatedAtEpochMillis = nowEpochMillis,
                        failureDetail = "BytesComplete did not match durable/physical Video completion evidence.",
                    )
                    if (!repository.replaceAttemptIfCurrent(current, next)) {
                        return VideoDownloadTransferAttemptResult.Superseded
                    }
                    return VideoDownloadTransferAttemptResult.Transfer(failed)
                }
                if (lateAuthoritativeTotal) {
                    val targetIdentity = state.identity
                    val newPartial = storageLayout.partialFile(targetIdentity.managedVideoDownloadId)
                    var copiedToNewPartial = false
                    if (newPartial.absolutePath != partialFile.absolutePath) {
                        if (!partialStore.copy(partialFile, newPartial)) {
                            val next = current.copy(
                                phase = VideoDownloadAttemptPhase.FailedTransfer,
                                updatedAtEpochMillis = nowEpochMillis,
                                failureDetail = "Unable to rekey verified Video partial with Content-Length total.",
                            )
                            repository.replaceAttemptIfCurrent(current, next)
                            return VideoDownloadTransferAttemptResult.Superseded
                        }
                        copiedToNewPartial = true
                    }
                    val migrated = current.copy(
                        managedVideoDownloadId = targetIdentity.managedVideoDownloadId,
                        identity = targetIdentity,
                        partialPath = newPartial.absolutePath,
                        phase = VideoDownloadAttemptPhase.TransferBytesComplete,
                        partial = checkpoint,
                        updatedAtEpochMillis = nowEpochMillis,
                        failureDetail = null,
                    )
                    val replaced = try {
                        repository.replaceAttemptIfCurrent(current, migrated)
                    } catch (failure: Throwable) {
                        if (copiedToNewPartial) {
                            cleanupPreparedRekeyPartial(current.operationId, partialFile, newPartial, checkpoint!!)
                        }
                        throw failure
                    }
                    if (!replaced) {
                        if (copiedToNewPartial) {
                            cleanupPreparedRekeyPartial(current.operationId, partialFile, newPartial, checkpoint!!)
                        }
                        return VideoDownloadTransferAttemptResult.Superseded
                    }
                    if (newPartial.absolutePath != partialFile.absolutePath) {
                        partialStore.delete(partialFile)
                    }
                } else {
                    val next = current.copy(
                        phase = VideoDownloadAttemptPhase.TransferBytesComplete,
                        partial = checkpoint,
                        updatedAtEpochMillis = nowEpochMillis,
                        failureDetail = null,
                    )
                    if (!repository.replaceAttemptIfCurrent(current, next)) {
                        return VideoDownloadTransferAttemptResult.Superseded
                    }
                }
            }
            is VideoDownloadTransferResult.AwaitingValidation -> {
                val next = current.copy(
                    phase = VideoDownloadAttemptPhase.TransferInProgress,
                    partial = result.state.partial,
                    updatedAtEpochMillis = nowEpochMillis,
                    failureDetail = null,
                )
                if (!repository.replaceAttemptIfCurrent(current, next)) {
                    return VideoDownloadTransferAttemptResult.Superseded
                }
            }
            is VideoDownloadTransferResult.Paused -> {
                val bytes = terminalPartial?.bytesStored ?: 0L
                if (result.state.identity != current.identity ||
                    result.state.expectedBytes != current.identity.expectedTotalBytes ||
                    result.state.bytesTransferred != bytes ||
                    partialStore.length(partialFile) != bytes
                ) return VideoDownloadTransferAttemptResult.Superseded
                val next = current.copy(
                    phase = VideoDownloadAttemptPhase.Paused,
                    partial = result.state.partial,
                    updatedAtEpochMillis = nowEpochMillis,
                    failureDetail = null,
                )
                if (!repository.replaceAttemptIfCurrent(current, next)) {
                    return VideoDownloadTransferAttemptResult.Superseded
                }
            }
            is VideoDownloadTransferResult.Cancelled -> {
                val cleanup = current.copy(
                    phase = VideoDownloadAttemptPhase.CleanupRequired,
                    partial = result.state.partial ?: current.partial,
                    updatedAtEpochMillis = nowEpochMillis,
                    failureDetail = "Cancellation is removing the owned Video partial.",
                )
                if (!repository.replaceAttemptIfCurrent(current, cleanup)) {
                    return settleConcurrentCancellation(current.operationId, partialFile, result)
                }
                if (partialStore.delete(partialFile)) {
                    if (!repository.removeAttemptIfCurrent(cleanup)) {
                        return settleConcurrentCancellation(current.operationId, partialFile, result)
                    }
                } else {
                    val failedCleanup = cleanup.copy(
                        failureDetail = "Unable to delete cancelled Video partial.",
                    )
                    repository.replaceAttemptIfCurrent(cleanup, failedCleanup)
                    return VideoDownloadTransferAttemptResult.Superseded
                }
            }
            is VideoDownloadTransferResult.Failed -> {
                val next = current.copy(
                    phase = if (result.failure.isRetryableExecutionFailure()) {
                        VideoDownloadAttemptPhase.Ready
                    } else {
                        VideoDownloadAttemptPhase.FailedTransfer
                    },
                    partial = result.state.partial,
                    updatedAtEpochMillis = nowEpochMillis,
                    failureDetail = result.failure.toString().let { detail ->
                        if (current.identity.rendition.backend == KugouBackend.LITE) {
                            detail.replace(Regex("(?i)https?://\\S+"), "[source URL]")
                        } else detail
                    },
                )
                if (!repository.replaceAttemptIfCurrent(current, next)) {
                    return VideoDownloadTransferAttemptResult.Superseded
                }
            }
        }
        return VideoDownloadTransferAttemptResult.Transfer(result)
    }

    private fun checkpointTransferProgress(
        initial: VideoDownloadAttempt,
        partialFile: File,
        state: VideoDownloadTransferState,
        nowEpochMillis: Long,
    ): Boolean {
        val current = (repository.getOperationSnapshot(initial.operationId) as? VideoDownloadOperationSnapshot.Active)
            ?.attempt ?: return false
        if (current.phase != VideoDownloadAttemptPhase.TransferInProgress ||
            current.managedVideoDownloadId != initial.managedVideoDownloadId ||
            current.identity != initial.identity ||
            current.partialPath != initial.partialPath ||
            !validTransferProgress(current, partialFile, state)
        ) return false
        val partial = requireNotNull(state.partial)
        if (partial.bytesStored == (current.partial?.bytesStored ?: 0L)) return true
        return repository.replaceAttemptIfCurrent(current, current.copy(
            partial = partial,
            updatedAtEpochMillis = nowEpochMillis,
        ))
    }

    private fun validTransferProgress(
        current: VideoDownloadAttempt,
        partialFile: File,
        state: VideoDownloadTransferState,
    ): Boolean {
        val partial = state.partial ?: return false
        return state.identity == current.identity &&
            state.expectedBytes == current.identity.expectedTotalBytes &&
            state.bytesTransferred == partial.bytesStored &&
            partial.identity == current.identity &&
            partial.expectedTotalBytes == current.identity.expectedTotalBytes &&
            partial.bytesStored >= (current.partial?.bytesStored ?: 0L) &&
            partialStore.length(partialFile) >= partial.bytesStored
    }

    fun pause(managedVideoDownloadId: String, nowEpochMillis: Long): VideoDownloadAttempt? {
        val current = repository.getAttempt(managedVideoDownloadId) ?: return null
        if (
            current.phase == VideoDownloadAttemptPhase.Paused ||
            current.phase == VideoDownloadAttemptPhase.FailedSource ||
            current.phase == VideoDownloadAttemptPhase.FailedTransfer ||
            current.phase == VideoDownloadAttemptPhase.FailedPublish ||
            current.phase == VideoDownloadAttemptPhase.CleanupRequired
        ) {
            return current
        }
        return transitionIfCurrent(current, current.copy(
            phase = VideoDownloadAttemptPhase.Paused,
            updatedAtEpochMillis = nowEpochMillis,
            failureDetail = null,
        ))
    }

    /** Only the user-command path may authorize retrying a terminal failed Video download. */
    fun prepareExplicitLiteRetry(managedVideoDownloadId: String, nowEpochMillis: Long): VideoDownloadAttempt? {
        val current = repository.getAttempt(managedVideoDownloadId) ?: return null
        val explicitRetry = when (current.phase) {
            VideoDownloadAttemptPhase.FailedSource,
            VideoDownloadAttemptPhase.FailedTransfer ->
                current.ownedMediaStoreAsset == null && current.publicationIntent == null
            VideoDownloadAttemptPhase.FailedPublish -> true
            else -> false
        }
        if (!explicitRetry) return current
        // Paused is a durable, single-consumption resume authorization. Host redelivery of an
        // already consumed Resume sees Ready/Failed and can never mint another retry budget.
        return transitionIfCurrent(current, current.copy(
            phase = VideoDownloadAttemptPhase.Paused,
            updatedAtEpochMillis = nowEpochMillis,
        ))
    }

    fun resume(managedVideoDownloadId: String, nowEpochMillis: Long): VideoDownloadAttempt? {
        val current = repository.getAttempt(managedVideoDownloadId) ?: return null
        if (current.phase != VideoDownloadAttemptPhase.Paused) return current
        val resumedPhase = when {
            current.publishedAsset != null -> VideoDownloadAttemptPhase.PublishedAwaitingDurableCommit
            current.ownedMediaStoreAsset != null -> VideoDownloadAttemptPhase.MediaStorePending
            current.publicationIntent != null -> VideoDownloadAttemptPhase.PublishingIntent
            current.partial != null &&
                current.identity.expectedTotalBytes != null &&
                current.partial.bytesStored == current.identity.expectedTotalBytes &&
                partialStore.exists(File(current.partialPath)) &&
                partialStore.length(File(current.partialPath)) == current.identity.expectedTotalBytes ->
                VideoDownloadAttemptPhase.TransferBytesComplete
            else -> VideoDownloadAttemptPhase.Ready
        }
        return transitionIfCurrent(current, current.copy(
            phase = resumedPhase,
            sourceRefreshFailures = 0,
            updatedAtEpochMillis = nowEpochMillis,
            failureDetail = null,
        ))
    }

    fun cancel(managedVideoDownloadId: String, nowEpochMillis: Long): VideoDownloadCancellationResult {
        var current = repository.getAttempt(managedVideoDownloadId) ?: return VideoDownloadCancellationResult.NotFound
        while (true) {
            require(current.ownedMediaStoreAsset == null) {
                "Owned MediaStore publication must be reconciled before lifecycle cancellation."
            }
            val cleanup = current.copy(
                phase = VideoDownloadAttemptPhase.CleanupRequired,
                updatedAtEpochMillis = nowEpochMillis,
                failureDetail = "Cancellation is removing the owned Video partial.",
            )
            if (repository.replaceAttemptIfCurrent(current, cleanup)) {
                if (partialStore.delete(File(current.partialPath))) {
                    repository.removeAttemptIfCurrent(cleanup)
                    return VideoDownloadCancellationResult.Cancelled
                }
                val failedCleanup = cleanup.copy(
                    failureDetail = "Unable to delete cancelled Video partial.",
                )
                repository.replaceAttemptIfCurrent(cleanup, failedCleanup)
                return VideoDownloadCancellationResult.CleanupRequired(failedCleanup)
            }
            when (val snapshot = repository.getOperationSnapshot(current.operationId)) {
                VideoDownloadOperationSnapshot.Missing -> return VideoDownloadCancellationResult.Cancelled
                is VideoDownloadOperationSnapshot.Completed -> return VideoDownloadCancellationResult.NotFound
                is VideoDownloadOperationSnapshot.Active -> {
                    if (!isCompatibleCancellationProgressRefinement(current, snapshot.attempt)) {
                        return VideoDownloadCancellationResult.NotFound
                    }
                    current = snapshot.attempt
                }
            }
        }
    }

    private fun isCompatibleCancellationProgressRefinement(
        previous: VideoDownloadAttempt,
        current: VideoDownloadAttempt,
    ): Boolean {
        val checkpoint = current.partial ?: return false
        return previous.phase == VideoDownloadAttemptPhase.TransferInProgress &&
            current.phase == VideoDownloadAttemptPhase.TransferInProgress &&
            current.operationId == previous.operationId &&
            current.managedVideoDownloadId == previous.managedVideoDownloadId &&
            current.identity == previous.identity &&
            current.partialPath == previous.partialPath &&
            checkpoint.identity == previous.identity &&
            checkpoint.expectedTotalBytes == previous.identity.expectedTotalBytes &&
            checkpoint.bytesStored > (previous.partial?.bytesStored ?: 0L) &&
            current.copy(
                partial = previous.partial,
                updatedAtEpochMillis = previous.updatedAtEpochMillis,
            ) == previous
    }

    private fun persistCleanupRequired(
        current: VideoDownloadAttempt,
        nowEpochMillis: Long,
        detail: String,
    ): VideoDownloadAttempt = transitionIfCurrent(
        current,
        current.copy(
            phase = VideoDownloadAttemptPhase.CleanupRequired,
            updatedAtEpochMillis = nowEpochMillis,
            failureDetail = detail,
        ),
    ) ?: current

    private fun transitionIfCurrent(
        current: VideoDownloadAttempt,
        replacement: VideoDownloadAttempt,
    ): VideoDownloadAttempt? = if (repository.replaceAttemptIfCurrent(current, replacement)) {
        replacement
    } else {
        when (val snapshot = repository.getOperationSnapshot(current.operationId)) {
            is VideoDownloadOperationSnapshot.Active -> snapshot.attempt
            is VideoDownloadOperationSnapshot.Completed,
            VideoDownloadOperationSnapshot.Missing,
            -> null
        }
    }

    private fun cleanupPreparedRekeyPartial(
        operationId: VideoDownloadOperationId,
        oldPartial: File,
        preparedPartial: File,
        preparedCheckpoint: VideoDownloadPartialDescriptor,
    ) {
        if (preparedPartial.absolutePath == oldPartial.absolutePath) return
        val targetAcceptsPreparedBytes = when (val snapshot = repository.getOperationSnapshot(operationId)) {
            is VideoDownloadOperationSnapshot.Active ->
                File(snapshot.attempt.partialPath).absolutePath == preparedPartial.absolutePath &&
                    snapshot.attempt.partial == preparedCheckpoint
            is VideoDownloadOperationSnapshot.Completed -> false
            VideoDownloadOperationSnapshot.Missing -> false
        }
        if (!targetAcceptsPreparedBytes) partialStore.delete(preparedPartial)
    }

    private fun settleConcurrentCancellation(
        operationId: VideoDownloadOperationId,
        partialFile: File,
        result: VideoDownloadTransferResult.Cancelled,
    ): VideoDownloadTransferAttemptResult {
        while (true) {
            when (val snapshot = repository.getOperationSnapshot(operationId)) {
                VideoDownloadOperationSnapshot.Missing -> return VideoDownloadTransferAttemptResult.Transfer(result)
                is VideoDownloadOperationSnapshot.Completed -> return VideoDownloadTransferAttemptResult.Superseded
                is VideoDownloadOperationSnapshot.Active -> {
                    val cleanup = snapshot.attempt
                    if (cleanup.phase != VideoDownloadAttemptPhase.CleanupRequired ||
                        cleanup.identity != result.state.identity ||
                        File(cleanup.partialPath).absolutePath != partialFile.absolutePath
                    ) return VideoDownloadTransferAttemptResult.Superseded
                    if (!partialStore.delete(partialFile)) {
                        return VideoDownloadTransferAttemptResult.Superseded
                    }
                    if (repository.removeAttemptIfCurrent(cleanup)) {
                        return VideoDownloadTransferAttemptResult.Transfer(result)
                    }
                }
            }
        }
    }

    private companion object {
        const val PROGRESS_CHECKPOINT_INTERVAL_MS = 1_000L
        val STALE_ACTIVE_PHASES = setOf(
            VideoDownloadAttemptPhase.Resolving,
            VideoDownloadAttemptPhase.TransferInProgress,
        )
        val PUBLICATION_PHASES = setOf(
            VideoDownloadAttemptPhase.PublishingIntent,
            VideoDownloadAttemptPhase.MediaStorePending,
            VideoDownloadAttemptPhase.PublishedAwaitingDurableCommit,
        )
    }
}

private fun VideoSourceResolutionFailure.toDurableDetail(): String = when (this) {
    is VideoSourceResolutionFailure.Transport -> "Video source transport failure: $error"
    is VideoSourceResolutionFailure.SourceUnavailable ->
        "Video source unavailable: code=${providerCode ?: "unknown"}, message=${providerMessage.orEmpty()}"
    VideoSourceResolutionFailure.InvalidResponse -> "Video source response is invalid."
}

internal fun VideoSourceResolutionFailure.executionRetryPolicy(): VideoDownloadRetryPolicy? = when (this) {
    is VideoSourceResolutionFailure.Transport -> when (val remote = error) {
        RemoteDataError.Network -> VideoDownloadRetryPolicy(
            reason = VideoDownloadRetryReason.Network,
            scheduling = VideoDownloadRetryScheduling.ImmediateEligible,
        )
        RemoteDataError.Timeout -> VideoDownloadRetryPolicy(
            reason = VideoDownloadRetryReason.Timeout,
            scheduling = VideoDownloadRetryScheduling.ImmediateEligible,
        )
        RemoteDataError.RateLimited -> VideoDownloadRetryPolicy(
            reason = VideoDownloadRetryReason.RateLimited,
            scheduling = VideoDownloadRetryScheduling.DeferredBackoffRequired,
        )
        is RemoteDataError.ProviderFailure -> if (
            remote.code != null && remote.code in TRANSIENT_VIDEO_SERVER_STATUS_CODES
        ) {
            VideoDownloadRetryPolicy(
                reason = VideoDownloadRetryReason.TransientServerFailure,
                scheduling = VideoDownloadRetryScheduling.ImmediateEligible,
            )
        } else {
            null
        }
        RemoteDataError.AuthRequired,
        RemoteDataError.AccessDenied,
        RemoteDataError.NotFound,
        RemoteDataError.InvalidResponse,
        is RemoteDataError.Unknown,
        -> null
    }
    is VideoSourceResolutionFailure.SourceUnavailable,
    VideoSourceResolutionFailure.InvalidResponse,
    -> null
}

internal fun VideoSourceResolutionFailure.isRetryableExecutionFailure(): Boolean = executionRetryPolicy() != null

internal fun VideoDownloadTransferFailure.executionRetryPolicy(): VideoDownloadRetryPolicy? = when (this) {
    is VideoDownloadTransferFailure.Network -> VideoDownloadRetryPolicy(
        reason = VideoDownloadRetryReason.Network,
        scheduling = VideoDownloadRetryScheduling.ImmediateEligible,
    )
    is VideoDownloadTransferFailure.InvalidRange,
    is VideoDownloadTransferFailure.PrematureEof,
    is VideoDownloadTransferFailure.SizeMismatch,
    is VideoDownloadTransferFailure.Io,
    VideoDownloadTransferFailure.NoSourceCandidate,
    -> null
}

internal fun VideoDownloadTransferFailure.isRetryableExecutionFailure(): Boolean = executionRetryPolicy() != null

private val TRANSIENT_VIDEO_SERVER_STATUS_CODES = setOf(500, 502, 503, 504)
