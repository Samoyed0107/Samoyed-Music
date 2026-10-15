package com.wenking.samoyedmusic.feature.video.download

import com.wenking.samoyedmusic.core.model.RemoteCatalogEntityKind
import com.wenking.samoyedmusic.core.model.RemoteCatalogProvider
import com.wenking.samoyedmusic.core.model.RemoteCatalogRef
import com.wenking.samoyedmusic.core.model.VideoRendition
import java.io.File
import java.nio.file.Files
import org.junit.Assert.assertEquals
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class VideoDownloadDomainPersistenceTest {
    @Test
    fun canonicalVideoAndRenditionDefineDurableIdentity_notEphemeralUrl() {
        val identity = VideoDownloadIdentity.from(rendition(), expectedTotalBytes = 8L)
        val primary = source(identity, listOf("https://cdn-a.example/video.mp4"))
        val backup = source(identity, listOf("https://cdn-b.example/video.mp4"))

        assertEquals(primary.identity, backup.identity)
        assertEquals(primary.identity.managedVideoDownloadId, backup.identity.managedVideoDownloadId)
        assertFalse(primary.identity.managedVideoDownloadId.contains("cdn"))
        assertNotEquals(
            identity.managedVideoDownloadId,
            VideoDownloadIdentity.from(rendition(providerHash = "hash-b"), expectedTotalBytes = 8L).managedVideoDownloadId,
        )
    }

    @Test
    fun managedVideoDownloadIdUsesUnambiguousCanonicalEncoding() {
        val left = VideoDownloadIdentity.from(
            rendition(codecFamily = "a|b", providerTier = "c"),
            expectedTotalBytes = 8L,
        )
        val right = VideoDownloadIdentity.from(
            rendition(codecFamily = "a", providerTier = "b|c"),
            expectedTotalBytes = 8L,
        )

        assertNotEquals(left.managedVideoDownloadId, right.managedVideoDownloadId)
    }

    @Test
    fun managedVideoDownloadIdIncludesExpectedTotalBytesInCanonicalIdentity() {
        val withoutTotal = VideoDownloadIdentity.from(rendition(), expectedTotalBytes = null)
        val totalEight = VideoDownloadIdentity.from(rendition(), expectedTotalBytes = 8L)
        val totalEightAgain = VideoDownloadIdentity.from(rendition(), expectedTotalBytes = 8L)
        val totalNine = VideoDownloadIdentity.from(rendition(), expectedTotalBytes = 9L)

        assertEquals(totalEight.managedVideoDownloadId, totalEightAgain.managedVideoDownloadId)
        assertNotEquals(withoutTotal.managedVideoDownloadId, totalEight.managedVideoDownloadId)
        assertNotEquals(totalEight.managedVideoDownloadId, totalNine.managedVideoDownloadId)
    }

    @Test
    fun canonicalIdentityBytesAreStableAndUnambiguousForUnicodeAndPunctuation() {
        val first = VideoDownloadIdentity.from(
            rendition(codecFamily = "编|码:AVC/猫", providerTier = "高清✨"),
            expectedTotalBytes = 8L,
        )
        val reconstructed = VideoDownloadIdentity.from(
            rendition(codecFamily = "编|码:AVC/猫", providerTier = "高清✨"),
            expectedTotalBytes = 8L,
        )
        val repartitioned = VideoDownloadIdentity.from(
            rendition(codecFamily = "编", providerTier = "码:AVC/猫|高清✨"),
            expectedTotalBytes = 8L,
        )

        assertArrayEquals(first.canonicalIdentityBytes(), reconstructed.canonicalIdentityBytes())
        assertEquals(first.managedVideoDownloadId, reconstructed.managedVideoDownloadId)
        assertNotEquals(first.managedVideoDownloadId, repartitioned.managedVideoDownloadId)
        assertThrows(IllegalArgumentException::class.java) {
            VideoDownloadRenditionIdentity(
                providerFamily = RemoteCatalogProvider.Kugou,
                codecFamily = "",
                providerTier = null,
                width = null,
                height = null,
                bitrate = null,
                declaredFileSize = null,
                providerHash = null,
                containerFamily = null,
            )
        }
    }

    @Test
    fun durableRepositoryRoundTripPreservesVideoResumeEvidence_withoutSourceUrls() {
        val stateFile = MemoryVideoDownloadStateFile()
        val repository = AtomicFileVideoDownloadRepository(stateFile)
        val identity = VideoDownloadIdentity.from(rendition(), expectedTotalBytes = 8L)
        val attempt = VideoDownloadAttempt(
            operationId = VideoDownloadOperationId.new(),
            managedVideoDownloadId = identity.managedVideoDownloadId,
            identity = identity,
            presentation = VideoDownloadPresentation("Test MV", 120_000L),
            partialPath = "/private/${identity.managedVideoDownloadId}.part",
            phase = VideoDownloadAttemptPhase.Paused,
            partial = VideoDownloadPartialDescriptor(identity, expectedTotalBytes = 8L, bytesStored = 4L),
            updatedAtEpochMillis = 123L,
        )
        repository.putAttempt(attempt)

        val payload = requireNotNull(stateFile.committed)
        assertFalse(payload.contains("https://"))
        assertFalse(payload.contains("cdn-a.example"))

        val reopened = AtomicFileVideoDownloadRepository(stateFile).getAttempt(identity.managedVideoDownloadId)
        assertEquals(attempt, reopened)
    }

    @Test
    fun removeCompletedIfCurrentIsCompareAndRemoveAndPersistsRetirement() {
        val stateFile = MemoryVideoDownloadStateFile()
        val repository = AtomicFileVideoDownloadRepository(stateFile)
        val identity = VideoDownloadIdentity.from(rendition(), expectedTotalBytes = 8L)
        val operationId = VideoDownloadOperationId.new()
        val presentation = VideoDownloadPresentation("Test MV", 120_000L)
        val attempt = VideoDownloadAttempt(
            operationId = operationId,
            managedVideoDownloadId = identity.managedVideoDownloadId,
            identity = identity,
            presentation = presentation,
            partialPath = "/private/${identity.managedVideoDownloadId}.part",
            phase = VideoDownloadAttemptPhase.Ready,
            updatedAtEpochMillis = 1L,
        )
        val completed = CompletedVideoDownload(
            operationId = operationId,
            managedVideoDownloadId = identity.managedVideoDownloadId,
            identity = identity,
            presentation = presentation,
            asset = VideoPublishedAsset("external_primary", 7L, "content://video/7", 8L),
            completedAtEpochMillis = 2L,
        )
        repository.putAttempt(attempt)
        repository.commitCompleted(attempt.managedVideoDownloadId, completed)

        assertFalse(repository.removeCompletedIfCurrent(completed.copy(completedAtEpochMillis = 3L)))
        assertEquals(completed, repository.getCompleted(identity.managedVideoDownloadId))
        assertTrue(repository.removeCompletedIfCurrent(completed))
        assertNull(AtomicFileVideoDownloadRepository(stateFile).getCompleted(identity.managedVideoDownloadId))
    }

    @Test
    fun corruptDurableStateFailsClosed() {
        val repository = AtomicFileVideoDownloadRepository(MemoryVideoDownloadStateFile("{not-json"))

        assertThrows(VideoDownloadStorageException::class.java) { repository.loadState() }
    }

    @Test
    fun partialStorageLayoutIsOwnedByNoBackupVideoDownloadDirectory() {
        val root = Files.createTempDirectory("video-download-layout").toFile().apply { deleteOnExit() }
        val layout = VideoDownloadStorageLayout(root)
        val identity = VideoDownloadIdentity.from(rendition(), expectedTotalBytes = 8L)

        assertEquals(File(root, "video_download/managed_video_download_state.json"), layout.stateFile)
        assertEquals(
            File(root, "video_download/partials/${identity.managedVideoDownloadId}.part"),
            layout.partialFile(identity.managedVideoDownloadId),
        )
    }

    @Test
    fun videoLedgerRemainsSeparateFromAudioManagedDownloadLedger() {
        val repositorySource = File(
            "src/main/java/com/wenking/samoyedmusic/feature/video/download/VideoDownloadRepository.kt",
        ).readText()

        assertTrue(repositorySource.contains("managed_video_download_state.json"))
        assertTrue(repositorySource.contains("noBackupFilesDir"))
        assertFalse(repositorySource.contains("AtomicFileManagedDownloadRepository"))
        assertFalse(repositorySource.contains("managed_download_state.json"))
    }

    private fun source(identity: VideoDownloadIdentity, urls: List<String>) = VideoDownloadSourceDescriptor(
        identity = identity,
        sourceCandidates = urls,
        expectedTotalBytes = identity.expectedTotalBytes,
        containerFamily = "mp4",
        extension = "mp4",
        mimeType = "video/mp4",
    )

    private fun rendition(
        providerHash: String = "hash-a",
        codecFamily: String = "AVC_H264",
        providerTier: String = "hd",
    ) = VideoRendition(
        videoRef = videoRef(),
        providerFamily = RemoteCatalogProvider.Kugou,
        codecFamily = codecFamily,
        providerTier = providerTier,
        width = 1280,
        height = 720,
        bitrate = 1_000_000L,
        filesize = 8L,
        providerHash = providerHash,
        containerFamily = "mp4",
    )

    private fun videoRef() = RemoteCatalogRef(RemoteCatalogProvider.Kugou, RemoteCatalogEntityKind.Video, "video-1")
}

internal class MemoryVideoDownloadStateFile(
    initial: String? = null,
) : VideoDownloadStateFile {
    var committed: String? = initial
    var failWrites: Boolean = false
    var failOnWriteNumber: Int? = null
    var writeCount: Int = 0

    override fun read(): String? = committed

    override fun write(payload: String) {
        writeCount += 1
        if (failWrites || failOnWriteNumber == writeCount) throw VideoDownloadStorageException("synthetic write failure")
        committed = payload
    }
}
