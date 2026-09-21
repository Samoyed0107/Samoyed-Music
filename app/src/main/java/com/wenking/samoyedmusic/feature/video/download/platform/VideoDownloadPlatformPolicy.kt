package com.wenking.samoyedmusic.feature.video.download.platform

import android.app.job.JobParameters
import com.wenking.samoyedmusic.feature.video.download.VideoDownloadExecutionResult
import com.wenking.samoyedmusic.feature.video.download.VideoDownloadOperationId
import com.wenking.samoyedmusic.feature.video.download.VideoDownloadRetryScheduling

internal enum class VideoDownloadUidtFinishDecision {
    FinishNoRetry,
    RescheduleImmediateEligible,
    RescheduleWithPlatformBackoff,
}

internal fun mapUidtFinish(result: VideoDownloadExecutionResult): VideoDownloadUidtFinishDecision = when (result) {
    is VideoDownloadExecutionResult.Completed,
    is VideoDownloadExecutionResult.TerminalFailure,
    VideoDownloadExecutionResult.Cancelled,
    VideoDownloadExecutionResult.RequiresExplicitResume,
    is VideoDownloadExecutionResult.CleanupRequired,
    -> VideoDownloadUidtFinishDecision.FinishNoRetry

    is VideoDownloadExecutionResult.Retryable -> when (result.policy.scheduling) {
        VideoDownloadRetryScheduling.ImmediateEligible -> VideoDownloadUidtFinishDecision.RescheduleImmediateEligible
        VideoDownloadRetryScheduling.DeferredBackoffRequired -> VideoDownloadUidtFinishDecision.RescheduleWithPlatformBackoff
    }
}

internal enum class VideoDownloadWorkerFinishDecision {
    Success,
    Failure,
    Retry,
}

internal fun mapWorkerFinish(result: VideoDownloadExecutionResult): VideoDownloadWorkerFinishDecision = when (result) {
    is VideoDownloadExecutionResult.Completed,
    VideoDownloadExecutionResult.Cancelled,
    VideoDownloadExecutionResult.RequiresExplicitResume,
    is VideoDownloadExecutionResult.CleanupRequired,
    -> VideoDownloadWorkerFinishDecision.Success

    is VideoDownloadExecutionResult.TerminalFailure -> VideoDownloadWorkerFinishDecision.Failure
    is VideoDownloadExecutionResult.Retryable -> VideoDownloadWorkerFinishDecision.Retry
}

internal enum class VideoDownloadUidtStopKind {
    ExplicitUserStop,
    CancelledByApp,
    Constraint,
    ResourceOrQuota,
    Timeout,
    Abandoned,
    System,
    UnknownOrUndefined,
}

internal data class VideoDownloadUidtStopDecision(
    val kind: VideoDownloadUidtStopKind,
    val pauseForExplicitResume: Boolean,
    val reschedule: Boolean,
)

/**
 * Maps only distinctions Android actually exposes. Unknown reasons fail closed rather than inventing
 * a retry. API 36 STOP_REASON_TIMEOUT_ABANDONED is public constant value 16; using the value keeps
 * this pure mapper callable on API 33-35 without a guarded class verification edge.
 */
internal fun mapUidtStopReason(stopReason: Int, sdkInt: Int): VideoDownloadUidtStopDecision = when (stopReason) {
    JobParameters.STOP_REASON_USER -> VideoDownloadUidtStopDecision(
        VideoDownloadUidtStopKind.ExplicitUserStop,
        pauseForExplicitResume = true,
        reschedule = false,
    )
    JobParameters.STOP_REASON_CANCELLED_BY_APP -> VideoDownloadUidtStopDecision(
        VideoDownloadUidtStopKind.CancelledByApp,
        pauseForExplicitResume = false,
        reschedule = false,
    )
    JobParameters.STOP_REASON_CONSTRAINT_BATTERY_NOT_LOW,
    JobParameters.STOP_REASON_CONSTRAINT_CHARGING,
    JobParameters.STOP_REASON_CONSTRAINT_CONNECTIVITY,
    JobParameters.STOP_REASON_CONSTRAINT_DEVICE_IDLE,
    JobParameters.STOP_REASON_CONSTRAINT_STORAGE_NOT_LOW,
    -> VideoDownloadUidtStopDecision(VideoDownloadUidtStopKind.Constraint, false, true)

    JobParameters.STOP_REASON_QUOTA,
    JobParameters.STOP_REASON_DEVICE_STATE,
    JobParameters.STOP_REASON_BACKGROUND_RESTRICTION,
    JobParameters.STOP_REASON_APP_STANDBY,
    -> VideoDownloadUidtStopDecision(VideoDownloadUidtStopKind.ResourceOrQuota, false, true)

    JobParameters.STOP_REASON_TIMEOUT -> VideoDownloadUidtStopDecision(VideoDownloadUidtStopKind.Timeout, false, true)
    JobParameters.STOP_REASON_PREEMPT,
    JobParameters.STOP_REASON_SYSTEM_PROCESSING,
    JobParameters.STOP_REASON_ESTIMATED_APP_LAUNCH_TIME_CHANGED,
    -> VideoDownloadUidtStopDecision(VideoDownloadUidtStopKind.System, false, true)

    16 -> if (sdkInt >= 36) {
        VideoDownloadUidtStopDecision(VideoDownloadUidtStopKind.Abandoned, false, false)
    } else {
        VideoDownloadUidtStopDecision(VideoDownloadUidtStopKind.UnknownOrUndefined, false, false)
    }
    else -> VideoDownloadUidtStopDecision(VideoDownloadUidtStopKind.UnknownOrUndefined, false, false)
}

internal class VideoDownloadExecutionHost(
    private val authority: VideoDownloadExecutionAuthority,
    private val nowEpochMillis: () -> Long = System::currentTimeMillis,
) {
    suspend fun execute(operationId: VideoDownloadOperationId): VideoDownloadExecutionResult =
        authority.execute(operationId, nowEpochMillis())

    suspend fun resume(operationId: VideoDownloadOperationId): VideoDownloadExecutionResult =
        authority.resume(operationId, nowEpochMillis())

    fun onUidtStop(
        operationId: VideoDownloadOperationId,
        stopReason: Int,
        sdkInt: Int,
    ): VideoDownloadUidtStopDecision {
        val decision = mapUidtStopReason(stopReason, sdkInt)
        if (decision.pauseForExplicitResume) {
            authority.pause(operationId, nowEpochMillis())
        }
        return decision
    }
}

internal class VideoDownloadCancellationHost(
    private val authority: VideoDownloadExecutionAuthority,
    private val scheduler: VideoDownloadPlatformScheduler,
    private val nowEpochMillis: () -> Long = System::currentTimeMillis,
) {
    fun cancel(operationId: VideoDownloadOperationId): VideoDownloadExecutionResult {
        val result = authority.cancel(operationId, nowEpochMillis())
        scheduler.cancelScheduledExecution(operationId)
        return result
    }
}
