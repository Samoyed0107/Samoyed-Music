package com.wenking.samoyedmusic.feature.localmusic

import androidx.compose.foundation.layout.Column
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.unit.dp
import com.wenking.samoyedmusic.core.design.KcpTheme
import com.wenking.samoyedmusic.feature.download.ManagedDownloadBatchResult
import com.wenking.samoyedmusic.feature.download.ManagedDownloadDeleteSummary
import com.wenking.samoyedmusic.feature.download.ManagedDownloadPlan

internal fun managedDownloadBatchNotice(result: ManagedDownloadBatchResult): String = buildList {
    if (result.newlyAdmittedCount > 0) add("已开始下载 ${result.newlyAdmittedCount} 首") else add("未开始新下载")
    if (result.notReadyCount > 0) add("正在恢复下载状态 ${result.notReadyCount} 首")
    if (result.alreadyDownloadedCount > 0) add("已下载 ${result.alreadyDownloadedCount} 首")
    if (result.alreadyManagedCount > 0) add("已在下载任务中 ${result.alreadyManagedCount} 首")
    if (result.notRequestableCount > 0) add("暂不可下载 ${result.notRequestableCount} 首")
    if (result.admissionFailedCount > 0) add("启动失败 ${result.admissionFailedCount} 首")
}.joinToString("；")

internal fun managedDownloadDeleteNotice(result: ManagedDownloadDeleteSummary): String = buildList {
    if (result.deletedCount > 0) add("已从下载列表移除 ${result.deletedCount} 首")
    if (result.failedCount > 0) add("删除失败 ${result.failedCount} 首")
    if (result.notFoundCount > 0) add("已不在下载列表 ${result.notFoundCount} 首")
    if (isEmpty()) add("没有可删除的下载")
}.joinToString("；")

internal data class ManagedBatchDownloadConfirmationModel(
    val lines: List<String>,
    val secondaryLines: Set<String>,
    val confirmLabel: String?,
    val dismissLabel: String,
)

internal fun managedBatchDownloadConfirmationModel(plan: ManagedDownloadPlan): ManagedBatchDownloadConfirmationModel {
    val secondaryLines = linkedSetOf<String>()
    val lines = buildList {
        add("已选择 ${plan.selectedCount} 首")
        when {
            !plan.isRootReady -> add("正在恢复下载状态，请稍候")
            plan.isAllDownloaded -> add("所选歌曲均已下载")
            else -> {
                add("可下载 ${plan.eligibleMissingCount} 首")
                if (plan.alreadyDownloadedCount > 0) add("已下载 ${plan.alreadyDownloadedCount} 首，将自动跳过")
                val downloadingCount = plan.activeCount - plan.deletingCount
                if (downloadingCount > 0) add("正在下载 $downloadingCount 首")
                if (plan.deletingCount > 0) add("正在删除 ${plan.deletingCount} 首")
                if (plan.pausedCount > 0) add("已暂停 ${plan.pausedCount} 首")
                val downloadFailedCount = plan.failedCount - plan.deleteFailedCount
                if (downloadFailedCount > 0) add("下载失败 $downloadFailedCount 首，可单独重试")
                if (plan.deleteFailedCount > 0) add("删除失败 ${plan.deleteFailedCount} 首，可单独重试")
                if (plan.missingCount > 0) add("文件缺失 ${plan.missingCount} 首，可重新下载")
                if (plan.unverifiedCount > 0) add("下载记录待验证 ${plan.unverifiedCount} 首")
                if (plan.unavailableCount > 0) {
                    val line = "暂不可下载 ${plan.unavailableCount} 首"
                    add(line)
                    secondaryLines += line
                }
            }
        }
    }
    return ManagedBatchDownloadConfirmationModel(
        lines = lines,
        secondaryLines = secondaryLines,
        confirmLabel = if (plan.isEnabled) "将开始下载 ${plan.eligibleMissingCount} 首" else null,
        dismissLabel = if (plan.isEnabled) "取消" else "关闭",
    )
}

@Composable
fun ManagedBatchDownloadConfirmation(
    plan: ManagedDownloadPlan,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
) {
    val model = managedBatchDownloadConfirmationModel(plan)
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("下载所选歌曲") },
        text = {
            Column(verticalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(6.dp)) {
                model.lines.forEach { line ->
                    if (line in model.secondaryLines) {
                        Text(
                            line,
                            color = KcpTheme.colors.textSecondary,
                            style = MaterialTheme.typography.bodyMedium,
                        )
                    } else {
                        Text(line)
                    }
                }
            }
        },
        confirmButton = {
            model.confirmLabel?.let { label ->
                Button(onClick = onConfirm) { Text(label) }
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(model.dismissLabel) }
        },
    )
}
