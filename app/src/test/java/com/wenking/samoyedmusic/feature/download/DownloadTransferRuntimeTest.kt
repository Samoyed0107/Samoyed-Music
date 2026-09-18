package com.wenking.samoyedmusic.feature.download

import com.wenking.samoyedmusic.core.model.AudioQuality
import com.wenking.samoyedmusic.core.model.RemoteCatalogEntityKind
import com.wenking.samoyedmusic.core.model.RemoteCatalogProvider
import com.wenking.samoyedmusic.core.model.RemoteCatalogRef
import java.io.ByteArrayInputStream
import java.io.File
import java.nio.file.Files
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class DownloadTransferRuntimeTest {
    @Test
    fun eachAttemptReresolvesEphemeralSource_beforeCompatiblePartialResume() = runBlocking {
        val request = request()
        val oldSource = descriptor(request, "https://cdn.example/old-token.mp3")
        val partialFile = tempFile().apply { writeBytes("abcd".toByteArray()) }
        val partial = DownloadPartialDescriptor.from(oldSource, 4)
        var resolves = 0
        val repository = DownloadSourceRepository { resolvedRequest ->
            resolves += 1
            assertEquals(request, resolvedRequest)
            DownloadSourceResult.Success(
                descriptor(request, "https://cdn.example/new-token-$resolves.mp3"),
            )
        }
        val seenUrls = mutableListOf<String>()
        val engine = DownloadTransferEngine(
            DownloadTransferTransport { url, offset ->
                seenUrls += url
                assertEquals(4L, offset)
                DownloadTransferResponse(
                    statusCode = 206,
                    input = ByteArrayInputStream("efgh".toByteArray()),
                    contentLength = 4,
                    contentRangeStart = 4,
                    contentRangeEnd = 7,
                    contentRangeTotal = 8,
                )
            },
        )
        val runtime = DownloadTransferRuntime(repository, engine)

        val result = runtime.executeAttempt(request, partialFile, partial)

        assertEquals(1, resolves)
        assertEquals(listOf("https://cdn.example/new-token-1.mp3"), seenUrls)
        val transfer = result as DownloadTransferAttemptResult.Transfer
        assertTrue(transfer.result is DownloadTransferResult.BytesComplete)
        assertArrayEquals("abcdefgh".toByteArray(), partialFile.readBytes())
    }

    @Test
    fun sourceFailureDoesNotOpenTransferTransport() = runBlocking {
        val request = request()
        var transportOpened = false
        val runtime = DownloadTransferRuntime(
            sourceRepository = DownloadSourceRepository {
                DownloadSourceResult.Failure(
                    DownloadSourceFailure.AccessRestricted(DownloadAccess.VipRequired),
                )
            },
            transferEngine = DownloadTransferEngine(
                DownloadTransferTransport { _, _ ->
                    transportOpened = true
                    error("transfer must not open")
                },
            ),
        )

        val result = runtime.executeAttempt(request, tempFile())

        assertEquals(
            DownloadTransferAttemptResult.SourceFailure(
                DownloadSourceFailure.AccessRestricted(DownloadAccess.VipRequired),
            ),
            result,
        )
        assertTrue(!transportOpened)
    }

    private fun request() = DownloadRequestIdentity(
        songRef = RemoteCatalogRef(RemoteCatalogProvider.Kugou, RemoteCatalogEntityKind.Song, "855700298"),
        requestedQuality = AudioQuality.Standard,
        providerContentKey = HASH,
    )

    private fun descriptor(request: DownloadRequestIdentity, url: String) = DownloadSourceDescriptor(
        requestIdentity = request,
        requestedQuality = AudioQuality.Standard,
        resolvedQuality = AudioQuality.Standard,
        providerRenditionHash = HASH,
        containerFamily = DownloadContainerFamily.Mp3,
        extension = "mp3",
        bitrate = 128_000,
        expectedFileSize = 8,
        durationMs = 241_000,
        sourceCandidates = listOf(url),
        providerFallback = false,
        providerHashIsVerifiedChecksum = false,
    )

    private fun tempFile(): File {
        val dir = Files.createTempDirectory("d1-runtime-test").toFile().apply { deleteOnExit() }
        return File(dir, "partial.bin").apply { deleteOnExit() }
    }

    private companion object {
        const val HASH = "e255c7511aed08294d531664b0be6805"
    }
}
