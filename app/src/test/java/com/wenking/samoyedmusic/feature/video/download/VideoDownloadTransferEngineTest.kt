package com.wenking.samoyedmusic.feature.video.download

import com.wenking.samoyedmusic.core.model.RemoteCatalogEntityKind
import com.wenking.samoyedmusic.core.model.RemoteCatalogProvider
import com.wenking.samoyedmusic.core.model.RemoteCatalogRef
import com.wenking.samoyedmusic.core.model.VideoRendition
import com.wenking.samoyedmusic.core.transfer.ByteRangeTransferResponse
import com.wenking.samoyedmusic.core.transfer.ByteRangeTransferTransport
import com.wenking.samoyedmusic.core.transfer.ByteTransferCommand
import com.wenking.samoyedmusic.feature.video.ResolvedVideoSource
import com.wenking.samoyedmusic.feature.video.VideoSourceRepository
import com.wenking.samoyedmusic.feature.video.VideoSourceResolutionResult
import java.io.ByteArrayInputStream
import java.io.File
import java.io.IOException
import java.nio.file.Files
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class VideoDownloadTransferEngineTest {
    @Test
    fun runtimeReresolvesEphemeralSourceForEveryAttempt() = runBlocking {
        var resolutionCount = 0
        val rendition = rendition()
        val sourceRepository = VideoSourceRepository {
            resolutionCount += 1
            VideoSourceResolutionResult.Success(
                ResolvedVideoSource(
                    videoRef = rendition.videoRef,
                    rendition = rendition,
                    primaryUrl = "https://cdn-$resolutionCount.example/v.mp4",
                    backupUrls = emptyList(),
                    expectedFileSize = 8L,
                    containerFamily = "mp4",
                ),
            )
        }
        val seenUrls = mutableListOf<String>()
        val transport = RecordingTransport { url, _ ->
            seenUrls += url
            response(200, "abcdefgh", 8L)
        }
        val runtime = VideoDownloadTransferRuntime(sourceRepository, VideoDownloadTransferEngine(transport))

        runtime.execute(rendition, tempFile())
        runtime.execute(rendition, tempFile())

        assertEquals(2, resolutionCount)
        assertEquals(listOf("https://cdn-1.example/v.mp4", "https://cdn-2.example/v.mp4"), seenUrls)
    }

    @Test
    fun resolvedContainerBecomesDurableEffectiveRenditionEvidence() = runBlocking {
        val requested = rendition(containerFamily = null)
        val sourceRepository = VideoSourceRepository {
            VideoSourceResolutionResult.Success(
                ResolvedVideoSource(
                    videoRef = requested.videoRef,
                    rendition = requested,
                    primaryUrl = "https://cdn.example/v.mp4",
                    backupUrls = emptyList(),
                    expectedFileSize = 8L,
                    containerFamily = "mp4",
                ),
            )
        }
        val runtime = VideoDownloadTransferRuntime(
            sourceRepository,
            VideoDownloadTransferEngine(
                RecordingTransport { _, _ -> response(200, "abcdefgh", 8L) },
            ),
        )

        val attempt = runtime.execute(requested, tempFile()) as VideoDownloadTransferAttemptResult.Transfer
        val completed = attempt.result as VideoDownloadTransferResult.BytesComplete

        assertEquals("mp4", completed.state.identity.rendition.containerFamily)
        assertEquals("mp4", completed.state.identity.publicationExtension())
        assertEquals("video/mp4", completed.state.identity.publicationMimeType())
    }

    @Test
    fun freshTransferUsesNeutralRangeCoreAndCompletesExpectedBytes() {
        val file = tempFile()
        val transport = RecordingTransport { _, start ->
            assertEquals(0L, start)
            response(200, "abcdefgh", contentLength = 8L)
        }

        val result = VideoDownloadTransferEngine(transport).transfer(source(), file)

        assertTrue(result is VideoDownloadTransferResult.BytesComplete)
        assertEquals("abcdefgh", file.readText())
    }

    @Test
    fun validNonZero206ResumeAppendsOnlyCompatibleBytes() {
        val file = tempFile("abcd")
        val partial = partial(bytes = 4L)
        val transport = RecordingTransport { _, start ->
            assertEquals(4L, start)
            response(206, "efgh", contentLength = 4L, rangeStart = 4L, rangeEnd = 7L, rangeTotal = 8L)
        }

        val result = VideoDownloadTransferEngine(transport).transfer(source(), file, partial)

        assertTrue(result is VideoDownloadTransferResult.BytesComplete)
        assertEquals("abcdefgh", file.readText())
        assertEquals(listOf(4L), transport.starts)
    }

    @Test
    fun unexpected200OnNonZeroResumeIsRejectedThenVideoOwnerDiscardsAndRestartsZero() {
        val file = tempFile("abcd")
        val transport = RecordingTransport { _, start ->
            if (start == 4L) response(200, "abcdefgh", contentLength = 8L)
            else response(200, "abcdefgh", contentLength = 8L)
        }

        val result = VideoDownloadTransferEngine(transport).transfer(source(), file, partial(4L))

        assertTrue(result is VideoDownloadTransferResult.BytesComplete)
        assertEquals(listOf(4L, 0L), transport.starts)
        assertEquals("abcdefgh", file.readText())
    }

    @Test
    fun wrongContentRangeStartRestartsFromZeroWithoutAppendingOldPartial() {
        val file = tempFile("abcd")
        val transport = RecordingTransport { _, start ->
            if (start == 4L) response(206, "efgh", 4L, rangeStart = 3L, rangeEnd = 6L, rangeTotal = 8L)
            else response(200, "abcdefgh", 8L)
        }

        VideoDownloadTransferEngine(transport).transfer(source(), file, partial(4L))

        assertEquals(listOf(4L, 0L), transport.starts)
        assertEquals("abcdefgh", file.readText())
    }

    @Test
    fun wrongKnownTotalRestartsFromZeroWithoutAppendingOldPartial() {
        val file = tempFile("abcd")
        val transport = RecordingTransport { _, start ->
            if (start == 4L) response(206, "efgh", 4L, rangeStart = 4L, rangeEnd = 7L, rangeTotal = 9L)
            else response(200, "abcdefgh", 8L)
        }

        VideoDownloadTransferEngine(transport).transfer(source(), file, partial(4L))

        assertEquals(listOf(4L, 0L), transport.starts)
        assertEquals("abcdefgh", file.readText())
    }

    @Test
    fun changedRenditionIdentityDiscardsPartialBeforeTransfer() {
        val file = tempFile("abcd")
        val oldPartial = partial(4L)
        val changed = source(providerTier = "fhd")
        val transport = RecordingTransport { _, start ->
            assertEquals(0L, start)
            response(200, "abcdefgh", 8L)
        }

        VideoDownloadTransferEngine(transport).transfer(changed, file, oldPartial)

        assertEquals(listOf(0L), transport.starts)
        assertEquals("abcdefgh", file.readText())
    }

    @Test
    fun changedProviderHashVersionEvidenceDiscardsPartialBeforeTransfer() {
        val file = tempFile("abcd")
        val transport = RecordingTransport { _, start ->
            assertEquals(0L, start)
            response(200, "abcdefgh", 8L)
        }

        VideoDownloadTransferEngine(transport).transfer(source(providerHash = "hash-b"), file, partial(4L))

        assertEquals(listOf(0L), transport.starts)
        assertEquals("abcdefgh", file.readText())
    }

    @Test
    fun compatibleCrossCdnFallbackPreservesVerifiedResumeOffset() {
        val file = tempFile("abcd")
        val transport = RecordingTransport { url, start ->
            if (url.contains("cdn-a")) throw IOException("cdn-a unavailable")
            response(206, "efgh", 4L, rangeStart = start, rangeEnd = 7L, rangeTotal = 8L)
        }

        val result = VideoDownloadTransferEngine(transport).transfer(
            source(urls = listOf("https://cdn-a.example/v.mp4", "https://cdn-b.example/v.mp4")),
            file,
            partial(4L),
        )

        assertTrue(result is VideoDownloadTransferResult.BytesComplete)
        assertEquals(listOf(4L, 4L), transport.starts)
        assertEquals("abcdefgh", file.readText())
    }

    @Test
    fun incompatibleCrossCdnResumeIsDiscardedAndRestartedByVideoOwner() {
        val file = tempFile("abcd")
        val transport = RecordingTransport { url, start ->
            when {
                url.contains("cdn-a") -> throw IOException("cdn-a unavailable")
                start == 4L -> response(206, "efgh", 4L, rangeStart = 4L, rangeEnd = 7L, rangeTotal = 9L)
                else -> response(200, "abcdefgh", 8L)
            }
        }

        val result = VideoDownloadTransferEngine(transport).transfer(
            source(urls = listOf("https://cdn-a.example/v.mp4", "https://cdn-b.example/v.mp4")),
            file,
            partial(4L),
        )

        assertTrue(result is VideoDownloadTransferResult.BytesComplete)
        assertEquals(listOf(4L, 4L, 0L), transport.starts)
        assertEquals("abcdefgh", file.readText())
    }

    @Test
    fun incompatibleResumeThenRestartOpenFailureContinuesToBackup() {
        val file = tempFile("abcd")
        val opened = mutableListOf<Pair<String, Long>>()
        val transport = RecordingTransport { url, start ->
            opened += url to start
            when {
                start == 4L -> response(200, "abcdefgh", 8L)
                url.contains("cdn-a") -> throw IOException("restart unavailable")
                else -> response(200, "abcdefgh", 8L)
            }
        }
        val primary = "https://cdn-a.example/v.mp4"
        val backup = "https://cdn-b.example/v.mp4"
        val result = VideoDownloadTransferEngine(transport).transfer(
            source(urls = listOf(primary, backup)), file, partial(4L),
        )
        assertTrue(result is VideoDownloadTransferResult.BytesComplete)
        assertEquals(listOf(primary to 4L, primary to 0L, backup to 0L), opened)
        assertEquals("abcdefgh", file.readText())
    }

    @Test
    fun accountAuthorityRevokedDuringReadCannotCompleteOrWriteThoseBytes() {
        val file = tempFile()
        var current = true
        val transport = RecordingTransport { _, _ ->
            ByteRangeTransferResponse(
                statusCode = 200,
                input = object : ByteArrayInputStream("abcdefgh".toByteArray()) {
                    override fun read(bytes: ByteArray, offset: Int, length: Int): Int {
                        val count = super.read(bytes, offset, length)
                        current = false
                        return count
                    }
                },
                contentLength = 8L,
                contentRangeStart = null,
            )
        }
        val result = VideoDownloadTransferEngine(transport).transfer(
            source().copy(isCurrentAuthority = { current }), file,
        )
        assertTrue(result is VideoDownloadTransferResult.Failed)
        assertEquals(0L, file.length())
    }

    @Test
    fun pauseRetainsCompatiblePartial() {
        val file = tempFile("abcd")
        val transport = RecordingTransport { _, _ -> error("Pause must settle before opening network") }

        val result = VideoDownloadTransferEngine(transport).transfer(
            source(),
            file,
            partial(4L),
            command = { ByteTransferCommand.Pause },
        )

        assertTrue(result is VideoDownloadTransferResult.Paused)
        assertTrue(file.exists())
        assertEquals("abcd", file.readText())
    }

    @Test
    fun pauseDoesNotBlessIncompatibleOldPartialAsCurrentRenditionBytes() {
        val file = tempFile("abcd")
        val oldPartial = partial(4L)
        val changedSource = source(providerHash = "hash-b")
        val transport = RecordingTransport { _, _ -> error("Pause must settle before opening network") }

        val result = VideoDownloadTransferEngine(transport).transfer(
            changedSource,
            file,
            oldPartial,
            command = { ByteTransferCommand.Pause },
        )

        assertTrue(result is VideoDownloadTransferResult.Paused)
        val paused = result as VideoDownloadTransferResult.Paused
        assertEquals(0L, paused.state.bytesTransferred)
        assertEquals(null, paused.state.partial)
        assertFalse(file.exists())
    }

    @Test
    fun cancelUsesNeutralMechanismAndLeavesCleanupToLifecycleOwner() {
        val file = tempFile("abcd")
        val transport = RecordingTransport { _, _ -> error("Cancel must settle before opening network") }

        val result = VideoDownloadTransferEngine(transport).transfer(
            source(),
            file,
            partial(4L),
            command = { ByteTransferCommand.Cancel },
        )

        assertTrue(result is VideoDownloadTransferResult.Cancelled)
        assertTrue(file.exists())
        assertEquals("abcd", file.readText())
        assertTrue(transport.starts.isEmpty())
    }

    private fun partial(bytes: Long) = VideoDownloadPartialDescriptor(
        identity = VideoDownloadIdentity.from(rendition(), expectedTotalBytes = 8L),
        expectedTotalBytes = 8L,
        bytesStored = bytes,
    )

    private fun source(
        providerHash: String = "hash-a",
        providerTier: String = "hd",
        urls: List<String> = listOf("https://cdn.example/v.mp4"),
    ): VideoDownloadSourceDescriptor {
        val identity = VideoDownloadIdentity.from(
            rendition(providerHash = providerHash, providerTier = providerTier),
            expectedTotalBytes = 8L,
        )
        return VideoDownloadSourceDescriptor(identity, urls, 8L, "mp4", "mp4", "video/mp4")
    }

    private fun rendition(
        providerHash: String = "hash-a",
        providerTier: String = "hd",
        containerFamily: String? = "mp4",
    ) = VideoRendition(
        videoRef = RemoteCatalogRef(RemoteCatalogProvider.Kugou, RemoteCatalogEntityKind.Video, "video-1"),
        providerFamily = RemoteCatalogProvider.Kugou,
        codecFamily = "AVC_H264",
        providerTier = providerTier,
        width = 1280,
        height = 720,
        bitrate = 1_000_000L,
        filesize = 8L,
        providerHash = providerHash,
        containerFamily = containerFamily,
    )

    private fun tempFile(initial: String = ""): File {
        val dir = Files.createTempDirectory("video-download-transfer").toFile().apply { deleteOnExit() }
        return File(dir, "partial.part").apply {
            if (initial.isNotEmpty()) writeText(initial)
            deleteOnExit()
        }
    }

    private fun response(
        status: Int,
        body: String,
        contentLength: Long?,
        rangeStart: Long? = null,
        rangeEnd: Long? = null,
        rangeTotal: Long? = null,
    ) = ByteRangeTransferResponse(
        statusCode = status,
        input = ByteArrayInputStream(body.toByteArray()),
        contentLength = contentLength,
        contentRangeStart = rangeStart,
        contentRangeEnd = rangeEnd,
        contentRangeTotal = rangeTotal,
    )

    private class RecordingTransport(
        private val response: (String, Long) -> ByteRangeTransferResponse,
    ) : ByteRangeTransferTransport {
        val starts = mutableListOf<Long>()

        override fun open(url: String, startByte: Long): ByteRangeTransferResponse {
            starts += startByte
            return response(url, startByte)
        }
    }
}
