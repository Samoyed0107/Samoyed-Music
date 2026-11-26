package com.wenking.samoyedmusic.feature.localmusic

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.wenking.samoyedmusic.core.design.KcpConfirmActionRow
import com.wenking.samoyedmusic.core.design.KcpSpacing
import com.wenking.samoyedmusic.core.design.KcpTheme
import com.wenking.samoyedmusic.core.design.SoftMaterialLevel
import com.wenking.samoyedmusic.core.design.SoftRaisedBox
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

    Dialog(
        onDismissRequest = owner::close,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        SoftRaisedBox(
            shape = RoundedCornerShape(30.dp),
            level = SoftMaterialLevel.MyCardProminent,
            modifier = Modifier
                .widthIn(max = 560.dp)
                .fillMaxWidth(0.92f)
                .heightIn(min = 340.dp, max = 720.dp),
        ) {
            Column(
                Modifier.fillMaxWidth().padding(KcpSpacing.lg),
                verticalArrangement = Arrangement.spacedBy(KcpSpacing.md),
            ) {
                Box(Modifier.fillMaxWidth()) {
                    Text(
                        "扫描本地歌曲",
                        style = MaterialTheme.typography.titleLarge,
                        color = KcpTheme.colors.textPrimary,
                        fontWeight = FontWeight.Bold,
                        textAlign = TextAlign.Center,
                        modifier = Modifier
                            .align(Alignment.Center)
                            .padding(horizontal = 48.dp),
                    )
                    TextButton(
                        onClick = owner::close,
                        modifier = Modifier.align(Alignment.CenterEnd),
                    ) { Text("关闭") }
                }
                Text(
                    LOCAL_IMPORT_DURATION_EXPLANATION,
                    modifier = Modifier.fillMaxWidth(),
                    style = MaterialTheme.typography.bodyMedium,
                    color = KcpTheme.colors.textSecondary,
                    textAlign = TextAlign.Center,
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
            modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(KcpSpacing.sm),
        ) {
            LocalImportWarning("部分位置扫描失败", state.message)
            LocalImportResults(state.snapshot, owner, Modifier.fillMaxWidth().weight(1f, fill = false))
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
            modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(KcpSpacing.sm),
        ) {
            LocalImportScanSummaryText(state.snapshot.scanSummary(owner.selectedCount), Modifier.fillMaxWidth())
            LocalImportWarning(
                title = "发现了音频，但没有可导入歌曲",
                message = "以下音频因时长、格式或当前扫描范围而不可选择。",
            )
            LocalImportCandidateGroups(state.snapshot, owner, Modifier.fillMaxWidth().weight(1f, fill = false))
            OutlinedButton(
                onClick = owner::editFolderScope,
                shape = RoundedCornerShape(999.dp),
                modifier = Modifier.align(Alignment.CenterHorizontally),
            ) { Text("调整扫描范围") }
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
    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(KcpSpacing.sm)) {
        Text(
            "选择扫描范围",
            modifier = Modifier.fillMaxWidth(),
            style = MaterialTheme.typography.titleMedium,
            color = KcpTheme.colors.textPrimary,
            fontWeight = FontWeight.SemiBold,
            textAlign = TextAlign.Center,
        )
        Text(
            "更改范围只影响本次扫描，不会移除已经导入的歌曲。",
            modifier = Modifier.fillMaxWidth(),
            style = MaterialTheme.typography.bodyMedium,
            color = KcpTheme.colors.textSecondary,
            textAlign = TextAlign.Center,
        )
        LazyColumn(
            Modifier
                .fillMaxWidth()
                .weight(1f, fill = false)
                .heightIn(max = 320.dp)
                .clip(RoundedCornerShape(18.dp))
                .background(Color(0x66F1F5F9))
                .padding(horizontal = 12.dp, vertical = 6.dp),
        ) {
            items(FolderCategory.entries, key = FolderCategory::name) { category ->
                val checked = category in state.folderPolicy.enabledCategories
                Row(
                    Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .toggleable(
                            value = checked,
                            role = Role.Checkbox,
                            onValueChange = { onToggle(category) },
                        )
                        .padding(vertical = 8.dp, horizontal = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(KcpSpacing.sm),
                ) {
                    Checkbox(
                        checked = checked,
                        onCheckedChange = null,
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
            shape = RoundedCornerShape(999.dp),
            modifier = Modifier
                .align(Alignment.CenterHorizontally)
                .widthIn(min = 180.dp)
                .heightIn(min = 46.dp),
        ) { Text("开始扫描") }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun LocalImportResults(
    snapshot: LocalImportScanSnapshot,
    owner: LocalImportUiStateOwner,
    modifier: Modifier = Modifier,
) {
    val eligibleCount = snapshot.reconciliation.eligibleCandidates.size
    val allEligibleSelected = eligibleCount > 0 && owner.selectedCount == eligibleCount
    val summary = snapshot.scanSummary(owner.selectedCount)
    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(KcpSpacing.sm)) {
        LocalImportScanSummaryText(summary, Modifier.fillMaxWidth())
        FlowRow(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(12.dp, Alignment.CenterHorizontally),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            OutlinedButton(
                onClick = owner::editFolderScope,
                shape = RoundedCornerShape(999.dp),
            ) { Text("调整范围", maxLines = 1) }
            OutlinedButton(
                onClick = if (allEligibleSelected) owner::clearSelection else owner::selectAllCurrentResults,
                enabled = eligibleCount > 0,
                shape = RoundedCornerShape(999.dp),
            ) { Text(if (allEligibleSelected) "清除选择" else "全选当前可导入结果", maxLines = 1) }
        }
        LocalImportCandidateGroups(snapshot, owner, Modifier.fillMaxWidth().weight(1f, fill = false))
        Button(
            onClick = { owner.requestImportConfirmation() },
            enabled = owner.canConfirmImport,
            shape = RoundedCornerShape(999.dp),
            modifier = Modifier
                .align(Alignment.CenterHorizontally)
                .widthIn(min = 190.dp)
                .heightIn(min = 46.dp),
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
        textAlign = TextAlign.Center,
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
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                        if (row.metadata.isNotEmpty()) {
                            Text(
                                row.metadata,
                                style = MaterialTheme.typography.labelMedium,
                                color = KcpTheme.colors.textSecondary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                    Text(
                        row.status,
                        style = MaterialTheme.typography.labelMedium,
                        color = if (row.isSelectable) KcpTheme.colors.accent else KcpTheme.colors.textSecondary,
                        maxLines = 1,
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
    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(KcpSpacing.md)) {
        Text(
            "确认导入",
            modifier = Modifier.fillMaxWidth(),
            style = MaterialTheme.typography.titleMedium,
            color = KcpTheme.colors.textPrimary,
            fontWeight = FontWeight.SemiBold,
            textAlign = TextAlign.Center,
        )
        Text(
            "将 $selectedCount 首已选择歌曲加入本地音乐。未选择和不可导入的项目不会加入。",
            modifier = Modifier.fillMaxWidth(),
            style = MaterialTheme.typography.bodyLarge,
            color = KcpTheme.colors.textSecondary,
            textAlign = TextAlign.Center,
        )
        KcpConfirmActionRow(
            confirmLabel = "确认导入",
            destructive = false,
            onConfirm = onConfirm,
            onDismiss = onCancel,
        )
    }
}

@Composable
private fun LocalImportProgress(
    title: String,
    message: String,
    modifier: Modifier = Modifier,
) {
    Box(modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
        Column(
            modifier = Modifier.fillMaxWidth(),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(KcpSpacing.xs),
        ) {
            CircularProgressIndicator()
            Text(
                title,
                modifier = Modifier.fillMaxWidth(),
                color = KcpTheme.colors.textPrimary,
                fontWeight = FontWeight.Medium,
                textAlign = TextAlign.Center,
            )
            Text(
                message,
                modifier = Modifier.fillMaxWidth(),
                color = KcpTheme.colors.textSecondary,
                textAlign = TextAlign.Center,
            )
        }
    }
}

@Composable
private fun LocalImportWarning(title: String, message: String) {
    Column(
        modifier = Modifier.fillMaxWidth(),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(KcpSpacing.xs),
    ) {
        Text(
            title,
            modifier = Modifier.fillMaxWidth(),
            style = MaterialTheme.typography.titleMedium,
            color = KcpTheme.colors.textPrimary,
            fontWeight = FontWeight.SemiBold,
            textAlign = TextAlign.Center,
        )
        Text(
            message,
            modifier = Modifier.fillMaxWidth(),
            style = MaterialTheme.typography.bodyMedium,
            color = KcpTheme.colors.textSecondary,
            textAlign = TextAlign.Center,
        )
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
    Column(
        modifier = modifier.fillMaxWidth(),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(KcpSpacing.md),
    ) {
        LocalImportWarning(title, message)
        Button(
            onClick = onAction,
            shape = RoundedCornerShape(999.dp),
            modifier = Modifier.widthIn(min = 180.dp).heightIn(min = 46.dp),
        ) { Text(actionLabel) }
    }
}
