package com.wenking.samoyedmusic.feature.video.download.platform

import com.wenking.samoyedmusic.feature.video.download.VideoDownloadExecutionResult
import com.wenking.samoyedmusic.feature.video.download.VideoDownloadOperationId
import org.junit.Assert.assertEquals
import org.junit.Test

class VideoDownloadCancellationHostTest {
    @Test
    fun notificationCancelConvergesOnR1BeforeStoppingPlatformExecution() {
        val events = mutableListOf<String>()
        val authority = object : VideoDownloadExecutionAuthority {
            override suspend fun execute(operationId: VideoDownloadOperationId, nowEpochMillis: Long) =
                error("not used")

            override suspend fun resume(operationId: VideoDownloadOperationId, nowEpochMillis: Long) =
                error("not used")

            override fun pause(operationId: VideoDownloadOperationId, nowEpochMillis: Long) =
                error("not used")

            override fun cancel(operationId: VideoDownloadOperationId, nowEpochMillis: Long): VideoDownloadExecutionResult {
                events += "r1-cancel:${operationId.value}"
                return VideoDownloadExecutionResult.Cancelled
            }
        }
        val scheduler = object : VideoDownloadPlatformScheduler {
            override fun schedule(operationId: VideoDownloadOperationId) = error("not used")
            override fun scheduleResume(operationId: VideoDownloadOperationId) = error("not used")
            override fun cancelScheduledExecution(operationId: VideoDownloadOperationId) {
                events += "platform-cancel:${operationId.value}"
            }
        }
        val host = VideoDownloadCancellationHost(authority, scheduler) { 99L }

        host.cancel(OPERATION)

        assertEquals(
            listOf("r1-cancel:${OPERATION.value}", "platform-cancel:${OPERATION.value}"),
            events,
        )
    }

    private companion object {
        val OPERATION = VideoDownloadOperationId("vdo_eeeeeeeeeeeeeeeeeeeeeeeeeeeeeeee")
    }
}
