package com.wenking.samoyedmusic.feature.localmusic

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import com.wenking.samoyedmusic.core.design.GlassLevel
import com.wenking.samoyedmusic.core.design.KcpGlassSurface
import com.wenking.samoyedmusic.core.design.KcpRadii
import com.wenking.samoyedmusic.core.design.KcpSpacing
import com.wenking.samoyedmusic.core.design.KcpTheme
import com.wenking.samoyedmusic.feature.localmusic.domain.FolderCategory
import com.wenking.samoyedmusic.feature.localmusic.domain.FolderPolicy
import com.wenking.samoyedmusic.feature.localmusic.domain.MediaStoreAssetKey

@Composable
internal fun LocalImportSurface(
    owner: LocalImportUiStateOwner,
    onRequestPermission: () -> Unit,
    onOpenSettings: () -> Unit,
    onScanRequested: (FolderPolicy) -> Unit,
    onConfirmImport: (Set<MediaStoreAssetKey>) -> Unit,
) {
    if (!owner.isOpen) return

    Dialog(onDismissRequest = owner::close) {
        KcpGlassSurface(
            level = GlassLevel.Level2,
            shape = androidx.compose.foundation.shape.RoundedCornerShape(KcpRadii.xl),
            modifier = Modifier.fillMaxWidth().heightIn(min = 360.dp, max = 720.dp),
        ) {
            Column(
                Modifier.fillMaxWidth().padding(KcpSpacing.lg),
                verticalArrangement = Arrangement.spacedBy(KcpSpacing.md),
            ) {
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        "扫描本地歌曲",
                        style = MaterialTheme.typography.titleLarge,
                        color = KcpTheme.colors.textPrimary,
                        fontWeight = FontWeight.SemiBold,
                    )
                    TextButton(onClick = owner::close) { Text("关闭") }
                }
                Text(
                    LOCAL_IMPORT_DURATION_EXPLANATION,
                    style = MaterialTheme.typography.bodyMedium,
                    color = KcpTheme.colors.textSecondary,
                )
                LocalImportStateContent(
                    owner = owner,
                    onRequestPermission = onRequestPermission,
                    onOpenSettings = onOpenSettings,
                    onScanRequested = onScanRequested,
                    onConfirmImport = onConfirmImport,
                    modifier = Modifier.weight(1f, fill = false),
                )
            }
        }
    }
}

@Composable
private fun LocalImportStateContent(
    owner: LocalImportUiStateOwner,
    onRequestPermission: () -> Unit,
    onOpenSettings: () -> Unit,
    onScanRequested: (FolderPolicy) -> Unit,
    onConfirmImport: (Set<MediaStoreAssetKey>) -> Unit,
    modifier: Modifier = Modifier,
) {
    when (val state = owner.state) {
        is LocalImportUiState.PermissionNotRequested -> LocalImportMessage(
            title = "允许访问音频后开始扫描",
            message = "只会展示你明确选择范围内、符合导入条件的音频；扫描结果不会自动导入。",
            actionLabel = "允许访问音频",
            onAction = onRequestPermission,
            modifier = modifier,
        )
        is LocalImportUiState.PermissionDenied -> LocalImportMessage(
            title = if (state.denial == LocalImportPermissionDenial.Permanent) {
                "需要在系统设置中允许音频访问"
            } else {
                "未获得音频访问权限"
            },
            message = "没有权限时不会扫描设备音频，也不会更改本地音乐。",
            actionLabel = if (state.denial == LocalImportPermissionDenial.Permanent) {
                "前往设置"
            } else {
                "重新请求权限"
            },
            onAction = if (state.denial == LocalImportPermissionDenial.Permanent) {
                onOpenSettings
            } else {
                onRequestPermission
            },
            modifier = modifier,
        )
        is LocalImportUiState.FolderScope -> LocalImportFolderScope(
            state = state,
            onToggle = owner::toggleFolder,
            onStartScan = {
                owner.startScan()?.let(onScanRequested)
            },
            modifier = modifier,
        )
        is LocalImportUiState.Scanning -> LocalImportProgress(
            title = "正在扫描所选范围…",
            message = "候选歌曲会在扫描完成后分文件夹显示。",
            modifier = modifier,
        )
        is LocalImportUiState.Results -> LocalImportResults(
            snapshot = state.snapshot,
            owner = owner,
            modifier = modifier,
        )
        is LocalImportUiState.PartialFailure -> Column(
            modifier,
            verticalArrangement = Arrangement.spacedBy(KcpSpacing.sm),
        ) {
            LocalImportWarning("部分位置扫描失败", state.message)
            LocalImportResults(state.snapshot, owner, Modifier.fillMaxWidth())
        }
        is LocalImportUiState.Failure -> {
            val presentation = requireNotNull(state.outcomePresentationOrNull())
            LocalImportMessage(
                title = presentation.title,
                message = presentation.message,
                actionLabel = presentation.actionLabel,
                onAction = owner::editFolderScope,
                modifier = modifier,
            )
        }
        is LocalImportUiState.NoDiscoveredAudio -> LocalImportMessage(
            title = "没有发现音频",
            message = "当前扫描范围内没有发现音频。可以调整文件夹分类后重新扫描。",
            actionLabel = "调整扫描范围",
            onAction = owner::editFolderScope,
            modifier = modifier,
        )
        is LocalImportUiState.AllDiscoveredFiltered -> Column(
            modifier,
            verticalArrangement = Arrangement.spacedBy(KcpSpacing.sm),
        ) {
            LocalImportScanSummaryText(state.snapshot.scanSummary(owner.selectedCount))
            LocalImportWarning(
                title = "发现了音频，但没有可导入歌曲",
                message = "以下音频因时长、格式或当前扫描范围而不可选择。",
            )
            LocalImportCandidateGroups(state.snapshot, owner, Modifier.weight(1f, fill = false))
            OutlinedButton(onClick = owner::editFolderScope) { Text("调整扫描范围") }
        }
        is LocalImportUiState.ConfirmImport -> LocalImportConfirmation(
            selectedCount = state.selectedAssetKeys.size,
            onCancel = owner::cancelImportConfirmation,
            onConfirm = { owner.confirmRequestedImport(onConfirmImport) },
            modifier = modifier,
        )
        is LocalImportUiState.Importing -> LocalImportProgress(
            title = "正在导入所选歌曲…",
            message = "正在处理 ${state.selectedAssetKeys.size} 首已选择歌曲，请勿重复提交。",
            modifier = modifier,
        )
        is LocalImportUiState.ImportSuccess,
        is LocalImportUiState.PartialImportFailure,
        is LocalImportUiState.ImportStorageFailure,
        -> {
            val presentation = requireNotNull(state.outcomePresentationOrNull())
            LocalImportMessage(
                title = presentation.title,
                message = presentation.message,
                actionLabel = presentation.actionLabel,
                onAction = owner::close,
                modifier = modifier,
            )
        }
    }
}

@Composable
private fun LocalImportFolderScope(
    state: LocalImportUiState.FolderScope,
    onToggle: (FolderCategory) -> Unit,
    onStartScan: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(modifier, verticalArrangement = Arrangement.spacedBy(KcpSpacing.sm)) {
        Text(
            "选择扫描范围",
            style = MaterialTheme.typography.titleMedium,
            color = KcpTheme.colors.textPrimary,
            fontWeight = FontWeight.SemiBold,
        )
        Text(
            "更改范围只影响本次扫描，不会移除已经导入的歌曲。",
            style = MaterialTheme.typography.bodyMedium,
            color = KcpTheme.colors.textSecondary,
        )
        LazyColumn(Modifier.weight(1f, fill = false).heightIn(max = 360.dp)) {
            items(FolderCategory.entries, key = FolderCategory::name) { category ->
                Row(
                    Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(KcpSpacing.sm),
                ) {
                    Checkbox(
                        checked = category in state.folderPolicy.enabledCategories,
                        onCheckedChange = { onToggle(category) },
                    )
                    Text(
                        category.label(),
                        style = MaterialTheme.typography.bodyLarge,
                        color = KcpTheme.colors.textPrimary,
                    )
                }
            }
        }
        Button(
            onClick = onStartScan,
            enabled = state.folderPolicy.enabledCategories.isNotEmpty(),
        ) { Text("开始扫描") }
    }
}

@Composable
private fun LocalImportResults(
    snapshot: LocalImportScanSnapshot,
    owner: LocalImportUiStateOwner,
    modifier: Modifier = Modifier,
) {
    val eligibleCount = snapshot.reconciliation.eligibleCandidates.size
    val allEligibleSelected = eligibleCount > 0 && owner.selectedCount == eligibleCount
    val summary = snapshot.scanSummary(owner.selectedCount)
    Column(modifier, verticalArrangement = Arrangement.spacedBy(KcpSpacing.sm)) {
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            LocalImportScanSummaryText(summary, Modifier.weight(1f))
            Row {
                TextButton(onClick = owner::editFolderScope) { Text("调整范围") }
                TextButton(
                    onClick = if (allEligibleSelected) owner::clearSelection else owner::selectAllCurrentResults,
                    enabled = eligibleCount > 0,
                ) { Text(if (allEligibleSelected) "清除选择" else "全选当前可导入结果") }
            }
        }
        LocalImportCandidateGroups(snapshot, owner, Modifier.weight(1f, fill = false))
        Button(
            onClick = { owner.requestImportConfirmation() },
            enabled = owner.canConfirmImport,
        ) { Text("导入所选歌曲") }
    }
}

@Composable
private fun LocalImportScanSummaryText(
    summary: LocalImportScanSummary,
    modifier: Modifier = Modifier,
) {
    Text(
        summary.presentation,
        modifier = modifier,
        color = KcpTheme.colors.textPrimary,
        fontWeight = FontWeight.Medium,
    )
}

@Composable
private fun LocalImportCandidateGroups(
    snapshot: LocalImportScanSnapshot,
    owner: LocalImportUiStateOwner,
    modifier: Modifier = Modifier,
) {
    LazyColumn(modifier.heightIn(max = 430.dp)) {
        snapshot.candidateGroups().forEach { group ->
            item("folder-${group.folderLabel}") {
                Text(
                    group.folderLabel,
                    modifier = Modifier.padding(top = KcpSpacing.sm, bottom = KcpSpacing.xs),
                    style = MaterialTheme.typography.titleSmall,
                    color = KcpTheme.colors.textSecondary,
                    fontWeight = FontWeight.SemiBold,
                )
            }
            items(group.rows, key = { "${it.assetKey.volumeName}:${it.assetKey.mediaStoreId}" }) { row ->
                Row(
                    Modifier.fillMaxWidth().padding(vertical = KcpSpacing.xs),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(KcpSpacing.sm),
                ) {
                    Checkbox(
                        checked = row.isSelected,
                        enabled = row.isSelectable,
                        onCheckedChange = { owner.toggleCandidate(row.assetKey) },
                    )
                    Column(Modifier.weight(1f)) {
                        Text(
                            row.title,
                            style = MaterialTheme.typography.bodyLarge,
                            color = if (row.isSelectable) {
                                KcpTheme.colors.textPrimary
                            } else {
                                KcpTheme.colors.textSecondary
                            },
                        )
                        if (row.metadata.isNotEmpty()) {
                            Text(
                                row.metadata,
                                style = MaterialTheme.typography.labelMedium,
                                color = KcpTheme.colors.textSecondary,
                            )
                        }
                    }
                    Text(
                        row.status,
                        style = MaterialTheme.typography.labelMedium,
                        color = if (row.isSelectable) KcpTheme.colors.accent else KcpTheme.colors.textSecondary,
                    )
                }
            }
        }
    }
}

@Composable
private fun LocalImportConfirmation(
    selectedCount: Int,
    onCancel: () -> Unit,
    onConfirm: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(modifier, verticalArrangement = Arrangement.spacedBy(KcpSpacing.md)) {
        Text(
            "确认导入",
            style = MaterialTheme.typography.titleMedium,
            color = KcpTheme.colors.textPrimary,
            fontWeight = FontWeight.SemiBold,
        )
        Text(
            "将 $selectedCount 首已选择歌曲加入本地音乐。未选择和不可导入的项目不会加入。",
            style = MaterialTheme.typography.bodyLarge,
            color = KcpTheme.colors.textSecondary,
        )
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
            TextButton(onClick = onCancel) { Text("取消") }
            Button(onClick = onConfirm) { Text("确认导入") }
        }
    }
}

@Composable
private fun LocalImportProgress(
    title: String,
    message: String,
    modifier: Modifier = Modifier,
) {
    Box(modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            CircularProgressIndicator()
            Spacer(Modifier.padding(KcpSpacing.xs))
            Text(title, color = KcpTheme.colors.textPrimary, fontWeight = FontWeight.Medium)
            Text(message, color = KcpTheme.colors.textSecondary)
        }
    }
}

@Composable
private fun LocalImportWarning(title: String, message: String) {
    Column(verticalArrangement = Arrangement.spacedBy(KcpSpacing.xs)) {
        Text(
            title,
            style = MaterialTheme.typography.titleMedium,
            color = KcpTheme.colors.textPrimary,
            fontWeight = FontWeight.SemiBold,
        )
        Text(message, style = MaterialTheme.typography.bodyMedium, color = KcpTheme.colors.textSecondary)
    }
}

@Composable
private fun LocalImportMessage(
    title: String,
    message: String,
    actionLabel: String,
    onAction: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(modifier, verticalArrangement = Arrangement.spacedBy(KcpSpacing.md)) {
        LocalImportWarning(title, message)
        Button(onClick = onAction) { Text(actionLabel) }
    }
}
