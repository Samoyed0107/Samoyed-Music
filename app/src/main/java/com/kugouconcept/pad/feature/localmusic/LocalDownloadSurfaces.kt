package com.kugouconcept.pad.feature.localmusic

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import com.kugouconcept.pad.core.design.GlassLevel
import com.kugouconcept.pad.core.design.KcpGlassSurface
import com.kugouconcept.pad.core.design.KcpRadii
import com.kugouconcept.pad.core.design.KcpSpacing
import com.kugouconcept.pad.core.design.KcpTheme
import com.kugouconcept.pad.feature.library.components.CollectionPickerPresentation
import com.kugouconcept.pad.feature.library.components.LibrarySelectionMark

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun LocalPageMoreSurface(
    expanded: Boolean,
    presentation: CollectionPickerPresentation,
    onDismiss: () -> Unit,
    onAction: (LocalPageAction) -> Unit,
    modifier: Modifier = Modifier,
) {
    if (!expanded) return
    val content: @Composable () -> Unit = {
        LocalSurfaceTitle("本地音乐工具")
        LocalPageActionPolicy.visibleActions.forEach { action ->
            LocalActionRow(action.label, false) { onAction(action) }
        }
    }
    when (presentation) {
        CollectionPickerPresentation.AnchoredPopover -> Box(modifier) {
            DropdownMenu(
                expanded = true,
                onDismissRequest = onDismiss,
                modifier = Modifier.widthIn(min = 300.dp, max = 360.dp),
                containerColor = KcpTheme.colors.glassStrong,
                shape = RoundedCornerShape(KcpRadii.lg),
            ) { content() }
        }
        CollectionPickerPresentation.MediumModal -> LocalModal(onDismiss, 420.dp, content)
        CollectionPickerPresentation.CompactBottomSheet -> ModalBottomSheet(
            onDismissRequest = onDismiss,
            containerColor = KcpTheme.colors.glassStrong,
        ) { Column(Modifier.fillMaxWidth().padding(bottom = KcpSpacing.xl)) { content() } }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun LocalRowActionSurface(
    track: LocalDownloadTrack,
    actions: List<LocalRowAction>,
    presentation: CollectionPickerPresentation,
    onDismiss: () -> Unit,
    onAction: (LocalRowAction) -> Unit,
) {
    val content: @Composable () -> Unit = {
        LocalSurfaceTitle(track.title)
        actions.forEach { action ->
            LocalActionRow(action.label, action.destructive) { onAction(action) }
        }
    }
    when (presentation) {
        CollectionPickerPresentation.AnchoredPopover -> Box(
            Modifier.fillMaxSize().padding(end = 32.dp),
            contentAlignment = Alignment.CenterEnd,
        ) {
            DropdownMenu(
                expanded = true,
                onDismissRequest = onDismiss,
                modifier = Modifier.widthIn(min = 300.dp, max = 360.dp),
                containerColor = KcpTheme.colors.glassStrong,
                shape = RoundedCornerShape(KcpRadii.lg),
            ) { content() }
        }
        CollectionPickerPresentation.MediumModal -> LocalModal(onDismiss, 420.dp, content)
        CollectionPickerPresentation.CompactBottomSheet -> ModalBottomSheet(
            onDismissRequest = onDismiss,
            containerColor = KcpTheme.colors.glassStrong,
        ) { Column(Modifier.fillMaxWidth().padding(bottom = KcpSpacing.xl)) { content() } }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun LocalConfirmationSurface(
    request: LocalConfirmationRequest,
    presentation: CollectionPickerPresentation,
    onDismiss: () -> Unit,
    onConfirm: () -> Unit,
) {
    val content: @Composable () -> Unit = {
        Column(Modifier.padding(KcpSpacing.lg), verticalArrangement = Arrangement.spacedBy(KcpSpacing.md)) {
            Text(request.title, style = MaterialTheme.typography.titleLarge, color = KcpTheme.colors.textPrimary, fontWeight = FontWeight.SemiBold)
            Text(request.message, style = MaterialTheme.typography.bodyLarge, color = KcpTheme.colors.textSecondary)
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                TextButton(onClick = onDismiss) { Text("取消") }
                TextButton(onClick = onConfirm) { Text(request.confirmLabel, color = Color(0xFFD94B55)) }
            }
        }
    }
    if (presentation == CollectionPickerPresentation.CompactBottomSheet) {
        ModalBottomSheet(onDismissRequest = onDismiss, containerColor = KcpTheme.colors.glassStrong) { content() }
    } else {
        LocalModal(onDismiss, if (presentation == CollectionPickerPresentation.AnchoredPopover) 480.dp else 520.dp, content)
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun LocalRestoreSurface(
    tracks: List<LocalExternalTrack>,
    state: LocalRestoreState,
    presentation: CollectionPickerPresentation,
    onToggle: (String) -> Unit,
    onDismiss: () -> Unit,
    onRestore: () -> Unit,
) {
    val content: @Composable () -> Unit = {
        Column(Modifier.padding(KcpSpacing.lg), verticalArrangement = Arrangement.spacedBy(KcpSpacing.sm)) {
            Text("恢复歌曲", style = MaterialTheme.typography.titleLarge, color = KcpTheme.colors.textPrimary, fontWeight = FontWeight.SemiBold)
            Text("仅恢复此前从应用内本地音乐移除、且 Fake 数据中仍存在的歌曲。", style = MaterialTheme.typography.bodyMedium, color = KcpTheme.colors.textSecondary)
            if (tracks.isEmpty()) {
                Text("暂无可恢复歌曲", modifier = Modifier.padding(vertical = KcpSpacing.xl), color = KcpTheme.colors.textSecondary)
            } else {
                tracks.forEach { track ->
                    Row(
                        Modifier.fillMaxWidth().heightIn(min = 52.dp).clickable(role = Role.Checkbox) { onToggle(track.id) },
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(KcpSpacing.sm),
                    ) {
                        LibrarySelectionMark(track.id in state.selectedTrackIds, Modifier.size(20.dp))
                        Column(Modifier.weight(1f)) {
                            Text(track.title, color = KcpTheme.colors.textPrimary)
                            Text("${track.artist} · ${track.album}", style = MaterialTheme.typography.bodySmall, color = KcpTheme.colors.textSecondary)
                        }
                    }
                }
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                TextButton(onClick = onDismiss) { Text("取消") }
                Button(onClick = onRestore, enabled = state.selectedTrackIds.isNotEmpty()) {
                    Text("恢复 ${state.selectedTrackIds.size} 首")
                }
            }
        }
    }
    if (presentation == CollectionPickerPresentation.CompactBottomSheet) {
        ModalBottomSheet(onDismissRequest = onDismiss, containerColor = KcpTheme.colors.glassStrong) { content() }
    } else {
        LocalModal(onDismiss, if (presentation == CollectionPickerPresentation.AnchoredPopover) 520.dp else 560.dp, content)
    }
}

@Composable
internal fun LocalNoticeSurface(notice: String, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Stage 1 状态") },
        text = { Text(notice) },
        confirmButton = { TextButton(onClick = onDismiss) { Text("知道了") } },
        containerColor = KcpTheme.colors.glassStrong,
    )
}

@Composable
private fun LocalModal(onDismiss: () -> Unit, width: androidx.compose.ui.unit.Dp, content: @Composable () -> Unit) {
    Dialog(onDismissRequest = onDismiss) {
        KcpGlassSurface(
            level = GlassLevel.Level2,
            shape = RoundedCornerShape(KcpRadii.xl),
            modifier = Modifier.width(width).heightIn(max = 620.dp),
        ) { Column(Modifier.padding(vertical = KcpSpacing.sm)) { content() } }
    }
}

@Composable
private fun LocalSurfaceTitle(title: String) {
    Text(
        title,
        modifier = Modifier.padding(horizontal = KcpSpacing.lg, vertical = KcpSpacing.sm),
        style = MaterialTheme.typography.titleMedium,
        color = KcpTheme.colors.textPrimary,
        fontWeight = FontWeight.SemiBold,
    )
}

@Composable
private fun LocalActionRow(label: String, destructive: Boolean, onClick: () -> Unit) {
    Box(
        Modifier.fillMaxWidth().heightIn(min = 52.dp).clickable(role = Role.Button, onClick = onClick).padding(horizontal = KcpSpacing.lg),
        contentAlignment = Alignment.CenterStart,
    ) {
        Text(label, color = if (destructive) Color(0xFFD94B55) else KcpTheme.colors.textPrimary)
    }
}
