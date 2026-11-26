package com.wenking.samoyedmusic.feature.discover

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
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.wenking.samoyedmusic.core.common.KcpPage
import com.wenking.samoyedmusic.core.design.miniPlayerScrollClearance
import com.wenking.samoyedmusic.core.design.KcpContentLane
import com.wenking.samoyedmusic.core.design.KcpDimensions
import com.wenking.samoyedmusic.core.design.KcpRadii
import com.wenking.samoyedmusic.core.design.KcpSpacing
import com.wenking.samoyedmusic.core.design.KcpTheme
import com.wenking.samoyedmusic.core.model.Song
import com.wenking.samoyedmusic.core.remote.RemoteDataResult
import com.wenking.samoyedmusic.feature.entitydetail.FakeEntityDetailCatalog
import com.wenking.samoyedmusic.feature.library.components.CollectionSelectionActionId
import com.wenking.samoyedmusic.feature.library.components.CollectionSelectionState
import com.wenking.samoyedmusic.feature.library.components.CanonicalCollectionSongTableHeader
import com.wenking.samoyedmusic.feature.library.components.CanonicalSongColumnMetrics
import com.wenking.samoyedmusic.feature.library.components.LibraryCircleAction
import com.wenking.samoyedmusic.feature.library.components.LibraryCollectionBackHandler
import com.wenking.samoyedmusic.feature.library.components.LibraryDensity
import com.wenking.samoyedmusic.feature.library.components.LibraryIcon
import com.wenking.samoyedmusic.feature.library.components.LibraryIconGraphic
import com.wenking.samoyedmusic.feature.library.components.LibraryListToolbar
import com.wenking.samoyedmusic.feature.library.components.LibraryMetadataCell
import com.wenking.samoyedmusic.feature.library.components.LibraryQualityCell
import com.wenking.samoyedmusic.feature.library.components.LibrarySegmentedControl
import com.wenking.samoyedmusic.feature.library.components.LibrarySelectionActionBar
import com.wenking.samoyedmusic.feature.library.components.LibrarySelectionHeader
import com.wenking.samoyedmusic.feature.library.components.LibrarySongRow
import com.wenking.samoyedmusic.feature.library.components.LibrarySongRowSelection
import com.wenking.samoyedmusic.feature.library.components.LibraryToolbarAction
import com.wenking.samoyedmusic.feature.library.components.dispatchCollectionSongRowPlayback
import com.wenking.samoyedmusic.feature.library.components.formatLibraryDuration
import com.wenking.samoyedmusic.feature.library.components.isCurrentCollectionSongRow
import com.wenking.samoyedmusic.feature.download.ManagedDownloadPlan
import com.wenking.samoyedmusic.feature.download.ProductionDownloadLibrary
import com.wenking.samoyedmusic.feature.localmusic.LocalNoticeSurface
import com.wenking.samoyedmusic.feature.playlist.StandardManagedBatchDownloadQualitySurface
import com.wenking.samoyedmusic.feature.localmusic.managedDownloadBatchNotice
import com.wenking.samoyedmusic.feature.playlist.PlaylistAddRequest
import com.wenking.samoyedmusic.feature.songaction.SongActionContext
import com.wenking.samoyedmusic.feature.songaction.SongActionRequest
import com.wenking.samoyedmusic.feature.songaction.SongInformation
import com.wenking.samoyedmusic.feature.songaction.remoteSongActionRequest
import com.wenking.samoyedmusic.playback.PlaybackQueueEntry
import com.wenking.samoyedmusic.playback.PlayerUiState
import kotlinx.coroutines.launch

@Composable
fun DailyRecommendationScreen(
    playerState: PlayerUiState,
    downloadLibrary: ProductionDownloadLibrary,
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
    downloadLibrary: ProductionDownloadLibrary,
    onBack: () -> Unit,
    onPlayQueueEntries: (List<PlaybackQueueEntry>, Int) -> Unit,
    onQueueNextEntries: (List<PlaybackQueueEntry>) -> Unit,
    onPlayPause: () -> Unit,
    onShareEntry: (PlaybackQueueEntry) -> Unit,
    onShowInformation: (SongInformation) -> Unit,
    onRemoteVideoClick: ((com.wenking.samoyedmusic.feature.video.SongRowMvTarget) -> Unit)? = null,
    modifier: Modifier = Modifier,
) {
    LitePublicRankingScreen(
        playerState = playerState,
        downloadLibrary = downloadLibrary,
        onBack = onBack,
        onPlayQueueEntries = onPlayQueueEntries,
        onQueueNextEntries = onQueueNextEntries,
        onPlayPause = onPlayPause,
        onShareEntry = onShareEntry,
        onShowInformation = onShowInformation,
        onRemoteVideoClick = onRemoteVideoClick,
        modifier = modifier,
    )
}

@Composable
internal fun NewSongRecommendationScreen(
    feed: RemoteDataResult<List<DiscoverNewSongProviderItem>>?,
    qualifyPlayback: (List<Song>) -> List<PlaybackQueueEntry>,
    onRetry: () -> Unit,
    playerState: PlayerUiState,
    downloadLibrary: ProductionDownloadLibrary,
    onBack: () -> Unit,
    onPlayQueue: (List<Song>, Int) -> Unit,
    onQueueNext: (List<Song>) -> Unit,
    onPlayPause: () -> Unit,
    onSongActionRequest: (SongActionRequest) -> Unit,
    onAddToPlaylist: (PlaylistAddRequest) -> Unit,
    onVideoClick: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val songs = remember(feed) {
        (feed as? RemoteDataResult.Success)?.value.orEmpty().map(DiscoverNewSongProviderItem::song)
    }
    if (songs.isEmpty()) {
        RecommendationPage("新歌推荐", onBack, modifier) {
            item {
                when (feed) {
                    null -> RecommendationStatusRow("正在加载新歌推荐…")
                    is RemoteDataResult.Success -> RecommendationStatusRow("暂时没有可用的新歌推荐", "重试", onRetry)
                    is RemoteDataResult.Failure -> RecommendationStatusRow("新歌推荐加载失败", "重试", onRetry)
                }
            }
        }
        return
    }
    DiscoverReadOnlyCollectionScreen(
        collection = DiscoverReadOnlyCollection(
            id = "discover-new-song-recommendations",
            kind = DiscoverCollectionKind.NewSongs,
            title = "新歌推荐",
            subtitle = "精选新歌",
            songs = songs,
        ),
        qualifiedQueueEntries = remember(songs) { qualifyPlayback(songs) },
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
    downloadLibrary: ProductionDownloadLibrary,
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
    qualifiedQueueEntries: List<PlaybackQueueEntry>? = null,
) {
    var selection by remember(collection.id) { mutableStateOf(CollectionSelectionState<String>()) }
    var pendingDownloadPlan by remember { mutableStateOf<ManagedDownloadPlan?>(null) }
    var downloadNotice by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()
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
        StandardManagedBatchDownloadQualitySurface(
            songs = plan.eligibleMissingSongs,
            isDownloadRootReady = plan.isRootReady,
            repository = downloadLibrary.standardDownloadCapabilities,
            onConfirm = { _, quality ->
                pendingDownloadPlan = null
                selection = selection.exit()
                scope.launch {
                    downloadNotice = managedDownloadBatchNotice(
                        downloadLibrary.confirmDownloads(plan, quality),
                    )
                }
            },
            onDismiss = { pendingDownloadPlan = null },
        )
    }
    downloadNotice?.let { notice ->
        LocalNoticeSurface(notice = notice, onDismiss = { downloadNotice = null })
    }

    KcpPage(modifier = modifier, contentLane = KcpContentLane.Library) {
        Column(Modifier.fillMaxSize()) {
            LazyColumn(
                modifier = Modifier.weight(1f).fillMaxWidth(),
                contentPadding = PaddingValues(
                    bottom = if (selection.isActive) KcpSpacing.xs else miniPlayerScrollClearance(KcpSpacing.xs),
                ),
            ) {
                item("collection-hero") {
                    DiscoverCollectionHeader(
                        collection = collection,
                        onBack = onBack,
                        onPlayAll = onPlayAll,
                    )
                }
                if (rankingSourceSelection != null) {
                    item("ranking-source") {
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
                }
                stickyHeader("collection-toolbar") {
                    Column(Modifier.background(KcpTheme.colors.background)) {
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
                        if (androidx.compose.ui.platform.LocalConfiguration.current.screenWidthDp >= 600) com.wenking.samoyedmusic.feature.library.components.CanonicalCompactSongTableHeader()
                    }
                }
                itemsIndexed(songs, key = { _, song -> song.id }) { index, song ->
                    val isCurrent = isCurrentCollectionSongRow(playerState, song, index, qualifiedQueueEntries)
                    LibrarySongRow(
                        presentation = com.wenking.samoyedmusic.feature.library.components.responsiveLibrarySongRowPresentation(),
                        rowNumber = index + 1,
                        title = song.title,
                        isCurrentSong = isCurrent,
                        isPlaying = isCurrent && playerState.isPlaying,
                        compactDisplay = com.wenking.samoyedmusic.feature.library.components.CanonicalSongRowDisplay(
                            artist = song.artist,
                            // Catalog-only quality does not establish highest Provider rendition.
                            durationLabel = formatLibraryDuration(song.durationMs),
                        ),
                        onRowPlayback = {
                            dispatchCollectionSongRowPlayback(
                                collectionQueue = songs,
                                selectedIndex = index,
                                playerState = playerState,
                                onPlayQueue = onPlayQueue,
                                onToggleCurrentSong = onPlayPause,
                                qualifiedQueueEntries = qualifiedQueueEntries,
                            )
                        },
                        onOverflow = { anchor ->
                            onSongActionRequest(
                                remoteSongActionRequest(
                                    song = song,
                                    context = SongActionContext.RemoteCatalog,
                                    anchor = anchor,
                                    sourceRemoval = null,
                                ),
                            )
                        },
                        onMv = null,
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
                            LibraryMetadataCell(song.artist, Modifier.weight(CanonicalSongColumnMetrics.artistWeight))
                            LibraryQualityCell(song.quality, Modifier.weight(CanonicalSongColumnMetrics.qualityWeight))
                            LibraryMetadataCell(formatLibraryDuration(song.durationMs), Modifier.weight(CanonicalSongColumnMetrics.durationWeight))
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
