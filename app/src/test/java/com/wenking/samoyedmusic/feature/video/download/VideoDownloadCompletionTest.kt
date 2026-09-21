package com.wenking.samoyedmusic.feature.video.download

import com.wenking.samoyedmusic.core.model.RemoteCatalogEntityKind
import com.wenking.samoyedmusic.core.model.RemoteCatalogProvider
import com.wenking.samoyedmusic.core.model.RemoteCatalogRef
import com.wenking.samoyedmusic.core.model.VideoRendition
import java.io.File
import java.io.IOException
import java.nio.file.Files
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class VideoDownloadCompletionTest {
    @Test
    fun successfulMediaStoreVideoPublicationThenDurableCommitIsCompletedBoundary() = runBlocking {
        val repository = AtomicFileVideoDownloadRepository(MemoryVideoDownloadStateFile())
        val publisher = FakePublisher()
        val partial = tempFile("abcdefgh")
        val attempt = attempt(partial)
        repository.putAttempt(attempt)

        val result = VideoDownloadCoordinator(repository, publisher).complete(
            attempt.managedVideoDownloadId,
            completedTransfer(),
            partial,
            nowEpochMillis = 999L,
        )

        assertTrue(result is VideoDownloadCompletionResult.Completed)
        assertNull(repository.getAttempt(attempt.managedVideoDownloadId))
        val completed = requireNotNull(repository.getCompleted(attempt.managedVideoDownloadId))
        assertEquals(VideoPublishedAsset("external_primary", 42L, "content://media/external_primary/video/media/42", 8L), completed.asset)
        assertEquals(1, publisher.publishCount)
    }

    @Test
    fun onlyDurableTransferBytesCompleteMayAuthorizePublication() = runBlocking {
        val forbiddenPhases = listOf(
            VideoDownloadAttemptPhase.Ready,
            VideoDownloadAttemptPhase.Paused,
            VideoDownloadAttemptPhase.TransferInProgress,
            VideoDownloadAttemptPhase.FailedSource,
            VideoDownloadAttemptPhase.CleanupRequired,
        )
        forbiddenPhases.forEachIndexed { index, phase ->
            val repository = AtomicFileVideoDownloadRepository(MemoryVideoDownloadStateFile())
            val publisher = FakePublisher()
            val partial = tempFile("abcdefgh")
            val attempt = attempt(partial, phase = phase)
            repository.putAttempt(attempt)

            val result = VideoDownloadCoordinator(repository, publisher).complete(
                attempt.managedVideoDownloadId,
                completedTransfer(),
                partial,
                nowEpochMillis = 100L + index,
            )

            assertTrue("$phase must be rejected", result is VideoDownloadCompletionResult.Rejected)
            assertEquals("$phase must not create a MediaStore row", 0, publisher.publishCount)
        }
    }

    @Test
    fun durableCompletionRequiresExactOwnedPartialPathAndCheckpoint() = runBlocking {
        val repository = AtomicFileVideoDownloadRepository(MemoryVideoDownloadStateFile())
        val publisher = FakePublisher()
        val partial = tempFile("abcdefgh")
        val attempt = attempt(partial)
        repository.putAttempt(attempt)

        val wrongPath = tempFile("abcdefgh")
        val wrongPathResult = VideoDownloadCoordinator(repository, publisher).complete(
            attempt.managedVideoDownloadId,
            completedTransfer(),
            wrongPath,
            999L,
        )
        assertTrue(wrongPathResult is VideoDownloadCompletionResult.Rejected)
        assertEquals(0, publisher.publishCount)

        val wrongBytes = VideoDownloadTransferResult.BytesComplete(
            VideoDownloadTransferState(
                identity = attempt.identity,
                bytesTransferred = 7L,
                expectedBytes = 8L,
                partial = VideoDownloadPartialDescriptor(attempt.identity, 8L, 7L),
            ),
        )
        val wrongBytesResult = VideoDownloadCoordinator(repository, publisher).complete(
            attempt.managedVideoDownloadId,
            wrongBytes,
            partial,
            1_000L,
        )
        assertTrue(wrongBytesResult is VideoDownloadCompletionResult.Rejected)
        assertEquals(0, publisher.publishCount)
    }

    @Test
    fun staleOrIdentityMismatchedBytesCompleteCannotAuthorizePublication() = runBlocking {
        val repository = AtomicFileVideoDownloadRepository(MemoryVideoDownloadStateFile())
        val publisher = FakePublisher()
        val partial = tempFile("abcdefgh")
        val attempt = attempt(partial)
        repository.putAttempt(attempt)
        val staleIdentity = VideoDownloadIdentity.from(
            attempt.identity.toVideoRendition(),
            expectedTotalBytes = 9L,
        )
        val forged = VideoDownloadTransferResult.BytesComplete(
            VideoDownloadTransferState(
                identity = staleIdentity,
                bytesTransferred = 9L,
                expectedBytes = 9L,
                partial = VideoDownloadPartialDescriptor(staleIdentity, 9L, 9L),
            ),
        )

        val result = VideoDownloadCoordinator(repository, publisher).complete(
            attempt.managedVideoDownloadId,
            forged,
            partial,
            999L,
        )

        assertTrue(result is VideoDownloadCompletionResult.Rejected)
        assertEquals(0, publisher.publishCount)
    }

    @Test
    fun publicationIntentIsDurableBeforeInsertAndExactUriIsDurableBeforeCopy() = runBlocking {
        val repository = AtomicFileVideoDownloadRepository(MemoryVideoDownloadStateFile())
        val partial = tempFile("abcdefgh")
        val attempt = attempt(partial)
        repository.putAttempt(attempt)
        lateinit var publisher: RecoveryFakePublisher
        publisher = RecoveryFakePublisher(
            onCreate = { intent ->
                val durable = requireNotNull(repository.getAttempt(attempt.managedVideoDownloadId))
                assertEquals(VideoDownloadAttemptPhase.PublishingIntent, durable.phase)
                assertEquals(intent, durable.publicationIntent)
                assertNull(durable.ownedMediaStoreAsset)
            },
            onCopy = { asset ->
                val durable = requireNotNull(repository.getAttempt(attempt.managedVideoDownloadId))
                assertEquals(VideoDownloadAttemptPhase.MediaStorePending, durable.phase)
                assertEquals(asset, durable.ownedMediaStoreAsset)
            },
        )

        val result = VideoDownloadCoordinator(repository, publisher) { FIXED_PUBLICATION_TOKEN }.complete(
            attempt.managedVideoDownloadId,
            completedTransfer(),
            partial,
            999L,
        )

        assertTrue(result is VideoDownloadCompletionResult.Completed)
        assertEquals(1, publisher.createCount)
        assertEquals(publisher.row, repository.getCompleted(attempt.managedVideoDownloadId)?.asset?.let {
            VideoOwnedMediaStoreAsset(it.volumeName, it.mediaStoreId, it.contentUri)
        })
    }

    @Test
    fun crashAfterInsertBeforeExactUriPersistenceRecoversSamePendingRowWithoutSecondInsert() = runBlocking {
        val stateFile = MemoryVideoDownloadStateFile()
        val repository = AtomicFileVideoDownloadRepository(stateFile)
        val partial = tempFile("abcdefgh")
        val attempt = attempt(partial)
        repository.putAttempt(attempt)
        val publisher = RecoveryFakePublisher(crashAfterInsert = true)
        val coordinator = VideoDownloadCoordinator(repository, publisher) { FIXED_PUBLICATION_TOKEN }

        try {
            coordinator.complete(attempt.managedVideoDownloadId, completedTransfer(), partial, 999L)
            fail("Expected simulated process death after MediaStore insert")
        } catch (_: SimulatedProcessDeath) {
            // Intent must be the last durable truth because the exact URI write never happened.
        }

        val afterCrash = requireNotNull(repository.getAttempt(attempt.managedVideoDownloadId))
        assertEquals(VideoDownloadAttemptPhase.PublishingIntent, afterCrash.phase)
        assertEquals(FIXED_PUBLICATION_TOKEN, afterCrash.publicationIntent?.publicationToken)
        assertNull(afterCrash.ownedMediaStoreAsset)
        assertEquals(1, publisher.createCount)

        publisher.crashAfterInsert = false
        val reopened = AtomicFileVideoDownloadRepository(stateFile)
        val result = VideoDownloadCoordinator(reopened, publisher) { error("must reuse durable intent") }.complete(
            attempt.managedVideoDownloadId,
            completedTransfer(),
            partial,
            1_000L,
        )

        assertTrue(result is VideoDownloadCompletionResult.Completed)
        assertEquals(1, publisher.createCount)
        assertEquals(1, publisher.findCount)
        assertEquals(listOf(publisher.row), publisher.copiedAssets)
        assertEquals(listOf(publisher.row), publisher.finalizedAssets)
    }

    @Test
    fun publishingIntentZeroMatchRemainsTruthfulAndRetryableWithoutFabricatedAsset() = runBlocking {
        val stateFile = MemoryVideoDownloadStateFile()
        val repository = AtomicFileVideoDownloadRepository(stateFile)
        val partial = tempFile("abcdefgh")
        val attempt = attempt(partial)
        repository.putAttempt(attempt)
        val publisher = RecoveryFakePublisher(crashBeforeInsert = true)
        try {
            VideoDownloadCoordinator(repository, publisher) { FIXED_PUBLICATION_TOKEN }.complete(
                attempt.managedVideoDownloadId,
                completedTransfer(),
                partial,
                999L,
            )
            fail("Expected simulated process death before MediaStore insert")
        } catch (_: SimulatedProcessDeath) {
        }

        publisher.crashBeforeInsert = false
        publisher.createFailure = IOException("synthetic retryable insert failure")
        val reopened = AtomicFileVideoDownloadRepository(stateFile)
        val result = VideoDownloadCoordinator(reopened, publisher) { error("must reuse durable intent") }.complete(
            attempt.managedVideoDownloadId,
            completedTransfer(),
            partial,
            1_000L,
        )

        assertTrue(result is VideoDownloadCompletionResult.Failed)
        val durable = requireNotNull(reopened.getAttempt(attempt.managedVideoDownloadId))
        assertEquals(VideoDownloadAttemptPhase.PublishingIntent, durable.phase)
        assertTrue(durable.publicationIntent != null)
        assertNull(durable.ownedMediaStoreAsset)
        assertEquals(2, publisher.createCount)
        assertEquals(1, publisher.findCount)
        assertTrue(publisher.rows.isEmpty())
    }

    @Test
    fun publishingIntentIndeterminateLookupNeverReinsertsAndRetryReconcilesFirst() = runBlocking {
        val stateFile = MemoryVideoDownloadStateFile()
        val repository = AtomicFileVideoDownloadRepository(stateFile)
        val partial = tempFile("abcdefgh")
        val attempt = attempt(partial)
        repository.putAttempt(attempt)
        val publisher = RecoveryFakePublisher(crashAfterInsert = true)
        try {
            VideoDownloadCoordinator(repository, publisher) { FIXED_PUBLICATION_TOKEN }.complete(
                attempt.managedVideoDownloadId,
                completedTransfer(),
                partial,
                999L,
            )
            fail("Expected simulated process death after MediaStore insert")
        } catch (_: SimulatedProcessDeath) {
        }

        val afterCrash = requireNotNull(repository.getAttempt(attempt.managedVideoDownloadId))
        assertEquals(VideoDownloadAttemptPhase.PublishingIntent, afterCrash.phase)
        assertNull(afterCrash.ownedMediaStoreAsset)
        assertEquals(1, publisher.createCount)
        assertEquals(listOf(publisher.row), publisher.rows)

        publisher.crashAfterInsert = false
        publisher.findFailure = IOException("synthetic lookup unavailable")
        val reopened = AtomicFileVideoDownloadRepository(stateFile)
        val indeterminate = VideoDownloadCoordinator(reopened, publisher) { error("must reuse durable intent") }.complete(
            attempt.managedVideoDownloadId,
            completedTransfer(),
            partial,
            1_000L,
        )

        assertTrue(indeterminate is VideoDownloadCompletionResult.Failed)
        val durable = requireNotNull(reopened.getAttempt(attempt.managedVideoDownloadId))
        assertEquals(VideoDownloadAttemptPhase.PublishingIntent, durable.phase)
        assertTrue(durable.publicationIntent != null)
        assertNull(durable.ownedMediaStoreAsset)
        assertEquals(1, publisher.createCount)
        assertEquals(1, publisher.findCount)

        publisher.findFailure = null
        val retried = VideoDownloadCoordinator(reopened, publisher) { error("must reuse durable intent") }.complete(
            attempt.managedVideoDownloadId,
            completedTransfer(),
            partial,
            1_001L,
        )

        assertTrue(retried is VideoDownloadCompletionResult.Completed)
        assertEquals(1, publisher.createCount)
        assertEquals(2, publisher.findCount)
        assertEquals(listOf(publisher.row), publisher.copiedAssets)
        assertEquals(listOf(publisher.row), publisher.finalizedAssets)
    }

    @Test
    fun publishingIntentMultipleMatchesNeverGuessesOrReinserts() = runBlocking {
        val stateFile = MemoryVideoDownloadStateFile()
        val repository = AtomicFileVideoDownloadRepository(stateFile)
        val partial = tempFile("abcdefgh")
        val attempt = attempt(partial)
        repository.putAttempt(attempt)
        val publisher = RecoveryFakePublisher(crashAfterInsert = true)
        try {
            VideoDownloadCoordinator(repository, publisher) { FIXED_PUBLICATION_TOKEN }.complete(
                attempt.managedVideoDownloadId,
                completedTransfer(),
                partial,
                999L,
            )
            fail("Expected simulated process death after MediaStore insert")
        } catch (_: SimulatedProcessDeath) {
        }
        publisher.crashAfterInsert = false
        publisher.forcedLookup = VideoDownloadPendingLookup.Ambiguous(2)

        val reopened = AtomicFileVideoDownloadRepository(stateFile)
        val result = VideoDownloadCoordinator(reopened, publisher) { error("must reuse durable intent") }.complete(
            attempt.managedVideoDownloadId,
            completedTransfer(),
            partial,
            1_000L,
        )

        assertTrue(result is VideoDownloadCompletionResult.Failed)
        val durable = requireNotNull(reopened.getAttempt(attempt.managedVideoDownloadId))
        assertEquals(VideoDownloadAttemptPhase.CleanupRequired, durable.phase)
        assertTrue(durable.publicationIntent != null)
        assertNull(durable.ownedMediaStoreAsset)
        assertEquals(1, publisher.createCount)
        assertEquals(1, publisher.findCount)
    }

    @Test
    fun publicationFailureNeverBecomesCompleted() = runBlocking {
        val repository = AtomicFileVideoDownloadRepository(MemoryVideoDownloadStateFile())
        val publisher = FakePublisher(failPublish = true)
        val partial = tempFile("abcdefgh")
        val attempt = attempt(partial)
        repository.putAttempt(attempt)

        val result = VideoDownloadCoordinator(repository, publisher).complete(
            attempt.managedVideoDownloadId,
            completedTransfer(),
            partial,
            nowEpochMillis = 999L,
        )

        assertTrue(result is VideoDownloadCompletionResult.Failed)
        assertNull(repository.getCompleted(attempt.managedVideoDownloadId))
        assertEquals(VideoDownloadAttemptPhase.PublishingIntent, repository.getAttempt(attempt.managedVideoDownloadId)?.phase)
        assertTrue(repository.getAttempt(attempt.managedVideoDownloadId)?.publicationIntent != null)
    }

    @Test
    fun durableCompletedCommitFailurePreservesPublishedAwaitingCommitForRecovery() = runBlocking {
        val stateFile = MemoryVideoDownloadStateFile()
        val repository = AtomicFileVideoDownloadRepository(stateFile)
        val publisher = FakePublisher()
        val partial = tempFile("abcdefgh")
        val attempt = attempt(partial)
        repository.putAttempt(attempt) // write 1
        stateFile.failOnWriteNumber = 5 // Publishing=2, Pending=3, AwaitingCommit=4, commitCompleted=5

        val result = VideoDownloadCoordinator(repository, publisher).complete(
            attempt.managedVideoDownloadId,
            completedTransfer(),
            partial,
            nowEpochMillis = 999L,
        )

        assertTrue(result is VideoDownloadCompletionResult.Failed)
        assertNull(repository.getCompleted(attempt.managedVideoDownloadId))
        val stored = requireNotNull(repository.getAttempt(attempt.managedVideoDownloadId))
        assertEquals(VideoDownloadAttemptPhase.PublishedAwaitingDurableCommit, stored.phase)
        assertEquals(publisher.publishedAsset, stored.publishedAsset)
        assertEquals(0, publisher.deleted.size)
        assertTrue(partial.exists())
    }

    @Test
    fun durableCommitFailureDoesNotRequireRollbackToRetainExactPublishedAsset() = runBlocking {
        val stateFile = MemoryVideoDownloadStateFile()
        val repository = AtomicFileVideoDownloadRepository(stateFile)
        val publisher = FakePublisher(deleteResult = false)
        val partial = tempFile("abcdefgh")
        val attempt = attempt(partial)
        repository.putAttempt(attempt)
        stateFile.failOnWriteNumber = 5

        val result = VideoDownloadCoordinator(repository, publisher).complete(
            attempt.managedVideoDownloadId,
            completedTransfer(),
            partial,
            nowEpochMillis = 999L,
        )

        assertTrue(result is VideoDownloadCompletionResult.Failed)
        assertNull(repository.getCompleted(attempt.managedVideoDownloadId))
        val stored = requireNotNull(repository.getAttempt(attempt.managedVideoDownloadId))
        assertEquals(VideoDownloadAttemptPhase.PublishedAwaitingDurableCommit, stored.phase)
        assertEquals(publisher.publishedAsset, stored.publishedAsset)
        assertEquals(0, publisher.deleted.size)
        assertTrue(partial.exists())
    }

    @Test
    fun copyFailureWithSuccessfulCleanupReturnsRetryableFailedPublish() = runBlocking {
        val repository = AtomicFileVideoDownloadRepository(MemoryVideoDownloadStateFile())
        val publisher = PhasedFakePublisher(failCopy = true)
        val partial = tempFile("abcdefgh")
        val attempt = attempt(partial)
        repository.putAttempt(attempt)

        val result = VideoDownloadCoordinator(repository, publisher).complete(
            attempt.managedVideoDownloadId,
            completedTransfer(),
            partial,
            999L,
        )

        assertTrue(result is VideoDownloadCompletionResult.Failed)
        val stored = requireNotNull(repository.getAttempt(attempt.managedVideoDownloadId))
        assertEquals(VideoDownloadAttemptPhase.FailedPublish, stored.phase)
        assertNull(stored.ownedMediaStoreAsset)
        assertNull(stored.publishedAsset)
        assertEquals(1, publisher.deleteCalls)
        assertTrue(partial.exists())
    }

    @Test
    fun copyFailureWithDeleteZeroPersistsCleanupRequiredOwnedAsset() = runBlocking {
        val repository = AtomicFileVideoDownloadRepository(MemoryVideoDownloadStateFile())
        val publisher = PhasedFakePublisher(failCopy = true, deleteResult = false)
        val partial = tempFile("abcdefgh")
        val attempt = attempt(partial)
        repository.putAttempt(attempt)

        VideoDownloadCoordinator(repository, publisher).complete(
            attempt.managedVideoDownloadId,
            completedTransfer(),
            partial,
            999L,
        )

        val stored = requireNotNull(repository.getAttempt(attempt.managedVideoDownloadId))
        assertEquals(VideoDownloadAttemptPhase.CleanupRequired, stored.phase)
        assertEquals(publisher.ownedAsset, stored.ownedMediaStoreAsset)
        assertNull(stored.publishedAsset)
        assertTrue(partial.exists())
    }

    @Test
    fun finalizeFailureWithUnavailableOwnedInspectionPersistsCleanupRequiredOwnedAsset() = runBlocking {
        val repository = AtomicFileVideoDownloadRepository(MemoryVideoDownloadStateFile())
        val publisher = PhasedFakePublisher(failFinalize = true)
        val partial = tempFile("abcdefgh")
        val attempt = attempt(partial)
        repository.putAttempt(attempt)

        VideoDownloadCoordinator(repository, publisher).complete(
            attempt.managedVideoDownloadId,
            completedTransfer(),
            partial,
            999L,
        )

        val stored = requireNotNull(repository.getAttempt(attempt.managedVideoDownloadId))
        assertEquals(VideoDownloadAttemptPhase.CleanupRequired, stored.phase)
        assertEquals(publisher.ownedAsset, stored.ownedMediaStoreAsset)
        assertNull(stored.publishedAsset)
        assertTrue(partial.exists())
        assertEquals(0, publisher.deleteCalls)
    }

    @Test
    fun durableCommitFailureWithDeleteZeroStillPreservesRecoverableFinalizedAsset() = runBlocking {
        val stateFile = MemoryVideoDownloadStateFile()
        val repository = AtomicFileVideoDownloadRepository(stateFile)
        val publisher = PhasedFakePublisher(deleteResult = false)
        val partial = tempFile("abcdefgh")
        val attempt = attempt(partial)
        repository.putAttempt(attempt)
        // Publishing=2, MediaStorePending=3, PublishedAwaitingCommit=4, commitCompleted=5.
        stateFile.failOnWriteNumber = 5

        VideoDownloadCoordinator(repository, publisher).complete(
            attempt.managedVideoDownloadId,
            completedTransfer(),
            partial,
            999L,
        )

        assertNull(repository.getCompleted(attempt.managedVideoDownloadId))
        val stored = requireNotNull(repository.getAttempt(attempt.managedVideoDownloadId))
        assertEquals(VideoDownloadAttemptPhase.PublishedAwaitingDurableCommit, stored.phase)
        assertEquals(publisher.ownedAsset, stored.ownedMediaStoreAsset)
        assertEquals(publisher.publishedAsset, stored.publishedAsset)
        assertEquals(0, publisher.deleteCalls)
        assertTrue(partial.exists())
    }

    @Test
    fun durableCommitFailureDoesNotInvokeDeleteEvenWhenDeleteWouldThrow() = runBlocking {
        val stateFile = MemoryVideoDownloadStateFile()
        val repository = AtomicFileVideoDownloadRepository(stateFile)
        val publisher = PhasedFakePublisher(throwDelete = true)
        val partial = tempFile("abcdefgh")
        val attempt = attempt(partial)
        repository.putAttempt(attempt)
        stateFile.failOnWriteNumber = 5

        VideoDownloadCoordinator(repository, publisher).complete(
            attempt.managedVideoDownloadId,
            completedTransfer(),
            partial,
            999L,
        )

        val stored = requireNotNull(repository.getAttempt(attempt.managedVideoDownloadId))
        assertEquals(VideoDownloadAttemptPhase.PublishedAwaitingDurableCommit, stored.phase)
        assertEquals(publisher.ownedAsset, stored.ownedMediaStoreAsset)
        assertEquals(publisher.publishedAsset, stored.publishedAsset)
        assertEquals(0, publisher.deleteCalls)
        assertTrue(partial.exists())
    }

    @Test
    fun interruptedOwnedPublicationReloadRejectsRepublishAndConvergesByExactCleanup() = runBlocking {
        val stateFile = MemoryVideoDownloadStateFile()
        val repository = AtomicFileVideoDownloadRepository(stateFile)
        val publisher = PhasedFakePublisher()
        val partial = tempFile("abcdefgh")
        val base = attempt(partial)
        repository.putAttempt(
            base.copy(
                phase = VideoDownloadAttemptPhase.MediaStorePending,
                publicationIntent = publicationIntent(base.identity, base.presentation),
                ownedMediaStoreAsset = publisher.ownedAsset,
            ),
        )
        val reopened = AtomicFileVideoDownloadRepository(stateFile)
        val coordinator = VideoDownloadCoordinator(reopened, publisher)

        val duplicate = coordinator.complete(
            base.managedVideoDownloadId,
            completedTransfer(),
            partial,
            999L,
        )
        assertTrue(duplicate is VideoDownloadCompletionResult.Rejected)
        assertEquals(0, publisher.deleteCalls)

        val recovered = requireNotNull(coordinator.cleanupOwnedPublication(base.managedVideoDownloadId, 1_000L))
        assertEquals(VideoDownloadAttemptPhase.FailedPublish, recovered.phase)
        assertNull(recovered.ownedMediaStoreAsset)
        assertNull(recovered.publishedAsset)
        assertEquals(1, publisher.deleteCalls)
        assertTrue(partial.exists())
    }

    @Test
    fun mediaStoreAdapterTargetsVideoExternalPrimaryAndFrozenMoviesPath_withoutBroadStoragePermission() {
        val source = File(
            "src/main/java/com/wenking/samoyedmusic/feature/video/download/data/mediastore/MediaStoreVideoDownloadPublisher.kt",
        ).readText()
        val manifest = File("src/main/AndroidManifest.xml").readText()

        assertTrue(source.contains("MediaStore.Video.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)"))
        assertTrue(source.contains("Movies/Samoyed Music/Downloads/"))
        assertFalse(source.contains("MediaStore.Audio"))
        assertFalse(manifest.contains("MANAGE_EXTERNAL_STORAGE"))
        assertFalse(manifest.contains("MANAGE_MEDIA"))
        assertFalse(manifest.contains("WRITE_EXTERNAL_STORAGE"))
        assertFalse(manifest.contains("READ_MEDIA_VIDEO"))
    }

    private fun attempt(
        file: File,
        phase: VideoDownloadAttemptPhase = VideoDownloadAttemptPhase.TransferBytesComplete,
        identity: VideoDownloadIdentity = identity(),
    ): VideoDownloadAttempt {
        return VideoDownloadAttempt(
            operationId = VideoDownloadOperationId.new(),
            managedVideoDownloadId = identity.managedVideoDownloadId,
            identity = identity,
            presentation = VideoDownloadPresentation("Test MV", 120_000L),
            partialPath = file.absolutePath,
            phase = phase,
            partial = VideoDownloadPartialDescriptor(identity, 8L, 8L),
            updatedAtEpochMillis = 1L,
        )
    }

    private fun completedTransfer(): VideoDownloadTransferResult.BytesComplete {
        val identity = identity()
        val partial = VideoDownloadPartialDescriptor(identity, 8L, 8L)
        return VideoDownloadTransferResult.BytesComplete(
            VideoDownloadTransferState(identity, 8L, 8L, partial),
        )
    }

    private fun publicationIntent(
        identity: VideoDownloadIdentity,
        presentation: VideoDownloadPresentation,
    ) = VideoDownloadPublicationIntent(
        managedVideoDownloadId = identity.managedVideoDownloadId,
        publicationToken = FIXED_PUBLICATION_TOKEN,
        collectionUri = VIDEO_DOWNLOAD_MEDIASTORE_COLLECTION_URI,
        volumeName = VIDEO_DOWNLOAD_MEDIASTORE_VOLUME_NAME,
        relativePath = VIDEO_DOWNLOAD_MEDIASTORE_RELATIVE_PATH,
        pendingDisplayName = ".samoyed_pending_$FIXED_PUBLICATION_TOKEN.mp4",
        finalDisplayName = "Test MV.mp4",
        containerFamily = "mp4",
        extension = "mp4",
        mimeType = "video/mp4",
        presentation = presentation,
        expectedTotalBytes = requireNotNull(identity.expectedTotalBytes),
    )

    private fun identity() = VideoDownloadIdentity.from(
        VideoRendition(
            videoRef = RemoteCatalogRef(RemoteCatalogProvider.Kugou, RemoteCatalogEntityKind.Video, "video-1"),
            providerFamily = RemoteCatalogProvider.Kugou,
            codecFamily = "AVC_H264",
            providerTier = "hd",
            width = 1280,
            height = 720,
            bitrate = 1_000_000L,
            filesize = 8L,
            providerHash = "hash-a",
            containerFamily = "mp4",
        ),
        expectedTotalBytes = 8L,
    )

    private fun tempFile(content: String): File {
        val dir = Files.createTempDirectory("video-download-completion").toFile().apply { deleteOnExit() }
        return File(dir, "partial.part").apply {
            writeText(content)
            deleteOnExit()
        }
    }

    private class FakePublisher(
        private val failPublish: Boolean = false,
        private val deleteResult: Boolean = true,
    ) : VideoDownloadPublisher {
        var publishCount = 0
        val deleted = mutableListOf<VideoOwnedMediaStoreAsset>()
        val ownedAsset = VideoOwnedMediaStoreAsset(
            "external_primary",
            42L,
            "content://media/external_primary/video/media/42",
        )
        val publishedAsset = VideoPublishedAsset(
            ownedAsset.volumeName,
            requireNotNull(ownedAsset.mediaStoreId),
            ownedAsset.contentUri,
            8L,
        )

        override fun createPending(intent: VideoDownloadPublicationIntent): VideoOwnedMediaStoreAsset {
            publishCount += 1
            if (failPublish) throw IOException("synthetic publication failure")
            return ownedAsset
        }

        override fun findPending(intent: VideoDownloadPublicationIntent): VideoDownloadPendingLookup =
            VideoDownloadPendingLookup.None

        override fun copyIntoPending(asset: VideoOwnedMediaStoreAsset, privatePartial: File): Long = privatePartial.length()

        override fun finalizePending(
            asset: VideoOwnedMediaStoreAsset,
            intent: VideoDownloadPublicationIntent,
            byteSize: Long,
        ): VideoPublishedAsset =
            publishedAsset.copy(byteSize = byteSize)

        override fun delete(asset: VideoOwnedMediaStoreAsset): Boolean {
            deleted += asset
            return deleteResult
        }
    }

    private class PhasedFakePublisher(
        private val failCopy: Boolean = false,
        private val failFinalize: Boolean = false,
        private val deleteResult: Boolean = true,
        private val throwDelete: Boolean = false,
    ) : VideoDownloadPublisher {
        val ownedAsset = VideoOwnedMediaStoreAsset(
            "external_primary",
            42L,
            "content://media/external_primary/video/media/42",
        )
        val publishedAsset = VideoPublishedAsset(
            ownedAsset.volumeName,
            requireNotNull(ownedAsset.mediaStoreId),
            ownedAsset.contentUri,
            8L,
        )
        var deleteCalls = 0

        override fun createPending(intent: VideoDownloadPublicationIntent): VideoOwnedMediaStoreAsset = ownedAsset

        override fun findPending(intent: VideoDownloadPublicationIntent): VideoDownloadPendingLookup =
            VideoDownloadPendingLookup.None

        override fun copyIntoPending(asset: VideoOwnedMediaStoreAsset, privatePartial: File): Long {
            if (failCopy) throw IOException("synthetic copy failure")
            return privatePartial.length()
        }

        override fun finalizePending(
            asset: VideoOwnedMediaStoreAsset,
            intent: VideoDownloadPublicationIntent,
            byteSize: Long,
        ): VideoPublishedAsset {
            if (failFinalize) throw IOException("synthetic finalize failure")
            return publishedAsset.copy(byteSize = byteSize)
        }

        override fun delete(asset: VideoOwnedMediaStoreAsset): Boolean {
            deleteCalls += 1
            if (throwDelete) throw IOException("synthetic delete failure")
            return deleteResult
        }
    }

    private class RecoveryFakePublisher(
        var crashAfterInsert: Boolean = false,
        var crashBeforeInsert: Boolean = false,
        var createFailure: IOException? = null,
        var findFailure: IOException? = null,
        var forcedLookup: VideoDownloadPendingLookup? = null,
        private val onCreate: (VideoDownloadPublicationIntent) -> Unit = {},
        private val onCopy: (VideoOwnedMediaStoreAsset) -> Unit = {},
    ) : VideoDownloadPublisher {
        val row = VideoOwnedMediaStoreAsset(
            "external_primary",
            77L,
            "content://media/external_primary/video/media/77",
        )
        val rows = mutableListOf<VideoOwnedMediaStoreAsset>()
        val copiedAssets = mutableListOf<VideoOwnedMediaStoreAsset>()
        val finalizedAssets = mutableListOf<VideoOwnedMediaStoreAsset>()
        var createCount = 0
        var findCount = 0

        override fun createPending(intent: VideoDownloadPublicationIntent): VideoOwnedMediaStoreAsset {
            createCount += 1
            onCreate(intent)
            if (crashBeforeInsert) throw SimulatedProcessDeath()
            createFailure?.let { throw it }
            if (row !in rows) rows += row
            if (crashAfterInsert) throw SimulatedProcessDeath()
            return row
        }

        override fun findPending(intent: VideoDownloadPublicationIntent): VideoDownloadPendingLookup {
            findCount += 1
            findFailure?.let { throw it }
            return forcedLookup ?: when (rows.size) {
                0 -> VideoDownloadPendingLookup.None
                1 -> VideoDownloadPendingLookup.One(rows.single())
                else -> VideoDownloadPendingLookup.Ambiguous(rows.size)
            }
        }

        override fun copyIntoPending(asset: VideoOwnedMediaStoreAsset, privatePartial: File): Long {
            onCopy(asset)
            copiedAssets += asset
            return privatePartial.length()
        }

        override fun finalizePending(
            asset: VideoOwnedMediaStoreAsset,
            intent: VideoDownloadPublicationIntent,
            byteSize: Long,
        ): VideoPublishedAsset {
            finalizedAssets += asset
            return VideoPublishedAsset(asset.volumeName, requireNotNull(asset.mediaStoreId), asset.contentUri, byteSize)
        }

        override fun delete(asset: VideoOwnedMediaStoreAsset): Boolean = rows.remove(asset)
    }

    private class SimulatedProcessDeath : Error()

    private companion object {
        const val FIXED_PUBLICATION_TOKEN = "0123456789abcdef0123456789abcdef"
    }
}
