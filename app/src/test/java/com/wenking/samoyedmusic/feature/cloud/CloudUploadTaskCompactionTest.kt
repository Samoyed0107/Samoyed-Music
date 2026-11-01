package com.wenking.samoyedmusic.feature.cloud

import com.wenking.samoyedmusic.feature.cloud.provider.CloudUploadLocalAsset
import com.wenking.samoyedmusic.feature.cloud.provider.CloudUploadPhase
import org.junit.Assert.assertEquals
import org.junit.Test

class CloudUploadTaskCompactionTest {
    @Test
    fun duplicateFailedRowsCollapseToLatestLogicalRowAndAccumulateFailures() {
        val first = task(taskId = "old", phase = CloudUploadPhase.Failed)
        val retry = task(taskId = "retry", phase = CloudUploadPhase.Failed)

        val compacted = compactPersistedUploadTasks(listOf(first, retry))

        assertEquals(1, compacted.size)
        assertEquals("retry", compacted.single().taskId)
        assertEquals(2, compacted.single().failureCount)
        assertEquals(CloudUploadPhase.Failed, compacted.single().phase)
    }

    @Test
    fun latestSuccessKeepsHistoricalFailureCountWithoutDuplicateRow() {
        val failed = task(taskId = "old", phase = CloudUploadPhase.Failed, failureCount = 2)
        val succeeded = task(taskId = "retry", phase = CloudUploadPhase.Succeeded)

        val compacted = compactPersistedUploadTasks(listOf(failed, succeeded))

        assertEquals(1, compacted.size)
        assertEquals("retry", compacted.single().taskId)
        assertEquals(2, compacted.single().failureCount)
        assertEquals(CloudUploadPhase.Succeeded, compacted.single().phase)
    }

    private fun task(
        taskId: String,
        phase: CloudUploadPhase,
        failureCount: Int = 0,
    ) = CloudUploadTask(
        taskId = taskId,
        accountNativeId = "1001",
        namespaceToken = "lite",
        admittedGeneration = 1L,
        asset = CloudUploadLocalAsset(
            stableAssetId = "external:1",
            contentLocation = "content://media/external/audio/media/1",
            displayName = "Song",
            artist = "Artist",
            extension = "mp3",
            expectedSizeBytes = 2_344_650L,
            durationMs = 180_000L,
            providerAlbumAudioId = null,
        ),
        phase = phase,
        failureCount = failureCount,
    )
}
