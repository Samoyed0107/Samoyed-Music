package com.wenking.samoyedmusic.feature.video.download.platform

import android.app.job.JobInfo
import android.app.job.JobScheduler
import android.content.Context
import android.os.Build
import android.net.NetworkCapabilities
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequest
import com.wenking.samoyedmusic.feature.video.download.VideoDownloadOperationId
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
class VideoDownloadPlatformSchedulerTest {
    private val context: Context get() = RuntimeEnvironment.getApplication()

    @Test
    @Config(sdk = [34])
    fun uidtJobInfoIsUserInitiatedPersistedNetworkedAndCarriesOnlyO1() {
        val jobId = stableVideoDownloadJobId(OPERATION_A)
        val job = buildVideoDownloadUidtJobInfo(context, OPERATION_A, jobId)
        val resumeJob = buildVideoDownloadUidtJobInfo(
            context,
            OPERATION_A,
            jobId,
            VideoDownloadUidtInvocation.Resume,
        )

        assertTrue(job.isUserInitiated)
        assertTrue(job.isPersisted)
        val requiredNetwork = requireNotNull(job.requiredNetwork)
        assertTrue(requiredNetwork.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET))
        assertFalse(requiredNetwork.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED))
        assertEquals(setOf(VIDEO_DOWNLOAD_OPERATION_ID_KEY), job.extras.keySet())
        assertEquals(OPERATION_A.value, job.extras.getString(VIDEO_DOWNLOAD_OPERATION_ID_KEY))
        assertEquals(VIDEO_DOWNLOAD_PLATFORM_FALLBACK_BACKOFF_MILLIS, job.initialBackoffMillis)
        assertEquals(VideoDownloadUidtJobService::class.java.name, job.service.className)
        assertEquals(VideoDownloadResumeUidtJobService::class.java.name, resumeJob.service.className)
        assertEquals(setOf(VIDEO_DOWNLOAD_OPERATION_ID_KEY), resumeJob.extras.keySet())
        assertEquals(OPERATION_A.value, resumeJob.extras.getString(VIDEO_DOWNLOAD_OPERATION_ID_KEY))
        assertFalse(job.requiredNetwork!!.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_VPN))
        assertFalse(resumeJob.requiredNetwork!!.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_VPN))
        assertEquals(VideoDownloadUidtInvocation.Execute, videoDownloadUidtInvocationFromJob(job))
        assertEquals(VideoDownloadUidtInvocation.Resume, videoDownloadUidtInvocationFromJob(resumeJob))
    }

    @Test
    @Config(sdk = [34])
    fun uidtJobAllowsVpnAndReschedulesLegacyNotVpnPendingJob() {
        val jobs = FakeUidtGateway()
        val work = FakeWorkGateway()
        val jobId = stableVideoDownloadJobId(OPERATION_A)
        val staleVpnBlocked = JobInfo.Builder(
            jobId,
            android.content.ComponentName(context, VideoDownloadUidtJobService::class.java),
        )
            .setRequiredNetwork(
                android.net.NetworkRequest.Builder()
                    .addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
                    .addCapability(NetworkCapabilities.NET_CAPABILITY_NOT_VPN)
                    .build(),
            )
            .setExtras(
                android.os.PersistableBundle().apply {
                    putString(VIDEO_DOWNLOAD_OPERATION_ID_KEY, OPERATION_A.value)
                },
            )
            .build()
        jobs.pending[jobId] = staleVpnBlocked

        val scheduler = AndroidVideoDownloadPlatformScheduler(context, 34, jobs, work)
        val result = scheduler.schedule(OPERATION_A)

        assertTrue(result is VideoDownloadScheduleResult.Scheduled)
        assertEquals(1, jobs.scheduleCalls)
        val replaced = requireNotNull(jobs.pending[jobId])
        assertFalse(replaced.requiredNetwork!!.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_VPN))
        assertTrue(scheduler.schedule(OPERATION_A) is VideoDownloadScheduleResult.AlreadyScheduled)
        assertEquals(1, jobs.scheduleCalls)
    }

    @Test
    fun stableJobIdAndUniqueWorkIdentityPreserveO1WithoutPretendingHashesCannotCollide() {
        assertEquals(stableVideoDownloadJobId(OPERATION_A), stableVideoDownloadJobId(OPERATION_A))
        assertNotEquals(stableVideoDownloadJobId(OPERATION_A), stableVideoDownloadJobId(OPERATION_B))
        assertEquals("video-download:${OPERATION_A.value}", videoDownloadUniqueWorkName(OPERATION_A))
        assertEquals("video-download-resume:${OPERATION_A.value}", videoDownloadResumeUniqueWorkName(OPERATION_A))
        assertEquals(OPERATION_A, videoDownloadOperationIdFromData(videoDownloadWorkerData(OPERATION_A)))
        assertEquals(setOf(VIDEO_DOWNLOAD_OPERATION_ID_KEY), videoDownloadWorkerData(OPERATION_A).keyValueMap.keys)
    }

    @Test
    @Config(sdk = [34])
    fun sameO1ExecuteToResumeReplacesStructurallyAndRepeatedResumeIsIdempotent() {
        val jobs = FakeUidtGateway()
        val work = FakeWorkGateway()
        val scheduler = AndroidVideoDownloadPlatformScheduler(
            context = context,
            sdkInt = 34,
            uidtGateway = jobs,
            workGateway = work,
            jobIdFor = { 7010 },
        )

        assertTrue(scheduler.schedule(OPERATION_A) is VideoDownloadScheduleResult.Scheduled)
        assertEquals(VideoDownloadUidtInvocation.Execute, videoDownloadUidtInvocationFromJob(requireNotNull(jobs.pending[7010])))

        assertTrue(scheduler.scheduleResume(OPERATION_A) is VideoDownloadScheduleResult.Scheduled)
        assertEquals(2, jobs.scheduleCalls)
        val resumeJob = requireNotNull(jobs.pending[7010])
        assertEquals(OPERATION_A, videoDownloadOperationIdFromJob(resumeJob))
        assertEquals(VideoDownloadUidtInvocation.Resume, videoDownloadUidtInvocationFromJob(resumeJob))

        assertTrue(scheduler.scheduleResume(OPERATION_A) is VideoDownloadScheduleResult.AlreadyScheduled)
        assertEquals(2, jobs.scheduleCalls)
        assertTrue(scheduler.schedule(OPERATION_A) is VideoDownloadScheduleResult.AlreadyScheduled)
        assertEquals(2, jobs.scheduleCalls)
    }

    @Test
    @Config(sdk = [34])
    fun resumeStillFailsClosedOnDifferentO1IntegerCollision() {
        val jobs = FakeUidtGateway()
        val work = FakeWorkGateway()
        val scheduler = AndroidVideoDownloadPlatformScheduler(context, 34, jobs, work, jobIdFor = { 7011 })
        jobs.pending[7011] = buildVideoDownloadUidtJobInfo(context, OPERATION_B, 7011, VideoDownloadUidtInvocation.Resume)

        val collision = scheduler.scheduleResume(OPERATION_A)

        assertTrue(collision is VideoDownloadScheduleResult.Rejected)
        assertEquals(VideoDownloadScheduleRejection.JobIdCollision, (collision as VideoDownloadScheduleResult.Rejected).reason)
        assertEquals(0, jobs.scheduleCalls)
        assertEquals(OPERATION_B, videoDownloadOperationIdFromJob(requireNotNull(jobs.pending[7011])))
    }

    @Test
    @Config(sdk = [34])
    fun repeatedUidtScheduleIsIdempotentAndCollisionRejectsWithoutReplacingOtherO1() {
        val jobs = FakeUidtGateway()
        val work = FakeWorkGateway()
        val scheduler = AndroidVideoDownloadPlatformScheduler(
            context = context,
            sdkInt = 34,
            uidtGateway = jobs,
            workGateway = work,
            jobIdFor = { 7001 },
        )

        assertTrue(scheduler.schedule(OPERATION_A) is VideoDownloadScheduleResult.Scheduled)
        assertTrue(scheduler.schedule(OPERATION_A) is VideoDownloadScheduleResult.AlreadyScheduled)
        assertEquals(1, jobs.scheduleCalls)

        val collision = scheduler.schedule(OPERATION_B)
        assertTrue(collision is VideoDownloadScheduleResult.Rejected)
        assertEquals(VideoDownloadScheduleRejection.JobIdCollision, (collision as VideoDownloadScheduleResult.Rejected).reason)
        assertEquals(1, jobs.scheduleCalls)
        assertEquals(0, work.enqueueCalls)
    }

    @Test
    @Config(sdk = [34])
    fun collidingUidtSchedulesAcrossSchedulerInstancesAreCheckAndEffectSerialized() {
        val jobs = RacingUidtGateway()
        val work = FakeWorkGateway()
        val first = AndroidVideoDownloadPlatformScheduler(context, 34, jobs, work, jobIdFor = { 7003 })
        val second = AndroidVideoDownloadPlatformScheduler(context, 34, jobs, work, jobIdFor = { 7003 })
        val results = java.util.Collections.synchronizedList(mutableListOf<VideoDownloadScheduleResult>())
        val start = CountDownLatch(1)
        val done = CountDownLatch(2)

        Thread {
            start.await()
            results += first.schedule(OPERATION_A)
            done.countDown()
        }.start()
        Thread {
            start.await()
            results += second.schedule(OPERATION_B)
            done.countDown()
        }.start()

        start.countDown()
        assertTrue(done.await(2, TimeUnit.SECONDS))
        assertEquals(1, jobs.scheduleCalls)
        assertEquals(1, results.count { it is VideoDownloadScheduleResult.Scheduled })
        assertEquals(1, results.count { it is VideoDownloadScheduleResult.Rejected })
        assertTrue(results.filterIsInstance<VideoDownloadScheduleResult.Rejected>().all {
            it.reason == VideoDownloadScheduleRejection.JobIdCollision
        })
    }

    @Test
    @Config(sdk = [34])
    fun rejectedUidtScheduleNeverSilentlyFallsBackToWorkManager() {
        val jobs = FakeUidtGateway(scheduleResult = JobScheduler.RESULT_FAILURE)
        val work = FakeWorkGateway()
        val scheduler = AndroidVideoDownloadPlatformScheduler(context, 34, jobs, work)

        val result = scheduler.schedule(OPERATION_A)

        assertTrue(result is VideoDownloadScheduleResult.Rejected)
        assertEquals(VideoDownloadScheduleRejection.PlatformRejected, (result as VideoDownloadScheduleResult.Rejected).reason)
        assertEquals(0, work.enqueueCalls)
    }

    @Test
    @Config(sdk = [34])
    fun rejectedUidtResumeNeverSilentlyFallsBackToWorkManager() {
        val jobs = FakeUidtGateway(scheduleResult = JobScheduler.RESULT_FAILURE)
        val work = FakeWorkGateway()
        val scheduler = AndroidVideoDownloadPlatformScheduler(context, 34, jobs, work)

        val result = scheduler.scheduleResume(OPERATION_A)

        assertTrue(result is VideoDownloadScheduleResult.Rejected)
        assertEquals(VideoDownloadScheduleRejection.PlatformRejected, (result as VideoDownloadScheduleResult.Rejected).reason)
        assertEquals(0, work.enqueueCalls)
    }

    @Test
    @Config(sdk = [34])
    fun api34Through36ResumeAlwaysUsesResumeUidtEndpoint() {
        listOf(34, 35, 36).forEach { sdk ->
            val jobs = FakeUidtGateway()
            val work = FakeWorkGateway()
            val scheduler = AndroidVideoDownloadPlatformScheduler(context, sdk, jobs, work)

            assertTrue(scheduler.scheduleResume(OPERATION_A) is VideoDownloadScheduleResult.Scheduled)
            assertEquals(1, jobs.scheduleCalls)
            assertEquals(0, work.enqueueCalls)
            assertEquals(
                VideoDownloadUidtInvocation.Resume,
                videoDownloadUidtInvocationFromJob(requireNotNull(jobs.pending[stableVideoDownloadJobId(OPERATION_A)])),
            )
        }
    }

    @Test
    @Config(sdk = [29, 30, 31, 32, 33])
    fun compatibilityRouteUsesOneUniqueWorkIdentityWithKeepAndNeverTouchesUidt() {
        val jobs = FakeUidtGateway()
        val work = FakeWorkGateway()
        val scheduler = AndroidVideoDownloadPlatformScheduler(context, Build.VERSION.SDK_INT, jobs, work)

        assertTrue(scheduler.schedule(OPERATION_A) is VideoDownloadScheduleResult.Scheduled)
        assertTrue(scheduler.schedule(OPERATION_A) is VideoDownloadScheduleResult.Scheduled)

        assertEquals(0, jobs.scheduleCalls)
        assertEquals(2, work.enqueueCalls)
        assertTrue(work.names.all { it == videoDownloadUniqueWorkName(OPERATION_A) })
        assertTrue(work.policies.all { it == ExistingWorkPolicy.KEEP })
        assertEquals(2, work.requests.size)
        assertTrue(work.requests.all { VideoDownloadCoroutineWorker::class.java.name in it.tags })
    }

    @Test
    @Config(sdk = [29, 30, 31, 32, 33])
    fun compatibilityRouteResumeUsesSeparateBoundedUniqueWorkAndCancelsOnlyStaleNormalWork() {
        val jobs = FakeUidtGateway()
        val work = FakeWorkGateway()
        val scheduler = AndroidVideoDownloadPlatformScheduler(context, Build.VERSION.SDK_INT, jobs, work)

        assertTrue(scheduler.schedule(OPERATION_A) is VideoDownloadScheduleResult.Scheduled)
        assertTrue(scheduler.scheduleResume(OPERATION_A) is VideoDownloadScheduleResult.Scheduled)
        assertTrue(scheduler.scheduleResume(OPERATION_A) is VideoDownloadScheduleResult.Scheduled)

        assertEquals(0, jobs.scheduleCalls)
        assertEquals(
            listOf(
                videoDownloadUniqueWorkName(OPERATION_A),
                videoDownloadResumeUniqueWorkName(OPERATION_A),
                videoDownloadResumeUniqueWorkName(OPERATION_A),
            ),
            work.names,
        )
        assertTrue(work.policies.all { it == ExistingWorkPolicy.KEEP })
        assertEquals(
            listOf(videoDownloadUniqueWorkName(OPERATION_A), videoDownloadUniqueWorkName(OPERATION_A)),
            work.cancelledNames,
        )
        assertEquals(setOf(VIDEO_DOWNLOAD_OPERATION_ID_KEY), videoDownloadWorkerData(OPERATION_A).keyValueMap.keys)
        assertTrue(work.requests.drop(1).all { VideoDownloadResumeCoroutineWorker::class.java.name in it.tags })
    }

    @Test
    @Config(sdk = [34])
    fun cancelVerifiesUidtOwnershipBeforeCancellingPlatformJob() {
        val jobs = FakeUidtGateway()
        val work = FakeWorkGateway()
        val scheduler = AndroidVideoDownloadPlatformScheduler(
            context = context,
            sdkInt = 34,
            uidtGateway = jobs,
            workGateway = work,
            jobIdFor = { 7002 },
        )
        jobs.pending[7002] = buildVideoDownloadUidtJobInfo(context, OPERATION_B, 7002)

        scheduler.cancelScheduledExecution(OPERATION_A)
        assertTrue(jobs.cancelled.isEmpty())

        jobs.pending[7002] = buildVideoDownloadUidtJobInfo(context, OPERATION_A, 7002)
        scheduler.cancelScheduledExecution(OPERATION_A)
        assertEquals(listOf(7002), jobs.cancelled)
        assertEquals(0, work.cancelCalls)

        jobs.pending[7002] = buildVideoDownloadUidtJobInfo(
            context,
            OPERATION_A,
            7002,
            VideoDownloadUidtInvocation.Resume,
        )
        scheduler.cancelScheduledExecution(OPERATION_A)
        assertEquals(listOf(7002, 7002), jobs.cancelled)
    }

    @Test
    @Config(sdk = [29, 30, 31, 32, 33])
    fun compatibilityRouteCancelTargetsBothBoundedStructuralWorkIdentities() {
        val jobs = FakeUidtGateway()
        val work = FakeWorkGateway()
        val scheduler = AndroidVideoDownloadPlatformScheduler(context, Build.VERSION.SDK_INT, jobs, work)

        scheduler.cancelScheduledExecution(OPERATION_A)

        assertEquals(0, jobs.cancelled.size)
        assertEquals(2, work.cancelCalls)
        assertEquals(
            listOf(videoDownloadUniqueWorkName(OPERATION_A), videoDownloadResumeUniqueWorkName(OPERATION_A)),
            work.cancelledNames,
        )
    }

    @Test
    @Config(sdk = [34])
    fun schedulerPayloadContainsNoTransientProviderEvidence() {
        val payloadText = buildString {
            append(videoDownloadWorkerData(OPERATION_A).keyValueMap)
            append(buildVideoDownloadUidtJobInfo(context, OPERATION_A, 7004, VideoDownloadUidtInvocation.Resume).extras)
            append(OPERATION_A.value)
        }
        listOf(
            "http://",
            "https://",
            "cookie",
            "authorization",
            "bearer",
            "token=",
            "resume=true",
            "invocation_kind",
            "phase=paused",
        ).forEach { forbidden ->
            assertFalse(payloadText.lowercase().contains(forbidden))
        }
    }

    private class FakeUidtGateway(
        private val scheduleResult: Int = JobScheduler.RESULT_SUCCESS,
    ) : VideoDownloadUidtSchedulerGateway {
        val pending = mutableMapOf<Int, JobInfo>()
        val cancelled = mutableListOf<Int>()
        var scheduleCalls = 0

        override fun getPendingJob(jobId: Int): JobInfo? = pending[jobId]

        override fun schedule(jobInfo: JobInfo): Int {
            scheduleCalls += 1
            if (scheduleResult == JobScheduler.RESULT_SUCCESS) pending[jobInfo.id] = jobInfo
            return scheduleResult
        }

        override fun cancel(jobId: Int) {
            cancelled += jobId
            pending.remove(jobId)
        }
    }

    private class RacingUidtGateway : VideoDownloadUidtSchedulerGateway {
        private val pending = mutableMapOf<Int, JobInfo>()
        private val competingEmptyLookups = CountDownLatch(2)
        var scheduleCalls = 0
            private set

        override fun getPendingJob(jobId: Int): JobInfo? {
            val snapshot = synchronized(this) { pending[jobId] }
            if (snapshot == null) {
                competingEmptyLookups.countDown()
                competingEmptyLookups.await(100, TimeUnit.MILLISECONDS)
            }
            return snapshot
        }

        @Synchronized
        override fun schedule(jobInfo: JobInfo): Int {
            scheduleCalls += 1
            pending[jobInfo.id] = jobInfo
            return JobScheduler.RESULT_SUCCESS
        }

        @Synchronized
        override fun cancel(jobId: Int) {
            pending.remove(jobId)
        }
    }

    private class FakeWorkGateway : VideoDownloadWorkSchedulerGateway {
        var enqueueCalls = 0
        var cancelCalls = 0
        val names = mutableListOf<String>()
        val policies = mutableListOf<ExistingWorkPolicy>()
        val requests = mutableListOf<OneTimeWorkRequest>()
        val cancelledNames = mutableListOf<String>()

        override fun enqueueUniqueWork(name: String, policy: ExistingWorkPolicy, request: OneTimeWorkRequest) {
            enqueueCalls += 1
            names += name
            policies += policy
            requests += request
        }

        override fun cancelUniqueWork(name: String) {
            cancelCalls += 1
            cancelledNames += name
        }
    }

    private companion object {
        val OPERATION_A = VideoDownloadOperationId("vdo_aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa")
        val OPERATION_B = VideoDownloadOperationId("vdo_bbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbb")
    }
}
