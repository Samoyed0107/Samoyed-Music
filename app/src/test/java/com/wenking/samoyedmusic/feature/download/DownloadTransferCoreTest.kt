package com.wenking.samoyedmusic.feature.download

import com.wenking.samoyedmusic.core.model.AudioQuality
import com.wenking.samoyedmusic.core.model.RemoteCatalogEntityKind
import com.wenking.samoyedmusic.core.model.RemoteCatalogProvider
import com.wenking.samoyedmusic.core.model.RemoteCatalogRef
import java.io.ByteArrayInputStream
import java.io.File
import java.io.IOException
import java.nio.file.Files
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DownloadTransferCoreTest {
    @Test
    fun freshTransfer_writesSequentialBytesAndReportsBoundedProgress() {
        val partial = tempFile()
        val progress = mutableListOf<DownloadTransferState>()
        val transport = RecordingTransport { _, offset ->
            assertEquals(0L, offset)
            response(200, "abcdefgh", contentLength = 8)
        }

        val result = engine(transport).transfer(
            source = descriptor(expectedSize = 8),
            partialFile = partial,
            onProgress = progress::add,
        )

        assertArrayEquals("abcdefgh".toByteArray(), partial.readBytes())
        assertTrue(result is DownloadTransferResult.BytesComplete)
        assertEquals(8L, result.state.bytesTransferred)
        assertEquals(8L, result.state.expectedBytes)
        assertEquals(1.0, result.state.progressFraction!!, 0.0)
        assertTrue(progress.all { state ->
            val fraction = state.progressFraction
            fraction == null || fraction in 0.0..1.0
        })
    }

    @Test
    fun cancel_neverBecomesCompleteAndDiscardsPartial() {
        val partial = tempFile()
        val commands = ArrayDeque(listOf(DownloadTransferCommand.Continue, DownloadTransferCommand.Cancel))
        val result = engine(RecordingTransport { _, _ -> response(200, "abcdefgh", 8) }, bufferSize = 4).transfer(
            source = descriptor(expectedSize = 8),
            partialFile = partial,
            command = { commands.removeFirstOrNull() ?: DownloadTransferCommand.Cancel },
        )

        assertTrue(result is DownloadTransferResult.Cancelled)
        assertEquals(DownloadTransferPhase.Cancelled, result.state.phase)
        assertFalse(partial.exists())
    }

    @Test
    fun pauseRetainsPartial_andCompatibleReresolutionResumesWith206() {
        val partial = tempFile().apply { writeBytes("abcd".toByteArray()) }
        val oldSource = descriptor(expectedSize = 8, url = "https://cdn.example/old.mp3")
        val metadata = DownloadPartialDescriptor.from(oldSource, bytesStored = 4)
        val newSource = oldSource.copy(sourceCandidates = listOf("https://cdn.example/new-token.mp3"))
        val transport = RecordingTransport { url, offset ->
            assertEquals("https://cdn.example/new-token.mp3", url)
            assertEquals(4L, offset)
            response(206, "efgh", contentLength = 4, rangeStart = 4, rangeTotal = 8)
        }

        val result = engine(transport).transfer(newSource, partial, metadata)

        assertTrue(result is DownloadTransferResult.BytesComplete)
        assertArrayEquals("abcdefgh".toByteArray(), partial.readBytes())
        assertEquals(listOf(4L), transport.offsets)
    }

    @Test
    fun pauseCreatesReusablePartial_thenReresolvedCompatibleSourceResumes() {
        val partial = tempFile()
        val source = descriptor(expectedSize = 8, url = "https://cdn.example/first-token.mp3")
        val commands = ArrayDeque(
            listOf(
                DownloadTransferCommand.Continue,
                DownloadTransferCommand.Continue,
                DownloadTransferCommand.Continue,
                DownloadTransferCommand.Pause,
            ),
        )
        val paused = engine(
            RecordingTransport { _, offset ->
                assertEquals(0L, offset)
                response(200, "abcdefgh", 8)
            },
            bufferSize = 4,
        ).transfer(
            source = source,
            partialFile = partial,
            command = { commands.removeFirstOrNull() ?: DownloadTransferCommand.Pause },
        )

        assertTrue(paused is DownloadTransferResult.Paused)
        assertFalse(paused.state.isTransferTerminal)
        assertEquals(4L, partial.length())
        assertEquals(4L, requireNotNull(paused.state.partial).bytesStored)

        val reresolved = source.copy(sourceCandidates = listOf("https://cdn.example/second-token.mp3"))
        val resumed = engine(
            RecordingTransport { url, offset ->
                assertEquals("https://cdn.example/second-token.mp3", url)
                assertEquals(4L, offset)
                response(206, "efgh", 4, rangeStart = 4, rangeTotal = 8)
            },
        ).transfer(reresolved, partial, paused.state.partial)

        assertTrue(resumed is DownloadTransferResult.BytesComplete)
        assertTrue(resumed.state.isTransferTerminal)
        assertArrayEquals("abcdefgh".toByteArray(), partial.readBytes())
    }

    @Test
    fun incompatibleRenditionHashCausesRestartInsteadOfAppend() {
        val partial = tempFile().apply { writeBytes("OLD!".toByteArray()) }
        val old = descriptor(hash = HASH_A, expectedSize = 8)
        val metadata = DownloadPartialDescriptor.from(old, 4)
        val replacement = descriptor(hash = HASH_B, expectedSize = 8)
        val transport = RecordingTransport { _, offset ->
            assertEquals(0L, offset)
            response(200, "new-data", 8)
        }

        val result = engine(transport).transfer(replacement, partial, metadata)

        assertTrue(result is DownloadTransferResult.BytesComplete)
        assertArrayEquals("new-data".toByteArray(), partial.readBytes())
        assertEquals(listOf(0L), transport.offsets)
    }

    @Test
    fun incompatibleSizeOrContainerCausesRestart() {
        val base = descriptor(hash = HASH_A, expectedSize = 8)
        val metadata = DownloadPartialDescriptor.from(base, 4)
        assertFalse(metadata.isCompatibleWith(base.copy(expectedFileSize = 9)))
        assertFalse(metadata.isCompatibleWith(base.copy(extension = "flac", containerFamily = DownloadContainerFamily.Flac)))
        assertTrue(metadata.isCompatibleWith(base.copy(sourceCandidates = listOf("https://other.example/token"))))
    }

    @Test
    fun physicalPartialLengthMismatchWithLedger_restartsFromZeroInsteadOfBlindAppend() {
        val partial = tempFile().apply { writeBytes("abc".toByteArray()) }
        val source = descriptor(expectedSize = 8)
        val staleLedger = DownloadPartialDescriptor.from(source, bytesStored = 4)
        val transport = RecordingTransport { _, offset ->
            assertEquals(0L, offset)
            response(200, "abcdefgh", 8)
        }

        val result = engine(transport).transfer(source, partial, staleLedger)

        assertTrue(result is DownloadTransferResult.BytesComplete)
        assertArrayEquals("abcdefgh".toByteArray(), partial.readBytes())
        assertEquals(listOf(0L), transport.offsets)
    }

    @Test
    fun serverIgnoringRangeRestartsSafelyWithoutAppendingDuplicateBytes() {
        val partial = tempFile().apply { writeBytes("abcd".toByteArray()) }
        val source = descriptor(expectedSize = 8)
        val metadata = DownloadPartialDescriptor.from(source, 4)
        val transport = RecordingTransport { _, offset ->
            assertEquals(4L, offset)
            response(200, "abcdefgh", 8)
        }

        val result = engine(transport).transfer(source, partial, metadata)

        assertTrue(result is DownloadTransferResult.BytesComplete)
        assertArrayEquals("abcdefgh".toByteArray(), partial.readBytes())
    }

    @Test
    fun mismatched206RangeRestartsWithFreshRequest() {
        val partial = tempFile().apply { writeBytes("abcd".toByteArray()) }
        val source = descriptor(expectedSize = 8)
        val metadata = DownloadPartialDescriptor.from(source, 4)
        var call = 0
        val transport = RecordingTransport { _, offset ->
            call += 1
            if (call == 1) {
                assertEquals(4L, offset)
                response(206, "WRONG", 5, rangeStart = 2, rangeTotal = 8)
            } else {
                assertEquals(0L, offset)
                response(200, "abcdefgh", 8)
            }
        }

        val result = engine(transport).transfer(source, partial, metadata)

        assertTrue(result is DownloadTransferResult.BytesComplete)
        assertArrayEquals("abcdefgh".toByteArray(), partial.readBytes())
        assertEquals(listOf(4L, 0L), transport.offsets)
    }

    @Test
    fun malformed206HeadersNeverAppendToExistingPartial() {
        data class Case(
            val name: String,
            val start: Long,
            val end: Long,
            val total: Long,
            val contentLength: Long?,
        )
        val cases = listOf(
            Case("end before start", 4, 3, 8, 0),
            Case("end reaches total", 4, 8, 8, 5),
            Case("wrong total", 4, 7, 9, 4),
            Case("content length mismatch", 4, 7, 8, 3),
        )

        cases.forEach { case ->
            val partial = tempFile().apply { writeBytes("abcd".toByteArray()) }
            val source = descriptor(expectedSize = 8)
            val metadata = DownloadPartialDescriptor.from(source, 4)
            var call = 0
            val transport = RecordingTransport { _, offset ->
                call += 1
                if (call == 1) {
                    assertEquals(case.name, 4L, offset)
                    response(
                        status = 206,
                        body = "efgh",
                        contentLength = case.contentLength,
                        rangeStart = case.start,
                        rangeEnd = case.end,
                        rangeTotal = case.total,
                    )
                } else {
                    assertEquals(case.name, 0L, offset)
                    response(200, "abcdefgh", 8)
                }
            }

            val result = engine(transport).transfer(source, partial, metadata)

            assertTrue(case.name, result is DownloadTransferResult.BytesComplete)
            assertArrayEquals(case.name, "abcdefgh".toByteArray(), partial.readBytes())
            assertEquals(case.name, listOf(4L, 0L), transport.offsets)
        }
    }

    @Test
    fun declared206RangeBodyLengthMismatchFailsSafelyWithoutBytesComplete() {
        listOf(
            response(206, "efgh", 2, rangeStart = 4, rangeEnd = 5, rangeTotal = 8),
            response(206, "ef", 4, rangeStart = 4, rangeEnd = 7, rangeTotal = 8),
        ).forEach { invalidResponse ->
            val partial = tempFile().apply { writeBytes("abcd".toByteArray()) }
            val source = descriptor(expectedSize = 8)
            val metadata = DownloadPartialDescriptor.from(source, 4)

            val result = engine(RecordingTransport { _, _ -> invalidResponse }).transfer(source, partial, metadata)

            assertTrue(result is DownloadTransferResult.Failed)
            assertTrue((result as DownloadTransferResult.Failed).failure is DownloadTransferFailure.InvalidRange)
            assertFalse(result is DownloadTransferResult.BytesComplete)
        }
    }

    @Test
    fun validFinal206RangeResumesToBytesComplete() {
        val partial = tempFile().apply { writeBytes("abcd".toByteArray()) }
        val source = descriptor(expectedSize = 10)
        val metadata = DownloadPartialDescriptor.from(source, 4)
        val result = engine(
            RecordingTransport { _, offset ->
                assertEquals(4L, offset)
                response(206, "efghij", 6, rangeStart = 4, rangeEnd = 9, rangeTotal = 10)
            },
        ).transfer(source, partial, metadata)

        assertTrue(result is DownloadTransferResult.BytesComplete)
        assertArrayEquals("abcdefghij".toByteArray(), partial.readBytes())
    }

    @Test
    fun prematureEofAndSizeMismatchAreNotBytesComplete() {
        val short = engine(RecordingTransport { _, _ -> response(200, "abcd", null) }).transfer(
            descriptor(expectedSize = 8),
            tempFile(),
        )
        assertEquals(DownloadTransferFailure.PrematureEof(expected = 8, actual = 4), (short as DownloadTransferResult.Failed).failure)

        val long = engine(RecordingTransport { _, _ -> response(200, "abcdefghi", null) }).transfer(
            descriptor(expectedSize = 8),
            tempFile(),
        )
        assertEquals(DownloadTransferFailure.SizeMismatch(expected = 8, actual = 9), (long as DownloadTransferResult.Failed).failure)
    }

    @Test
    fun networkFailureIsRetryableAndRetryPreservesStableRequestIdentity() {
        val partial = tempFile()
        var fail = true
        val transport = RecordingTransport { _, _ ->
            if (fail) throw IOException("offline")
            response(200, "abcdefgh", 8)
        }
        val source = descriptor(expectedSize = 8)
        val transfer = engine(transport)

        val first = transfer.transfer(source, partial)
        assertTrue(first is DownloadTransferResult.Failed)
        assertEquals(DownloadTransferPhase.RetryableFailure, first.state.phase)
        assertEquals(source.requestIdentity, first.state.requestIdentity)

        fail = false
        val retry = transfer.transfer(source.copy(sourceCandidates = listOf("https://cdn.example/retry.mp3")), partial, first.state.partial)
        assertTrue(retry is DownloadTransferResult.BytesComplete)
        assertEquals(source.requestIdentity, retry.state.requestIdentity)
    }

    @Test
    fun unknownExpectedSizeDoesNotClaimBytesCompleteFromEofAlone() {
        val result = engine(RecordingTransport { _, _ -> response(200, "abcd", null) }).transfer(
            descriptor(expectedSize = null),
            tempFile(),
        )

        assertTrue(result is DownloadTransferResult.AwaitingValidation)
        assertEquals(DownloadTransferPhase.AwaitingValidation, result.state.phase)
        assertNull(result.state.expectedBytes)
    }

    private fun engine(transport: DownloadTransferTransport, bufferSize: Int = 8) =
        DownloadTransferEngine(transport, bufferSize)

    private fun descriptor(
        hash: String = HASH_A,
        expectedSize: Long? = 8,
        url: String = "https://cdn.example/file.mp3",
    ) = DownloadSourceDescriptor(
        requestIdentity = DownloadRequestIdentity(
            songRef = RemoteCatalogRef(RemoteCatalogProvider.Kugou, RemoteCatalogEntityKind.Song, "855700298"),
            requestedQuality = AudioQuality.Standard,
            providerContentKey = HASH_A,
        ),
        requestedQuality = AudioQuality.Standard,
        resolvedQuality = AudioQuality.Standard,
        providerRenditionHash = hash,
        containerFamily = DownloadContainerFamily.Mp3,
        extension = "mp3",
        bitrate = 128_000,
        expectedFileSize = expectedSize,
        durationMs = 241_000,
        sourceCandidates = listOf(url),
        providerFallback = false,
        providerHashIsVerifiedChecksum = false,
    )

    private fun tempFile(): File {
        val dir = Files.createTempDirectory("d1-transfer-test").toFile().apply { deleteOnExit() }
        return File(dir, "partial.bin").apply { deleteOnExit() }
    }

    private fun response(
        status: Int,
        body: String,
        contentLength: Long?,
        rangeStart: Long? = null,
        rangeEnd: Long? = rangeStart?.let { it + body.toByteArray().size - 1L },
        rangeTotal: Long? = null,
    ) = DownloadTransferResponse(
        statusCode = status,
        input = ByteArrayInputStream(body.toByteArray()),
        contentLength = contentLength,
        contentRangeStart = rangeStart,
        contentRangeEnd = rangeEnd,
        contentRangeTotal = rangeTotal,
    )

    private class RecordingTransport(
        private val openBlock: (String, Long) -> DownloadTransferResponse,
    ) : DownloadTransferTransport {
        val offsets = mutableListOf<Long>()
        override fun open(url: String, offset: Long): DownloadTransferResponse {
            offsets += offset
            return openBlock(url, offset)
        }
    }

    private companion object {
        const val HASH_A = "e255c7511aed08294d531664b0be6805"
        const val HASH_B = "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa"
    }
}
