package com.wenking.samoyedmusic.feature.localmusic

import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.wenking.samoyedmusic.feature.localmusic.domain.AssetAvailability
import com.wenking.samoyedmusic.feature.localmusic.domain.CandidateSelection
import com.wenking.samoyedmusic.feature.localmusic.domain.DiscoveredAsset
import com.wenking.samoyedmusic.feature.localmusic.domain.DurationEligibility
import com.wenking.samoyedmusic.feature.localmusic.domain.DurationRejection
import com.wenking.samoyedmusic.feature.localmusic.domain.FolderCategory
import com.wenking.samoyedmusic.feature.localmusic.domain.FolderPolicy
import com.wenking.samoyedmusic.feature.localmusic.domain.FormatRejection
import com.wenking.samoyedmusic.feature.localmusic.domain.ImportCandidate
import com.wenking.samoyedmusic.feature.localmusic.domain.MediaStoreAssetKey
import com.wenking.samoyedmusic.feature.localmusic.domain.ReconciledImportedAsset
import com.wenking.samoyedmusic.feature.localmusic.domain.ReconciliationResult

internal const val LOCAL_IMPORT_DURATION_EXPLANATION =
    "时长短于 1 分钟的音频不会显示在可导入歌曲中。"

enum class LocalImportPermissionDenial {
    Temporary,
    Permanent,
}

data class LocalImportScanSnapshot(
    val folderPolicy: FolderPolicy,
    val discoveredAudioCount: Int,
    val reconciliation: ReconciliationResult,
) {
    init {
        require(discoveredAudioCount >= 0)
    }

    /** Every scan result begins with the accepted domain's empty session selection. */
    fun withEmptySelection(): LocalImportScanSnapshot = copy(
        reconciliation = reconciliation.copy(candidateSelection = CandidateSelection.empty()),
    )
}

/** Presentation-only derivation over the current scan truth; it owns no independent counts. */
internal data class LocalImportScanSummary(
    val discoveredAudioCount: Int,
    val eligibleCandidateCount: Int,
    val selectedCount: Int,
) {
    init {
        require(discoveredAudioCount >= 0)
        require(eligibleCandidateCount >= 0)
        require(selectedCount >= 0)
    }

    val presentation: String
        get() = "扫描到 $discoveredAudioCount 个音频 · $eligibleCandidateCount 首可导入 · 已选择 $selectedCount 首"
}

internal fun LocalImportScanSnapshot.scanSummary(selectedCount: Int): LocalImportScanSummary =
    LocalImportScanSummary(
        discoveredAudioCount = discoveredAudioCount,
        eligibleCandidateCount = reconciliation.eligibleCandidates.size,
        selectedCount = selectedCount,
    )

sealed interface LocalImportUiState {
    val folderPolicy: FolderPolicy

    data class PermissionNotRequested(
        override val folderPolicy: FolderPolicy = FolderPolicy.Default,
    ) : LocalImportUiState

    data class PermissionDenied(
        val denial: LocalImportPermissionDenial,
        override val folderPolicy: FolderPolicy = FolderPolicy.Default,
    ) : LocalImportUiState

    data class FolderScope(
        override val folderPolicy: FolderPolicy,
    ) : LocalImportUiState

    data class Scanning(
        override val folderPolicy: FolderPolicy,
    ) : LocalImportUiState

    sealed interface SelectableResults : LocalImportUiState {
        val snapshot: LocalImportScanSnapshot
        override val folderPolicy: FolderPolicy get() = snapshot.folderPolicy
    }

    data class Results(
        override val snapshot: LocalImportScanSnapshot,
    ) : SelectableResults

    data class PartialFailure(
        override val snapshot: LocalImportScanSnapshot,
        val message: String,
    ) : SelectableResults

    data class Failure(
        override val folderPolicy: FolderPolicy,
        val message: String,
    ) : LocalImportUiState

    data class NoDiscoveredAudio(
        override val folderPolicy: FolderPolicy,
    ) : LocalImportUiState

    data class AllDiscoveredFiltered(
        val snapshot: LocalImportScanSnapshot,
    ) : LocalImportUiState {
        override val folderPolicy: FolderPolicy get() = snapshot.folderPolicy
    }

    data class ConfirmImport(
        val previous: SelectableResults,
        val selectedAssetKeys: Set<MediaStoreAssetKey>,
    ) : LocalImportUiState {
        override val folderPolicy: FolderPolicy get() = previous.folderPolicy
    }

    data class Importing(
        override val folderPolicy: FolderPolicy,
        val selectedAssetKeys: Set<MediaStoreAssetKey>,
    ) : LocalImportUiState

    data class ImportSuccess(
        override val folderPolicy: FolderPolicy,
        val importedCount: Int,
    ) : LocalImportUiState

    data class PartialImportFailure(
        override val folderPolicy: FolderPolicy,
        val importedCount: Int,
        val failedCount: Int,
        val message: String,
    ) : LocalImportUiState

    /** Atomic durable persistence failed; this import transaction committed no new membership. */
    data class ImportStorageFailure(
        override val folderPolicy: FolderPolicy,
    ) : LocalImportUiState
}

internal data class LocalImportOutcomePresentation(
    val title: String,
    val message: String,
    val actionLabel: String,
)

internal fun LocalImportUiState.outcomePresentationOrNull(): LocalImportOutcomePresentation? = when (this) {
    is LocalImportUiState.Failure -> LocalImportOutcomePresentation(
        title = "扫描失败",
        message = message,
        actionLabel = "调整范围后重试",
    )
    is LocalImportUiState.ImportSuccess -> LocalImportOutcomePresentation(
        title = "导入完成",
        message = "已导入 $importedCount 首歌曲。",
        actionLabel = "完成",
    )
    is LocalImportUiState.PartialImportFailure -> LocalImportOutcomePresentation(
        title = "部分歌曲导入失败",
        message = "已导入 $importedCount 首，失败 $failedCount 首。$message",
        actionLabel = "完成",
    )
    is LocalImportUiState.ImportStorageFailure -> LocalImportOutcomePresentation(
        title = "导入失败",
        message = "未能保存所选歌曲，本次导入未提交。",
        actionLabel = "完成",
    )
    is LocalImportUiState.PermissionNotRequested,
    is LocalImportUiState.PermissionDenied,
    is LocalImportUiState.FolderScope,
    is LocalImportUiState.Scanning,
    is LocalImportUiState.Results,
    is LocalImportUiState.PartialFailure,
    is LocalImportUiState.NoDiscoveredAudio,
    is LocalImportUiState.AllDiscoveredFiltered,
    is LocalImportUiState.ConfirmImport,
    is LocalImportUiState.Importing,
    -> null
}

@Stable
class LocalImportUiStateOwner(
    initialState: LocalImportUiState = LocalImportUiState.PermissionNotRequested(),
) {
    var isOpen by mutableStateOf(false)
        private set

    var state by mutableStateOf(initialState)
        private set

    val selectedCount: Int
        get() = selectableState()?.snapshot?.reconciliation?.candidateSelection
            ?.selectedAssetKeys
            ?.size
            ?: (state as? LocalImportUiState.ConfirmImport)?.selectedAssetKeys?.size
            ?: 0

    val canConfirmImport: Boolean
        get() = selectableState() != null && selectedCount > 0

    internal fun scanSummary(): LocalImportScanSummary? =
        selectableState()?.snapshot?.scanSummary(selectedCount)

    fun open() {
        state = when (val current = state) {
            is LocalImportUiState.ImportSuccess,
            is LocalImportUiState.PartialImportFailure,
            is LocalImportUiState.ImportStorageFailure,
            -> LocalImportUiState.FolderScope(current.folderPolicy)
            else -> current
        }
        isOpen = true
    }

    fun close() {
        isOpen = false
    }

    fun onPermissionGranted() {
        state = LocalImportUiState.FolderScope(state.folderPolicy)
    }

    fun onPermissionDenied(permanently: Boolean) {
        state = LocalImportUiState.PermissionDenied(
            denial = if (permanently) {
                LocalImportPermissionDenial.Permanent
            } else {
                LocalImportPermissionDenial.Temporary
            },
            folderPolicy = state.folderPolicy,
        )
    }

    fun editFolderScope() {
        state = LocalImportUiState.FolderScope(state.folderPolicy)
    }

    fun toggleFolder(category: FolderCategory) {
        val current = state as? LocalImportUiState.FolderScope ?: return
        val enabled = current.folderPolicy.enabledCategories
        state = current.copy(
            folderPolicy = FolderPolicy(
                if (category in enabled) enabled - category else enabled + category,
            ),
        )
    }

    fun startScan(): FolderPolicy? {
        val current = state as? LocalImportUiState.FolderScope ?: return null
        if (current.folderPolicy.enabledCategories.isEmpty()) return null
        state = LocalImportUiState.Scanning(current.folderPolicy)
        return current.folderPolicy
    }

    fun publishScanResult(snapshot: LocalImportScanSnapshot, partialFailure: String? = null) {
        val emptySnapshot = snapshot.withEmptySelection()
        state = when {
            partialFailure != null ->
                LocalImportUiState.PartialFailure(emptySnapshot, partialFailure)
            snapshot.discoveredAudioCount == 0 ->
                LocalImportUiState.NoDiscoveredAudio(snapshot.folderPolicy)
            emptySnapshot.reconciliation.candidates.isNotEmpty() &&
                emptySnapshot.reconciliation.eligibleCandidates.isEmpty() ->
                LocalImportUiState.AllDiscoveredFiltered(emptySnapshot)
            else -> LocalImportUiState.Results(emptySnapshot)
        }
    }

    fun publishScanFailure(message: String) {
        state = LocalImportUiState.Failure(state.folderPolicy, message)
    }

    fun toggleCandidate(assetKey: MediaStoreAssetKey) {
        updateSelectable { current ->
            val candidates = current.snapshot.reconciliation.candidates
            val eligibleKeys = candidates
                .filter(ImportCandidate::isEligibleForSelection)
                .mapTo(hashSetOf(), ImportCandidate::key)
            if (assetKey !in eligibleKeys) return@updateSelectable current
            current.withSelection(
                current.snapshot.reconciliation.candidateSelection.toggle(assetKey),
            )
        }
    }

    fun selectAllCurrentResults() {
        updateSelectable { current ->
            val eligibleKeys = current.snapshot.reconciliation.eligibleCandidates
                .mapTo(linkedSetOf(), ImportCandidate::key)
            current.withSelection(
                eligibleKeys.fold(CandidateSelection.empty(), CandidateSelection::select),
            )
        }
    }

    fun clearSelection() {
        updateSelectable { it.withSelection(CandidateSelection.empty()) }
    }

    fun requestImportConfirmation(): Boolean {
        val current = selectableState() ?: return false
        val selected = current.snapshot.reconciliation.candidateSelection.selectedAssetKeys
        if (selected.isEmpty()) return false
        state = LocalImportUiState.ConfirmImport(current, selected)
        return true
    }

    fun cancelImportConfirmation() {
        val confirmation = state as? LocalImportUiState.ConfirmImport ?: return
        state = confirmation.previous
    }

    fun confirmRequestedImport(onConfirm: (Set<MediaStoreAssetKey>) -> Unit): Boolean {
        val confirmation = state as? LocalImportUiState.ConfirmImport ?: return false
        state = LocalImportUiState.Importing(
            folderPolicy = confirmation.folderPolicy,
            selectedAssetKeys = confirmation.selectedAssetKeys,
        )
        onConfirm(confirmation.selectedAssetKeys)
        return true
    }

    fun publishImportSuccess(importedCount: Int) {
        require(importedCount >= 0)
        state = LocalImportUiState.ImportSuccess(state.folderPolicy, importedCount)
    }

    fun publishPartialImportFailure(importedCount: Int, failedCount: Int, message: String) {
        require(importedCount >= 0 && failedCount > 0)
        state = LocalImportUiState.PartialImportFailure(
            folderPolicy = state.folderPolicy,
            importedCount = importedCount,
            failedCount = failedCount,
            message = message,
        )
    }

    fun publishImportStorageFailure(): Boolean {
        val importing = state as? LocalImportUiState.Importing ?: return false
        state = LocalImportUiState.ImportStorageFailure(importing.folderPolicy)
        return true
    }

    private fun selectableState(): LocalImportUiState.SelectableResults? =
        state as? LocalImportUiState.SelectableResults

    private inline fun updateSelectable(
        transform: (LocalImportUiState.SelectableResults) -> LocalImportUiState.SelectableResults,
    ) {
        val current = selectableState() ?: return
        state = transform(current)
    }
}

private fun LocalImportUiState.SelectableResults.withSelection(
    selection: CandidateSelection,
): LocalImportUiState.SelectableResults {
    val updated = snapshot.copy(
        reconciliation = snapshot.reconciliation.copy(candidateSelection = selection),
    )
    return when (this) {
        is LocalImportUiState.Results -> copy(snapshot = updated)
        is LocalImportUiState.PartialFailure -> copy(snapshot = updated)
    }
}

internal data class LocalImportCandidateRow(
    val assetKey: MediaStoreAssetKey,
    val title: String,
    val metadata: String,
    val status: String,
    val isSelectable: Boolean,
    val isSelected: Boolean,
)

internal data class LocalImportCandidateGroup(
    val folderLabel: String,
    val rows: List<LocalImportCandidateRow>,
)

internal fun LocalImportScanSnapshot.candidateGroups(): List<LocalImportCandidateGroup> {
    val selectedKeys = reconciliation.candidateSelection.selectedAssetKeys
    val grouped = linkedMapOf<String, MutableList<LocalImportCandidateRow>>()

    fun append(folderLabel: String, row: LocalImportCandidateRow) {
        grouped.getOrPut(folderLabel, ::mutableListOf).add(row)
    }

    reconciliation.candidates.forEach { candidate ->
        append(
            candidate.asset.folderDisplayLabel(),
            candidate.toPresentationRow(candidate.key in selectedKeys),
        )
    }
    reconciliation.importedAssets.forEach { imported ->
        val asset = imported.discoveredAsset
        append(
            asset?.folderDisplayLabel() ?: "已导入记录",
            imported.toPresentationRow(),
        )
    }
    return grouped.map { (folderLabel, rows) -> LocalImportCandidateGroup(folderLabel, rows) }
}

private fun ImportCandidate.toPresentationRow(selected: Boolean): LocalImportCandidateRow =
    LocalImportCandidateRow(
        assetKey = key,
        title = asset.displayTitle(),
        metadata = asset.displayMetadata(),
        status = eligibility.presentationReason(),
        isSelectable = isEligibleForSelection,
        isSelected = selected && isEligibleForSelection,
    )

private fun ReconciledImportedAsset.toPresentationRow(): LocalImportCandidateRow =
    LocalImportCandidateRow(
        assetKey = membership.assetKey,
        title = discoveredAsset?.displayTitle() ?: "不可用的已导入音频",
        metadata = discoveredAsset?.displayMetadata().orEmpty(),
        status = when (availability) {
            AssetAvailability.Available -> "已导入"
            AssetAvailability.VolumeUnavailable -> "已导入 · 存储卷不可用"
            AssetAvailability.Missing -> "已导入 · 文件当前不可用"
            is AssetAvailability.IneligibleDuration -> "已导入 · ${availability.rejection.label()}"
            AssetAvailability.UnsupportedFormat -> "已导入 · 不支持的格式"
            AssetAvailability.UnknownFormatSupport -> "已导入 · 格式未知"
            AssetAvailability.PlaybackFailed -> "已导入 · 暂时无法播放"
        },
        isSelectable = false,
        isSelected = false,
    )

private fun com.wenking.samoyedmusic.feature.localmusic.domain.EligibilityResult.presentationReason(): String {
    if (isEligible) return "可导入"
    return buildList {
        if (!folderIncluded) add("未包含在当前范围")
        (duration as? DurationEligibility.Rejected)?.let { add(it.reason.label()) }
        formatRejection?.let { add(it.label()) }
    }.joinToString(separator = " · ")
}

private fun DurationRejection.label(): String = when (this) {
    DurationRejection.Unknown -> "时长未知"
    is DurationRejection.Invalid -> "时长无效"
    is DurationRejection.TooShort -> "短于 1 分钟"
}

private fun FormatRejection.label(): String = when (this) {
    FormatRejection.Unsupported -> "不支持的格式"
    FormatRejection.Unknown -> "格式未知"
    FormatRejection.PlaybackFailed -> "暂时无法播放"
}

internal fun FolderCategory.label(): String = when (this) {
    FolderCategory.Music -> "音乐"
    FolderCategory.Download -> "下载"
    FolderCategory.Ringtones -> "铃声"
    FolderCategory.Notifications -> "通知"
    FolderCategory.Alarms -> "闹钟"
    FolderCategory.Recordings -> "录音"
    FolderCategory.Audiobooks -> "有声书"
    FolderCategory.Podcasts -> "播客"
    FolderCategory.Other -> "其他"
}

private fun DiscoveredAsset.folderDisplayLabel(): String =
    folderScope.relativePath?.trim()?.takeIf(String::isNotEmpty) ?: folderScope.category.label()

private fun DiscoveredAsset.displayTitle(): String =
    title?.trim()?.takeIf(String::isNotEmpty)
        ?: fileName?.trim()?.takeIf(String::isNotEmpty)
        ?: "未命名音频"

private fun DiscoveredAsset.displayMetadata(): String = buildList {
    artist?.trim()?.takeIf(String::isNotEmpty)?.let(::add)
    album?.trim()?.takeIf(String::isNotEmpty)?.let(::add)
    declaredFormat?.trim()?.takeIf(String::isNotEmpty)?.let(::add)
    durationMs?.takeIf { it > 0L }?.let { duration ->
        add("${duration / 60_000}:${((duration % 60_000) / 1_000).toString().padStart(2, '0')}")
    }
}.joinToString(separator = " · ")
