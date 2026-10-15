package com.wenking.samoyedmusic.feature.video.download

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.RadioButton
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.Alignment
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import com.wenking.samoyedmusic.core.design.GlassLevel
import com.wenking.samoyedmusic.core.design.KcpGlassSurface
import com.wenking.samoyedmusic.core.design.KcpRadii
import com.wenking.samoyedmusic.core.design.KcpSpacing
import com.wenking.samoyedmusic.core.design.KcpTheme
import java.util.Locale

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun VideoDownloadRenditionChooser(
    options: List<ExactRenditionOption>,
    onSelect: (ExactRenditionOption) -> Unit,
    onDismiss: () -> Unit,
) {
    var selected by remember(options) { mutableStateOf<ExactRenditionOption?>(null) }
    var submitted by remember(options) { mutableStateOf(false) }
    val content: @Composable () -> Unit = {
        Column(
            Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(KcpSpacing.lg),
            verticalArrangement = Arrangement.spacedBy(KcpSpacing.xs),
        ) {
            Text("选择下载清晰度", style = MaterialTheme.typography.titleLarge)
            Column(Modifier.selectableGroup()) {
                options.forEach { option ->
                    Row(
                        modifier = Modifier.fillMaxWidth().selectable(
                            selected = selected == option,
                            enabled = option.enabled,
                            role = Role.RadioButton,
                            onClick = { selected = option },
                        ).padding(vertical = KcpSpacing.xs),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                    RadioButton(selected = selected == option, onClick = null, enabled = option.enabled)
                    Column(Modifier.fillMaxWidth()) {
                        Text(option.label, style = MaterialTheme.typography.titleMedium)
                        option.disabledReason?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
                        option.truthfulMetadataLine()?.let { metadata ->
                            Text(metadata, style = MaterialTheme.typography.bodySmall)
                        }
                    }
                }
            }
            }
            TextButton(
                onClick = {
                    val exact = selected?.takeIf { it.enabled } ?: return@TextButton
                    if (!submitted) {
                        submitted = true
                        onSelect(exact)
                    }
                },
                enabled = selected?.enabled == true && !submitted,
                modifier = Modifier.fillMaxWidth(),
            ) { Text("下载") }
        }
    }
    if (LocalConfiguration.current.screenWidthDp < 600) {
        ModalBottomSheet(
            onDismissRequest = onDismiss,
            sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
            containerColor = KcpTheme.colors.glassStrong,
        ) {
            content()
        }
    } else {
        Dialog(onDismissRequest = onDismiss) {
            KcpGlassSurface(
                level = GlassLevel.Level2,
                shape = RoundedCornerShape(KcpRadii.xl),
                modifier = Modifier.width(480.dp),
            ) {
                content()
            }
        }
    }
}

private fun ExactRenditionOption.truthfulMetadataLine(): String? {
    val evidence = buildList {
        rendition.codecFamily?.takeIf(String::isNotBlank)?.let(::add)
        rendition.containerFamily?.takeIf(String::isNotBlank)?.uppercase(Locale.ROOT)?.let(::add)
        val width = rendition.width?.takeIf { it > 0 }
        val height = rendition.height?.takeIf { it > 0 }
        if (width != null && height != null) add("${width}×${height}")
        rendition.filesize?.takeIf { it > 0L }?.let { bytes -> add(formatBytes(bytes)) }
    }
    return evidence.takeIf { it.isNotEmpty() }?.joinToString(" · ")
}

private fun formatBytes(bytes: Long): String = when {
    bytes >= 1024L * 1024L * 1024L -> String.format(Locale.US, "%.1f GB", bytes / (1024.0 * 1024.0 * 1024.0))
    bytes >= 1024L * 1024L -> String.format(Locale.US, "%.1f MB", bytes / (1024.0 * 1024.0))
    bytes >= 1024L -> String.format(Locale.US, "%.1f KB", bytes / 1024.0)
    else -> "$bytes B"
}
