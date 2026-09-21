package com.wenking.samoyedmusic.feature.video.download

import com.wenking.samoyedmusic.core.model.VideoRendition
import com.wenking.samoyedmusic.core.remote.RemoteDataError
import com.wenking.samoyedmusic.core.transfer.ByteTransferCommand
import com.wenking.samoyedmusic.core.transfer.ByteTransferControl
import com.wenking.samoyedmusic.feature.video.VideoSourceRepository
import com.wenking.samoyedmusic.feature.video.VideoSourceResolutionFailure
import java.io.File
import java.io.RandomAccessFile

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
                val result = transferRuntime.transferResolved(
                    source = source,
                    partialFile = partialFile,
                    recordedPartial = current.partial,
                    command = command,
                    onProgress = onProgress,
                    control = control,
                )
                return persistTransferResult(current, partialFile, result, nowEpochMillis)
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

    private fun persistTransferResult(
        current: VideoDownloadAttempt,
        partialFile: File,
        result: VideoDownloadTransferResult,
        nowEpochMillis: Long,
    ): VideoDownloadTransferAttemptResult {
        when (result) {
            is VideoDownloadTransferResult.BytesComplete -> {
                val state = result.state
                val expected = current.identity.expectedTotalBytes
                val checkpoint = state.partial
                val actual = runCatching { partialStore.length(partialFile) }.getOrNull()
                val valid = expected != null &&
                    expected > 0L &&
                    state.identity == current.identity &&
                    state.expectedBytes == expected &&
                    state.bytesTransferred == expected &&
                    checkpoint != null &&
                    checkpoint.identity == current.identity &&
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
                        partial = checkpoint,
                        updatedAtEpochMillis = nowEpochMillis,
                        failureDetail = "BytesComplete did not match durable/physical Video completion evidence.",
                    )
                    if (!repository.replaceAttemptIfCurrent(current, next)) {
                        return VideoDownloadTransferAttemptResult.Superseded
                    }
                    return VideoDownloadTransferAttemptResult.Transfer(failed)
                }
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
                        return VideoDownloadTransferAttemptResult.Superseded
                    }
                } else {
                    val failedCleanup = cleanup.copy(
                        failureDetail = "Unable to delete cancelled Video partial.",
                    )
                    repository.replaceAttemptIfCurrent(cleanup, failedCleanup)
                    return VideoDownloadTransferAttemptResult.Transfer(
                        VideoDownloadTransferResult.Failed(
                            result.state,
                            VideoDownloadTransferFailure.Io(failedCleanup.failureDetail),
                        ),
                    )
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
                    failureDetail = result.failure.toString(),
                )
                if (!repository.replaceAttemptIfCurrent(current, next)) {
                    return VideoDownloadTransferAttemptResult.Superseded
                }
            }
        }
        return VideoDownloadTransferAttemptResult.Transfer(result)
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
            updatedAtEpochMillis = nowEpochMillis,
            failureDetail = null,
        ))
    }

    fun cancel(managedVideoDownloadId: String, nowEpochMillis: Long): VideoDownloadCancellationResult {
        val current = repository.getAttempt(managedVideoDownloadId) ?: return VideoDownloadCancellationResult.NotFound
        require(current.ownedMediaStoreAsset == null) {
            "Owned MediaStore publication must be reconciled before lifecycle cancellation."
        }
        val partialFile = File(current.partialPath)
        val cleanup = current.copy(
            phase = VideoDownloadAttemptPhase.CleanupRequired,
            updatedAtEpochMillis = nowEpochMillis,
            failureDetail = "Cancellation is removing the owned Video partial.",
        )
        if (!repository.replaceAttemptIfCurrent(current, cleanup)) {
            return when (repository.getOperationSnapshot(current.operationId)) {
                VideoDownloadOperationSnapshot.Missing -> VideoDownloadCancellationResult.Cancelled
                is VideoDownloadOperationSnapshot.Completed -> VideoDownloadCancellationResult.NotFound
                is VideoDownloadOperationSnapshot.Active -> VideoDownloadCancellationResult.NotFound
            }
        }
        if (partialStore.delete(partialFile)) {
            repository.removeAttemptIfCurrent(cleanup)
            return VideoDownloadCancellationResult.Cancelled
        }
        val failedCleanup = cleanup.copy(
            failureDetail = "Unable to delete cancelled Video partial.",
        )
        repository.replaceAttemptIfCurrent(cleanup, failedCleanup)
        return VideoDownloadCancellationResult.CleanupRequired(failedCleanup)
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
        return when (val snapshot = repository.getOperationSnapshot(operationId)) {
            VideoDownloadOperationSnapshot.Missing -> VideoDownloadTransferAttemptResult.Transfer(result)
            is VideoDownloadOperationSnapshot.Completed -> VideoDownloadTransferAttemptResult.Superseded
            is VideoDownloadOperationSnapshot.Active -> {
                val cleanup = snapshot.attempt
                if (cleanup.phase != VideoDownloadAttemptPhase.CleanupRequired) {
                    return VideoDownloadTransferAttemptResult.Superseded
                }
                if (!partialStore.delete(partialFile)) {
                    return VideoDownloadTransferAttemptResult.Superseded
                }
                if (repository.removeAttemptIfCurrent(cleanup)) {
                    VideoDownloadTransferAttemptResult.Transfer(result)
                } else {
                    VideoDownloadTransferAttemptResult.Superseded
                }
            }
        }
    }

    private companion object {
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
