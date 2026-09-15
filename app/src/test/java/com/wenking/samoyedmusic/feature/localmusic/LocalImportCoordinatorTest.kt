package com.wenking.samoyedmusic.feature.localmusic

import com.wenking.samoyedmusic.feature.localmusic.data.mediastore.MediaStoreDiscoveryResult
import com.wenking.samoyedmusic.feature.localmusic.data.mediastore.RowDiscoveryIssue
import com.wenking.samoyedmusic.feature.localmusic.data.mediastore.VolumeDiscoveryResult
import com.wenking.samoyedmusic.feature.localmusic.data.mediastore.VolumeFailureKind
import com.wenking.samoyedmusic.feature.localmusic.data.persistence.LocalImportRepository
import com.wenking.samoyedmusic.feature.localmusic.domain.AssetAvailability
import com.wenking.samoyedmusic.feature.localmusic.domain.ContentUri
import com.wenking.samoyedmusic.feature.localmusic.domain.DiscoveredAsset
import com.wenking.samoyedmusic.feature.localmusic.domain.FolderCategory
import com.wenking.samoyedmusic.feature.localmusic.domain.FolderPolicy
import com.wenking.samoyedmusic.feature.localmusic.domain.FolderScope
import com.wenking.samoyedmusic.feature.localmusic.domain.FolderScopeOverride
import com.wenking.samoyedmusic.feature.localmusic.domain.FormatEligibility
import com.wenking.samoyedmusic.feature.localmusic.domain.ImportedAssetRecord
import com.wenking.samoyedmusic.feature.localmusic.domain.ImportedMetadataSnapshot
import com.wenking.samoyedmusic.feature.localmusic.domain.LocalImportPersistentState
import com.wenking.samoyedmusic.feature.localmusic.domain.MediaStoreAssetKey
import com.wenking.samoyedmusic.feature.localmusic.domain.ReconciliationResult
import com.wenking.samoyedmusic.feature.localmusic.domain.StoredAssetAvailability
import com.wenking.samoyedmusic.feature.localmusic.domain.toImportedMetadataSnapshot
import com.wenking.samoyedmusic.feature.localmusic.domain.toStoredAvailability
import java.io.File
import java.io.IOException
import java.util.concurrent.CountDownLatch
import kotlin.coroutines.CoroutineContext
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class LocalImportCoordinatorTest {
    @Test
    fun grantedPermissionStartsScanAndDenialsRemainPermissionSpecific() = runTest {
        var granted = true
        val repository = FakeRepository()
        val discovery = FakeDiscovery(success(asset(1L)))
        val coordinator = coordinator(repository, discovery, permission = { granted })

        startScan(coordinator)
        advanceUntilIdle()

        assertEquals(1, discovery.calls)
        assertTrue(coordinator.uiStateOwner.state is LocalImportUiState.Results)

        coordinator.onPermissionResult(granted = false, permanentlyDenied = false)
        runCurrent()
        assertEquals(
            LocalImportPermissionDenial.Temporary,
            (coordinator.uiStateOwner.state as LocalImportUiState.PermissionDenied).denial,
        )
        coordinator.onPermissionResult(granted = false, permanentlyDenied = true)
        runCurrent()
        assertEquals(
            LocalImportPermissionDenial.Permanent,
            (coordinator.uiStateOwner.state as LocalImportUiState.PermissionDenied).denial,
        )
    }

    @Test
    fun permissionRevocationNeverDeletesDurableMembership() = runTest {
        val record = importedRecord(key(9L))
        val repository = FakeRepository(stateWith(record))
        val coordinator = coordinator(repository, FakeDiscovery(success()), permission = { false })

        startScan(coordinator)
        advanceUntilIdle()

        assertTrue(coordinator.uiStateOwner.state is LocalImportUiState.PermissionDenied)
        assertEquals(setOf(record.key), repository.state.importedAssets.keys)
        assertTrue(repository.removedKeys.isEmpty())
        assertTrue(repository.appliedReconciliations.isEmpty())
    }

    @Test
    fun providerPermissionFailurePublishesPermissionDenialWithoutDurableMutation() = runTest {
        val record = importedRecord(MediaStoreAssetKey("CARD", 10L))
        val repository = FakeRepository(stateWith(record))
        val coordinator = coordinator(
            repository,
            FakeDiscovery(
                MediaStoreDiscoveryResult(
                    listOf(VolumeDiscoveryResult.Failure("CARD", VolumeFailureKind.PermissionDenied)),
                ),
            ),
        )

        startScan(coordinator)
        advanceUntilIdle()

        assertTrue(coordinator.uiStateOwner.state is LocalImportUiState.PermissionDenied)
        assertTrue(repository.appliedReconciliations.isEmpty())
        assertEquals(record, repository.state.importedAssets[record.key])
    }

    @Test
    fun scanMapsSuccessNoAudioAllFilteredAndMalformedNeighborTruthfully() = runTest {
        val eligible = coordinator(FakeRepository(), FakeDiscovery(success(asset(1L))))
        startScan(eligible)
        advanceUntilIdle()
        assertTrue(eligible.uiStateOwner.state is LocalImportUiState.Results)

        val empty = coordinator(FakeRepository(), FakeDiscovery(success()))
        startScan(empty)
        advanceUntilIdle()
        assertTrue(empty.uiStateOwner.state is LocalImportUiState.NoDiscoveredAudio)

        val filtered = coordinator(
            FakeRepository(),
            FakeDiscovery(success(asset(2L, durationMs = 59_999L))),
        )
        startScan(filtered)
        advanceUntilIdle()
        assertTrue(filtered.uiStateOwner.state is LocalImportUiState.AllDiscoveredFiltered)

        val malformedNeighbor = coordinator(
            FakeRepository(),
            FakeDiscovery(
                MediaStoreDiscoveryResult(
                    listOf(
                        VolumeDiscoveryResult.Success(
                            volumeName = PRIMARY,
                            assets = listOf(asset(3L)),
                            rowIssues = listOf(RowDiscoveryIssue.MalformedRow(4)),
                        ),
                    ),
                ),
            ),
        )
        startScan(malformedNeighbor)
        advanceUntilIdle()
        val partial = malformedNeighbor.uiStateOwner.state as LocalImportUiState.PartialFailure
        assertEquals(listOf(key(3L)), partial.snapshot.reconciliation.candidates.map { it.key })
        assertTrue(partial.message.contains("1 条音频记录"))
    }

    @Test
    fun volumeFailuresMapToPartialOrFatalWithoutErasingSuccess() = runTest {
        val partialCoordinator = coordinator(
            FakeRepository(),
            FakeDiscovery(
                MediaStoreDiscoveryResult(
                    listOf(
                        VolumeDiscoveryResult.Success(PRIMARY, listOf(asset(1L))),
                        VolumeDiscoveryResult.Failure("CARD", VolumeFailureKind.QueryFailed),
                    ),
                ),
            ),
        )
        startScan(partialCoordinator)
        advanceUntilIdle()
        val partial = partialCoordinator.uiStateOwner.state as LocalImportUiState.PartialFailure
        assertEquals(listOf(key(1L)), partial.snapshot.reconciliation.candidates.map { it.key })

        val fatalCoordinator = coordinator(
            FakeRepository(),
            FakeDiscovery(
                MediaStoreDiscoveryResult(
                    listOf(VolumeDiscoveryResult.Failure(PRIMARY, VolumeFailureKind.QueryFailed)),
                ),
            ),
        )
        startScan(fatalCoordinator)
        advanceUntilIdle()
        assertTrue(fatalCoordinator.uiStateOwner.state is LocalImportUiState.Failure)
        assertNull(fatalCoordinator.activeScanSnapshot)
    }

    @Test
    fun reconciliationStorageFailureDoesNotPublishUnpersistedScanSnapshot() = runTest {
        val repository = FakeRepository(failApply = true)
        val coordinator = coordinator(repository, FakeDiscovery(success(asset(1L))))

        startScan(coordinator)
        advanceUntilIdle()

        assertTrue(coordinator.uiStateOwner.state is LocalImportUiState.Failure)
        assertNull(coordinator.activeScanSnapshot)
    }

    @Test
    fun scanAwaitsProjectionConvergenceAfterDurableGateBeforePublishing() = runTest {
        val firstProjectionEntered = CompletableDeferred<Unit>()
        val releaseFirstProjection = CompletableDeferred<Unit>()
        var projectionCalls = 0
        val repository = FakeRepository()
        val coordinator = coordinator(
            repository = repository,
            discovery = FakeDiscovery(sequenceOf(success(asset(1L)), success(asset(2L)))),
            onDurableStateChanged = {
                val call = ++projectionCalls
                projectionRefresh {
                    if (call == 1) {
                        firstProjectionEntered.complete(Unit)
                        releaseFirstProjection.await()
                    }
                }
            },
        )

        startScan(coordinator)
        runCurrent()
        firstProjectionEntered.await()
        assertEquals(1, repository.appliedReconciliations.size)
        assertNull(coordinator.activeScanSnapshot)
        assertTrue(coordinator.uiStateOwner.state is LocalImportUiState.Scanning)

        coordinator.uiStateOwner.editFolderScope()
        assertNotNull(coordinator.uiStateOwner.startScan())
        coordinator.startScan(FolderPolicy.Default)
        advanceUntilIdle()

        assertEquals(2, repository.appliedReconciliations.size)
        assertEquals(2, projectionCalls)
        assertEquals(setOf(key(2L)), coordinator.activeScanSnapshot!!.eligibleCandidatesByKey.keys)

        releaseFirstProjection.complete(Unit)
        advanceUntilIdle()
        assertEquals(setOf(key(2L)), coordinator.activeScanSnapshot!!.eligibleCandidatesByKey.keys)
    }

    @Test
    fun projectionRefreshFailureDoesNotUndoDurableScanReconciliation() = runTest {
        val record = importedRecord(key(9L))
        val repository = FakeRepository(stateWith(record))
        val coordinator = coordinator(
            repository = repository,
            discovery = FakeDiscovery(success()),
            onDurableStateChanged = {
                projectionRefresh { throw IOException("simulated projection refresh failure") }
            },
        )

        startScan(coordinator)
        advanceUntilIdle()

        assertEquals(
            StoredAssetAvailability.Missing,
            repository.state.importedAssets.getValue(record.key).lastKnownAvailability,
        )
        val failure = coordinator.uiStateOwner.state as LocalImportUiState.Failure
        assertTrue(failure.message.contains("扫描结果已保存"))
        assertNull(coordinator.activeScanSnapshot)
    }

    @Test
    fun cancellationAfterDurableScanWriteIsNotConvertedToScanFailure() = runTest {
        val projectionEntered = CompletableDeferred<Unit>()
        val record = importedRecord(key(10L))
        val repository = FakeRepository(stateWith(record))
        val coordinator = coordinator(
            repository = repository,
            discovery = FakeDiscovery(success()),
            onDurableStateChanged = {
                projectionRefresh {
                    projectionEntered.complete(Unit)
                    awaitCancellation()
                }
            },
        )

        startScan(coordinator)
        runCurrent()
        projectionEntered.await()
        assertEquals(
            StoredAssetAvailability.Missing,
            repository.state.importedAssets.getValue(record.key).lastKnownAvailability,
        )

        requireNotNull(coordinator.latestScanJob).cancel()
        advanceUntilIdle()

        assertFalse(coordinator.uiStateOwner.state is LocalImportUiState.Failure)
        assertTrue(coordinator.uiStateOwner.state is LocalImportUiState.Scanning)
    }

    @Test
    fun unavailableVolumeReconcilesMembershipToVolumeUnavailable() = runTest {
        val record = importedRecord(MediaStoreAssetKey("CARD", 8L))
        val repository = FakeRepository(stateWith(record))
        val coordinator = coordinator(
            repository,
            FakeDiscovery(
                MediaStoreDiscoveryResult(listOf(VolumeDiscoveryResult.Unavailable("CARD"))),
            ),
        )

        startScan(coordinator)
        advanceUntilIdle()

        val reconciled = coordinator.activeScanSnapshot!!.reconciliation.importedAssets.single()
        assertEquals(AssetAvailability.VolumeUnavailable, reconciled.availability)
        assertEquals(
            StoredAssetAvailability.VolumeUnavailable,
            repository.state.importedAssets.getValue(record.key).lastKnownAvailability,
        )
    }

    @Test
    fun queryAndPermissionFailedVolumesPreserveLastKnownMembershipWithoutMissingMutation() = runTest {
        for (kind in listOf(VolumeFailureKind.QueryFailed, VolumeFailureKind.PermissionDenied)) {
            val failedRecord = importedRecord(MediaStoreAssetKey("CARD", kind.ordinal.toLong() + 10L))
            val repository = FakeRepository(stateWith(failedRecord))
            val coordinator = coordinator(
                repository,
                FakeDiscovery(
                    MediaStoreDiscoveryResult(
                        listOf(
                            VolumeDiscoveryResult.Success(PRIMARY, listOf(asset(1L))),
                            VolumeDiscoveryResult.Failure("CARD", kind),
                        ),
                    ),
                ),
            )

            startScan(coordinator)
            advanceUntilIdle()

            val preserved = coordinator.activeScanSnapshot!!.reconciliation.importedAssets
                .single { it.membership.assetKey == failedRecord.key }
            assertEquals(AssetAvailability.Available, preserved.availability)
            assertFalse(repository.appliedReconciliations.single().importedAssets.any {
                it.membership.assetKey == failedRecord.key
            })
            assertEquals(
                StoredAssetAvailability.Available,
                repository.state.importedAssets.getValue(failedRecord.key).lastKnownAvailability,
            )
        }
    }

    @Test
    fun newerScanWinsAndLateOlderScanCannotPersistOrPublish() = runTest {
        val firstResult = CompletableDeferred<MediaStoreDiscoveryResult>()
        val secondResult = CompletableDeferred<MediaStoreDiscoveryResult>()
        var call = 0
        val boundary = LocalImportDiscoveryBoundary {
            call++
            if (call == 1) firstResult.await() else secondResult.await()
        }
        val repository = FakeRepository()
        val coordinator = coordinator(repository, boundary)

        startScan(coordinator, FolderPolicy(setOf(FolderCategory.Music)))
        runCurrent()
        coordinator.uiStateOwner.editFolderScope()
        startScan(coordinator, FolderPolicy(setOf(FolderCategory.Download)))
        runCurrent()

        val winningAsset = asset(2L, category = FolderCategory.Download)
        secondResult.complete(success(winningAsset))
        runCurrent()
        val appliesAfterWinner = repository.appliedReconciliations.size
        firstResult.complete(success(asset(1L)))
        advanceUntilIdle()

        assertEquals(appliesAfterWinner, repository.appliedReconciliations.size)
        assertEquals(
            setOf(winningAsset.key),
            coordinator.activeScanSnapshot!!.reconciliation.candidates.mapTo(hashSetOf()) { it.key },
        )
        assertEquals(FolderPolicy(setOf(FolderCategory.Download)), coordinator.uiStateOwner.state.folderPolicy)
    }

    @Test
    fun admittedScanWriteSerializesNewerGenerationWithoutBlockingCaller() = runTest {
        val applyEntered = CompletableDeferred<Unit>()
        val releaseApply = CountDownLatch(1)
        val first = asset(1L, category = FolderCategory.Music)
        val second = asset(2L, category = FolderCategory.Download)
        val repository = FakeRepository(
            beforeApply = { call ->
                if (call == 1) {
                    applyEntered.complete(Unit)
                    releaseApply.await()
                }
            },
        )
        val coordinator = coordinator(
            repository = repository,
            discovery = FakeDiscovery(sequenceOf(success(first), success(second))),
            dispatcher = Dispatchers.IO,
        )

        startScan(coordinator, FolderPolicy(setOf(FolderCategory.Music)))
        runCurrent()
        val firstJob = requireNotNull(coordinator.latestScanJob)
        applyEntered.await()

        coordinator.uiStateOwner.editFolderScope()
        assertNotNull(coordinator.uiStateOwner.startScan())
        coordinator.startScan(FolderPolicy(setOf(FolderCategory.Download)))
        runCurrent()
        val supersedingJob = requireNotNull(coordinator.latestScanJob)
        assertFalse(supersedingJob.isCompleted)

        // Cancel B while it is waiting for durable admission. If B had already
        // advanced generation (the old check-then-write design), A would be stale.
        supersedingJob.cancel()
        supersedingJob.join()
        releaseApply.countDown()
        firstJob.join()
        advanceUntilIdle()

        val snapshot = requireNotNull(coordinator.activeScanSnapshot)
        assertEquals(setOf(first.key), snapshot.eligibleCandidatesByKey.keys)
        assertEquals(FolderPolicy(setOf(FolderCategory.Music)), snapshot.folderPolicy)
        assertEquals(1, repository.appliedReconciliations.size)
    }

    @Test
    fun durablePathOverrideWinsAndScopeChangeDoesNotRevokeImportedMembership() = runTest {
        val imported = asset(7L, category = FolderCategory.Music)
        val podcast = asset(8L, category = FolderCategory.Podcasts, relativePath = "Podcasts/Chosen/")
        val record = importedRecord(imported.key)
        val override = FolderScopeOverride(
            volumeName = PRIMARY,
            normalizedRelativePath = "Podcasts/Chosen/",
            enabled = true,
            policyVersion = 1,
        )
        val repository = FakeRepository(
            LocalImportPersistentState(
                importedAssets = mapOf(record.key to record),
                folderOverrides = mapOf((PRIMARY to "Podcasts/Chosen/") to override),
            ),
        )
        val coordinator = coordinator(repository, FakeDiscovery(success(imported, podcast)))
        val downloadOnly = FolderPolicy(setOf(FolderCategory.Download))

        startScan(coordinator, downloadOnly)
        advanceUntilIdle()

        val snapshot = coordinator.activeScanSnapshot!!
        assertEquals(listOf(podcast.key), snapshot.reconciliation.eligibleCandidates.map { it.key })
        assertEquals(
            AssetAvailability.Available,
            snapshot.reconciliation.importedAssets.single().availability,
        )
        assertEquals(setOf(record.key), repository.state.importedAssets.keys)
    }

    @Test
    fun confirmationCommitsOnlyCurrentEligibleSnapshotAndReportsRejectedKeys() = runTest {
        val eligible = asset(1L)
        val ineligible = asset(2L, durationMs = 20_000L)
        val alreadyImported = asset(3L)
        val repository = FakeRepository(stateWith(importedRecord(alreadyImported.key)))
        val discovery = FakeDiscovery(success(eligible, ineligible, alreadyImported))
        var durableCommitSignals = 0
        val coordinator = coordinator(
            repository,
            discovery,
            onDurableStateChanged = {
                durableCommitSignals++
                projectionRefresh()
            },
        )
        startScan(coordinator)
        advanceUntilIdle()

        val active = coordinator.activeScanSnapshot!!
        assertEquals(setOf(eligible.key), active.eligibleCandidatesByKey.keys)

        coordinator.uiStateOwner.toggleCandidate(eligible.key)
        assertTrue(coordinator.uiStateOwner.requestImportConfirmation())
        var accepted = false
        coordinator.uiStateOwner.confirmRequestedImport { selected ->
            accepted = coordinator.confirmImports(
                selected + ineligible.key + alreadyImported.key + MediaStoreAssetKey(PRIMARY, 999L),
            )
        }
        assertTrue(accepted)
        advanceUntilIdle()

        assertEquals(listOf(listOf(eligible)), repository.confirmedBatches)
        val outcome = coordinator.uiStateOwner.state as LocalImportUiState.PartialImportFailure
        assertEquals(1, outcome.importedCount)
        assertEquals(3, outcome.failedCount)
        assertEquals(setOf(eligible.key, alreadyImported.key), repository.state.importedAssets.keys)
        assertEquals(1, discovery.calls)
        assertEquals(3, durableCommitSignals)
    }

    @Test
    fun successfulImportCommitsThenReloadsAndReconcilesBeforePublishingSuccess() = runTest {
        val eligible = asset(1L)
        val events = mutableListOf<String>()
        val repository = FakeRepository(events = events)
        val discovery = FakeDiscovery(success(eligible), events)
        val coordinator = coordinator(
            repository,
            discovery,
            onDurableStateChanged = {
                events += "projection"
                projectionRefresh()
            },
        )
        startScan(coordinator)
        advanceUntilIdle()
        events.clear()

        coordinator.uiStateOwner.toggleCandidate(eligible.key)
        assertTrue(coordinator.uiStateOwner.requestImportConfirmation())
        var accepted = false
        coordinator.uiStateOwner.confirmRequestedImport { selected ->
            accepted = coordinator.confirmImports(selected)
        }
        assertTrue(accepted)
        advanceUntilIdle()

        assertEquals(listOf("confirm", "projection", "load", "apply", "projection"), events)
        assertEquals(1, (coordinator.uiStateOwner.state as LocalImportUiState.ImportSuccess).importedCount)
        assertTrue(eligible.key in repository.state.importedAssets)
        assertTrue(coordinator.activeScanSnapshot!!.reconciliation.importedMemberships.any {
            it.assetKey == eligible.key
        })
        assertEquals(1, discovery.calls)
    }

    @Test
    fun postConfirmProjectionFailureKeepsDurableImportAndPublishesRefreshFailure() = runTest {
        val eligible = asset(1L)
        val repository = FakeRepository()
        var projectionCalls = 0
        val coordinator = coordinator(
            repository = repository,
            discovery = FakeDiscovery(success(eligible)),
            onDurableStateChanged = {
                val call = ++projectionCalls
                projectionRefresh {
                    if (call == 3) throw IOException("simulated post-confirm projection failure")
                }
            },
        )
        startScan(coordinator)
        advanceUntilIdle()

        coordinator.uiStateOwner.toggleCandidate(eligible.key)
        coordinator.uiStateOwner.requestImportConfirmation()
        coordinator.uiStateOwner.confirmRequestedImport(coordinator::confirmImports)
        advanceUntilIdle()

        assertEquals(3, projectionCalls)
        assertTrue(eligible.key in repository.state.importedAssets)
        val failure = coordinator.uiStateOwner.state as LocalImportUiState.Failure
        assertTrue(failure.message.contains("所选歌曲已保存"))
        assertNull(coordinator.activeScanSnapshot)
        assertFalse(coordinator.uiStateOwner.state is LocalImportUiState.ImportStorageFailure)
        assertFalse(coordinator.uiStateOwner.state is LocalImportUiState.ImportSuccess)
    }

    @Test
    fun atomicConfirmFailurePublishesOnlyImportStorageFailure() = runTest {
        val eligible = asset(1L)
        val repository = FakeRepository(failConfirm = true)
        val coordinator = coordinator(repository, FakeDiscovery(success(eligible)))
        startScan(coordinator)
        advanceUntilIdle()

        coordinator.uiStateOwner.toggleCandidate(eligible.key)
        coordinator.uiStateOwner.requestImportConfirmation()
        coordinator.uiStateOwner.confirmRequestedImport(coordinator::confirmImports)
        advanceUntilIdle()

        val state: LocalImportUiState = coordinator.uiStateOwner.state
        assertTrue(state is LocalImportUiState.ImportStorageFailure)
        assertFalse(state is LocalImportUiState.ImportSuccess)
        assertFalse(state is LocalImportUiState.PartialImportFailure)
        assertTrue(repository.state.importedAssets.isEmpty())
    }

    @Test
    fun postCommitRefreshFailurePreservesCommitAndPublishesScanRefreshFailure() = runTest {
        val eligible = asset(1L)
        val repository = FakeRepository()
        var durableCommitSignals = 0
        val coordinator = coordinator(
            repository,
            FakeDiscovery(success(eligible)),
            onDurableStateChanged = {
                durableCommitSignals++
                projectionRefresh()
            },
        )
        startScan(coordinator)
        advanceUntilIdle()
        repository.failApply = true

        coordinator.uiStateOwner.toggleCandidate(eligible.key)
        coordinator.uiStateOwner.requestImportConfirmation()
        coordinator.uiStateOwner.confirmRequestedImport(coordinator::confirmImports)
        advanceUntilIdle()

        val failure = coordinator.uiStateOwner.state as LocalImportUiState.Failure
        assertTrue(failure.message.contains("所选歌曲已保存"))
        assertTrue(eligible.key in repository.state.importedAssets)
        assertNull(coordinator.activeScanSnapshot)
        assertEquals(2, durableCommitSignals)
        assertFalse(coordinator.uiStateOwner.state is LocalImportUiState.ImportStorageFailure)
    }

    @Test
    fun newerScanFencesQueuedImportFromPersistenceAndTerminalPublication() = runTest {
        val first = asset(1L)
        val second = asset(2L)
        val secondResult = CompletableDeferred<MediaStoreDiscoveryResult>()
        var discoveryCall = 0
        val discovery = LocalImportDiscoveryBoundary {
            discoveryCall++
            if (discoveryCall == 1) success(first) else secondResult.await()
        }
        val repository = FakeRepository()
        val coordinator = coordinator(repository, discovery)
        startScan(coordinator)
        advanceUntilIdle()

        coordinator.uiStateOwner.toggleCandidate(first.key)
        coordinator.uiStateOwner.requestImportConfirmation()
        var frozenKeys = emptySet<MediaStoreAssetKey>()
        coordinator.uiStateOwner.confirmRequestedImport { frozenKeys = it }

        // Let the newer scan win generation authority before the old frozen
        // confirmation is handed to the coordinator.
        coordinator.startScan(FolderPolicy.Default)
        runCurrent()
        assertFalse(coordinator.confirmImports(frozenKeys))
        assertTrue(repository.confirmedBatches.isEmpty())

        secondResult.complete(success(second))
        advanceUntilIdle()

        assertTrue(repository.confirmedBatches.isEmpty())
        assertTrue(coordinator.uiStateOwner.state is LocalImportUiState.Results)
        assertEquals(setOf(second.key), coordinator.activeScanSnapshot!!.eligibleCandidatesByKey.keys)
    }

    @Test
    fun admittedImportCommitSerializesNewerGenerationWithoutBlockingCaller() = runTest {
        val confirmEntered = CompletableDeferred<Unit>()
        val releaseConfirm = CountDownLatch(1)
        val eligible = asset(1L)
        val repository = FakeRepository(
            beforeConfirm = {
                confirmEntered.complete(Unit)
                releaseConfirm.await()
            },
        )
        val coordinator = coordinator(
            repository = repository,
            discovery = FakeDiscovery(sequenceOf(success(eligible), success(asset(2L)))),
            dispatcher = Dispatchers.IO,
        )
        startScan(coordinator)
        requireNotNull(coordinator.latestScanJob).join()
        advanceUntilIdle()

        coordinator.uiStateOwner.toggleCandidate(eligible.key)
        coordinator.uiStateOwner.requestImportConfirmation()
        coordinator.uiStateOwner.confirmRequestedImport(coordinator::confirmImports)
        runCurrent()
        val importJob = requireNotNull(coordinator.latestImportJob)
        confirmEntered.await()

        coordinator.uiStateOwner.editFolderScope()
        assertNotNull(coordinator.uiStateOwner.startScan())
        coordinator.startScan(FolderPolicy.Default)
        runCurrent()
        val supersedingJob = requireNotNull(coordinator.latestScanJob)
        assertFalse(supersedingJob.isCompleted)

        supersedingJob.cancel()
        supersedingJob.join()
        releaseConfirm.countDown()
        importJob.join()
        advanceUntilIdle()

        assertTrue(eligible.key in repository.state.importedAssets)
        assertTrue(coordinator.uiStateOwner.state is LocalImportUiState.ImportSuccess)
        assertEquals(1, (coordinator.uiStateOwner.state as LocalImportUiState.ImportSuccess).importedCount)
    }

    @Test
    fun newerScanBeforePostCommitApplyPreventsStaleRefreshButKeepsCommittedMembership() = runTest {
        val refreshLoadEntered = CompletableDeferred<Unit>()
        val releaseRefreshLoad = CountDownLatch(1)
        val eligible = asset(1L)
        val newer = asset(2L)
        var durableCommitSignals = 0
        val repository = FakeRepository(
            beforeLoad = { call ->
                if (call == 2) {
                    refreshLoadEntered.complete(Unit)
                    releaseRefreshLoad.await()
                }
            },
        )
        val coordinator = coordinator(
            repository = repository,
            discovery = FakeDiscovery(sequenceOf(success(eligible), success(newer))),
            dispatcher = Dispatchers.IO,
            onDurableStateChanged = {
                durableCommitSignals++
                projectionRefresh()
            },
        )
        startScan(coordinator)
        requireNotNull(coordinator.latestScanJob).join()
        advanceUntilIdle()

        coordinator.uiStateOwner.toggleCandidate(eligible.key)
        coordinator.uiStateOwner.requestImportConfirmation()
        coordinator.uiStateOwner.confirmRequestedImport(coordinator::confirmImports)
        runCurrent()
        val importJob = requireNotNull(coordinator.latestImportJob)
        refreshLoadEntered.await()
        assertTrue(eligible.key in repository.state.importedAssets)
        assertEquals(2, durableCommitSignals)

        coordinator.uiStateOwner.editFolderScope()
        assertNotNull(coordinator.uiStateOwner.startScan())
        coordinator.startScan(FolderPolicy.Default)
        runCurrent()
        val newerScanJob = requireNotNull(coordinator.latestScanJob)
        newerScanJob.join()
        advanceUntilIdle()

        releaseRefreshLoad.countDown()
        importJob.join()
        advanceUntilIdle()

        assertTrue(eligible.key in repository.state.importedAssets)
        assertEquals(2, repository.appliedReconciliations.size)
        val finalSnapshot = requireNotNull(coordinator.activeScanSnapshot)
        assertEquals(setOf(newer.key), finalSnapshot.eligibleCandidatesByKey.keys)
        assertTrue(coordinator.uiStateOwner.state is LocalImportUiState.Results)
        assertFalse(coordinator.uiStateOwner.state is LocalImportUiState.ImportStorageFailure)
    }

    @Test
    fun repositoryAndDiscoveryWorkRunsThroughInjectedIoDispatcher() = runTest {
        val baseDispatcher = StandardTestDispatcher(testScheduler)
        val recordingDispatcher = RecordingDispatcher(baseDispatcher)
        val repository = FakeRepository(ioProbe = { assertTrue(recordingDispatcher.isExecuting) })
        val discovery = FakeDiscovery(success(asset(1L)), ioProbe = {
            assertTrue(recordingDispatcher.isExecuting)
        })
        val coordinator = coordinator(
            repository = repository,
            discovery = discovery,
            dispatcher = recordingDispatcher,
        )

        startScan(coordinator)
        advanceUntilIdle()

        assertTrue(recordingDispatcher.dispatchCount > 0)
        assertTrue(coordinator.uiStateOwner.state is LocalImportUiState.Results)
    }

    @Test
    fun productionWiringIsRouteScopedAndDoesNotCrossProjectionPlaybackOrDeleteBoundaries() {
        val coordinatorSource = File(
            "src/main/java/com/wenking/samoyedmusic/feature/localmusic/LocalImportCoordinator.kt",
        ).readText()
        val navigationSource = File(
            "src/main/java/com/wenking/samoyedmusic/core/navigation/KcpNavHost.kt",
        ).readText()

        assertTrue(coordinatorSource.contains("class LocalImportCoordinator("))
        assertTrue(coordinatorSource.contains(") : ViewModel()"))
        assertTrue(coordinatorSource.contains("MediaStoreAudioDiscoveryAdapter(applicationContext)"))
        assertTrue(coordinatorSource.contains("AtomicFileLocalImportRepository(applicationContext)"))
        assertTrue(navigationSource.contains("val localImportCoordinator: LocalImportCoordinator = viewModel("))
        assertTrue(navigationSource.contains("onLocalScanRequested = localImportCoordinator::startScan"))
        assertFalse(coordinatorSource.contains("Stage1ExternalLocalLibraryState"))
        assertFalse(coordinatorSource.contains("LocalExternalTrack("))
        assertFalse(coordinatorSource.contains("MediaStore.createDeleteRequest"))
        assertFalse(coordinatorSource.contains("PlaybackService"))
        assertFalse(coordinatorSource.contains("ManagedDownload"))
    }

    private fun TestScope.coordinator(
        repository: FakeRepository,
        discovery: LocalImportDiscoveryBoundary,
        permission: () -> Boolean = { true },
        dispatcher: CoroutineDispatcher = StandardTestDispatcher(testScheduler),
        onDurableStateChanged: () -> LocalProjectionRefreshHandle = { projectionRefresh() },
    ) = LocalImportCoordinator(
        uiStateOwner = LocalImportUiStateOwner(LocalImportUiState.FolderScope(FolderPolicy.Default)),
        discoveryBoundary = discovery,
        repository = repository,
        permissionGranted = permission,
        ioDispatcher = dispatcher,
        clockEpochMillis = { 1_000L },
        requestScope = this,
        onDurableStateChanged = onDurableStateChanged,
    )

    private fun projectionRefresh(
        awaitCompletion: suspend () -> Unit = {},
    ): LocalProjectionRefreshHandle = LocalProjectionRefreshHandle { awaitCompletion() }

    private fun startScan(
        coordinator: LocalImportCoordinator,
        policy: FolderPolicy = FolderPolicy.Default,
    ) {
        coordinator.uiStateOwner.editFolderScope()
        assertNotNull(coordinator.uiStateOwner.startScan())
        coordinator.startScan(policy)
    }

    private fun success(vararg assets: DiscoveredAsset): MediaStoreDiscoveryResult =
        MediaStoreDiscoveryResult(
            listOf(VolumeDiscoveryResult.Success(PRIMARY, assets.toList())),
        )

    private fun key(id: Long): MediaStoreAssetKey = MediaStoreAssetKey(PRIMARY, id)

    private fun asset(
        id: Long,
        durationMs: Long? = 120_000L,
        category: FolderCategory = FolderCategory.Music,
        relativePath: String = "${category.name}/Album/",
    ) = DiscoveredAsset(
        key = key(id),
        contentUri = ContentUri("content://media/$PRIMARY/audio/media/$id"),
        durationMs = durationMs,
        folderScope = FolderScope(category, relativePath),
        formatEligibility = FormatEligibility.Supported,
        declaredFormat = "mp3",
        title = "Song $id",
    )

    private fun importedRecord(
        key: MediaStoreAssetKey,
        availability: StoredAssetAvailability = StoredAssetAvailability.Available,
    ) = ImportedAssetRecord(
        key = key,
        importedAtEpochMillis = 100L,
        metadata = ImportedMetadataSnapshot(
            durationMs = 120_000L,
            folderCategory = FolderCategory.Music,
            normalizedRelativePath = "Music/Album/",
        ),
        lastKnownAvailability = availability,
        lastReconciledAtEpochMillis = 100L,
    )

    private fun stateWith(vararg records: ImportedAssetRecord) = LocalImportPersistentState(
        importedAssets = records.associateBy(ImportedAssetRecord::key),
    )

    private class FakeDiscovery private constructor(
        private val results: Iterator<MediaStoreDiscoveryResult>,
        private val events: MutableList<String>?,
        private val ioProbe: (() -> Unit)?,
    ) : LocalImportDiscoveryBoundary {
        constructor(
            result: MediaStoreDiscoveryResult,
            events: MutableList<String>? = null,
            ioProbe: (() -> Unit)? = null,
        ) : this(sequenceOf(result).iterator(), events, ioProbe)

        constructor(results: Sequence<MediaStoreDiscoveryResult>) : this(results.iterator(), null, null)

        var calls: Int = 0
            private set

        override suspend fun discover(previouslyKnownVolumes: Set<String>): MediaStoreDiscoveryResult {
            ioProbe?.invoke()
            calls++
            events?.add("discover")
            return results.next()
        }
    }

    private class FakeRepository(
        initialState: LocalImportPersistentState = LocalImportPersistentState(),
        private val failConfirm: Boolean = false,
        var failApply: Boolean = false,
        private val events: MutableList<String>? = null,
        private val ioProbe: (() -> Unit)? = null,
        private val beforeLoad: ((Int) -> Unit)? = null,
        private val beforeConfirm: (() -> Unit)? = null,
        private val beforeApply: ((Int) -> Unit)? = null,
    ) : LocalImportRepository {
        var state: LocalImportPersistentState = initialState
            private set
        val confirmedBatches = mutableListOf<List<DiscoveredAsset>>()
        val appliedReconciliations = mutableListOf<ReconciliationResult>()
        val removedKeys = mutableListOf<MediaStoreAssetKey>()
        private var loadCalls = 0
        private var applyCalls = 0

        override fun loadState(): LocalImportPersistentState {
            ioProbe?.invoke()
            events?.add("load")
            loadCalls++
            beforeLoad?.invoke(loadCalls)
            return state
        }

        override fun getImported(key: MediaStoreAssetKey): ImportedAssetRecord? = state.importedAssets[key]

        override fun listImported(): List<ImportedAssetRecord> = state.importedAssets.values.toList()

        override fun listImportedByVolume(volumeName: String): List<ImportedAssetRecord> =
            state.importedAssets.values.filter { it.key.volumeName == volumeName }

        override fun confirmImports(
            assets: Collection<DiscoveredAsset>,
            importedAtEpochMillis: Long,
            reconciledAtEpochMillis: Long,
        ) {
            ioProbe?.invoke()
            events?.add("confirm")
            beforeConfirm?.invoke()
            if (failConfirm) throw IOException("simulated atomic write failure")
            val batch = assets.toList()
            confirmedBatches += batch
            val updated = state.importedAssets.toMutableMap()
            batch.forEach { asset ->
                updated[asset.key] = ImportedAssetRecord(
                    key = asset.key,
                    importedAtEpochMillis = importedAtEpochMillis,
                    metadata = asset.toImportedMetadataSnapshot(),
                    lastKnownAvailability = StoredAssetAvailability.Available,
                    lastReconciledAtEpochMillis = reconciledAtEpochMillis,
                )
            }
            state = state.copy(importedAssets = updated)
        }

        override fun removeImport(key: MediaStoreAssetKey) {
            removedKeys += key
            state = state.copy(importedAssets = state.importedAssets - key)
        }

        override fun applyReconciliation(result: ReconciliationResult, reconciledAtEpochMillis: Long) {
            ioProbe?.invoke()
            events?.add("apply")
            applyCalls++
            beforeApply?.invoke(applyCalls)
            if (failApply) throw IOException("simulated reconciliation write failure")
            appliedReconciliations += result
            val updated = state.importedAssets.toMutableMap()
            result.importedAssets.forEach { reconciled ->
                val existing = updated[reconciled.membership.assetKey] ?: return@forEach
                updated[existing.key] = existing.copy(
                    metadata = reconciled.discoveredAsset?.toImportedMetadataSnapshot() ?: existing.metadata,
                    lastKnownAvailability = reconciled.availability.toStoredAvailability(),
                    lastReconciledAtEpochMillis = reconciledAtEpochMillis,
                )
            }
            state = state.copy(importedAssets = updated)
        }

        override fun getFolderOverride(
            volumeName: String,
            normalizedRelativePath: String,
        ): FolderScopeOverride? = state.folderOverrides[volumeName to normalizedRelativePath]

        override fun putFolderOverride(override: FolderScopeOverride) {
            state = state.copy(
                folderOverrides = state.folderOverrides +
                    ((override.volumeName to override.normalizedRelativePath) to override),
            )
        }

        override fun removeFolderOverride(volumeName: String, normalizedRelativePath: String) {
            state = state.copy(folderOverrides = state.folderOverrides - (volumeName to normalizedRelativePath))
        }
    }

    private class RecordingDispatcher(
        private val delegate: CoroutineDispatcher,
    ) : CoroutineDispatcher() {
        var dispatchCount: Int = 0
            private set
        var isExecuting: Boolean = false
            private set

        override fun dispatch(context: CoroutineContext, block: Runnable) {
            dispatchCount++
            delegate.dispatch(context) {
                isExecuting = true
                try {
                    block.run()
                } finally {
                    isExecuting = false
                }
            }
        }
    }

    private companion object {
        const val PRIMARY = "external_primary"
    }
}
