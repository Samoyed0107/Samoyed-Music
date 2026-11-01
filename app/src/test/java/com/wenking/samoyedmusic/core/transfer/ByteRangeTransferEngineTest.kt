package com.wenking.samoyedmusic.core.transfer

import java.io.ByteArrayInputStream
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.nio.file.Files
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ByteRangeTransferEngineTest {
    @Test
    fun responseCancelSignalsTransportButOwnerCloseOwnsStreamAndResponseCleanup() {
        var transportCancels = 0
        var inputCloses = 0
        var responseCloses = 0
        val input = object : InputStream() {
            override fun read(): Int = -1
            override fun close() {
                inputCloses += 1
            }
        }
        val response = ByteRangeTransferResponse(
            statusCode = 200,
            input = input,
            contentLength = 0,
            contentRangeStart = null,
            cancelAction = { transportCancels += 1 },
            closeAction = { responseCloses += 1 },
        )

        response.cancel()

        assertEquals(1, transportCancels)
        assertEquals(0, inputCloses)
        assertEquals(0, responseCloses)

        response.close()

        assertEquals(1, inputCloses)
        assertEquals(1, responseCloses)
    }

    @Test
    fun freshTransferWritesVerifiedBytesAndClosesResponse() {
        val partial = tempFile()
        val progress = mutableListOf<ByteTransferProgress>()
        var closed = false
        val transport = RecordingTransport { _, startByte, _ ->
            assertEquals(0L, startByte)
            response(200, "abcdefgh", contentLength = 8, closeAction = { closed = true })
        }

        val outcome = engine(transport, bufferSize = 4).transfer(
            sourceUrl = URL,
            destination = partial,
            startByte = 0L,
            expectedTotalBytes = 8L,
            onProgress = progress::add,
        )

        assertTrue(outcome is ByteTransferOutcome.Complete)
        assertEquals(8L, outcome.bytesTransferred)
        assertArrayEquals("abcdefgh".toByteArray(), partial.readBytes())
        assertEquals(listOf(4L, 8L), progress.map(ByteTransferProgress::bytesTransferred))
        assertTrue(progress.all { it.expectedTotalBytes == 8L })
        assertTrue(closed)
    }

    @Test
    fun compatibleResumeAppendsOnlyValidated206Range() {
        val partial = tempFile().apply { writeText("abcd") }
        val transport = RecordingTransport { _, startByte, _ ->
            assertEquals(4L, startByte)
            response(206, "efgh", contentLength = 4, rangeStart = 4, rangeEnd = 7, rangeTotal = 8)
        }

        val outcome = engine(transport).transfer(URL, partial, 4L, 8L)

        assertTrue(outcome is ByteTransferOutcome.Complete)
        assertEquals(listOf(4L), transport.starts)
        assertEquals("abcdefgh", partial.readText())
    }

    @Test
    fun unexpected200OnResumeTruncatesBeforeUsingFullBody() {
        val partial = tempFile().apply { writeText("abcd") }
        val transport = RecordingTransport { _, startByte, _ ->
            assertEquals(4L, startByte)
            response(200, "abcdefgh", contentLength = 8)
        }

        val outcome = engine(transport).transfer(URL, partial, 4L, 8L)

        assertTrue(outcome is ByteTransferOutcome.Complete)
        assertEquals("abcdefgh", partial.readText())
        assertEquals(listOf(4L), transport.starts)
    }

    @Test
    fun invalid206NeverAppendsAndRestartsSameCandidateFromZero() {
        data class Invalid(
            val start: Long?,
            val end: Long?,
            val total: Long?,
            val length: Long?,
        )
        val cases = listOf(
            Invalid(2, 7, 8, 6),
            Invalid(4, 7, 9, 4),
            Invalid(null, null, null, 4),
            Invalid(4, 7, 8, 3),
        )

        cases.forEach { invalid ->
            val partial = tempFile().apply { writeText("abcd") }
            var call = 0
            val transport = RecordingTransport { _, startByte, _ ->
                call += 1
                if (call == 1) {
                    assertEquals(4L, startByte)
                    response(
                        206,
                        "efgh",
                        contentLength = invalid.length,
                        rangeStart = invalid.start,
                        rangeEnd = invalid.end,
                        rangeTotal = invalid.total,
                    )
                } else {
                    assertEquals(0L, startByte)
                    response(200, "abcdefgh", 8)
                }
            }

            val outcome = engine(transport).transfer(URL, partial, 4L, 8L)

            assertTrue(outcome is ByteTransferOutcome.Complete)
            assertEquals(listOf(4L, 0L), transport.starts)
            assertEquals("abcdefgh", partial.readText())
        }
    }

    @Test
    fun declared206BodyMismatchRejectsAndTruncatesPartial() {
        val partial = tempFile().apply { writeText("abcd") }
        val outcome = engine(
            RecordingTransport { _, _, _ ->
                response(206, "ef", contentLength = 4, rangeStart = 4, rangeEnd = 7, rangeTotal = 8)
            },
        ).transfer(URL, partial, 4L, 8L)

        assertTrue(outcome is ByteTransferOutcome.Failed)
        assertTrue((outcome as ByteTransferOutcome.Failed).failure is ByteTransferFailure.InvalidRange)
        assertEquals(0L, partial.length())
        assertEquals(0L, outcome.bytesTransferred)
    }

    @Test
    fun expectedTotalDetectsPrematureEofAndOverrun() {
        val shortFile = tempFile()
        val short = engine(RecordingTransport { _, _, _ -> response(200, "abcd", null) })
            .transfer(URL, shortFile, 0L, 8L)
        assertEquals(ByteTransferFailure.PrematureEof(8L, 4L), (short as ByteTransferOutcome.Failed).failure)
        assertEquals(4L, short.bytesTransferred)

        val longFile = tempFile()
        val long = engine(RecordingTransport { _, _, _ -> response(200, "abcdefghi", null) })
            .transfer(URL, longFile, 0L, 8L)
        assertEquals(ByteTransferFailure.SizeMismatch(8L, 9L), (long as ByteTransferOutcome.Failed).failure)
        assertEquals(0L, long.bytesTransferred)
        assertEquals(0L, longFile.length())
    }

    @Test
    fun unknownExpectedTotalEndsAwaitingValidationNotComplete() {
        val outcome = engine(RecordingTransport { _, _, _ -> response(200, "abcd", 4) })
            .transfer(URL, tempFile(), 0L, null)

        assertTrue(outcome is ByteTransferOutcome.AwaitingValidation)
        assertEquals(4L, outcome.bytesTransferred)
        assertNull(outcome.expectedTotalBytes)
    }

    @Test
    fun pauseAndCancelRetainVerifiedPartialForMediaLayerPolicy() {
        val pausedFile = tempFile()
        val pauseCommands = ArrayDeque(
            listOf(
                ByteTransferCommand.Continue,
                ByteTransferCommand.Continue,
                ByteTransferCommand.Continue,
                ByteTransferCommand.Pause,
            ),
        )
        val paused = engine(
            RecordingTransport { _, _, _ -> response(200, "abcdefgh", 8) },
            bufferSize = 4,
        ).transfer(
            sourceUrl = URL,
            destination = pausedFile,
            startByte = 0L,
            expectedTotalBytes = 8L,
            command = { pauseCommands.removeFirstOrNull() ?: ByteTransferCommand.Pause },
        )
        assertTrue(paused is ByteTransferOutcome.Paused)
        assertEquals(4L, paused.bytesTransferred)
        assertEquals(4L, pausedFile.length())

        val cancelledFile = tempFile().apply { writeText("abcd") }
        val cancelled = engine(RecordingTransport { _, _, _ -> error("must not open") }).transfer(
            sourceUrl = URL,
            destination = cancelledFile,
            startByte = 4L,
            expectedTotalBytes = 8L,
            command = { ByteTransferCommand.Cancel },
        )
        assertTrue(cancelled is ByteTransferOutcome.Cancelled)
        assertTrue(cancelledFile.exists())
        assertEquals("abcd", cancelledFile.readText())
    }

    @Test
    fun preTransferCancelDoesNotInspectPhysicalMetadataWhenLengthWouldThrowIOException() {
        val partial = tempFile().apply { writeText("stale") }
        val fileAccess = CancelMetadataTrapFileAccess(IOException("length must not be read"))

        val outcome = engine(
            transport = RecordingTransport { _, _, _ -> error("must not open") },
            fileAccess = fileAccess,
        ).transfer(
            sourceUrl = URL,
            destination = partial,
            startByte = 0L,
            expectedTotalBytes = 8L,
            command = { ByteTransferCommand.Cancel },
        )

        assertTrue(outcome is ByteTransferOutcome.Cancelled)
        assertEquals(0L, outcome.bytesTransferred)
        assertEquals(0, fileAccess.existsCalls)
        assertEquals(0, fileAccess.lengthCalls)
        assertEquals("stale", partial.readText())
    }

    @Test
    fun preTransferCancelDoesNotInspectPhysicalMetadataWhenLengthWouldThrowSecurityException() {
        val partial = tempFile().apply { writeText("stale") }
        val fileAccess = CancelMetadataTrapFileAccess(SecurityException("length must not be read"))

        val outcome = engine(
            transport = RecordingTransport { _, _, _ -> error("must not open") },
            fileAccess = fileAccess,
        ).transfer(
            sourceUrl = URL,
            destination = partial,
            startByte = 0L,
            expectedTotalBytes = 8L,
            command = { ByteTransferCommand.Cancel },
        )

        assertTrue(outcome is ByteTransferOutcome.Cancelled)
        assertEquals(0L, outcome.bytesTransferred)
        assertEquals(0, fileAccess.existsCalls)
        assertEquals(0, fileAccess.lengthCalls)
        assertEquals("stale", partial.readText())
    }

    @Test
    fun midTransferCancelReturnsVerifiedBytesWithoutLengthInspection() {
        val partial = tempFile()
        val fileAccess = CancelMetadataTrapFileAccess(IOException("length must not be read"))
        val control = ByteTransferControl()
        val progress = mutableListOf<ByteTransferProgress>()

        val outcome = engine(
            transport = RecordingTransport { _, _, _ -> response(200, "abcdefgh", 8) },
            bufferSize = 4,
            fileAccess = fileAccess,
        ).transfer(
            sourceUrl = URL,
            destination = partial,
            startByte = 0L,
            expectedTotalBytes = 8L,
            control = control,
            onProgress = { observed ->
                progress += observed
                control.request(ByteTransferCommand.Cancel)
            },
        )

        assertTrue(outcome is ByteTransferOutcome.Cancelled)
        assertEquals(4L, outcome.bytesTransferred)
        assertEquals(listOf(4L), progress.map(ByteTransferProgress::bytesTransferred))
        assertEquals(0, fileAccess.lengthCalls)
        assertEquals("abcd", partial.readText())
    }

    @Test
    fun fresh200DeclaredContentLengthMustMatchKnownExpectedTotal() {
        listOf(4L, 9L).forEach { declaredLength ->
            val partial = tempFile()
            val outcome = engine(
                RecordingTransport { _, _, _ -> response(200, "abcdefgh", declaredLength) },
            ).transfer(URL, partial, 0L, 8L)

            assertTrue("declaredLength=$declaredLength", outcome is ByteTransferOutcome.Failed)
            assertTrue(
                "declaredLength=$declaredLength",
                (outcome as ByteTransferOutcome.Failed).failure is ByteTransferFailure.InvalidRange,
            )
            assertEquals(0L, outcome.bytesTransferred)
        }

        val unknownLength = engine(
            RecordingTransport { _, _, _ -> response(200, "abcdefgh", null) },
        ).transfer(URL, tempFile(), 0L, 8L)
        assertTrue(unknownLength is ByteTransferOutcome.Complete)
    }

    @Test
    fun externalCancelInterruptsBlockedReadAndClosesResources() {
        val blocking = BlockingInputStream()
        var responseClosed = false
        val control = ByteTransferControl()
        val engine = engine(
            RecordingTransport { _, _, _ ->
                response(
                    status = 200,
                    input = blocking,
                    contentLength = 8,
                    cancelAction = blocking::cancelTransport,
                    closeAction = { responseClosed = true },
                )
            },
        )
        val partial = tempFile()
        val executor = Executors.newSingleThreadExecutor()
        try {
            val future = executor.submit<ByteTransferOutcome> {
                engine.transfer(URL, partial, 0L, 8L, control = control)
            }
            assertTrue(blocking.entered.await(2, TimeUnit.SECONDS))

            control.request(ByteTransferCommand.Cancel)
            val outcome = future.get(2, TimeUnit.SECONDS)

            assertTrue(outcome is ByteTransferOutcome.Cancelled)
            assertTrue(blocking.closed)
            assertTrue(responseClosed)
            assertTrue(partial.exists())
        } finally {
            executor.shutdownNow()
        }
    }

    @Test
    fun openFailureIsDistinguishedFromReadFailureForMediaSpecificCandidatePolicy() {
        val open = engine(RecordingTransport { _, _, _ -> throw IOException("connect") })
            .transfer(URL, tempFile(), 0L, 8L) as ByteTransferOutcome.Failed
        assertEquals(ByteTransferNetworkStage.Open, (open.failure as ByteTransferFailure.Network).stage)

        val read = engine(
            RecordingTransport { _, _, _ ->
                response(
                    status = 200,
                    input = object : InputStream() {
                        override fun read(): Int = throw IOException("reset")
                        override fun read(b: ByteArray, off: Int, len: Int): Int = throw IOException("reset")
                    },
                    contentLength = 8,
                )
            },
        ).transfer(URL, tempFile(), 0L, 8L) as ByteTransferOutcome.Failed
        assertEquals(ByteTransferNetworkStage.Read, (read.failure as ByteTransferFailure.Network).stage)
    }

    private fun engine(
        transport: ByteRangeTransferTransport,
        bufferSize: Int = 8,
        fileAccess: ByteTransferFileAccess = SystemByteTransferFileAccess,
    ) = ByteRangeTransferEngine(transport, bufferSize, fileAccess)

    private fun tempFile(): File {
        val dir = Files.createTempDirectory("byte-range-transfer").toFile().apply { deleteOnExit() }
        return File(dir, "partial.bin").apply { deleteOnExit() }
    }

    private fun response(
        status: Int,
        body: String,
        contentLength: Long?,
        rangeStart: Long? = null,
        rangeEnd: Long? = rangeStart?.let { it + body.toByteArray().size - 1L },
        rangeTotal: Long? = null,
        closeAction: () -> Unit = {},
    ) = response(
        status = status,
        input = ByteArrayInputStream(body.toByteArray()),
        contentLength = contentLength,
        rangeStart = rangeStart,
        rangeEnd = rangeEnd,
        rangeTotal = rangeTotal,
        closeAction = closeAction,
    )

    private fun response(
        status: Int,
        input: InputStream,
        contentLength: Long?,
        rangeStart: Long? = null,
        rangeEnd: Long? = null,
        rangeTotal: Long? = null,
        cancelAction: () -> Unit = {},
        closeAction: () -> Unit = {},
    ) = ByteRangeTransferResponse(
        statusCode = status,
        input = input,
        contentLength = contentLength,
        contentRangeStart = rangeStart,
        contentRangeEnd = rangeEnd,
        contentRangeTotal = rangeTotal,
        cancelAction = cancelAction,
        closeAction = closeAction,
    )

    private class RecordingTransport(
        private val block: (String, Long, ByteTransferControl) -> ByteRangeTransferResponse,
    ) : ByteRangeTransferTransport {
        val starts = mutableListOf<Long>()

        override fun open(url: String, startByte: Long): ByteRangeTransferResponse =
            openCancellable(url, startByte, ByteTransferControl())

        override fun openCancellable(
            url: String,
            startByte: Long,
            control: ByteTransferControl,
        ): ByteRangeTransferResponse {
            starts += startByte
            return block(url, startByte, control)
        }
    }

    private class CancelMetadataTrapFileAccess(
        private val lengthFailure: Throwable,
    ) : ByteTransferFileAccess {
        private val delegate = SystemByteTransferFileAccess
        var existsCalls = 0
            private set
        var lengthCalls = 0
            private set

        override fun ensureParent(file: File) = delegate.ensureParent(file)

        override fun exists(file: File): Boolean {
            existsCalls += 1
            return delegate.exists(file)
        }

        override fun length(file: File): Long {
            lengthCalls += 1
            when (lengthFailure) {
                is IOException -> throw lengthFailure
                is SecurityException -> throw lengthFailure
                else -> throw IllegalArgumentException("unsupported synthetic failure", lengthFailure)
            }
        }

        override fun truncate(file: File) = delegate.truncate(file)
        override fun delete(file: File) = delegate.delete(file)
        override fun openOutput(file: File, append: Boolean) = delegate.openOutput(file, append)
    }

    private class BlockingInputStream : InputStream() {
        val entered = CountDownLatch(1)
        private val released = CountDownLatch(1)
        @Volatile private var transportCancelled = false
        @Volatile var closed = false
            private set

        override fun read(): Int {
            val one = ByteArray(1)
            val count = read(one, 0, 1)
            return if (count < 0) -1 else one[0].toInt() and 0xff
        }

        override fun read(b: ByteArray, off: Int, len: Int): Int {
            entered.countDown()
            released.await(2, TimeUnit.SECONDS)
            if (transportCancelled || closed) throw IOException("cancelled")
            return -1
        }

        fun cancelTransport() {
            transportCancelled = true
            released.countDown()
        }

        override fun close() {
            closed = true
            released.countDown()
        }
    }

    private companion object {
        const val URL = "https://cdn.example/media.bin"
    }
}
