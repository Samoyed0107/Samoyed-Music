package com.wenking.samoyedmusic.feature.video.download.platform

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class VideoDownloadPlatformArchitectureTest {
    @Test
    fun manifestDeclaresUidtAndStandardWorkManagerForegroundHostInDefaultProcess() {
        val manifest = File("src/main/AndroidManifest.xml").readText()

        assertTrue(manifest.contains("android.permission.RUN_USER_INITIATED_JOBS"))
        assertTrue(manifest.contains("android.permission.RECEIVE_BOOT_COMPLETED"))
        assertTrue(manifest.contains("android.permission.POST_NOTIFICATIONS"))
        assertTrue(manifest.contains("android.permission.FOREGROUND_SERVICE_DATA_SYNC"))
        assertTrue(manifest.contains(".feature.video.download.platform.VideoDownloadUidtJobService"))
        assertTrue(manifest.contains(".feature.video.download.platform.VideoDownloadResumeUidtJobService"))
        assertTrue(manifest.contains("android.permission.BIND_JOB_SERVICE"))
        assertTrue(manifest.contains("androidx.work.impl.foreground.SystemForegroundService"))
        assertTrue(manifest.contains("android:foregroundServiceType=\"dataSync\""))

        val uidtService = manifest.substringAfter(".feature.video.download.platform.VideoDownloadUidtJobService")
            .substringBefore("</service>")
        assertTrue(uidtService.contains("android:exported=\"false\""))
        assertFalse(uidtService.contains("android:process"))

        val resumeUidtService = manifest.substringAfter(".feature.video.download.platform.VideoDownloadResumeUidtJobService")
            .substringBefore("</service>")
        assertTrue(resumeUidtService.contains("android:exported=\"false\""))
        assertTrue(resumeUidtService.contains("android.permission.BIND_JOB_SERVICE"))
        assertFalse(resumeUidtService.contains("android:process"))

        val cancelReceiver = manifest.substringAfter(".feature.video.download.platform.VideoDownloadCancelReceiver")
            .substringBefore("/>")
        assertTrue(cancelReceiver.contains("android:exported=\"false\""))
        assertFalse(cancelReceiver.contains("android:process"))
    }

    @Test
    fun workManagerDependencyIsNarrowAndMultiprocessIsNotEnabled() {
        val catalog = File("../gradle/libs.versions.toml").readText()
        val gradle = File("build.gradle.kts").readText()
        val allMain = File("src/main").walkTopDown().filter(File::isFile).joinToString("\n") { it.readText() }

        assertTrue(catalog.contains("workRuntime = \"2.11.2\""))
        assertTrue(catalog.contains("androidx-work-runtime-ktx"))
        assertTrue(gradle.contains("implementation(libs.androidx.work.runtime.ktx)"))
        assertFalse(allMain.contains("RemoteWorkManager"))
        assertFalse(allMain.contains("androidx.work.multiprocess"))
    }

    @Test
    fun platformSourcesContainNoSecondDurableDownloadStateOrProviderSourcePayload() {
        val root = File("src/main/java/com/wenking/samoyedmusic/feature/video/download/platform")
        assertTrue(root.isDirectory)
        val source = root.walkTopDown().filter { it.isFile && it.extension == "kt" }.joinToString("\n") { it.readText() }

        assertFalse(source.contains("SharedPreferences"))
        assertFalse(source.contains("AtomicFile("))
        assertFalse(source.contains("VideoDownloadStateFile"))
        assertFalse(source.contains("managed_video_download_state.json"))
        assertFalse(source.contains("sourceCandidates"))
        assertFalse(source.contains("primaryUrl"))
        assertFalse(source.contains("backupUrl"))
        assertFalse(source.contains("Authorization"))
        assertFalse(source.contains("Cookie"))
    }

    @Test
    fun executeAndResumeHostsEstablishPlatformLifetimeBeforeCallingTheirR1Entrypoints() {
        val worker = File(
            "src/main/java/com/wenking/samoyedmusic/feature/video/download/platform/VideoDownloadCoroutineWorker.kt",
        ).readText()
        val job = File(
            "src/main/java/com/wenking/samoyedmusic/feature/video/download/platform/VideoDownloadUidtJobService.kt",
        ).readText()

        assertTrue(worker.contains("setForeground("))
        assertTrue(worker.contains("FOREGROUND_SERVICE_TYPE_DATA_SYNC"))
        assertTrue(job.contains("setNotification("))
        assertTrue(worker.indexOf("setForeground(") < worker.indexOf("executionHost.execute("))
        assertTrue(worker.lastIndexOf("setForeground(") < worker.indexOf("executionHost.resume("))
        assertTrue(job.indexOf("setNotification(") < job.indexOf("invokeOperation(operationId)"))
        assertEquals(1, Regex("executionHost\\.execute\\(").findAll(worker).count())
        assertEquals(1, Regex("executionHost\\.resume\\(").findAll(worker).count())
        assertEquals(1, Regex("executionHost\\.execute\\(").findAll(job).count())
        assertEquals(1, Regex("executionHost\\.resume\\(").findAll(job).count())
        assertEquals(1, Regex("jobFinished\\(").findAll(job).count())
        assertTrue(job.contains("AtomicBoolean"))
        assertFalse(worker.contains("KcpNavHost"))
        assertFalse(job.contains("KcpNavHost"))
    }

    @Test
    fun resumeSchedulingIsStructuralAndPayloadRemainsO1Only() {
        val scheduler = File(
            "src/main/java/com/wenking/samoyedmusic/feature/video/download/platform/AndroidVideoDownloadPlatformScheduler.kt",
        ).readText()

        assertTrue(scheduler.contains("OneTimeWorkRequestBuilder<VideoDownloadResumeCoroutineWorker>()"))
        assertTrue(scheduler.contains("VideoDownloadResumeUidtJobService::class.java"))
        assertTrue(scheduler.contains("video-download-resume:"))
        assertFalse(scheduler.contains("putBoolean"))
        assertFalse(scheduler.contains("invocation_kind"))
        assertFalse(scheduler.contains("resume=true"))
        assertFalse(scheduler.contains("providerHash"))
        assertFalse(scheduler.contains("Authorization"))
    }

    @Test
    fun workRequestUsesConnectedConstraintAndPlatformFallbackBackoffWithoutProviderDelayClaim() {
        val scheduler = File(
            "src/main/java/com/wenking/samoyedmusic/feature/video/download/platform/AndroidVideoDownloadPlatformScheduler.kt",
        ).readText()
        val contracts = File(
            "src/main/java/com/wenking/samoyedmusic/feature/video/download/platform/VideoDownloadPlatformContracts.kt",
        ).readText()

        assertTrue(scheduler.contains("NetworkType.CONNECTED"))
        assertTrue(scheduler.contains(".setBackoffCriteria("))
        assertTrue(scheduler.contains("VIDEO_DOWNLOAD_PLATFORM_FALLBACK_BACKOFF_MILLIS"))
        assertTrue(contracts.contains("not provider Retry-After evidence"))
    }
}
