package com.wenking.samoyedmusic.feature.video.download

import com.wenking.samoyedmusic.core.model.VideoRendition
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

    suspend fun execute(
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

        current = current.copy(
            phase = VideoDownloadAttemptPhase.Resolving,
            updatedAtEpochMillis = nowEpochMillis,
            failureDetail = null,
        )
        repository.putAttempt(current)

        when (val resolution = transferRuntime.resolveDescriptor(rendition)) {
            is VideoDownloadResolvedDescriptorResult.SourceFailure -> {
                repository.putAttempt(
                    current.copy(
                        phase = VideoDownloadAttemptPhase.FailedSource,
                        updatedAtEpochMillis = nowEpochMillis,
                        failureDetail = resolution.failure.toDurableDetail(),
                    ),
                )
                return VideoDownloadTransferAttemptResult.SourceFailure(resolution.failure)
            }
            is VideoDownloadResolvedDescriptorResult.InvalidResolvedSource -> {
                repository.putAttempt(
                    current.copy(
                        phase = VideoDownloadAttemptPhase.FailedSource,
                        updatedAtEpochMillis = nowEpochMillis,
                        failureDetail = resolution.detail,
                    ),
                )
                return VideoDownloadTransferAttemptResult.InvalidResolvedSource(resolution.detail)
            }
            is VideoDownloadResolvedDescriptorResult.Success -> {
                val source = resolution.source
                if (source.identity != current.identity) {
                    val oldPartial = File(current.partialPath)
                    val hasOwnedBytes = current.partial != null || partialStore.length(oldPartial) > 0L
                    if (hasOwnedBytes && !partialStore.delete(oldPartial)) {
                        val cleanup = current.copy(
                            phase = VideoDownloadAttemptPhase.CleanupRequired,
                            updatedAtEpochMillis = nowEpochMillis,
                            failureDetail = "Unable to discard partial after resolved Video rendition identity changed.",
                        )
                        repository.putAttempt(cleanup)
                        return VideoDownloadTransferAttemptResult.InvalidResolvedSource(cleanup.failureDetail!!)
                    }
                    val migrated = current.copy(
                        managedVideoDownloadId = source.identity.managedVideoDownloadId,
                        identity = source.identity,
                        partialPath = storageLayout.partialFile(source.identity.managedVideoDownloadId).absolutePath,
                        phase = VideoDownloadAttemptPhase.TransferInProgress,
                        partial = null,
                        updatedAtEpochMillis = nowEpochMillis,
                        failureDetail = null,
                    )
                    repository.replaceAttempt(current.managedVideoDownloadId, migrated)
                    current = migrated
                } else {
                    current = current.copy(
                        phase = VideoDownloadAttemptPhase.TransferInProgress,
                        updatedAtEpochMillis = nowEpochMillis,
                        failureDetail = null,
                    )
                    repository.putAttempt(current)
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
            return current.copy(
                phase = phase,
                updatedAtEpochMillis = nowEpochMillis,
                failureDetail = null,
            ).also(repository::putAttempt)
        }

        if (!partialStore.exists(file)) {
            return current.copy(
                phase = VideoDownloadAttemptPhase.FailedTransfer,
                partial = null,
                updatedAtEpochMillis = nowEpochMillis,
                failureDetail = "Verified Video partial is missing.",
            ).also(repository::putAttempt)
        }
        val actual = partialStore.length(file)
        if (actual < recorded.bytesStored) {
            if (!partialStore.delete(file)) {
                return persistCleanupRequired(
                    current.copy(partial = null),
                    nowEpochMillis,
                    "Video partial is shorter than durable verified bytes and could not be discarded.",
                )
            }
            return current.copy(
                phase = VideoDownloadAttemptPhase.FailedTransfer,
                partial = null,
                updatedAtEpochMillis = nowEpochMillis,
                failureDetail = "Video partial is shorter than durable verified bytes.",
            ).also(repository::putAttempt)
        }
        if (actual > recorded.bytesStored && !partialStore.truncate(file, recorded.bytesStored)) {
            return persistCleanupRequired(
                current,
                nowEpochMillis,
                "Unable to truncate unverified Video partial bytes beyond durable checkpoint.",
            )
        }
        if (current.phase in STALE_ACTIVE_PHASES) {
            return current.copy(
                phase = VideoDownloadAttemptPhase.Paused,
                updatedAtEpochMillis = nowEpochMillis,
                failureDetail = null,
            ).also(repository::putAttempt)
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
                    repository.putAttempt(
                        current.copy(
                            phase = VideoDownloadAttemptPhase.FailedTransfer,
                            partial = checkpoint,
                            updatedAtEpochMillis = nowEpochMillis,
                            failureDetail = "BytesComplete did not match durable/physical Video completion evidence.",
                        ),
                    )
                    return VideoDownloadTransferAttemptResult.Transfer(failed)
                }
                repository.putAttempt(
                    current.copy(
                        phase = VideoDownloadAttemptPhase.TransferBytesComplete,
                        partial = checkpoint,
                        updatedAtEpochMillis = nowEpochMillis,
                        failureDetail = null,
                    ),
                )
            }
            is VideoDownloadTransferResult.AwaitingValidation -> repository.putAttempt(
                current.copy(
                    phase = VideoDownloadAttemptPhase.TransferInProgress,
                    partial = result.state.partial,
                    updatedAtEpochMillis = nowEpochMillis,
                    failureDetail = null,
                ),
            )
            is VideoDownloadTransferResult.Paused -> repository.putAttempt(
                current.copy(
                    phase = VideoDownloadAttemptPhase.Paused,
                    partial = result.state.partial,
                    updatedAtEpochMillis = nowEpochMillis,
                    failureDetail = null,
                ),
            )
            is VideoDownloadTransferResult.Cancelled -> {
                if (partialStore.delete(partialFile)) {
                    repository.removeAttempt(current.managedVideoDownloadId)
                } else {
                    val cleanup = current.copy(
                        phase = VideoDownloadAttemptPhase.CleanupRequired,
                        partial = result.state.partial ?: current.partial,
                        updatedAtEpochMillis = nowEpochMillis,
                        failureDetail = "Unable to delete cancelled Video partial.",
                    )
                    repository.putAttempt(cleanup)
                    return VideoDownloadTransferAttemptResult.Transfer(
                        VideoDownloadTransferResult.Failed(
                            result.state,
                            VideoDownloadTransferFailure.Io(cleanup.failureDetail),
                        ),
                    )
                }
            }
            is VideoDownloadTransferResult.Failed -> repository.putAttempt(
                current.copy(
                    phase = VideoDownloadAttemptPhase.FailedTransfer,
                    partial = result.state.partial,
                    updatedAtEpochMillis = nowEpochMillis,
                    failureDetail = result.failure.toString(),
                ),
            )
        }
        return VideoDownloadTransferAttemptResult.Transfer(result)
    }

    private fun persistCleanupRequired(
        current: VideoDownloadAttempt,
        nowEpochMillis: Long,
        detail: String,
    ): VideoDownloadAttempt = current.copy(
        phase = VideoDownloadAttemptPhase.CleanupRequired,
        updatedAtEpochMillis = nowEpochMillis,
        failureDetail = detail,
    ).also(repository::putAttempt)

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
