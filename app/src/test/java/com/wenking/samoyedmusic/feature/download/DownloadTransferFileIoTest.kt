package com.wenking.samoyedmusic.feature.download

import com.wenking.samoyedmusic.core.model.AudioQuality
import com.wenking.samoyedmusic.core.model.RemoteCatalogEntityKind
import com.wenking.samoyedmusic.core.model.RemoteCatalogProvider
import com.wenking.samoyedmusic.core.model.RemoteCatalogRef
import java.io.ByteArrayInputStream
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.nio.file.Files
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DownloadTransferFileIoTest {
    @Test
    fun localOpenWriteAndFlushFailures_areIoNotNetwork() {
        listOf("open", "write", "flush").forEach { failurePoint ->
            val fileAccess = FailingFileAccess(failurePoint)
            val engine = DownloadTransferEngine(
                transport = DownloadTransferTransport { _, _ -> response("abcdefgh") },
                fileAccess = fileAccess,
            )

            val result = engine.transfer(descriptor(), tempFile())

            assertTrue(failurePoint, result is DownloadTransferResult.Failed)
            assertTrue(failurePoint, (result as DownloadTransferResult.Failed).failure is DownloadTransferFailure.Io)
        }
    }

    @Test
    fun restartTruncateFailure_closesNetworkResponseAndReturnsIo() {
        val partial = tempFile().apply { writeBytes("abcd".toByteArray()) }
        val source = descriptor()
        val recorded = DownloadPartialDescriptor.from(source, 4)
        var closed = false
        val engine = DownloadTransferEngine(
            transport = DownloadTransferTransport { _, _ ->
                DownloadTransferResponse(
                    statusCode = 200,
                    input = ByteArrayInputStream("abcdefgh".toByteArray()),
                    contentLength = 8,
                    contentRangeStart = null,
                    contentRangeEnd = null,
                    contentRangeTotal = null,
                    closeAction = { closed = true },
                )
            },
            fileAccess = FailingFileAccess("truncate"),
        )

        val result = engine.transfer(source, partial, recorded)

        assertTrue(result is DownloadTransferResult.Failed)
        assertTrue((result as DownloadTransferResult.Failed).failure is DownloadTransferFailure.Io)
        assertTrue(closed)
    }

    @Test
    fun cancelCleanupFailure_isIoAndNeverSuccessfulCancelled() {
        val partial = tempFile().apply { writeBytes("abcd".toByteArray()) }
        val engine = DownloadTransferEngine(
            transport = DownloadTransferTransport { _, _ -> error("must not open") },
            fileAccess = FailingFileAccess("delete"),
        )

        val result = engine.transfer(
            source = descriptor(),
            partialFile = partial,
            command = { DownloadTransferCommand.Cancel },
        )

        assertTrue(result is DownloadTransferResult.Failed)
        assertTrue((result as DownloadTransferResult.Failed).failure is DownloadTransferFailure.Io)
        assertTrue(partial.exists())
    }

    @Test
    fun audioCancelDeletesPartialWithoutConsultingLengthMetadata() {
        val partial = tempFile().apply { writeBytes("abcd".toByteArray()) }
        val source = descriptor()
        val recordedPartial = DownloadPartialDescriptor.from(source, bytesStored = 4L)
        val fileAccess = CancelLengthTrapFileAccess(IOException("cancel must not inspect length"))
        val engine = DownloadTransferEngine(
            transport = DownloadTransferTransport { _, _ -> error("must not open") },
            fileAccess = fileAccess,
        )

        val result = engine.transfer(
            source = source,
            partialFile = partial,
            recordedPartial = recordedPartial,
            command = { DownloadTransferCommand.Cancel },
        )

        assertTrue(result is DownloadTransferResult.Cancelled)
        assertEquals(0, fileAccess.lengthCalls)
        assertEquals(1, fileAccess.deleteCalls)
        assertFalse(partial.exists())
    }

    @Test
    fun audioCancelWithRecordedPartialAlsoBypassesSecurityFailingLengthMetadata() {
        val partial = tempFile().apply { writeBytes("abcd".toByteArray()) }
        val source = descriptor()
        val recordedPartial = DownloadPartialDescriptor.from(source, bytesStored = 4L)
        val fileAccess = CancelLengthTrapFileAccess(SecurityException("cancel must not inspect length"))
        val result = DownloadTransferEngine(
            transport = DownloadTransferTransport { _, _ -> error("must not open") },
            fileAccess = fileAccess,
        ).transfer(
            source = source,
            partialFile = partial,
            recordedPartial = recordedPartial,
            command = { DownloadTransferCommand.Cancel },
        )

        assertTrue(result is DownloadTransferResult.Cancelled)
        assertEquals(0, fileAccess.lengthCalls)
        assertEquals(1, fileAccess.deleteCalls)
        assertFalse(partial.exists())
    }

    @Test
    fun alreadyRequestedPauseStillInspectsRecordedPartialMetadataAndIsObservedOnce() {
        val partial = tempFile().apply { writeBytes("abcd".toByteArray()) }
        val source = descriptor()
        val recordedPartial = DownloadPartialDescriptor.from(source, bytesStored = 4L)
        val fileAccess = CountingResumeFileAccess()
        var commandCalls = 0
        val result = DownloadTransferEngine(
            transport = DownloadTransferTransport { _, _ -> error("pause must not open network") },
            fileAccess = fileAccess,
        ).transfer(
            source = source,
            partialFile = partial,
            recordedPartial = recordedPartial,
            command = {
                commandCalls += 1
                DownloadTransferCommand.Pause
            },
        )

        assertTrue(result is DownloadTransferResult.Paused)
        assertEquals(1, commandCalls)
        assertEquals(3, fileAccess.lengthCalls)
        assertEquals(4L, result.state.bytesTransferred)
        assertEquals("abcd", partial.readText())
    }

    @Test
    fun preflightContinueIsForwardedOnceBeforeNextStatefulCommandAndKeepsResumeOffset() {
        val partial = tempFile().apply { writeBytes("abcd".toByteArray()) }
        val source = descriptor()
        val recordedPartial = DownloadPartialDescriptor.from(source, bytesStored = 4L)
        val fileAccess = CountingResumeFileAccess()
        val commands = ArrayDeque(listOf(DownloadTransferCommand.Continue, DownloadTransferCommand.Pause))
        var commandCalls = 0
        val openedOffsets = mutableListOf<Long>()
        val result = DownloadTransferEngine(
            transport = DownloadTransferTransport { _, offset ->
                openedOffsets += offset
                DownloadTransferResponse(
                    statusCode = 206,
                    input = ByteArrayInputStream("efgh".toByteArray()),
                    contentLength = 4,
                    contentRangeStart = 4,
                    contentRangeEnd = 7,
                    contentRangeTotal = 8,
                )
            },
            fileAccess = fileAccess,
        ).transfer(
            source = source,
            partialFile = partial,
            recordedPartial = recordedPartial,
            command = {
                commandCalls += 1
                commands.removeFirstOrNull() ?: DownloadTransferCommand.Pause
            },
        )

        assertTrue(result is DownloadTransferResult.Paused)
        assertEquals(2, commandCalls)
        assertEquals(listOf(4L), openedOffsets)
        assertEquals(4L, result.state.bytesTransferred)
        assertEquals("abcd", partial.readText())
    }

    @Test
    fun transportOpenFailureWithLocalLengthIOException_isAudioIo() {
        val engine = DownloadTransferEngine(
            transport = DownloadTransferTransport { _, _ -> throw IOException("network open failed") },
            fileAccess = FailOnSecondMetadataInspection(IOException("length failed"), failFromExists = false),
        )

        val result = engine.transfer(descriptor(), tempFile())

        assertTrue(result is DownloadTransferResult.Failed)
        assertTrue((result as DownloadTransferResult.Failed).failure is DownloadTransferFailure.Io)
    }

    @Test
    fun transportOpenFailureWithLocalExistsSecurityException_isAudioIo() {
        val engine = DownloadTransferEngine(
            transport = DownloadTransferTransport { _, _ -> throw IOException("network open failed") },
            fileAccess = FailOnSecondMetadataInspection(SecurityException("exists denied"), failFromExists = true),
        )

        val result = engine.transfer(descriptor(), tempFile())

        assertTrue(result is DownloadTransferResult.Failed)
        assertTrue((result as DownloadTransferResult.Failed).failure is DownloadTransferFailure.Io)
    }

    @Test
    fun midBodyReadFailureWithLocalLengthIOException_isAudioIo() {
        val engine = DownloadTransferEngine(
            transport = DownloadTransferTransport { _, _ ->
                DownloadTransferResponse(
                    statusCode = 200,
                    input = object : InputStream() {
                        override fun read(): Int = throw IOException("network read failed")
                        override fun read(b: ByteArray, off: Int, len: Int): Int = throw IOException("network read failed")
                    },
                    contentLength = 8,
                    contentRangeStart = null,
                    contentRangeEnd = null,
                    contentRangeTotal = null,
                )
            },
            fileAccess = FailOnSecondMetadataInspection(IOException("length failed"), failFromExists = false),
        )

        val result = engine.transfer(descriptor(), tempFile())

        assertTrue(result is DownloadTransferResult.Failed)
        assertTrue((result as DownloadTransferResult.Failed).failure is DownloadTransferFailure.Io)
    }

    @Test
    fun transportFailureWithSuccessfulLocalMetadataInspection_remainsAudioNetwork() {
        val result = DownloadTransferEngine(
            transport = DownloadTransferTransport { _, _ -> throw IOException("offline") },
        ).transfer(descriptor(), tempFile())

        assertTrue(result is DownloadTransferResult.Failed)
        assertTrue((result as DownloadTransferResult.Failed).failure is DownloadTransferFailure.Network)
    }

    private class FailingFileAccess(private val point: String) : DownloadPartialFileAccess {
        private val delegate = SystemDownloadPartialFileAccess

        override fun ensureParent(file: File) = delegate.ensureParent(file)
        override fun exists(file: File): Boolean = delegate.exists(file)
        override fun length(file: File): Long = delegate.length(file)
        override fun truncate(file: File) {
            if (point == "truncate") throw IOException("truncate failed")
            delegate.truncate(file)
        }
        override fun delete(file: File) {
            if (point == "delete") throw IOException("delete failed")
            delegate.delete(file)
        }
        override fun openOutput(file: File, append: Boolean): OutputStream {
            if (point == "open") throw IOException("open failed")
            if (point == "write" || point == "flush") {
                return object : OutputStream() {
                    override fun write(b: Int) {
                        if (point == "write") throw IOException("write failed")
                    }
                    override fun write(b: ByteArray, off: Int, len: Int) {
                        if (point == "write") throw IOException("write failed")
                    }
                    override fun flush() {
                        if (point == "flush") throw IOException("flush failed")
                    }
                }
            }
            return delegate.openOutput(file, append)
        }
    }

    private class CancelLengthTrapFileAccess(
        private val failure: Throwable,
    ) : DownloadPartialFileAccess {
        private val delegate = SystemDownloadPartialFileAccess
        var lengthCalls: Int = 0
            private set
        var deleteCalls: Int = 0
            private set

        override fun ensureParent(file: File) = delegate.ensureParent(file)
        override fun exists(file: File): Boolean = delegate.exists(file)
        override fun length(file: File): Long {
            lengthCalls += 1
            return when (failure) {
                is IOException -> throw failure
                is SecurityException -> throw failure
                else -> throw IllegalArgumentException("unsupported synthetic failure", failure)
            }
        }
        override fun truncate(file: File) = delegate.truncate(file)
        override fun delete(file: File) {
            deleteCalls += 1
            delegate.delete(file)
        }
        override fun openOutput(file: File, append: Boolean): OutputStream = delegate.openOutput(file, append)
    }

    private class CountingResumeFileAccess : DownloadPartialFileAccess {
        private val delegate = SystemDownloadPartialFileAccess
        var lengthCalls: Int = 0
            private set

        override fun ensureParent(file: File) = delegate.ensureParent(file)
        override fun exists(file: File): Boolean = delegate.exists(file)
        override fun length(file: File): Long {
            lengthCalls += 1
            return delegate.length(file)
        }
        override fun truncate(file: File) = delegate.truncate(file)
        override fun delete(file: File) = delegate.delete(file)
        override fun openOutput(file: File, append: Boolean): OutputStream = delegate.openOutput(file, append)
    }

    private class FailOnSecondMetadataInspection(
        private val failure: Throwable,
        private val failFromExists: Boolean,
    ) : DownloadPartialFileAccess {
        private val delegate = SystemDownloadPartialFileAccess
        private var existsCalls = 0

        override fun ensureParent(file: File) = delegate.ensureParent(file)

        override fun exists(file: File): Boolean {
            existsCalls += 1
            if (existsCalls == 1) return false
            if (failFromExists) throwFailure()
            return true
        }

        override fun length(file: File): Long = throwFailure()
        override fun truncate(file: File) = delegate.truncate(file)
        override fun delete(file: File) = delegate.delete(file)
        override fun openOutput(file: File, append: Boolean): OutputStream = delegate.openOutput(file, append)

        private fun throwFailure(): Nothing = when (failure) {
            is IOException -> throw failure
            is SecurityException -> throw failure
            else -> throw IllegalArgumentException("unsupported synthetic failure", failure)
        }
    }

    private fun response(body: String) = DownloadTransferResponse(
        statusCode = 200,
        input = ByteArrayInputStream(body.toByteArray()),
        contentLength = body.length.toLong(),
        contentRangeStart = null,
        contentRangeEnd = null,
        contentRangeTotal = null,
    )

    private fun descriptor() = DownloadSourceDescriptor(
        requestIdentity = DownloadRequestIdentity(
            RemoteCatalogRef(RemoteCatalogProvider.Kugou, RemoteCatalogEntityKind.Song, "855700298"),
            AudioQuality.Standard,
            HASH,
        ),
        requestedQuality = AudioQuality.Standard,
        resolvedQuality = AudioQuality.Standard,
        providerRenditionHash = HASH,
        containerFamily = DownloadContainerFamily.Mp3,
        extension = "mp3",
        bitrate = 128_000,
        expectedFileSize = 8,
        durationMs = 1_000,
        sourceCandidates = listOf("https://cdn.example/file.mp3"),
        providerFallback = false,
    )

    private fun tempFile(): File {
        val dir = Files.createTempDirectory("d1-io-test").toFile().apply { deleteOnExit() }
        return File(dir, "partial.bin").apply { deleteOnExit() }
    }

    private companion object {
        const val HASH = "e255c7511aed08294d531664b0be6805"
    }
}
