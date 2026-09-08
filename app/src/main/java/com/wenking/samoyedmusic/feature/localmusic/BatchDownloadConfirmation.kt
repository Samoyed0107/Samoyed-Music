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

@Composable
fun Stage1BatchDownloadConfirmation(
    plan: Stage1DownloadPlan,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("下载所选歌曲") },
        text = {
            Column(verticalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(6.dp)) {
                Text("已选择 ${plan.selectedCount} 首")
                when {
                    plan.isAllDownloaded -> Text("所选歌曲均已下载")
                    else -> {
                        Text("可下载 ${plan.eligibleMissingCount} 首")
                        if (plan.alreadyDownloadedCount > 0) {
                            Text("已下载 ${plan.alreadyDownloadedCount} 首，将自动跳过")
                        }
                        if (plan.unavailableCount > 0) {
                            Text(
                                "暂不可下载 ${plan.unavailableCount} 首",
                                color = KcpTheme.colors.textSecondary,
                                style = MaterialTheme.typography.bodyMedium,
                            )
                        }
                    }
                }
            }
        },
        confirmButton = {
            if (plan.isEnabled) {
                Button(onClick = onConfirm) { Text("下载 ${plan.eligibleMissingCount} 首") }
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(if (plan.isEnabled) "取消" else "关闭") }
        },
    )
}
