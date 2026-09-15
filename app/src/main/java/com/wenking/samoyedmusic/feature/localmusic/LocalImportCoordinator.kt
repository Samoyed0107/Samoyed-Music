package com.wenking.samoyedmusic.feature.localmusic

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.wenking.samoyedmusic.feature.localmusic.data.mediastore.MediaStoreAudioDiscoveryAdapter
import com.wenking.samoyedmusic.feature.localmusic.data.mediastore.MediaStoreAudioPermissionContract
import com.wenking.samoyedmusic.feature.localmusic.data.mediastore.MediaStoreDiscoveryResult
import com.wenking.samoyedmusic.feature.localmusic.data.mediastore.RowDiscoveryIssue
import com.wenking.samoyedmusic.feature.localmusic.data.mediastore.VolumeDiscoveryResult
import com.wenking.samoyedmusic.feature.localmusic.data.mediastore.VolumeFailureKind
import com.wenking.samoyedmusic.feature.localmusic.data.persistence.AtomicFileLocalImportRepository
import com.wenking.samoyedmusic.feature.localmusic.data.persistence.LocalImportRepository
import com.wenking.samoyedmusic.feature.localmusic.domain.AssetAvailability
import com.wenking.samoyedmusic.feature.localmusic.domain.CandidateSelection
import com.wenking.samoyedmusic.feature.localmusic.domain.DiscoveredAsset
import com.wenking.samoyedmusic.feature.localmusic.domain.DurationEligibility
import com.wenking.samoyedmusic.feature.localmusic.domain.DurationRejection
import com.wenking.samoyedmusic.feature.localmusic.domain.FolderPolicy
import com.wenking.samoyedmusic.feature.localmusic.domain.FolderScopeOverride
import com.wenking.samoyedmusic.feature.localmusic.domain.ImportCandidate
import com.wenking.samoyedmusic.feature.localmusic.domain.ImportedAssetRecord
import com.wenking.samoyedmusic.feature.localmusic.domain.ImportedMembership
import com.wenking.samoyedmusic.feature.localmusic.domain.LocalImportPersistentState
import com.wenking.samoyedmusic.feature.localmusic.domain.MediaStoreAssetKey
import com.wenking.samoyedmusic.feature.localmusic.domain.ReconciledImportedAsset
import com.wenking.samoyedmusic.feature.localmusic.domain.ReconciliationResult
import com.wenking.samoyedmusic.feature.localmusic.domain.StoredAssetAvailability
import com.wenking.samoyedmusic.feature.localmusic.domain.durationEligibility
import com.wenking.samoyedmusic.feature.localmusic.domain.normalizeLocalRelativePath
import com.wenking.samoyedmusic.feature.localmusic.domain.reconcileLocalAssets
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

internal fun interface LocalImportDiscoveryBoundary {
    suspend fun discover(previouslyKnownVolumes: Set<String>): MediaStoreDiscoveryResult
}

internal data class ActiveLocalImportScan(
    val generation: Long,
    val folderPolicy: FolderPolicy,
    val discovery: MediaStoreDiscoveryResult,
    val reconciliation: ReconciliationResult,
    val eligibleCandidatesByKey: Map<MediaStoreAssetKey, ImportCandidate>,
)

internal sealed interface LocalRemovalState {
    data object Idle : LocalRemovalState
    data class Removing(val key: MediaStoreAssetKey) : LocalRemovalState
    data class Success(val key: MediaStoreAssetKey) : LocalRemovalState
    data class StorageFailure(val key: MediaStoreAssetKey) : LocalRemovalState
    data class RefreshFailure(val key: MediaStoreAssetKey) : LocalRemovalState
}

/** Route-scoped orchestration owner. Ephemeral scan evidence is intentionally not saved. */
internal class LocalImportCoordinator(
    val uiStateOwner: LocalImportUiStateOwner,
    private val discoveryBoundary: LocalImportDiscoveryBoundary,
    private val repository: LocalImportRepository,
    private val permissionGranted: () -> Boolean,
    private val ioDispatcher: CoroutineDispatcher,
    private val clockEpochMillis: () -> Long,
    private val requestScope: CoroutineScope? = null,
    private val onDurableStateChanged: () -> LocalProjectionRefreshHandle = {
        LocalProjectionRefreshHandle {}
    },
) : ViewModel() {
    private val scanGeneration = AtomicLong(0L)
    private val importGeneration = AtomicLong(0L)
    private val durableMutationGate = Mutex()
    private val removalAdmissionInFlight = AtomicBoolean(false)
    private val scope: CoroutineScope get() = requestScope ?: viewModelScope

    internal var activeScanSnapshot: ActiveLocalImportScan? = null
        private set

    internal var latestScanJob: Job? = null
        private set

    internal var latestImportJob: Job? = null
        private set

    internal var removalState by mutableStateOf<LocalRemovalState>(LocalRemovalState.Idle)
        private set

    internal var latestRemovalJob: Job? = null
        private set

    fun onPermissionResult(granted: Boolean, permanentlyDenied: Boolean) {
        if (granted) {
            uiStateOwner.onPermissionGranted()
            return
        }
        scope.launch {
            invalidateOperationsAndSnapshot()
            uiStateOwner.onPermissionDenied(permanentlyDenied)
        }
    }

    fun startScan(folderPolicy: FolderPolicy) {
        latestScanJob = scope.launch {
            val generation = advanceScanGeneration()
            if (!permissionGranted()) {
                uiStateOwner.onPermissionDenied(permanently = false)
                return@launch
            }
            runScan(generation, folderPolicy)
        }
    }

    fun confirmImports(confirmedKeys: Set<MediaStoreAssetKey>): Boolean {
        val snapshot = activeScanSnapshot ?: return false
        uiStateOwner.state as? LocalImportUiState.Importing ?: return false
        if (!isCurrentScan(snapshot.generation)) return false

        val resolvedAssets = confirmedKeys.mapNotNull { key ->
            snapshot.eligibleCandidatesByKey[key]?.asset
        }
        if (resolvedAssets.isEmpty()) return false

        val rejectedCount = confirmedKeys.size - resolvedAssets.size
        latestImportJob = scope.launch {
            val operationGeneration = beginImportGeneration(snapshot.generation) ?: return@launch
            runImport(
                operationGeneration = operationGeneration,
                snapshot = snapshot,
                resolvedAssets = resolvedAssets,
                rejectedCount = rejectedCount,
            )
        }
        return true
    }

    /** Removes one structured ImportedExternal identity; physical media is untouched. */
    fun removeImportedExternal(key: MediaStoreAssetKey): Boolean {
        if (!removalAdmissionInFlight.compareAndSet(false, true)) return false
        removalState = LocalRemovalState.Removing(key)
        val removalJob = scope.launch { runRemoval(key) }
        latestRemovalJob = removalJob
        removalJob.invokeOnCompletion {
            removalAdmissionInFlight.set(false)
        }
        return true
    }

    private suspend fun runScan(generation: Long, folderPolicy: FolderPolicy) {
        val durableState = try {
            withContext(ioDispatcher) { repository.loadState() }
        } catch (error: CancellationException) {
            throw error
        } catch (_: Exception) {
            publishScanFailureIfCurrent(generation, "无法加载本地导入记录，请稍后重试。")
            return
        }
        if (!isCurrentScan(generation)) return
        if (!permissionGranted()) {
            onPermissionResult(granted = false, permanentlyDenied = false)
            return
        }

        val discovery = try {
            withContext(ioDispatcher) {
                discoveryBoundary.discover(durableState.knownVolumeNames())
            }
        } catch (error: CancellationException) {
            throw error
        } catch (_: Exception) {
            publishScanFailureIfCurrent(generation, "扫描本地音频失败，请稍后重试。")
            return
        }
        if (!isCurrentScan(generation)) return

        val composition = composeReconciliation(durableState, discovery, folderPolicy)
        val hasTrustworthyEvidence = discovery.volumes.any {
            it is VolumeDiscoveryResult.Success || it is VolumeDiscoveryResult.Unavailable
        }
        if (hasTrustworthyEvidence) {
            try {
                val projectionRefresh = mutateDurableStateIfAdmitted(
                    admissionCheck = { isCurrentScan(generation) },
                ) {
                    repository.applyReconciliation(
                        result = composition.forDurableUpdate,
                        reconciledAtEpochMillis = clockEpochMillis(),
                    )
                }
                if (projectionRefresh == null) return
                val projectionConverged = awaitProjectionRefresh(projectionRefresh)
                if (!projectionConverged) {
                    publishScanFailureIfCurrent(
                        generation,
                        "扫描结果已保存，但本地音乐列表刷新失败，请重新扫描。",
                    )
                    return
                }
            } catch (error: CancellationException) {
                throw error
            } catch (_: Exception) {
                publishScanFailureIfCurrent(generation, "无法保存扫描结果，请稍后重试。")
                return
            }
        }
        if (!isCurrentScan(generation)) return

        val successes = discovery.volumes.filterIsInstance<VolumeDiscoveryResult.Success>()
        val failures = discovery.volumes.filterIsInstance<VolumeDiscoveryResult.Failure>()
        if (successes.isEmpty() && failures.isNotEmpty()) {
            activeScanSnapshot = null
            if (failures.any { it.kind == VolumeFailureKind.PermissionDenied }) {
                onPermissionResult(granted = false, permanentlyDenied = false)
            } else {
                uiStateOwner.publishScanFailure("无法读取所选扫描范围，请稍后重试。")
            }
            return
        }

        val snapshot = ActiveLocalImportScan(
            generation = generation,
            folderPolicy = folderPolicy,
            discovery = discovery.immutableCopy(),
            reconciliation = composition.forUi.withEmptySelection(),
            eligibleCandidatesByKey = composition.forUi.eligibleCandidates
                .associateBy(ImportCandidate::key),
        )
        activeScanSnapshot = snapshot
        uiStateOwner.publishScanResult(
            snapshot = LocalImportScanSnapshot(
                folderPolicy = folderPolicy,
                discoveredAudioCount = discovery.discoveredAssets.size,
                reconciliation = snapshot.reconciliation,
            ),
            partialFailure = discovery.partialFailureMessage(),
        )
    }

    private suspend fun runImport(
        operationGeneration: Long,
        snapshot: ActiveLocalImportScan,
        resolvedAssets: List<DiscoveredAsset>,
        rejectedCount: Int,
    ) {
        val confirmRefresh = try {
            mutateDurableStateIfAdmitted(
                admissionCheck = { isCurrentImport(operationGeneration, snapshot.generation) },
            ) {
                val now = clockEpochMillis()
                repository.confirmImports(
                    assets = resolvedAssets,
                    importedAtEpochMillis = now,
                    reconciledAtEpochMillis = now,
                )
            }
        } catch (error: CancellationException) {
            throw error
        } catch (_: Exception) {
            if (isCurrentImport(operationGeneration, snapshot.generation)) {
                uiStateOwner.publishImportStorageFailure()
            }
            return
        }
        if (confirmRefresh == null) return

        // The mutation helper handed durable truth off only after releasing the gate.
        // Projection reload failure must never retroactively become import failure.
        awaitProjectionRefresh(confirmRefresh)
        if (!isCurrentImport(operationGeneration, snapshot.generation)) return

        val refreshed = try {
            val durableState = withContext(ioDispatcher) { repository.loadState() }
            if (!isCurrentImport(operationGeneration, snapshot.generation)) return
            val composition = composeReconciliation(
                durableState = durableState,
                discovery = snapshot.discovery,
                folderPolicy = snapshot.folderPolicy,
            )
            val projectionRefresh = mutateDurableStateIfAdmitted(
                admissionCheck = { isCurrentImport(operationGeneration, snapshot.generation) },
            ) {
                repository.applyReconciliation(
                    result = composition.forDurableUpdate,
                    reconciledAtEpochMillis = clockEpochMillis(),
                )
            }
            if (projectionRefresh == null) return
            val projectionConverged = awaitProjectionRefresh(projectionRefresh)
            if (!projectionConverged) {
                if (isCurrentImport(operationGeneration, snapshot.generation)) {
                    activeScanSnapshot = null
                    uiStateOwner.publishScanFailure("所选歌曲已保存，但本地音乐列表刷新失败，请重新扫描。")
                }
                return
            }
            composition.forUi
        } catch (error: CancellationException) {
            throw error
        } catch (_: Exception) {
            if (isCurrentImport(operationGeneration, snapshot.generation)) {
                activeScanSnapshot = null
                uiStateOwner.publishScanFailure("所选歌曲已保存，但无法刷新扫描结果，请重新扫描。")
            }
            return
        }

        if (!isCurrentImport(operationGeneration, snapshot.generation)) return
        activeScanSnapshot = snapshot.copy(
            reconciliation = refreshed.withEmptySelection(),
            eligibleCandidatesByKey = refreshed.eligibleCandidates.associateBy(ImportCandidate::key),
        )
        if (rejectedCount > 0) {
            uiStateOwner.publishPartialImportFailure(
                importedCount = resolvedAssets.size,
                failedCount = rejectedCount,
                message = "部分所选项目已失效或不再可导入。",
            )
        } else {
            uiStateOwner.publishImportSuccess(resolvedAssets.size)
        }
    }

    private suspend fun runRemoval(key: MediaStoreAssetKey) {
        val projectionRefresh = try {
            mutateDurableStateIfAdmitted(
                admissionCheck = { true },
                onAdmitted = {
                    scanGeneration.incrementAndGet()
                    importGeneration.incrementAndGet()
                    activeScanSnapshot = null
                },
            ) {
                repository.removeImport(key)
            }
        } catch (error: CancellationException) {
            throw error
        } catch (_: Exception) {
            removalState = LocalRemovalState.StorageFailure(key)
            return
        }

        checkNotNull(projectionRefresh)
        removalState = if (awaitProjectionRefresh(projectionRefresh)) {
            LocalRemovalState.Success(key)
        } else {
            LocalRemovalState.RefreshFailure(key)
        }
    }

    private fun publishScanFailureIfCurrent(generation: Long, message: String) {
        if (isCurrentScan(generation)) {
            activeScanSnapshot = null
            uiStateOwner.publishScanFailure(message)
        }
    }

    private suspend fun mutateDurableStateIfAdmitted(
        admissionCheck: () -> Boolean,
        onAdmitted: () -> Unit = {},
        mutation: () -> Unit,
    ): LocalProjectionRefreshHandle? {
        val durableMutationSucceeded = AtomicBoolean(false)
        var admitted = false
        var projectionRefresh: LocalProjectionRefreshHandle? = null
        try {
            durableMutationGate.withLock {
                if (!admissionCheck()) return@withLock
                onAdmitted()
                admitted = true
                withContext(ioDispatcher) {
                    mutation()
                    durableMutationSucceeded.set(true)
                }
            }
        } finally {
            // This finally is outside withLock: admission remains cancellable, the gate is
            // released first, and only the ownership transfer is cancellation-shielded.
            if (durableMutationSucceeded.get()) {
                withContext(NonCancellable) {
                    projectionRefresh = onDurableStateChanged()
                }
            }
        }
        return if (admitted) checkNotNull(projectionRefresh) else null
    }

    private suspend fun awaitProjectionRefresh(refresh: LocalProjectionRefreshHandle): Boolean = try {
        refresh.await()
        true
    } catch (error: CancellationException) {
        throw error
    } catch (_: Exception) {
        false
    }

    private fun isCurrentScan(generation: Long): Boolean = scanGeneration.get() == generation

    private fun isCurrentImport(operationGeneration: Long, snapshotGeneration: Long): Boolean =
        importGeneration.get() == operationGeneration && isCurrentScan(snapshotGeneration)

    private suspend fun advanceScanGeneration(): Long = durableMutationGate.withLock {
        val generation = scanGeneration.incrementAndGet()
        importGeneration.incrementAndGet()
        activeScanSnapshot = null
        generation
    }

    private suspend fun beginImportGeneration(snapshotGeneration: Long): Long? = durableMutationGate.withLock {
        if (!isCurrentScan(snapshotGeneration)) return@withLock null
        importGeneration.incrementAndGet()
    }

    private suspend fun invalidateOperationsAndSnapshot() {
        durableMutationGate.withLock {
            scanGeneration.incrementAndGet()
            importGeneration.incrementAndGet()
            activeScanSnapshot = null
        }
    }

    override fun onCleared() {
        activeScanSnapshot = null
        latestScanJob?.cancel()
        latestImportJob?.cancel()
        latestRemovalJob?.cancel()
        super.onCleared()
    }

    companion object {
        fun productionFactory(
            context: Context,
            onDurableStateChanged: () -> LocalProjectionRefreshHandle = {
                LocalProjectionRefreshHandle {}
            },
        ): ViewModelProvider.Factory {
            val applicationContext = context.applicationContext
            return object : ViewModelProvider.Factory {
                @Suppress("UNCHECKED_CAST")
                override fun <T : ViewModel> create(modelClass: Class<T>): T {
                    require(modelClass.isAssignableFrom(LocalImportCoordinator::class.java))
                    val adapter = MediaStoreAudioDiscoveryAdapter(applicationContext)
                    return LocalImportCoordinator(
                        uiStateOwner = LocalImportUiStateOwner(),
                        discoveryBoundary = LocalImportDiscoveryBoundary { knownVolumes ->
                            adapter.discover(knownVolumes)
                        },
                        repository = AtomicFileLocalImportRepository(applicationContext),
                        permissionGranted = {
                            MediaStoreAudioPermissionContract.isGranted(applicationContext)
                        },
                        ioDispatcher = Dispatchers.IO,
                        clockEpochMillis = System::currentTimeMillis,
                        onDurableStateChanged = onDurableStateChanged,
                    ) as T
                }
            }
        }
    }
}

private data class ReconciliationComposition(
    val forUi: ReconciliationResult,
    val forDurableUpdate: ReconciliationResult,
)

private fun composeReconciliation(
    durableState: LocalImportPersistentState,
    discovery: MediaStoreDiscoveryResult,
    folderPolicy: FolderPolicy,
): ReconciliationComposition {
    val failedVolumes = discovery.volumes.filterIsInstance<VolumeDiscoveryResult.Failure>()
        .mapTo(hashSetOf(), VolumeDiscoveryResult.Failure::volumeName)
    val trustworthyRecords = durableState.importedAssets.values.filter { it.key.volumeName !in failedVolumes }
    val preservedFailedRecords = durableState.importedAssets.values.filter { it.key.volumeName in failedVolumes }

    val accepted = reconcileLocalAssets(
        discoveredAssets = discovery.discoveredAssets,
        importedMemberships = trustworthyRecords.map { ImportedMembership(it.key) },
        unavailableVolumes = discovery.unavailableVolumes,
        folderPolicy = folderPolicy,
    ).withEffectiveFolderOverrides(durableState.folderOverrides, folderPolicy)

    val preserved = preservedFailedRecords.map(ImportedAssetRecord::asPreservedFailedVolumeResult)
    val forUi = accepted.copy(
        importedAssets = (accepted.importedAssets + preserved).sortedWith(
            compareBy(
                { it.membership.assetKey.volumeName },
                { it.membership.assetKey.mediaStoreId },
            ),
        ),
        candidateSelection = CandidateSelection.empty(),
    )
    return ReconciliationComposition(
        forUi = forUi,
        forDurableUpdate = accepted.copy(candidateSelection = CandidateSelection.empty()),
    )
}

private fun ReconciliationResult.withEffectiveFolderOverrides(
    overrides: Map<Pair<String, String>, FolderScopeOverride>,
    folderPolicy: FolderPolicy,
): ReconciliationResult = copy(
    candidates = candidates.map { candidate ->
        val asset = candidate.asset
        val normalizedPath = normalizeLocalRelativePath(asset.folderScope.relativePath)
        val explicitOverride = normalizedPath?.let { path ->
            overrides[asset.key.volumeName to path]
        }
        candidate.copy(
            eligibility = candidate.eligibility.copy(
                folderIncluded = explicitOverride?.enabled ?: folderPolicy.includes(asset.folderScope),
            ),
        )
    },
    candidateSelection = CandidateSelection.empty(),
)

private fun ImportedAssetRecord.asPreservedFailedVolumeResult(): ReconciledImportedAsset =
    ReconciledImportedAsset(
        membership = ImportedMembership(key),
        discoveredAsset = null,
        availability = lastKnownAvailability.toAssetAvailability(metadata.durationMs),
    )

private fun StoredAssetAvailability.toAssetAvailability(durationMs: Long?): AssetAvailability = when (this) {
    StoredAssetAvailability.Available -> AssetAvailability.Available
    StoredAssetAvailability.VolumeUnavailable -> AssetAvailability.VolumeUnavailable
    StoredAssetAvailability.Missing -> AssetAvailability.Missing
    StoredAssetAvailability.IneligibleDuration -> AssetAvailability.IneligibleDuration(
        rejection = (durationEligibility(durationMs) as? DurationEligibility.Rejected)?.reason
            ?: DurationRejection.Unknown,
    )
    StoredAssetAvailability.UnsupportedFormat -> AssetAvailability.UnsupportedFormat
    StoredAssetAvailability.UnknownFormatSupport -> AssetAvailability.UnknownFormatSupport
    StoredAssetAvailability.PlaybackFailed -> AssetAvailability.PlaybackFailed
}

private fun LocalImportPersistentState.knownVolumeNames(): Set<String> = buildSet {
    importedAssets.keys.mapTo(this, MediaStoreAssetKey::volumeName)
    folderOverrides.values.mapTo(this, FolderScopeOverride::volumeName)
}

private fun ReconciliationResult.withEmptySelection(): ReconciliationResult =
    copy(candidateSelection = CandidateSelection.empty())

private fun MediaStoreDiscoveryResult.immutableCopy(): MediaStoreDiscoveryResult =
    MediaStoreDiscoveryResult(
        volumes = volumes.map { volume ->
            when (volume) {
                is VolumeDiscoveryResult.Success -> volume.copy(
                    assets = volume.assets.toList(),
                    rowIssues = volume.rowIssues.toList(),
                )
                is VolumeDiscoveryResult.Failure -> volume.copy()
                is VolumeDiscoveryResult.Unavailable -> volume.copy()
            }
        },
    )

private fun MediaStoreDiscoveryResult.partialFailureMessage(): String? {
    val volumeFailureCount = volumes.count { it is VolumeDiscoveryResult.Failure }
    val rowIssueCount = volumes.filterIsInstance<VolumeDiscoveryResult.Success>()
        .sumOf { success -> success.rowIssues.count { it is RowDiscoveryIssue.MalformedRow } }
    return when {
        volumeFailureCount > 0 && rowIssueCount > 0 ->
            "部分存储卷扫描失败，另有 $rowIssueCount 条音频记录无法读取；已保留其余结果。"
        volumeFailureCount > 0 -> "部分存储卷扫描失败，已保留成功扫描结果。"
        rowIssueCount > 0 -> "有 $rowIssueCount 条音频记录无法读取，已跳过。"
        else -> null
    }
}
