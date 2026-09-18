package com.wenking.samoyedmusic.feature.download

import com.wenking.samoyedmusic.core.model.AudioQuality
import com.wenking.samoyedmusic.core.model.RemoteCatalogEntityKind
import com.wenking.samoyedmusic.core.model.RemoteCatalogProvider
import com.wenking.samoyedmusic.core.model.RemoteCatalogRef
import java.io.ByteArrayInputStream
import java.io.File
import java.io.IOException
import java.io.OutputStream
import java.nio.file.Files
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
