package com.wenking.samoyedmusic.feature.video.download

import com.wenking.samoyedmusic.core.remote.KugouBackend
import com.wenking.samoyedmusic.core.transfer.ByteTransferCommand
import com.wenking.samoyedmusic.core.transfer.ByteTransferControl
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

enum class VideoDownloadRetryReason {
    Network,
    Timeout,
    RateLimited,
    TransientServerFailure,
    AwaitingValidation,
    Recovery,
}

enum class VideoDownloadRetryScheduling {
    ImmediateEligible,
    DeferredBackoffRequired,
}

data class VideoDownloadRetryPolicy(
    val reason: VideoDownloadRetryReason,
    val scheduling: VideoDownloadRetryScheduling,
    val retryAfterMillis: Long? = null,
)

sealed interface VideoDownloadExecutionResult {
    data class Completed(val completed: CompletedVideoDownload) : VideoDownloadExecutionResult
    data class Retryable(
        val policy: VideoDownloadRetryPolicy,
        val detail: String? = null,
    ) : VideoDownloadExecutionResult
    data class TerminalFailure(val detail: String? = null) : VideoDownloadExecutionResult
    data object Cancelled : VideoDownloadExecutionResult
    data object RequiresExplicitResume : VideoDownloadExecutionResult
    data class CleanupRequired(val detail: String? = null) : VideoDownloadExecutionResult
}

internal class VideoDownloadOperationExecutionGateRegistry {
    internal class Lease internal constructor(
        internal val mutex: Mutex,
        private val releaseAction: () -> Unit,
    ) {
        private val released = AtomicBoolean(false)

        internal fun release() {
            check(released.compareAndSet(false, true)) { "Video Download execution gate lease was released twice." }
            releaseAction()
        }
    }

    private class Entry(
        val mutex: Mutex = Mutex(),
        var references: Int = 0,
    )

    private val entries = ConcurrentHashMap<VideoDownloadOperationId, Entry>()

    internal fun acquire(operationId: VideoDownloadOperationId): Lease {
        var acquired: Entry? = null
        entries.compute(operationId) { _, existing ->
            val entry = existing ?: Entry()
            check(entry.references >= 0)
            entry.references += 1
            acquired = entry
            entry
        }
        val entry = requireNotNull(acquired)
        return Lease(entry.mutex) { release(operationId, entry) }
    }

    internal fun retainedGateCount(): Int = entries.size

    private fun release(
        operationId: VideoDownloadOperationId,
        entry: Entry,
    ) {
        entries.compute(operationId) { _, current ->
            check(current === entry) {
                "Video Download execution gate identity changed while a holder/waiter still referenced it."
            }
            check(entry.references > 0)
            entry.references -= 1
            if (entry.references == 0) null else entry
        }
    }
}

private val sharedVideoDownloadExecutionGates = VideoDownloadOperationExecutionGateRegistry()

internal fun retainedVideoDownloadExecutionGateCountForTest(): Int =
    sharedVideoDownloadExecutionGates.retainedGateCount()

/**
 * Scheduler-independent execution authority for one stable logical Video Download operation.
 * Platform hosts provide execution opportunities only; durable phase ownership remains in the
 * repository/lifecycle/publication coordinators.
 */
class VideoDownloadExecutionController(
    private val repository: VideoDownloadRepository,
    private val lifecycleCoordinator: VideoDownloadLifecycleCoordinator,
    private val completionCoordinator: VideoDownloadCoordinator,
) {
    suspend fun execute(
        operationId: VideoDownloadOperationId,
        nowEpochMillis: Long,
        command: () -> ByteTransferCommand = { ByteTransferCommand.Continue },
        onProgress: (VideoDownloadTransferState) -> Unit = {},
        control: ByteTransferControl = ByteTransferControl(),
    ): VideoDownloadExecutionResult = withExecutionGate(operationId) {
        activeControls[operationId] = control
        try {
            boundLiteSourceRetry(operationId, executeUnlocked(operationId, nowEpochMillis, command, onProgress, control), nowEpochMillis)
        } finally {
            activeControls.remove(operationId, control)
        }
    }

    fun pause(
        operationId: VideoDownloadOperationId,
        nowEpochMillis: Long,
    ): VideoDownloadExecutionResult {
        activeControls[operationId]?.request(ByteTransferCommand.Pause)
        val current = when (val snapshot = repository.getOperationSnapshot(operationId)) {
            is VideoDownloadOperationSnapshot.Completed -> return VideoDownloadExecutionResult.Completed(snapshot.completed)
            is VideoDownloadOperationSnapshot.Active -> snapshot.attempt
            VideoDownloadOperationSnapshot.Missing ->
                return VideoDownloadExecutionResult.TerminalFailure("Unknown Video Download operation identity.")
        }
        val paused = lifecycleCoordinator.pause(current.managedVideoDownloadId, nowEpochMillis)
            ?: return mapCurrentOperation(operationId, missingIsCancelled = true)
        return when (paused.phase) {
            VideoDownloadAttemptPhase.Paused -> VideoDownloadExecutionResult.RequiresExplicitResume
            VideoDownloadAttemptPhase.CleanupRequired -> VideoDownloadExecutionResult.CleanupRequired(paused.failureDetail)
            VideoDownloadAttemptPhase.FailedSource,
            VideoDownloadAttemptPhase.FailedTransfer,
            VideoDownloadAttemptPhase.FailedPublish,
            -> VideoDownloadExecutionResult.TerminalFailure(paused.failureDetail)
            else -> mapCurrentOperation(operationId, missingIsCancelled = true)
        }
    }

    suspend fun resume(
        operationId: VideoDownloadOperationId,
        nowEpochMillis: Long,
        command: () -> ByteTransferCommand = { ByteTransferCommand.Continue },
        onProgress: (VideoDownloadTransferState) -> Unit = {},
        control: ByteTransferControl = ByteTransferControl(),
    ): VideoDownloadExecutionResult = withExecutionGate(operationId) {
        activeControls[operationId] = control
        try {
            val current = when (val snapshot = repository.getOperationSnapshot(operationId)) {
                is VideoDownloadOperationSnapshot.Completed -> return@withExecutionGate VideoDownloadExecutionResult.Completed(snapshot.completed)
                is VideoDownloadOperationSnapshot.Active -> snapshot.attempt
                VideoDownloadOperationSnapshot.Missing ->
                    return@withExecutionGate VideoDownloadExecutionResult.TerminalFailure("Unknown Video Download operation identity.")
            }
            lifecycleCoordinator.resume(current.managedVideoDownloadId, nowEpochMillis)
                ?: return@withExecutionGate mapCurrentOperation(operationId, missingIsCancelled = true)
            boundLiteSourceRetry(operationId, executeUnlocked(operationId, nowEpochMillis, command, onProgress, control), nowEpochMillis)
        } finally {
            activeControls.remove(operationId, control)
        }
    }

    fun cancel(
        operationId: VideoDownloadOperationId,
        nowEpochMillis: Long,
    ): VideoDownloadExecutionResult {
        val signalledExecution = activeControls[operationId]
        signalledExecution?.request(ByteTransferCommand.Cancel)
        val current = when (val snapshot = repository.getOperationSnapshot(operationId)) {
            is VideoDownloadOperationSnapshot.Completed -> return VideoDownloadExecutionResult.Completed(snapshot.completed)
            is VideoDownloadOperationSnapshot.Active -> snapshot.attempt
            VideoDownloadOperationSnapshot.Missing -> return if (signalledExecution != null) {
                VideoDownloadExecutionResult.Cancelled
            } else {
                VideoDownloadExecutionResult.TerminalFailure("Unknown Video Download operation identity.")
            }
        }
        val prepared = if (
            current.phase == VideoDownloadAttemptPhase.PublishingIntent ||
            current.ownedMediaStoreAsset != null ||
            current.phase == VideoDownloadAttemptPhase.CleanupRequired
        ) {
            completionCoordinator.prepareCancellation(current.managedVideoDownloadId, nowEpochMillis)
        } else {
            current
        } ?: return mapCurrentOperation(operationId, missingIsCancelled = true)
        if (prepared.phase == VideoDownloadAttemptPhase.CleanupRequired) {
            return VideoDownloadExecutionResult.CleanupRequired(prepared.failureDetail)
        }
        return when (val result = lifecycleCoordinator.cancel(prepared.managedVideoDownloadId, nowEpochMillis)) {
            VideoDownloadCancellationResult.Cancelled -> VideoDownloadExecutionResult.Cancelled
            VideoDownloadCancellationResult.NotFound -> mapCurrentOperation(operationId, missingIsCancelled = true)
            is VideoDownloadCancellationResult.CleanupRequired ->
                VideoDownloadExecutionResult.CleanupRequired(result.attempt.failureDetail)
        }
    }

    private suspend fun executeUnlocked(
        operationId: VideoDownloadOperationId,
        nowEpochMillis: Long,
        command: () -> ByteTransferCommand,
        onProgress: (VideoDownloadTransferState) -> Unit,
        control: ByteTransferControl,
    ): VideoDownloadExecutionResult = when (val snapshot = repository.getOperationSnapshot(operationId)) {
        is VideoDownloadOperationSnapshot.Completed -> VideoDownloadExecutionResult.Completed(snapshot.completed)
        is VideoDownloadOperationSnapshot.Active -> dispatch(snapshot.attempt, nowEpochMillis, command, onProgress, control)
        VideoDownloadOperationSnapshot.Missing ->
            VideoDownloadExecutionResult.TerminalFailure("Unknown Video Download operation identity.")
    }

    private suspend fun dispatch(
        current: VideoDownloadAttempt,
        nowEpochMillis: Long,
        command: () -> ByteTransferCommand,
        onProgress: (VideoDownloadTransferState) -> Unit,
        control: ByteTransferControl,
    ): VideoDownloadExecutionResult {
        return when (current.phase) {
            VideoDownloadAttemptPhase.Ready -> executeTransfer(current, nowEpochMillis, command, onProgress, control)
            VideoDownloadAttemptPhase.Resolving,
            VideoDownloadAttemptPhase.TransferInProgress,
            -> {
                val reconciled = lifecycleCoordinator.reconcile(current.managedVideoDownloadId, nowEpochMillis)
                    ?: return mapCurrentOperation(current.operationId, missingIsCancelled = true)
                dispatch(reconciled, nowEpochMillis, command, onProgress, control)
            }
            VideoDownloadAttemptPhase.Paused -> VideoDownloadExecutionResult.RequiresExplicitResume
            VideoDownloadAttemptPhase.TransferBytesComplete -> mapCompletion(
                current.operationId,
                completionCoordinator.completeDurableBytes(current.managedVideoDownloadId, nowEpochMillis),
            )
            VideoDownloadAttemptPhase.PublishingIntent,
            VideoDownloadAttemptPhase.MediaStorePending,
            VideoDownloadAttemptPhase.PublishedAwaitingDurableCommit,
            -> mapCompletion(
                current.operationId,
                completionCoordinator.recoverPublication(current.managedVideoDownloadId, nowEpochMillis),
            )
            VideoDownloadAttemptPhase.FailedSource,
            VideoDownloadAttemptPhase.FailedTransfer,
            VideoDownloadAttemptPhase.FailedPublish,
            -> VideoDownloadExecutionResult.TerminalFailure(current.failureDetail)
            VideoDownloadAttemptPhase.CleanupRequired -> VideoDownloadExecutionResult.CleanupRequired(current.failureDetail)
        }
    }

    private suspend fun executeTransfer(
        current: VideoDownloadAttempt,
        nowEpochMillis: Long,
        command: () -> ByteTransferCommand,
        onProgress: (VideoDownloadTransferState) -> Unit,
        control: ByteTransferControl,
    ): VideoDownloadExecutionResult = when (
        val result = lifecycleCoordinator.execute(
            managedVideoDownloadId = current.managedVideoDownloadId,
            rendition = current.identity.toVideoRendition(),
            nowEpochMillis = nowEpochMillis,
            command = command,
            onProgress = onProgress,
            control = control,
        )
    ) {
        is VideoDownloadTransferAttemptResult.SourceFailure -> {
            val policy = result.failure.executionRetryPolicy()
            if (policy != null) {
                VideoDownloadExecutionResult.Retryable(policy, result.failure.toString())
            } else {
                VideoDownloadExecutionResult.TerminalFailure(result.failure.toString())
            }
        }
        is VideoDownloadTransferAttemptResult.InvalidResolvedSource ->
            mapCurrentOperation(current.operationId, missingIsCancelled = true)
        VideoDownloadTransferAttemptResult.Superseded ->
            mapCurrentOperation(current.operationId, missingIsCancelled = true)
        is VideoDownloadTransferAttemptResult.Transfer -> when (val transfer = result.result) {
            is VideoDownloadTransferResult.BytesComplete -> {
                val effectiveId = transfer.state.identity.managedVideoDownloadId
                mapCompletion(
                    current.operationId,
                    completionCoordinator.completeDurableBytes(effectiveId, nowEpochMillis),
                )
            }
            is VideoDownloadTransferResult.AwaitingValidation ->
                VideoDownloadExecutionResult.Retryable(
                    VideoDownloadRetryPolicy(
                        reason = VideoDownloadRetryReason.AwaitingValidation,
                        scheduling = VideoDownloadRetryScheduling.DeferredBackoffRequired,
                    ),
                    "Video transfer is awaiting validation.",
                )
            is VideoDownloadTransferResult.Paused -> VideoDownloadExecutionResult.RequiresExplicitResume
            is VideoDownloadTransferResult.Cancelled -> VideoDownloadExecutionResult.Cancelled
            is VideoDownloadTransferResult.Failed -> {
                val policy = transfer.failure.executionRetryPolicy()
                if (policy != null) {
                    VideoDownloadExecutionResult.Retryable(policy, transfer.failure.toString())
                } else {
                    VideoDownloadExecutionResult.TerminalFailure(transfer.failure.toString())
                }
            }
        }
    }

    /** Two automatic fresh-source retries; the counter is durable across host/process restarts. */
    private fun boundLiteSourceRetry(
        operationId: VideoDownloadOperationId,
        result: VideoDownloadExecutionResult,
        nowEpochMillis: Long,
    ): VideoDownloadExecutionResult {
        if (result !is VideoDownloadExecutionResult.Retryable) return result
        val current = (repository.getOperationSnapshot(operationId) as? VideoDownloadOperationSnapshot.Active)?.attempt
            ?: return mapCurrentOperation(operationId, missingIsCancelled = true)
        if (current.identity.rendition.backend != KugouBackend.LITE) return result
        if (current.phase != VideoDownloadAttemptPhase.Ready) return mapCurrentOperation(operationId, missingIsCancelled = true)
        val failures = current.sourceRefreshFailures + 1
        val exhausted = failures >= 3
        val next = current.copy(
            sourceRefreshFailures = failures,
            phase = if (exhausted) VideoDownloadAttemptPhase.FailedTransfer else current.phase,
            failureDetail = if (exhausted) {
                "Lite source/transport retry limit reached: ${current.failureDetail ?: result.policy.reason.name}"
            } else current.failureDetail,
            updatedAtEpochMillis = nowEpochMillis,
        )
        if (!repository.replaceAttemptIfCurrent(current, next)) return mapCurrentOperation(operationId, missingIsCancelled = true)
        return if (exhausted) VideoDownloadExecutionResult.TerminalFailure(next.failureDetail) else result
    }

    private fun mapCompletion(
        operationId: VideoDownloadOperationId,
        result: VideoDownloadCompletionResult,
    ): VideoDownloadExecutionResult {
        return when (result) {
            is VideoDownloadCompletionResult.Completed -> VideoDownloadExecutionResult.Completed(result.completed)
            is VideoDownloadCompletionResult.Rejected -> VideoDownloadExecutionResult.TerminalFailure(result.detail)
            is VideoDownloadCompletionResult.Failed -> {
                when (val snapshot = repository.getOperationSnapshot(operationId)) {
                    is VideoDownloadOperationSnapshot.Completed -> VideoDownloadExecutionResult.Completed(snapshot.completed)
                    VideoDownloadOperationSnapshot.Missing -> VideoDownloadExecutionResult.Cancelled
                    is VideoDownloadOperationSnapshot.Active ->
                        mapActiveCompletionFailure(snapshot.attempt, result.detail)
                }
            }
        }
    }

    private fun mapCurrentOperation(
        operationId: VideoDownloadOperationId,
        missingIsCancelled: Boolean,
    ): VideoDownloadExecutionResult = when (val snapshot = repository.getOperationSnapshot(operationId)) {
        is VideoDownloadOperationSnapshot.Completed -> VideoDownloadExecutionResult.Completed(snapshot.completed)
        VideoDownloadOperationSnapshot.Missing -> if (missingIsCancelled) {
            VideoDownloadExecutionResult.Cancelled
        } else {
            VideoDownloadExecutionResult.TerminalFailure("Unknown Video Download operation identity.")
        }
        is VideoDownloadOperationSnapshot.Active -> mapActiveCurrent(snapshot.attempt)
    }

    private fun mapActiveCompletionFailure(
        current: VideoDownloadAttempt,
        detail: String?,
    ): VideoDownloadExecutionResult = when (current.phase) {
        VideoDownloadAttemptPhase.TransferBytesComplete,
        VideoDownloadAttemptPhase.PublishingIntent,
        VideoDownloadAttemptPhase.MediaStorePending,
        VideoDownloadAttemptPhase.PublishedAwaitingDurableCommit,
        VideoDownloadAttemptPhase.Ready,
        VideoDownloadAttemptPhase.Resolving,
        VideoDownloadAttemptPhase.TransferInProgress,
        -> VideoDownloadExecutionResult.Retryable(
            VideoDownloadRetryPolicy(
                reason = VideoDownloadRetryReason.Recovery,
                scheduling = VideoDownloadRetryScheduling.ImmediateEligible,
            ),
            detail,
        )
        VideoDownloadAttemptPhase.Paused -> VideoDownloadExecutionResult.RequiresExplicitResume
        VideoDownloadAttemptPhase.CleanupRequired -> VideoDownloadExecutionResult.CleanupRequired(current.failureDetail)
        VideoDownloadAttemptPhase.FailedSource,
        VideoDownloadAttemptPhase.FailedTransfer,
        VideoDownloadAttemptPhase.FailedPublish,
        -> VideoDownloadExecutionResult.TerminalFailure(current.failureDetail ?: detail)
    }

    private fun mapActiveCurrent(current: VideoDownloadAttempt): VideoDownloadExecutionResult = when (current.phase) {
        VideoDownloadAttemptPhase.Paused -> VideoDownloadExecutionResult.RequiresExplicitResume
        VideoDownloadAttemptPhase.CleanupRequired -> VideoDownloadExecutionResult.CleanupRequired(current.failureDetail)
        VideoDownloadAttemptPhase.FailedSource,
        VideoDownloadAttemptPhase.FailedTransfer,
        VideoDownloadAttemptPhase.FailedPublish,
        -> VideoDownloadExecutionResult.TerminalFailure(current.failureDetail)
        else -> VideoDownloadExecutionResult.Retryable(
            VideoDownloadRetryPolicy(
                reason = VideoDownloadRetryReason.Recovery,
                scheduling = VideoDownloadRetryScheduling.ImmediateEligible,
            ),
            "Video Download durable state changed while an older execution was in flight.",
        )
    }

    private suspend fun <T> withExecutionGate(
        operationId: VideoDownloadOperationId,
        block: suspend () -> T,
    ): T {
        val lease = sharedVideoDownloadExecutionGates.acquire(operationId)
        try {
            return lease.mutex.withLock { block() }
        } finally {
            lease.release()
        }
    }

    private companion object {
        val activeControls = ConcurrentHashMap<VideoDownloadOperationId, ByteTransferControl>()
    }
}
