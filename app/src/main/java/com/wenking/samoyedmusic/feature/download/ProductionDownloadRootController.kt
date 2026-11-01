package com.wenking.samoyedmusic.feature.download

import com.wenking.samoyedmusic.core.model.AudioQuality
import com.wenking.samoyedmusic.core.model.RemoteCatalogEntityKind
import com.wenking.samoyedmusic.core.model.RemoteCatalogProvider
import com.wenking.samoyedmusic.core.model.RemoteCatalogRef
import com.wenking.samoyedmusic.core.model.Song
import com.wenking.samoyedmusic.core.remote.KugouBackend
import com.wenking.samoyedmusic.core.remote.KugouBackendProvenance
import com.wenking.samoyedmusic.diagnostics.LiteCdCampaignDiagnostics
import com.wenking.samoyedmusic.feature.download.data.persistence.ManagedDownloadRepository
import com.wenking.samoyedmusic.feature.songaction.isDownloadStructurallyRequestable
import com.wenking.samoyedmusic.playback.PlaybackQueueEntry
import com.wenking.samoyedmusic.playback.PlaybackQueueSource
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext

sealed interface ProductionDownloadState {
    data object Starting : ProductionDownloadState
    data class Transferring(val progressFraction: Double?) : ProductionDownloadState
    data class Paused(val progressFraction: Double?) : ProductionDownloadState
    data class Resuming(val progressFraction: Double?) : ProductionDownloadState
    data object Publishing : ProductionDownloadState
    data class Completed(val download: CompletedDownload) : ProductionDownloadState
    data class FailedTransfer(val detail: String?) : ProductionDownloadState
    data class FailedPublication(val detail: String?) : ProductionDownloadState
    data class Unverified(val download: CompletedDownload) : ProductionDownloadState
    data class Missing(val download: CompletedDownload) : ProductionDownloadState
    data object Deleting : ProductionDownloadState
    data class DeleteFailed(val detail: String?) : ProductionDownloadState
}

data class ProductionDownloadRootState(
    val durableState: ManagedDownloadPersistentState = ManagedDownloadPersistentState(),
    val songStates: Map<String, ProductionDownloadState> = emptyMap(),
    val initialized: Boolean = false,
    val qualifiedStates: Map<String, ProductionDownloadState> = emptyMap(),
)

internal fun ProductionDownloadRootState.projectedStateFor(
    request: DownloadRequestIdentity,
): ProductionDownloadState? {
    qualifiedStates[request.stableId]?.let { return it }
    val exactDurableIdentity =
        durableState.activeAttemptsById[request.stableId]?.requestIdentity == request ||
            durableState.completedById[request.stableId]?.requestIdentity == request
    return songStates[request.sourceKey].takeIf { exactDurableIdentity }
}

sealed interface ManagedLocalPlaybackPreparation {
    data class Ready(
        val entries: List<PlaybackQueueEntry>,
        val startIndex: Int,
    ) : ManagedLocalPlaybackPreparation

    data object MissingSelectedAsset : ManagedLocalPlaybackPreparation
}

internal interface DownloadAttemptExecutor {
    suspend fun execute(
        request: DownloadRequestIdentity,
        partialFile: File,
        recordedPartial: DownloadPartialDescriptor?,
        onProgress: (DownloadTransferState) -> Unit,
    ): DownloadTransferAttemptResult

    fun pause(request: DownloadRequestIdentity, partialFile: File): Boolean
    fun cancel(request: DownloadRequestIdentity, partialFile: File): Boolean
}

internal class RuntimeDownloadAttemptExecutor(
    private val runtime: DownloadTransferRuntime,
) : DownloadAttemptExecutor {
    override suspend fun execute(
        request: DownloadRequestIdentity,
        partialFile: File,
        recordedPartial: DownloadPartialDescriptor?,
        onProgress: (DownloadTransferState) -> Unit,
    ): DownloadTransferAttemptResult = runtime.executeAttempt(
        request = request,
        partialFile = partialFile,
        recordedPartial = recordedPartial,
        onProgress = onProgress,
    )

    override fun pause(request: DownloadRequestIdentity, partialFile: File): Boolean =
        runtime.pause(request, partialFile)

    override fun cancel(request: DownloadRequestIdentity, partialFile: File): Boolean =
        runtime.cancel(request, partialFile)
}

fun downloadRequestFor(
    song: Song,
    quality: AudioQuality,
    backendProvenance: KugouBackendProvenance = KugouBackendProvenance.Known(KugouBackend.STANDARD),
): DownloadRequestIdentity? {
    if (!isDownloadStructurallyRequestable(song, quality)) return null
    val songRef = RemoteCatalogRef.parseCanonicalId(song.id)
        ?.takeIf { ref ->
            ref.provider == RemoteCatalogProvider.Kugou && ref.entityKind == RemoteCatalogEntityKind.Song
        }
        ?: return null
    val providerContentKey = song.hash?.trim()?.takeIf(String::isNotEmpty) ?: return null
    return DownloadRequestIdentity(songRef, quality, providerContentKey, backendProvenance = backendProvenance)
}

internal class ProductionDownloadRootController(
    private val repository: ManagedDownloadRepository,
    val coordinator: ManagedDownloadCoordinator,
    private val executor: DownloadAttemptExecutor,
    private val scope: CoroutineScope,
    private val partialFileFor: (DownloadRequestIdentity) -> File,
    private val now: () -> Long,
    private val onStateChanged: (ProductionDownloadRootState) -> Unit = {},
    private val admitTransfer: suspend (
        DownloadRequestIdentity,
        ManagedDownloadPresentationMetadata,
        File,
        Long,
    ) -> ManagedDownloadAdmission = { request, presentation, partial, timestamp ->
        coordinator.admitTransfer(request, presentation, partial, timestamp)
    },
    private val deleteDownload: suspend (String) -> ManagedDownloadDeleteResult = coordinator::deleteDownload,
    private val deleteSelectedDownload: suspend (CompletedDownload) -> ManagedDownloadDeleteResult =
        coordinator::deleteDownloadIfCurrent,
    private val authorizeExplicitResume: suspend (ManagedDownloadAttempt, File) -> DownloadResumeRejection? =
        { _, _ -> null },
    private val reauthorizeFailedPublication: suspend (ManagedDownloadAttempt) -> DownloadSourceResult? =
        { null },
    private val currentStandardAuthority: (() -> VipPreparationAuthority?)? = null,
) {
    private val activeJobs = ConcurrentHashMap<String, Job>()
    private val authorizingJobs = ConcurrentHashMap<String, Job>()
    private val authorizationStopCommands = ConcurrentHashMap<String, DownloadTransferCommand>()
    private val transientStates = ConcurrentHashMap<String, ProductionDownloadState>()

    @Volatile
    var state: ProductionDownloadRootState = ProductionDownloadRootState()
        private set

    val activeJobCount: Int get() = activeJobs.size

    suspend fun recoverStartup() {
        refresh(initialized = false)
        coordinator.recoverAll(now()) { attempt ->
            if (attempt.requestIdentity.nativeCloud == null) {
                null
            } else {
                (reauthorizeFailedPublication(attempt) as? DownloadSourceResult.Success)?.descriptor
            }
        }
        refresh(initialized = true)
        coordinator.loadState().activeAttemptsById.values
            .filter { it.phase == ManagedDownloadAttemptPhase.TransferInProgress }
            .forEach { launchAttempt(it.managedDownloadId, explicit = false) }
    }

    suspend fun reconcileLiveAssets() {
        if (!state.initialized) return
        coordinator.reconcileCompleted()
        refresh(initialized = true)
    }

    suspend fun prepareLocalPlayback(
        entries: List<PlaybackQueueEntry>,
        startIndex: Int,
    ): ManagedLocalPlaybackPreparation {
        if (entries.isEmpty()) return ManagedLocalPlaybackPreparation.Ready(emptyList(), 0)
        reconcileLiveAssets()
        val boundedIndex = startIndex.coerceIn(entries.indices)
        val selected = entries[boundedIndex]
        fun isMissingManaged(entry: PlaybackQueueEntry): Boolean {
            if (entry.source != PlaybackQueueSource.ManagedDownload) return false
            val selectedLocation = (entry.sourceContext as? com.wenking.samoyedmusic.playback.PlaybackSourceContext.LocalMediaLocation)?.location
                ?: return true
            val matching = state.durableState.completedById.values.filter {
                "content://media/${it.mediaStoreAssetKey.volumeName}/audio/media/${it.mediaStoreAssetKey.mediaStoreId}" == selectedLocation
            }
            return matching.none { it.availability != ManagedDownloadAvailability.Missing }
        }

        if (isMissingManaged(selected)) return ManagedLocalPlaybackPreparation.MissingSelectedAsset
        val retained = entries.filterNot(::isMissingManaged)
        val adjustedIndex = retained.indexOfFirst { it.occurrenceId == selected.occurrenceId }
        if (adjustedIndex < 0) return ManagedLocalPlaybackPreparation.MissingSelectedAsset
        return ManagedLocalPlaybackPreparation.Ready(retained, adjustedIndex)
    }

    fun admit(
        song: Song,
        quality: AudioQuality,
        backendProvenance: KugouBackendProvenance = KugouBackendProvenance.Known(KugouBackend.STANDARD),
    ): Boolean {
        if (!state.initialized) return false
        val request = downloadRequestFor(song, quality, backendProvenance) ?: return false
        markStarting(request)
        scope.launch { admitPreparedAndAwait(song.presentation(), request) }
        return true
    }

    suspend fun admitAndAwait(
        song: Song,
        quality: AudioQuality,
        backendProvenance: KugouBackendProvenance = KugouBackendProvenance.Known(KugouBackend.STANDARD),
    ): ManagedDownloadAdmissionOutcome {
        if (!state.initialized) return ManagedDownloadAdmissionOutcome.NotReady
        val request = downloadRequestFor(song, quality, backendProvenance)
            ?: return ManagedDownloadAdmissionOutcome.NotRequestable
        markStarting(request)
        return admitPreparedAndAwait(song.presentation(), request)
    }

    suspend fun admitDownloads(
        songs: Collection<Song>,
        quality: AudioQuality? = null,
        backendProvenance: KugouBackendProvenance = KugouBackendProvenance.Known(KugouBackend.STANDARD),
    ): ManagedDownloadBatchResult = coroutineScope {
        val selected = songs.distinctBy(Song::id)
        if (!state.initialized) return@coroutineScope notReadyBatchResult(selected.size)
        val requestedQuality = quality ?: return@coroutineScope ManagedDownloadBatchResult(
            requestedCount = selected.size,
            newlyAdmittedCount = 0,
            alreadyDownloadedCount = 0,
            alreadyManagedCount = 0,
            notRequestableCount = selected.size,
            admissionFailedCount = 0,
        )
        val outcomes = selected.map { song ->
            async { admitAndAwait(song, requestedQuality, backendProvenance) }
        }.awaitAll()
        ManagedDownloadBatchResult(
            requestedCount = selected.size,
            newlyAdmittedCount = outcomes.count { it is ManagedDownloadAdmissionOutcome.Admitted },
            alreadyDownloadedCount = outcomes.count { it is ManagedDownloadAdmissionOutcome.AlreadyDownloaded },
            alreadyManagedCount = outcomes.count { it is ManagedDownloadAdmissionOutcome.AlreadyManaged },
            notRequestableCount = outcomes.count { it is ManagedDownloadAdmissionOutcome.NotRequestable },
            admissionFailedCount = outcomes.count { it is ManagedDownloadAdmissionOutcome.Failed },
            notReadyCount = outcomes.count { it is ManagedDownloadAdmissionOutcome.NotReady },
        )
    }

    suspend fun confirmDownloads(
        plan: ManagedDownloadPlan,
        quality: AudioQuality,
    ): ManagedDownloadBatchResult {
        if (!state.initialized || !plan.isRootReady) return notReadyBatchResult(plan.selectedCount)
        val result = admitDownloads(plan.eligibleMissingSongs, quality)
        val durablyDownloadedIds = plan.alreadyDownloadedSongs.mapTo(hashSetOf(), Song::id)
        val alreadyManagedOnlyCount = buildList {
            addAll(plan.activeSongs)
            addAll(plan.pausedSongs)
            addAll(plan.failedSongs)
            addAll(plan.unverifiedSongs)
        }.distinctBy(Song::id).count { it.id !in durablyDownloadedIds }
        return result.copy(
            requestedCount = plan.selectedCount,
            alreadyDownloadedCount = plan.alreadyDownloadedCount + result.alreadyDownloadedCount,
            alreadyManagedCount = alreadyManagedOnlyCount + result.alreadyManagedCount,
            notRequestableCount = plan.unavailableCount + result.notRequestableCount,
        )
    }

    fun resume(managedDownloadId: String): Boolean {
        val attempt = repository.getAttempt(managedDownloadId) ?: return false
        if (attempt.phase !in setOf(ManagedDownloadAttemptPhase.Paused, ManagedDownloadAttemptPhase.FailedTransfer)) {
            return false
        }
        return launchAttempt(managedDownloadId, explicit = true)
    }

    fun pause(managedDownloadId: String): Boolean {
        val attempt = repository.getAttempt(managedDownloadId) ?: return false
        if (attempt.phase != ManagedDownloadAttemptPhase.TransferInProgress) return false
        authorizingJobs[managedDownloadId]?.let {
            authorizationStopCommands.putIfAbsent(managedDownloadId, DownloadTransferCommand.Pause)
            it.cancel()
            return true
        }
        return executor.pause(attempt.requestIdentity, File(attempt.partialPath))
    }

    fun pauseIfCurrent(expected: ManagedDownloadAttempt, isAuthorized: () -> Boolean): Boolean {
        if (!isAuthorized()) return false
        val current = repository.getAttempt(expected.managedDownloadId) ?: return false
        if (current != expected || current.phase != ManagedDownloadAttemptPhase.TransferInProgress || !isAuthorized()) return false
        authorizingJobs[expected.managedDownloadId]?.let {
            authorizationStopCommands.putIfAbsent(expected.managedDownloadId, DownloadTransferCommand.Pause)
            it.cancel()
            return true
        }
        return executor.pause(expected.requestIdentity, File(expected.partialPath))
    }

    fun resumeIfCurrent(expected: ManagedDownloadAttempt, isAuthorized: () -> Boolean): Boolean {
        if (!isAuthorized()) return false
        val current = repository.getAttempt(expected.managedDownloadId) ?: return false
        if (current != expected || current.phase !in setOf(ManagedDownloadAttemptPhase.Paused, ManagedDownloadAttemptPhase.FailedTransfer)) return false
        return launchAttempt(
            managedDownloadId = expected.managedDownloadId,
            explicit = true,
            expectedAttempt = expected,
            explicitAuthorization = isAuthorized,
        )
    }

    fun cancel(managedDownloadId: String): Boolean {
        val attempt = repository.getAttempt(managedDownloadId) ?: return false
        authorizingJobs[managedDownloadId]?.let {
            authorizationStopCommands[managedDownloadId] = DownloadTransferCommand.Cancel
            it.cancel()
            return true
        }
        if (activeJobs.containsKey(managedDownloadId) &&
            executor.cancel(attempt.requestIdentity, File(attempt.partialPath))
        ) return true
        // Paused/failed/authorization-not-yet-entered attempts have no registered response to
        // interrupt. Claim their controller job (if any), then retire the exact durable attempt.
        activeJobs[managedDownloadId]?.cancel()
        scope.launch {
            coordinator.cancelTransferAttempt(managedDownloadId, File(attempt.partialPath))
            refresh(initialized = state.initialized)
        }
        return true
    }

    fun deleteSelected(expected: CompletedDownload, isAuthorized: (() -> Boolean)? = null): Boolean {
        val id = expected.managedDownloadId
        if (isAuthorized?.invoke() == false) return false
        if (repository.getCompleted(id) != expected) return false
        val existing = transientStates[id]
        if (existing != null && existing !is ProductionDownloadState.DeleteFailed) return false
        markDeleting(id)
        scope.launch {
            if (repository.getCompleted(id) == expected) {
                deletePreparedAndAwait(id, expected, isAuthorized)
            } else {
                transientStates.remove(id)
                refresh(initialized = state.initialized)
            }
        }
        return true
    }

    fun delete(managedDownloadId: String): Boolean {
        if (repository.getCompleted(managedDownloadId) == null) return false
        val existing = transientStates[managedDownloadId]
        if (existing != null && existing !is ProductionDownloadState.DeleteFailed) return false
        markDeleting(managedDownloadId)
        scope.launch { deletePreparedAndAwait(managedDownloadId) }
        return true
    }

    suspend fun deleteAndAwait(managedDownloadId: String): ManagedDownloadDeleteResult {
        if (repository.getCompleted(managedDownloadId) == null) return ManagedDownloadDeleteResult.NotFound
        val existing = transientStates[managedDownloadId]
        if (existing != null && existing !is ProductionDownloadState.DeleteFailed) {
            return ManagedDownloadDeleteResult.Failed("Managed download deletion is already in progress.")
        }
        markDeleting(managedDownloadId)
        return deletePreparedAndAwait(managedDownloadId)
    }

    suspend fun deleteDownloads(managedDownloadIds: Collection<String>): ManagedDownloadDeleteSummary = coroutineScope {
        val requested = managedDownloadIds.distinct()
        val results = requested.map { managedDownloadId ->
            async { deleteAndAwait(managedDownloadId) }
        }.awaitAll()
        ManagedDownloadDeleteSummary(
            requestedCount = requested.size,
            deletedCount = results.count { it == ManagedDownloadDeleteResult.Deleted },
            failedCount = results.count {
                it is ManagedDownloadDeleteResult.Failed || it is ManagedDownloadDeleteResult.PartialStorageFailure
            },
            notFoundCount = results.count { it == ManagedDownloadDeleteResult.NotFound },
        )
    }

    fun retryRecovery() {
        scope.launch { recoverStartup() }
    }

    fun retryFailedPublicationIfCurrent(
        expected: ManagedDownloadAttempt,
        isAuthorized: () -> Boolean,
    ) {
        if (expected.phase != ManagedDownloadAttemptPhase.FailedPublish || !isAuthorized()) return
        scope.launch {
            val freshAuthorization = if (
                expected.requestIdentity.nativeCloud != null ||
                expected.requestIdentity.backendProvenance == KugouBackendProvenance.Known(KugouBackend.LITE)
            ) {
                (reauthorizeFailedPublication(expected) as? DownloadSourceResult.Success)?.descriptor
                    ?: return@launch
            } else {
                null
            }
            if (!isAuthorized()) return@launch
            if (coordinator.recoverFailedPublicationIfCurrent(
                    expected = expected,
                    now = now(),
                    freshAuthorization = freshAuthorization,
                    isAuthorized = isAuthorized,
                )
            ) {
                refresh(initialized = true)
            }
        }
    }

    suspend fun admitExactAndAwait(
        song: Song,
        request: DownloadRequestIdentity,
    ): ManagedDownloadAdmissionOutcome {
        if (request.nativeAlbum != null || request.nativeCloud != null) {
            return ManagedDownloadAdmissionOutcome.NotRequestable
        }
        val expectedRef = RemoteCatalogRef.parseCanonicalId(song.id)
            ?.takeIf { it.provider == RemoteCatalogProvider.Kugou && it.entityKind == RemoteCatalogEntityKind.Song }
            ?: return ManagedDownloadAdmissionOutcome.NotRequestable
        if (request.songRef != expectedRef) return ManagedDownloadAdmissionOutcome.NotRequestable
        if (!state.initialized) return ManagedDownloadAdmissionOutcome.NotReady
        markStarting(request)
        return admitPreparedAndAwait(song.presentation(), request)
    }

    suspend fun admitNativeAndAwait(
        request: DownloadRequestIdentity,
        presentation: ManagedDownloadPresentationMetadata,
    ): ManagedDownloadAdmissionOutcome {
        if (request.nativeAlbum == null && request.nativeCloud == null) {
            return ManagedDownloadAdmissionOutcome.NotRequestable
        }
        if (!state.initialized) return ManagedDownloadAdmissionOutcome.NotReady
        markStarting(request)
        return admitPreparedAndAwait(presentation, request)
    }

    private fun markStarting(request: DownloadRequestIdentity) {
        transientStates[request.stableId] = ProductionDownloadState.Starting
        refresh(initialized = state.initialized)
    }

    private suspend fun admitPreparedAndAwait(
        presentation: ManagedDownloadPresentationMetadata,
        request: DownloadRequestIdentity,
    ): ManagedDownloadAdmissionOutcome {
        if (!state.initialized) {
            transientStates.remove(request.stableId)
            refresh(initialized = false)
            return ManagedDownloadAdmissionOutcome.NotReady
        }
        val outcome = try {
            val inherited = currentCoroutineContext()[StandardTransferAuthorization]
            val expectation = if (currentStandardAuthority != null &&
                request.nativeCloud == null &&
                request.backendProvenance == KugouBackendProvenance.Known(KugouBackend.STANDARD)) {
                inherited ?: StandardTransferAuthorization(currentStandardAuthority.invoke())
            } else null
            val partialFile = partialFileFor(request)
            val admission = if (expectation != null) withContext(expectation) {
                admitTransfer(request, presentation, partialFile, now())
            } else admitTransfer(request, presentation, partialFile, now())
            when (admission) {
                is ManagedDownloadAdmission.Admitted -> {
                    launchAttempt(admission.attempt.managedDownloadId, explicit = false,
                        initialAuthority = expectation?.authority)
                    ManagedDownloadAdmissionOutcome.Admitted
                }
                is ManagedDownloadAdmission.Existing -> {
                    val completed = repository.getCompleted(admission.managedDownloadId)
                    if (completed?.availability == ManagedDownloadAvailability.Available) {
                        ManagedDownloadAdmissionOutcome.AlreadyDownloaded
                    } else {
                        ManagedDownloadAdmissionOutcome.AlreadyManaged
                    }
                }
                is ManagedDownloadAdmission.SongAlreadyManaged -> ManagedDownloadAdmissionOutcome.AlreadyManaged
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            ManagedDownloadAdmissionOutcome.Failed(error.message)
        }
        if (outcome !is ManagedDownloadAdmissionOutcome.Admitted) {
            transientStates.remove(request.stableId)
            refresh(initialized = state.initialized)
        }
        return outcome
    }

    private fun notReadyBatchResult(requestedCount: Int) = ManagedDownloadBatchResult(
        requestedCount = requestedCount,
        newlyAdmittedCount = 0,
        alreadyDownloadedCount = 0,
        alreadyManagedCount = 0,
        notRequestableCount = 0,
        admissionFailedCount = 0,
        notReadyCount = requestedCount,
    )

    private fun markDeleting(managedDownloadId: String) {
        transientStates[managedDownloadId] = ProductionDownloadState.Deleting
        refresh(initialized = state.initialized)
    }

    private suspend fun deletePreparedAndAwait(
        managedDownloadId: String,
        expected: CompletedDownload? = null,
        isAuthorized: (() -> Boolean)? = null,
    ): ManagedDownloadDeleteResult {
        val result = try {
            when {
                expected != null && isAuthorized != null -> coordinator.deleteDownloadIfCurrent(expected, isAuthorized)
                expected != null -> deleteSelectedDownload(expected)
                else -> deleteDownload(managedDownloadId)
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            ManagedDownloadDeleteResult.Failed(error.message)
        }
        when (result) {
            ManagedDownloadDeleteResult.Deleted,
            ManagedDownloadDeleteResult.NotFound,
            -> transientStates.remove(managedDownloadId)
            is ManagedDownloadDeleteResult.Failed ->
                transientStates[managedDownloadId] = ProductionDownloadState.DeleteFailed(result.detail)
            is ManagedDownloadDeleteResult.PartialStorageFailure ->
                transientStates[managedDownloadId] = ProductionDownloadState.DeleteFailed(result.detail)
        }
        refresh(initialized = state.initialized)
        return result
    }

    private fun Song.presentation() = ManagedDownloadPresentationMetadata(
        title = title,
        artist = artist,
        album = album,
        artworkUrl = artworkUrl,
        durationMs = durationMs,
    )

    private fun launchAttempt(
        managedDownloadId: String,
        explicit: Boolean,
        initialAuthority: VipPreparationAuthority? = null,
        expectedAttempt: ManagedDownloadAttempt? = null,
        explicitAuthorization: (() -> Boolean)? = null,
    ): Boolean {
        lateinit var job: Job
        job = scope.launch(start = CoroutineStart.LAZY) {
            var authorizingAttempt: ManagedDownloadAttempt? = null
            var executionAuthority = initialAuthority
            try {
                val prepared = if (explicit) {
                    if (expectedAttempt != null) {
                        coordinator.prepareExplicitTransferIfCurrent(
                            expectedAttempt,
                            now(),
                            explicitAuthorization ?: { true },
                        )
                    } else {
                        coordinator.prepareExplicitTransfer(managedDownloadId, now())
                    }
                } else {
                    repository.getAttempt(managedDownloadId)
                } ?: return@launch
                val standardOperation = currentStandardAuthority != null &&
                    prepared.requestIdentity.nativeCloud == null &&
                    prepared.requestIdentity.backendProvenance == KugouBackendProvenance.Known(KugouBackend.STANDARD)
                val partialFile = File(prepared.partialPath)
                transientStates[managedDownloadId] = if (explicit) {
                    ProductionDownloadState.Resuming(prepared.progressFraction())
                } else {
                    ProductionDownloadState.Starting
                }
                refresh(initialized = state.initialized)
                if (explicit) {
                    executionAuthority = if (standardOperation) currentStandardAuthority?.invoke() else null
                    authorizingAttempt = prepared
                    authorizingJobs[managedDownloadId] = job
                    var rejection = authorizeExplicitResume(prepared, partialFile)
                    currentCoroutineContext().ensureActive()
                    if (rejection == null && standardOperation &&
                        executionAuthority != currentStandardAuthority?.invoke()) {
                        rejection = DownloadResumeRejection.SessionChanged
                    }
                    authorizingJobs.remove(managedDownloadId, job)
                    if (rejection != null) {
                        coordinator.rejectExplicitResume(prepared, rejection, now())
                        authorizingAttempt = null
                        return@launch
                    }
                    authorizingAttempt = null
                }
                val execute: suspend () -> DownloadTransferAttemptResult = { executor.execute(
                    request = prepared.requestIdentity,
                    partialFile = partialFile,
                    recordedPartial = prepared.partialDescriptor,
                    onProgress = { progress ->
                        coordinator.checkpointTransferProgress(managedDownloadId, progress, partialFile, now())
                        transientStates[managedDownloadId] = ProductionDownloadState.Transferring(progress.progressFraction)
                        refresh(initialized = state.initialized)
                    },
                ) }
                LiteCdCampaignDiagnostics.transferStage(prepared.requestIdentity.stableId, "TRANSFER", "TRANSFER_START")
                val result = if (standardOperation) {
                    val reason = when {
                        prepared.accountNamespace == null -> DownloadResumeRejection.UnprovenTaskAccount
                        executionAuthority == null -> DownloadResumeRejection.ExplicitResumeRequired
                        prepared.accountNamespace != executionAuthority.accountNamespace -> DownloadResumeRejection.AccountMismatch
                        else -> null
                    }
                    if (reason != null) {
                        coordinator.rejectExplicitResume(prepared, reason, now())
                        return@launch
                    }
                    withContext(StandardTransferAuthorization(executionAuthority, prepared.partialDescriptor)) { execute() }
                } else execute()
                LiteCdCampaignDiagnostics.transferStage(
                    prepared.requestIdentity.stableId, "TRANSFER",
                    if (result is DownloadTransferAttemptResult.Transfer &&
                        (result.result is DownloadTransferResult.BytesComplete ||
                            result.result is DownloadTransferResult.AwaitingValidation)
                    ) "TRANSFER_COMPLETE" else "TRANSFER_FAILED",
                )
                if (explicit && standardOperation && result is DownloadTransferAttemptResult.SourceFailure) {
                    coordinator.rejectExplicitResume(prepared,
                        if (executionAuthority != currentStandardAuthority?.invoke()) DownloadResumeRejection.SessionChanged
                        else result.failure.resumeRejection(), now())
                    return@launch
                }
                val transferResult = (result as? DownloadTransferAttemptResult.Transfer)?.result
                if (transferResult is DownloadTransferResult.BytesComplete ||
                    transferResult is DownloadTransferResult.AwaitingValidation
                ) {
                    transientStates[managedDownloadId] = ProductionDownloadState.Publishing
                    refresh(initialized = state.initialized)
                }
                coordinator.settleTransferAttempt(managedDownloadId, result, partialFile, now())
                val completed = repository.getCompleted(managedDownloadId)
                LiteCdCampaignDiagnostics.transferStage(
                    prepared.requestIdentity.stableId, "PUBLICATION",
                    when (completed?.availability) {
                        ManagedDownloadAvailability.Available -> "COMPLETED"
                        ManagedDownloadAvailability.Unverified -> "UNVERIFIED"
                        ManagedDownloadAvailability.Missing -> "MISSING"
                        null -> "NOT_COMPLETED"
                    }, terminal = true,
                )
            } catch (cancelled: CancellationException) {
                authorizingAttempt?.let { prepared ->
                    withContext(NonCancellable) {
                        val command = authorizationStopCommands.remove(managedDownloadId)
                            ?: DownloadTransferCommand.Pause
                        if (command == DownloadTransferCommand.Cancel) {
                            coordinator.cancelTransferAttempt(managedDownloadId, File(prepared.partialPath))
                        } else {
                            val state = DownloadTransferState(prepared.requestIdentity, DownloadTransferPhase.Paused,
                                prepared.partialDescriptor?.bytesStored ?: 0L, prepared.expectedFileSize,
                                prepared.partialDescriptor)
                            coordinator.settleTransferAttempt(managedDownloadId,
                                DownloadTransferAttemptResult.Transfer(DownloadTransferResult.Paused(state)),
                                File(prepared.partialPath), now())
                        }
                    }
                }
                throw cancelled
            } catch (error: Exception) {
                authorizingAttempt?.let {
                    coordinator.rejectExplicitResume(it, DownloadResumeRejection.SourceUnavailable, now())
                } ?: throw error
            } finally {
                authorizingJobs.remove(managedDownloadId, job)
                authorizationStopCommands.remove(managedDownloadId)
                activeJobs.remove(managedDownloadId, job)
                transientStates.remove(managedDownloadId)
                refresh(initialized = state.initialized)
            }
        }
        val previous = activeJobs.putIfAbsent(managedDownloadId, job)
        if (previous != null) {
            job.cancel()
            return false
        }
        job.start()
        return true
    }

    private fun refresh(initialized: Boolean) {
        val durable = coordinator.loadState()
        val projected = linkedMapOf<String, ProductionDownloadState>()
        val qualified = linkedMapOf<String, ProductionDownloadState>()
        durable.completedById.values.forEach { completed ->
            val value = when (completed.availability) {
                ManagedDownloadAvailability.Available -> ProductionDownloadState.Completed(completed)
                ManagedDownloadAvailability.Unverified -> ProductionDownloadState.Unverified(completed)
                ManagedDownloadAvailability.Missing -> ProductionDownloadState.Missing(completed)
            }
            projected[completed.requestIdentity.sourceKey] = value
            qualified[completed.requestIdentity.stableId] = value
        }
        durable.activeAttemptsById.values.forEach { attempt ->
            val value = transientStates[attempt.managedDownloadId]
                ?: when (attempt.phase) {
                    ManagedDownloadAttemptPhase.TransferInProgress -> ProductionDownloadState.Transferring(attempt.progressFraction())
                    ManagedDownloadAttemptPhase.Paused -> ProductionDownloadState.Paused(attempt.progressFraction())
                    ManagedDownloadAttemptPhase.TransferBytesComplete,
                    ManagedDownloadAttemptPhase.Publishing,
                    ManagedDownloadAttemptPhase.PublishedAwaitingDurableCommit,
                    -> ProductionDownloadState.Publishing
                    ManagedDownloadAttemptPhase.FailedTransfer -> ProductionDownloadState.FailedTransfer(attempt.failureDetail)
                    ManagedDownloadAttemptPhase.FailedPublish -> ProductionDownloadState.FailedPublication(attempt.failureDetail)
                }
            projected[attempt.requestIdentity.sourceKey] = value
            qualified[attempt.requestIdentity.stableId] = value
        }
        transientStates.forEach { (managedDownloadId, transient) ->
            val requestIdentity = durable.activeAttemptsById[managedDownloadId]?.requestIdentity
                ?: durable.completedById[managedDownloadId]?.requestIdentity
            requestIdentity?.let {
                projected[it.sourceKey] = transient
                qualified[it.stableId] = transient
            }
        }
        state = ProductionDownloadRootState(
            durableState = durable,
            songStates = projected,
            initialized = initialized,
            qualifiedStates = qualified,
        )
        onStateChanged(state)
    }

    private fun ManagedDownloadAttempt.progressFraction(): Double? {
        val bytes = partialDescriptor?.bytesStored ?: 0L
        val expected = expectedFileSize ?: partialDescriptor?.expectedFileSize
        return expected?.takeIf { it > 0L }?.let { (bytes.toDouble() / it.toDouble()).coerceIn(0.0, 1.0) }
    }
}
