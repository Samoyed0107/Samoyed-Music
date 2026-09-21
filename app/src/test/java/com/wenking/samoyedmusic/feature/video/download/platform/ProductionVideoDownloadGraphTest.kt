package com.wenking.samoyedmusic.feature.video.download.platform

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
