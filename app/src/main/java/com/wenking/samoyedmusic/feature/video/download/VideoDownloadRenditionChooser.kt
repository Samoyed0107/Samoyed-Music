package com.wenking.samoyedmusic.feature.video.download

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import com.wenking.samoyedmusic.core.design.KcpConfirmActionRow
import com.wenking.samoyedmusic.core.design.KcpDownloadOptionCard
import com.wenking.samoyedmusic.core.design.KcpResponsiveChooserDialog

@Composable
fun VideoDownloadRenditionChooser(
    options: List<ExactRenditionOption>,
    onSelect: (ExactRenditionOption) -> Unit,
    onDismiss: () -> Unit,
) {
    var selected by remember(options) { mutableStateOf<ExactRenditionOption?>(null) }
    var submitted by remember(options) { mutableStateOf(false) }

    KcpResponsiveChooserDialog(
        title = "选择下载清晰度",
        onDismiss = onDismiss,
        optionsContent = {
            if (options.isEmpty()) {
                Text(
                    text = "当前视频暂无可下载清晰度",
                    style = MaterialTheme.typography.bodyLarge,
                    color = Color(0xFF64748B),
                    modifier = Modifier.padding(vertical = 20.dp),
                )
            } else {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .selectableGroup(),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    options.forEach { option ->
                        KcpDownloadOptionCard(
                            title = option.label,
                            selected = selected == option,
                            enabled = option.enabled,
                            clickable = option.enabled,
                            supportingText = if (!option.enabled) {
                                option.disabledReason?.takeIf(String::isNotBlank)
                            } else {
                                null
                            },
                            accessibilityStateDescription = if (!option.enabled) option.disabledReason else null,
                            useSelectableSemantics = true,
                            onClick = { selected = option },
                        )
                    }
                }
            }
        },
        footerActions = {
            KcpConfirmActionRow(
                confirmLabel = "下载",
                dismissLabel = "取消",
                confirmEnabled = selected?.enabled == true && !submitted,
                onConfirm = {
                    val exact = selected?.takeIf { it.enabled } ?: return@KcpConfirmActionRow
                    if (!submitted) {
                        submitted = true
                        onSelect(exact)
                    }
                },
                onDismiss = onDismiss,
            )
        },
    )
}
