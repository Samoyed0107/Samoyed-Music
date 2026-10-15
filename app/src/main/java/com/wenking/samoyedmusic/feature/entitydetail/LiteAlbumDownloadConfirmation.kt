package com.wenking.samoyedmusic.feature.entitydetail

import androidx.compose.foundation.layout.Column
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import com.wenking.samoyedmusic.data.remote.kugou.download.KugouDownloadQualityCapabilityRepository
import com.wenking.samoyedmusic.feature.download.*

@Composable
internal fun LiteAlbumDownloadConfirmation(
    candidates: List<LiteAlbumDownloadCandidate>,
    onConfirm: (List<LiteAlbumDownloadCandidate>) -> Unit,
    onDismiss: () -> Unit,
) {
    val repository = remember { KugouDownloadQualityCapabilityRepository() }
    var checks by remember(candidates) { mutableStateOf<List<LiteAlbumDownloadCheck>?>(null) }
    var retry by remember(candidates) { mutableIntStateOf(0) }
    LaunchedEffect(candidates, retry) {
        checks = null
        checks = candidates.map { checkLiteAlbumStandardDownload(it, repository) }
    }
    val free = candidates.filterIndexed { index, _ ->
        (checks?.getOrNull(index) as? LiteAlbumDownloadCheck.Verified)?.access == DownloadAccess.Free
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("下载标准音质") },
        text = {
            Column {
                if (checks == null) Text("正在查询下载权限…") else {
                    Text("可下载 ${free.size} 首")
                    val verified = checks.orEmpty().filterIsInstance<LiteAlbumDownloadCheck.Verified>()
                    val vip = verified.count { it.access == DownloadAccess.VipRequired }
                    val auth = verified.count { it.access == DownloadAccess.AuthRequired }
                    val unavailable = verified.size - free.size - vip - auth
                    val failed = checks.orEmpty().count { it is LiteAlbumDownloadCheck.Failure }
                    if (vip > 0) Text("需 VIP：$vip 首")
                    if (auth > 0) Text("需登录：$auth 首")
                    if (unavailable > 0) Text("暂不可用：$unavailable 首")
                    if (failed > 0) Text("未验证：$failed 首")
                }
            }
        },
        confirmButton = {
            TextButton(enabled = free.isNotEmpty(), onClick = { onConfirm(free) }) { Text("下载") }
        },
        dismissButton = {
            Column {
                TextButton(onClick = { retry++ }) { Text("重试") }
                TextButton(onClick = onDismiss) { Text("取消") }
            }
        },
    )
}
