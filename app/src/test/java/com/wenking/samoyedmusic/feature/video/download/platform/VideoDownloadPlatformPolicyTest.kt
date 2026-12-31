package com.wenking.samoyedmusic.feature.video.download.platform

import android.app.job.JobParameters
import com.wenking.samoyedmusic.core.model.RemoteCatalogEntityKind
import com.wenking.samoyedmusic.core.model.RemoteCatalogProvider
import com.wenking.samoyedmusic.core.model.RemoteCatalogRef
import com.wenking.samoyedmusic.core.model.VideoRendition
import com.wenking.samoyedmusic.feature.video.download.CompletedVideoDownload
import com.wenking.samoyedmusic.feature.video.download.VideoDownloadExecutionResult
import com.wenking.samoyedmusic.feature.video.download.VideoDownloadIdentity
import com.wenking.samoyedmusic.feature.video.download.VideoDownloadOperationId
import com.wenking.samoyedmusic.feature.video.download.VideoDownloadPresentation
import com.wenking.samoyedmusic.feature.video.download.VideoDownloadRetryPolicy
import com.wenking.samoyedmusic.feature.video.download.VideoDownloadRetryReason
import com.wenking.samoyedmusic.feature.video.download.VideoDownloadRetryScheduling
import com.wenking.samoyedmusic.feature.video.download.VideoPublishedAsset
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class VideoDownloadPlatformPolicyTest {
    @Test
    fun apiRoutingUsesUidtFor34PlusAndWorkManagerFor29Through33() {
        for (sdk in 29..33) {
            assertEquals(VideoDownloadPlatformRoute.WorkManager, videoDownloadPlatformRoute(sdk))
        }
        listOf(34, 35, 36).forEach { sdk ->
            assertEquals(VideoDownloadPlatformRoute.UserInitiatedJob, videoDownloadPlatformRoute(sdk))
        }
    }

    @Test(expected = IllegalArgumentException::class)
    fun unsupportedPre29RuntimeDoesNotInventThirdScheduler() {
        videoDownloadPlatformRoute(28)
    }

    @Test
    fun r1ResultsMapToOneTruthfulUidtFinishDecision() {
        assertEquals(VideoDownloadUidtFinishDecision.FinishNoRetry, mapUidtFinish(completed()))
        val terminalResults = listOf(
            VideoDownloadExecutionResult.TerminalFailure("terminal"),
            VideoDownloadExecutionResult.Cancelled,
            VideoDownloadExecutionResult.RequiresExplicitResume,
            VideoDownloadExecutionResult.CleanupRequired("cleanup"),
        )
        terminalResults.forEach { result ->
            assertEquals(VideoDownloadUidtFinishDecision.FinishNoRetry, mapUidtFinish(result))
        }

        assertEquals(
            VideoDownloadUidtFinishDecision.RescheduleImmediateEligible,
            mapUidtFinish(retry(VideoDownloadRetryScheduling.ImmediateEligible)),
        )
        assertEquals(
            VideoDownloadUidtFinishDecision.RescheduleWithPlatformBackoff,
            mapUidtFinish(retry(VideoDownloadRetryScheduling.DeferredBackoffRequired)),
        )
    }

    @Test
    fun r1ResultsMapToWorkerWithoutRecursiveExecution() {
        assertEquals(VideoDownloadWorkerFinishDecision.Success, mapWorkerFinish(completed()))
        assertEquals(VideoDownloadWorkerFinishDecision.Failure, mapWorkerFinish(VideoDownloadExecutionResult.TerminalFailure()))
        assertEquals(VideoDownloadWorkerFinishDecision.Success, mapWorkerFinish(VideoDownloadExecutionResult.Cancelled))
        assertEquals(VideoDownloadWorkerFinishDecision.Success, mapWorkerFinish(VideoDownloadExecutionResult.RequiresExplicitResume))
        assertEquals(VideoDownloadWorkerFinishDecision.Success, mapWorkerFinish(VideoDownloadExecutionResult.CleanupRequired()))
        assertEquals(VideoDownloadWorkerFinishDecision.Retry, mapWorkerFinish(retry(VideoDownloadRetryScheduling.ImmediateEligible)))
        assertEquals(VideoDownloadWorkerFinishDecision.Retry, mapWorkerFinish(retry(VideoDownloadRetryScheduling.DeferredBackoffRequired)))
    }

    @Test
    fun stopReasonsSeparateExplicitUserStopFromConstraintsAndSystemStops() {
        val user = mapUidtStopReason(JobParameters.STOP_REASON_USER, 34)
        assertTrue(user.pauseForExplicitResume)
        assertFalse(user.reschedule)
        assertEquals(VideoDownloadUidtStopKind.ExplicitUserStop, user.kind)

        val appCancel = mapUidtStopReason(JobParameters.STOP_REASON_CANCELLED_BY_APP, 34)
        assertFalse(appCancel.pauseForExplicitResume)
        assertFalse(appCancel.reschedule)
        assertEquals(VideoDownloadUidtStopKind.CancelledByApp, appCancel.kind)

        val connectivity = mapUidtStopReason(JobParameters.STOP_REASON_CONSTRAINT_CONNECTIVITY, 34)
        assertFalse(connectivity.pauseForExplicitResume)
        assertTrue(connectivity.reschedule)
        assertEquals(VideoDownloadUidtStopKind.Constraint, connectivity.kind)

        val quota = mapUidtStopReason(JobParameters.STOP_REASON_QUOTA, 34)
        assertFalse(quota.pauseForExplicitResume)
        assertTrue(quota.reschedule)
        assertEquals(VideoDownloadUidtStopKind.ResourceOrQuota, quota.kind)

        val timeout = mapUidtStopReason(JobParameters.STOP_REASON_TIMEOUT, 34)
        assertFalse(timeout.pauseForExplicitResume)
        assertTrue(timeout.reschedule)
        assertEquals(VideoDownloadUidtStopKind.Timeout, timeout.kind)

        val system = mapUidtStopReason(JobParameters.STOP_REASON_SYSTEM_PROCESSING, 34)
        assertFalse(system.pauseForExplicitResume)
        assertTrue(system.reschedule)
        assertEquals(VideoDownloadUidtStopKind.System, system.kind)

        val timeoutAbandoned = mapUidtStopReason(16, 36)
        assertEquals(VideoDownloadUidtStopKind.Abandoned, timeoutAbandoned.kind)
        assertFalse(timeoutAbandoned.reschedule)
    }

    @Test
    fun executionHostCallsR1ExactlyOnceAndOnlyExplicitUserStopDurablyPauses() = runBlocking {
        val authority = FakeAuthority(VideoDownloadExecutionResult.Cancelled)
        val host = VideoDownloadExecutionHost(authority) { 42L }

        assertEquals(VideoDownloadExecutionResult.Cancelled, host.execute(OPERATION))
        assertEquals(1, authority.executeCalls)
        assertEquals(VideoDownloadExecutionResult.Cancelled, host.resume(OPERATION))
        assertEquals(1, authority.resumeCalls)

        host.onUidtStop(OPERATION, JobParameters.STOP_REASON_CONSTRAINT_CONNECTIVITY, 34)
        assertEquals(0, authority.pauseCalls)
        assertEquals(0, authority.cancelCalls)

        host.onUidtStop(OPERATION, JobParameters.STOP_REASON_USER, 34)
        assertEquals(1, authority.pauseCalls)
        assertEquals(0, authority.cancelCalls)
    }

    @Test
    fun platformFallbackBackoffIsConservativeAndNotProviderRetryAfter() {
        assertTrue(VIDEO_DOWNLOAD_PLATFORM_FALLBACK_BACKOFF_MILLIS >= 30_000L)
        assertEquals(60_000L, VIDEO_DOWNLOAD_PLATFORM_FALLBACK_BACKOFF_MILLIS)
    }

    private fun retry(scheduling: VideoDownloadRetryScheduling) = VideoDownloadExecutionResult.Retryable(
        VideoDownloadRetryPolicy(
            reason = VideoDownloadRetryReason.RateLimited,
            scheduling = scheduling,
            retryAfterMillis = null,
        ),
    )

    private fun completed(): VideoDownloadExecutionResult.Completed {
        val identity = VideoDownloadIdentity.from(
            VideoRendition(
                videoRef = RemoteCatalogRef(RemoteCatalogProvider.Kugou, RemoteCatalogEntityKind.Video, "video-policy"),
                providerFamily = RemoteCatalogProvider.Kugou,
                codecFamily = "AVC_H264",
                providerTier = "hd",
                width = 1280,
                height = 720,
                bitrate = 1_000_000L,
                filesize = 8L,
                providerHash = "policy-hash",
                containerFamily = "mp4",
            ),
            expectedTotalBytes = 8L,
        )
        return VideoDownloadExecutionResult.Completed(
            CompletedVideoDownload(
                operationId = OPERATION,
                managedVideoDownloadId = identity.managedVideoDownloadId,
                identity = identity,
                presentation = VideoDownloadPresentation("Policy MV", 120_000L),
                asset = VideoPublishedAsset("external_primary", 42L, "content://media/external_primary/video/media/42", 8L),
                completedAtEpochMillis = 10L,
            ),
        )
    }

    private class FakeAuthority(
        private val executeResult: VideoDownloadExecutionResult,
    ) : VideoDownloadExecutionAuthority {
        var executeCalls = 0
        var resumeCalls = 0
        var pauseCalls = 0
        var cancelCalls = 0

        override suspend fun execute(operationId: VideoDownloadOperationId, nowEpochMillis: Long): VideoDownloadExecutionResult {
            executeCalls += 1
            return executeResult
        }

        override suspend fun resume(operationId: VideoDownloadOperationId, nowEpochMillis: Long): VideoDownloadExecutionResult {
            resumeCalls += 1
            return executeResult
        }

        override fun pause(operationId: VideoDownloadOperationId, nowEpochMillis: Long): VideoDownloadExecutionResult {
            pauseCalls += 1
            return VideoDownloadExecutionResult.RequiresExplicitResume
        }

        override fun cancel(operationId: VideoDownloadOperationId, nowEpochMillis: Long): VideoDownloadExecutionResult {
            cancelCalls += 1
            return VideoDownloadExecutionResult.Cancelled
        }
    }

    private companion object {
        val OPERATION = VideoDownloadOperationId("vdo_1234567890abcdef1234567890abcdef")
    }
}
