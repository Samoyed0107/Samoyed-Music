package com.kugouconcept.pad.feature.discover

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.kugouconcept.pad.core.common.KcpPage
import com.kugouconcept.pad.core.design.KcpContentLane
import com.kugouconcept.pad.core.design.KcpDimensions
import com.kugouconcept.pad.core.design.KcpRadii
import com.kugouconcept.pad.core.design.KcpSpacing
import com.kugouconcept.pad.core.design.KcpTheme
import com.kugouconcept.pad.core.model.Song
import com.kugouconcept.pad.core.sharing.launchSystemShare
import com.kugouconcept.pad.core.sharing.textSharePayload
import com.kugouconcept.pad.feature.entitydetail.FakeEntityDetailCatalog
import com.kugouconcept.pad.feature.library.components.CollectionSelectionActionId
import com.kugouconcept.pad.feature.library.components.CollectionSelectionState
import com.kugouconcept.pad.feature.library.components.LibraryCircleAction
import com.kugouconcept.pad.feature.library.components.LibraryCollectionBackHandler
import com.kugouconcept.pad.feature.library.components.LibraryDensity
import com.kugouconcept.pad.feature.library.components.LibraryIcon
import com.kugouconcept.pad.feature.library.components.LibraryIconGraphic
import com.kugouconcept.pad.feature.library.components.LibraryListToolbar
import com.kugouconcept.pad.feature.library.components.LibraryMetadataCell
import com.kugouconcept.pad.feature.library.components.LibraryQualityCell
import com.kugouconcept.pad.feature.library.components.LibrarySegmentedControl
import com.kugouconcept.pad.feature.library.components.LibrarySelectionActionBar
import com.kugouconcept.pad.feature.library.components.LibrarySelectionHeader
import com.kugouconcept.pad.feature.library.components.LibrarySongRow
import com.kugouconcept.pad.feature.library.components.LibrarySongRowSelection
import com.kugouconcept.pad.feature.library.components.LibrarySongTableHeader
import com.kugouconcept.pad.feature.library.components.LibraryTableHeaderCell
import com.kugouconcept.pad.feature.library.components.LibraryToolbarAction
import com.kugouconcept.pad.feature.library.components.dispatchCollectionSongRowPlayback
import com.kugouconcept.pad.feature.library.components.formatLibraryDuration
import com.kugouconcept.pad.feature.localmusic.Stage1BatchDownloadConfirmation
import com.kugouconcept.pad.feature.localmusic.Stage1DownloadLibraryState
import com.kugouconcept.pad.feature.localmusic.Stage1DownloadPlan
import com.kugouconcept.pad.feature.localmusic.isStage1DownloadCapable
import com.kugouconcept.pad.feature.playlist.PlaylistAddRequest
import com.kugouconcept.pad.feature.songaction.SongActionContext
import com.kugouconcept.pad.feature.songaction.SongActionRequest
import com.kugouconcept.pad.feature.songaction.remoteSongActionRequest
import com.kugouconcept.pad.playback.PlayerUiState

@Composable
fun DailyRecommendationScreen(
    playerState: PlayerUiState,
    downloadLibrary: Stage1DownloadLibraryState,
    onBack: () -> Unit,
    onPlayQueue: (List<Song>, Int) -> Unit,
    onQueueNext: (List<Song>) -> Unit,
    onPlayPause: () -> Unit,
    onSongActionRequest: (SongActionRequest) -> Unit,
    onAddToPlaylist: (PlaylistAddRequest) -> Unit,
    onVideoClick: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    DiscoverReadOnlyCollectionScreen(
        collection = dailyRecommendationCollection(),
        playerState = playerState,
        downloadLibrary = downloadLibrary,
        onBack = onBack,
        onPlayQueue = onPlayQueue,
        onQueueNext = onQueueNext,
        onPlayPause = onPlayPause,
        onSongActionRequest = onSongActionRequest,
        onAddToPlaylist = onAddToPlaylist,
        onVideoClick = onVideoClick,
        modifier = modifier,
    )
}

@Composable
fun RankingScreen(
    playerState: PlayerUiState,
    downloadLibrary: Stage1DownloadLibraryState,
    onBack: () -> Unit,
    onPlayQueue: (List<Song>, Int) -> Unit,
    onQueueNext: (List<Song>) -> Unit,
    onPlayPause: () -> Unit,
    onSongActionRequest: (SongActionRequest) -> Unit,
    onAddToPlaylist: (PlaylistAddRequest) -> Unit,
    onVideoClick: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    var sourceSelection by remember { mutableStateOf(RankingSourceSelection()) }
    val collection = rankingCollection(sourceSelection.selected)
    DiscoverReadOnlyCollectionScreen(
        collection = collection,
        playerState = playerState,
        downloadLibrary = downloadLibrary,
        onBack = onBack,
        onPlayQueue = onPlayQueue,
        onQueueNext = onQueueNext,
        onPlayPause = onPlayPause,
        onSongActionRequest = onSongActionRequest,
        onAddToPlaylist = onAddToPlaylist,
        onVideoClick = onVideoClick,
        rankingSourceSelection = sourceSelection,
        onRankingSourceSelected = { source -> sourceSelection = sourceSelection.select(source) },
        modifier = modifier,
    )
}

@Composable
fun NewSongRecommendationScreen(
    playerState: PlayerUiState,
    downloadLibrary: Stage1DownloadLibraryState,
    onBack: () -> Unit,
    onPlayQueue: (List<Song>, Int) -> Unit,
    onQueueNext: (List<Song>) -> Unit,
    onPlayPause: () -> Unit,
    onSongActionRequest: (SongActionRequest) -> Unit,
    onAddToPlaylist: (PlaylistAddRequest) -> Unit,
    onVideoClick: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    DiscoverReadOnlyCollectionScreen(
        collection = newSongRecommendationCollection(),
        playerState = playerState,
        downloadLibrary = downloadLibrary,
        onBack = onBack,
        onPlayQueue = onPlayQueue,
        onQueueNext = onQueueNext,
        onPlayPause = onPlayPause,
        onSongActionRequest = onSongActionRequest,
        onAddToPlaylist = onAddToPlaylist,
        onVideoClick = onVideoClick,
        modifier = modifier,
    )
}

@Composable
private fun DiscoverReadOnlyCollectionScreen(
    collection: DiscoverReadOnlyCollection,
    playerState: PlayerUiState,
    downloadLibrary: Stage1DownloadLibraryState,
    onBack: () -> Unit,
    onPlayQueue: (List<Song>, Int) -> Unit,
    onQueueNext: (List<Song>) -> Unit,
    onPlayPause: () -> Unit,
    onSongActionRequest: (SongActionRequest) -> Unit,
    onAddToPlaylist: (PlaylistAddRequest) -> Unit,
    onVideoClick: (String) -> Unit,
    modifier: Modifier = Modifier,
    rankingSourceSelection: RankingSourceSelection? = null,
    onRankingSourceSelected: (RankingSource) -> Unit = {},
) {
    val context = LocalContext.current
    var selection by remember(collection.id) { mutableStateOf(CollectionSelectionState<String>()) }
    var pendingDownloadPlan by remember { mutableStateOf<Stage1DownloadPlan?>(null) }
    val songs = collection.songs
    val selectedSongs = songs.filter { it.id in selection.selectedIds }
    val onPlayAll: () -> Unit = { if (songs.isNotEmpty()) onPlayQueue(songs, 0) }

    LaunchedEffect(collection.id) {
        selection = selection.reconcile(songs.map(Song::id)).exit()
    }
    LibraryCollectionBackHandler(
        searchActive = false,
        selectionActive = selection.isActive,
        onCancelSearch = {},
        onExitSelection = { selection = selection.exit() },
    )
    pendingDownloadPlan?.let { plan ->
        Stage1BatchDownloadConfirmation(
            plan = plan,
            onConfirm = {
                downloadLibrary.confirmDownloads(plan)
                pendingDownloadPlan = null
                selection = selection.exit()
            },
            onDismiss = { pendingDownloadPlan = null },
        )
    }

    KcpPage(modifier = modifier, contentLane = KcpContentLane.Library) {
        Column(Modifier.fillMaxSize()) {
            DiscoverCollectionHeader(
                collection = collection,
                onBack = onBack,
                onPlayAll = onPlayAll,
                onDownload = { pendingDownloadPlan = downloadLibrary.planDownloads(songs) },
                onShare = {
                    context.launchSystemShare(
                        textSharePayload(
                            title = collection.title,
                            creator = "酷狗音乐",
                            chooserTitle = "分享${collection.title}",
                        ),
                    )
                },
            )
            if (rankingSourceSelection != null) {
                Column(
                    modifier = Modifier.fillMaxWidth().padding(bottom = KcpSpacing.sm),
                    verticalArrangement = Arrangement.spacedBy(KcpSpacing.xxs),
                ) {
                    Text(
                        text = "榜单筛选器",
                        style = MaterialTheme.typography.labelLarge,
                        color = KcpTheme.colors.textSecondary,
                    )
                    LibrarySegmentedControl(
                        items = RankingSource.entries,
                        selectedItem = rankingSourceSelection.selected,
                        label = RankingSource::label,
                        onItemSelected = onRankingSourceSelected,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            }
            if (selection.isActive) {
                LibrarySelectionHeader(
                    selectedCount = selection.selectedCount,
                    allSelected = selection.isAllSelected(songs.map(Song::id)),
                    onToggleAll = {
                        selection = if (selection.isAllSelected(songs.map(Song::id))) {
                            selection.deselectAll()
                        } else {
                            selection.selectAll(songs.map(Song::id))
                        }
                    },
                    onDone = { selection = selection.exit() },
                )
            } else {
                LibraryListToolbar(
                    songCount = songs.size,
                    onPlayAll = onPlayAll,
                    actions = listOf(
                        LibraryToolbarAction(
                            label = "多选",
                            graphic = LibraryIconGraphic.Manage,
                            onClick = { selection = selection.enter() },
                        ),
                    ),
                    playAllContentDescription = "播放全部${collection.title}歌曲",
                )
            }
            DiscoverSongTableHeader()
            LazyColumn(
                modifier = Modifier.weight(1f).fillMaxWidth(),
                contentPadding = PaddingValues(bottom = KcpSpacing.xs),
            ) {
                itemsIndexed(songs, key = { _, song -> song.id }) { index, song ->
                    val isCurrent = playerState.currentSong?.id == song.id
                    LibrarySongRow(
                        rowNumber = index + 1,
                        title = song.title,
                        isCurrentSong = isCurrent,
                        isPlaying = isCurrent && playerState.isPlaying,
                        onRowPlayback = {
                            dispatchCollectionSongRowPlayback(
                                collectionQueue = songs,
                                selectedIndex = index,
                                playerState = playerState,
                                onPlayQueue = onPlayQueue,
                                onToggleCurrentSong = onPlayPause,
                            )
                        },
                        onOverflow = { anchor ->
                            onSongActionRequest(
                                remoteSongActionRequest(
                                    song = song,
                                    context = SongActionContext.RemoteCatalog,
                                    anchor = anchor,
                                    sourceRemoval = null,
                                    canDownload = isStage1DownloadCapable(song),
                                ),
                            )
                        },
                        onMv = FakeEntityDetailCatalog.videoForSong(song.id)
                            ?.let { video -> ({ onVideoClick(video.id) }) },
                        selection = if (selection.isActive) {
                            LibrarySongRowSelection(
                                selected = song.id in selection.selectedIds,
                                onToggle = { selection = selection.toggle(song.id) },
                            )
                        } else {
                            null
                        },
                        artwork = {
                            DiscoverSongArtwork(song.id, Modifier.size(LibraryDensity.songArtworkSize))
                        },
                        metadata = {
                            LibraryMetadataCell(song.artist, Modifier.weight(1.2f))
                            LibraryMetadataCell(song.album ?: "单曲", Modifier.weight(1.5f))
                            LibraryQualityCell(song.quality, Modifier.weight(.72f))
                            LibraryMetadataCell(formatLibraryDuration(song.durationMs), Modifier.weight(.72f))
                        },
                    )
                }
            }
            if (selection.isActive) {
                LibrarySelectionActionBar(
                    policy = collection.selectionPolicy,
                    selectedCount = selection.selectedCount,
                    onAction = { action ->
                        when (action) {
                            CollectionSelectionActionId.PlayNext -> {
                                onQueueNext(selectedSongs)
                                selection = selection.exit()
                            }
                            CollectionSelectionActionId.Download -> {
                                pendingDownloadPlan = downloadLibrary.planDownloads(selectedSongs)
                            }
                            CollectionSelectionActionId.AddTo -> {
                                PlaylistAddRequest.of(selectedSongs)?.let(onAddToPlaylist)
                                selection = selection.exit()
                            }
                            else -> Unit
                        }
                    },
                )
            }
        }
    }
}

@Composable
private fun DiscoverCollectionHeader(
    collection: DiscoverReadOnlyCollection,
    onBack: () -> Unit,
    onPlayAll: () -> Unit,
    onDownload: () -> Unit,
    onShare: () -> Unit,
) {
    BoxWithConstraints(Modifier.fillMaxWidth().padding(bottom = KcpSpacing.sm)) {
        val compact = maxWidth < 760.dp
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.Top,
        ) {
            LibraryCircleAction(LibraryIconGraphic.Back, "返回", onBack)
            Spacer(Modifier.width(KcpSpacing.md))
            DiscoverCollectionArtwork(collection.kind, Modifier.size(if (compact) 108.dp else 132.dp))
            Spacer(Modifier.width(KcpSpacing.lg))
            Column(
                modifier = Modifier.weight(1f).height(if (compact) 132.dp else 148.dp),
                verticalArrangement = Arrangement.Center,
            ) {
                Text(
                    text = collection.title,
                    style = MaterialTheme.typography.headlineMedium,
                    color = KcpTheme.colors.textPrimary,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = collection.subtitle,
                    style = MaterialTheme.typography.bodyLarge,
                    color = KcpTheme.colors.textSecondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Spacer(Modifier.height(KcpSpacing.sm))
                Row(horizontalArrangement = Arrangement.spacedBy(KcpSpacing.xs)) {
                    discoverHeaderActions(collection.kind).forEach { action ->
                        when (action) {
                            DiscoverHeaderAction.PlayAll -> DiscoverHeaderAction(
                                label = action.label,
                                graphic = LibraryIconGraphic.Play,
                                emphasized = true,
                                onClick = onPlayAll,
                            )
                            DiscoverHeaderAction.Download -> DiscoverHeaderAction(
                                label = action.label,
                                graphic = LibraryIconGraphic.Download,
                                emphasized = false,
                                onClick = onDownload,
                            )
                            DiscoverHeaderAction.Share -> DiscoverHeaderAction(
                                label = action.label,
                                graphic = LibraryIconGraphic.Share,
                                emphasized = false,
                                onClick = onShare,
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun DiscoverHeaderAction(
    label: String,
    graphic: LibraryIconGraphic,
    emphasized: Boolean,
    onClick: () -> Unit,
) {
    Row(
        modifier = Modifier
            .height(KcpDimensions.minimumTouchTarget)
            .clip(RoundedCornerShape(KcpRadii.pill))
            .background(if (emphasized) KcpTheme.colors.accentSoft else KcpTheme.colors.glassSubtle)
            .clickable(role = Role.Button, onClick = onClick)
            .semantics {
                role = Role.Button
                contentDescription = label
            }
            .padding(horizontal = KcpSpacing.sm),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(KcpSpacing.xs),
    ) {
        LibraryIcon(
            graphic = graphic,
            tint = if (emphasized) KcpTheme.colors.accent else KcpTheme.colors.textSecondary,
            modifier = Modifier.size(18.dp),
        )
        Text(
            text = label,
            style = MaterialTheme.typography.bodyMedium,
            color = if (emphasized) KcpTheme.colors.accent else KcpTheme.colors.textPrimary,
            fontWeight = FontWeight.Medium,
        )
    }
}

@Composable
private fun DiscoverCollectionArtwork(kind: DiscoverCollectionKind, modifier: Modifier = Modifier) {
    val colors = if (kind == DiscoverCollectionKind.Daily) {
        listOf(Color(0xFFC7DDFF), Color(0xFFF4F8FF))
    } else {
        listOf(Color(0xFFD9D1FF), Color(0xFFFFE8EF))
    }
    Box(
        modifier = modifier
            .clip(RoundedCornerShape(KcpRadii.lg))
            .background(Brush.linearGradient(colors)),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = if (kind == DiscoverCollectionKind.Daily) "30\n每日推荐" else "TOP\n排行榜",
            style = MaterialTheme.typography.titleLarge,
            color = KcpTheme.colors.accent,
            fontWeight = FontWeight.Bold,
        )
    }
}

@Composable
private fun DiscoverSongArtwork(identity: String, modifier: Modifier = Modifier) {
    val seed = identity.hashCode() and Int.MAX_VALUE
    Canvas(
        modifier = modifier
            .clip(RoundedCornerShape(KcpRadii.sm))
            .background(
                Brush.linearGradient(
                    listOf(
                        Color(0xFFAACBE8).copy(alpha = .75f + (seed % 20) / 100f),
                        Color(0xFFE8D8EA),
                    ),
                ),
            ),
    ) {
        drawCircle(
            Color.White.copy(alpha = .42f),
            radius = size.minDimension * .28f,
            center = Offset(size.width * .68f, size.height * .3f),
        )
    }
}

@Composable
private fun DiscoverSongTableHeader() {
    LibrarySongTableHeader {
        LibraryTableHeaderCell("#", Modifier.width(LibraryDensity.indexColumnWidth))
        LibraryTableHeaderCell("歌曲", Modifier.weight(2.2f))
        LibraryTableHeaderCell("歌手", Modifier.weight(1.2f))
        LibraryTableHeaderCell("专辑", Modifier.weight(1.5f))
        LibraryTableHeaderCell("音质", Modifier.weight(.72f))
        LibraryTableHeaderCell("时长", Modifier.weight(.72f))
        Spacer(Modifier.width(LibraryDensity.actionsColumnWidth))
    }
}
