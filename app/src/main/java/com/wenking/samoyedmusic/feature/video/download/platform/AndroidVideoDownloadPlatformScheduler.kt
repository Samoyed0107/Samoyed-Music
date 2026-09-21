package com.wenking.samoyedmusic.feature.video.download.platform

import android.app.job.JobInfo
import android.app.job.JobScheduler
import android.content.ComponentName
import android.content.Context
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.os.PersistableBundle
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.Data
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequest
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import com.wenking.samoyedmusic.feature.video.download.VideoDownloadOperationId
import java.nio.ByteBuffer
import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import java.util.concurrent.TimeUnit

internal interface VideoDownloadUidtSchedulerGateway {
    fun getPendingJob(jobId: Int): JobInfo?
    fun schedule(jobInfo: JobInfo): Int
    fun cancel(jobId: Int)
}

internal class AndroidVideoDownloadUidtSchedulerGateway(context: Context) : VideoDownloadUidtSchedulerGateway {
    private val scheduler = requireNotNull(context.applicationContext.getSystemService(JobScheduler::class.java))

    override fun getPendingJob(jobId: Int): JobInfo? = scheduler.getPendingJob(jobId)
    override fun schedule(jobInfo: JobInfo): Int = scheduler.schedule(jobInfo)
    override fun cancel(jobId: Int) = scheduler.cancel(jobId)
}

internal interface VideoDownloadWorkSchedulerGateway {
    fun enqueueUniqueWork(name: String, policy: ExistingWorkPolicy, request: OneTimeWorkRequest)
    fun cancelUniqueWork(name: String)
}

internal class AndroidVideoDownloadWorkSchedulerGateway(context: Context) : VideoDownloadWorkSchedulerGateway {
    private val applicationContext = context.applicationContext
    private val workManager: WorkManager get() = WorkManager.getInstance(applicationContext)

    override fun enqueueUniqueWork(name: String, policy: ExistingWorkPolicy, request: OneTimeWorkRequest) {
        workManager.enqueueUniqueWork(name, policy, request)
    }

    override fun cancelUniqueWork(name: String) {
        workManager.cancelUniqueWork(name)
    }
}

class AndroidVideoDownloadPlatformScheduler internal constructor(
    context: Context,
    private val sdkInt: Int,
    private val uidtGateway: VideoDownloadUidtSchedulerGateway,
    private val workGateway: VideoDownloadWorkSchedulerGateway,
    private val jobIdFor: (VideoDownloadOperationId) -> Int = ::stableVideoDownloadJobId,
) : VideoDownloadPlatformScheduler {
    private val applicationContext = context.applicationContext

    private companion object {
        /**
         * Process-shared ownership fence for the JobScheduler integer-id check/effect sequence.
         * Video Download hosts are deliberately single-process, so this prevents two scheduler
         * instances from racing a colliding O1 through getPendingJob -> schedule/cancel.
         */
        val uidtJobOwnershipLock = Any()
    }

    constructor(context: Context) : this(
        context = context,
        sdkInt = android.os.Build.VERSION.SDK_INT,
        uidtGateway = AndroidVideoDownloadUidtSchedulerGateway(context),
        workGateway = AndroidVideoDownloadWorkSchedulerGateway(context),
    )

    override fun schedule(operationId: VideoDownloadOperationId): VideoDownloadScheduleResult = when (
        val route = videoDownloadPlatformRoute(sdkInt)
    ) {
        VideoDownloadPlatformRoute.UserInitiatedJob -> scheduleUidt(operationId, route)
        VideoDownloadPlatformRoute.WorkManagerApi33 -> scheduleWork(operationId, route)
    }

    override fun cancelScheduledExecution(operationId: VideoDownloadOperationId) {
        when (videoDownloadPlatformRoute(sdkInt)) {
            VideoDownloadPlatformRoute.UserInitiatedJob -> {
                synchronized(uidtJobOwnershipLock) {
                    val jobId = jobIdFor(operationId)
                    val existing = uidtGateway.getPendingJob(jobId) ?: return@synchronized
                    if (videoDownloadOperationIdFromJob(existing) == operationId) uidtGateway.cancel(jobId)
                }
            }
            VideoDownloadPlatformRoute.WorkManagerApi33 -> workGateway.cancelUniqueWork(videoDownloadUniqueWorkName(operationId))
        }
    }

    private fun scheduleUidt(
        operationId: VideoDownloadOperationId,
        route: VideoDownloadPlatformRoute,
    ): VideoDownloadScheduleResult = synchronized(uidtJobOwnershipLock) {
        val jobId = jobIdFor(operationId)
        val existing = uidtGateway.getPendingJob(jobId)
        if (existing != null) {
            return@synchronized if (videoDownloadOperationIdFromJob(existing) == operationId) {
                VideoDownloadScheduleResult.AlreadyScheduled(route)
            } else {
                VideoDownloadScheduleResult.Rejected(
                    route,
                    VideoDownloadScheduleRejection.JobIdCollision,
                    "UIDT integer job id is already owned by another operation.",
                )
            }
        }
        val job = buildVideoDownloadUidtJobInfo(applicationContext, operationId, jobId)
        try {
            if (uidtGateway.schedule(job) == JobScheduler.RESULT_SUCCESS) {
                VideoDownloadScheduleResult.Scheduled(route)
            } else {
                VideoDownloadScheduleResult.Rejected(route, VideoDownloadScheduleRejection.PlatformRejected)
            }
        } catch (error: RuntimeException) {
            VideoDownloadScheduleResult.Rejected(route, VideoDownloadScheduleRejection.PlatformRejected, error.message)
        }
    }

    private fun scheduleWork(
        operationId: VideoDownloadOperationId,
        route: VideoDownloadPlatformRoute,
    ): VideoDownloadScheduleResult = try {
        workGateway.enqueueUniqueWork(
            videoDownloadUniqueWorkName(operationId),
            ExistingWorkPolicy.KEEP,
            buildVideoDownloadWorkRequest(operationId),
        )
        VideoDownloadScheduleResult.Scheduled(route)
    } catch (error: RuntimeException) {
        VideoDownloadScheduleResult.Rejected(route, VideoDownloadScheduleRejection.PlatformRejected, error.message)
    }
}

internal fun buildVideoDownloadUidtJobInfo(
    context: Context,
    operationId: VideoDownloadOperationId,
    jobId: Int,
): JobInfo = JobInfo.Builder(jobId, ComponentName(context.applicationContext, VideoDownloadUidtJobService::class.java))
    .setRequiredNetwork(
        NetworkRequest.Builder()
            .addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
            .build(),
    )
    .setUserInitiated(true)
    .setPersisted(true)
    .setBackoffCriteria(VIDEO_DOWNLOAD_PLATFORM_FALLBACK_BACKOFF_MILLIS, JobInfo.BACKOFF_POLICY_EXPONENTIAL)
    .setExtras(
        PersistableBundle().apply {
            putString(VIDEO_DOWNLOAD_OPERATION_ID_KEY, operationId.value)
        },
    )
    .build()

internal fun videoDownloadOperationIdFromJob(jobInfo: JobInfo): VideoDownloadOperationId? =
    jobInfo.extras.getString(VIDEO_DOWNLOAD_OPERATION_ID_KEY)?.toVideoDownloadOperationIdOrNull()

internal fun videoDownloadWorkerData(operationId: VideoDownloadOperationId): Data = Data.Builder()
    .putString(VIDEO_DOWNLOAD_OPERATION_ID_KEY, operationId.value)
    .build()

internal fun videoDownloadOperationIdFromData(data: Data): VideoDownloadOperationId? =
    data.getString(VIDEO_DOWNLOAD_OPERATION_ID_KEY)?.toVideoDownloadOperationIdOrNull()

internal fun buildVideoDownloadWorkRequest(operationId: VideoDownloadOperationId): OneTimeWorkRequest =
    OneTimeWorkRequestBuilder<VideoDownloadCoroutineWorker>()
        .setInputData(videoDownloadWorkerData(operationId))
        .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
        .setBackoffCriteria(
            BackoffPolicy.EXPONENTIAL,
            VIDEO_DOWNLOAD_PLATFORM_FALLBACK_BACKOFF_MILLIS,
            TimeUnit.MILLISECONDS,
        )
        .build()

internal fun videoDownloadUniqueWorkName(operationId: VideoDownloadOperationId): String =
    "video-download:${operationId.value}"

internal fun stableVideoDownloadJobId(operationId: VideoDownloadOperationId): Int =
    stablePositivePlatformId("samoyed-video-download-job", operationId)

internal fun stableVideoDownloadNotificationId(operationId: VideoDownloadOperationId): Int =
    stablePositivePlatformId("samoyed-video-download-notification", operationId)

private fun stablePositivePlatformId(domain: String, operationId: VideoDownloadOperationId): Int {
    val digest = MessageDigest.getInstance("SHA-256").digest(
        "$domain\u0000${operationId.value}".toByteArray(StandardCharsets.UTF_8),
    )
    val candidate = ByteBuffer.wrap(digest, 0, Int.SIZE_BYTES).int and Int.MAX_VALUE
    return if (candidate == 0) 1 else candidate
}

private fun String.toVideoDownloadOperationIdOrNull(): VideoDownloadOperationId? =
    runCatching { VideoDownloadOperationId(this) }.getOrNull()
