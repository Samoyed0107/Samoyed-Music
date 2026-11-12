package com.wenking.samoyedmusic.feature.songaction

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.sp
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.foundation.layout.heightIn
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.disabled
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupPositionProvider
import androidx.compose.ui.window.PopupProperties
import com.wenking.samoyedmusic.core.design.GlassLevel
import com.wenking.samoyedmusic.core.design.KcpGlassSurface
import com.wenking.samoyedmusic.core.design.KcpRadii
import com.wenking.samoyedmusic.core.design.KcpSpacing
import com.wenking.samoyedmusic.core.design.KcpTheme

/** Shared App UI callback wiring, including dispatch-time and confirmation-time authorization. */
@Composable
fun PlayerMoreActionSurface(
    request: PlayerMoreActionRequest,
    handlers: SongActionHandlers,
    onDismiss: () -> Unit,
    onQualityRequested: () -> Unit,
) {
    SongOverflowSurface(
        title = request.title,
        anchor = request.anchor,
        actions = playerMoreActionsFor(request),
        onAction = { action ->
            onDismiss()
            if (action.id == SongActionId.Quality) onQualityRequested()
            else dispatchSongAction(action, request, handlers)
        },
        onDismiss = onDismiss,
    )
}

@Composable
fun ProviderNativeSongOverflowSurface(
    request: ProviderNativeSongActionRequest,
    handlers: ProviderNativeSongActionHandlers,
    onDismiss: () -> Unit,
) {
    SongOverflowSurface(
        title = request.title,
        anchor = request.anchor,
        actions = providerNativeSongActionsFor(request),
        onAction = { action ->
            onDismiss()
            dispatchProviderNativeSongAction(action, request, handlers)
        },
        onDismiss = onDismiss,
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SongOverflowSurface(
    request: SongActionRequest,
    actions: List<SongAction>,
    onAction: (SongAction) -> Unit,
    onDismiss: () -> Unit,
) = SongOverflowSurface(
    title = request.song.title,
    anchor = request.anchor,
    actions = actions,
    onAction = onAction,
    onDismiss = onDismiss,
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SongOverflowSurface(
    title: String,
    anchor: SongOverflowAnchor?,
    actions: List<SongAction>,
    onAction: (SongAction) -> Unit,
    onDismiss: () -> Unit,
) {
    val windowWidthPx = LocalWindowInfo.current.containerSize.width
    val compact = with(LocalDensity.current) { windowWidthPx.toDp() < 600.dp }
    val content: @Composable () -> Unit = {
        Column(
            Modifier
                .widthIn(min = 280.dp, max = 340.dp)
                .padding(vertical = 12.dp, horizontal = 12.dp)
                .semantics {
                    paneTitle = title
                    contentDescription = "歌曲操作: $title"
                },
        ) {
            // Note: In floating popover (Pad), visible title header is removed to match Figma 1049:5616
            // component authority (no duplicate header in floating menu). Spoken semantics preserved above.
            actions.forEachIndexed { index, action ->
                if (index > 0 && actions[index - 1].group != action.group) {
                    HorizontalDivider(
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 5.dp),
                        color = Color(0xD9DBEBF5),
                        thickness = 1.dp,
                    )
                }
                SongActionRow(action = action, onClick = { onAction(action) })
            }
        }
    }

    if (compact || anchor == null) {
        ModalBottomSheet(
            onDismissRequest = onDismiss,
            containerColor = Color(0xF5FFFFFF),
            shape = RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp),
        ) {
            Column(
                Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 12.dp)
                    .padding(bottom = KcpSpacing.xl)
            ) {
                // In compact BottomSheet, show a clean subtle title for clarity on small screens
                Text(
                    text = title,
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                    style = MaterialTheme.typography.titleMedium.copy(
                        fontWeight = FontWeight.SemiBold,
                        fontSize = 15.sp,
                    ),
                    color = Color(0xFF141F33),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                HorizontalDivider(color = Color(0xD9DBEBF5), thickness = 1.dp)
                Spacer(modifier = Modifier.height(6.dp))
                content()
            }
        }
    } else {
        val marginPx = with(LocalDensity.current) { KcpSpacing.sm.roundToPx() }
        Popup(
            popupPositionProvider = SongOverflowPopupPositionProvider(anchor, marginPx),
            onDismissRequest = onDismiss,
            properties = PopupProperties(focusable = true, dismissOnBackPress = true, dismissOnClickOutside = true),
        ) {
            KcpGlassSurface(
                level = GlassLevel.Level2,
                shape = RoundedCornerShape(20.dp),
                modifier = Modifier
                    .shadow(
                        elevation = 16.dp,
                        shape = RoundedCornerShape(20.dp),
                        ambientColor = Color(0x1A142E52),
                        spotColor = Color(0x1400A8FF),
                    )
                    .border(1.dp, Color(0xD9D1E6F7), RoundedCornerShape(20.dp)),
                content = content,
            )
        }
    }
}

private class SongOverflowPopupPositionProvider(
    private val anchor: SongOverflowAnchor,
    private val marginPx: Int,
) : PopupPositionProvider {
    override fun calculatePosition(
        anchorBounds: IntRect,
        windowSize: IntSize,
        layoutDirection: LayoutDirection,
        popupContentSize: IntSize,
    ): IntOffset {
        val (x, y) = anchor.popupPosition(
            windowWidth = windowSize.width,
            windowHeight = windowSize.height,
            popupWidth = popupContentSize.width,
            popupHeight = popupContentSize.height,
            margin = marginPx,
        )
        return IntOffset(x, y)
    }
}

@Composable
private fun SongActionRow(
    action: SongAction,
    onClick: () -> Unit,
) {
    if (action.id == SongActionId.Favorite) {
        // I01 explicit user override: remove visible favorite/cancel-favorite textual label entirely.
        // Use the typed, account-scoped relationship state, not localized label wording.
        I01SongActionFavoriteRow(
            action = action,
            onClick = onClick,
            isFavorite = action.favoriteHeartIsFilledOrNull(),
        )
        return
    }

    val interactionModifier = if (action.enabled) {
        Modifier
            .clip(RoundedCornerShape(12.dp))
            .background(Color(0x59F0F9FF))
            .clickable(role = Role.Button, onClick = onClick)
    } else {
        Modifier
            .clip(RoundedCornerShape(12.dp))
            .background(Color(0x2EF0F9FF))
    }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .padding(vertical = 3.dp)
            .then(interactionModifier)
            .semantics {
                role = Role.Button
                contentDescription = action.label
                if (!action.enabled) disabled()
            }
            .padding(horizontal = 14.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Box(
            modifier = Modifier.size(28.dp),
            contentAlignment = Alignment.Center,
        ) {
            val iconTint = if (action.enabled) Color(0xD91F2E47) else Color(0x591F2E47)
            Text(
                text = when (action.id) {
                    SongActionId.PlayNext -> "♪"
                    SongActionId.AddToPlaylist -> "✣"
                    SongActionId.Download, SongActionId.DownloadToLocal, SongActionId.CloudDownloadOriginal -> "⇩"
                    SongActionId.Share -> "↗"
                    SongActionId.SongInfo -> "ⓘ"
                    SongActionId.Quality -> "♫"
                    else -> "•"
                },
                fontSize = 17.sp,
                fontWeight = FontWeight.Medium,
                color = iconTint,
            )
        }
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = action.label,
                style = MaterialTheme.typography.bodyMedium.copy(
                    fontSize = 15.sp,
                    fontWeight = FontWeight.Medium,
                ),
                color = when {
                    !action.enabled -> Color(0xFF64748B)
                    action.destructive -> Color(0xFFD94B55)
                    else -> Color(0xFF141F33)
                },
            )
            action.supportingText?.let { supportingText ->
                Text(
                    text = supportingText,
                    style = MaterialTheme.typography.labelSmall.copy(fontSize = 11.sp),
                    color = Color(0xFF64748B),
                )
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SongInformationSurface(
    information: SongInformation,
    onDismiss: () -> Unit,
) {
    val windowWidthPx = LocalWindowInfo.current.containerSize.width
    val compact = with(LocalDensity.current) { windowWidthPx.toDp() < 600.dp }
    val content: @Composable () -> Unit = {
        KcpGlassSurface(
            level = GlassLevel.Level2,
            shape = RoundedCornerShape(KcpRadii.lg),
            modifier = if (compact) Modifier.fillMaxWidth() else Modifier.widthIn(min = 420.dp, max = 560.dp),
        ) {
            Column(
                Modifier.fillMaxWidth().padding(KcpSpacing.xl),
                verticalArrangement = Arrangement.spacedBy(KcpSpacing.md),
            ) {
                Text(
                    text = "歌曲信息",
                    style = MaterialTheme.typography.headlineSmall,
                    color = KcpTheme.colors.textPrimary,
                    fontWeight = FontWeight.SemiBold,
                )
                information.fields.forEach { field ->
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.Top) {
                        Text(
                            text = field.label,
                            modifier = Modifier.width(112.dp),
                            style = MaterialTheme.typography.bodyMedium,
                            color = KcpTheme.colors.textSecondary,
                        )
                        Text(
                            text = field.value,
                            modifier = Modifier.weight(1f),
                            style = MaterialTheme.typography.bodyLarge,
                            color = KcpTheme.colors.textPrimary,
                        )
                    }
                }
                Spacer(Modifier.height(KcpSpacing.xs))
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                    TextButton(onClick = onDismiss) { Text("关闭") }
                }
            }
        }
    }
    if (compact) {
        ModalBottomSheet(
            onDismissRequest = onDismiss,
            containerColor = KcpTheme.colors.glassStrong,
        ) { content() }
    } else {
        Dialog(onDismissRequest = onDismiss, content = content)
    }
}

@Composable
fun SongActionConfirmationSurface(
    action: SongAction,
    songTitle: String,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
) {
    val message = songActionConfirmationMessage(action, songTitle)
    Dialog(onDismissRequest = onDismiss) {
        KcpGlassSurface(
            level = GlassLevel.Level2,
            shape = RoundedCornerShape(KcpRadii.lg),
            modifier = Modifier.widthIn(min = 420.dp, max = 520.dp),
        ) {
            Column(
                Modifier.fillMaxWidth().padding(KcpSpacing.xl),
                verticalArrangement = Arrangement.spacedBy(KcpSpacing.md),
            ) {
                Text(
                    text = action.label,
                    style = MaterialTheme.typography.titleLarge,
                    color = KcpTheme.colors.textPrimary,
                    fontWeight = FontWeight.SemiBold,
                )
                Text(message, style = MaterialTheme.typography.bodyLarge, color = KcpTheme.colors.textSecondary)
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                    TextButton(onClick = onDismiss) { Text("取消") }
                    TextButton(onClick = onConfirm) {
                        Text(
                            songActionConfirmationLabel(action),
                            color = if (action.destructive) Color(0xFFD94B55) else KcpTheme.colors.accent,
                        )
                    }
                }
            }
        }
    }
}
