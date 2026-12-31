package com.wenking.samoyedmusic.feature.video.download.platform

import android.app.NotificationManager
import com.wenking.samoyedmusic.core.model.RemoteCatalogEntityKind
import com.wenking.samoyedmusic.core.model.RemoteCatalogProvider
import com.wenking.samoyedmusic.core.model.RemoteCatalogRef
import com.wenking.samoyedmusic.core.model.VideoRendition
import com.wenking.samoyedmusic.feature.video.download.VideoDownloadAttempt
import com.wenking.samoyedmusic.feature.video.download.VideoDownloadAttemptPhase
import com.wenking.samoyedmusic.feature.video.download.VideoDownloadExecutionResult
import com.wenking.samoyedmusic.feature.video.download.VideoDownloadIdentity
import com.wenking.samoyedmusic.feature.video.download.VideoDownloadPresentation
import com.wenking.samoyedmusic.feature.video.download.VideoDownloadStorageLayout
import java.io.File
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ProductionVideoDownloadGraphTest {
    private val context get() = RuntimeEnvironment.getApplication()
    private val videoDownloadRoot get() = File(context.noBackupFilesDir, "video_download")

    @Before
    fun cleanBefore() {
        ProductionVideoDownloadGraph.resetForTest()
        videoDownloadRoot.deleteRecursively()
    }

    @After
    fun cleanAfter() {
        ProductionVideoDownloadGraph.resetForTest()
        videoDownloadRoot.deleteRecursively()
    }

    @Test
    @Config(sdk = [29, 33, 34])
    fun reconstructedRuntimeReadsR1DurableTruthUsingOnlyStableOperationIdentity() = runBlocking {
        val storageA = VideoDownloadStorageLayout(context.noBackupFilesDir)
        val first = ProductionVideoDownloadGraph.createRuntime(context)
        val rendition = rendition()
        val identity = VideoDownloadIdentity.from(rendition, rendition.filesize)
        val pausedAttempt = VideoDownloadAttempt(
            operationId = OPERATION_RECONSTRUCTION,
            managedVideoDownloadId = identity.managedVideoDownloadId,
            identity = identity,
            presentation = VideoDownloadPresentation("Reconstruction MV", 120_000L),
            partialPath = storageA.partialFile(identity.managedVideoDownloadId).absolutePath,
            phase = VideoDownloadAttemptPhase.Paused,
            updatedAtEpochMillis = 2L,
        )
        first.repository.putAttempt(pausedAttempt)
        val runtimeASnapshot = requireNotNull(first.repository.getAttemptByOperationId(OPERATION_RECONSTRUCTION))

        assertEquals(OPERATION_RECONSTRUCTION, runtimeASnapshot.operationId)
        assertEquals(identity.managedVideoDownloadId, runtimeASnapshot.managedVideoDownloadId)
        assertEquals(VideoDownloadAttemptPhase.Paused, runtimeASnapshot.phase)
        assertNull(runtimeASnapshot.partial)
        assertTrue(storageA.stateFile.isFile)
        assertTrue(storageA.stateFile.length() > 0L)

        val reconstructed = ProductionVideoDownloadGraph.createRuntime(context)
        val storageB = VideoDownloadStorageLayout(context.noBackupFilesDir)
        assertNotSame(first, reconstructed)
        assertNotSame(first.repository, reconstructed.repository)
        assertEquals(storageA.stateFile.canonicalFile, storageB.stateFile.canonicalFile)
        val runtimeBSnapshot = requireNotNull(
            reconstructed.repository.getAttemptByOperationId(OPERATION_RECONSTRUCTION),
        )
        assertEquals(OPERATION_RECONSTRUCTION, runtimeBSnapshot.operationId)
        assertEquals(identity.managedVideoDownloadId, runtimeBSnapshot.managedVideoDownloadId)
        assertEquals(VideoDownloadAttemptPhase.Paused, runtimeBSnapshot.phase)
        assertNull(runtimeBSnapshot.partial)

        val result = reconstructed.executionAuthority.execute(OPERATION_RECONSTRUCTION, 3L)

        assertTrue(result is VideoDownloadExecutionResult.RequiresExplicitResume)
        assertEquals(
            VideoDownloadAttemptPhase.Paused,
            reconstructed.repository.getAttemptByOperationId(OPERATION_RECONSTRUCTION)?.phase,
        )
    }

    @Test
    @Config(sdk = [29, 32, 33, 34])
    fun foregroundNotificationUsesChannelAndOperationSpecificCancelAction() {
        val notification = VideoDownloadNotificationFactory(context).running(OPERATION_A, null)
        val manager = requireNotNull(context.getSystemService(NotificationManager::class.java))
        assertEquals(VIDEO_DOWNLOAD_NOTIFICATION_CHANNEL_ID, notification.channelId)
        assertEquals(NotificationManager.IMPORTANCE_LOW, manager.getNotificationChannel(notification.channelId).importance)
        val intent = shadowOf(notification.actions.single().actionIntent).savedIntent
        assertEquals(VideoDownloadCancelReceiver::class.java.name, intent.component?.className)
        assertEquals(VIDEO_DOWNLOAD_CANCEL_ACTION, intent.action)
        assertEquals(OPERATION_A.value, intent.data?.lastPathSegment)
        assertEquals(OPERATION_A.value, intent.getStringExtra(VIDEO_DOWNLOAD_OPERATION_ID_KEY))
    }

    @Test
    fun notificationIdRegistryExplicitlyProbesCollisionsBetweenConcurrentOperations() {
        val registry = VideoDownloadNotificationIdRegistry { 9000 }
        val first = registry.acquire(OPERATION_A)
        val second = registry.acquire(OPERATION_B)

        assertEquals(9000, first)
        assertTrue(second != first)
        assertEquals(first, registry.acquire(OPERATION_A))

        registry.release(OPERATION_A)
        assertEquals(first, registry.acquire(OPERATION_A))
        registry.release(OPERATION_A)
        registry.release(OPERATION_A)
        assertEquals(9000, registry.acquire(OPERATION_A))
    }

    @Test
    fun onlyUserResumeCanAuthorizeAnotherBudgetForFailedLiteOperation() = runBlocking {
        // Robolectric's Android AtomicFile rename-over-existing behavior differs on Windows.
        // Keep the production codec/repository and graph, with a deterministic disk boundary.
        val repository = com.wenking.samoyedmusic.feature.video.download.AtomicFileVideoDownloadRepository(
            com.wenking.samoyedmusic.feature.video.download.MemoryVideoDownloadStateFile(),
        )
        val runtime = ProductionVideoDownloadGraph.createRuntime(context, repository)
        val lite = rendition().copy(
            videoRef = RemoteCatalogRef(RemoteCatalogProvider.Kugou, RemoteCatalogEntityKind.Video, "448812"),
            providerHash = "a".repeat(32), backend = com.wenking.samoyedmusic.core.remote.KugouBackend.LITE,
            liteSearchMvHash = "b".repeat(32),
        )
        val attempt = runtime.lifecycleCoordinator.admit(lite, VideoDownloadPresentation("Lite retry", 1), 1)
        runtime.repository.replaceAttempt(attempt.managedVideoDownloadId, attempt.copy(
            phase = VideoDownloadAttemptPhase.FailedTransfer, sourceRefreshFailures = 3,
            failureDetail = "Network retry budget exhausted",
        ))
        assertEquals(VideoDownloadAttemptPhase.FailedTransfer, runtime.repository.getAttemptByOperationId(attempt.operationId)!!.phase)
        val redelivered = runtime.executionAuthority.resume(attempt.operationId, 2)
        assertTrue("Result=$redelivered; snapshot=${runtime.repository.getAttemptByOperationId(attempt.operationId)}", redelivered is VideoDownloadExecutionResult.TerminalFailure)
        assertEquals(3, runtime.repository.getAttemptByOperationId(attempt.operationId)!!.sourceRefreshFailures)
        runtime.scheduleUserResume(attempt.operationId)
        assertEquals(VideoDownloadAttemptPhase.Paused, runtime.repository.getAttemptByOperationId(attempt.operationId)!!.phase)
        assertEquals(3, runtime.repository.getAttemptByOperationId(attempt.operationId)!!.sourceRefreshFailures)
    }

    private fun rendition() = VideoRendition(
        videoRef = RemoteCatalogRef(RemoteCatalogProvider.Kugou, RemoteCatalogEntityKind.Video, "video-platform-reconstruction"),
        providerFamily = RemoteCatalogProvider.Kugou,
        codecFamily = "AVC_H264",
        providerTier = "hd",
        width = 1280,
        height = 720,
        bitrate = 1_000_000L,
        filesize = 8L,
        providerHash = "platform-reconstruction-hash",
        containerFamily = "mp4",
    )

    private companion object {
        val OPERATION_RECONSTRUCTION =
            com.wenking.samoyedmusic.feature.video.download.VideoDownloadOperationId("vdo_reconstruction_paused_operation")
        val OPERATION_A = com.wenking.samoyedmusic.feature.video.download.VideoDownloadOperationId("vdo_cccccccccccccccccccccccccccccccc")
        val OPERATION_B = com.wenking.samoyedmusic.feature.video.download.VideoDownloadOperationId("vdo_dddddddddddddddddddddddddddddddd")
    }
}
