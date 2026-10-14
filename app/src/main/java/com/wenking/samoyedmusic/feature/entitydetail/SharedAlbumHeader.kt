package com.wenking.samoyedmusic.feature.entitydetail

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.layout.*
import com.wenking.samoyedmusic.core.design.*
import com.wenking.samoyedmusic.feature.library.components.*
import com.wenking.samoyedmusic.core.common.KcpPage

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
        DetailAtmosphere(Modifier.matchParentSize())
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
                stickyHeader("album-toolbar") {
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
                        DetailSongTableHeader()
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
    Row(horizontalArrangement = Arrangement.spacedBy(KcpSpacing.sm)) {
        actions.forEach { action ->
            DetailAction(
                label = action.label,
                graphic = action.graphic,
                onClick = action.onClick,
                emphasized = action.emphasized,
            )
        }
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
        Row(Modifier.fillMaxWidth().heightIn(min = 210.dp), verticalAlignment = Alignment.CenterVertically) {
            LibraryCircleAction(LibraryIconGraphic.Back, "返回", onBack)
            Spacer(Modifier.width(if (compact) KcpSpacing.sm else KcpSpacing.xl))
            EntityArtwork(identity, title, if (compact) 148.dp else 184.dp, artworkUrl = artworkUrl)
            Spacer(Modifier.width(if (compact) KcpSpacing.md else KcpSpacing.xxl))
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(KcpSpacing.sm)) {
                Text(title, style = MaterialTheme.typography.displaySmall, color = KcpTheme.colors.textPrimary, fontWeight = FontWeight.Bold)
                Text(
                    artist + if (onArtistClick != null) "  ›" else "",
                    modifier = if (onArtistClick != null) Modifier.clickable(onClick = onArtistClick) else Modifier,
                    style = MaterialTheme.typography.titleMedium,
                    color = KcpTheme.colors.textPrimary,
                    fontWeight = FontWeight.Medium,
                )
                Text(metadata, style = MaterialTheme.typography.bodyLarge, color = KcpTheme.colors.textSecondary)
                actions()
            }
            trailing()
        }
    }
}
