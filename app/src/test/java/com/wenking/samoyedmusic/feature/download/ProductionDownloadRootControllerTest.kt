package com.wenking.samoyedmusic.feature.download

import com.wenking.samoyedmusic.core.model.AudioQuality
import com.wenking.samoyedmusic.core.model.PlaybackAccess
import com.wenking.samoyedmusic.core.model.RemoteCatalogEntityKind
import com.wenking.samoyedmusic.core.model.RemoteCatalogProvider
import com.wenking.samoyedmusic.core.model.RemoteCatalogRef
import com.wenking.samoyedmusic.core.model.Song
import com.wenking.samoyedmusic.core.remote.KugouBackend
import com.wenking.samoyedmusic.core.remote.KugouBackendProvenance
import com.wenking.samoyedmusic.feature.download.data.persistence.AtomicFileManagedDownloadRepository
import com.wenking.samoyedmusic.feature.download.data.persistence.ManagedDownloadStateFile
import com.wenking.samoyedmusic.feature.localmusic.managedBatchDownloadConfirmationModel
import com.wenking.samoyedmusic.feature.localmusic.downloadSongsPresentation
import com.wenking.samoyedmusic.feature.localmusic.derivedLocalTracks
import com.wenking.samoyedmusic.feature.localmusic.managedDownloadActiveRowPresentation
import com.wenking.samoyedmusic.feature.localmusic.asPlaybackQueueEntry
import com.wenking.samoyedmusic.feature.localmusic.domain.MediaStoreAssetKey
import com.wenking.samoyedmusic.feature.songaction.SongActionContext
import com.wenking.samoyedmusic.feature.songaction.SongActionId
import com.wenking.samoyedmusic.feature.songaction.SongDownloadState
import com.wenking.samoyedmusic.feature.songaction.playerMoreActionsFor
import com.wenking.samoyedmusic.feature.songaction.remoteSongActionRequest
import com.wenking.samoyedmusic.feature.songaction.songActionsFor
import com.wenking.samoyedmusic.playback.PlaybackQueueEntry
import com.wenking.samoyedmusic.playback.PlaybackQueueSource
import com.wenking.samoyedmusic.playback.PlaybackSourceContext
import java.io.File
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class ProductionDownloadRootControllerTest {
    private fun nativeRequest() = DownloadRequestIdentity(null, AudioQuality.Standard, HASH,
        ProviderNativeAlbumDownloadIdentity(41, 52, 63))

    @Test fun liteCanonicalAdmissionPersistsKnownLiteQualifiedTaskIdentity() = runBlocking {
        val repository = AtomicFileManagedDownloadRepository(MemoryStateFile())
        val scope = CoroutineScope(Job() + Dispatchers.Unconfined)
        val release = CompletableDeferred<Unit>()
        val executor = FakeAttemptExecutor(
            block = {
                release.await()
                DownloadTransferAttemptResult.SourceFailure(DownloadSourceFailure.SourceMissing)
            },
        )
        val controller = controller(repository, executor, scope)
        controller.recoverStartup()
        val candidate = songFor("lite-qualified")
        val lite = KugouBackendProvenance.Known(KugouBackend.LITE)

        assertEquals(
            ManagedDownloadAdmissionOutcome.Admitted,
            controller.admitAndAwait(candidate, AudioQuality.Standard, lite),
        )
        val task = repository.listAttempts().single()
        assertEquals(lite, task.requestIdentity.backendProvenance)
        assertEquals(candidate.id, task.requestIdentity.sourceKey)
        assertEquals(AudioQuality.Standard, task.requestIdentity.requestedQuality)
        assertEquals(
            ManagedDownloadAdmissionOutcome.AlreadyManaged,
            controller.admitAndAwait(candidate, AudioQuality.Standard, lite),
        )
        assertEquals(1, repository.listAttempts().size)
        scope.cancel()
    }

    @Test fun nativeRepeatedAdmissionSharesOneTaskAndEqualSearchLocatorStaysIndependent() = runBlocking {
        val repository = AtomicFileManagedDownloadRepository(MemoryStateFile())
        val scope = CoroutineScope(Job() + Dispatchers.Unconfined)
        val release = CompletableDeferred<Unit>()
        val executor = FakeAttemptExecutor(block = { release.await(); DownloadTransferAttemptResult.SourceFailure(DownloadSourceFailure.SourceMissing) })
        val coordinator = ManagedDownloadCoordinator(repository, NoOpMediaStoreGateway())
        val controller = controller(repository, executor, scope, admitTransfer = coordinator::admitTransfer)
        controller.recoverStartup()
        val native = nativeRequest()
        assertEquals(ManagedDownloadAdmissionOutcome.Admitted, controller.admitNativeAndAwait(native, presentation()))
        assertEquals(ManagedDownloadAdmissionOutcome.AlreadyManaged, controller.admitNativeAndAwait(native, presentation()))
        val changedHash = DownloadRequestIdentity(null, AudioQuality.Standard, "f".repeat(32), native.nativeAlbum)
        assertEquals(ManagedDownloadAdmissionOutcome.AlreadyManaged, controller.admitNativeAndAwait(changedHash, presentation()))
        assertEquals(ManagedDownloadAdmissionOutcome.Admitted, controller.admitAndAwait(songFor("52"), AudioQuality.Standard))
        assertEquals(2, controller.activeJobCount)
        assertEquals(2, repository.listAttempts().size)
        assertEquals(2, executor.executeCount)
        assertTrue(activeManagedDownloads(controller.state).any { it.songId == native.sourceKey })
        scope.cancel()
    }

    @Test fun nativePausedRestartResumesSameIdentityAndCheckpoint() = runBlocking {
        val request = nativeRequest()
        val paused = pausedAttempt().let { it.copy(managedDownloadId = request.stableId, requestIdentity = request,
            partialDescriptor = it.partialDescriptor!!.copy(requestIdentity = request)) }
        val repository = repositoryWith(paused)
        val executor = FakeAttemptExecutor()
        val scope = CoroutineScope(Job() + Dispatchers.Unconfined)
        val controller = controller(repository, executor, scope)
        controller.recoverStartup()
        assertEquals(0, executor.executeCount)
        assertTrue(controller.state.songStates[request.sourceKey] is ProductionDownloadState.Paused)
        assertTrue(controller.resume(request.stableId))
        assertEquals(request, executor.lastRequest)
        assertEquals(paused.partialDescriptor, executor.lastRecordedPartial)
        scope.cancel()
    }

    @Test fun nativeTransferPublishesToSharedMediaStoreLocalPlaybackAndDeletion() = runBlocking {
        val request = nativeRequest()
        val repository = AtomicFileManagedDownloadRepository(MemoryStateFile())
        val executor = ControlledProgressAttemptExecutor()
        val gateway = SuccessfulMediaStoreGateway()
        val scope = CoroutineScope(Job() + Dispatchers.Unconfined)
        val controller = controller(repository, executor, scope, gateway)
        controller.recoverStartup()
        assertEquals(ManagedDownloadAdmissionOutcome.Admitted, controller.admitNativeAndAwait(request, presentation()))
        executor.started.await()
        val canonicalState = transferState(songFor("52"), 8L, 8L, DownloadTransferPhase.BytesComplete)
        val nativeState = canonicalState.copy(requestIdentity = request, partial = canonicalState.partial!!.copy(requestIdentity = request))
        executor.emitProgress(nativeState)
        executor.complete(DownloadTransferAttemptResult.Transfer(DownloadTransferResult.BytesComplete(nativeState)))
        val completed = repository.getCompleted(request.stableId)!!
        assertTrue(completed.songRef == null)
        assertEquals(request, completed.requestIdentity)
        assertTrue(activeManagedDownloads(controller.state).isEmpty())
        val track = completedDownloadLocalTrack(completed) { key -> "content://media/${key.volumeName}/audio/media/${key.mediaStoreId}" }!!
        val entry = track.asPlaybackQueueEntry()
        assertEquals(PlaybackQueueSource.ManagedDownload, entry.source)
        assertTrue(entry.sourceContext is PlaybackSourceContext.LocalMediaLocation)
        assertEquals(request.sourceKey, entry.song!!.id)
        assertTrue(controller.prepareLocalPlayback(listOf(entry), 0) is ManagedLocalPlaybackPreparation.Ready)
        assertEquals(ManagedDownloadAdmissionOutcome.AlreadyDownloaded, controller.admitNativeAndAwait(request, presentation()))
        assertEquals(ManagedDownloadDeleteResult.Deleted, controller.deleteAndAwait(request.stableId))
        assertTrue(repository.listCompleted().isEmpty())
        scope.cancel()
    }

    @Test
    fun batchPlanClassifiesDurableAndRuntimeTruthWithoutTreatingEveryManagedSongAsDownloaded() {
        val transferring = songFor("transferring")
        val paused = songFor("paused")
        val failed = songFor("failed")
        val missing = songFor("missing")
        val downloaded = songFor("downloaded")
        val unverified = songFor("unverified")
        val eligible = songFor("eligible")
        val unavailable = songFor("unavailable").copy(id = "not-canonical")
        val missingCompletion = completedFor(missing, ManagedDownloadAvailability.Missing, 11L)
        val downloadedCompletion = completedFor(downloaded, ManagedDownloadAvailability.Available, 12L)
        val unverifiedCompletion = completedFor(unverified, ManagedDownloadAvailability.Unverified, 13L)
        val state = ProductionDownloadRootState(
            durableState = ManagedDownloadPersistentState(
                completedById = listOf(missingCompletion, downloadedCompletion, unverifiedCompletion)
                    .associateBy(CompletedDownload::managedDownloadId),
            ),
            songStates = mapOf(
                transferring.id to ProductionDownloadState.Transferring(0.4),
                paused.id to ProductionDownloadState.Paused(0.2),
                failed.id to ProductionDownloadState.FailedTransfer("network"),
            ),
            initialized = true,
        )

        val plan = planManagedDownloads(
            listOf(transferring, paused, failed, missing, downloaded, unverified, eligible, unavailable),
            state,
        )

        assertEquals(listOf(downloaded.id), plan.alreadyDownloadedSongs.map(Song::id))
        assertEquals(listOf(transferring.id), plan.activeSongs.map(Song::id))
        assertEquals(listOf(paused.id), plan.pausedSongs.map(Song::id))
        assertEquals(listOf(failed.id), plan.failedSongs.map(Song::id))
        assertEquals(listOf(missing.id), plan.missingSongs.map(Song::id))
        assertEquals(listOf(unverified.id), plan.unverifiedSongs.map(Song::id))
        assertEquals(listOf(missing.id, eligible.id), plan.eligibleMissingSongs.map(Song::id))
        assertEquals(listOf(unavailable.id), plan.unavailableSongs.map(Song::id))
        assertFalse(plan.isAllDownloaded)
    }

    @Test
    fun durableCompletedRemainsDownloadedWhileTransientOperationProjectionCoexists() {
        val deleting = songFor("durable-deleting")
        val redundantStarting = songFor("durable-starting")
        val deleteFailed = songFor("durable-delete-failed")
        val deletingCompletion = completedFor(deleting, ManagedDownloadAvailability.Available, 14L)
        val startingCompletion = completedFor(redundantStarting, ManagedDownloadAvailability.Available, 15L)
        val deleteFailedCompletion = completedFor(deleteFailed, ManagedDownloadAvailability.Available, 17L)
        val state = ProductionDownloadRootState(
            durableState = ManagedDownloadPersistentState(
                completedById = listOf(deletingCompletion, startingCompletion, deleteFailedCompletion)
                    .associateBy(CompletedDownload::managedDownloadId),
            ),
            songStates = mapOf(
                deleting.id to ProductionDownloadState.Deleting,
                redundantStarting.id to ProductionDownloadState.Starting,
                deleteFailed.id to ProductionDownloadState.DeleteFailed("provider denied delete"),
            ),
            initialized = true,
        )

        val plan = planManagedDownloads(listOf(deleting, redundantStarting, deleteFailed), state)

        assertEquals(listOf(deleting.id, redundantStarting.id, deleteFailed.id), plan.alreadyDownloadedSongs.map(Song::id))
        assertEquals(listOf(deleting.id, redundantStarting.id), plan.activeSongs.map(Song::id))
        assertEquals(listOf(deleting.id), plan.deletingSongs.map(Song::id))
        assertEquals(listOf(deleteFailed.id), plan.failedSongs.map(Song::id))
        assertEquals(listOf(deleteFailed.id), plan.deleteFailedSongs.map(Song::id))
        assertFalse(plan.isEnabled)
        assertFalse(plan.isAllDownloaded)
    }

    @Test
    fun durableCompletedWithoutTransientProjectionRemainsDownloaded() {
        val downloaded = songFor("durable-without-transient")
        val completion = completedFor(downloaded, ManagedDownloadAvailability.Available, 16L)

        val plan = planManagedDownloads(
            listOf(downloaded),
            ProductionDownloadRootState(
                durableState = ManagedDownloadPersistentState(
                    completedById = mapOf(completion.managedDownloadId to completion),
                ),
                initialized = true,
            ),
        )

        assertEquals(listOf(downloaded.id), plan.alreadyDownloadedSongs.map(Song::id))
        assertTrue(plan.activeSongs.isEmpty())
        assertTrue(plan.isAllDownloaded)
    }

    @Test
    fun unrecoveredRootFailsClosedInsteadOfAdvertisingMissingSongsAsDownloadable() {
        val candidate = songFor("startup-recovery")

        val plan = planManagedDownloads(
            songs = listOf(candidate),
            rootState = ProductionDownloadRootState(initialized = false),
        )

        assertFalse(plan.isRootReady)
        assertFalse(plan.isEnabled)
        assertTrue(plan.eligibleMissingSongs.isEmpty())
        assertTrue(plan.alreadyDownloadedSongs.isEmpty())
        assertTrue(plan.activeSongs.isEmpty())
    }

    @Test
    fun unrecoveredPublicAdmissionApisFailClosedBeforeCoordinatorAndRecoverToNormalPath() = runBlocking {
        val candidate = songFor("root-readiness-boundary")
        val repository = AtomicFileManagedDownloadRepository(MemoryStateFile())
        val scope = CoroutineScope(Job() + Dispatchers.Unconfined)
        var coordinatorAdmissionCalls = 0
        val controller = controller(
            repository = repository,
            executor = FakeAttemptExecutor(),
            scope = scope,
            admitTransfer = { request, _, _, _ ->
                coordinatorAdmissionCalls += 1
                ManagedDownloadAdmission.SongAlreadyManaged(request.songRef)
            },
        )

        assertFalse(controller.admit(candidate, candidate.quality))
        assertSame(ManagedDownloadAdmissionOutcome.NotReady, controller.admitAndAwait(candidate, candidate.quality))

        val batch = controller.admitDownloads(listOf(candidate), candidate.quality)
        assertEquals(1, batch.requestedCount)
        assertEquals(1, batch.notReadyCount)

        val readyShapedPlan = planManagedDownloads(
            listOf(candidate),
            ProductionDownloadRootState(initialized = true),
        )
        assertTrue(readyShapedPlan.isEnabled)
        val confirmation = controller.confirmDownloads(readyShapedPlan, candidate.quality)
        assertEquals(1, confirmation.requestedCount)
        assertEquals(1, confirmation.notReadyCount)
        assertEquals(0, coordinatorAdmissionCalls)

        controller.recoverStartup()
        assertTrue(controller.state.initialized)
        assertSame(ManagedDownloadAdmissionOutcome.AlreadyManaged, controller.admitAndAwait(candidate, candidate.quality))
        assertEquals(1, coordinatorAdmissionCalls)
        scope.cancel()
    }

    @Test
    fun singleSongProjectionIsRestoringWithoutDownloadActionsUntilRootRecoveryCompletes() {
        val candidate = songFor("single-restoring")
        val baseRequest = remoteSongActionRequest(candidate, SongActionContext.RemoteCatalog)
        val restoring = resolveSongDownloadState(
            song = candidate,
            rootState = ProductionDownloadRootState(initialized = false),
        ) { _, _ -> error("Managed-state mapper must not run while root is restoring") }
        val restoringRequest = baseRequest.copy(
            capabilities = baseRequest.capabilities.copy(downloadState = restoring),
        )
        val restoringActionIds = songActionsFor(restoringRequest, isFavorite = false).map { it.id }.toSet()

        assertSame(SongDownloadState.Restoring, restoring)
        assertFalse(SongActionId.Download in restoringActionIds)
        assertFalse(SongActionId.PauseDownload in restoringActionIds)
        assertFalse(SongActionId.ResumeDownload in restoringActionIds)
        assertFalse(SongActionId.RetryDownload in restoringActionIds)

        val available = resolveSongDownloadState(
            song = candidate,
            rootState = ProductionDownloadRootState(initialized = true),
        ) { _, _ -> error("No managed state should be projected for a fresh requestable song") }
        val recoveredRequest = baseRequest.copy(
            capabilities = baseRequest.capabilities.copy(downloadState = available),
        )

        assertSame(SongDownloadState.Available, available)
        assertTrue(songActionsFor(recoveredRequest, isFavorite = false).any { it.id == SongActionId.Download })
    }

    @Test
    fun restoringBatchConfirmationModelIsDisabledAndTruthful() {
        val plan = planManagedDownloads(
            listOf(songFor("batch-restoring")),
            ProductionDownloadRootState(initialized = false),
        )

        val model = managedBatchDownloadConfirmationModel(plan)

        assertFalse(plan.isRootReady)
        assertFalse(plan.isEnabled)
        assertTrue(plan.eligibleMissingSongs.isEmpty())
        assertEquals(listOf("已选择 1 首", "正在恢复下载状态，请稍候"), model.lines)
        assertEquals(null, model.confirmLabel)
        assertEquals("关闭", model.dismissLabel)
    }

    @Test
    fun deletingBatchConfirmationPreservesDurableTruthAndShowsPendingDelete() {
        val deleting = songFor("batch-deleting-presentation")
        val completion = completedFor(deleting, ManagedDownloadAvailability.Available, 18L)
        val plan = planManagedDownloads(
            listOf(deleting),
            ProductionDownloadRootState(
                durableState = ManagedDownloadPersistentState(
                    completedById = mapOf(completion.managedDownloadId to completion),
                ),
                songStates = mapOf(deleting.id to ProductionDownloadState.Deleting),
                initialized = true,
            ),
        )

        val model = managedBatchDownloadConfirmationModel(plan)

        assertEquals(1, plan.alreadyDownloadedCount)
        assertEquals(1, plan.deletingCount)
        assertFalse(plan.isAllDownloaded)
        assertTrue(model.lines.contains("已下载 1 首，将自动跳过"))
        assertTrue(model.lines.contains("正在删除 1 首"))
        assertFalse(model.lines.contains("所选歌曲均已下载"))
    }

    @Test
    fun admittedTransferPublishesStartingAndIncrementalProgressWithoutCompletedMembership() = runBlocking {
        val candidate = songFor("active-progress")
        val repository = AtomicFileManagedDownloadRepository(MemoryStateFile())
        val executor = ControlledProgressAttemptExecutor()
        val scope = CoroutineScope(Job() + Dispatchers.Unconfined)
        val controller = controller(repository, executor, scope)
        controller.recoverStartup()

        assertTrue(controller.admit(candidate, candidate.quality))
        executor.started.await()

        var active = activeManagedDownloads(controller.state).single()
        assertEquals(ManagedDownloadActivePhase.Starting, active.phase)
        assertEquals(candidate.id, active.songId)
        assertEquals(0L, active.bytesTransferred)
        assertTrue(controller.state.durableState.completedById.isEmpty())

        executor.emitProgress(transferState(candidate, bytes = 2L, expected = 8L))
        active = activeManagedDownloads(controller.state).single()
        assertEquals(ManagedDownloadActivePhase.Transferring, active.phase)
        assertEquals(2L, active.bytesTransferred)
        assertEquals(8L, active.expectedBytes)
        assertEquals(0.25, active.progressFraction ?: -1.0, 0.0001)

        executor.emitProgress(transferState(candidate, bytes = 6L, expected = 8L))
        active = activeManagedDownloads(controller.state).single()
        assertEquals(6L, active.bytesTransferred)
        assertEquals(0.75, active.progressFraction ?: -1.0, 0.0001)

        executor.complete(
            DownloadTransferAttemptResult.Transfer(
                DownloadTransferResult.Paused(transferState(candidate, bytes = 6L, expected = 8L, phase = DownloadTransferPhase.Paused)),
            ),
        )
        active = activeManagedDownloads(controller.state).single()
        assertEquals(ManagedDownloadActivePhase.Paused, active.phase)
        assertEquals(6L, active.bytesTransferred)
        assertEquals(0.75, active.progressFraction ?: -1.0, 0.0001)
        assertTrue(controller.state.durableState.completedById.isEmpty())
        scope.cancel()
    }

    @Test
    fun activeProjectionKeepsResumingPublishingAndFailedRowsTruthful() {
        val candidate = songFor("active-phases")
        val request = requestFor(candidate)
        val attempt = attemptFor(
            request = request,
            presentation = ManagedDownloadPresentationMetadata(
                candidate.title,
                candidate.artist,
                candidate.album,
                candidate.artworkUrl,
                candidate.durationMs,
            ),
            partial = kotlin.io.path.createTempFile("active-phases", ".part").toFile().apply { deleteOnExit() },
            now = 1L,
        ).copy(
            expectedFileSize = 8L,
            partialDescriptor = DownloadPartialDescriptor(
                requestIdentity = request,
                providerRenditionHash = requireNotNull(candidate.hash),
                requestedQuality = candidate.quality,
                resolvedQuality = candidate.quality,
                containerFamily = DownloadContainerFamily.Mp3,
                extension = "mp3",
                expectedFileSize = 8L,
                bytesStored = 4L,
            ),
            resolvedQuality = candidate.quality,
            providerRenditionHash = requireNotNull(candidate.hash),
            containerFamily = DownloadContainerFamily.Mp3,
            extension = "mp3",
        )
        val durable = ManagedDownloadPersistentState(activeAttemptsById = mapOf(attempt.managedDownloadId to attempt))

        val resuming = activeManagedDownloads(
            ProductionDownloadRootState(durable, mapOf(candidate.id to ProductionDownloadState.Resuming(0.5)), true),
        ).single()
        assertEquals(ManagedDownloadActivePhase.Resuming, resuming.phase)
        assertEquals(0.5, resuming.progressFraction ?: -1.0, 0.0001)

        val publishing = activeManagedDownloads(
            ProductionDownloadRootState(durable, mapOf(candidate.id to ProductionDownloadState.Publishing), true),
        ).single()
        assertEquals(ManagedDownloadActivePhase.Publishing, publishing.phase)
        assertEquals(4L, publishing.bytesTransferred)

        val failed = activeManagedDownloads(
            ProductionDownloadRootState(
                durable.copy(
                    activeAttemptsById = mapOf(
                        attempt.managedDownloadId to attempt.copy(
                            phase = ManagedDownloadAttemptPhase.FailedTransfer,
                            failureDetail = "network",
                        ),
                    ),
                ),
                mapOf(candidate.id to ProductionDownloadState.FailedTransfer("network")),
                true,
            ),
        ).single()
        assertEquals(ManagedDownloadActivePhase.FailedTransfer, failed.phase)
        assertEquals("network", failed.failureDetail)
        assertEquals(ManagedDownloadActiveAction.Retry, managedDownloadActiveRowPresentation(failed).action)
    }

    @Test
    fun publishingIsEmittedBeforeSettlementAndCompletionConvergesToExactlyOneDownloadedRow() = runBlocking {
        val candidate = songFor("publishing-transition")
        val repository = AtomicFileManagedDownloadRepository(MemoryStateFile())
        val executor = ControlledProgressAttemptExecutor()
        val gateway = SuccessfulMediaStoreGateway()
        val observed = mutableListOf<ProductionDownloadRootState>()
        val scope = CoroutineScope(Job() + Dispatchers.Unconfined)
        val controller = controller(
            repository = repository,
            executor = executor,
            scope = scope,
            gateway = gateway,
            onStateChanged = { observed += it },
        )
        controller.recoverStartup()

        assertTrue(controller.admit(candidate, candidate.quality))
        executor.started.await()
        executor.emitProgress(transferState(candidate, bytes = 8L, expected = 8L))
        executor.complete(
            DownloadTransferAttemptResult.Transfer(
                DownloadTransferResult.BytesComplete(
                    transferState(candidate, bytes = 8L, expected = 8L, phase = DownloadTransferPhase.BytesComplete),
                ),
            ),
        )

        assertTrue(observed.any { state ->
            activeManagedDownloads(state).singleOrNull()?.phase == ManagedDownloadActivePhase.Publishing
        })
        assertTrue(activeManagedDownloads(controller.state).isEmpty())
        assertEquals(1, controller.state.durableState.completedById.size)
        val completedRows = controller.state.durableState.completedById.values.mapNotNull { completed ->
            completedDownloadLocalTrack(completed) { key -> "content://${key.volumeName}/${key.mediaStoreId}" }
        }
        assertEquals(1, completedRows.size)
        assertEquals(candidate.id, completedRows.single().song.id)
        scope.cancel()
    }

    @Test
    fun downloadScreenPresentationSeparatesActiveProgressFromCompletedRows() {
        val candidate = songFor("download-screen-active")
        val request = requestFor(candidate)
        val attempt = attemptFor(
            request,
            ManagedDownloadPresentationMetadata(candidate.title, candidate.artist, candidate.album, candidate.artworkUrl, candidate.durationMs),
            kotlin.io.path.createTempFile("screen-active", ".part").toFile().apply { deleteOnExit() },
            1L,
        ).copy(
            expectedFileSize = 10L,
            partialDescriptor = DownloadPartialDescriptor(
                request,
                requireNotNull(candidate.hash),
                candidate.quality,
                candidate.quality,
                DownloadContainerFamily.Mp3,
                "mp3",
                10L,
                3L,
            ),
        )
        val active = activeManagedDownloads(
            ProductionDownloadRootState(
                durableState = ManagedDownloadPersistentState(activeAttemptsById = mapOf(attempt.managedDownloadId to attempt)),
                songStates = mapOf(candidate.id to ProductionDownloadState.Transferring(0.3)),
                initialized = true,
            ),
        )

        val presentation = downloadSongsPresentation(activeDownloads = active, completedTracks = emptyList())

        assertEquals(1, presentation.activeDownloads.size)
        assertTrue(presentation.completedTracks.isEmpty())
        val row = managedDownloadActiveRowPresentation(presentation.activeDownloads.single())
        assertEquals("下载中", row.statusLabel)
        assertEquals(0.3, row.progressFraction ?: -1.0, 0.0001)
        assertEquals("30%", row.progressLabel)
        assertEquals(ManagedDownloadActiveAction.Pause, row.action)
    }

    @Test
    fun downloadPresentationDedupsActiveWhenSameManagedDownloadIdIsAlreadyCompleted() {
        val candidate = songFor("presentation-dedup-same-id")
        val request = requestFor(candidate)
        val attempt = attemptFor(
            request,
            ManagedDownloadPresentationMetadata(candidate.title, candidate.artist, candidate.album, candidate.artworkUrl, candidate.durationMs),
            kotlin.io.path.createTempFile("presentation-dedup", ".part").toFile().apply { deleteOnExit() },
            1L,
        )
        val active = activeManagedDownloads(
            ProductionDownloadRootState(
                durableState = ManagedDownloadPersistentState(activeAttemptsById = mapOf(attempt.managedDownloadId to attempt)),
                songStates = mapOf(candidate.id to ProductionDownloadState.Transferring(0.25)),
                initialized = true,
            ),
        )
        val completed = completedFor(candidate, ManagedDownloadAvailability.Available, 71L)
        val completedTrack = requireNotNull(
            completedDownloadLocalTrack(completed) { key -> "content://${key.volumeName}/${key.mediaStoreId}" },
        )
        assertEquals(attempt.managedDownloadId, completed.managedDownloadId)

        val presentation = downloadSongsPresentation(active, listOf(completedTrack))

        assertTrue(presentation.activeDownloads.none { it.managedDownloadId == completed.managedDownloadId })
        assertEquals(1, presentation.completedTracks.count { it.managedDownloadId == completed.managedDownloadId })
    }

    @Test
    fun downloadPresentationKeepsDistinctManagedIdsEvenWhenDisplayMetadataMatches() {
        val activeSong = songFor("presentation-distinct-active").copy(
            title = "Same Display Song",
            artist = "Same Display Artist",
            album = "Same Display Album",
            artworkUrl = "https://example.invalid/same.jpg",
        )
        val completedSong = songFor("presentation-distinct-completed").copy(
            title = activeSong.title,
            artist = activeSong.artist,
            album = activeSong.album,
            artworkUrl = activeSong.artworkUrl,
            durationMs = activeSong.durationMs,
        )
        val request = requestFor(activeSong)
        val attempt = attemptFor(
            request,
            ManagedDownloadPresentationMetadata(
                activeSong.title,
                activeSong.artist,
                activeSong.album,
                activeSong.artworkUrl,
                activeSong.durationMs,
            ),
            kotlin.io.path.createTempFile("presentation-distinct", ".part").toFile().apply { deleteOnExit() },
            1L,
        )
        val active = activeManagedDownloads(
            ProductionDownloadRootState(
                durableState = ManagedDownloadPersistentState(activeAttemptsById = mapOf(attempt.managedDownloadId to attempt)),
                songStates = mapOf(activeSong.id to ProductionDownloadState.Transferring(0.5)),
                initialized = true,
            ),
        )
        val completed = completedFor(completedSong, ManagedDownloadAvailability.Available, 72L)
        val completedTrack = requireNotNull(
            completedDownloadLocalTrack(completed) { key -> "content://${key.volumeName}/${key.mediaStoreId}" },
        )
        assertTrue(attempt.managedDownloadId != completed.managedDownloadId)
        assertEquals(activeSong.title, completedTrack.title)
        assertEquals(activeSong.artist, completedTrack.artist)

        val presentation = downloadSongsPresentation(active, listOf(completedTrack))

        assertEquals(listOf(attempt.managedDownloadId), presentation.activeDownloads.map(ActiveManagedDownload::managedDownloadId))
        assertEquals(listOf(completed.managedDownloadId), presentation.completedTracks.mapNotNull { it.managedDownloadId })
    }

    @Test
    fun activeRootAttemptIsExcludedFromLocalManagedMembershipBeforeDurableCompletion() {
        val candidate = songFor("active-excluded-local")
        val request = requestFor(candidate)
        val attempt = attemptFor(
            request,
            ManagedDownloadPresentationMetadata(candidate.title, candidate.artist, candidate.album, candidate.artworkUrl, candidate.durationMs),
            kotlin.io.path.createTempFile("active-excluded-local", ".part").toFile().apply { deleteOnExit() },
            1L,
        )
        val rootState = ProductionDownloadRootState(
            durableState = ManagedDownloadPersistentState(activeAttemptsById = mapOf(attempt.managedDownloadId to attempt)),
            songStates = mapOf(candidate.id to ProductionDownloadState.Transferring(0.4)),
            initialized = true,
        )
        val active = activeManagedDownloads(rootState)
        val completedTracks = rootState.durableState.completedById.values.mapNotNull { completed ->
            completedDownloadLocalTrack(completed) { key -> "content://${key.volumeName}/${key.mediaStoreId}" }
        }

        val local = derivedLocalTracks(externalTracks = emptyList(), managedDownloads = completedTracks)

        assertEquals(listOf(attempt.managedDownloadId), active.map(ActiveManagedDownload::managedDownloadId))
        assertTrue(completedTracks.isEmpty())
        assertTrue(local.none { it.id == candidate.id || (it as? com.wenking.samoyedmusic.feature.localmusic.DownloadedKugouTrack)?.managedDownloadId == attempt.managedDownloadId })
    }

    @Test
    fun durableCompletionEntersLocalExactlyOnceWithoutActiveCreatingSecondMembership() {
        val candidate = songFor("active-to-local-completed")
        val request = requestFor(candidate)
        val attempt = attemptFor(
            request,
            ManagedDownloadPresentationMetadata(candidate.title, candidate.artist, candidate.album, candidate.artworkUrl, candidate.durationMs),
            kotlin.io.path.createTempFile("active-to-local-completed", ".part").toFile().apply { deleteOnExit() },
            1L,
        )
        val activeRoot = ProductionDownloadRootState(
            durableState = ManagedDownloadPersistentState(activeAttemptsById = mapOf(attempt.managedDownloadId to attempt)),
            songStates = mapOf(candidate.id to ProductionDownloadState.Transferring(0.8)),
            initialized = true,
        )
        val active = activeManagedDownloads(activeRoot)
        val beforeCompletion = derivedLocalTracks(externalTracks = emptyList(), managedDownloads = emptyList())
        assertEquals(1, active.size)
        assertTrue(beforeCompletion.isEmpty())

        val completed = completedFor(candidate, ManagedDownloadAvailability.Available, 73L)
        val completedRoot = ProductionDownloadRootState(
            durableState = ManagedDownloadPersistentState(completedById = mapOf(completed.managedDownloadId to completed)),
            initialized = true,
        )
        val completedTracks = completedRoot.durableState.completedById.values.mapNotNull { durable ->
            completedDownloadLocalTrack(durable) { key -> "content://${key.volumeName}/${key.mediaStoreId}" }
        }
        val presentation = downloadSongsPresentation(activeDownloads = active, completedTracks = completedTracks)
        val local = derivedLocalTracks(externalTracks = emptyList(), managedDownloads = presentation.completedTracks)

        assertEquals(attempt.managedDownloadId, completed.managedDownloadId)
        assertTrue(presentation.activeDownloads.isEmpty())
        assertEquals(1, local.size)
        val managedLocal = local.filterIsInstance<com.wenking.samoyedmusic.feature.localmusic.DownloadedKugouTrack>()
        assertEquals(1, managedLocal.size)
        assertEquals(completed.managedDownloadId, managedLocal.single().managedDownloadId)
    }

    @Test
    fun batchAdmissionCountsOnlyActualCoordinatorAdmissions() = runBlocking {
        val songs = listOf(songFor("admitted"), songFor("existing"), songFor("rejected"))
        val repository = AtomicFileManagedDownloadRepository(MemoryStateFile())
        val scope = CoroutineScope(Job() + Dispatchers.Unconfined)
        val controller = controller(
            repository = repository,
            executor = FakeAttemptExecutor(),
            scope = scope,
            admitTransfer = { request, presentation, partial, now ->
                when (requireNotNull(request.songRef).nativeId) {
                    "admitted" -> ManagedDownloadAdmission.Admitted(
                        attemptFor(request, presentation, partial, now).also(repository::putAttempt),
                    )
                    "existing" -> ManagedDownloadAdmission.Existing(managedDownloadIdFor(request))
                    else -> error("controlled admission rejection")
                }
            },
        )
        controller.recoverStartup()

        val result = controller.admitDownloads(songs, AudioQuality.Standard)

        assertEquals(3, result.requestedCount)
        assertEquals(1, result.newlyAdmittedCount)
        assertEquals(1, result.alreadyManagedCount)
        assertEquals(1, result.admissionFailedCount)
        scope.cancel()
    }

    @Test
    fun batchDeleteRemainsDeletingUntilRealResultsAndReportsPartialFailure() = runBlocking {
        val firstSong = songFor("delete-success")
        val secondSong = songFor("delete-failure")
        val first = completedFor(firstSong, ManagedDownloadAvailability.Available, 21L)
        val second = completedFor(secondSong, ManagedDownloadAvailability.Available, 22L)
        val repository = AtomicFileManagedDownloadRepository(MemoryStateFile()).apply {
            putCompleted(first)
            putCompleted(second)
        }
        val allStarted = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        val started = linkedSetOf<String>()
        val scope = CoroutineScope(Job() + Dispatchers.Unconfined)
        val controller = controller(
            repository = repository,
            executor = FakeAttemptExecutor(),
            scope = scope,
            deleteDownload = { managedDownloadId ->
                synchronized(started) {
                    started += managedDownloadId
                    if (started.size == 2) allStarted.complete(Unit)
                }
                release.await()
                if (managedDownloadId == first.managedDownloadId) {
                    repository.removeCompleted(managedDownloadId)
                    ManagedDownloadDeleteResult.Deleted
                } else {
                    ManagedDownloadDeleteResult.Failed("provider denied delete")
                }
            },
        )

        val operation = async { controller.deleteDownloads(listOf(first.managedDownloadId, second.managedDownloadId)) }
        allStarted.await()

        assertFalse(operation.isCompleted)
        assertEquals(
            setOf(firstSong.id, secondSong.id),
            controller.state.songStates.filterValues { it is ProductionDownloadState.Deleting }.keys,
        )

        release.complete(Unit)
        val result = operation.await()

        assertEquals(2, result.requestedCount)
        assertEquals(1, result.deletedCount)
        assertEquals(1, result.failedCount)
        assertTrue(repository.getCompleted(first.managedDownloadId) == null)
        assertEquals(second, repository.getCompleted(second.managedDownloadId))
        assertTrue(controller.state.songStates.getValue(secondSong.id) is ProductionDownloadState.DeleteFailed)
        scope.cancel()
    }

    @Test
    fun pausedStartupRemainsPausedAndDoesNotAutomaticallyExecute() = runBlocking {
        val repository = repositoryWith(pausedAttempt())
        val executor = FakeAttemptExecutor()
        val scope = CoroutineScope(Job() + Dispatchers.Unconfined)
        val controller = controller(repository, executor, scope)

        controller.recoverStartup()

        assertEquals(0, executor.executeCount)
        assertEquals(ManagedDownloadAttemptPhase.Paused, repository.getAttempt(MANAGED_ID)?.phase)
        assertTrue(controller.state.songStates.values.single() is ProductionDownloadState.Paused)
        scope.cancel()
    }

    @Test
    fun explicitCancelOfPausedAttemptDeletesOnlyItsPartialAndRetiresDurableTask() = runBlocking {
        val attempt = pausedAttempt()
        val partial = File(attempt.partialPath)
        val repository = repositoryWith(attempt)
        val scope = CoroutineScope(Job() + Dispatchers.Unconfined)
        val controller = controller(repository, FakeAttemptExecutor(), scope)
        controller.recoverStartup()

        assertTrue(controller.cancel(attempt.managedDownloadId))

        assertFalse(partial.exists())
        assertTrue(repository.getAttempt(attempt.managedDownloadId) == null)
        assertTrue(controller.state.durableState.activeAttemptsById.isEmpty())
        scope.cancel()
    }

    @Test
    fun cancelDuringExplicitResumeAuthorizationRetiresTaskInsteadOfSettlingPaused() = runBlocking {
        val attempt = pausedAttempt()
        val partial = File(attempt.partialPath)
        val repository = repositoryWith(attempt)
        val authorizationEntered = CompletableDeferred<Unit>()
        val neverCompletes = CompletableDeferred<DownloadResumeRejection?>()
        val scope = CoroutineScope(Job() + Dispatchers.Unconfined)
        val controller = controller(
            repository = repository,
            executor = FakeAttemptExecutor(),
            scope = scope,
            authorizeExplicitResume = { _, _ ->
                authorizationEntered.complete(Unit)
                neverCompletes.await()
            },
        )
        controller.recoverStartup()

        assertTrue(controller.resume(attempt.managedDownloadId))
        authorizationEntered.await()
        assertTrue(controller.cancel(attempt.managedDownloadId))

        assertFalse(partial.exists())
        assertTrue(repository.getAttempt(attempt.managedDownloadId) == null)
        assertEquals(0, controller.activeJobCount)
        scope.cancel()
    }

    @Test
    fun explicitResumeUsesSameIdentityAndCheckpointAndReentersExecutor() = runBlocking {
        val attempt = pausedAttempt()
        val repository = repositoryWith(attempt)
        val executor = FakeAttemptExecutor(
            result = DownloadTransferAttemptResult.SourceFailure(DownloadSourceFailure.SourceMissing),
        )
        val scope = CoroutineScope(Job() + Dispatchers.Unconfined)
        val controller = controller(repository, executor, scope)
        controller.recoverStartup()

        assertTrue(controller.resume(MANAGED_ID))

        assertEquals(1, executor.executeCount)
        assertEquals(attempt.requestIdentity, executor.lastRequest)
        assertEquals(attempt.partialDescriptor, executor.lastRecordedPartial)
        assertEquals(ManagedDownloadAttemptPhase.FailedTransfer, repository.getAttempt(MANAGED_ID)?.phase)
        scope.cancel()
    }

    @Test
    fun navigationObserverDisposalDoesNotCancelRootOwnedActiveTransfer() = runBlocking {
        val repository = AtomicFileManagedDownloadRepository(MemoryStateFile())
        val gate = CompletableDeferred<Unit>()
        val started = CompletableDeferred<Unit>()
        val executor = FakeAttemptExecutor(block = {
            started.complete(Unit)
            gate.await()
            DownloadTransferAttemptResult.SourceFailure(DownloadSourceFailure.SourceMissing)
        })
        val scope = CoroutineScope(Job() + Dispatchers.Unconfined)
        val controller = controller(repository, executor, scope)
        controller.recoverStartup()

        assertTrue(controller.admit(song(), AudioQuality.Standard))
        started.await()
        val disposableProjection = controller.state
        assertTrue(disposableProjection.songStates.isNotEmpty())
        assertFalse(disposableProjection.songStates.values.any { it is ProductionDownloadState.Completed })

        assertEquals(1, controller.activeJobCount)
        assertFalse(executor.cancelCalled)
        gate.complete(Unit)
        scope.cancel()
    }

    @Test
    fun repeatedResumeDoesNotCreateDuplicateJobsForCanonicalIdentity() = runBlocking {
        val repository = repositoryWith(pausedAttempt())
        val gate = CompletableDeferred<Unit>()
        val started = CompletableDeferred<Unit>()
        val executor = FakeAttemptExecutor(block = {
            started.complete(Unit)
            gate.await()
            DownloadTransferAttemptResult.SourceFailure(DownloadSourceFailure.SourceMissing)
        })
        val scope = CoroutineScope(Job() + Dispatchers.Unconfined)
        val controller = controller(repository, executor, scope)
        controller.recoverStartup()

        assertTrue(controller.resume(MANAGED_ID))
        started.await()
        assertFalse(controller.resume(MANAGED_ID))

        assertEquals(1, executor.executeCount)
        assertEquals(1, controller.activeJobCount)
        gate.complete(Unit)
        scope.cancel()
    }

    @Test
    fun missingManagedDownloadReturnsToExplicitDownloadAcrossSharedActionPolicy() {
        val candidate = songFor("external-missing-action")
        val completed = completedFor(candidate, ManagedDownloadAvailability.Missing, 901L)
        val rootState = ProductionDownloadRootState(
            durableState = ManagedDownloadPersistentState(
                completedById = mapOf(completed.managedDownloadId to completed),
            ),
            songStates = mapOf(candidate.id to ProductionDownloadState.Missing(completed)),
            initialized = true,
        )

        val resolvedState = resolveSongDownloadState(candidate, rootState) { projected, _ ->
            when (projected) {
                is ProductionDownloadState.Missing -> SongDownloadState.Missing {}
                else -> SongDownloadState.Unsupported
            }
        }
        val baseRequest = remoteSongActionRequest(candidate, SongActionContext.Search)
        val request = baseRequest.copy(
            capabilities = baseRequest.capabilities.copy(downloadState = resolvedState),
        )

        assertSame(SongDownloadState.Available, resolvedState)
        assertTrue(songActionsFor(request, isFavorite = false).any { it.id == SongActionId.Download })
        assertFalse(songActionsFor(request, isFavorite = false).any { it.id == SongActionId.DeleteDownload })
        assertTrue(playerMoreActionsFor(request).any { it.id == SongActionId.Download })
        assertFalse(playerMoreActionsFor(request).any { it.id == SongActionId.DeleteDownload })
    }

    @Test
    fun foregroundReconciliationPublishesExternalDeletionAsMissingWithoutRestart() = runBlocking {
        val repository = AtomicFileManagedDownloadRepository(MemoryStateFile()).apply {
            putCompleted(completed())
        }
        val gateway = NoOpMediaStoreGateway().apply {
            inspection = MediaStoreAssetInspection.Present(8L, false)
        }
        val scope = CoroutineScope(Job() + Dispatchers.Unconfined)
        val controller = controller(repository, FakeAttemptExecutor(), scope, gateway)
        controller.recoverStartup()

        assertEquals(ManagedDownloadAvailability.Available, repository.getCompleted(MANAGED_ID)?.availability)
        assertTrue(controller.state.songStates.getValue(songRef().canonicalId()) is ProductionDownloadState.Completed)

        gateway.inspection = MediaStoreAssetInspection.Missing
        controller.reconcileLiveAssets()

        assertEquals(ManagedDownloadAvailability.Missing, repository.getCompleted(MANAGED_ID)?.availability)
        assertTrue(controller.state.songStates.getValue(songRef().canonicalId()) is ProductionDownloadState.Missing)
        assertEquals(0, controller.activeJobCount)
        assertTrue(repository.loadState().activeAttemptsById.isEmpty())
        val completedTracks = controller.state.durableState.completedById.values.mapNotNull { durable ->
            completedDownloadLocalTrack(durable) { key -> "content://${key.volumeName}/${key.mediaStoreId}" }
        }
        assertTrue(completedTracks.isEmpty())
        assertTrue(derivedLocalTracks(externalTracks = emptyList(), managedDownloads = completedTracks).isEmpty())
        scope.cancel()
    }

    @Test
    fun playbackPreparationOnExternallyMissingManagedAssetReconcilesAndRejectsPlayback() = runBlocking {
        val repository = AtomicFileManagedDownloadRepository(MemoryStateFile()).apply {
            putCompleted(completed())
        }
        val gateway = NoOpMediaStoreGateway().apply {
            inspection = MediaStoreAssetInspection.Present(8L, false)
        }
        val scope = CoroutineScope(Job() + Dispatchers.Unconfined)
        val controller = controller(repository, FakeAttemptExecutor(), scope, gateway)
        controller.recoverStartup()
        val staleEntry = PlaybackQueueEntry(
            song = song(),
            source = PlaybackQueueSource.ManagedDownload,
            sourceContext = PlaybackSourceContext.LocalMediaLocation("content://external_primary/991"),
        )

        gateway.inspection = MediaStoreAssetInspection.Missing
        val preparation = controller.prepareLocalPlayback(listOf(staleEntry), 0)

        assertSame(ManagedLocalPlaybackPreparation.MissingSelectedAsset, preparation)
        assertEquals(ManagedDownloadAvailability.Missing, repository.getCompleted(MANAGED_ID)?.availability)
        assertTrue(controller.state.songStates.getValue(songRef().canonicalId()) is ProductionDownloadState.Missing)
        scope.cancel()
    }

    @Test
    fun structuralAdmissionDoesNotTreatPlaybackAccessAsDownloadAccess() {
        val free = song(playbackAccess = PlaybackAccess.Free)
        val vipPlayback = song(playbackAccess = PlaybackAccess.VipRequired)

        assertEquals(downloadRequestFor(free, AudioQuality.Standard), downloadRequestFor(vipPlayback, AudioQuality.Standard))
        assertTrue(downloadRequestFor(free, AudioQuality.Standard) != null)
    }

    @Test
    fun failedPhysicalDeleteRetainsDurableTruthAndAllowsExplicitRetry() {
        val repository = AtomicFileManagedDownloadRepository(MemoryStateFile()).apply {
            putCompleted(completed())
        }
        val gateway = NoOpMediaStoreGateway().apply {
            deleteResult = MediaStoreDeleteResult.Failure("provider denied delete")
            inspection = MediaStoreAssetInspection.Present(8L, false)
        }
        val scope = CoroutineScope(Job() + Dispatchers.Unconfined)
        val controller = controller(repository, FakeAttemptExecutor(), scope, gateway)
        controller.retryRecovery()

        assertTrue(controller.delete(MANAGED_ID))

        assertTrue(repository.getCompleted(MANAGED_ID) != null)
        assertTrue(controller.state.songStates.getValue(songRef().canonicalId()) is ProductionDownloadState.DeleteFailed)

        gateway.deleteResult = MediaStoreDeleteResult.Missing
        assertTrue(controller.delete(MANAGED_ID))
        assertTrue(repository.getCompleted(MANAGED_ID) == null)
        scope.cancel()
    }

    private fun controller(
        repository: AtomicFileManagedDownloadRepository,
        executor: DownloadAttemptExecutor,
        scope: CoroutineScope,
        gateway: ManagedDownloadMediaStoreGateway = NoOpMediaStoreGateway(),
        onStateChanged: (ProductionDownloadRootState) -> Unit = {},
        admitTransfer: suspend (
            DownloadRequestIdentity,
            ManagedDownloadPresentationMetadata,
            File,
            Long,
        ) -> ManagedDownloadAdmission = { request, presentation, partial, now ->
            ManagedDownloadCoordinator(repository, gateway).admitTransfer(request, presentation, partial, now)
        },
        deleteDownload: suspend (String) -> ManagedDownloadDeleteResult = { managedDownloadId ->
            ManagedDownloadCoordinator(repository, gateway).deleteDownload(managedDownloadId)
        },
        authorizeExplicitResume: suspend (ManagedDownloadAttempt, File) -> DownloadResumeRejection? = { _, _ -> null },
    ): ProductionDownloadRootController {
        val coordinator = ManagedDownloadCoordinator(repository, gateway)
        return ProductionDownloadRootController(
            repository = repository,
            coordinator = coordinator,
            executor = executor,
            scope = scope,
            partialFileFor = { request ->
                kotlin.io.path.createTempFile("root-${request.providerContentKey}", ".part").toFile().apply { deleteOnExit() }
            },
            now = { 10L },
            onStateChanged = onStateChanged,
            admitTransfer = admitTransfer,
            deleteDownload = deleteDownload,
            authorizeExplicitResume = authorizeExplicitResume,
        )
    }

    private fun songFor(contentId: String, playbackAccess: PlaybackAccess = PlaybackAccess.Free) = Song(
        id = songRefFor(contentId).canonicalId(),
        hash = "hash-$contentId",
        title = "Song $contentId",
        artist = "Artist",
        album = "Album",
        artworkUrl = null,
        durationMs = 180_000L,
        quality = AudioQuality.Standard,
        playbackAccess = playbackAccess,
    )

    private fun songRefFor(contentId: String) =
        RemoteCatalogRef(RemoteCatalogProvider.Kugou, RemoteCatalogEntityKind.Song, contentId)

    private fun requestFor(song: Song) = DownloadRequestIdentity(
        songRef = requireNotNull(RemoteCatalogRef.parseCanonicalId(song.id)),
        requestedQuality = song.quality,
        providerContentKey = requireNotNull(song.hash),
    )

    private fun transferState(
        song: Song,
        bytes: Long,
        expected: Long?,
        phase: DownloadTransferPhase = DownloadTransferPhase.Downloading,
    ): DownloadTransferState {
        val request = requestFor(song)
        return DownloadTransferState(
            requestIdentity = request,
            phase = phase,
            bytesTransferred = bytes,
            expectedBytes = expected,
            partial = bytes.takeIf { it > 0L }?.let { stored ->
                DownloadPartialDescriptor(
                    requestIdentity = request,
                    providerRenditionHash = requireNotNull(song.hash),
                    requestedQuality = song.quality,
                    resolvedQuality = song.quality,
                    containerFamily = DownloadContainerFamily.Mp3,
                    extension = "mp3",
                    expectedFileSize = expected,
                    bytesStored = stored,
                )
            },
        )
    }

    private fun attemptFor(
        request: DownloadRequestIdentity,
        presentation: ManagedDownloadPresentationMetadata,
        partial: File,
        now: Long,
    ) = ManagedDownloadAttempt(
        managedDownloadId = managedDownloadIdFor(request),
        requestIdentity = request,
        presentation = presentation,
        partialPath = partial.absolutePath,
        phase = ManagedDownloadAttemptPhase.TransferInProgress,
        updatedAtEpochMillis = now,
    )

    private fun completedFor(
        song: Song,
        availability: ManagedDownloadAvailability,
        mediaStoreId: Long,
    ): CompletedDownload {
        val request = requestFor(song)
        return CompletedDownload(
            managedDownloadId = managedDownloadIdFor(request),
            requestIdentity = request,
            songRef = request.songRef,
            requestedQuality = request.requestedQuality,
            resolvedQuality = request.requestedQuality,
            providerRenditionHash = requireNotNull(song.hash),
            containerFamily = DownloadContainerFamily.Mp3,
            extension = "mp3",
            mimeType = "audio/mpeg",
            mediaStoreAssetKey = MediaStoreAssetKey("external_primary", mediaStoreId),
            byteSize = 8L,
            completedAtEpochMillis = 2L,
            presentation = ManagedDownloadPresentationMetadata(song.title, song.artist, song.album, song.artworkUrl, song.durationMs),
            availability = availability,
        )
    }

    private fun repositoryWith(attempt: ManagedDownloadAttempt): AtomicFileManagedDownloadRepository =
        AtomicFileManagedDownloadRepository(MemoryStateFile()).also { it.putAttempt(attempt) }

    private fun pausedAttempt(): ManagedDownloadAttempt {
        val request = request()
        return ManagedDownloadAttempt(
            managedDownloadId = MANAGED_ID,
            requestIdentity = request,
            presentation = presentation(),
            partialPath = kotlin.io.path.createTempFile("paused-root", ".part").toFile().apply {
                writeBytes(ByteArray(4))
                deleteOnExit()
            }.absolutePath,
            phase = ManagedDownloadAttemptPhase.Paused,
            resolvedQuality = AudioQuality.Standard,
            providerRenditionHash = HASH,
            containerFamily = DownloadContainerFamily.Mp3,
            extension = "mp3",
            expectedFileSize = 8L,
            partialDescriptor = DownloadPartialDescriptor(
                requestIdentity = request,
                providerRenditionHash = HASH,
                requestedQuality = AudioQuality.Standard,
                resolvedQuality = AudioQuality.Standard,
                containerFamily = DownloadContainerFamily.Mp3,
                extension = "mp3",
                expectedFileSize = 8L,
                bytesStored = 4L,
            ),
            updatedAtEpochMillis = 1L,
        )
    }

    private fun completed() = CompletedDownload(
        managedDownloadId = MANAGED_ID,
        requestIdentity = request(),
        songRef = songRef(),
        requestedQuality = AudioQuality.Standard,
        resolvedQuality = AudioQuality.Standard,
        providerRenditionHash = HASH,
        containerFamily = DownloadContainerFamily.Mp3,
        extension = "mp3",
        mimeType = "audio/mpeg",
        mediaStoreAssetKey = MediaStoreAssetKey("external_primary", 91L),
        byteSize = 8L,
        completedAtEpochMillis = 2L,
        presentation = presentation(),
        availability = ManagedDownloadAvailability.Available,
    )

    private fun song(playbackAccess: PlaybackAccess = PlaybackAccess.Free) = Song(
        id = songRef().canonicalId(),
        hash = HASH,
        title = "Song",
        artist = "Artist",
        album = "Album",
        artworkUrl = null,
        durationMs = 180_000L,
        quality = AudioQuality.Standard,
        playbackAccess = playbackAccess,
    )

    private fun request() = DownloadRequestIdentity(songRef(), AudioQuality.Standard, HASH)
    private fun songRef() = RemoteCatalogRef(RemoteCatalogProvider.Kugou, RemoteCatalogEntityKind.Song, "855700298")
    private fun presentation() = ManagedDownloadPresentationMetadata("Song", "Artist", "Album", null, 180_000L)

    private class FakeAttemptExecutor(
        private val result: DownloadTransferAttemptResult = DownloadTransferAttemptResult.SourceFailure(
            DownloadSourceFailure.SourceMissing,
        ),
        private val block: (suspend () -> DownloadTransferAttemptResult)? = null,
    ) : DownloadAttemptExecutor {
        var executeCount = 0
        var lastRequest: DownloadRequestIdentity? = null
        var lastRecordedPartial: DownloadPartialDescriptor? = null
        var cancelCalled = false

        override suspend fun execute(
            request: DownloadRequestIdentity,
            partialFile: File,
            recordedPartial: DownloadPartialDescriptor?,
            onProgress: (DownloadTransferState) -> Unit,
        ): DownloadTransferAttemptResult {
            executeCount += 1
            lastRequest = request
            lastRecordedPartial = recordedPartial
            return block?.invoke() ?: result
        }

        override fun pause(request: DownloadRequestIdentity, partialFile: File): Boolean = true

        override fun cancel(request: DownloadRequestIdentity, partialFile: File): Boolean {
            cancelCalled = true
            return true
        }
    }

    private class ControlledProgressAttemptExecutor : DownloadAttemptExecutor {
        val started = CompletableDeferred<Unit>()
        private val result = CompletableDeferred<DownloadTransferAttemptResult>()
        private lateinit var progressCallback: (DownloadTransferState) -> Unit
        private lateinit var partialFile: File

        override suspend fun execute(
            request: DownloadRequestIdentity,
            partialFile: File,
            recordedPartial: DownloadPartialDescriptor?,
            onProgress: (DownloadTransferState) -> Unit,
        ): DownloadTransferAttemptResult {
            this.partialFile = partialFile
            progressCallback = onProgress
            started.complete(Unit)
            return result.await()
        }

        fun emitProgress(state: DownloadTransferState) {
            progressCallback(state)
        }

        fun complete(attemptResult: DownloadTransferAttemptResult) {
            val terminalState = (attemptResult as? DownloadTransferAttemptResult.Transfer)?.result?.state
            terminalState?.bytesTransferred?.takeIf { it > 0L }?.let { bytes ->
                partialFile.writeBytes(ByteArray(bytes.toInt()))
            }
            result.complete(attemptResult)
        }

        override fun pause(request: DownloadRequestIdentity, partialFile: File): Boolean = true
        override fun cancel(request: DownloadRequestIdentity, partialFile: File): Boolean = true
    }

    private class MemoryStateFile : ManagedDownloadStateFile {
        private var payload: String? = null
        override fun read(): String? = payload
        override fun write(payload: String) {
            this.payload = payload
        }
    }

    private class NoOpMediaStoreGateway : ManagedDownloadMediaStoreGateway {
        var deleteResult: MediaStoreDeleteResult = MediaStoreDeleteResult.Missing
        var inspection: MediaStoreAssetInspection = MediaStoreAssetInspection.Missing
        override fun insertPending(request: ManagedDownloadPublicationRequest): MediaStorePublicationTicket =
            error("unexpected publication")

        override fun copyFromPrivateFile(ticket: MediaStorePublicationTicket, privatePartial: File): Long =
            error("unexpected publication")

        override fun finalize(ticket: MediaStorePublicationTicket): Int = error("unexpected publication")
        override fun inspect(assetKey: MediaStoreAssetKey): MediaStoreAssetInspection = inspection
        override fun delete(assetKey: MediaStoreAssetKey): MediaStoreDeleteResult = deleteResult
        override fun cleanupOwnedPendingOrphans(knownTickets: Set<MediaStoreAssetKey>): Int = 0
    }

    private class SuccessfulMediaStoreGateway : ManagedDownloadMediaStoreGateway {
        private val assetKey = MediaStoreAssetKey("external_primary", 991L)
        private var copiedBytes: Long = 0L
        private var finalized: Boolean = false

        override fun insertPending(request: ManagedDownloadPublicationRequest): MediaStorePublicationTicket =
            MediaStorePublicationTicket(assetKey)

        override fun copyFromPrivateFile(ticket: MediaStorePublicationTicket, privatePartial: File): Long =
            privatePartial.length().also { copiedBytes = it }

        override fun finalize(ticket: MediaStorePublicationTicket): Int {
            finalized = true
            return 1
        }

        override fun inspect(assetKey: MediaStoreAssetKey): MediaStoreAssetInspection =
            if (finalized) MediaStoreAssetInspection.Present(copiedBytes, isPending = false)
            else MediaStoreAssetInspection.Present(copiedBytes, isPending = true)

        override fun delete(assetKey: MediaStoreAssetKey): MediaStoreDeleteResult = MediaStoreDeleteResult.Deleted
        override fun cleanupOwnedPendingOrphans(knownTickets: Set<MediaStoreAssetKey>): Int = 0
    }

    private companion object {
        const val HASH = "0123456789abcdef0123456789abcdef"
        val MANAGED_ID: String get() = managedDownloadIdFor(
            DownloadRequestIdentity(
                RemoteCatalogRef(RemoteCatalogProvider.Kugou, RemoteCatalogEntityKind.Song, "855700298"),
                AudioQuality.Standard,
                HASH,
            ),
        )
    }
}
