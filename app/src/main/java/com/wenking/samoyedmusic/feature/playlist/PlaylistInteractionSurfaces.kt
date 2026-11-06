package com.wenking.samoyedmusic.feature.playlist

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import com.wenking.samoyedmusic.core.design.GlassLevel
import com.wenking.samoyedmusic.core.design.KcpGlassSurface
import com.wenking.samoyedmusic.core.design.KcpRadii
import com.wenking.samoyedmusic.core.design.KcpSpacing
import com.wenking.samoyedmusic.core.design.KcpTheme
import com.wenking.samoyedmusic.core.model.AudioQuality
import com.wenking.samoyedmusic.feature.library.components.LibraryIcon
import com.wenking.samoyedmusic.feature.library.components.LibraryIconGraphic

@Composable
internal fun PlaylistDownloadQualitySurface(
    request: PlaylistDownloadRequest,
    state: PlaylistDownloadQualityState,
    selectedQuality: AudioQuality?,
    windowWidthDp: Int,
    onQualitySelected: (AudioQuality) -> Unit,
    onRetry: () -> Unit,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
    showContentRetry: Boolean = false,
    allowPendingSelection: Boolean = false,
) {
    val options = (state as? PlaylistDownloadQualityState.Content)?.options.orEmpty()
    PlaylistAdaptivePanel(windowWidthDp, onDismiss) {
        PanelHeader("选择下载音质", onDismiss)
        Text(
            text = when (request.scope) {
                PlaylistDownloadScope.WholePlaylist -> "为当前歌单的 ${request.trackIds.size} 首歌曲选择统一音质"
                PlaylistDownloadScope.Selection -> "为已选 ${request.trackIds.size} 首歌曲选择统一音质"
            },
            modifier = Modifier.padding(horizontal = KcpSpacing.lg, vertical = KcpSpacing.xs),
            style = MaterialTheme.typography.bodyMedium,
            color = KcpTheme.colors.textSecondary,
        )
        if (state !is PlaylistDownloadQualityState.Content) {
            Text(
                text = when (state) {
                    PlaylistDownloadQualityState.Idle,
                    PlaylistDownloadQualityState.Loading -> "正在查询可下载音质…"
                    PlaylistDownloadQualityState.Empty -> "当前歌曲没有共同可用的下载音质"
                    PlaylistDownloadQualityState.Error -> "下载音质查询失败，请重试"
                    is PlaylistDownloadQualityState.Content -> error("Handled above")
                },
                modifier = Modifier.padding(KcpSpacing.lg),
                style = MaterialTheme.typography.bodyLarge,
                color = KcpTheme.colors.textSecondary,
            )
            if (state == PlaylistDownloadQualityState.Error) {
                TextButton(onClick = onRetry) { Text("重试") }
            }
        } else {
            options.forEach { option ->
                val selectable = option.enabled || allowPendingSelection
                val selected = selectable && option.quality == selectedQuality
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable(enabled = selectable, role = Role.RadioButton) {
                            onQualitySelected(option.quality)
                        }
                        .semantics { this.selected = selected }
                        .padding(horizontal = KcpSpacing.lg, vertical = KcpSpacing.xs),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(KcpSpacing.sm),
                ) {
                    RadioButton(selected = selected, enabled = selectable, onClick = null)
                    Column(Modifier.weight(1f)) {
                        Text(
                            option.label,
                            style = MaterialTheme.typography.bodyLarge,
                            color = if (option.enabled) KcpTheme.colors.textPrimary else KcpTheme.colors.textSecondary,
                            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                        )
                        if (option.requiresPrivilege) {
                            Text(
                                "包含需会员权限的歌曲",
                                style = MaterialTheme.typography.labelMedium,
                                color = KcpTheme.colors.textSecondary,
                            )
                        }
                        option.unavailableReason?.let { reason ->
                            Text(
                                reason,
                                style = MaterialTheme.typography.labelMedium,
                                color = KcpTheme.colors.textSecondary,
                            )
                        }
                    }
                    option.estimatedBytes?.let { bytes ->
                        Text(
                            formatEstimatedDownloadSize(bytes),
                            style = MaterialTheme.typography.bodyMedium,
                            color = KcpTheme.colors.textSecondary,
                        )
                    }
                }
                HorizontalDivider(color = KcpTheme.colors.divider.copy(alpha = .55f))
            }
        }
        if (showContentRetry) {
            TextButton(
                onClick = onRetry,
                enabled = state != PlaylistDownloadQualityState.Loading,
                modifier = Modifier.align(Alignment.End).padding(horizontal = KcpSpacing.lg),
            ) { Text("重新验证") }
        }
        PanelActions(
            confirmLabel = if (request.scope == PlaylistDownloadScope.WholePlaylist) "下载整个歌单" else "下载已选歌曲",
            confirmEnabled = selectedQuality != null && options.any {
                it.quality == selectedQuality && it.enabled
            },
            onConfirm = onConfirm,
            onDismiss = onDismiss,
        )
    }
}

@Composable
internal fun PlaylistShareSurface(
    payload: PlaylistSharePayload,
    linkCopied: Boolean,
    windowWidthDp: Int,
    onCopyLink: () -> Unit,
    onSystemShare: () -> Unit,
    onDismiss: () -> Unit,
) {
    PlaylistAdaptivePanel(windowWidthDp, onDismiss) {
        PanelHeader("分享到", onDismiss)
        ShareActionRow(
            label = "复制链接",
            supporting = if (payload.isTemporary) "复制临时歌单链接" else "复制歌单链接",
            graphic = LibraryIconGraphic.Share,
            onClick = onCopyLink,
        )
        ShareActionRow(
            label = "系统分享",
            supporting = "通过 Android 系统分享",
            graphic = LibraryIconGraphic.Share,
            onClick = onSystemShare,
        )
        if (linkCopied) {
            Text(
                "链接已复制",
                modifier = Modifier
                    .align(Alignment.CenterHorizontally)
                    .padding(bottom = KcpSpacing.md),
                style = MaterialTheme.typography.bodyMedium,
                color = Color(0xFF2B8A57),
                fontWeight = FontWeight.Medium,
            )
        }
    }
}

@Composable
internal fun PlaylistAddToSurface(
    targets: List<PlaylistAddTargetState>,
    selectedSongCount: Int,
    windowWidthDp: Int,
    onTargetToggled: (String) -> Unit,
    onCreatePlaylist: () -> Unit,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
) {
    PlaylistAdaptivePanel(windowWidthDp, onDismiss) {
        PanelHeader(
            title = "添加到歌单",
            onDismiss = onDismiss,
            trailingAction = {
                TextButton(onClick = onCreatePlaylist) { Text("+ 新建歌单") }
            },
        )
        Text(
            "已选 $selectedSongCount 首",
            modifier = Modifier.padding(horizontal = KcpSpacing.lg, vertical = KcpSpacing.xs),
            style = MaterialTheme.typography.bodyMedium,
            color = KcpTheme.colors.textSecondary,
        )
        Column(
            Modifier
                .heightIn(max = 300.dp)
                .verticalScroll(rememberScrollState()),
        ) {
            targets.forEach { target ->
                val playlist = target.playlist
                val fullyExisting = target.existingMembership == ExistingPlaylistMembership.All
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable(
                            enabled = !fullyExisting,
                            role = Role.Checkbox,
                        ) { onTargetToggled(playlist.id) }
                        .semantics { this.selected = target.pending || fullyExisting }
                        .padding(horizontal = KcpSpacing.lg, vertical = KcpSpacing.xs),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Checkbox(
                        checked = target.pending || fullyExisting,
                        enabled = !fullyExisting,
                        onCheckedChange = null,
                    )
                    Spacer(Modifier.width(KcpSpacing.sm))
                    Column(Modifier.weight(1f)) {
                        Text(
                            playlist.title,
                            style = MaterialTheme.typography.bodyLarge,
                            color = KcpTheme.colors.textPrimary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        when (target.existingMembership) {
                            ExistingPlaylistMembership.All -> "已包含全部"
                            ExistingPlaylistMembership.Partial -> "已包含部分；添加时仅补齐缺少歌曲"
                            ExistingPlaylistMembership.None -> null
                        }?.let { membershipLabel ->
                            Text(
                                membershipLabel,
                                style = MaterialTheme.typography.labelMedium,
                                color = KcpTheme.colors.textSecondary,
                            )
                        }
                    }
                }
            }
        }
        PanelActions(
            confirmLabel = "添加",
            confirmEnabled = targets.any(PlaylistAddTargetState::pending),
            onConfirm = onConfirm,
            onDismiss = onDismiss,
        )
    }
}

@Composable
internal fun NewPlaylistSurface(
    name: String,
    windowWidthDp: Int,
    onNameChange: (String) -> Unit,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
) {
    PlaylistAdaptivePanel(windowWidthDp, onDismiss) {
        PanelHeader("新建歌单", onDismiss)
        OutlinedTextField(
            value = name,
            onValueChange = onNameChange,
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = KcpSpacing.lg, vertical = KcpSpacing.md),
            label = { Text("歌单名称") },
            singleLine = true,
            supportingText = {
                if (name.isNotEmpty() && name.trim().isEmpty()) {
                    Text("歌单名称不能为空")
                }
            },
        )
        PanelActions(
            confirmLabel = "创建",
            confirmEnabled = name.trim().isNotEmpty(),
            onConfirm = onConfirm,
            onDismiss = onDismiss,
        )
    }
}

@Composable
internal fun PlaylistRemovalConfirmationSurface(
    trackCount: Int,
    windowWidthDp: Int,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
) {
    PlaylistAdaptivePanel(windowWidthDp, onDismiss) {
        PanelHeader("从此歌单移除", onDismiss)
        Text(
            "确定从当前歌单移除已选 $trackCount 首歌曲吗？不会改动全局播放队列。",
            modifier = Modifier.padding(KcpSpacing.lg),
            style = MaterialTheme.typography.bodyLarge,
            color = KcpTheme.colors.textPrimary,
        )
        PanelActions(
            confirmLabel = "确认移除",
            confirmEnabled = trackCount > 0,
            destructive = true,
            onConfirm = onConfirm,
            onDismiss = onDismiss,
        )
    }
}

@Composable
internal fun PlaylistDeleteConfirmationSurface(
    playlistTitle: String,
    windowWidthDp: Int,
    confirmEnabled: Boolean,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
) {
    PlaylistAdaptivePanel(windowWidthDp, onDismiss) {
        PanelHeader("删除歌单", onDismiss)
        Text(
            "确定删除“$playlistTitle”吗？此操作会从当前账号删除该歌单。",
            modifier = Modifier.padding(KcpSpacing.lg),
            style = MaterialTheme.typography.bodyLarge,
            color = KcpTheme.colors.textPrimary,
        )
        PanelActions(
            confirmLabel = "确认删除",
            confirmEnabled = confirmEnabled,
            destructive = true,
            onConfirm = onConfirm,
            onDismiss = onDismiss,
        )
    }
}

@Composable
internal fun PlaylistFeedbackBanner(
    message: String,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
) {
    KcpGlassSurface(
        level = GlassLevel.Level1,
        shape = RoundedCornerShape(KcpRadii.lg),
        modifier = modifier.fillMaxWidth(),
    ) {
        Row(
            Modifier.padding(horizontal = KcpSpacing.md, vertical = KcpSpacing.xs),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(KcpSpacing.sm),
        ) {
            Text(
                message,
                modifier = Modifier.weight(1f),
                style = MaterialTheme.typography.bodyMedium,
                color = KcpTheme.colors.textPrimary,
            )
            TextButton(onClick = onDismiss) { Text("知道了") }
        }
    }
}

@Composable
private fun PanelHeader(
    title: String,
    onDismiss: () -> Unit,
    trailingAction: (@Composable () -> Unit)? = null,
) {
    Row(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = KcpSpacing.lg, vertical = KcpSpacing.md),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Text(
            title,
            style = MaterialTheme.typography.titleLarge,
            color = KcpTheme.colors.textPrimary,
            fontWeight = FontWeight.SemiBold,
        )
        Row(verticalAlignment = Alignment.CenterVertically) {
            trailingAction?.invoke()
            TextButton(
                onClick = onDismiss,
                modifier = Modifier.semantics {
                    role = Role.Button
                    contentDescription = "关闭$title"
                },
            ) { Text("关闭") }
        }
    }
    HorizontalDivider(color = KcpTheme.colors.divider)
}

@Composable
private fun ShareActionRow(
    label: String,
    supporting: String,
    graphic: LibraryIconGraphic,
    onClick: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = KcpSpacing.lg, vertical = KcpSpacing.md),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(KcpSpacing.md),
    ) {
        Box(Modifier.size(44.dp), contentAlignment = Alignment.Center) {
            LibraryIcon(graphic, KcpTheme.colors.accent, Modifier.size(25.dp))
        }
        Column(Modifier.weight(1f)) {
            Text(label, style = MaterialTheme.typography.bodyLarge, color = KcpTheme.colors.textPrimary, fontWeight = FontWeight.SemiBold)
            Text(supporting, style = MaterialTheme.typography.bodyMedium, color = KcpTheme.colors.textSecondary)
        }
        Text("›", style = MaterialTheme.typography.titleLarge, color = KcpTheme.colors.textSecondary)
    }
    HorizontalDivider(color = KcpTheme.colors.divider.copy(alpha = .55f))
}

@Composable
private fun PanelActions(
    confirmLabel: String,
    confirmEnabled: Boolean,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
    destructive: Boolean = false,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(KcpSpacing.lg),
        horizontalArrangement = Arrangement.spacedBy(KcpSpacing.sm, Alignment.End),
    ) {
        OutlinedButton(onClick = onDismiss) { Text("取消") }
        Button(enabled = confirmEnabled, onClick = onConfirm) {
            Text(confirmLabel, color = if (destructive) Color.White else Color.Unspecified)
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun PlaylistAdaptivePanel(
    windowWidthDp: Int,
    onDismiss: () -> Unit,
    content: @Composable ColumnScope.() -> Unit,
) {
    val panelContent: @Composable () -> Unit = {
        KcpGlassSurface(
            level = GlassLevel.Level2,
            shape = RoundedCornerShape(KcpRadii.xl),
            modifier = Modifier.width(500.dp),
        ) {
            Column(content = content)
        }
    }
    if (windowWidthDp < 600) {
        ModalBottomSheet(
            onDismissRequest = onDismiss,
            containerColor = KcpTheme.colors.glassStrong,
        ) {
            Column(Modifier.fillMaxWidth(), content = content)
        }
    } else {
        Dialog(onDismissRequest = onDismiss) { panelContent() }
    }
}

internal fun formatEstimatedDownloadSize(bytes: Long): String {
    val megabytes = bytes.coerceAtLeast(0L) / (1024.0 * 1024.0)
    return "约 %.1f MB".format(java.util.Locale.US, megabytes)
}
