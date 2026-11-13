package com.wenking.samoyedmusic.feature.playlist

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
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
                PlaylistDownloadScope.WholePlaylist -> "为当前歌单已识别的 ${request.trackIds.size} 首歌曲选择统一音质"
                PlaylistDownloadScope.Selection -> "为已选 ${request.trackIds.size} 首歌曲选择统一音质"
            },
            modifier = Modifier.padding(horizontal = 24.dp, vertical = 4.dp),
            style = MaterialTheme.typography.bodyMedium.copy(fontSize = 13.sp),
            color = Color(0xFF64748B),
        )
        Spacer(Modifier.height(12.dp))
        if (state !is PlaylistDownloadQualityState.Content) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 24.dp, vertical = 28.dp),
                contentAlignment = Alignment.Center,
            ) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(
                        text = when (state) {
                            PlaylistDownloadQualityState.Idle,
                            PlaylistDownloadQualityState.Loading -> "正在查询可下载音质…"
                            PlaylistDownloadQualityState.Empty -> "当前歌曲没有共同可用的下载音质"
                            PlaylistDownloadQualityState.Error -> "下载音质查询失败，请重试"
                            is PlaylistDownloadQualityState.Content -> error("Handled above")
                        },
                        style = MaterialTheme.typography.bodyLarge,
                        color = Color(0xFF64748B),
                    )
                    if (state == PlaylistDownloadQualityState.Error) {
                        Spacer(Modifier.height(12.dp))
                        TextButton(onClick = onRetry) { Text("重试") }
                    }
                }
            }
        } else {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 24.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                options.forEach { option ->
                    val selectable = option.enabled || allowPendingSelection
                    val selected = selectable && option.quality == selectedQuality
                    val cardBg = if (selected) Color(0xF2F0F9FF) else if (selectable) Color(0xE5F7FBFF) else Color(0x66F1F5F9)
                    val cardBorder = if (selected) {
                        BorderStroke(1.5.dp, Color(0x8000A8FF))
                    } else if (selectable) {
                        BorderStroke(1.dp, Color(0xE5E0EBF5))
                    } else {
                        BorderStroke(1.dp, Color(0x40CBD5E1))
                    }

                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(18.dp))
                            .background(cardBg)
                            .border(cardBorder, RoundedCornerShape(18.dp))
                            .clickable(enabled = selectable, role = Role.RadioButton) {
                                onQualitySelected(option.quality)
                            }
                            .semantics { this.selected = selected }
                            .padding(horizontal = 20.dp, vertical = 14.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Column(
                            modifier = Modifier.weight(1f),
                            verticalArrangement = Arrangement.spacedBy(3.dp),
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                Text(
                                    text = option.label,
                                    style = MaterialTheme.typography.titleMedium.copy(
                                        fontSize = 16.sp,
                                        fontWeight = if (selected) FontWeight.Bold else FontWeight.SemiBold,
                                    ),
                                    color = if (selected) Color(0xFF0F1729) else if (selectable) Color(0xFF1E283B) else Color(0xFF94A3B8),
                                )
                                if (option.requiresPrivilege) {
                                    Box(
                                        modifier = Modifier
                                            .clip(RoundedCornerShape(4.dp))
                                            .background(Color(0xFFFEF08A))
                                            .padding(horizontal = 5.dp, vertical = 1.dp),
                                    ) {
                                        Text(
                                            text = "VIP",
                                            fontSize = 10.sp,
                                            fontWeight = FontWeight.Bold,
                                            color = Color(0xFF713F12),
                                        )
                                    }
                                }
                            }
                            if (option.requiresPrivilege) {
                                Text(
                                    "需会员权限的音质",
                                    style = MaterialTheme.typography.labelMedium.copy(fontSize = 12.sp),
                                    color = if (selected) Color(0xFF0284C7) else Color(0xFF64748B),
                                )
                            }
                            option.unavailableReason?.let { reason ->
                                Text(
                                    reason,
                                    style = MaterialTheme.typography.labelMedium.copy(fontSize = 12.sp),
                                    color = if (selected) Color(0xFF0284C7) else Color(0xFF64748B),
                                )
                            }
                            option.estimatedBytes?.let { bytes ->
                                Text(
                                    formatEstimatedDownloadSize(bytes),
                                    style = MaterialTheme.typography.bodyMedium.copy(fontSize = 12.sp),
                                    color = if (selected) Color(0xFF0284C7) else Color(0xFF64748B),
                                )
                            }
                        }

                        // Right Radio Control (Figma 1049:5683 / 1049:5684)
                        Box(
                            modifier = Modifier
                                .size(24.dp)
                                .clip(CircleShape)
                                .background(
                                    if (selected) Color(0xFF00A8FF)
                                    else if (selectable) Color(0xE5FFFFFF)
                                    else Color(0x66E2E8F0),
                                )
                                .then(
                                    if (!selected) {
                                        Modifier.border(
                                            BorderStroke(1.5.dp, if (selectable) Color(0xFFB8CCE5) else Color(0xFFCBD5E1)),
                                            CircleShape,
                                        )
                                    } else Modifier
                                ),
                            contentAlignment = Alignment.Center,
                        ) {
                            if (selected) {
                                Text(
                                    text = "✓",
                                    color = Color.White,
                                    fontSize = 13.sp,
                                    fontWeight = FontWeight.Bold,
                                )
                            }
                        }
                    }
                }
            }
        }
        if (showContentRetry) {
            Spacer(Modifier.height(8.dp))
            TextButton(
                onClick = onRetry,
                enabled = state != PlaylistDownloadQualityState.Loading,
                modifier = Modifier
                    .align(Alignment.End)
                    .padding(horizontal = 24.dp),
            ) { Text("重新验证") }
        }
        Spacer(Modifier.height(16.dp))
        PanelActions(
            confirmLabel = if (request.scope == PlaylistDownloadScope.WholePlaylist) "下载这些歌曲" else "下载已选歌曲",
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
    PlaylistGlassModalShell(
        windowWidthDp = windowWidthDp,
        maxWidth = 620.dp,
        onDismiss = onDismiss,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 28.dp, vertical = 24.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            // 1. Header Row (Figma 1016:5524)
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = "添加到歌单",
                    style = MaterialTheme.typography.titleLarge.copy(
                        fontSize = 22.sp,
                        fontWeight = FontWeight.Bold,
                    ),
                    color = Color(0xFF101828),
                )

                // Quick New Playlist Button (Figma 1016:5526)
                Surface(
                    modifier = Modifier
                        .height(34.dp)
                        .clickable(role = Role.Button, onClick = onCreatePlaylist),
                    shape = RoundedCornerShape(999.dp),
                    color = Color(0xF5FFFFFF),
                    border = BorderStroke(1.dp, Color(0x4D00A8FF)),
                    shadowElevation = 2.dp,
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 6.dp),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = "+",
                            color = Color(0xFF00A8FF),
                            fontSize = 16.sp,
                            fontWeight = FontWeight.Bold,
                        )
                        Text(
                            text = "新建歌单",
                            color = Color(0xFF00A8FF),
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Medium,
                        )
                    }
                }
            }

            // 2. Subtitle / Instruction (Figma 1016:5528)
            Text(
                text = if (selectedSongCount > 0) {
                    "选择一个或多个可编辑歌单 · 当前已选 $selectedSongCount 首歌曲"
                } else {
                    "选择一个或多个可编辑歌单"
                },
                style = MaterialTheme.typography.bodyMedium.copy(fontSize = 13.sp),
                color = Color(0xFF6E7C8F),
            )

            // 3. Playlist List (Figma 1017:5529)
            if (targets.isEmpty()) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(140.dp)
                        .background(Color(0xE5F7FBFF), RoundedCornerShape(16.dp))
                        .border(BorderStroke(1.dp, Color(0xE5E0EBF5)), RoundedCornerShape(16.dp)),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = "暂无可添加的自建歌单，可点击右上角新建歌单",
                        style = MaterialTheme.typography.bodyMedium.copy(fontSize = 14.sp),
                        color = Color(0xFF6E7C8F),
                    )
                }
            } else {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 360.dp)
                        .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    targets.forEach { target ->
                        val playlist = target.playlist
                        val fullyExisting = target.existingMembership == ExistingPlaylistMembership.All
                        val isSelected = target.pending || fullyExisting
                        val rowEnabled = !fullyExisting

                        Surface(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable(
                                    enabled = rowEnabled,
                                    role = Role.Checkbox,
                                ) { onTargetToggled(playlist.id) }
                                .semantics { this.selected = isSelected },
                            shape = RoundedCornerShape(16.dp),
                            color = when {
                                fullyExisting -> Color(0xA6F5F7FA)
                                target.pending -> Color(0xF2F2F9FF)
                                else -> Color(0xE5F7FBFF)
                            },
                            border = BorderStroke(
                                1.dp,
                                when {
                                    fullyExisting -> Color(0x99E0E8F0)
                                    target.pending -> Color(0xE5D9E8F7)
                                    else -> Color(0xE5E0EBF5)
                                },
                            ),
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 16.dp, vertical = 12.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Row(
                                    modifier = Modifier.weight(1f),
                                    horizontalArrangement = Arrangement.spacedBy(14.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    // Cover / Icon box (Figma 64x64)
                                    Box(
                                        modifier = Modifier
                                            .size(48.dp)
                                            .clip(RoundedCornerShape(10.dp))
                                            .background(
                                                Brush.linearGradient(
                                                    listOf(Color(0xFF5C8CB8), Color(0xFF4A749B))
                                                )
                                            ),
                                        contentAlignment = Alignment.Center,
                                    ) {
                                        Text(
                                            text = "♫",
                                            color = Color.White,
                                            fontSize = 20.sp,
                                        )
                                    }

                                    Column(
                                        modifier = Modifier.weight(1f),
                                        verticalArrangement = Arrangement.spacedBy(3.dp),
                                    ) {
                                        Text(
                                            text = playlist.title,
                                            style = MaterialTheme.typography.bodyLarge.copy(
                                                fontSize = 16.sp,
                                                fontWeight = FontWeight.Medium,
                                            ),
                                            color = if (fullyExisting) Color(0xFF94A3B8) else Color(0xFF101828),
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )

                                        val detailText = when (target.existingMembership) {
                                            ExistingPlaylistMembership.All -> "已包含全部歌曲"
                                            ExistingPlaylistMembership.Partial -> "${playlist.songCount ?: 0} 首 · 已包含部分；添加时补齐"
                                            ExistingPlaylistMembership.None -> "${playlist.songCount ?: 0} 首歌曲 · 可编辑"
                                        }
                                        Text(
                                            text = detailText,
                                            style = MaterialTheme.typography.bodySmall.copy(fontSize = 12.sp),
                                            color = if (fullyExisting) Color(0xFF94A3B8) else Color(0xFF6E7C8F),
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                    }
                                }

                                Spacer(Modifier.width(12.dp))

                                // Check / Selection indicator (Figma 1017:5537 / 1018:5558)
                                Box(
                                    modifier = Modifier
                                        .size(26.dp)
                                        .clip(CircleShape)
                                        .background(
                                            when {
                                                fullyExisting -> Color(0x66CCD6E0)
                                                target.pending -> Color(0xFF00A8FF)
                                                else -> Color(0xE5FFFFFF)
                                            }
                                        )
                                        .then(
                                            if (!target.pending && !fullyExisting) {
                                                Modifier.border(BorderStroke(1.5.dp, Color(0xFFB8CCE5)), CircleShape)
                                            } else if (fullyExisting) {
                                                Modifier.border(BorderStroke(1.dp, Color(0xFFCCD6E0)), CircleShape)
                                            } else Modifier
                                        ),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    if (target.pending) {
                                        Text(
                                            text = "✓",
                                            color = Color.White,
                                            fontSize = 14.sp,
                                            fontWeight = FontWeight.Bold,
                                        )
                                    } else if (fullyExisting) {
                                        Text(
                                            text = "—",
                                            color = Color(0xFF8C9BAE),
                                            fontSize = 12.sp,
                                            fontWeight = FontWeight.Bold,
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }

            // 4. Footer Row (Figma 1019:5575)
            val selectedCount = targets.count { it.pending }
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 4.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = if (selectedCount > 0) "已选择 $selectedCount 个歌单" else "未选择歌单",
                    style = MaterialTheme.typography.bodyLarge.copy(
                        fontSize = 15.sp,
                        fontWeight = FontWeight.Medium,
                    ),
                    color = Color(0xFF222D3D),
                )

                val confirmEnabled = selectedCount > 0
                Surface(
                    modifier = Modifier
                        .height(46.dp)
                        .clickable(
                            enabled = confirmEnabled,
                            role = Role.Button,
                            onClick = onConfirm,
                        ),
                    shape = RoundedCornerShape(999.dp),
                    color = if (confirmEnabled) Color(0xFF00A8FF) else Color(0x4D00A8FF),
                    border = BorderStroke(
                        1.dp,
                        if (confirmEnabled) Color(0x73B2E5FF) else Color(0x20B2E5FF),
                    ),
                    shadowElevation = if (confirmEnabled) 6.dp else 0.dp,
                ) {
                    Box(
                        modifier = Modifier.padding(horizontal = 36.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = "添加",
                            color = if (confirmEnabled) Color.White else Color(0xB3FFFFFF),
                            style = MaterialTheme.typography.bodyLarge.copy(
                                fontSize = 16.sp,
                                fontWeight = FontWeight.Bold,
                            ),
                        )
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun PlaylistGlassModalShell(
    windowWidthDp: Int,
    maxWidth: Dp,
    onDismiss: () -> Unit,
    content: @Composable ColumnScope.() -> Unit,
) {
    if (windowWidthDp < 600) {
        ModalBottomSheet(
            onDismissRequest = onDismiss,
            containerColor = Color(0xF5FFFFFF),
            shape = RoundedCornerShape(topStart = 32.dp, topEnd = 32.dp),
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 24.dp, vertical = 20.dp),
                content = content,
            )
        }
    } else {
        Dialog(
            onDismissRequest = onDismiss,
            properties = DialogProperties(usePlatformDefaultWidth = false),
        ) {
            Surface(
                modifier = Modifier
                    .widthIn(min = 400.dp, max = maxWidth)
                    .fillMaxWidth()
                    .padding(horizontal = 24.dp, vertical = 20.dp),
                shape = RoundedCornerShape(32.dp),
                color = Color(0xF5FFFFFF),
                border = BorderStroke(1.2.dp, Color(0xD9D7EBFF)),
                shadowElevation = 24.dp,
            ) {
                Column(
                    modifier = Modifier
                        .background(
                            Brush.verticalGradient(
                                listOf(
                                    Color(0xFFFFFFFF),
                                    Color(0xF5F8FCFF),
                                )
                            )
                        ),
                    content = content,
                )
            }
        }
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
    PlaylistGlassModalShell(
        windowWidthDp = windowWidthDp,
        maxWidth = 520.dp,
        onDismiss = onDismiss,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 36.dp, vertical = 32.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(28.dp),
        ) {
            Text(
                text = "新建歌单",
                style = MaterialTheme.typography.titleLarge.copy(
                    fontSize = 22.sp,
                    fontWeight = FontWeight.Bold,
                ),
                color = Color(0xFF101828),
            )

            Column(modifier = Modifier.fillMaxWidth()) {
                OutlinedTextField(
                    value = name,
                    onValueChange = onNameChange,
                    modifier = Modifier.fillMaxWidth(),
                    placeholder = {
                        Text(
                            text = "请输入歌单名称",
                            color = Color(0xFF8C9BAE),
                            style = MaterialTheme.typography.bodyLarge.copy(fontSize = 16.sp),
                        )
                    },
                    singleLine = true,
                    shape = RoundedCornerShape(16.dp),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedContainerColor = Color(0xF2F5F8FC),
                        unfocusedContainerColor = Color(0xF2F5F8FC),
                        focusedBorderColor = Color(0xFF00A8FF),
                        unfocusedBorderColor = Color(0xD9C7DBF0),
                        focusedTextColor = Color(0xFF101828),
                        unfocusedTextColor = Color(0xFF101828),
                        cursorColor = Color(0xFF00A8FF),
                    ),
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                    keyboardActions = KeyboardActions(
                        onDone = {
                            if (name.trim().isNotEmpty()) {
                                onConfirm()
                            }
                        }
                    ),
                    supportingText = {
                        if (name.isNotEmpty() && name.trim().isEmpty()) {
                            Text(
                                text = "歌单名称不能为空",
                                color = Color(0xFFF04545),
                                fontSize = 12.sp,
                                modifier = Modifier.padding(start = 4.dp, top = 2.dp),
                            )
                        }
                    },
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(20.dp, Alignment.CenterHorizontally),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Surface(
                    modifier = Modifier
                        .weight(1f, fill = false)
                        .widthIn(min = 130.dp, max = 180.dp)
                        .height(48.dp)
                        .clickable(role = Role.Button, onClick = onDismiss),
                    shape = RoundedCornerShape(999.dp),
                    color = Color(0xF5FFFFFF),
                    border = BorderStroke(1.dp, Color(0xCCCDDCEB)),
                    shadowElevation = 2.dp,
                ) {
                    Box(
                        contentAlignment = Alignment.Center,
                        modifier = Modifier.fillMaxSize(),
                    ) {
                        Text(
                            text = "取消",
                            color = Color(0xFF2A3545),
                            style = MaterialTheme.typography.bodyLarge.copy(
                                fontSize = 16.sp,
                                fontWeight = FontWeight.Medium,
                            ),
                        )
                    }
                }

                val confirmEnabled = name.trim().isNotEmpty()
                Surface(
                    modifier = Modifier
                        .weight(1f, fill = false)
                        .widthIn(min = 130.dp, max = 180.dp)
                        .height(48.dp)
                        .clickable(
                            enabled = confirmEnabled,
                            role = Role.Button,
                            onClick = onConfirm,
                        ),
                    shape = RoundedCornerShape(999.dp),
                    color = if (confirmEnabled) Color(0xFF00A8FF) else Color(0x4D00A8FF),
                    border = BorderStroke(
                        1.dp,
                        if (confirmEnabled) Color(0x73B2E5FF) else Color(0x20B2E5FF),
                    ),
                    shadowElevation = if (confirmEnabled) 6.dp else 0.dp,
                ) {
                    Box(
                        contentAlignment = Alignment.Center,
                        modifier = Modifier.fillMaxSize(),
                    ) {
                        Text(
                            text = "确定",
                            color = if (confirmEnabled) Color.White else Color(0xB3FFFFFF),
                            style = MaterialTheme.typography.bodyLarge.copy(
                                fontSize = 16.sp,
                                fontWeight = FontWeight.Bold,
                            ),
                        )
                    }
                }
            }
        }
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
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 24.dp, vertical = 18.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Text(
            text = title,
            style = MaterialTheme.typography.titleLarge.copy(
                fontWeight = FontWeight.Bold,
                fontSize = 20.sp,
            ),
            color = Color(0xFF0F1729),
        )
        Row(verticalAlignment = Alignment.CenterVertically) {
            trailingAction?.invoke()
            Box(
                modifier = Modifier
                    .size(34.dp)
                    .clip(CircleShape)
                    .background(Color(0xFFF1F5F9))
                    .clickable(
                        role = Role.Button,
                        onClick = onDismiss,
                    )
                    .semantics {
                        contentDescription = "关闭$title"
                    },
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = "✕",
                    fontSize = 13.sp,
                    color = Color(0xFF64748B),
                    fontWeight = FontWeight.Bold,
                )
            }
        }
    }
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
            .padding(horizontal = 24.dp, vertical = 12.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp, Alignment.End),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        OutlinedButton(
            onClick = onDismiss,
            shape = RoundedCornerShape(percent = 50),
            colors = ButtonDefaults.outlinedButtonColors(
                contentColor = Color(0xFF64748B),
            ),
            border = BorderStroke(1.dp, Color(0xFFCBD5E1)),
        ) {
            Text("取消", style = MaterialTheme.typography.labelLarge)
        }
        Button(
            enabled = confirmEnabled,
            onClick = onConfirm,
            shape = RoundedCornerShape(percent = 50),
            colors = ButtonDefaults.buttonColors(
                containerColor = if (destructive) Color(0xFFEF4444) else Color(0xFF00A8FF),
                disabledContainerColor = Color(0xFFE2E8F0),
                contentColor = Color.White,
                disabledContentColor = Color(0xFF94A3B8),
            ),
            elevation = ButtonDefaults.buttonElevation(
                defaultElevation = if (confirmEnabled) 4.dp else 0.dp,
            ),
        ) {
            Text(
                confirmLabel,
                fontWeight = FontWeight.SemiBold,
                style = MaterialTheme.typography.labelLarge,
            )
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
        Surface(
            shape = RoundedCornerShape(28.dp),
            color = Color(0xF5FFFFFF),
            border = BorderStroke(1.dp, Color(0xE5D1E5F7)),
            shadowElevation = 24.dp,
            modifier = Modifier
                .widthIn(min = 480.dp, max = 560.dp)
                .fillMaxWidth()
                .padding(horizontal = 24.dp, vertical = 20.dp),
        ) {
            Column(
                modifier = Modifier
                    .background(
                        Brush.verticalGradient(
                            listOf(
                                Color(0xFFFFFFFF),
                                Color(0xF8F9FDFF),
                            )
                        )
                    )
                    .padding(bottom = 12.dp),
                content = content,
            )
        }
    }
    if (windowWidthDp < 600) {
        ModalBottomSheet(
            onDismissRequest = onDismiss,
            containerColor = Color(0xF5FFFFFF),
            shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp),
        ) {
            Column(Modifier.fillMaxWidth().padding(bottom = 16.dp), content = content)
        }
    } else {
        Dialog(onDismissRequest = onDismiss) { panelContent() }
    }
}

internal fun formatEstimatedDownloadSize(bytes: Long): String {
    val megabytes = bytes.coerceAtLeast(0L) / (1024.0 * 1024.0)
    return "约 %.1f MB".format(java.util.Locale.US, megabytes)
}
