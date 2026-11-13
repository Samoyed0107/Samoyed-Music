package com.wenking.samoyedmusic.feature.entitydetail

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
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
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.wenking.samoyedmusic.core.common.KcpPage
import com.wenking.samoyedmusic.core.design.KcpContentLane
import com.wenking.samoyedmusic.core.design.KcpRadii
import com.wenking.samoyedmusic.core.design.KcpSpacing
import com.wenking.samoyedmusic.core.design.KcpTheme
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
    content: @Composable BoxScope.() -> Unit,
) {
    KcpPage(modifier, KcpContentLane.Library) {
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
    SharedAlbumVisualPage(modifier) {
        Column(Modifier.fillMaxSize()) {
            LazyColumn(
                Modifier.fillMaxWidth().weight(1f),
                contentPadding = PaddingValues(vertical = KcpSpacing.xs),
            ) {
                item("album-header") {
                    SharedAlbumHeader(
                        identity = identity,
                        title = title,
                        artist = artist,
                        metadata = metadata,
                        artworkUrl = artworkUrl,
                        onBack = onBack,
                        onArtistClick = onArtistClick,
                        actions = {
                            SharedAlbumActionStrip(headerActions)
                            DetailNotice(headerNotice)
                        },
                        trailing = trailing,
                    )
                }
                item("album-toolbar") {
                    Column(Modifier.background(KcpTheme.colors.background)) {
                        if (selection != null) {
                            LibrarySelectionHeader(
                                selectedCount = selection.selectedCount,
                                allSelected = selection.allSelected,
                                onToggleAll = selection.onToggleAll,
                                onDone = selection.onDone,
                            )
                        } else {
                            LibraryListToolbar(
                                songCount = songCount,
                                onPlayAll = onPlayAll,
                                actions = toolbarActions,
                                playAllEnabled = playAllEnabled,
                            )
                        }
                        if (!songListAvailable) {
                            DetailNotice(songListUnavailableNotice)
                        }
                        com.wenking.samoyedmusic.feature.library.components.CanonicalCompactSongTableHeader(
                            indexWidth = songIndexColumnWidthForTotal(songCount),
                        )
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

@Composable
internal fun SharedAlbumActionStrip(actions: List<SharedAlbumAction>) {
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
            )
        }
    }
}

@Composable
private fun AlbumPillAction(
    label: String,
    graphic: LibraryIconGraphic,
    onClick: (() -> Unit)?,
    emphasized: Boolean = false,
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
            .height(28.dp)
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
            .padding(horizontal = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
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
        val compact = maxWidth < 980.dp
        val coverSize = if (compact) 96.dp else 108.dp
        val cardRadius = 14.dp

        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(bottom = KcpSpacing.sm),
        ) {
            // 1. Separate Back Button Strip (G09 visual language)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(40.dp)
                    .padding(vertical = 2.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                AlbumBackButton(onClick = onBack)
            }

            Spacer(modifier = Modifier.height(6.dp))

            // 2. Large Milky Glass Hero Section (G09 visual language)
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(cardRadius))
                    .background(Color.White.copy(alpha = 0.96f))
                    .border(
                        width = 1.dp,
                        color = Color(0xFF00A8FF).copy(alpha = 0.20f),
                        shape = RoundedCornerShape(cardRadius),
                    )
                    .padding(16.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(16.dp),
                ) {
                    EntityArtwork(
                        identity = identity,
                        label = title,
                        size = coverSize,
                        artworkUrl = artworkUrl,
                    )
                    Column(
                        modifier = Modifier
                            .weight(1f)
                            .heightIn(min = coverSize),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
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
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(KcpSpacing.xxs),
                        ) {
                            Text(
                                text = artist,
                                modifier = if (onArtistClick != null) {
                                    Modifier
                                        .clip(RoundedCornerShape(4.dp))
                                        .clickable(role = Role.Button, onClick = onArtistClick)
                                        .semantics {
                                            role = Role.Button
                                            contentDescription = "打开歌手$artist"
                                        }
                                } else Modifier,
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
                        Text(
                            text = metadata,
                            style = MaterialTheme.typography.bodyMedium.copy(
                                fontSize = 11.sp,
                                lineHeight = 15.sp,
                            ),
                            color = Color(0xFF64748B),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Spacer(modifier = Modifier.height(2.dp))
                        actions()
                    }
                    trailing()
                }
            }
        }
    }
}
