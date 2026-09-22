package com.wenking.samoyedmusic.feature.video

import com.wenking.samoyedmusic.core.model.RemoteCatalogEntityKind
import com.wenking.samoyedmusic.core.model.RemoteCatalogProvider
import com.wenking.samoyedmusic.core.model.RemoteCatalogRef
import com.wenking.samoyedmusic.feature.video.download.AtomicFileVideoDownloadRepository
import com.wenking.samoyedmusic.feature.video.download.CompletedVideoDownload
import com.wenking.samoyedmusic.feature.video.download.VideoDownloadAttempt
import com.wenking.samoyedmusic.feature.video.download.VideoDownloadAttemptPhase
import com.wenking.samoyedmusic.feature.video.download.VideoDownloadIdentity
import com.wenking.samoyedmusic.feature.video.download.VideoDownloadOperationId
import com.wenking.samoyedmusic.feature.video.download.VideoDownloadPresentation
import com.wenking.samoyedmusic.feature.video.download.VideoDownloadRenditionIdentity
import com.wenking.samoyedmusic.feature.video.download.VideoDownloadStateFile
import com.wenking.samoyedmusic.feature.video.download.VideoPublishedAsset
import com.wenking.samoyedmusic.feature.video.download.library.VideoDownloadAssetAvailability
import com.wenking.samoyedmusic.feature.video.download.library.VideoDownloadAssetInspector
import com.wenking.samoyedmusic.feature.video.download.library.VideoDownloadCurrentAssetMetadata
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DownloadedVideoPlaybackRuntimeTest {
    @Test
    fun knownOperationResolvesExactCompletedAndPreservesExactContentUriMimeAndPresentation() {
        val videoRef = videoRef("same-video")
        val o1 = operationId("1111111111111111")
        val o2 = operationId("2222222222222222")
        val c1 = completed(o1, videoRef, contentUri = "content://media/external_primary/video/media/41", title = "First")
        val c2 = completed(o2, videoRef, contentUri = "content://media/external_primary/video/media/42", title = "Second")
        val inspector = RecordingInspector(
            VideoDownloadAssetAvailability.Available(
                VideoDownloadCurrentAssetMetadata(41L, c1.asset.byteSize, "video/webm", "first.webm"),
            ),
        )
        val runtime = DownloadedVideoPlaybackRuntime(
            completedLookup = DownloadedCompletedLookup { requested -> mapOf(o1 to c1, o2 to c2)[requested] },
            assetInspector = inspector,
        )

        val result = runtime.resolve(o1) as DownloadedVideoPlaybackResolution.Ready

        assertEquals(listOf(c1), inspector.inspected)
        assertEquals(o1, result.source.operationId)
        assertEquals(videoRef, result.source.videoRef)
        assertEquals(c1.asset.contentUri, result.source.contentUri)
        assertEquals("video/webm", result.source.mimeType)
        assertEquals("First", result.source.presentation.title)
        assertEquals(c1.presentation.durationMs, result.source.presentation.durationMs)
        assertEquals(c1.identity.rendition, result.source.presentation.rendition)
    }

    @Test
    fun unknownOperationFailsClosedWithoutInspectingAnotherCompletedRecord() {
        val inspector = RecordingInspector(VideoDownloadAssetAvailability.Missing)
        val runtime = DownloadedVideoPlaybackRuntime(
            completedLookup = DownloadedCompletedLookup { null },
            assetInspector = inspector,
        )

        val result = runtime.resolve(operationId("3333333333333333"))

        assertEquals(
            DownloadedVideoPlaybackResolution.Failure(DownloadedVideoPlaybackFailure.CompletedRecordMissing),
            result,
        )
        assertTrue(inspector.inspected.isEmpty())
    }

    @Test
    fun exactAssetStatesMapToDistinctLocalFailuresAndNeverBecomeReady() {
        val operationId = operationId("4444444444444444")
        val completed = completed(operationId, videoRef("asset-state"))
        val cases = listOf(
            VideoDownloadAssetAvailability.Missing to DownloadedVideoPlaybackFailure.AssetMissing,
            VideoDownloadAssetAvailability.Unreadable(
                VideoDownloadCurrentAssetMetadata(41L, completed.asset.byteSize, "video/mp4", "asset.mp4"),
                "descriptor denied",
            ) to DownloadedVideoPlaybackFailure.AssetUnreadable("descriptor denied"),
            VideoDownloadAssetAvailability.Inconsistent("identity mismatch") to
                DownloadedVideoPlaybackFailure.AssetInconsistent("identity mismatch"),
            VideoDownloadAssetAvailability.InspectionError("query failed") to
                DownloadedVideoPlaybackFailure.AssetInspectionFailure("query failed"),
        )

        cases.forEach { (availability, expectedFailure) ->
            val runtime = DownloadedVideoPlaybackRuntime(
                completedLookup = DownloadedCompletedLookup { completed },
                assetInspector = VideoDownloadAssetInspector { availability },
            )
            assertEquals(
                DownloadedVideoPlaybackResolution.Failure(expectedFailure),
                runtime.resolve(operationId),
            )
        }
    }

    @Test
    fun inspectorExceptionBecomesInspectionFailureAndUnknownMimeRemainsAbsent() {
        val operationId = operationId("5555555555555555")
        val completed = completed(operationId, videoRef("mime"))
        val throwing = DownloadedVideoPlaybackRuntime(
            completedLookup = DownloadedCompletedLookup { completed },
            assetInspector = VideoDownloadAssetInspector { error("resolver exploded") },
        )
        val failure = throwing.resolve(operationId) as DownloadedVideoPlaybackResolution.Failure
        assertTrue(failure.reason is DownloadedVideoPlaybackFailure.AssetInspectionFailure)

        val unknownMime = DownloadedVideoPlaybackRuntime(
            completedLookup = DownloadedCompletedLookup { completed },
            assetInspector = VideoDownloadAssetInspector {
                VideoDownloadAssetAvailability.Available(
                    VideoDownloadCurrentAssetMetadata(41L, completed.asset.byteSize, null, "asset.unknown"),
                )
            },
        ).resolve(operationId) as DownloadedVideoPlaybackResolution.Ready
        assertNull(unknownMime.source.mimeType)
    }

    @Test
    fun freshRepositoryRuntimeReconstructsCompletedOperationFromDurableState() {
        val stateFile = MemoryStateFile()
        val operationId = operationId("6666666666666666")
        val completed = completed(operationId, videoRef("persisted"), contentUri = "content://media/external_primary/video/media/66")
        val firstRepository = AtomicFileVideoDownloadRepository(stateFile)
        val attempt = VideoDownloadAttempt(
            operationId = operationId,
            managedVideoDownloadId = completed.managedVideoDownloadId,
            identity = completed.identity,
            presentation = completed.presentation,
            partialPath = "video_download/partials/${completed.managedVideoDownloadId}.part",
            phase = VideoDownloadAttemptPhase.Ready,
            updatedAtEpochMillis = 1L,
        )
        firstRepository.putAttempt(attempt)
        firstRepository.commitCompleted(attempt.managedVideoDownloadId, completed)

        val reopenedRepository = AtomicFileVideoDownloadRepository(stateFile)
        val runtime = DownloadedVideoPlaybackRuntime(
            repository = reopenedRepository,
            assetInspector = VideoDownloadAssetInspector {
                VideoDownloadAssetAvailability.Available(
                    VideoDownloadCurrentAssetMetadata(66L, completed.asset.byteSize, "video/mp4", "persisted.mp4"),
                )
            },
        )

        val result = runtime.resolve(operationId) as DownloadedVideoPlaybackResolution.Ready
        assertEquals(completed, reopenedRepository.getCompletedByOperationId(operationId))
        assertEquals(completed.asset.contentUri, result.source.contentUri)
        assertEquals(operationId, result.source.operationId)
    }

    private fun operationId(suffix: String) = VideoDownloadOperationId("vdo_$suffix")

    private fun videoRef(nativeId: String) =
        RemoteCatalogRef(RemoteCatalogProvider.Kugou, RemoteCatalogEntityKind.Video, nativeId)

    private fun completed(
        operationId: VideoDownloadOperationId,
        videoRef: RemoteCatalogRef,
        contentUri: String = "content://media/external_primary/video/media/41",
        title: String = "Offline MV",
    ): CompletedVideoDownload {
        val rendition = VideoDownloadRenditionIdentity(
            providerFamily = RemoteCatalogProvider.Kugou,
            codecFamily = "AVC_H264",
            providerTier = "hd",
            width = 1280,
            height = 720,
            bitrate = 1_200_000L,
            declaredFileSize = 8_000L,
            providerHash = "HASH-$title",
            containerFamily = null,
        )
        val identity = VideoDownloadIdentity(videoRef, rendition, expectedTotalBytes = 8_000L)
        return CompletedVideoDownload(
            operationId = operationId,
            managedVideoDownloadId = identity.managedVideoDownloadId,
            identity = identity,
            presentation = VideoDownloadPresentation(title, 120_000L),
            asset = VideoPublishedAsset(
                volumeName = "external_primary",
                mediaStoreId = contentUri.substringAfterLast('/').toLong(),
                contentUri = contentUri,
                byteSize = 8_000L,
            ),
            completedAtEpochMillis = 10L,
        )
    }

    private class RecordingInspector(
        var result: VideoDownloadAssetAvailability,
    ) : VideoDownloadAssetInspector {
        val inspected = mutableListOf<CompletedVideoDownload>()
        override fun inspect(completed: CompletedVideoDownload): VideoDownloadAssetAvailability {
            inspected += completed
            return result
        }
    }

    private class MemoryStateFile : VideoDownloadStateFile {
        var payload: String? = null
        override fun read(): String? = payload
        override fun write(payload: String) {
            this.payload = payload
        }
    }
}
