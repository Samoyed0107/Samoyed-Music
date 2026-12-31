package com.wenking.samoyedmusic.feature.video.download.platform

import android.app.job.JobParameters
import android.app.job.JobService
import android.os.Build
import com.wenking.samoyedmusic.feature.video.download.VideoDownloadExecutionResult
import com.wenking.samoyedmusic.feature.video.download.VideoDownloadOperationId
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

/** Shared API 34+ UIDT lifetime. Concrete components structurally select the R1 entrypoint. */
abstract class VideoDownloadBaseUidtJobService : JobService() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val running = ConcurrentHashMap<Int, RunningUidtJob>()

    protected abstract suspend fun invokeOperation(operationId: VideoDownloadOperationId): VideoDownloadExecutionResult

    override fun onStartJob(params: JobParameters): Boolean {
        if (Build.VERSION.SDK_INT < 34) return false
        val operationId = params.extras.getString(VIDEO_DOWNLOAD_OPERATION_ID_KEY)
            ?.let { runCatching { VideoDownloadOperationId(it) }.getOrNull() }
            ?: return false
        val runtime = ProductionVideoDownloadGraph.get(this)
        if (running.containsKey(params.jobId)) return false
        val notificationId = runtime.notificationIds.acquire(operationId)
        try {
            val notification = runtime.notificationFactory.running(operationId, runtime.presentationTitle(operationId))
            setNotification(
                params,
                notificationId,
                notification,
                JOB_END_NOTIFICATION_POLICY_REMOVE,
            )
        } catch (error: RuntimeException) {
            runtime.notificationIds.release(operationId)
            return false
        }

        val terminal = AtomicBoolean(false)
        lateinit var coroutine: Job
        coroutine = scope.launch(start = CoroutineStart.LAZY) {
            try {
                val result = invokeOperation(operationId)
                val reschedule = when (mapUidtFinish(result)) {
                    VideoDownloadUidtFinishDecision.FinishNoRetry -> false
                    VideoDownloadUidtFinishDecision.RescheduleImmediateEligible,
                    VideoDownloadUidtFinishDecision.RescheduleWithPlatformBackoff,
                    -> true
                }
                finishInvocation(params, operationId, terminal, reschedule)
            } catch (_: CancellationException) {
                // onStopJob owns the terminal platform decision for a stopped invocation.
            } catch (_: Exception) {
                // Unknown host failures do not invent an unbounded retry loop.
                finishInvocation(params, operationId, terminal, reschedule = false)
            }
        }
        val record = RunningUidtJob(operationId, params, terminal, coroutine)
        val previous = running.putIfAbsent(params.jobId, record)
        if (previous != null) {
            runtime.notificationIds.release(operationId)
            coroutine.cancel()
            return false
        }
        coroutine.start()
        return true
    }

    override fun onStopJob(params: JobParameters): Boolean {
        if (Build.VERSION.SDK_INT < 34) return false
        val record = running[params.jobId] ?: return false
        if (record.params !== params || !record.terminal.compareAndSet(false, true)) return false
        running.remove(params.jobId, record)
        val runtime = ProductionVideoDownloadGraph.get(this)
        val decision = runtime.executionHost.onUidtStop(
            record.operationId,
            params.stopReason,
            Build.VERSION.SDK_INT,
        )
        record.coroutine.cancel()
        runtime.notificationIds.release(record.operationId)
        return decision.reschedule
    }

    override fun onDestroy() {
        running.values.forEach { record ->
            ProductionVideoDownloadGraph.get(this).notificationIds.release(record.operationId)
        }
        running.clear()
        scope.cancel()
        super.onDestroy()
    }

    private fun finishInvocation(
        params: JobParameters,
        operationId: VideoDownloadOperationId,
        terminal: AtomicBoolean,
        reschedule: Boolean,
    ) {
        if (!terminal.compareAndSet(false, true)) return
        val record = running[params.jobId]
        if (record == null || record.params !== params) return
        running.remove(params.jobId, record)
        ProductionVideoDownloadGraph.get(this).notificationIds.release(operationId)
        jobFinished(params, reschedule)
    }

    private data class RunningUidtJob(
        val operationId: VideoDownloadOperationId,
        val params: JobParameters,
        val terminal: AtomicBoolean,
        val coroutine: Job,
    )
}

/** API 34+ normal Video Download execution endpoint. */
class VideoDownloadUidtJobService : VideoDownloadBaseUidtJobService() {
    override suspend fun invokeOperation(operationId: VideoDownloadOperationId): VideoDownloadExecutionResult =
        ProductionVideoDownloadGraph.get(this).executionHost.execute(operationId)
}

/** API 34+ structural Resume endpoint. Its JobInfo extras still contain only O1. */
class VideoDownloadResumeUidtJobService : VideoDownloadBaseUidtJobService() {
    override suspend fun invokeOperation(operationId: VideoDownloadOperationId): VideoDownloadExecutionResult =
        ProductionVideoDownloadGraph.get(this).executionHost.resume(operationId)
}
