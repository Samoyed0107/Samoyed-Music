package com.wenking.samoyedmusic.feature.video.download.platform

import android.app.job.JobInfo
import android.app.job.JobScheduler
import android.content.ComponentName
import android.content.Context
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.os.Build
import android.os.PersistableBundle
import androidx.annotation.RequiresApi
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
        sdkInt = Build.VERSION.SDK_INT,
        uidtGateway = AndroidVideoDownloadUidtSchedulerGateway(context),
        workGateway = AndroidVideoDownloadWorkSchedulerGateway(context),
    )

    override fun schedule(operationId: VideoDownloadOperationId): VideoDownloadScheduleResult = when (
        val route = videoDownloadPlatformRoute(sdkInt)
    ) {
        VideoDownloadPlatformRoute.UserInitiatedJob ->
            scheduleUidt(operationId, route, VideoDownloadUidtInvocation.Execute)
        VideoDownloadPlatformRoute.WorkManager -> scheduleWork(operationId, route)
    }

    override fun scheduleResume(operationId: VideoDownloadOperationId): VideoDownloadScheduleResult = when (
        val route = videoDownloadPlatformRoute(sdkInt)
    ) {
        VideoDownloadPlatformRoute.UserInitiatedJob ->
            scheduleUidt(operationId, route, VideoDownloadUidtInvocation.Resume)
        VideoDownloadPlatformRoute.WorkManager -> scheduleResumeWork(operationId, route)
    }

    override fun cancelScheduledExecution(operationId: VideoDownloadOperationId) {
        when (videoDownloadPlatformRoute(sdkInt)) {
            VideoDownloadPlatformRoute.UserInitiatedJob -> {
                synchronized(uidtJobOwnershipLock) {
                    val jobId = jobIdFor(operationId)
                    val existing = uidtGateway.getPendingJob(jobId) ?: return@synchronized
                    if (
                        videoDownloadOperationIdFromJob(existing) == operationId &&
                        videoDownloadUidtInvocationFromJob(existing) != null
                    ) {
                        uidtGateway.cancel(jobId)
                    }
                }
            }
            VideoDownloadPlatformRoute.WorkManager -> {
                workGateway.cancelUniqueWork(videoDownloadUniqueWorkName(operationId))
                workGateway.cancelUniqueWork(videoDownloadResumeUniqueWorkName(operationId))
            }
        }
    }

    private fun scheduleUidt(
        operationId: VideoDownloadOperationId,
        route: VideoDownloadPlatformRoute,
        invocation: VideoDownloadUidtInvocation,
    ): VideoDownloadScheduleResult = synchronized(uidtJobOwnershipLock) {
        // Never call API 34-only builders on an older host, even if a route was misconfigured.
        if (Build.VERSION.SDK_INT < 34) {
            return@synchronized VideoDownloadScheduleResult.Rejected(route, VideoDownloadScheduleRejection.PlatformRejected)
        }
        val jobId = jobIdFor(operationId)
        val existing = uidtGateway.getPendingJob(jobId)
        if (existing != null) {
            if (videoDownloadOperationIdFromJob(existing) != operationId) {
                return@synchronized VideoDownloadScheduleResult.Rejected(
                    route,
                    VideoDownloadScheduleRejection.JobIdCollision,
                    "UIDT integer job id is already owned by another operation.",
                )
            }
            val existingInvocation = videoDownloadUidtInvocationFromJob(existing)
                ?: return@synchronized VideoDownloadScheduleResult.Rejected(
                    route,
                    VideoDownloadScheduleRejection.PlatformRejected,
                    "UIDT integer job id is owned by an unexpected service component.",
                )
            val hasStaleNotVpnConstraint = runCatching {
                existing.requiredNetwork?.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_VPN) == true
            }.getOrDefault(false)
            if (!hasStaleNotVpnConstraint &&
                (existingInvocation == invocation || invocation == VideoDownloadUidtInvocation.Execute)
            ) {
                return@synchronized VideoDownloadScheduleResult.AlreadyScheduled(route)
            }
            // The only remaining recognized pair is Execute -> Resume. Scheduling the same stable
            // O1 job id with the Resume component deliberately replaces that platform invocation.
        }
        val job = buildVideoDownloadUidtJobInfo(applicationContext, operationId, jobId, invocation)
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

    private fun scheduleResumeWork(
        operationId: VideoDownloadOperationId,
        route: VideoDownloadPlatformRoute,
    ): VideoDownloadScheduleResult = try {
        workGateway.cancelUniqueWork(videoDownloadUniqueWorkName(operationId))
        workGateway.enqueueUniqueWork(
            videoDownloadResumeUniqueWorkName(operationId),
            ExistingWorkPolicy.KEEP,
            buildVideoDownloadResumeWorkRequest(operationId),
        )
        VideoDownloadScheduleResult.Scheduled(route)
    } catch (error: RuntimeException) {
        VideoDownloadScheduleResult.Rejected(route, VideoDownloadScheduleRejection.PlatformRejected, error.message)
    }
}

internal enum class VideoDownloadUidtInvocation {
    Execute,
    Resume,
}

@RequiresApi(34)
internal fun buildVideoDownloadUidtJobInfo(
    context: Context,
    operationId: VideoDownloadOperationId,
    jobId: Int,
    invocation: VideoDownloadUidtInvocation = VideoDownloadUidtInvocation.Execute,
): JobInfo = JobInfo.Builder(jobId, videoDownloadUidtComponent(context, invocation))
    .setRequiredNetwork(
        NetworkRequest.Builder()
            .addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
            .removeCapability(NetworkCapabilities.NET_CAPABILITY_NOT_VPN)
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

internal fun videoDownloadUidtInvocationFromJob(jobInfo: JobInfo): VideoDownloadUidtInvocation? = when (jobInfo.service.className) {
    VideoDownloadUidtJobService::class.java.name -> VideoDownloadUidtInvocation.Execute
    VideoDownloadResumeUidtJobService::class.java.name -> VideoDownloadUidtInvocation.Resume
    else -> null
}

private fun videoDownloadUidtComponent(
    context: Context,
    invocation: VideoDownloadUidtInvocation,
): ComponentName = ComponentName(
    context.applicationContext,
    when (invocation) {
        VideoDownloadUidtInvocation.Execute -> VideoDownloadUidtJobService::class.java
        VideoDownloadUidtInvocation.Resume -> VideoDownloadResumeUidtJobService::class.java
    },
)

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

internal fun buildVideoDownloadResumeWorkRequest(operationId: VideoDownloadOperationId): OneTimeWorkRequest =
    OneTimeWorkRequestBuilder<VideoDownloadResumeCoroutineWorker>()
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

internal fun videoDownloadResumeUniqueWorkName(operationId: VideoDownloadOperationId): String =
    "video-download-resume:${operationId.value}"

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
