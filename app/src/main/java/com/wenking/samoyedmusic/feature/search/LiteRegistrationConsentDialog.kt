package com.wenking.samoyedmusic.feature.search

import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import com.wenking.samoyedmusic.core.lite.LiteProductionRegistrationCoordinator
import com.wenking.samoyedmusic.core.lite.LiteProductionRegistrationResult
import com.wenking.samoyedmusic.core.lite.LiteRegistrationState
import kotlinx.coroutines.launch

/**
 * Real registration cannot run from installation, process startup, auth restore, or a
 * background retry. A human must explicitly confirm this once in the foreground.
 */
@Composable
internal fun LiteRegistrationConsentDialog(
    coordinator: LiteProductionRegistrationCoordinator,
    onDismiss: () -> Unit,
    onComplete: (LiteProductionRegistrationResult) -> Unit,
) {
    val scope = rememberCoroutineScope()
    val phase = remember(coordinator) { coordinator.preflight() }
    var busy by remember { mutableStateOf(false) }
    val allowed = phase == LiteRegistrationState.READY ||
        phase == LiteRegistrationState.PROVEN_UNSENT
    AlertDialog(
        onDismissRequest = { if (!busy) onDismiss() },
        title = { Text("初始化 Lite 设备身份") },
        text = {
            Text(when (phase) {
                LiteRegistrationState.READY ->
                    "将发送一次真实设备注册请求，并在服务端接受后保存 MID 和 DFID、刷新 Lite 登录验证（可能需要设备绑定请求）。不会清除个人数据。如结果未知，不会自动重发。"
                LiteRegistrationState.PROVEN_UNSENT ->
                    "上次注册仅在本地准备，尚未发送。确认后可废弃旧请求并发送一次新请求。"
                LiteRegistrationState.REGISTERED -> "设备已注册，可直接重试搜索。"
                else -> "存在已发送但结果未知或无法核实的注册尝试，不能安全地再次发送。"
            })
        },
        confirmButton = {
            TextButton(
                enabled = allowed && !busy,
                onClick = {
                    busy = true
                    scope.launch {
                        val result = coordinator.registerWithConsent(confirmedByHuman = true)
                        busy = false
                        onComplete(result)
                    }
                },
            ) { Text(if (busy) "处理中" else "确认并发送一次") }
        },
        dismissButton = {
            TextButton(onClick = onDismiss, enabled = !busy) { Text("取消") }
        },
    )
}
