package com.wenking.samoyedmusic.feature.playlist

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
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
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil3.compose.AsyncImage
import com.wenking.samoyedmusic.core.common.CompactPageVisualPolicy
import com.wenking.samoyedmusic.core.design.ComposePolishRole
import com.wenking.samoyedmusic.core.design.ComposePolishSurface
import com.wenking.samoyedmusic.core.design.KcpDimensions
import com.wenking.samoyedmusic.core.design.KcpRadii
import com.wenking.samoyedmusic.core.design.KcpRaisedBackButton
import com.wenking.samoyedmusic.core.design.KcpSpacing
import com.wenking.samoyedmusic.core.design.KcpTheme
import com.wenking.samoyedmusic.core.design.SoftMaterialLevel
import com.wenking.samoyedmusic.core.design.SoftRaisedBox
import com.wenking.samoyedmusic.core.model.PlaylistOrigin
import com.wenking.samoyedmusic.feature.library.components.LibraryIcon
import com.wenking.samoyedmusic.feature.library.components.LibraryIconGraphic
import com.wenking.samoyedmusic.feature.metadata.metadataArtworkModel

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun PlaylistHeader(
    detail: PlaylistDetail,
    onBack: () -> Unit,
    onPlayAll: () -> Unit,
    onDownload: () -> Unit,
    onShare: () -> Unit,
    showSaveAction: Boolean,
    isSaved: Boolean,
    onToggleSaved: () -> Unit,
    showDeleteAction: Boolean,
    onDeletePlaylist: () -> Unit,
    catalogActionsEnabled: Boolean = true,
    saveActionEnabled: Boolean = true,
    saveActionLabel: String? = null,
) {
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val isPhone = CompactPageVisualPolicy.isPhoneCompact(maxWidth)
        val compact = maxWidth < 920.dp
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
            // 1. Separate Back Button Strip (G09 Header_Bar 826:5501)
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
                    PlaylistBackButton(onClick = onBack)
                }
            }

            Spacer(modifier = Modifier.height(6.dp))

            // 2. Large Milky Glass Hero Section (G09 Hero_Section 112:614)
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
                    PlaylistArtwork(
                        identity = detail.artworkIdentity,
                        title = detail.title,
                        size = coverSize,
                        cornerRadius = 14.dp,
                        artworkUrl = detail.artworkUrl,
                        neutralFallback = detail.playlist.origin == PlaylistOrigin.RemoteCatalog,
                    )
                    Column(
                        modifier = Modifier
                            .weight(1f)
                            .heightIn(min = coverSize),
                        verticalArrangement = Arrangement.spacedBy(contentSpacing),
                    ) {
                        Text(
                            text = detail.title,
                            style = MaterialTheme.typography.titleLarge.copy(
                                fontSize = if (compact) 16.sp else 18.sp,
                                lineHeight = if (compact) 22.sp else 24.sp,
                                fontWeight = FontWeight.Bold,
                            ),
                            color = Color(0xFF0F172A),
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                        detail.description?.takeIf(String::isNotBlank)?.let { description ->
                            Text(
                                text = description,
                                style = MaterialTheme.typography.bodyMedium.copy(
                                    fontSize = 11.sp,
                                    lineHeight = 15.sp,
                                ),
                                color = Color(0xFF64748B),
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        if (!detail.creator.isNullOrBlank() || detail.tags.isNotEmpty()) {
                            if (isPhone) {
                                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                    detail.creator?.takeIf(String::isNotBlank)?.let { creator ->
                                        PlaylistCreator(
                                            creator = creator,
                                            artworkUrl = detail.creatorArtworkUrl,
                                            verified = detail.creatorVerified,
                                            neutralFallback = detail.playlist.origin == PlaylistOrigin.RemoteCatalog,
                                        )
                                    }
                                    if (detail.tags.isNotEmpty()) {
                                        PlaylistTags(detail.tags.take(3), isPhone = true)
                                    }
                                }
                            } else {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(KcpSpacing.sm),
                                ) {
                                    detail.creator?.takeIf(String::isNotBlank)?.let { creator ->
                                        PlaylistCreator(
                                            creator = creator,
                                            artworkUrl = detail.creatorArtworkUrl,
                                            verified = detail.creatorVerified,
                                            neutralFallback = detail.playlist.origin == PlaylistOrigin.RemoteCatalog,
                                        )
                                    }
                                    PlaylistTags(detail.tags.take(4), isPhone = false)
                                }
                            }
                        }
                        if (catalogActionsEnabled) {
                            if (isPhone) {
                                FlowRow(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(top = 2.dp),
                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                    verticalArrangement = Arrangement.spacedBy(6.dp),
                                ) {
                                    PlaylistHeaderActionItems(
                                        showSaveAction = showSaveAction,
                                        isSaved = isSaved,
                                        saveActionEnabled = saveActionEnabled,
                                        saveActionLabel = saveActionLabel,
                                        onToggleSaved = onToggleSaved,
                                        onDownload = onDownload,
                                        onShare = onShare,
                                        showDeleteAction = showDeleteAction,
                                        onDeletePlaylist = onDeletePlaylist,
                                        isPhone = true,
                                    )
                                }
                            } else {
                                Row(
                                    modifier = Modifier.padding(top = 4.dp),
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    PlaylistHeaderActionItems(
                                        showSaveAction = showSaveAction,
                                        isSaved = isSaved,
                                        saveActionEnabled = saveActionEnabled,
                                        saveActionLabel = saveActionLabel,
                                        onToggleSaved = onToggleSaved,
                                        onDownload = onDownload,
                                        onShare = onShare,
                                        showDeleteAction = showDeleteAction,
                                        onDeletePlaylist = onDeletePlaylist,
                                        isPhone = false,
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun PlaylistHeaderActionItems(
    showSaveAction: Boolean,
    isSaved: Boolean,
    saveActionEnabled: Boolean,
    saveActionLabel: String?,
    onToggleSaved: () -> Unit,
    onDownload: () -> Unit,
    onShare: () -> Unit,
    showDeleteAction: Boolean,
    onDeletePlaylist: () -> Unit,
    isPhone: Boolean,
) {
    if (showSaveAction) {
        PlaylistAction(
            label = saveActionLabel ?: if (isSaved) "已收藏" else "收藏",
            enabled = saveActionEnabled,
            selection = isSaved,
            graphic = LibraryIconGraphic.EmptyCollection,
            emphasized = isSaved,
            isPhone = isPhone,
            onClick = onToggleSaved,
        )
    }
    PlaylistAction(
        label = "下载",
        graphic = LibraryIconGraphic.Download,
        emphasized = false,
        isPhone = isPhone,
        onClick = onDownload,
    )
    PlaylistAction(
        label = "分享",
        graphic = LibraryIconGraphic.Share,
        emphasized = false,
        isPhone = isPhone,
        onClick = onShare,
    )
    if (showDeleteAction) {
        PlaylistAction(
            label = "删除",
            graphic = LibraryIconGraphic.EmptyCollection,
            emphasized = false,
            isPhone = isPhone,
            onClick = onDeletePlaylist,
        )
    }
}

@Composable
internal fun PlaylistBackButton(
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

@Composable
internal fun PlaylistSongListHeader(label: String) {
    Row(
        Modifier.fillMaxWidth().height(32.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            label,
            style = MaterialTheme.typography.titleMedium,
            color = KcpTheme.colors.textPrimary,
            fontWeight = FontWeight.Bold,
        )
    }
}

@Composable
private fun PlaylistCreator(
    creator: String,
    artworkUrl: String?,
    verified: Boolean,
    neutralFallback: Boolean,
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Box(
            modifier = Modifier
                .size(20.dp)
                .clip(CircleShape)
                .then(
                    if (neutralFallback) {
                        Modifier.background(Color(0xFFD1DBE5))
                    } else {
                        Modifier.background(Brush.linearGradient(listOf(Color(0xFFB9DFF4), Color(0xFFD8CCE9))))
                    },
                ),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                creator.take(1),
                style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.sp),
                color = Color(0xFF1E293B),
                fontWeight = FontWeight.SemiBold,
            )
            artworkUrl?.let { url ->
                AsyncImage(
                    model = url,
                    contentDescription = creator,
                    modifier = Modifier.fillMaxSize(),
                    contentScale = ContentScale.Crop,
                )
            }
        }
        Text(
            creator,
            modifier = Modifier.weight(1f, fill = false),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            style = MaterialTheme.typography.bodySmall.copy(
                fontSize = 11.sp,
                lineHeight = 15.sp,
                fontWeight = FontWeight.Medium,
            ),
            color = Color(0xFF1E293B),
        )
        if (verified) {
            Box(
                modifier = Modifier
                    .defaultMinSize(minWidth = 13.dp, minHeight = 13.dp)
                    .clip(CircleShape)
                    .background(Color(0xFF0AA4EC))
                    .padding(horizontal = 2.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    "✓",
                    maxLines = 1,
                    softWrap = false,
                    style = MaterialTheme.typography.labelSmall.copy(
                        fontSize = 8.sp,
                        lineHeight = 10.sp,
                        fontWeight = FontWeight.Bold,
                    ),
                    color = Color.White,
                )
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun PlaylistTags(tags: List<String>, isPhone: Boolean) {
    val chips: @Composable () -> Unit = {
        tags.forEach { tag ->
            Box(
                modifier = Modifier
                    .clip(RoundedCornerShape(KcpRadii.pill))
                    .background(Color(0xFFF1F5F9))
                    .border(1.dp, Color(0xFFE2E8F0).copy(alpha = 0.50f), RoundedCornerShape(KcpRadii.pill))
                    .padding(horizontal = 8.dp, vertical = 2.dp),
            ) {
                Text(
                    tag,
                    maxLines = 1,
                    softWrap = false,
                    style = MaterialTheme.typography.labelSmall.copy(
                        fontSize = 11.sp,
                        lineHeight = 15.sp,
                        fontWeight = FontWeight.Medium,
                    ),
                    color = Color(0xFF64748B),
                )
            }
        }
    }
    if (isPhone) {
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            chips()
        }
    } else {
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            chips()
        }
    }
}

@Composable
private fun PlaylistAction(
    label: String,
    graphic: LibraryIconGraphic,
    emphasized: Boolean,
    onClick: () -> Unit,
    enabled: Boolean = true,
    selection: Boolean? = null,
    isPhone: Boolean = false,
) {
    Row(
        modifier = Modifier
            .then(if (isPhone) Modifier.heightIn(min = 32.dp) else Modifier.height(28.dp))
            .clip(RoundedCornerShape(KcpRadii.pill))
            .background(Color.White.copy(alpha = 0.95f))
            .border(
                width = 1.dp,
                color = if (emphasized) Color(0xFFE84C64).copy(alpha = 0.40f) else Color(0xFFE0EDFA),
                shape = RoundedCornerShape(KcpRadii.pill),
            )
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .semantics {
                selection?.let { selected = it }
                role = Role.Button
                contentDescription = label
            }
            .padding(horizontal = if (isPhone) 10.dp else 12.dp, vertical = if (isPhone) 4.dp else 0.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(if (isPhone) 4.dp else 6.dp),
    ) {
        LibraryIcon(
            graphic = graphic,
            tint = if (emphasized) Color(0xFFE84C64) else Color(0xFF64748B),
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
            color = if (emphasized) Color(0xFFE84C64) else Color(0xFF0F172A),
        )
    }
}

/**
 * Compact Phone playlist toolbar aligned with Phone Favorites visual rhythm:
 * soft-raised "播放全部" capsule + song count on the left, circular raised triggers on the right,
 * wrapping cleanly onto a second row only under extreme narrow width + large fontScale.
 */
@Composable
internal fun PhonePlaylistToolbar(
    songCount: Int,
    playAllEnabled: Boolean,
    onPlayAll: () -> Unit,
    canSearch: Boolean,
    onSearchClick: () -> Unit,
    canSort: Boolean,
    onSortClick: () -> Unit,
    sortPickerContent: @Composable () -> Unit,
    canMultiSelect: Boolean,
    onMultiSelectClick: () -> Unit,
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
                if (canSearch) {
                    PhonePlaylistToolbarActionButton(
                        graphic = LibraryIconGraphic.Search,
                        contentDescription = "搜索",
                        onClick = onSearchClick,
                    )
                }

                if (canSort) {
                    Box {
                        PhonePlaylistToolbarActionButton(
                            graphic = LibraryIconGraphic.Sort,
                            contentDescription = "排序",
                            onClick = onSortClick,
                        )
                        sortPickerContent()
                    }
                }

                if (canMultiSelect) {
                    PhonePlaylistToolbarActionButton(
                        graphic = LibraryIconGraphic.Manage,
                        contentDescription = "多选",
                        onClick = onMultiSelectClick,
                    )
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
private fun PhonePlaylistToolbarActionButton(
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
internal fun PlaylistArtwork(
    identity: String,
    title: String,
    size: Dp,
    cornerRadius: Dp = 14.dp,
    artworkUrl: String? = null,
    neutralFallback: Boolean = false,
) {
    val palettes = listOf(
        listOf(Color(0xFF254F78), Color(0xFF83B5D7), Color(0xFFF2C5D3)),
        listOf(Color(0xFF617D9B), Color(0xFFB5CCE2), Color(0xFFEBCBD6)),
        listOf(Color(0xFF355A65), Color(0xFF8DB7AF), Color(0xFFF0D5B5)),
        listOf(Color(0xFF504970), Color(0xFFA3A4D1), Color(0xFFF1D5DF)),
    )
    val colors = palettes[(identity.hashCode() and Int.MAX_VALUE) % palettes.size]
    Box(
        Modifier
            .size(size)
            .clip(RoundedCornerShape(cornerRadius))
            .then(
                if (neutralFallback) {
                    Modifier.background(KcpTheme.colors.surfaceElevated)
                } else {
                    Modifier.background(Brush.linearGradient(colors))
                },
            ),
        contentAlignment = Alignment.Center,
    ) {
        if (!neutralFallback) {
            Canvas(Modifier.fillMaxSize()) {
                drawCircle(Color.White.copy(alpha = .34f), this.size.minDimension * .08f, Offset(this.size.width * .76f, this.size.height * .22f))
                drawLine(Color.White.copy(alpha = .28f), Offset(0f, this.size.height * .72f), Offset(this.size.width, this.size.height * .58f), this.size.minDimension * .015f, StrokeCap.Round)
            }
        }
        Text(
            if (neutralFallback) "♪" else title.take(1),
            style = if (size >= 100.dp) MaterialTheme.typography.displaySmall else MaterialTheme.typography.titleLarge,
            color = if (neutralFallback) KcpTheme.colors.textSecondary else Color.White.copy(alpha = .84f),
            fontWeight = FontWeight.SemiBold,
        )
        metadataArtworkModel(artworkUrl)?.let { url ->
            AsyncImage(
                model = url,
                contentDescription = title,
                modifier = Modifier.fillMaxSize(),
                contentScale = ContentScale.Crop,
            )
        }
    }
}
