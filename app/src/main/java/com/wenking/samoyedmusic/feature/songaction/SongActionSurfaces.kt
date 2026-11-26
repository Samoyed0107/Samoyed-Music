package com.wenking.samoyedmusic.feature.songaction

import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupPositionProvider
import androidx.compose.ui.window.PopupProperties
import com.wenking.samoyedmusic.core.design.GlassLevel
import com.wenking.samoyedmusic.core.design.KcpGlassSurface
import com.wenking.samoyedmusic.core.design.KcpRadii
import com.wenking.samoyedmusic.core.design.KcpSpacing
import com.wenking.samoyedmusic.core.design.KcpTheme
import com.wenking.samoyedmusic.core.design.MilkyPopoverDefaults
import com.wenking.samoyedmusic.core.design.MilkyPopoverDivider
import com.wenking.samoyedmusic.core.design.MilkyRaisedPopoverCard
import com.wenking.samoyedmusic.core.design.MilkySheetDragHandle
import com.wenking.samoyedmusic.core.design.rememberMilkyPopoverWindowBounds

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
    val bounds = rememberMilkyPopoverWindowBounds()
    // Preserve Phone's bottom sheet in wide landscape while retaining Pad popup in regular windows.
    // smallestScreenWidthDp describes the actual device across rotation (unlike window width).
    val smallestDeviceWidthDp = LocalConfiguration.current.smallestScreenWidthDp
    val compact = bounds.windowWidthDp < 600.dp ||
        (smallestDeviceWidthDp in 1..599)

    if (compact || anchor == null) {
        val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
        ModalBottomSheet(
            onDismissRequest = onDismiss,
            sheetState = sheetState,
            containerColor = MilkyPopoverDefaults.SheetContainerColor,
            shape = RoundedCornerShape(
                topStart = MilkyPopoverDefaults.BottomSheetTopCornerRadius,
                topEnd = MilkyPopoverDefaults.BottomSheetTopCornerRadius,
            ),
            dragHandle = { MilkySheetDragHandle() },
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = (bounds.windowHeightDp * 0.78f).coerceAtLeast(200.dp))
                    .navigationBarsPadding()
                    .padding(horizontal = 16.dp)
                    .padding(bottom = 12.dp),
            ) {
                Text(
                    text = title,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = 6.dp),
                    fontWeight = FontWeight.SemiBold,
                    fontSize = 15.sp,
                    color = MilkyPopoverDefaults.TextPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                MilkyPopoverDivider(modifier = Modifier.padding(horizontal = 4.dp, vertical = 4.dp))
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .verticalScroll(rememberScrollState())
                        .semantics {
                            paneTitle = title
                            contentDescription = "歌曲操作: $title"
                        },
                ) {
                    actions.forEachIndexed { index, action ->
                        if (index > 0 && actions[index - 1].group != action.group) {
                            MilkyPopoverDivider(
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                            )
                        }
                        SongActionRow(action = action, onClick = { onAction(action) })
                    }
                }
            }
        }
    } else {
        val density = LocalDensity.current
        val layoutDirection = LocalLayoutDirection.current
        val safeDrawing = WindowInsets.safeDrawing
        val viewportMarginPx = with(density) { MilkyPopoverDefaults.ViewportMargin.roundToPx() }
        val shadowInsetPx = with(density) { MilkyPopoverDefaults.ShadowInset.roundToPx() }
        val marginPx = maxOf(
            viewportMarginPx,
            shadowInsetPx,
            safeDrawing.getLeft(density, layoutDirection),
            safeDrawing.getRight(density, layoutDirection),
            safeDrawing.getTop(density),
            safeDrawing.getBottom(density),
        )
        val maxCardWidth = bounds.maxCardWidth(312.dp)
        val minCardWidth = 288.dp.coerceAtMost(maxCardWidth)

        Popup(
            popupPositionProvider = SongOverflowPopupPositionProvider(
                anchor = anchor,
                marginPx = marginPx,
                shadowInsetPx = shadowInsetPx,
            ),
            onDismissRequest = onDismiss,
            properties = PopupProperties(
                focusable = true,
                dismissOnBackPress = true,
                dismissOnClickOutside = true,
            ),
        ) {
            MilkyRaisedPopoverCard(
                modifier = Modifier
                    .widthIn(min = minCardWidth, max = maxCardWidth)
                    .heightIn(max = bounds.maxCardHeight()),
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 8.dp, vertical = 8.dp)
                        .verticalScroll(rememberScrollState())
                        .semantics {
                            paneTitle = title
                            contentDescription = "歌曲操作: $title"
                        },
                ) {
                    val favoriteAction = actions.firstOrNull { it.id == SongActionId.Favorite }
                    val listActions = if (favoriteAction != null) {
                        actions.filterNot { it.id == SongActionId.Favorite }
                    } else {
                        actions
                    }
                    if (favoriteAction != null) {
                        if (listActions.isNotEmpty()) {
                            val firstAction = listActions.first()
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                SongActionRow(
                                    action = firstAction,
                                    onClick = { onAction(firstAction) },
                                    modifier = Modifier.weight(1f),
                                )
                                Box(
                                    modifier = Modifier
                                        .padding(horizontal = 2.dp)
                                        .width(0.75.dp)
                                        .height(24.dp)
                                        .background(MilkyPopoverDefaults.DividerColor),
                                )
                                I01PadCompactFavoriteButton(
                                    action = favoriteAction,
                                    onClick = { onAction(favoriteAction) },
                                    isFavorite = favoriteAction.favoriteHeartIsFilledOrNull(),
                                )
                            }
                            val remaining = listActions.drop(1)
                            remaining.forEachIndexed { index, action ->
                                val previousAction = if (index == 0) firstAction else remaining[index - 1]
                                if (previousAction.group != action.group) {
                                    MilkyPopoverDivider(
                                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                                    )
                                }
                                SongActionRow(action = action, onClick = { onAction(action) })
                            }
                        } else {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.End,
                            ) {
                                I01PadCompactFavoriteButton(
                                    action = favoriteAction,
                                    onClick = { onAction(favoriteAction) },
                                    isFavorite = favoriteAction.favoriteHeartIsFilledOrNull(),
                                )
                            }
                        }
                    } else {
                        listActions.forEachIndexed { index, action ->
                            if (index > 0 && listActions[index - 1].group != action.group) {
                                MilkyPopoverDivider(
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                                )
                            }
                            SongActionRow(action = action, onClick = { onAction(action) })
                        }
                    }
                }
            }
        }
    }
}

private class SongOverflowPopupPositionProvider(
    private val anchor: SongOverflowAnchor,
    private val marginPx: Int,
    private val shadowInsetPx: Int,
) : PopupPositionProvider {
    override fun calculatePosition(
        anchorBounds: IntRect,
        windowSize: IntSize,
        layoutDirection: LayoutDirection,
        popupContentSize: IntSize,
    ): IntOffset {
        val cardW = (popupContentSize.width - shadowInsetPx * 2).coerceAtLeast(0)
        val cardH = (popupContentSize.height - shadowInsetPx * 2).coerceAtLeast(0)
        val (x, y) = anchor.popupPosition(
            windowWidth = windowSize.width,
            windowHeight = windowSize.height,
            popupWidth = cardW,
            popupHeight = cardH,
            margin = marginPx,
        )
        return IntOffset(x - shadowInsetPx, y - shadowInsetPx)
    }
}

@Composable
private fun SongActionRow(
    action: SongAction,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    if (action.id == SongActionId.Favorite) {
        // I01 explicit user override: remove visible favorite/cancel-favorite textual label entirely.
        // Use the typed, account-scoped relationship state, not localized label wording.
        I01SongActionFavoriteRow(
            action = action,
            onClick = onClick,
            modifier = modifier,
            isFavorite = action.favoriteHeartIsFilledOrNull(),
        )
        return
    }
    I01StandardActionRow(
        action = action,
        onClick = onClick,
        modifier = modifier,
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SongInformationSurface(
    information: SongInformation,
    onDismiss: () -> Unit,
) {
    val windowWidthPx = LocalWindowInfo.current.containerSize.width
    val compact = with(LocalDensity.current) { windowWidthPx.toDp() < 600.dp }
    val bounds = rememberMilkyPopoverWindowBounds()
    val fields: @Composable () -> Unit = {
            Column(
                Modifier
                    .fillMaxWidth()
                    .then(
                        if (compact) Modifier
                            .heightIn(max = (bounds.windowHeightDp * 0.78f).coerceAtLeast(200.dp))
                            .verticalScroll(rememberScrollState())
                            .navigationBarsPadding()
                        else Modifier,
                    )
                    .padding(KcpSpacing.xl),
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
                            modifier = Modifier.width(if (compact) 92.dp else 112.dp),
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
    val content: @Composable () -> Unit = {
        if (compact) {
            fields()
        } else {
            KcpGlassSurface(
                level = GlassLevel.Level2,
                shape = RoundedCornerShape(KcpRadii.lg),
                modifier = Modifier.widthIn(min = 420.dp, max = 560.dp),
            ) {
                fields()
            }
        }
    }
    if (compact) {
        ModalBottomSheet(
            onDismissRequest = onDismiss,
            containerColor = MilkyPopoverDefaults.SheetContainerColor,
            shape = RoundedCornerShape(
                topStart = MilkyPopoverDefaults.BottomSheetTopCornerRadius,
                topEnd = MilkyPopoverDefaults.BottomSheetTopCornerRadius,
            ),
            dragHandle = { MilkySheetDragHandle() },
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
    // Existing dispatch decides reachability; Favorite is a direct toggle.
    com.wenking.samoyedmusic.core.design.KcpConfirmDialog(
        title = action.label,
        message = songActionConfirmationMessage(action, songTitle),
        confirmLabel = songActionConfirmationLabel(action),
        destructive = action.destructive,
        onConfirm = onConfirm,
        onDismiss = onDismiss,
    )
}
