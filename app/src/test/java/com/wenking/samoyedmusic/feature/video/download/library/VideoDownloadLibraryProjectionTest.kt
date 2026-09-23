package com.wenking.samoyedmusic.feature.video.download.library

import com.wenking.samoyedmusic.core.model.RemoteCatalogEntityKind
import com.wenking.samoyedmusic.core.model.RemoteCatalogProvider
import com.wenking.samoyedmusic.core.model.RemoteCatalogRef
import com.wenking.samoyedmusic.core.model.VideoRendition
import com.wenking.samoyedmusic.feature.video.download.CompletedVideoDownload
import com.wenking.samoyedmusic.feature.video.download.VideoDownloadAttempt
import com.wenking.samoyedmusic.feature.video.download.VideoDownloadAttemptPhase
import com.wenking.samoyedmusic.feature.video.download.VideoDownloadPartialDescriptor
import com.wenking.samoyedmusic.feature.video.download.VideoDownloadIdentity
import com.wenking.samoyedmusic.feature.video.download.VideoDownloadOperationId
import com.wenking.samoyedmusic.feature.video.download.VideoDownloadPersistentState
import com.wenking.samoyedmusic.feature.video.download.VideoDownloadPresentation
import com.wenking.samoyedmusic.feature.video.download.VideoPublishedAsset
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class VideoDownloadLibraryProjectionTest {
    @Test
    fun activeO1ProjectsWithoutCompletedRecordAndUsesOnlyCheckpointProgress() {
        val base = completed(operation = "vdo_library_active_0001", videoId = "active", expectedTotalBytes = 8L)
        val attempt = VideoDownloadAttempt(
            operationId = base.operationId,
            managedVideoDownloadId = base.managedVideoDownloadId,
            identity = base.identity,
            presentation = base.presentation,
            partialPath = "/private/active.part",
            phase = VideoDownloadAttemptPhase.TransferInProgress,
            partial = VideoDownloadPartialDescriptor(base.identity, 8L, 3L),
            updatedAtEpochMillis = 11L,
        )
        val content = projector().project(VideoDownloadPersistentState(
            activeAttemptsById = mapOf(attempt.managedVideoDownloadId to attempt),
        )) as VideoDownloadLibraryState.Content

        assertEquals(emptyList<DownloadedVideoLibraryItem>(), content.rows)
        assertEquals(base.operationId, content.activeRows.single().operationId)
        assertEquals(3L, content.activeRows.single().bytesStored)
        assertEquals(8L, content.activeRows.single().totalBytes)
        assertEquals(3f / 8f, content.activeRows.single().fraction)
    }

    @Test
    fun unknownTotalAndAbsentCheckpointNeverFabricateProgress() {
        val base = completed(operation = "vdo_library_active_0002", videoId = "unknown", expectedTotalBytes = null)
        val attempt = VideoDownloadAttempt(
            operationId = base.operationId,
            managedVideoDownloadId = base.managedVideoDownloadId,
            identity = base.identity,
            presentation = base.presentation,
            partialPath = "/private/unknown.part",
            phase = VideoDownloadAttemptPhase.Ready,
            updatedAtEpochMillis = 12L,
        )
        val bytesOnly = (projector().project(VideoDownloadPersistentState(
            activeAttemptsById = mapOf(attempt.managedVideoDownloadId to attempt.copy(
                partial = VideoDownloadPartialDescriptor(base.identity, null, 3L),
            )),
        )) as VideoDownloadLibraryState.Content).activeRows.single()
        val row = (projector().project(VideoDownloadPersistentState(
            activeAttemptsById = mapOf(attempt.managedVideoDownloadId to attempt),
        )) as VideoDownloadLibraryState.Content).activeRows.single()

        assertEquals(3L, bytesOnly.bytesStored)
        assertEquals(null, bytesOnly.fraction)
        assertEquals(null, row.bytesStored)
        assertEquals(null, row.totalBytes)
        assertEquals(null, row.fraction)
    }

    @Test
    fun durableCompletionMovesSameO1BetweenSections() {
        val base = completed(operation = "vdo_library_transition_0001", videoId = "transition")
        val attempt = VideoDownloadAttempt(
            operationId = base.operationId,
            managedVideoDownloadId = base.managedVideoDownloadId,
            identity = base.identity,
            presentation = base.presentation,
            partialPath = "/private/transition.part",
            phase = VideoDownloadAttemptPhase.Ready,
            updatedAtEpochMillis = 1L,
        )
        val before = projector().project(VideoDownloadPersistentState(
            activeAttemptsById = mapOf(attempt.managedVideoDownloadId to attempt),
        )) as VideoDownloadLibraryState.Content
        val after = projector().project(stateOf(base)) as VideoDownloadLibraryState.Content

        assertEquals(listOf(base.operationId), before.activeRows.map { it.operationId })
        assertEquals(emptyList<DownloadedVideoLibraryItem>(), before.rows)
        assertEquals(emptyList<VideoDownloadActiveItem>(), after.activeRows)
        assertEquals(listOf(base.operationId), after.rows.map { it.operationId })
    }
    @Test
    fun zeroCompletedProjectsEmpty() {
        val result = projector().project(VideoDownloadPersistentState())

        assertEquals(VideoDownloadLibraryState.Empty, result)
    }

    @Test
    fun oneCompletedProjectsExactO1AndOnlyDurableMetadata() {
        val completed = completed(
            operation = "vdo_library_operation_0001",
            videoId = "video-one",
            width = 1920,
            height = 1080,
            codec = "AVC_H264",
            container = "mp4",
            bitrate = 2_400_000L,
            declaredFileSize = 24_000L,
            expectedTotalBytes = 24_000L,
            byteSize = 24_000L,
            completedAt = 77L,
        )

        val content = projector().project(stateOf(completed)) as VideoDownloadLibraryState.Content
        val row = content.rows.single()

        assertEquals(completed.operationId, row.operationId)
        assertEquals(completed.identity.videoRef, row.videoRef)
        assertEquals(completed.presentation.title, row.title)
        assertEquals(completed.presentation.durationMs, row.durationMs)
        assertEquals(completed.identity.rendition, row.rendition)
        assertEquals(1920, row.rendition.width)
        assertEquals(1080, row.rendition.height)
        assertEquals("AVC_H264", row.rendition.codecFamily)
        assertEquals("mp4", row.rendition.containerFamily)
        assertEquals(2_400_000L, row.rendition.bitrate)
        assertEquals(24_000L, row.rendition.declaredFileSize)
        assertEquals(completed.identity.expectedTotalBytes, row.expectedTotalBytes)
        assertEquals(completed.asset, row.publishedAsset)
        assertEquals(24_000L, row.publishedAsset.byteSize)
        assertEquals(77L, row.completedAtEpochMillis)

        val fields = DownloadedVideoLibraryItem::class.java.declaredFields.map { it.name }.toSet()
        assertFalse("artist" in fields)
        assertFalse("album" in fields)
        assertFalse("artwork" in fields)
        assertFalse("artworkUrl" in fields)
        assertFalse("relationSong" in fields)
        assertFalse("relationSongKey" in fields)
        assertFalse("sourceUrl" in fields)
    }

    @Test
    fun managedIdentityRekeyDoesNotChangeRowIdentity() {
        val operation = VideoDownloadOperationId("vdo_library_operation_rekey_01")
        val admitted = completed(
            operationId = operation,
            videoId = "video-rekey",
            expectedTotalBytes = null,
            container = null,
            declaredFileSize = null,
            byteSize = 17L,
        )
        val resolved = completed(
            operationId = operation,
            videoId = "video-rekey",
            expectedTotalBytes = 17L,
            container = "mp4",
            declaredFileSize = null,
            byteSize = 17L,
        )

        assertFalse(admitted.managedVideoDownloadId == resolved.managedVideoDownloadId)
        val firstRow = (projector().project(stateOf(admitted)) as VideoDownloadLibraryState.Content).rows.single()
        val secondRow = (projector().project(stateOf(resolved)) as VideoDownloadLibraryState.Content).rows.single()
        assertEquals(operation, firstRow.operationId)
        assertEquals(operation, secondRow.operationId)
    }

    @Test
    fun differentVideoRefsRetainEveryCompletedO1() {
        val first = completed(operation = "vdo_library_operation_0011", videoId = "video-a")
        val second = completed(operation = "vdo_library_operation_0012", videoId = "video-b")

        val rows = (projector().project(stateOf(first, second)) as VideoDownloadLibraryState.Content).rows

        assertEquals(setOf(first.operationId, second.operationId), rows.map { it.operationId }.toSet())
    }

    @Test
    fun sameVideoDifferentCompletedRenditionsRemainTwoRowsWithoutVideoRefDedupe() {
        val first = completed(
            operation = "vdo_library_operation_0021",
            videoId = "same-video",
            width = 1280,
            height = 720,
            providerTier = "hd",
            providerHash = "hash-720",
        )
        val second = completed(
            operation = "vdo_library_operation_0022",
            videoId = "same-video",
            width = 1920,
            height = 1080,
            providerTier = "fhd",
            providerHash = "hash-1080",
        )

        val rows = (projector().project(stateOf(first, second)) as VideoDownloadLibraryState.Content).rows

        assertEquals(2, rows.size)
        assertEquals(setOf(first.operationId, second.operationId), rows.map { it.operationId }.toSet())
        assertEquals(1, rows.map { it.videoRef }.toSet().size)
        assertEquals(setOf(720, 1080), rows.map { it.rendition.height }.toSet())
    }

    @Test
    fun orderingIsNewestFirstThenAscendingStableO1TieBreakIndependentOfMapOrder() {
        val older = completed(operation = "vdo_library_operation_0103", videoId = "older", completedAt = 1L)
        val tieB = completed(operation = "vdo_library_operation_0102", videoId = "tie-b", completedAt = 5L)
        val tieA = completed(operation = "vdo_library_operation_0101", videoId = "tie-a", completedAt = 5L)
        val shuffled = VideoDownloadPersistentState(
            completedById = linkedMapOf(
                older.managedVideoDownloadId to older,
                tieB.managedVideoDownloadId to tieB,
                tieA.managedVideoDownloadId to tieA,
            ),
        )

        val rows = (projector().project(shuffled) as VideoDownloadLibraryState.Content).rows

        assertEquals(listOf(tieA.operationId, tieB.operationId, older.operationId), rows.map { it.operationId })
    }

    @Test
    fun staleCompletedRowsRemainContentForMissingUnreadableAndInconsistentAssets() {
        val missing = completed(operation = "vdo_library_operation_0201", videoId = "missing")
        val unreadable = completed(operation = "vdo_library_operation_0202", videoId = "unreadable")
        val inconsistent = completed(operation = "vdo_library_operation_0203", videoId = "inconsistent")
        val inspector = VideoDownloadAssetInspector { completed ->
            when (completed.operationId) {
                missing.operationId -> VideoDownloadAssetAvailability.Missing
                unreadable.operationId -> VideoDownloadAssetAvailability.Unreadable(
                    metadata = currentMetadata(completed),
                    detail = "cannot open",
                )
                inconsistent.operationId -> VideoDownloadAssetAvailability.Inconsistent("size changed")
                else -> error("unexpected operation")
            }
        }

        val result = VideoDownloadLibraryProjector(inspector).project(stateOf(missing, unreadable, inconsistent))
        val rows = (result as VideoDownloadLibraryState.Content).rows

        assertEquals(3, rows.size)
        assertTrue(rows.any { it.operationId == missing.operationId && it.assetAvailability is VideoDownloadAssetAvailability.Missing })
        assertTrue(rows.any { it.operationId == unreadable.operationId && it.assetAvailability is VideoDownloadAssetAvailability.Unreadable })
        assertTrue(rows.any { it.operationId == inconsistent.operationId && it.assetAvailability is VideoDownloadAssetAvailability.Inconsistent })
    }

    private fun projector() = VideoDownloadLibraryProjector(
        VideoDownloadAssetInspector { completed ->
            VideoDownloadAssetAvailability.Available(currentMetadata(completed))
        },
    )

    private fun currentMetadata(completed: CompletedVideoDownload) = VideoDownloadCurrentAssetMetadata(
        mediaStoreId = completed.asset.mediaStoreId,
        byteSize = completed.asset.byteSize,
        mimeType = "video/mp4",
        displayName = "${completed.operationId.value}.mp4",
    )

    private fun stateOf(vararg completed: CompletedVideoDownload) = VideoDownloadPersistentState(
        completedById = completed.associateBy(CompletedVideoDownload::managedVideoDownloadId),
    )

    private fun completed(
        operation: String,
        videoId: String,
        width: Int = 1280,
        height: Int = 720,
        codec: String? = "AVC_H264",
        container: String? = "mp4",
        bitrate: Long? = 1_000_000L,
        declaredFileSize: Long? = 8L,
        expectedTotalBytes: Long? = 8L,
        byteSize: Long = 8L,
        completedAt: Long = 10L,
        providerTier: String? = "hd",
        providerHash: String? = "hash-$operation",
    ): CompletedVideoDownload = completed(
        operationId = VideoDownloadOperationId(operation),
        videoId = videoId,
        width = width,
        height = height,
        codec = codec,
        container = container,
        bitrate = bitrate,
        declaredFileSize = declaredFileSize,
        expectedTotalBytes = expectedTotalBytes,
        byteSize = byteSize,
        completedAt = completedAt,
        providerTier = providerTier,
        providerHash = providerHash,
    )

    private fun completed(
        operationId: VideoDownloadOperationId,
        videoId: String,
        width: Int = 1280,
        height: Int = 720,
        codec: String? = "AVC_H264",
        container: String? = "mp4",
        bitrate: Long? = 1_000_000L,
        declaredFileSize: Long? = 8L,
        expectedTotalBytes: Long? = 8L,
        byteSize: Long = 8L,
        completedAt: Long = 10L,
        providerTier: String? = "hd",
        providerHash: String? = "hash-${operationId.value}",
    ): CompletedVideoDownload {
        val rendition = VideoRendition(
            videoRef = RemoteCatalogRef(RemoteCatalogProvider.Kugou, RemoteCatalogEntityKind.Video, videoId),
            providerFamily = RemoteCatalogProvider.Kugou,
            codecFamily = codec,
            providerTier = providerTier,
            width = width,
            height = height,
            bitrate = bitrate,
            filesize = declaredFileSize,
            providerHash = providerHash,
            containerFamily = container,
        )
        val identity = VideoDownloadIdentity.from(rendition, expectedTotalBytes)
        val mediaId = operationId.value.hashCode().toLong().let { if (it < 0L) -it else it } + 1L
        return CompletedVideoDownload(
            operationId = operationId,
            managedVideoDownloadId = identity.managedVideoDownloadId,
            identity = identity,
            presentation = VideoDownloadPresentation("Title $videoId", 123_000L),
            asset = VideoPublishedAsset(
                volumeName = "external_primary",
                mediaStoreId = mediaId,
                contentUri = "content://media/external_primary/video/media/$mediaId",
                byteSize = byteSize,
            ),
            completedAtEpochMillis = completedAt,
        )
    }
}
