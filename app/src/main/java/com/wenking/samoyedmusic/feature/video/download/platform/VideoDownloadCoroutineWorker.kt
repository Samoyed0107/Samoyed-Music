package com.wenking.samoyedmusic.feature.video.download.platform

import android.content.Context
import android.content.pm.ServiceInfo
import androidx.work.CoroutineWorker
import androidx.work.ForegroundInfo
import androidx.work.WorkerParameters

/**
 * API 29-33 compatibility host. API 34+ uses UIDT so Android 16 ordinary-job quota behavior is
 * not silently substituted for the accepted user-initiated transfer execution class.
 */
class VideoDownloadCoroutineWorker(
    appContext: Context,
    workerParameters: WorkerParameters,
) : CoroutineWorker(appContext, workerParameters) {
    override suspend fun doWork(): Result {
        val operationId = videoDownloadOperationIdFromData(inputData) ?: return Result.failure()
        val runtime = ProductionVideoDownloadGraph.get(applicationContext)
        val notificationId = runtime.notificationIds.acquire(operationId)
        return try {
            val notification = runtime.notificationFactory.running(operationId, runtime.presentationTitle(operationId))
            setForeground(
                ForegroundInfo(
                    notificationId,
                    notification,
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC,
                ),
            )
            when (mapWorkerFinish(runtime.executionHost.execute(operationId))) {
                VideoDownloadWorkerFinishDecision.Success -> Result.success()
                VideoDownloadWorkerFinishDecision.Failure -> Result.failure()
                VideoDownloadWorkerFinishDecision.Retry -> Result.retry()
            }
        } finally {
            runtime.notificationIds.release(operationId)
        }
    }
}

/** API 29-33 structural Resume host. Its WorkManager Data still contains only O1. */
class VideoDownloadResumeCoroutineWorker(
    appContext: Context,
    workerParameters: WorkerParameters,
) : CoroutineWorker(appContext, workerParameters) {
    override suspend fun doWork(): Result {
        val operationId = videoDownloadOperationIdFromData(inputData) ?: return Result.failure()
        val runtime = ProductionVideoDownloadGraph.get(applicationContext)
        val notificationId = runtime.notificationIds.acquire(operationId)
        return try {
            val notification = runtime.notificationFactory.running(operationId, runtime.presentationTitle(operationId))
            setForeground(
                ForegroundInfo(
                    notificationId,
                    notification,
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC,
                ),
            )
            when (mapWorkerFinish(runtime.executionHost.resume(operationId))) {
                VideoDownloadWorkerFinishDecision.Success -> Result.success()
                VideoDownloadWorkerFinishDecision.Failure -> Result.failure()
                VideoDownloadWorkerFinishDecision.Retry -> Result.retry()
            }
        } finally {
            runtime.notificationIds.release(operationId)
        }
    }
}
