package com.wenking.samoyedmusic.feature.download

import com.wenking.samoyedmusic.core.model.AudioQuality
import com.wenking.samoyedmusic.core.model.RemoteCatalogEntityKind
import com.wenking.samoyedmusic.core.model.RemoteCatalogProvider
import com.wenking.samoyedmusic.core.model.RemoteCatalogRef
import com.wenking.samoyedmusic.feature.download.data.persistence.AtomicFileManagedDownloadRepository
import com.wenking.samoyedmusic.feature.download.data.persistence.ManagedDownloadRepository
import com.wenking.samoyedmusic.feature.download.data.persistence.ManagedDownloadStateFile
import com.wenking.samoyedmusic.feature.localmusic.domain.MediaStoreAssetKey
import java.io.File
import java.io.IOException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ManagedDownloadCoordinatorTest {
    @Test
    fun successfulBytesCompletePublishesFinalizesCommitsThenCleansPrivatePartial() = runBlocking {
        val repository = FakeRepository()
        val gateway = FakeMediaStoreGateway()
        val coordinator = coordinator(repository, gateway)
        val partial = tempFile(8)
        val admission = coordinator.admitTransfer(request(), presentation(), partial, now = 1L)
        val managedId = (admission as ManagedDownloadAdmission.Admitted).attempt.managedDownloadId
        repository.onCommit = { assertTrue("private partial must survive until durable commit", partial.exists()) }

        val result = coordinator.publishTransferredBytes(managedId, bytesComplete(), partial, now = 2L)

        assertTrue(result is ManagedDownloadOperationResult.Completed)
        assertEquals(1, gateway.insertCount)
        assertEquals(1, gateway.finalizeCount)
        assertTrue(repository.getAttempt(managedId) == null)
        assertTrue(repository.getCompleted(managedId) != null)
        assertFalse(partial.exists())
    }

    @Test
    fun awaitingValidationFailsClosedWithoutMediaStoreInsert() = runBlocking {
        val repository = FakeRepository()
        val gateway = FakeMediaStoreGateway()
        val coordinator = coordinator(repository, gateway)
        val partial = tempFile(8)
        val managedId = (coordinator.admitTransfer(request(), presentation(), partial, 1L) as ManagedDownloadAdmission.Admitted)
            .attempt.managedDownloadId

        val result = coordinator.publishTransferredBytes(managedId, awaitingValidation(), partial, now = 2L)

        assertTrue(result is ManagedDownloadOperationResult.Rejected)
        assertEquals(0, gateway.insertCount)
        assertEquals(ManagedDownloadAttemptPhase.FailedTransfer, repository.getAttempt(managedId)?.phase)
    }

    @Test
    fun copyFailureCleansPendingRowRetainsPartialAndNeverCompletes() = runBlocking {
        val repository = FakeRepository()
        val gateway = FakeMediaStoreGateway().apply { failCopy = true }
        val coordinator = coordinator(repository, gateway)
        val partial = tempFile(8)
        val managedId = (coordinator.admitTransfer(request(), presentation(), partial, 1L) as ManagedDownloadAdmission.Admitted)
            .attempt.managedDownloadId

        val result = coordinator.publishTransferredBytes(managedId, bytesComplete(), partial, 2L)

        assertTrue(result is ManagedDownloadOperationResult.Failed)
        assertEquals(1, gateway.deleteCount)
        assertTrue(partial.exists())
        assertTrue(repository.getCompleted(managedId) == null)
        assertEquals(ManagedDownloadAttemptPhase.FailedPublish, repository.getAttempt(managedId)?.phase)
    }

    @Test
    fun pendingCleanupFailureRetainsExactTicketForRecovery() = runBlocking {
        val repository = FakeRepository()
        val gateway = FakeMediaStoreGateway().apply {
            failCopy = true
            deleteResult = MediaStoreDeleteResult.Failure("busy")
        }
        val coordinator = coordinator(repository, gateway)
        val partial = tempFile(8)
        val managedId = (coordinator.admitTransfer(request(), presentation(), partial, 1L) as ManagedDownloadAdmission.Admitted)
            .attempt.managedDownloadId

        coordinator.publishTransferredBytes(managedId, bytesComplete(), partial, 2L)

        assertEquals(MediaStoreAssetKey("external_primary", 91L), repository.getAttempt(managedId)?.mediaStoreAssetKey)
        assertEquals(ManagedDownloadAttemptPhase.FailedPublish, repository.getAttempt(managedId)?.phase)
    }


    @Test
    fun revokedAfterFinalizeWithDeleteFailureRetainsTrackedFailedPublishAndNeverCompletes() = runBlocking {
        val repository = FakeRepository()
        var current = true
        val gateway = FakeMediaStoreGateway().apply {
            deleteResult = MediaStoreDeleteResult.Failure("permission denied")
            onFinalize = { current = false }
        }
        val coordinator = coordinator(repository, gateway)
        val partial = tempFile(8)
        val managedId = (coordinator.admitTransfer(request(), presentation(), partial, 1L) as ManagedDownloadAdmission.Admitted)
            .attempt.managedDownloadId

        val result = coordinator.publishTransferredBytes(
            managedDownloadId = managedId,
            transferResult = bytesComplete(),
            privatePartial = partial,
            now = 2L,
            sessionCurrent = { current },
        )

        assertTrue(result is ManagedDownloadOperationResult.Failed)
        assertTrue(repository.getCompleted(managedId) == null)
        val failed = repository.getAttempt(managedId)
        assertEquals(ManagedDownloadAttemptPhase.FailedPublish, failed?.phase)
        assertEquals(KEY, failed?.mediaStoreAssetKey)
        assertTrue(partial.exists())
        val visible = gateway.inspect(KEY) as MediaStoreAssetInspection.Present
        assertFalse(visible.isPending)
        assertEquals(1, gateway.deleteCount)
    }

    @Test
    fun cancelFailedPublishDeletesRetainedFinalizedTicketBeforeRetiringAttempt() = runBlocking {
        val repository = FakeRepository()
        var current = true
        val gateway = FakeMediaStoreGateway().apply {
            deleteResult = MediaStoreDeleteResult.Failure("permission denied")
            onFinalize = { current = false }
        }
        val coordinator = coordinator(repository, gateway)
        val partial = tempFile(8)
        val managedId = (coordinator.admitTransfer(request(), presentation(), partial, 1L) as ManagedDownloadAdmission.Admitted)
            .attempt.managedDownloadId

        coordinator.publishTransferredBytes(
            managedDownloadId = managedId,
            transferResult = bytesComplete(),
            privatePartial = partial,
            now = 2L,
            sessionCurrent = { current },
        )
        assertEquals(ManagedDownloadAttemptPhase.FailedPublish, repository.getAttempt(managedId)?.phase)
        assertTrue(gateway.inspect(KEY) is MediaStoreAssetInspection.Present)

        gateway.deleteResult = MediaStoreDeleteResult.Deleted
        val result = coordinator.cancelTransferAttempt(managedId, partial)

        assertTrue(result is ManagedDownloadOperationResult.Rejected)
        assertTrue(repository.getAttempt(managedId) == null)
        assertFalse(partial.exists())
        assertEquals(MediaStoreAssetInspection.Missing, gateway.inspect(KEY))
        assertEquals(2, gateway.deleteCount)

        coordinator.cancelTransferAttempt(managedId, partial)
        assertEquals(2, gateway.deleteCount)
    }

    @Test
    fun cancelFailedPublishRetainsRecoveryStateWhenExactTicketCannotBeDeleted() = runBlocking {
        val repository = FakeRepository()
        var current = true
        val gateway = FakeMediaStoreGateway().apply {
            deleteResult = MediaStoreDeleteResult.Failure("permission denied")
            onFinalize = { current = false }
        }
        val coordinator = coordinator(repository, gateway)
        val partial = tempFile(8)
        val managedId = (coordinator.admitTransfer(request(), presentation(), partial, 1L) as ManagedDownloadAdmission.Admitted)
            .attempt.managedDownloadId

        coordinator.publishTransferredBytes(
            managedDownloadId = managedId,
            transferResult = bytesComplete(),
            privatePartial = partial,
            now = 2L,
            sessionCurrent = { current },
        )
        val before = repository.getAttempt(managedId)
        val result = coordinator.cancelTransferAttempt(managedId, partial)

        assertTrue(result is ManagedDownloadOperationResult.Failed)
        assertEquals(before, repository.getAttempt(managedId))
        assertTrue(partial.exists())
        assertTrue(gateway.inspect(KEY) is MediaStoreAssetInspection.Present)
        assertEquals(2, gateway.deleteCount)
    }

    @Test
    fun cancelFailedPublishDeletesRetainedPendingTicketBeforeRetiringAttempt() = runBlocking {
        val repository = FakeRepository()
        val gateway = FakeMediaStoreGateway().apply {
            failCopy = true
            deleteResult = MediaStoreDeleteResult.Failure("busy")
        }
        val coordinator = coordinator(repository, gateway)
        val partial = tempFile(8)
        val managedId = (coordinator.admitTransfer(request(), presentation(), partial, 1L) as ManagedDownloadAdmission.Admitted)
            .attempt.managedDownloadId

        coordinator.publishTransferredBytes(managedId, bytesComplete(), partial, 2L)
        val pending = gateway.inspect(KEY) as MediaStoreAssetInspection.Present
        assertTrue(pending.isPending)

        gateway.deleteResult = MediaStoreDeleteResult.Deleted
        val result = coordinator.cancelTransferAttempt(managedId, partial)

        assertTrue(result is ManagedDownloadOperationResult.Rejected)
        assertTrue(repository.getAttempt(managedId) == null)
        assertFalse(partial.exists())
        assertEquals(MediaStoreAssetInspection.Missing, gateway.inspect(KEY))
        assertEquals(2, gateway.deleteCount)
    }

    @Test
    fun finalizationFailureNeverCreatesCompletedDownload() = runBlocking {
        val repository = FakeRepository()
        val gateway = FakeMediaStoreGateway().apply { finalizeResult = 0 }
        val coordinator = coordinator(repository, gateway)
        val partial = tempFile(8)
        val managedId = (coordinator.admitTransfer(request(), presentation(), partial, 1L) as ManagedDownloadAdmission.Admitted)
            .attempt.managedDownloadId

        val result = coordinator.publishTransferredBytes(managedId, bytesComplete(), partial, 2L)

        assertTrue(result is ManagedDownloadOperationResult.Failed)
        assertTrue(repository.getCompleted(managedId) == null)
        assertTrue(partial.exists())
    }

    @Test
    fun concurrentPublicationForSameSongInsertsExactlyOneMediaStoreRow() = runBlocking {
        val repository = FakeRepository()
        val gateway = FakeMediaStoreGateway()
        val coordinator = coordinator(repository, gateway)
        val partial = tempFile(8)
        val managedId = (coordinator.admitTransfer(request(), presentation(), partial, 1L) as ManagedDownloadAdmission.Admitted)
            .attempt.managedDownloadId

        val results = listOf(
            async { coordinator.publishTransferredBytes(managedId, bytesComplete(), partial, 2L) },
            async { coordinator.publishTransferredBytes(managedId, bytesComplete(), partial, 3L) },
        ).awaitAll()

        assertEquals(1, gateway.insertCount)
        assertEquals(1, results.count { it is ManagedDownloadOperationResult.Completed })
        assertTrue(results.any { it is ManagedDownloadOperationResult.Existing })
    }

    @Test
    fun deleteWaitsForSameSongPublicationAndThenDeletesTheCompletedAsset() = runBlocking {
        val repository = FakeRepository()
        val copyEntered = CompletableDeferred<Unit>()
        val releaseCopy = CompletableDeferred<Unit>()
        val gateway = FakeMediaStoreGateway().apply {
            onCopy = {
                copyEntered.complete(Unit)
                runBlocking { releaseCopy.await() }
            }
        }
        val coordinator = coordinator(repository, gateway)
        val partial = tempFile(8)
        val managedId = (coordinator.admitTransfer(request(), presentation(), partial, 1L) as ManagedDownloadAdmission.Admitted)
            .attempt.managedDownloadId

        val publishing = async(Dispatchers.Default) { coordinator.publishTransferredBytes(managedId, bytesComplete(), partial, 2L) }
        copyEntered.await()
        val deleting = async(Dispatchers.Default) { coordinator.deleteDownload(managedId) }
        assertFalse(deleting.isCompleted)
        releaseCopy.complete(Unit)

        assertTrue(publishing.await() is ManagedDownloadOperationResult.Completed)
        assertTrue(deleting.await() is ManagedDownloadDeleteResult.Deleted)
        assertTrue(repository.getCompleted(managedId) == null)
        assertEquals(1, gateway.insertCount)
        assertTrue(gateway.deleteCount >= 1)
    }

    @Test
    fun twoQualityRequestsForSameCanonicalSongUseIndependentOwnershipLanes() = runBlocking {
        val repository = FakeRepository()
        val coordinator = coordinator(repository, FakeMediaStoreGateway())
        val first = coordinator.admitTransfer(request(AudioQuality.Standard), presentation(), tempFile(0), 1L)
        val second = coordinator.admitTransfer(request(AudioQuality.HighQuality), presentation(), tempFile(0), 2L)

        assertTrue(first is ManagedDownloadAdmission.Admitted)
        assertTrue(second is ManagedDownloadAdmission.Admitted)
        assertEquals(2, repository.listAttempts().size)
    }

    @Test
    fun failedHigherQualityUpgradePreservesExistingHqCompletion() = runBlocking {
        val hqRequest = request(AudioQuality.HighQuality)
        val hqCompletion = completed().copy(
            managedDownloadId = hqRequest.stableId,
            requestIdentity = hqRequest,
            requestedQuality = AudioQuality.HighQuality,
            resolvedQuality = AudioQuality.HighQuality,
            mediaStoreAssetKey = MediaStoreAssetKey("external_primary", 92L),
        )
        val repository = FakeRepository().apply { putCompleted(hqCompletion) }
        val coordinator = coordinator(repository, FakeMediaStoreGateway())
        val sqRequest = request(AudioQuality.SuperQuality)
        val partial = tempFile(0)
        val admission = coordinator.admitTransfer(sqRequest, presentation(), partial, 2L)
            as ManagedDownloadAdmission.Admitted

        coordinator.settleTransferAttempt(
            admission.attempt.managedDownloadId,
            DownloadTransferAttemptResult.SourceFailure(DownloadSourceFailure.SourceMissing),
            partial,
            now = 3L,
        )

        assertEquals(hqCompletion, repository.getCompleted(hqRequest.stableId))
        assertEquals(ManagedDownloadAttemptPhase.FailedTransfer, repository.getAttempt(sqRequest.stableId)?.phase)
    }

    @Test
    fun deletingOldQualityRetainsNewQualityCompletion() = runBlocking {
        val hqRequest = request(AudioQuality.HighQuality)
        val sqRequest = request(AudioQuality.SuperQuality)
        val hqKey = MediaStoreAssetKey("external_primary", 92L)
        val sqKey = MediaStoreAssetKey("external_primary", 93L)
        val hqCompletion = completed().copy(
            managedDownloadId = hqRequest.stableId,
            requestIdentity = hqRequest,
            requestedQuality = AudioQuality.HighQuality,
            resolvedQuality = AudioQuality.HighQuality,
            mediaStoreAssetKey = hqKey,
        )
        val sqCompletion = completed().copy(
            managedDownloadId = sqRequest.stableId,
            requestIdentity = sqRequest,
            requestedQuality = AudioQuality.SuperQuality,
            resolvedQuality = AudioQuality.SuperQuality,
            mediaStoreAssetKey = sqKey,
        )
        val repository = FakeRepository().apply {
            putCompleted(hqCompletion)
            putCompleted(sqCompletion)
        }
        val gateway = FakeMediaStoreGateway()

        val result = coordinator(repository, gateway).deleteDownload(hqRequest.stableId)

        assertTrue(result is ManagedDownloadDeleteResult.Deleted)
        assertTrue(repository.getCompleted(hqRequest.stableId) == null)
        assertEquals(sqCompletion, repository.getCompleted(sqRequest.stableId))
        assertEquals(listOf(hqKey), gateway.deletedKeys)
    }

    @Test
    fun missingCompletedMayBeReplacedByNewAttempt() = runBlocking {
        val repository = FakeRepository().apply { putCompleted(completed(availability = ManagedDownloadAvailability.Missing)) }
        val coordinator = coordinator(repository, FakeMediaStoreGateway())

        val result = coordinator.admitTransfer(request(), presentation(), tempFile(0), 1L)

        assertTrue(result is ManagedDownloadAdmission.Admitted)
        assertTrue(repository.listCompleted().none { it.availability == ManagedDownloadAvailability.Missing })
    }

    @Test
    fun explicitPauseDurablyRetainsLatestCheckpointAndAwaitsExplicitResume() = runBlocking {
        val repository = FakeRepository()
        val gateway = FakeMediaStoreGateway()
        val coordinator = coordinator(repository, gateway)
        val partial = tempFile(4)
        val managedId = (coordinator.admitTransfer(request(), presentation(), partial, 1L) as ManagedDownloadAdmission.Admitted)
            .attempt.managedDownloadId

        val result = coordinator.settleTransferAttempt(managedId, pausedAttempt(), partial, now = 2L)
        coordinator.recoverAll(now = 3L)

        assertTrue(result is ManagedDownloadOperationResult.Deferred)
        val durable = requireNotNull(repository.getAttempt(managedId))
        assertEquals(ManagedDownloadAttemptPhase.Paused, durable.phase)
        assertEquals(ManagedDownloadRestartAction.AwaitExplicitResume, durable.phase.restartAction)
        assertEquals(4L, durable.partialDescriptor?.bytesStored)
        assertTrue(partial.exists())
        assertEquals(0, gateway.insertCount)
    }

    @Test
    fun pauseRetainsPartialButCancelRemovesAttemptAndPartial() = runBlocking {
        val pausedRepository = FakeRepository()
        val pausedCoordinator = coordinator(pausedRepository, FakeMediaStoreGateway())
        val pausedPartial = tempFile(4)
        val pausedId = (pausedCoordinator.admitTransfer(request(), presentation(), pausedPartial, 1L) as ManagedDownloadAdmission.Admitted)
            .attempt.managedDownloadId

        pausedCoordinator.settleTransferAttempt(pausedId, pausedAttempt(), pausedPartial, now = 2L)

        assertTrue(pausedPartial.exists())
        assertEquals(ManagedDownloadAttemptPhase.Paused, pausedRepository.getAttempt(pausedId)?.phase)

        val cancelledRepository = FakeRepository()
        val cancelledCoordinator = coordinator(cancelledRepository, FakeMediaStoreGateway())
        val cancelledPartial = tempFile(4)
        val cancelledId = (cancelledCoordinator.admitTransfer(request(), presentation(), cancelledPartial, 1L) as ManagedDownloadAdmission.Admitted)
            .attempt.managedDownloadId

        cancelledCoordinator.settleTransferAttempt(cancelledId, cancelledAttempt(), cancelledPartial, now = 2L)

        assertFalse(cancelledPartial.exists())
        assertTrue(cancelledRepository.getAttempt(cancelledId) == null)
    }

    @Test
    fun sourceResolutionFailureBecomesDurableFailedTransfer() = runBlocking {
        val repository = FakeRepository()
        val coordinator = coordinator(repository, FakeMediaStoreGateway())
        val partial = tempFile(0)
        val managedId = (coordinator.admitTransfer(request(), presentation(), partial, 1L) as ManagedDownloadAdmission.Admitted)
            .attempt.managedDownloadId

        coordinator.settleTransferAttempt(
            managedId,
            DownloadTransferAttemptResult.SourceFailure(DownloadSourceFailure.SourceMissing),
            partial,
            now = 2L,
        )

        val durable = requireNotNull(repository.getAttempt(managedId))
        assertEquals(ManagedDownloadAttemptPhase.FailedTransfer, durable.phase)
        assertEquals("SourceFailure:SourceMissing", durable.failureDetail)
    }

    @Test
    fun transferFailureBecomesDurableFailedTransferWithoutCollapsingPaused() = runBlocking {
        val repository = FakeRepository()
        val coordinator = coordinator(repository, FakeMediaStoreGateway())
        val partial = tempFile(4)
        val managedId = (coordinator.admitTransfer(request(), presentation(), partial, 1L) as ManagedDownloadAdmission.Admitted)
            .attempt.managedDownloadId

        coordinator.settleTransferAttempt(managedId, failedAttempt(), partial, now = 2L)

        val durable = requireNotNull(repository.getAttempt(managedId))
        assertEquals(ManagedDownloadAttemptPhase.FailedTransfer, durable.phase)
        assertEquals(4L, durable.partialDescriptor?.bytesStored)
        assertTrue(durable.failureDetail?.startsWith("TransferFailure:") == true)
    }

    @Test
    fun recoveryPublishesTransferBytesCompleteBeforeInsert() = runBlocking {
        val partial = tempFile(8)
        val repository = FakeRepository().apply { putAttempt(bytesCompleteAttempt(partial)) }
        val gateway = FakeMediaStoreGateway()
        val coordinator = coordinator(repository, gateway)

        coordinator.recoverAll(now = 10L)

        assertEquals(1, gateway.insertCount)
        assertTrue(repository.getCompleted(MANAGED_ID) != null)
    }

    @Test
    fun recoveryOfPendingOrPartiallyCopiedRowDeletesAndRepublishesIdempotently() = runBlocking {
        val partial = tempFile(8)
        val key = MediaStoreAssetKey("external_primary", 91L)
        val repository = FakeRepository().apply {
            putAttempt(bytesCompleteAttempt(partial).copy(phase = ManagedDownloadAttemptPhase.Publishing, mediaStoreAssetKey = key))
        }
        val gateway = FakeMediaStoreGateway().apply {
            inspections[key] = MediaStoreAssetInspection.Present(sizeBytes = 4L, isPending = true)
        }
        val coordinator = coordinator(repository, gateway)

        coordinator.recoverAll(now = 10L)
        coordinator.recoverAll(now = 11L)

        assertEquals(1, gateway.insertCount)
        assertEquals(1, repository.listCompleted().size)
    }

    @Test
    fun recoveryOfFullyCopiedButStillPendingRowRepublishesInsteadOfAssumingFinalized() = runBlocking {
        val partial = tempFile(8)
        val key = MediaStoreAssetKey("external_primary", 91L)
        val repository = FakeRepository().apply {
            putAttempt(bytesCompleteAttempt(partial).copy(phase = ManagedDownloadAttemptPhase.Publishing, mediaStoreAssetKey = key))
        }
        val gateway = FakeMediaStoreGateway().apply {
            inspections[key] = MediaStoreAssetInspection.Present(sizeBytes = 8L, isPending = true)
        }
        val coordinator = coordinator(repository, gateway)

        coordinator.recoverAll(now = 10L)

        assertEquals(1, gateway.deleteCount)
        assertEquals(1, gateway.insertCount)
        assertTrue(repository.getCompleted(MANAGED_ID) != null)
    }

    @Test
    fun finalizedJournalLinkedRowReconstructsCompletionWithoutReinsertion() = runBlocking {
        val partial = tempFile(8)
        val key = MediaStoreAssetKey("external_primary", 91L)
        val repository = FakeRepository().apply {
            putAttempt(bytesCompleteAttempt(partial).copy(phase = ManagedDownloadAttemptPhase.Publishing, mediaStoreAssetKey = key))
        }
        val gateway = FakeMediaStoreGateway().apply {
            inspections[key] = MediaStoreAssetInspection.Present(sizeBytes = 8L, isPending = false)
        }
        val coordinator = coordinator(repository, gateway)

        coordinator.recoverAll(now = 10L)

        assertEquals(0, gateway.insertCount)
        assertTrue(repository.getCompleted(MANAGED_ID) != null)
    }

    @Test
    fun recoveryCleansOnlyGatewayProvenOwnedPendingOrphansAndNeverAdoptsFinalizedFilenameLookalikes() = runBlocking {
        val repository = FakeRepository()
        val unrelatedFinalized = MediaStoreAssetKey("external_primary", 777L)
        val gateway = FakeMediaStoreGateway().apply {
            inspections[unrelatedFinalized] = MediaStoreAssetInspection.Present(sizeBytes = 8L, isPending = false)
        }
        val coordinator = coordinator(repository, gateway)

        coordinator.recoverAll(now = 10L)

        assertEquals(1, gateway.orphanCleanupCalls)
        assertTrue(gateway.lastKnownTickets.isEmpty())
        assertTrue(repository.listCompleted().isEmpty())
        assertTrue(gateway.inspections.containsKey(unrelatedFinalized))
    }

    @Test
    fun recoveryFreshSnapshotProtectsTicketJournaledAfterItsInitialSnapshot() = runBlocking {
        val baseRepository = FakeRepository()
        val staleSnapshotCaptured = CompletableDeferred<Unit>()
        val releaseStaleSnapshot = CompletableDeferred<Unit>()
        val repository = StaleFirstLoadRepository(baseRepository, staleSnapshotCaptured, releaseStaleSnapshot)
        val cleanupCompleted = CompletableDeferred<Unit>()
        val copyEntered = CompletableDeferred<Unit>()
        val releaseCopy = CompletableDeferred<Unit>()
        val gateway = FakeMediaStoreGateway().apply {
            onCopy = {
                copyEntered.complete(Unit)
                runBlocking { releaseCopy.await() }
            }
            onOrphanCleanup = { cleanupCompleted.complete(Unit) }
        }
        val coordinator = coordinator(repository, gateway)
        val partial = tempFile(8)
        val managedId = (coordinator.admitTransfer(request(), presentation(), partial, 1L) as ManagedDownloadAdmission.Admitted)
            .attempt.managedDownloadId

        val recovering = async(Dispatchers.Default) { coordinator.recoverAll(now = 10L) }
        staleSnapshotCaptured.await()
        val publishing = async(Dispatchers.Default) { coordinator.publishTransferredBytes(managedId, bytesComplete(), partial, 2L) }
        copyEntered.await()
        releaseStaleSnapshot.complete(Unit)
        cleanupCompleted.await()

        val legitimateJournaledRowWasDeleted = KEY in gateway.deletedKeys
        releaseCopy.complete(Unit)
        publishing.await()
        recovering.await()

        assertFalse("fresh durable ownership must protect a journaled pending row", legitimateJournaledRowWasDeleted)
    }

    @Test
    fun recoveryStillDeletesTrueUnprotectedPendingOrphan() = runBlocking {
        val repository = FakeRepository()
        val orphan = MediaStoreAssetKey("external_primary", 777L)
        val gateway = FakeMediaStoreGateway().apply {
            inspections[orphan] = MediaStoreAssetInspection.Present(sizeBytes = 4L, isPending = true)
        }

        coordinator(repository, gateway).recoverAll(now = 10L)

        assertTrue(orphan in gateway.deletedKeys)
        assertFalse(gateway.inspections.containsKey(orphan))
    }

    @Test
    fun recoveryProtectsLiveUnjournaledPendingRow() = runBlocking {
        val baseRepository = FakeRepository()
        val ticketJournalEntered = CompletableDeferred<Unit>()
        val releaseTicketJournal = CompletableDeferred<Unit>()
        val repository = BlockingTicketJournalRepository(baseRepository, ticketJournalEntered, releaseTicketJournal)
        val cleanupCompleted = CompletableDeferred<Unit>()
        val gateway = FakeMediaStoreGateway().apply {
            onOrphanCleanup = { cleanupCompleted.complete(Unit) }
        }
        val coordinator = coordinator(repository, gateway)
        val partial = tempFile(8)
        val managedId = (coordinator.admitTransfer(request(), presentation(), partial, 1L) as ManagedDownloadAdmission.Admitted)
            .attempt.managedDownloadId

        val publishing = async(Dispatchers.Default) { coordinator.publishTransferredBytes(managedId, bytesComplete(), partial, 2L) }
        ticketJournalEntered.await()
        val recovering = async(Dispatchers.Default) { coordinator.recoverAll(now = 10L) }
        cleanupCompleted.await()

        val liveUnjournaledRowWasDeleted = KEY in gateway.deletedKeys
        releaseTicketJournal.complete(Unit)
        publishing.await()
        recovering.await()

        assertFalse("live unjournaled ownership must protect the pending row", liveUnjournaledRowWasDeleted)
    }

    @Test
    fun reconciliationMapsPresentMissingAndTemporaryFailureWithoutAutoRecreation() = runBlocking {
        val available = completed(availability = ManagedDownloadAvailability.Unverified)
        val repository = FakeRepository().apply { putCompleted(available) }
        val gateway = FakeMediaStoreGateway()
        val coordinator = coordinator(repository, gateway)

        gateway.inspections[available.mediaStoreAssetKey] = MediaStoreAssetInspection.Present(8L, false)
        coordinator.reconcileCompleted()
        assertEquals(ManagedDownloadAvailability.Available, repository.getCompleted(MANAGED_ID)?.availability)

        gateway.inspections[available.mediaStoreAssetKey] = MediaStoreAssetInspection.Unverified("volume unavailable")
        coordinator.reconcileCompleted()
        assertEquals(ManagedDownloadAvailability.Unverified, repository.getCompleted(MANAGED_ID)?.availability)

        gateway.inspections[available.mediaStoreAssetKey] = MediaStoreAssetInspection.Missing
        coordinator.reconcileCompleted()
        assertEquals(ManagedDownloadAvailability.Missing, repository.getCompleted(MANAGED_ID)?.availability)
        assertEquals(0, gateway.insertCount)
    }

    @Test
    fun deleteSuccessRemovesPhysicalAndDurableAuthorityWhileFailureRetainsAuthority() = runBlocking {
        val firstRepository = FakeRepository().apply { putCompleted(completed()) }
        val firstGateway = FakeMediaStoreGateway()
        val deleted = coordinator(firstRepository, firstGateway).deleteDownload(MANAGED_ID)
        assertTrue(deleted is ManagedDownloadDeleteResult.Deleted)
        assertTrue(firstRepository.getCompleted(MANAGED_ID) == null)

        val secondRepository = FakeRepository().apply { putCompleted(completed()) }
        val secondGateway = FakeMediaStoreGateway().apply {
            deleteResult = MediaStoreDeleteResult.Failure("denied")
            inspections[KEY] = MediaStoreAssetInspection.Present(8L, false)
        }
        val failed = coordinator(secondRepository, secondGateway).deleteDownload(MANAGED_ID)
        assertTrue(failed is ManagedDownloadDeleteResult.Failed)
        assertTrue(secondRepository.getCompleted(MANAGED_ID) != null)
    }

    @Test
    fun exactCompletionDeletionRejectsReusedManagedIdAndDuplicateConfirmation() = runBlocking {
        val original = completed()
        val replacement = original.copy(
            mediaStoreAssetKey = MediaStoreAssetKey("external_primary", 104L),
            completedAtEpochMillis = 4L,
        )
        val repository = FakeRepository().apply { putCompleted(original) }
        val gateway = FakeMediaStoreGateway()
        val coordinator = coordinator(repository, gateway)

        repository.putCompleted(replacement)
        assertEquals(ManagedDownloadDeleteResult.NotFound, coordinator.deleteDownloadIfCurrent(original))
        assertTrue(gateway.deletedKeys.isEmpty())
        assertEquals(replacement, repository.getCompleted(MANAGED_ID))

        assertEquals(ManagedDownloadDeleteResult.Deleted, coordinator.deleteDownloadIfCurrent(replacement))
        assertEquals(listOf(replacement.mediaStoreAssetKey), gateway.deletedKeys)
        repository.putCompleted(original.copy(mediaStoreAssetKey = MediaStoreAssetKey("external_primary", 105L)))
        assertEquals(ManagedDownloadDeleteResult.NotFound, coordinator.deleteDownloadIfCurrent(replacement))
        assertEquals(1, gateway.deletedKeys.size)
        assertEquals(105L, repository.getCompleted(MANAGED_ID)?.mediaStoreAssetKey?.mediaStoreId)
    }

    @Test
    fun replacementDuringPhysicalDeleteCannotBeRemovedByOldCompletionCommit() = runBlocking {
        val original = completed()
        val replacement = original.copy(
            mediaStoreAssetKey = MediaStoreAssetKey("external_primary", 104L),
            completedAtEpochMillis = 4L,
        )
        val repository = FakeRepository().apply { putCompleted(original) }
        val gateway = FakeMediaStoreGateway().apply {
            onDelete = { key ->
                assertEquals(original.mediaStoreAssetKey, key)
                repository.putCompleted(replacement)
            }
        }
        val result = coordinator(repository, gateway).deleteDownloadIfCurrent(original)
        assertEquals(ManagedDownloadDeleteResult.NotFound, result)
        assertEquals(listOf(original.mediaStoreAssetKey), gateway.deletedKeys)
        assertEquals(replacement, repository.getCompleted(MANAGED_ID))
    }

    @Test
    fun deleteFailureWithConfirmedMissingAssetConvergesAsAlreadyPhysicallyGone() = runBlocking {
        val repository = FakeRepository().apply { putCompleted(completed()) }
        val gateway = FakeMediaStoreGateway().apply {
            deleteResult = MediaStoreDeleteResult.Failure("provider race")
            inspections[KEY] = MediaStoreAssetInspection.Missing
        }

        val result = coordinator(repository, gateway).deleteDownload(MANAGED_ID)

        assertTrue(result is ManagedDownloadDeleteResult.Deleted)
        assertTrue(repository.getCompleted(MANAGED_ID) == null)
    }

    @Test
    fun physicalDeleteThenDurableFailureReportsPartialStorageFailureAndLaterReconciliationMarksMissing() = runBlocking {
        val repository = FakeRepository().apply {
            putCompleted(completed())
            failRemoveCompleted = true
        }
        val gateway = FakeMediaStoreGateway()
        val coordinator = coordinator(repository, gateway)

        val result = coordinator.deleteDownload(MANAGED_ID)

        assertTrue(result is ManagedDownloadDeleteResult.PartialStorageFailure)
        repository.failRemoveCompleted = false
        gateway.inspections[KEY] = MediaStoreAssetInspection.Missing
        coordinator.reconcileCompleted()
        assertEquals(ManagedDownloadAvailability.Missing, repository.getCompleted(MANAGED_ID)?.availability)
    }

    @Test
    fun subOneMinuteManagedDownloadStillPublishes() = runBlocking {
        val repository = FakeRepository()
        val gateway = FakeMediaStoreGateway()
        val coordinator = coordinator(repository, gateway)
        val partial = tempFile(8)
        val shortPresentation = presentation().copy(durationMs = 30_000L)
        val managedId = (coordinator.admitTransfer(request(), shortPresentation, partial, 1L) as ManagedDownloadAdmission.Admitted)
            .attempt.managedDownloadId

        val result = coordinator.publishTransferredBytes(managedId, bytesComplete(), partial, 2L)

        assertTrue(result is ManagedDownloadOperationResult.Completed)
    }

    @Test
    fun unknownContainerSniffedAsMp3WithSizeMismatchRejectsAndPersistsFailedTransfer() = runBlocking {
        listOf(mp3Id3Bytes(8), mp3MpegSyncBytes(8)).forEach { partialBytes ->
            val repository = FakeRepository()
            val gateway = FakeMediaStoreGateway()
            val coordinator = coordinator(repository, gateway)
            val partial = tempAudioFile(partialBytes)
            val managedId = (coordinator.admitTransfer(request(), presentation(), partial, 1L) as ManagedDownloadAdmission.Admitted)
                .attempt.managedDownloadId
            assertTrue(
                coordinator.checkpointTransferProgress(
                    managedId,
                    unknownTransferState(DownloadTransferPhase.Downloading, expected = 16L, stored = 8L),
                    partial,
                    now = 2L,
                ),
            )

            val result = coordinator.publishTransferredBytes(
                managedId,
                unknownBytesComplete(expected = 16L, stored = 8L),
                partial,
                now = 3L,
            )

            assertEquals(ManagedDownloadOperationResult.Rejected("SizeMismatch"), result)
            assertEquals(0, gateway.insertCount)
            val attempt = requireNotNull(repository.getAttempt(managedId))
            assertEquals(ManagedDownloadAttemptPhase.FailedTransfer, attempt.phase)
            assertEquals("SizeMismatch", attempt.failureDetail)
            assertEquals(DownloadContainerFamily.Mp3, attempt.containerFamily)
            assertEquals("mp3", attempt.extension)
            assertEquals(16L, attempt.expectedFileSize)
            assertEquals(DownloadContainerFamily.Mp3, attempt.partialDescriptor?.containerFamily)
            assertEquals("mp3", attempt.partialDescriptor?.extension)
            assertEquals(16L, attempt.partialDescriptor?.expectedFileSize)
            assertEquals(8L, attempt.partialDescriptor?.bytesStored)
            assertNull(attempt.mediaStoreAssetKey)
            assertTrue(partial.exists())
        }
    }

    @Test
    fun unknownContainerSniffedAsM4aWithSizeMismatchRejectsAndPersistsFailedTransfer() = runBlocking {
        val repository = FakeRepository()
        val gateway = FakeMediaStoreGateway()
        val coordinator = coordinator(repository, gateway)
        val partial = tempAudioFile(m4aFtypBytes(16))
        val managedId = (coordinator.admitTransfer(request(), presentation(), partial, 1L) as ManagedDownloadAdmission.Admitted)
            .attempt.managedDownloadId
        assertTrue(
            coordinator.checkpointTransferProgress(
                managedId,
                unknownTransferState(DownloadTransferPhase.Downloading, expected = 64L, stored = 16L),
                partial,
                now = 2L,
            ),
        )

        val result = coordinator.publishTransferredBytes(
            managedId,
            unknownBytesComplete(expected = 64L, stored = 16L),
            partial,
            now = 3L,
        )

        assertEquals(ManagedDownloadOperationResult.Rejected("SizeMismatch"), result)
        assertEquals(0, gateway.insertCount)
        val attempt = requireNotNull(repository.getAttempt(managedId))
        assertEquals(ManagedDownloadAttemptPhase.FailedTransfer, attempt.phase)
        assertEquals("SizeMismatch", attempt.failureDetail)
        assertEquals(DownloadContainerFamily.ProviderOriginal, attempt.containerFamily)
        assertEquals("m4a", attempt.extension)
        assertEquals(64L, attempt.expectedFileSize)
        assertEquals(DownloadContainerFamily.ProviderOriginal, attempt.partialDescriptor?.containerFamily)
        assertEquals("m4a", attempt.partialDescriptor?.extension)
        assertEquals(64L, attempt.partialDescriptor?.expectedFileSize)
        assertEquals(16L, attempt.partialDescriptor?.bytesStored)
        assertNull(attempt.mediaStoreAssetKey)
        assertTrue(partial.exists())
    }

    @Test
    fun unknownContainerSniffedRejectionPersistsAndReloadsCleanlyViaAtomicFileRepository() = runBlocking {
        listOf(
            Triple(mp3Id3Bytes(8), DownloadContainerFamily.Mp3, "mp3"),
            Triple(m4aFtypBytes(16), DownloadContainerFamily.ProviderOriginal, "m4a"),
        ).forEach { (bytes, expectedFamily, expectedExt) ->
            val stateFile = tempStateFile()
            val repository = AtomicFileManagedDownloadRepository(DiskStateFile(stateFile))
            val gateway = FakeMediaStoreGateway()
            val coordinator = coordinator(repository, gateway)
            val partial = tempAudioFile(bytes)
            val stored = bytes.size.toLong()
            val expected = 64L
            val managedId = (coordinator.admitTransfer(request(), presentation(), partial, 1L) as ManagedDownloadAdmission.Admitted)
                .attempt.managedDownloadId
            assertTrue(
                coordinator.checkpointTransferProgress(
                    managedId,
                    unknownTransferState(DownloadTransferPhase.Downloading, expected = expected, stored = stored),
                    partial,
                    now = 2L,
                ),
            )

            val result = coordinator.publishTransferredBytes(
                managedId,
                unknownBytesComplete(expected = expected, stored = stored),
                partial,
                now = 3L,
            )

            assertEquals(ManagedDownloadOperationResult.Rejected("SizeMismatch"), result)
            assertEquals(0, gateway.insertCount)
            assertTrue(stateFile.exists())
            val savedJson = stateFile.readText(Charsets.UTF_8)
            assertTrue(savedJson.contains("\"phase\":\"FailedTransfer\""))
            assertTrue(savedJson.contains("\"failureDetail\":\"SizeMismatch\""))

            val reloadedRepo = AtomicFileManagedDownloadRepository(DiskStateFile(stateFile))
            val reloadedState = reloadedRepo.loadState()
            val reloaded = requireNotNull(reloadedState.activeAttemptsById[managedId])
            assertEquals(ManagedDownloadAttemptPhase.FailedTransfer, reloaded.phase)
            assertEquals("SizeMismatch", reloaded.failureDetail)
            assertEquals(expectedFamily, reloaded.containerFamily)
            assertEquals(expectedExt, reloaded.extension)
            assertEquals(expected, reloaded.expectedFileSize)
            assertEquals(expectedFamily, reloaded.partialDescriptor?.containerFamily)
            assertEquals(expectedExt, reloaded.partialDescriptor?.extension)
            assertEquals(expected, reloaded.partialDescriptor?.expectedFileSize)
            assertEquals(stored, reloaded.partialDescriptor?.bytesStored)
            assertNull(reloaded.mediaStoreAssetKey)
        }
    }

    @Test
    fun publishTransferredBytesExpectedBytesMismatchWithCheckpointPersistsConsistentFailedTransfer() = runBlocking {
        listOf(32L to 32L, null to null).forEach { (partialExpectedSize, expectedAttemptSize) ->
            val repository = FakeRepository()
            val gateway = FakeMediaStoreGateway()
            val coordinator = coordinator(repository, gateway)
            val partial = tempAudioFile(mp3Id3Bytes(16))
            val managedId = (coordinator.admitTransfer(request(), presentation(), partial, 1L) as ManagedDownloadAdmission.Admitted)
                .attempt.managedDownloadId
            assertTrue(
                coordinator.checkpointTransferProgress(
                    managedId,
                    unknownTransferState(DownloadTransferPhase.Downloading, expected = 16L, stored = 16L),
                    partial,
                    now = 2L,
                ),
            )
            val mismatchedPartial = DownloadPartialDescriptor.from(unknownDescriptor(expected = partialExpectedSize), 16L)
            val transferResult = DownloadTransferResult.BytesComplete(
                DownloadTransferState(
                    requestIdentity = request(),
                    phase = DownloadTransferPhase.BytesComplete,
                    bytesTransferred = 16L,
                    expectedBytes = 16L,
                    partial = mismatchedPartial,
                ),
            )

            val result = coordinator.publishTransferredBytes(managedId, transferResult, partial, now = 3L)

            assertEquals(ManagedDownloadOperationResult.Rejected("SizeMismatch"), result)
            assertEquals(0, gateway.insertCount)
            val attempt = requireNotNull(repository.getAttempt(managedId))
            assertEquals(ManagedDownloadAttemptPhase.FailedTransfer, attempt.phase)
            assertEquals("SizeMismatch", attempt.failureDetail)
            assertEquals(expectedAttemptSize, attempt.expectedFileSize)
            assertEquals(expectedAttemptSize, attempt.partialDescriptor?.expectedFileSize)
            assertEquals(DownloadContainerFamily.Mp3, attempt.containerFamily)
            assertEquals("mp3", attempt.extension)
            assertNull(attempt.mediaStoreAssetKey)
        }
    }

    @Test
    fun publishTransferredBytesCorruptNonSniffableUnknownBytesPersistsUnsupportedContainer() = runBlocking {
        val repository = FakeRepository()
        val gateway = FakeMediaStoreGateway()
        val coordinator = coordinator(repository, gateway)
        val partial = tempAudioFile("CORRUPT_AUDIO_00".toByteArray(Charsets.US_ASCII))
        val managedId = (coordinator.admitTransfer(request(), presentation(), partial, 1L) as ManagedDownloadAdmission.Admitted)
            .attempt.managedDownloadId
        assertTrue(
            coordinator.checkpointTransferProgress(
                managedId,
                unknownTransferState(DownloadTransferPhase.Downloading, expected = 16L, stored = 16L),
                partial,
                now = 2L,
            ),
        )

        val result = coordinator.publishTransferredBytes(
            managedId,
            unknownBytesComplete(expected = 16L, stored = 16L),
            partial,
            now = 3L,
        )

        assertEquals(ManagedDownloadOperationResult.Rejected("UnsupportedContainer"), result)
        assertEquals(0, gateway.insertCount)
        val attempt = requireNotNull(repository.getAttempt(managedId))
        assertEquals(ManagedDownloadAttemptPhase.FailedTransfer, attempt.phase)
        assertEquals("UnsupportedContainer", attempt.failureDetail)
        assertEquals(DownloadContainerFamily.Unknown, attempt.containerFamily)
        assertEquals("", attempt.extension)
        assertEquals(DownloadContainerFamily.Unknown, attempt.partialDescriptor?.containerFamily)
        assertEquals("", attempt.partialDescriptor?.extension)
        assertNull(attempt.mediaStoreAssetKey)
    }

    @Test
    fun publishTransferredBytesIdentityMismatchPreservesAttemptIdentityWithoutThrowing() = runBlocking {
        listOf(false, true).forEach { withPriorCheckpoint ->
            val repository = FakeRepository()
            val gateway = FakeMediaStoreGateway()
            val coordinator = coordinator(repository, gateway)
            val partial = tempAudioFile(mp3Id3Bytes(16))
            val req = request(AudioQuality.Standard)
            val otherReq = request(AudioQuality.HighQuality)
            val managedId = (coordinator.admitTransfer(req, presentation(), partial, 1L) as ManagedDownloadAdmission.Admitted)
                .attempt.managedDownloadId
            if (withPriorCheckpoint) {
                assertTrue(
                    coordinator.checkpointTransferProgress(
                        managedId,
                        unknownTransferState(DownloadTransferPhase.Downloading, expected = 16L, stored = 8L, req = req),
                        partial,
                        now = 2L,
                    ),
                )
            }
            val mismatchedPartial = DownloadPartialDescriptor.from(
                unknownDescriptor(expected = 16L, req = otherReq),
                16L,
            )
            val transferResult = DownloadTransferResult.BytesComplete(
                DownloadTransferState(
                    requestIdentity = req,
                    phase = DownloadTransferPhase.BytesComplete,
                    bytesTransferred = 16L,
                    expectedBytes = 16L,
                    partial = mismatchedPartial,
                ),
            )

            val result = coordinator.publishTransferredBytes(managedId, transferResult, partial, now = 3L)

            assertEquals(ManagedDownloadOperationResult.Rejected("IdentityMismatch"), result)
            assertEquals(0, gateway.insertCount)
            val attempt = requireNotNull(repository.getAttempt(managedId))
            assertEquals(ManagedDownloadAttemptPhase.FailedTransfer, attempt.phase)
            assertEquals("IdentityMismatch", attempt.failureDetail)
            assertEquals(req, attempt.requestIdentity)
            if (withPriorCheckpoint) {
                assertEquals(req, attempt.partialDescriptor?.requestIdentity)
                assertEquals(8L, attempt.partialDescriptor?.bytesStored)
            } else {
                assertNull(attempt.partialDescriptor)
            }
            assertNull(attempt.mediaStoreAssetKey)
        }
    }

    @Test
    fun unknownContainerCompleteSniffedMp3AndM4aPublishAndCommitCleanly() = runBlocking {
        listOf(
            Triple(mp3Id3Bytes(16), DownloadContainerFamily.Mp3, "mp3" to "audio/mpeg"),
            Triple(m4aFtypBytes(16), DownloadContainerFamily.ProviderOriginal, "m4a" to "audio/mp4"),
        ).forEach { (bytes, expectedFamily, extAndMime) ->
            val (expectedExt, expectedMime) = extAndMime
            val repository = FakeRepository()
            val gateway = FakeMediaStoreGateway()
            val coordinator = coordinator(repository, gateway)
            val partial = tempAudioFile(bytes)
            val managedId = (coordinator.admitTransfer(request(), presentation(), partial, 1L) as ManagedDownloadAdmission.Admitted)
                .attempt.managedDownloadId
            assertTrue(
                coordinator.checkpointTransferProgress(
                    managedId,
                    unknownTransferState(DownloadTransferPhase.Downloading, expected = 16L, stored = 16L),
                    partial,
                    now = 2L,
                ),
            )

            val result = coordinator.publishTransferredBytes(
                managedId,
                unknownBytesComplete(expected = 16L, stored = 16L),
                partial,
                now = 3L,
            )

            assertTrue(result is ManagedDownloadOperationResult.Completed)
            val completed = (result as ManagedDownloadOperationResult.Completed).completedDownload
            assertEquals(expectedFamily, completed.containerFamily)
            assertEquals(expectedExt, completed.extension)
            assertEquals(expectedMime, completed.mimeType)
            assertEquals(16L, completed.byteSize)
            assertEquals(1, gateway.insertCount)
            assertEquals(1, gateway.finalizeCount)
            assertNull(repository.getAttempt(managedId))
            assertEquals(completed, repository.getCompleted(managedId))
            assertFalse(partial.exists())
        }
    }

    @Test
    fun unknownContainerSniffedMp3RejectionRetriesCleanlyToCompletedPublication() = runBlocking {
        val stateFile = tempStateFile()
        val initialRepository = AtomicFileManagedDownloadRepository(DiskStateFile(stateFile))
        val gateway = FakeMediaStoreGateway()
        val initialCoordinator = coordinator(initialRepository, gateway)
        val partial = tempAudioFile(mp3Id3Bytes(8))
        val managedId = (initialCoordinator.admitTransfer(request(), presentation(), partial, 1L) as ManagedDownloadAdmission.Admitted)
            .attempt.managedDownloadId
        assertTrue(
            initialCoordinator.checkpointTransferProgress(
                managedId,
                unknownTransferState(DownloadTransferPhase.Downloading, expected = 16L, stored = 8L),
                partial,
                now = 2L,
            ),
        )

        val rejected = initialCoordinator.publishTransferredBytes(
            managedId,
            unknownBytesComplete(expected = 16L, stored = 8L),
            partial,
            now = 3L,
        )
        assertEquals(ManagedDownloadOperationResult.Rejected("SizeMismatch"), rejected)
        assertEquals(0, gateway.insertCount)
        assertEquals(ManagedDownloadAttemptPhase.FailedTransfer, initialRepository.getAttempt(managedId)?.phase)

        val reloadedRepository = AtomicFileManagedDownloadRepository(DiskStateFile(stateFile))
        val retryCoordinator = coordinator(reloadedRepository, gateway)
        val prepared = retryCoordinator.prepareExplicitTransfer(managedId, now = 4L)
        assertNotNull(prepared)
        assertEquals(ManagedDownloadAttemptPhase.TransferInProgress, prepared?.phase)
        assertNull(prepared?.failureDetail)

        partial.writeBytes(mp3Id3Bytes(16))
        val retried = retryCoordinator.publishTransferredBytes(
            managedId,
            unknownBytesComplete(expected = 16L, stored = 16L),
            partial,
            now = 5L,
        )

        assertTrue(retried is ManagedDownloadOperationResult.Completed)
        val completed = (retried as ManagedDownloadOperationResult.Completed).completedDownload
        assertEquals(DownloadContainerFamily.Mp3, completed.containerFamily)
        assertEquals("mp3", completed.extension)
        assertEquals("audio/mpeg", completed.mimeType)
        assertEquals(16L, completed.byteSize)
        assertEquals(1, gateway.insertCount)
        assertEquals(1, gateway.finalizeCount)
        assertNull(reloadedRepository.getAttempt(managedId))
        assertEquals(completed, reloadedRepository.getCompleted(managedId))
        assertFalse(partial.exists())
    }

    private fun coordinator(repository: ManagedDownloadRepository, gateway: ManagedDownloadMediaStoreGateway) =
        ManagedDownloadCoordinator(repository, gateway)

    private fun bytesComplete(): DownloadTransferResult.BytesComplete {
        val descriptor = descriptor()
        val partial = DownloadPartialDescriptor.from(descriptor, 8L)
        return DownloadTransferResult.BytesComplete(
            DownloadTransferState(request(), DownloadTransferPhase.BytesComplete, 8L, 8L, partial),
        )
    }

    private fun awaitingValidation(): DownloadTransferResult.AwaitingValidation {
        val descriptor = descriptor(expected = null)
        val partial = DownloadPartialDescriptor.from(descriptor, 8L)
        return DownloadTransferResult.AwaitingValidation(
            DownloadTransferState(request(), DownloadTransferPhase.AwaitingValidation, 8L, null, partial),
        )
    }

    private fun pausedAttempt(): DownloadTransferAttemptResult.Transfer {
        val partial = DownloadPartialDescriptor.from(descriptor(), 4L)
        return DownloadTransferAttemptResult.Transfer(
            DownloadTransferResult.Paused(
                DownloadTransferState(request(), DownloadTransferPhase.Paused, 4L, 8L, partial),
            ),
        )
    }

    private fun cancelledAttempt(): DownloadTransferAttemptResult.Transfer = DownloadTransferAttemptResult.Transfer(
        DownloadTransferResult.Cancelled(
            DownloadTransferState(request(), DownloadTransferPhase.Cancelled, 4L, 8L, null),
        ),
    )

    private fun failedAttempt(): DownloadTransferAttemptResult.Transfer {
        val partial = DownloadPartialDescriptor.from(descriptor(), 4L)
        return DownloadTransferAttemptResult.Transfer(
            DownloadTransferResult.Failed(
                state = DownloadTransferState(request(), DownloadTransferPhase.RetryableFailure, 4L, 8L, partial),
                failure = DownloadTransferFailure.Network("connection reset"),
            ),
        )
    }

    private fun descriptor(expected: Long? = 8L) = DownloadSourceDescriptor(
        requestIdentity = request(),
        requestedQuality = AudioQuality.Standard,
        resolvedQuality = AudioQuality.Standard,
        providerRenditionHash = HASH,
        containerFamily = DownloadContainerFamily.Mp3,
        extension = "mp3",
        bitrate = 128_000,
        expectedFileSize = expected,
        durationMs = 180_000L,
        sourceCandidates = listOf("https://cdn.example/ephemeral-token.mp3"),
        providerFallback = false,
    )

    private fun bytesCompleteAttempt(partial: File) = ManagedDownloadAttempt(
        managedDownloadId = MANAGED_ID,
        requestIdentity = request(),
        presentation = presentation(),
        partialPath = partial.absolutePath,
        phase = ManagedDownloadAttemptPhase.TransferBytesComplete,
        resolvedQuality = AudioQuality.Standard,
        providerRenditionHash = HASH,
        containerFamily = DownloadContainerFamily.Mp3,
        extension = "mp3",
        expectedFileSize = 8L,
        partialDescriptor = DownloadPartialDescriptor.from(descriptor(), 8L),
        updatedAtEpochMillis = 1L,
    )

    private fun completed(availability: ManagedDownloadAvailability = ManagedDownloadAvailability.Available) = CompletedDownload(
        managedDownloadId = MANAGED_ID,
        requestIdentity = request(),
        songRef = songRef(),
        requestedQuality = AudioQuality.Standard,
        resolvedQuality = AudioQuality.Standard,
        providerRenditionHash = HASH,
        containerFamily = DownloadContainerFamily.Mp3,
        extension = "mp3",
        mimeType = "audio/mpeg",
        mediaStoreAssetKey = KEY,
        byteSize = 8L,
        completedAtEpochMillis = 2L,
        presentation = presentation(),
        availability = availability,
    )

    private fun request(quality: AudioQuality = AudioQuality.Standard) = DownloadRequestIdentity(songRef(), quality, HASH)

    private fun songRef() = RemoteCatalogRef(RemoteCatalogProvider.Kugou, RemoteCatalogEntityKind.Song, "855700298")

    private fun presentation() = ManagedDownloadPresentationMetadata("Song", "Artist", "Album", null, 180_000L)

    private fun tempFile(size: Int): File = tempAudioFile(ByteArray(size) { it.toByte() })

    private fun tempAudioFile(bytes: ByteArray): File = kotlin.io.path.createTempFile("d1b-coordinator", ".part").toFile().apply {
        deleteOnExit()
        writeBytes(bytes)
    }

    private fun tempStateFile(): File = kotlin.io.path.createTempFile("d1b-state", ".json").toFile().apply {
        delete()
        deleteOnExit()
    }

    private fun unknownDescriptor(
        expected: Long? = 16L,
        req: DownloadRequestIdentity = request(),
    ) = descriptor(expected).copy(
        requestIdentity = req,
        requestedQuality = req.requestedQuality,
        resolvedQuality = req.requestedQuality,
        containerFamily = DownloadContainerFamily.Unknown,
        extension = "",
    )

    private fun unknownTransferState(
        phase: DownloadTransferPhase,
        expected: Long?,
        stored: Long,
        req: DownloadRequestIdentity = request(),
    ): DownloadTransferState {
        val partial = DownloadPartialDescriptor.from(unknownDescriptor(expected, req), stored)
        return DownloadTransferState(req, phase, stored, expected, partial)
    }

    private fun unknownBytesComplete(
        expected: Long?,
        stored: Long,
        req: DownloadRequestIdentity = request(),
    ) = DownloadTransferResult.BytesComplete(
        unknownTransferState(DownloadTransferPhase.BytesComplete, expected, stored, req),
    )

    private fun mp3Id3Bytes(size: Int): ByteArray = ByteArray(size).apply {
        val header = "ID3\u0003\u0000\u0000\u0000\u0000".toByteArray(Charsets.US_ASCII)
        header.copyInto(this, endIndex = minOf(size, header.size))
    }

    private fun mp3MpegSyncBytes(size: Int): ByteArray = ByteArray(size).apply {
        val header = byteArrayOf(0xFF.toByte(), 0xFB.toByte(), 0x90.toByte(), 0x00)
        header.copyInto(this, endIndex = minOf(size, header.size))
    }

    private fun m4aFtypBytes(size: Int): ByteArray = ByteArray(size).apply {
        val header = byteArrayOf(0x00, 0x00, 0x00, 0x18) +
            "ftypM4A ".toByteArray(Charsets.US_ASCII) +
            byteArrayOf(0x00, 0x00, 0x00, 0x00)
        header.copyInto(this, endIndex = minOf(size, header.size))
    }

    private class DiskStateFile(private val file: File) : ManagedDownloadStateFile {
        override fun read(): String? = if (!file.exists()) null else file.readText(Charsets.UTF_8)

        override fun write(payload: String) {
            file.parentFile?.mkdirs()
            file.writeText(payload, Charsets.UTF_8)
        }
    }

    private class FakeMediaStoreGateway : ManagedDownloadMediaStoreGateway {
        var insertCount = 0
        var finalizeCount = 0
        var deleteCount = 0
        var orphanCleanupCalls = 0
        var lastKnownTickets: Set<MediaStoreAssetKey> = emptySet()
        var failCopy = false
        var finalizeResult = 1
        var deleteResult: MediaStoreDeleteResult = MediaStoreDeleteResult.Deleted
        var onCopy: (() -> Unit)? = null
        var onFinalize: (() -> Unit)? = null
        var onDelete: ((MediaStoreAssetKey) -> Unit)? = null
        var onOrphanCleanup: ((Set<MediaStoreAssetKey>) -> Unit)? = null
        val inspections = mutableMapOf<MediaStoreAssetKey, MediaStoreAssetInspection>()
        val deletedKeys = mutableListOf<MediaStoreAssetKey>()

        override fun insertPending(request: ManagedDownloadPublicationRequest): MediaStorePublicationTicket {
            insertCount += 1
            inspections[KEY] = MediaStoreAssetInspection.Present(0L, true)
            return MediaStorePublicationTicket(KEY)
        }

        override fun copyFromPrivateFile(ticket: MediaStorePublicationTicket, privatePartial: File): Long {
            if (failCopy) throw IOException("copy failed")
            onCopy?.invoke()
            val count = privatePartial.length()
            inspections[ticket.assetKey] = MediaStoreAssetInspection.Present(count, true)
            return count
        }

        override fun finalize(ticket: MediaStorePublicationTicket): Int {
            finalizeCount += 1
            onFinalize?.invoke()
            if (finalizeResult == 1) {
                val existing = inspections[ticket.assetKey] as? MediaStoreAssetInspection.Present
                inspections[ticket.assetKey] = MediaStoreAssetInspection.Present(existing?.sizeBytes, false)
            }
            return finalizeResult
        }

        override fun inspect(assetKey: MediaStoreAssetKey): MediaStoreAssetInspection =
            inspections[assetKey] ?: MediaStoreAssetInspection.Missing

        override fun delete(assetKey: MediaStoreAssetKey): MediaStoreDeleteResult {
            deleteCount += 1
            onDelete?.invoke(assetKey)
            if (deleteResult is MediaStoreDeleteResult.Deleted || deleteResult is MediaStoreDeleteResult.Missing) {
                deletedKeys += assetKey
                inspections.remove(assetKey)
            }
            return deleteResult
        }

        override fun cleanupOwnedPendingOrphans(knownTickets: Set<MediaStoreAssetKey>): Int {
            orphanCleanupCalls += 1
            lastKnownTickets = knownTickets
            val candidates = inspections
                .filter { (key, inspection) ->
                    inspection is MediaStoreAssetInspection.Present && inspection.isPending && key !in knownTickets
                }
                .keys
                .toList()
            val deleted = candidates.count { key -> delete(key) is MediaStoreDeleteResult.Deleted }
            onOrphanCleanup?.invoke(knownTickets)
            return deleted
        }
    }

    private class StaleFirstLoadRepository(
        private val delegate: ManagedDownloadRepository,
        private val firstSnapshotCaptured: CompletableDeferred<Unit>,
        private val releaseFirstSnapshot: CompletableDeferred<Unit>,
    ) : ManagedDownloadRepository by delegate {
        private var loadCount = 0

        override fun loadState(): ManagedDownloadPersistentState {
            loadCount += 1
            val snapshot = delegate.loadState()
            if (loadCount == 1) {
                firstSnapshotCaptured.complete(Unit)
                runBlocking { releaseFirstSnapshot.await() }
            }
            return snapshot
        }
    }

    private class BlockingTicketJournalRepository(
        private val delegate: ManagedDownloadRepository,
        private val ticketJournalEntered: CompletableDeferred<Unit>,
        private val releaseTicketJournal: CompletableDeferred<Unit>,
    ) : ManagedDownloadRepository by delegate {
        override fun putAttempt(attempt: ManagedDownloadAttempt) {
            if (attempt.phase == ManagedDownloadAttemptPhase.Publishing && attempt.mediaStoreAssetKey != null) {
                ticketJournalEntered.complete(Unit)
                runBlocking { releaseTicketJournal.await() }
            }
            delegate.putAttempt(attempt)
        }
    }

    private class FakeRepository : ManagedDownloadRepository {
        private val attempts = linkedMapOf<String, ManagedDownloadAttempt>()
        private val completed = linkedMapOf<String, CompletedDownload>()
        var onCommit: (() -> Unit)? = null
        var failRemoveCompleted = false

        override fun loadState() = ManagedDownloadPersistentState(attempts.toMap(), completed.toMap())
        override fun getAttempt(managedDownloadId: String) = attempts[managedDownloadId]
        override fun getCompleted(managedDownloadId: String) = completed[managedDownloadId]
        override fun listAttempts() = attempts.values.toList()
        override fun listCompleted() = completed.values.toList()
        override fun hasBlockingSong(songRef: RemoteCatalogRef): Boolean =
            attempts.values.any { it.songRef == songRef } || completed.values.any {
                it.songRef == songRef && it.availability != ManagedDownloadAvailability.Missing
            }

        override fun putAttempt(attempt: ManagedDownloadAttempt) {
            val blocker = attempts.values.firstOrNull { it.requestIdentity.ownershipKey == attempt.requestIdentity.ownershipKey && it.managedDownloadId != attempt.managedDownloadId }
                ?: completed.values.firstOrNull {
                    it.requestIdentity.ownershipKey == attempt.requestIdentity.ownershipKey && it.availability != ManagedDownloadAvailability.Missing &&
                        it.managedDownloadId != attempt.managedDownloadId
                }
            check(blocker == null)
            attempts[attempt.managedDownloadId] = attempt
        }

        override fun removeAttempt(managedDownloadId: String): Boolean = attempts.remove(managedDownloadId) != null

        override fun putCompleted(completedDownload: CompletedDownload) {
            completed[completedDownload.managedDownloadId] = completedDownload
        }

        override fun commitCompleted(attemptId: String, completedDownload: CompletedDownload) {
            onCommit?.invoke()
            attempts.remove(attemptId)
            completed[completedDownload.managedDownloadId] = completedDownload
        }

        override fun replaceCompleted(completedDownload: CompletedDownload) {
            check(completedDownload.managedDownloadId in completed)
            completed[completedDownload.managedDownloadId] = completedDownload
        }

        override fun removeCompleted(managedDownloadId: String): Boolean {
            if (failRemoveCompleted) throw IOException("state write failed")
            return completed.remove(managedDownloadId) != null
        }
    }

    private companion object {
        const val HASH = "0123456789abcdef0123456789abcdef"
        val KEY = MediaStoreAssetKey("external_primary", 91L)
        val MANAGED_ID: String get() = managedDownloadIdFor(
            DownloadRequestIdentity(
                RemoteCatalogRef(RemoteCatalogProvider.Kugou, RemoteCatalogEntityKind.Song, "855700298"),
                AudioQuality.Standard,
                HASH,
            ),
        )
    }
}
