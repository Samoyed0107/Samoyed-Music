package com.wenking.samoyedmusic.feature.entitydetail

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.wenking.samoyedmusic.core.common.KcpPage
import com.wenking.samoyedmusic.core.design.*
import com.wenking.samoyedmusic.core.model.Song
import com.wenking.samoyedmusic.core.model.ArtistRef
import com.wenking.samoyedmusic.feature.library.components.*
import com.wenking.samoyedmusic.playback.PlayerUiState
import com.wenking.samoyedmusic.feature.songaction.SongActionContext
import com.wenking.samoyedmusic.feature.songaction.SongActionRequest
import com.wenking.samoyedmusic.feature.songaction.SongDownloadState
import com.wenking.samoyedmusic.feature.songaction.remoteSongActionRequest
import com.wenking.samoyedmusic.feature.playlist.PlaylistAddRequest

@Composable
fun AlbumDetailScreen(
    detail: AlbumDetail,
    playerState: PlayerUiState,
    onBack: () -> Unit,
    onPlayQueue: (List<Song>, Int) -> Unit,
    onEnqueueNext: (List<Song>) -> Unit,
    onPlayPause: () -> Unit,
    onSongActionRequest: (SongActionRequest) -> Unit,
    onVideoClick: (String) -> Unit,
    isFavorite: Boolean,
    onFavoriteToggle: () -> Unit,
    onArtistClick: (ArtistRef) -> Unit,
    onAddToPlaylist: (PlaylistAddRequest) -> Unit = {},
    modifier: Modifier = Modifier,
) {
    var notice by remember { mutableStateOf<String?>(null) }
    var selectionState by remember(detail.id) { mutableStateOf(CollectionSelectionState<String>()) }
    val capabilities = remoteAlbumCollectionCapabilities()
    val selectionPolicy = CollectionSelectionPolicies.readOnlyDetail
    val selectedSongs = detail.songs.filter { it.id in selectionState.selectedIds }

    LibraryCollectionBackHandler(
        searchActive = false,
        selectionActive = selectionState.isActive,
        onCancelSearch = {},
        onExitSelection = { selectionState = selectionState.exit() },
    )

    KcpPage(modifier, KcpContentLane.Library) {
        DetailAtmosphere(Modifier.matchParentSize())
        Column(Modifier.fillMaxSize()) {
            LazyColumn(
                Modifier.fillMaxWidth().weight(1f),
                contentPadding = PaddingValues(vertical = KcpSpacing.xs),
            ) {
                item("album-header") {
                BoxWithConstraints(Modifier.fillMaxWidth()) {
                    val compact = maxWidth < 980.dp
                    Row(Modifier.fillMaxWidth().heightIn(min = 210.dp), verticalAlignment = Alignment.CenterVertically) {
                        LibraryCircleAction(LibraryIconGraphic.Back, "返回", onBack)
                        Spacer(Modifier.width(if (compact) KcpSpacing.sm else KcpSpacing.xl))
                        EntityArtwork(
                            detail.id,
                            detail.title,
                            if (compact) 148.dp else 184.dp,
                            artworkUrl = detail.artworkUrl,
                        )
                        Spacer(Modifier.width(if (compact) KcpSpacing.md else KcpSpacing.xxl))
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(KcpSpacing.sm)) {
                            Text(detail.title, style = MaterialTheme.typography.displaySmall, color = KcpTheme.colors.textPrimary, fontWeight = FontWeight.Bold)
                            val artistInteraction = detail.artistRef?.let { artistRef ->
                                Modifier.clickable { onArtistClick(artistRef) }
                            } ?: Modifier
                            Text(
                                text = detail.artist + if (detail.artistRef != null) "  ›" else "",
                                modifier = artistInteraction,
                                style = MaterialTheme.typography.titleMedium,
                                color = KcpTheme.colors.textPrimary,
                                fontWeight = FontWeight.Medium,
                            )
                            val albumMetadata = buildList {
                                detail.year?.takeIf(String::isNotBlank)?.let(::add)
                                add("${detail.songs.size}首歌")
                                detail.genre?.takeIf(String::isNotBlank)?.let(::add)
                            }
                            Text(
                                albumMetadata.joinToString("  |  "),
                                style = MaterialTheme.typography.bodyLarge,
                                color = KcpTheme.colors.textSecondary,
                            )
                            Row(horizontalArrangement = Arrangement.spacedBy(KcpSpacing.sm)) {
                                DetailAction("播放全部", LibraryIconGraphic.Play, { onPlayQueue(detail.songs, 0) }, true)
                                DetailAction("下载", LibraryIconGraphic.Download, { notice = "已选择整张专辑下载" })
                                DetailAction("分享", LibraryIconGraphic.Share, { notice = "分享面板准备就绪" })
                                DetailAction(
                                    if (isFavorite) "已收藏" else "收藏",
                                    LibraryIconGraphic.EmptyCollection,
                                    onFavoriteToggle,
                                )
                            }
                            DetailNotice(notice)
                        }
                        LibraryCircleAction(LibraryIconGraphic.More, "专辑更多操作", { notice = "暂无更多可用操作" }, glass = false)
                    }
                }
            }
                stickyHeader("album-toolbar") {
                    Column(Modifier.background(KcpTheme.colors.background)) {
                    if (selectionState.isActive) {
                        LibrarySelectionHeader(
                            selectedCount = selectionState.selectedCount,
                            allSelected = selectionState.isAllSelected(detail.songs.map(Song::id)),
                            onToggleAll = {
                                selectionState = if (selectionState.isAllSelected(detail.songs.map(Song::id))) {
                                    selectionState.deselectAll()
                                } else {
                                    selectionState.selectAll(detail.songs.map(Song::id))
                                }
                            },
                            onDone = { selectionState = selectionState.exit() },
                        )
                    } else {
                        LibraryListToolbar(
                            songCount = detail.songs.size,
                            onPlayAll = { if (detail.songs.isNotEmpty()) onPlayQueue(detail.songs, 0) },
                            actions = listOf(
                                LibraryToolbarAction("多选", LibraryIconGraphic.Manage, onClick = {
                                    selectionState = selectionState.enter()
                                }),
                            ),
                        )
                    }
                    DetailSongTableHeader()
                    }
                }
                itemsIndexed(detail.songs, key = { _, song -> song.id }) { index, song ->
                    val current = playerState.currentSong?.id == song.id
                    LibrarySongRow(
                        rowNumber = index + 1,
                        title = song.title,
                        isCurrentSong = current,
                        isPlaying = current && playerState.isPlaying,
                        onRowPlayback = { dispatchCollectionSongRowPlayback(detail.songs, index, playerState, onPlayQueue, onPlayPause) },
                        onOverflow = { anchor ->
                            onSongActionRequest(
                                remoteSongActionRequest(
                                    song = song,
                                    context = SongActionContext.RemoteAlbum,
                                    anchor = anchor,
                                ),
                            )
                        },
                        artwork = { EntityArtwork(song.id, song.title, LibraryDensity.songArtworkSize) },
                        onMv = FakeEntityDetailCatalog.videoForSong(song.id)?.let { video -> ({ onVideoClick(video.id) }) },
                        selection = if (selectionState.isActive) {
                            LibrarySongRowSelection(
                                selected = song.id in selectionState.selectedIds,
                                onToggle = { selectionState = selectionState.toggle(song.id) },
                            )
                        } else {
                            null
                        },
                        metadata = {
                            LibraryMetadataCell(song.artist, Modifier.weight(CanonicalSongColumnMetrics.artistWeight))
                            LibraryQualityCell(
                                song.quality,
                                Modifier.weight(CanonicalSongColumnMetrics.qualityWeight),
                                showStandard = false,
                            )
                            LibraryMetadataCell(formatLibraryDuration(song.durationMs), Modifier.weight(CanonicalSongColumnMetrics.durationWeight))
                        },
                    )
                }
            }
            if (capabilities.canMultiSelect && selectionState.isActive) {
                LibrarySelectionActionBar(
                    policy = selectionPolicy,
                    selectedCount = selectionState.selectedCount,
                    onAction = { action ->
                        when (action) {
                            CollectionSelectionActionId.PlayNext -> {
                                onEnqueueNext(selectedSongs)
                                notice = "已将 ${selectedSongs.size} 首加入下一首播放"
                            }
                            CollectionSelectionActionId.Download -> notice = "已选择 ${selectedSongs.size} 首歌曲下载"
                            CollectionSelectionActionId.AddTo -> PlaylistAddRequest.of(selectedSongs)
                                ?.let(onAddToPlaylist)
                            else -> Unit
                        }
                        selectionState = selectionState.exit()
                    },
                )
            }
        }
    }
}
