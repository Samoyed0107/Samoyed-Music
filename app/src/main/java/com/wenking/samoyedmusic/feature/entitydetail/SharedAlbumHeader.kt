package com.wenking.samoyedmusic.feature.entitydetail

import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.wenking.samoyedmusic.core.common.CompactPageVisualPolicy
import com.wenking.samoyedmusic.core.common.KcpPage
import com.wenking.samoyedmusic.core.design.miniPlayerScrollClearance
import com.wenking.samoyedmusic.core.design.ComposePolishRole
import com.wenking.samoyedmusic.core.design.ComposePolishSurface
import com.wenking.samoyedmusic.core.design.KcpContentLane
import com.wenking.samoyedmusic.core.design.KcpRadii
import com.wenking.samoyedmusic.core.design.KcpRaisedBackButton
import com.wenking.samoyedmusic.core.design.KcpSpacing
import com.wenking.samoyedmusic.core.design.KcpTheme
import com.wenking.samoyedmusic.core.design.SoftMaterialLevel
import com.wenking.samoyedmusic.core.design.SoftRaisedBox
import com.wenking.samoyedmusic.feature.library.components.LibraryIcon
import com.wenking.samoyedmusic.feature.library.components.LibraryIconGraphic
import com.wenking.samoyedmusic.feature.library.components.LibraryListToolbar
import com.wenking.samoyedmusic.feature.library.components.LibrarySelectionHeader
import com.wenking.samoyedmusic.feature.library.components.LibraryToolbarAction
import com.wenking.samoyedmusic.feature.library.components.songIndexColumnWidthForTotal

internal data class SharedAlbumAction(
    val label: String,
    val graphic: LibraryIconGraphic,
    val onClick: (() -> Unit)?,
    val emphasized: Boolean = false,
)

internal data class SharedAlbumSelectionPresentation(
    val selectedCount: Int,
    val allSelected: Boolean,
    val onToggleAll: () -> Unit,
    val onDone: () -> Unit,
)

/** Identical visual page/atmosphere for both album backends; content and rights remain separate. */
@Composable
internal fun SharedAlbumVisualPage(
    modifier: Modifier,
    compactHorizontalPadding: Dp? = null,
    content: @Composable BoxScope.() -> Unit,
) {
    KcpPage(
        modifier = modifier,
        contentLane = KcpContentLane.Library,
        compactHorizontalPadding = compactHorizontalPadding,
    ) {
        // Keep the album/song-list background consistent with Playlist Detail.
        // The old album-only atmosphere painted oversized blue-purple circles.
        content()
    }
}

/**
 * Canonical Album page scaffold shared by Standard and Lite.
 *
 * Backend owners supply presentation data and capability callbacks only. A null action callback is
 * rendered in the canonical location but remains unavailable and cannot dispatch another backend.
 */
@Composable
internal fun SharedAlbumPresentation(
    modifier: Modifier,
    identity: String,
    title: String,
    artist: String,
    metadata: String,
    artworkUrl: String?,
    onBack: () -> Unit,
    onArtistClick: (() -> Unit)? = null,
    headerActions: List<SharedAlbumAction>,
    headerNotice: String? = null,
    trailing: @Composable () -> Unit = {},
    songCount: Int,
    songListAvailable: Boolean = true,
    songListUnavailableNotice: String? = null,
    playAllEnabled: Boolean,
    onPlayAll: () -> Unit,
    toolbarActions: List<LibraryToolbarAction> = emptyList(),
    selection: SharedAlbumSelectionPresentation? = null,
    rows: LazyListScope.() -> Unit,
    bottomBar: @Composable () -> Unit = {},
) {
    BoxWithConstraints(modifier = modifier.fillMaxSize()) {
        val isPhone = CompactPageVisualPolicy.isPhoneCompact(maxWidth)
        val phoneChromeInset = if (isPhone) 4.dp else 0.dp
        SharedAlbumVisualPage(
            modifier = Modifier.fillMaxSize(),
            compactHorizontalPadding = if (isPhone) 12.dp else null,
        ) {
            Column(Modifier.fillMaxSize()) {
                LazyColumn(
                    Modifier.fillMaxWidth().weight(1f),
                    contentPadding = PaddingValues(
                        top = if (isPhone) CompactPageVisualPolicy.PhoneTopContentInset else KcpSpacing.xs,
                        bottom = if (selection != null) KcpSpacing.sm else miniPlayerScrollClearance(
                            if (isPhone) CompactPageVisualPolicy.PhoneBottomContentInset else 84.dp,
                        ),
                    ),
                ) {
                    item("album-header") {
                        Box(Modifier.fillMaxWidth().padding(horizontal = phoneChromeInset)) {
                            SharedAlbumHeader(
                                identity = identity,
                                title = title,
                                artist = artist,
                                metadata = metadata,
                                artworkUrl = artworkUrl,
                                onBack = onBack,
                                onArtistClick = onArtistClick,
                                actions = {
                                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                        SharedAlbumActionStrip(headerActions, isPhone = isPhone)
                                        DetailNotice(headerNotice)
                                    }
                                },
                                trailing = trailing,
                            )
                        }
                    }
                    item("album-toolbar") {
                        Column(if (isPhone) Modifier else Modifier.background(KcpTheme.colors.background)) {
                            Box(Modifier.fillMaxWidth().padding(horizontal = phoneChromeInset)) {
                                if (selection != null) {
                                    LibrarySelectionHeader(
                                        selectedCount = selection.selectedCount,
                                        allSelected = selection.allSelected,
                                        onToggleAll = selection.onToggleAll,
                                        onDone = selection.onDone,
                                    )
                                } else if (isPhone) {
                                    PhoneAlbumToolbar(
                                        songCount = songCount,
                                        playAllEnabled = playAllEnabled,
                                        onPlayAll = onPlayAll,
                                        actions = toolbarActions,
                                    )
                                } else {
                                    LibraryListToolbar(
                                        songCount = songCount,
                                        onPlayAll = onPlayAll,
                                        actions = toolbarActions,
                                        playAllEnabled = playAllEnabled,
                                    )
                                }
                            }
                            if (!songListAvailable) {
                                Box(Modifier.fillMaxWidth().padding(horizontal = phoneChromeInset)) {
                                    DetailNotice(songListUnavailableNotice)
                                }
                            }
                            if (!isPhone) {
                                com.wenking.samoyedmusic.feature.library.components.CanonicalCompactSongTableHeader(
                                    indexWidth = songIndexColumnWidthForTotal(songCount),
                                )
                            }
                        }
                    }
                    if (songListAvailable) {
                        rows()
                    }
                }
                bottomBar()
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun SharedAlbumActionStrip(
    actions: List<SharedAlbumAction>,
    isPhone: Boolean = false,
) {
    if (isPhone) {
        FlowRow(
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = 2.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            actions.forEach { action ->
                AlbumPillAction(
                    label = action.label,
                    graphic = action.graphic,
                    onClick = action.onClick,
                    emphasized = action.emphasized,
                    isPhone = true,
                )
            }
        }
    } else {
        Row(
            horizontalArrangement = Arrangement.spacedBy(KcpSpacing.sm),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            actions.forEach { action ->
                AlbumPillAction(
                    label = action.label,
                    graphic = action.graphic,
                    onClick = action.onClick,
                    emphasized = action.emphasized,
                    isPhone = false,
                )
            }
        }
    }
}

@Composable
private fun AlbumPillAction(
    label: String,
    graphic: LibraryIconGraphic,
    onClick: (() -> Unit)?,
    emphasized: Boolean = false,
    isPhone: Boolean = false,
) {
    val isEnabled = onClick != null
    val selectedColor = if (graphic == LibraryIconGraphic.EmptyCollection) Color(0xFFE84C64) else Color(0xFF00A8FF)
    val interactionModifier = if (onClick != null) {
        Modifier
            .clickable(role = Role.Button, onClick = onClick)
            .semantics {
                role = Role.Button
                contentDescription = label
            }
    } else {
        Modifier
    }
    Row(
        modifier = Modifier
            .then(if (isPhone) Modifier.heightIn(min = 32.dp) else Modifier.height(28.dp))
            .clip(RoundedCornerShape(KcpRadii.pill))
            .background(
                if (isEnabled) Color.White.copy(alpha = 0.95f) else Color.White.copy(alpha = 0.50f),
            )
            .border(
                width = 1.dp,
                color = if (emphasized) selectedColor.copy(alpha = 0.40f) else Color(0xFFE0EDFA),
                shape = RoundedCornerShape(KcpRadii.pill),
            )
            .then(interactionModifier)
            .semantics { if (graphic == LibraryIconGraphic.EmptyCollection) selected = emphasized }
            .padding(
                horizontal = if (isPhone) 10.dp else 12.dp,
                vertical = if (isPhone) 4.dp else 0.dp,
            ),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(if (isPhone) 4.dp else 6.dp),
    ) {
        LibraryIcon(
            graphic = graphic,
            tint = when {
                emphasized -> selectedColor
                !isEnabled -> Color(0xFF94A3B8)
                else -> Color(0xFF64748B)
            },
            modifier = Modifier.size(13.dp),
        )
        Text(
            text = label,
            maxLines = 1,
            softWrap = false,
            overflow = TextOverflow.Ellipsis,
            style = MaterialTheme.typography.bodyMedium.copy(
                fontSize = 12.sp,
                lineHeight = 16.sp,
                fontWeight = FontWeight.Bold,
            ),
            color = when {
                emphasized -> selectedColor
                !isEnabled -> Color(0xFF94A3B8)
                else -> Color(0xFF0F172A)
            },
        )
    }
}

/**
 * Compact Phone album toolbar aligned with Phone Playlist & Favorites visual rhythm:
 * soft-raised "播放全部" capsule + song count on the left, circular raised triggers on the right.
 */
@Composable
private fun PhoneAlbumToolbar(
    songCount: Int,
    playAllEnabled: Boolean,
    onPlayAll: () -> Unit,
    actions: List<LibraryToolbarAction>,
    modifier: Modifier = Modifier,
) {
    Layout(
        modifier = modifier
            .fillMaxWidth()
            .heightIn(min = 38.dp)
            .padding(top = 4.dp, bottom = 6.dp),
        content = {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                val playAllInteraction = remember { MutableInteractionSource() }
                SoftRaisedBox(
                    shape = RoundedCornerShape(100.dp),
                    level = SoftMaterialLevel.PlayAllCapsule,
                    interactionSource = playAllInteraction,
                    modifier = Modifier
                        .defaultMinSize(minHeight = 30.dp)
                        .heightIn(min = 30.dp)
                        .alpha(if (playAllEnabled) 1f else 0.38f)
                        .clickable(
                            interactionSource = playAllInteraction,
                            indication = LocalIndication.current,
                            enabled = playAllEnabled,
                            role = Role.Button,
                            onClick = onPlayAll,
                        )
                        .then(
                            if (playAllEnabled) {
                                Modifier.semantics { contentDescription = "播放全部歌曲" }
                            } else {
                                Modifier
                            },
                        ),
                    contentAlignment = Alignment.Center,
                ) {
                    Row(
                        modifier = Modifier.padding(start = 12.dp, end = 14.dp, top = 5.dp, bottom = 5.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        LibraryIcon(
                            graphic = LibraryIconGraphic.Play,
                            tint = Color(0xFF0AA4EC),
                            modifier = Modifier.size(16.dp),
                        )
                        Text(
                            text = "播放全部",
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                            softWrap = false,
                            color = Color(0xFF00A8FF),
                        )
                    }
                }

                Text(
                    text = "${songCount}首歌曲",
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                    softWrap = false,
                    color = Color(0xFF64748B),
                )
            }

            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                actions.forEach { action ->
                    val actionClick = action.onClick
                    if (actionClick != null) {
                        Box {
                            PhoneAlbumToolbarActionButton(
                                graphic = action.graphic,
                                contentDescription = action.label,
                                onClick = actionClick,
                            )
                            action.triggerAnchoredContent?.invoke()
                        }
                    }
                }
            }
        },
    ) { measurables, constraints ->
        val looseConstraints = constraints.copy(minWidth = 0, minHeight = 0)
        val leftPlaceable = measurables[0].measure(looseConstraints)
        val actionsPlaceable = measurables[1].measure(looseConstraints)
        val gapPx = 8.dp.roundToPx()
        val rowGapPx = 6.dp.roundToPx()
        val singleRowFits = leftPlaceable.width + gapPx + actionsPlaceable.width <= constraints.maxWidth
        if (singleRowFits) {
            val layoutHeight = maxOf(30.dp.roundToPx(), leftPlaceable.height, actionsPlaceable.height)
            layout(constraints.maxWidth, layoutHeight) {
                leftPlaceable.placeRelative(0, (layoutHeight - leftPlaceable.height) / 2)
                actionsPlaceable.placeRelative(
                    constraints.maxWidth - actionsPlaceable.width,
                    (layoutHeight - actionsPlaceable.height) / 2,
                )
            }
        } else {
            val layoutHeight = leftPlaceable.height + rowGapPx + actionsPlaceable.height
            layout(constraints.maxWidth, layoutHeight) {
                leftPlaceable.placeRelative(0, 0)
                actionsPlaceable.placeRelative(
                    (constraints.maxWidth - actionsPlaceable.width).coerceAtLeast(0),
                    leftPlaceable.height + rowGapPx,
                )
            }
        }
    }
}

@Composable
private fun PhoneAlbumToolbarActionButton(
    graphic: LibraryIconGraphic,
    contentDescription: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val interactionSource = remember { MutableInteractionSource() }
    SoftRaisedBox(
        shape = CircleShape,
        level = SoftMaterialLevel.ControlCircle,
        interactionSource = interactionSource,
        modifier = modifier
            .size(30.dp)
            .clickable(
                interactionSource = interactionSource,
                indication = LocalIndication.current,
                role = Role.Button,
                onClick = onClick,
            )
            .semantics { this.contentDescription = contentDescription },
        contentAlignment = Alignment.Center,
    ) {
        LibraryIcon(
            graphic = graphic,
            tint = Color(0xFF64748B),
            modifier = Modifier.size(18.dp),
        )
    }
}

@Composable
internal fun AlbumBackButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Box(
        modifier = modifier
            .size(36.dp)
            .clip(CircleShape)
            .background(Color.White.copy(alpha = 0.85f))
            .border(1.dp, Color(0xFFE2E8F0).copy(alpha = 0.80f), CircleShape)
            .clickable(role = Role.Button, onClick = onClick)
            .semantics {
                role = Role.Button
                contentDescription = "返回"
            },
        contentAlignment = Alignment.Center,
    ) {
        LibraryIcon(
            graphic = LibraryIconGraphic.Back,
            tint = Color(0xFF111827),
            modifier = Modifier.size(16.dp),
        )
    }
}

/** Shared album presentation, independent of provider identity and playback rights. */
@Composable
internal fun SharedAlbumHeader(
    identity: String,
    title: String,
    artist: String,
    metadata: String,
    artworkUrl: String?,
    onBack: () -> Unit,
    onArtistClick: (() -> Unit)? = null,
    actions: @Composable () -> Unit = {},
    trailing: @Composable () -> Unit = {},
) {
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val isPhone = CompactPageVisualPolicy.isPhoneCompact(maxWidth)
        val compact = maxWidth < 980.dp
        val coverSize = when {
            isPhone && maxWidth < 380.dp -> 84.dp
            isPhone -> 88.dp
            compact -> 96.dp
            else -> 108.dp
        }
        val cardPadding = if (isPhone) 12.dp else 16.dp
        val heroGap = if (isPhone) 12.dp else 16.dp
        val contentSpacing = if (isPhone) 4.dp else 6.dp

        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(bottom = if (isPhone) 6.dp else KcpSpacing.sm),
        ) {
            // 1. Separate Back Button Strip (G09 visual language)
            if (isPhone) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 52.dp)
                        .padding(vertical = 2.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    KcpRaisedBackButton(
                        onClick = onBack,
                        contentDescription = "返回",
                    )
                }
            } else {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(40.dp)
                        .padding(vertical = 2.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    AlbumBackButton(onClick = onBack)
                }
            }

            Spacer(modifier = Modifier.height(6.dp))

            // 2. Large Milky Glass Hero Section (G09 visual language)
            ComposePolishSurface(
                role = ComposePolishRole.EntityHero,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(cardPadding),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(heroGap),
                ) {
                    EntityArtwork(
                        identity = identity,
                        label = title,
                        size = coverSize,
                        artworkUrl = artworkUrl,
                        cornerRadius = 14.dp,
                    )
                    Column(
                        modifier = Modifier
                            .weight(1f)
                            .heightIn(min = coverSize),
                        verticalArrangement = Arrangement.spacedBy(contentSpacing),
                    ) {
                        Text(
                            text = title,
                            style = MaterialTheme.typography.titleLarge.copy(
                                fontSize = if (compact) 16.sp else 18.sp,
                                lineHeight = if (compact) 22.sp else 24.sp,
                                fontWeight = FontWeight.Bold,
                            ),
                            color = Color(0xFF0F172A),
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                        if (artist.isNotBlank()) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(KcpSpacing.xxs),
                            ) {
                                Text(
                                    text = artist,
                                    modifier = Modifier
                                        .weight(1f, fill = false)
                                        .then(
                                            if (onArtistClick != null) {
                                                Modifier
                                                    .clip(RoundedCornerShape(4.dp))
                                                    .clickable(role = Role.Button, onClick = onArtistClick)
                                                    .semantics {
                                                        role = Role.Button
                                                        contentDescription = "打开歌手$artist"
                                                    }
                                            } else {
                                                Modifier
                                            },
                                        ),
                                    style = MaterialTheme.typography.bodyMedium.copy(
                                        fontSize = 12.sp,
                                        lineHeight = 16.sp,
                                        fontWeight = FontWeight.Medium,
                                    ),
                                    color = if (onArtistClick != null) Color(0xFF00A8FF) else Color(0xFF1E293B),
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                if (onArtistClick != null) {
                                    Text(
                                        text = "›",
                                        style = MaterialTheme.typography.bodyMedium.copy(
                                            fontSize = 12.sp,
                                            fontWeight = FontWeight.Bold,
                                        ),
                                        color = Color(0xFF00A8FF),
                                    )
                                }
                            }
                        }
                        if (metadata.isNotBlank()) {
                            Text(
                                text = metadata,
                                style = MaterialTheme.typography.bodyMedium.copy(
                                    fontSize = 11.sp,
                                    lineHeight = 15.sp,
                                ),
                                color = Color(0xFF64748B),
                                maxLines = if (isPhone) 2 else 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        if (!isPhone) {
                            Spacer(modifier = Modifier.height(2.dp))
                        }
                        actions()
                    }
                    trailing()
                }
            }
        }
    }
}
