package com.wenking.samoyedmusic.feature.video.download

import com.wenking.samoyedmusic.core.model.RemoteCatalogEntityKind
import com.wenking.samoyedmusic.core.model.RemoteCatalogProvider
import com.wenking.samoyedmusic.core.model.RemoteCatalogRef
import com.wenking.samoyedmusic.core.remote.RemoteDataResult
import com.wenking.samoyedmusic.core.transfer.ByteRangeTransferResponse
import com.wenking.samoyedmusic.core.transfer.ByteRangeTransferTransport
import com.wenking.samoyedmusic.feature.video.VideoRelationBatch
import com.wenking.samoyedmusic.feature.video.VideoSourceRepository
import com.wenking.samoyedmusic.feature.video.VideoSourceResolutionResult
import com.wenking.samoyedmusic.feature.video.remote.KugouVideoRelationResponseParser
import com.wenking.samoyedmusic.feature.video.remote.KugouVideoSourceResponseParser
import java.io.ByteArrayInputStream
import java.io.File
import java.nio.file.Files
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class VideoDownloadRealKugouPathTest {
    @Test
    fun realKugouParsedRenditionWithoutContainerReachesDurableMp4Completion() = runBlocking {
        val songRef = RemoteCatalogRef(RemoteCatalogProvider.Kugou, RemoteCatalogEntityKind.Song, "855700298")
        val relationBody = """{"status":1,"error_code":0,"data":[[{"video_id":17737761,"is_recommend":1,"mv_name":"MV","duration":120000,"h264":{"hd_hash":"HASH-A","hd_width":1280,"hd_height":720,"hd_bitrate":1000000,"hd_filesize":8}}]]}"""
        val relation = KugouVideoRelationResponseParser().parse(relationBody, listOf(songRef))
            as RemoteDataResult.Success<VideoRelationBatch>
        val videoRef = relation.value.relationsFor(songRef).single().videoRef
        val rendition = relation.value.renditionsFor(videoRef).single()
        assertNull(rendition.containerFamily)

        val sourceBody = """{"status":1,"data":{"hash-a":{"downurl":"https://cdn.kugou.example/v.mp4","backupdownurl":[],"filesize":8}}}"""
        val resolved = KugouVideoSourceResponseParser().parse(sourceBody, rendition)
            as VideoSourceResolutionResult.Success
        assertEquals("mp4", resolved.source.containerFamily)

        val root = Files.createTempDirectory("video-download-real-kugou").toFile().apply { deleteOnExit() }
        val repository = AtomicFileVideoDownloadRepository(MemoryVideoDownloadStateFile())
        val lifecycle = VideoDownloadLifecycleCoordinator(
            repository = repository,
            storageLayout = VideoDownloadStorageLayout(root),
            sourceRepository = VideoSourceRepository { resolved },
            transferEngine = VideoDownloadTransferEngine(
                object : ByteRangeTransferTransport {
                    override fun open(url: String, startByte: Long): ByteRangeTransferResponse = ByteRangeTransferResponse(
                        statusCode = 200,
                        input = ByteArrayInputStream("abcdefgh".toByteArray()),
                        contentLength = 8L,
                        contentRangeStart = null,
                        contentRangeEnd = null,
                        contentRangeTotal = null,
                    )
                },
            ),
        )
        val admitted = lifecycle.admit(rendition, VideoDownloadPresentation("MV", 120_000L), 1L)

        val transferAttempt = lifecycle.execute(admitted.managedVideoDownloadId, rendition, 2L)
            as VideoDownloadTransferAttemptResult.Transfer
        val bytesComplete = transferAttempt.result as VideoDownloadTransferResult.BytesComplete
        val effectiveId = bytesComplete.state.identity.managedVideoDownloadId
        val durableAttempt = requireNotNull(repository.getAttempt(effectiveId))
        assertEquals("mp4", durableAttempt.identity.rendition.containerFamily)
        assertEquals("mp4", durableAttempt.identity.publicationExtension())
        assertEquals("video/mp4", durableAttempt.identity.publicationMimeType())

        val completion = VideoDownloadCoordinator(repository, SuccessPublisher()).complete(
            effectiveId,
            bytesComplete,
            File(durableAttempt.partialPath),
            3L,
        )

        assertTrue(completion is VideoDownloadCompletionResult.Completed)
        assertEquals("mp4", repository.getCompleted(effectiveId)?.identity?.rendition?.containerFamily)
    }

    private class SuccessPublisher : VideoDownloadPublisher {
        private val owned = VideoOwnedMediaStoreAsset(
            "external_primary",
            42L,
            "content://media/external_primary/video/media/42",
        )

        override fun createPending(intent: VideoDownloadPublicationIntent): VideoOwnedMediaStoreAsset = owned

        override fun findPending(intent: VideoDownloadPublicationIntent): VideoDownloadPendingLookup =
            VideoDownloadPendingLookup.None

        override fun copyIntoPending(asset: VideoOwnedMediaStoreAsset, privatePartial: File): Long = privatePartial.length()

        override fun finalizePending(
            asset: VideoOwnedMediaStoreAsset,
            intent: VideoDownloadPublicationIntent,
            byteSize: Long,
        ): VideoPublishedAsset = VideoPublishedAsset(
                asset.volumeName,
                requireNotNull(asset.mediaStoreId),
                asset.contentUri,
                byteSize,
            )

        override fun delete(asset: VideoOwnedMediaStoreAsset): Boolean = true
    }
}
