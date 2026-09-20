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
import com.wenking.samoyedmusic.feature.video.VideoSourceResolutionFailure
import com.wenking.samoyedmusic.feature.video.VideoSourceResolutionResult
import java.io.ByteArrayInputStream
import java.io.File
import java.nio.file.Files
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class VideoDownloadLifecycleTest {
    @Test
    fun sourceResolutionFailureIsPersistedAsRetryableDurableState() = runBlocking {
        val fixture = fixture(
            sourceRepository = VideoSourceRepository {
                VideoSourceResolutionResult.Failure(VideoSourceResolutionFailure.InvalidResponse)
            },
        )
        val attempt = fixture.coordinator.admit(rendition(), presentation(), 1L)

        val result = fixture.coordinator.execute(attempt.managedVideoDownloadId, rendition(), 2L)

        assertTrue(result is VideoDownloadTransferAttemptResult.SourceFailure)
        val stored = requireNotNull(fixture.repository.getAttempt(attempt.managedVideoDownloadId))
        assertEquals(VideoDownloadAttemptPhase.FailedSource, stored.phase)
        assertNull(stored.partial)
        assertTrue(stored.failureDetail?.isNotBlank() == true)
    }

    @Test
    fun pausePersistsVerifiedCheckpointAndSurvivesRepositoryReload() = runBlocking {
        val fixture = fixture()
        val attempt = fixture.coordinator.admit(rendition(), presentation(), 1L)
        val partialFile = File(attempt.partialPath).apply {
            parentFile?.mkdirs()
            writeText("abcd")
        }
        fixture.repository.putAttempt(
            attempt.copy(
                phase = VideoDownloadAttemptPhase.TransferInProgress,
                partial = VideoDownloadPartialDescriptor(attempt.identity, 8L, 4L),
            ),
        )

        fixture.coordinator.execute(
            attempt.managedVideoDownloadId,
            rendition(),
            2L,
            command = { ByteTransferCommand.Pause },
        )

        val reopened = AtomicFileVideoDownloadRepository(fixture.stateFile)
            .getAttempt(attempt.managedVideoDownloadId)
        assertEquals(VideoDownloadAttemptPhase.Paused, reopened?.phase)
        assertEquals(4L, reopened?.partial?.bytesStored)
        assertEquals(4L, partialFile.length())
    }

    @Test
    fun cancelRemovesAttemptOnlyAfterOwnedPartialCleanupSucceeds() = runBlocking {
        val fixture = fixture()
        val attempt = fixture.coordinator.admit(rendition(), presentation(), 1L)
        val partialFile = File(attempt.partialPath).apply {
            parentFile?.mkdirs()
            writeText("abcd")
        }
        fixture.repository.putAttempt(
            attempt.copy(
                phase = VideoDownloadAttemptPhase.TransferInProgress,
                partial = VideoDownloadPartialDescriptor(attempt.identity, 8L, 4L),
            ),
        )

        fixture.coordinator.execute(
            attempt.managedVideoDownloadId,
            rendition(),
            2L,
            command = { ByteTransferCommand.Cancel },
        )

        assertNull(fixture.repository.getAttempt(attempt.managedVideoDownloadId))
        assertFalse(partialFile.exists())
    }

    @Test
    fun cancelCleanupFailureRetainsCleanupRequiredDurableTruth() = runBlocking {
        val fixture = fixture(partialStore = FailingDeletePartialStore)
        val attempt = fixture.coordinator.admit(rendition(), presentation(), 1L)
        val partialFile = File(attempt.partialPath).apply {
            parentFile?.mkdirs()
            writeText("abcd")
        }
        fixture.repository.putAttempt(
            attempt.copy(
                phase = VideoDownloadAttemptPhase.TransferInProgress,
                partial = VideoDownloadPartialDescriptor(attempt.identity, 8L, 4L),
            ),
        )

        fixture.coordinator.execute(
            attempt.managedVideoDownloadId,
            rendition(),
            2L,
            command = { ByteTransferCommand.Cancel },
        )

        val stored = requireNotNull(fixture.repository.getAttempt(attempt.managedVideoDownloadId))
        assertEquals(VideoDownloadAttemptPhase.CleanupRequired, stored.phase)
        assertEquals(4L, stored.partial?.bytesStored)
        assertTrue(partialFile.exists())
    }

    @Test
    fun reconcileNeverPromotesPhysicalBytesBeyondDurableVerifiedOffset() {
        val fixture = fixture()
        val attempt = fixture.coordinator.admit(rendition(), presentation(), 1L)
        val partialFile = File(attempt.partialPath).apply {
            parentFile?.mkdirs()
            writeText("abcdef")
        }
        fixture.repository.putAttempt(
            attempt.copy(
                phase = VideoDownloadAttemptPhase.TransferInProgress,
                partial = VideoDownloadPartialDescriptor(attempt.identity, 8L, 4L),
            ),
        )

        val reconciled = requireNotNull(fixture.coordinator.reconcile(attempt.managedVideoDownloadId, 2L))

        assertEquals(4L, reconciled.partial?.bytesStored)
        assertEquals(4L, partialFile.length())
        assertEquals(VideoDownloadAttemptPhase.Paused, reconciled.phase)
    }

    @Test
    fun reconcileShorterOrMissingPartialFailsClosedWithoutResumableBytes() {
        val fixture = fixture()
        val attempt = fixture.coordinator.admit(rendition(), presentation(), 1L)
        val partialFile = File(attempt.partialPath).apply {
            parentFile?.mkdirs()
            writeText("ab")
        }
        fixture.repository.putAttempt(
            attempt.copy(
                phase = VideoDownloadAttemptPhase.TransferInProgress,
                partial = VideoDownloadPartialDescriptor(attempt.identity, 8L, 4L),
            ),
        )

        val shorter = requireNotNull(fixture.coordinator.reconcile(attempt.managedVideoDownloadId, 2L))
        assertNull(shorter.partial)
        assertEquals(VideoDownloadAttemptPhase.FailedTransfer, shorter.phase)
        assertFalse(partialFile.exists())

        val second = fixture.coordinator.admit(rendition(providerHash = "hash-b"), presentation(), 3L)
        fixture.repository.putAttempt(
            second.copy(
                phase = VideoDownloadAttemptPhase.TransferInProgress,
                partial = VideoDownloadPartialDescriptor(second.identity, 8L, 4L),
            ),
        )
        val missing = requireNotNull(fixture.coordinator.reconcile(second.managedVideoDownloadId, 4L))
        assertNull(missing.partial)
        assertEquals(VideoDownloadAttemptPhase.FailedTransfer, missing.phase)
    }

    @Test
    fun staleTransferringReloadConvergesToPausedWhenVerifiedPartialMatches() {
        val fixture = fixture()
        val attempt = fixture.coordinator.admit(rendition(), presentation(), 1L)
        val partialFile = File(attempt.partialPath).apply {
            parentFile?.mkdirs()
            writeText("abcd")
        }
        fixture.repository.putAttempt(
            attempt.copy(
                phase = VideoDownloadAttemptPhase.TransferInProgress,
                partial = VideoDownloadPartialDescriptor(attempt.identity, 8L, 4L),
            ),
        )

        val reconciled = requireNotNull(fixture.coordinator.reconcile(attempt.managedVideoDownloadId, 2L))

        assertEquals(VideoDownloadAttemptPhase.Paused, reconciled.phase)
        assertEquals(4L, reconciled.partial?.bytesStored)
        assertEquals(4L, partialFile.length())
    }

    @Test
    fun activePublicationOwnershipCannotBeOverwrittenByTransferExecution() = runBlocking {
        var resolutionCount = 0
        val fixture = fixture(
            sourceRepository = VideoSourceRepository {
                resolutionCount += 1
                VideoSourceResolutionResult.Failure(VideoSourceResolutionFailure.InvalidResponse)
            },
        )
        val admitted = fixture.coordinator.admit(rendition(), presentation(), 1L)
        val owned = VideoOwnedMediaStoreAsset(
            volumeName = "external_primary",
            mediaStoreId = 42L,
            contentUri = "content://media/external_primary/video/media/42",
        )
        val pending = admitted.copy(
            phase = VideoDownloadAttemptPhase.MediaStorePending,
            publicationIntent = VideoDownloadPublicationIntent(
                managedVideoDownloadId = admitted.managedVideoDownloadId,
                publicationToken = "0123456789abcdef0123456789abcdef",
                collectionUri = VIDEO_DOWNLOAD_MEDIASTORE_COLLECTION_URI,
                volumeName = VIDEO_DOWNLOAD_MEDIASTORE_VOLUME_NAME,
                relativePath = VIDEO_DOWNLOAD_MEDIASTORE_RELATIVE_PATH,
                pendingDisplayName = ".samoyed_pending_0123456789abcdef0123456789abcdef.mp4",
                finalDisplayName = "Lifecycle MV.mp4",
                containerFamily = "mp4",
                extension = "mp4",
                mimeType = "video/mp4",
                presentation = admitted.presentation,
                expectedTotalBytes = requireNotNull(admitted.identity.expectedTotalBytes),
            ),
            ownedMediaStoreAsset = owned,
        )
        fixture.repository.putAttempt(pending)

        val result = fixture.coordinator.execute(admitted.managedVideoDownloadId, rendition(), 2L)

        assertTrue(result is VideoDownloadTransferAttemptResult.InvalidResolvedSource)
        assertEquals(0, resolutionCount)
        assertEquals(pending, fixture.repository.getAttempt(admitted.managedVideoDownloadId))
    }

    @Test
    fun resolvedExpectedTotalRekeysUnknownIdentityThroughExistingReplaceAttemptPath() = runBlocking {
        val fixture = fixture()
        val unresolvedRendition = rendition(filesize = null)
        val admitted = fixture.coordinator.admit(unresolvedRendition, presentation(), 1L)
        val oldPartial = File(admitted.partialPath).apply {
            parentFile?.mkdirs()
            writeText("abcd")
        }
        fixture.repository.putAttempt(
            admitted.copy(
                phase = VideoDownloadAttemptPhase.Paused,
                partial = VideoDownloadPartialDescriptor(admitted.identity, expectedTotalBytes = null, bytesStored = 4L),
            ),
        )

        val result = fixture.coordinator.execute(admitted.managedVideoDownloadId, unresolvedRendition, 2L)

        assertTrue(result is VideoDownloadTransferAttemptResult.Transfer)
        val resolvedIdentity = VideoDownloadIdentity.from(unresolvedRendition, expectedTotalBytes = 8L)
        assertNotEquals(admitted.managedVideoDownloadId, resolvedIdentity.managedVideoDownloadId)
        assertNull(fixture.repository.getAttempt(admitted.managedVideoDownloadId))
        assertFalse(oldPartial.exists())
        val migrated = requireNotNull(fixture.repository.getAttempt(resolvedIdentity.managedVideoDownloadId))
        assertEquals(resolvedIdentity, migrated.identity)
        assertEquals(VideoDownloadAttemptPhase.TransferBytesComplete, migrated.phase)
        assertEquals(resolvedIdentity.managedVideoDownloadId, File(migrated.partialPath).nameWithoutExtension)
        assertEquals(setOf(resolvedIdentity.managedVideoDownloadId), fixture.repository.loadState().activeAttemptsById.keys)
    }

    private fun fixture(
        sourceRepository: VideoSourceRepository = successfulSourceRepository(),
        partialStore: VideoDownloadPartialStore = SystemVideoDownloadPartialStore,
    ): Fixture {
        val root = Files.createTempDirectory("video-download-lifecycle").toFile().apply { deleteOnExit() }
        val stateFile = MemoryVideoDownloadStateFile()
        val repository = AtomicFileVideoDownloadRepository(stateFile)
        val coordinator = VideoDownloadLifecycleCoordinator(
            repository = repository,
            storageLayout = VideoDownloadStorageLayout(root),
            sourceRepository = sourceRepository,
            transferEngine = VideoDownloadTransferEngine(
                object : ByteRangeTransferTransport {
                    override fun open(url: String, startByte: Long): ByteRangeTransferResponse =
                        response(
                            status = if (startByte == 0L) 200 else 206,
                            body = if (startByte == 0L) "abcdefgh" else "efgh",
                            contentLength = if (startByte == 0L) 8L else 4L,
                            rangeStart = startByte.takeIf { it > 0L },
                            rangeEnd = 7L.takeIf { startByte > 0L },
                            rangeTotal = 8L.takeIf { startByte > 0L },
                        )
                },
            ),
            partialStore = partialStore,
        )
        return Fixture(stateFile, repository, coordinator)
    }

    private fun successfulSourceRepository() = VideoSourceRepository { requested ->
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

    private fun presentation() = VideoDownloadPresentation("Lifecycle MV", 120_000L)

    private fun rendition(
        providerHash: String = "hash-a",
        containerFamily: String? = "mp4",
        filesize: Long? = 8L,
    ) = VideoRendition(
        videoRef = RemoteCatalogRef(RemoteCatalogProvider.Kugou, RemoteCatalogEntityKind.Video, "video-$providerHash"),
        providerFamily = RemoteCatalogProvider.Kugou,
        codecFamily = "AVC_H264",
        providerTier = "hd",
        width = 1280,
        height = 720,
        bitrate = 1_000_000L,
        filesize = filesize,
        providerHash = providerHash,
        containerFamily = containerFamily,
    )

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

    private data class Fixture(
        val stateFile: MemoryVideoDownloadStateFile,
        val repository: AtomicFileVideoDownloadRepository,
        val coordinator: VideoDownloadLifecycleCoordinator,
    )

    private object FailingDeletePartialStore : VideoDownloadPartialStore by SystemVideoDownloadPartialStore {
        override fun delete(file: File): Boolean = false
    }
}
