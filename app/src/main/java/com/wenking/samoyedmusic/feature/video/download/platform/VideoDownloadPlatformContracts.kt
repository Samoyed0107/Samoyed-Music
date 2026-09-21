package com.wenking.samoyedmusic.feature.video.download.platform

import com.wenking.samoyedmusic.feature.video.download.VideoDownloadExecutionController
import com.wenking.samoyedmusic.feature.video.download.VideoDownloadExecutionResult
import com.wenking.samoyedmusic.feature.video.download.VideoDownloadOperationId

internal const val VIDEO_DOWNLOAD_OPERATION_ID_KEY = "video_download_operation_id"
/** Conservative platform retry fallback; this is not provider Retry-After evidence. */
internal const val VIDEO_DOWNLOAD_PLATFORM_FALLBACK_BACKOFF_MILLIS = 60_000L

enum class VideoDownloadPlatformRoute {
    UserInitiatedJob,
    WorkManagerApi33,
}

internal fun videoDownloadPlatformRoute(sdkInt: Int): VideoDownloadPlatformRoute = when {
    sdkInt >= 34 -> VideoDownloadPlatformRoute.UserInitiatedJob
    sdkInt == 33 -> VideoDownloadPlatformRoute.WorkManagerApi33
    else -> throw IllegalArgumentException("Video Download platform execution requires Android API 33 or newer.")
}

enum class VideoDownloadScheduleRejection {
    PlatformRejected,
    JobIdCollision,
}

sealed interface VideoDownloadScheduleResult {
    val route: VideoDownloadPlatformRoute

    data class Scheduled(override val route: VideoDownloadPlatformRoute) : VideoDownloadScheduleResult
    data class AlreadyScheduled(override val route: VideoDownloadPlatformRoute) : VideoDownloadScheduleResult
    data class Rejected(
        override val route: VideoDownloadPlatformRoute,
        val reason: VideoDownloadScheduleRejection,
        val detail: String? = null,
    ) : VideoDownloadScheduleResult
}

/** Platform scheduling authority only. Durable Video Download meaning remains owned by R1. */
interface VideoDownloadPlatformScheduler {
    fun schedule(operationId: VideoDownloadOperationId): VideoDownloadScheduleResult
    fun scheduleResume(operationId: VideoDownloadOperationId): VideoDownloadScheduleResult
    fun cancelScheduledExecution(operationId: VideoDownloadOperationId)
}

/** Narrow adapter so Android hosts consume, rather than duplicate, the accepted R1 authority. */
internal interface VideoDownloadExecutionAuthority {
    suspend fun execute(operationId: VideoDownloadOperationId, nowEpochMillis: Long): VideoDownloadExecutionResult
    suspend fun resume(operationId: VideoDownloadOperationId, nowEpochMillis: Long): VideoDownloadExecutionResult
    fun pause(operationId: VideoDownloadOperationId, nowEpochMillis: Long): VideoDownloadExecutionResult
    fun cancel(operationId: VideoDownloadOperationId, nowEpochMillis: Long): VideoDownloadExecutionResult
}

internal class R1VideoDownloadExecutionAuthority(
    private val controller: VideoDownloadExecutionController,
) : VideoDownloadExecutionAuthority {
    override suspend fun execute(
        operationId: VideoDownloadOperationId,
        nowEpochMillis: Long,
    ): VideoDownloadExecutionResult = controller.execute(operationId, nowEpochMillis)

    override suspend fun resume(
        operationId: VideoDownloadOperationId,
        nowEpochMillis: Long,
    ): VideoDownloadExecutionResult = controller.resume(operationId, nowEpochMillis)

    override fun pause(
        operationId: VideoDownloadOperationId,
        nowEpochMillis: Long,
    ): VideoDownloadExecutionResult = controller.pause(operationId, nowEpochMillis)

    override fun cancel(
        operationId: VideoDownloadOperationId,
        nowEpochMillis: Long,
    ): VideoDownloadExecutionResult = controller.cancel(operationId, nowEpochMillis)
}
