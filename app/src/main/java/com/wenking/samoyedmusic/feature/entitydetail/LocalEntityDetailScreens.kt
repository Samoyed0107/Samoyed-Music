package com.wenking.samoyedmusic.feature.entitydetail

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.wenking.samoyedmusic.core.common.CompactPageVisualPolicy
import com.wenking.samoyedmusic.core.common.KcpPage
import com.wenking.samoyedmusic.core.design.miniPlayerScrollClearance
import com.wenking.samoyedmusic.core.design.*
import com.wenking.samoyedmusic.core.model.Song
import com.wenking.samoyedmusic.feature.download.ManagedDownloadDeleteSummary
import com.wenking.samoyedmusic.feature.library.components.*
import com.wenking.samoyedmusic.feature.localmusic.*
import com.wenking.samoyedmusic.feature.playlist.PlaylistAddRequest
import com.wenking.samoyedmusic.feature.songaction.SongActionContext
import com.wenking.samoyedmusic.feature.songaction.SongActionRequest
import com.wenking.samoyedmusic.playback.PlayerUiState
import com.wenking.samoyedmusic.playback.PlaybackQueueEntry
import kotlinx.coroutines.launch

internal val canonicalGroupedDetailToolbarLabels = listOf("搜索", "排序", "管理")

internal fun groupedDetailSelectionPolicy(
    section: LocalDownloadSection,
    selectedTracks: List<LocalDownloadTrack>,
): CollectionSelectionActionPolicy = if (section == LocalDownloadSection.Downloaded) {
    CollectionSelectionPolicies.download
} else {
    localUnionSelectionPolicy(localSelectionPlan(selectedTracks))
}

internal enum class LocalGroupedDetailKind { Artist, Album }

internal fun groupedDetailSortSpec(
    section: LocalDownloadSection,
    kind: LocalGroupedDetailKind,
) = localTrackSortSpec(
    when (kind) {
        LocalGroupedDetailKind.Artist -> when (section) {
            LocalDownloadSection.Local -> SongCollectionSortContext.LocalArtistSongs
            LocalDownloadSection.Downloaded -> SongCollectionSortContext.DownloadArtistSongs
        }
        LocalGroupedDetailKind.Album -> when (section) {
            LocalDownloadSection.Local -> SongCollectionSortContext.LocalAlbumSongs
            LocalDownloadSection.Downloaded -> SongCollectionSortContext.DownloadAlbumSongs
        }
    },
)

internal data class LocalGroupedDetailScreenModel(
    val title: String,
    val subtitle: String,
    val tracks: List<LocalDownloadTrack>,
    val songActionContext: SongActionContext,
    val showSearch: Boolean,
    val heroArtwork: Boolean,
    val kind: LocalGroupedDetailKind,
)

internal fun localArtistScreenModel(detail: LocalArtistDetail): LocalGroupedDetailScreenModel =
    LocalGroupedDetailScreenModel(
        title = detail.artist,
        subtitle = if (detail.section == LocalDownloadSection.Downloaded) {
            "下载歌手 · ${detail.tracks.size}首歌曲"
        } else {
            "本地歌手 · ${detail.tracks.size}首歌曲"
        },
        tracks = detail.tracks,
        songActionContext = if (detail.section == LocalDownloadSection.Downloaded) {
            SongActionContext.DownloadCollection
        } else {
            SongActionContext.LocalArtist
        },
        showSearch = true,
        heroArtwork = false,
        kind = LocalGroupedDetailKind.Artist,
    )

internal fun localAlbumScreenModel(detail: LocalAlbumDetail): LocalGroupedDetailScreenModel =
    LocalGroupedDetailScreenModel(
        title = detail.title,
        subtitle = "${detail.artist} · ${detail.year} · ${detail.tracks.size}首 · " +
            if (detail.section == LocalDownloadSection.Downloaded) "下载" else "本地",
        tracks = detail.tracks,
        songActionContext = if (detail.section == LocalDownloadSection.Downloaded) {
            SongActionContext.DownloadCollection
        } else {
            SongActionContext.LocalAlbum
        },
        showSearch = true,
        heroArtwork = true,
        kind = LocalGroupedDetailKind.Album,
    )

@Composable
fun LocalArtistSongsScreen(
    detail: LocalArtistDetail,
    playerState: PlayerUiState,
    onBack: () -> Unit,
    onPlayQueue: (List<Song>, Int) -> Unit,
    onQueueNext: (List<Song>) -> Unit,
    onPlayPause: () -> Unit,
    onSongActionRequest: (SongActionRequest) -> Unit,
    onVideoClick: (String) -> Unit,
    onRemoveExternalTracks: (List<String>) -> Int,
    onDeleteDownloadTracks: suspend (List<String>) -> ManagedDownloadDeleteSummary,
    onPlayQueueEntries: (List<PlaybackQueueEntry>, Int) -> Unit = { entries, index ->
        onPlayQueue(entries.map { requireNotNull(it.song) }, index)
    },
    onQueueNextEntries: (List<PlaybackQueueEntry>) -> Unit = { entries ->
        onQueueNext(entries.map { requireNotNull(it.song) })
    },
    modifier: Modifier = Modifier,
    onCollectionSearchActiveChange: (Boolean) -> Unit = {},
    onAddToPlaylist: (PlaylistAddRequest) -> Unit = {},
) = LocalGroupedSongsScreen(
    model = localArtistScreenModel(detail), detailId = detail.id, section = detail.section,
    playerState = playerState, onBack = onBack, onPlayQueue = onPlayQueue, onQueueNext = onQueueNext,
    onPlayPause = onPlayPause, onSongActionRequest = onSongActionRequest, onVideoClick = onVideoClick,
    onRemoveExternalTracks = onRemoveExternalTracks, onDeleteDownloadTracks = onDeleteDownloadTracks,
    onPlayQueueEntries = onPlayQueueEntries, onQueueNextEntries = onQueueNextEntries,
    onCollectionSearchActiveChange = onCollectionSearchActiveChange, onAddToPlaylist = onAddToPlaylist,
    modifier = modifier,
)

@Composable
fun LocalAlbumSongsScreen(
    detail: LocalAlbumDetail,
    playerState: PlayerUiState,
    onBack: () -> Unit,
    onPlayQueue: (List<Song>, Int) -> Unit,
    onQueueNext: (List<Song>) -> Unit,
    onPlayPause: () -> Unit,
    onSongActionRequest: (SongActionRequest) -> Unit,
    onVideoClick: (String) -> Unit,
    onRemoveExternalTracks: (List<String>) -> Int,
    onDeleteDownloadTracks: suspend (List<String>) -> ManagedDownloadDeleteSummary,
    onPlayQueueEntries: (List<PlaybackQueueEntry>, Int) -> Unit = { entries, index ->
        onPlayQueue(entries.map { requireNotNull(it.song) }, index)
    },
    onQueueNextEntries: (List<PlaybackQueueEntry>) -> Unit = { entries ->
        onQueueNext(entries.map { requireNotNull(it.song) })
    },
    onAddToPlaylist: (PlaylistAddRequest) -> Unit = {},
    onCollectionSearchActiveChange: (Boolean) -> Unit = {},
    modifier: Modifier = Modifier,
) = LocalGroupedSongsScreen(
    model = localAlbumScreenModel(detail), detailId = detail.id, section = detail.section,
    playerState = playerState, onBack = onBack, onPlayQueue = onPlayQueue, onQueueNext = onQueueNext,
    onPlayPause = onPlayPause, onSongActionRequest = onSongActionRequest, onVideoClick = onVideoClick,
    onRemoveExternalTracks = onRemoveExternalTracks, onDeleteDownloadTracks = onDeleteDownloadTracks,
    onPlayQueueEntries = onPlayQueueEntries, onQueueNextEntries = onQueueNextEntries,
    onCollectionSearchActiveChange = onCollectionSearchActiveChange, onAddToPlaylist = onAddToPlaylist,
    modifier = modifier,
)

@Composable
private fun LocalGroupedSongsScreen(
    model: LocalGroupedDetailScreenModel,
    detailId: String,
    section: LocalDownloadSection,
    playerState: PlayerUiState,
    onBack: () -> Unit,
    onPlayQueue: (List<Song>, Int) -> Unit,
    onQueueNext: (List<Song>) -> Unit,
    onPlayPause: () -> Unit,
    onSongActionRequest: (SongActionRequest) -> Unit,
    onVideoClick: (String) -> Unit,
    onRemoveExternalTracks: (List<String>) -> Int,
    onDeleteDownloadTracks: suspend (List<String>) -> ManagedDownloadDeleteSummary,
    onPlayQueueEntries: (List<PlaybackQueueEntry>, Int) -> Unit,
    onQueueNextEntries: (List<PlaybackQueueEntry>) -> Unit,
    onCollectionSearchActiveChange: (Boolean) -> Unit,
    onAddToPlaylist: (PlaylistAddRequest) -> Unit,
    modifier: Modifier,
) {
    val sortSpec = remember(section, model.kind) { groupedDetailSortSpec(section, model.kind) }
    val sortOptions = sortSpec.options
    var search by remember(detailId) { mutableStateOf(CollectionSearchState()) }
    val sortPreferences = rememberCollectionSortPreferenceStore()
    val sortPreferenceScope = remember(section, model.kind, detailId) {
        collectionSortPreferenceScope("device-group", section.name, model.kind.name, detailId)
    }
    var sortState by remember(sortPreferenceScope) {
        mutableStateOf(sortSpec.state(sortPreferences.read(sortPreferenceScope, sortOptions)))
    }
    var sortExpanded by remember(detailId) { mutableStateOf(false) }
    var selection by remember(detailId) { mutableStateOf(CollectionSelectionState<String>()) }
    var confirmation by remember(detailId) { mutableStateOf<LocalConfirmationRequest?>(null) }
    var notice by remember(detailId) { mutableStateOf<String?>(null) }
    val operationScope = rememberCoroutineScope()
    val collection = localTrackCollectionResult(model.tracks, search, sortState, sortOptions)
    val visibleTracks = collection.tracks
    val selectedTracks = visibleTracks.filter { it.id in selection.selectedIds }
    val selectedPlan = localSelectionPlan(selectedTracks)
    val selectionPolicy = groupedDetailSelectionPolicy(section, selectedTracks)
    val queueEntries = visibleTracks
        .filter(LocalDownloadTrack::isPlaybackEligible)
        .map(LocalDownloadTrack::asPlaybackQueueEntry)
    val widthDp = LocalConfiguration.current.screenWidthDp
    val isPhone = widthDp < CompactPageVisualPolicy.PhoneBreakpointDp
    val sortPresentation = collectionPickerPresentation(widthDp)
    val confirmationPresentation = collectionAdaptiveSurfacePresentation(widthDp)

    LibraryCollectionSearchActivity(search.isActive, onCollectionSearchActiveChange)
    LibraryCollectionBackHandler(
        searchActive = search.isActive,
        selectionActive = selection.isActive,
        onCancelSearch = { search = search.cancel() },
        onExitSelection = { selection = selection.exit() },
    )
    LaunchedEffect(visibleTracks.map(LocalDownloadTrack::id)) {
        selection = selection.reconcile(visibleTracks.map(LocalDownloadTrack::id))
    }

    KcpPage(
        modifier = modifier,
        contentLane = KcpContentLane.Library,
        compactHorizontalPadding = if (isPhone) 0.dp else null,
    ) {
        DetailAtmosphere(Modifier.matchParentSize())
        Column(Modifier.fillMaxSize()) {
            LazyColumn(
                modifier = Modifier.fillMaxWidth().weight(1f),
                contentPadding = PaddingValues(
                    start = if (isPhone) 12.dp else 0.dp,
                    end = if (isPhone) 12.dp else 0.dp,
                    top = if (isPhone) CompactPageVisualPolicy.PhoneTopContentInset else 0.dp,
                    bottom = if (selection.isActive) KcpSpacing.sm else miniPlayerScrollClearance(
                        if (isPhone) CompactPageVisualPolicy.PhoneBottomContentInset else KcpSpacing.xs,
                    ),
                ),
            ) {
                item("local-grouped-hero") {
                    if (isPhone) {
                        Row(
                            Modifier
                                .fillMaxWidth()
                                .heightIn(min = if (model.heroArtwork) 96.dp else 64.dp)
                                .padding(horizontal = 4.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            KcpRaisedBackButton(onClick = onBack, contentDescription = "返回本地音乐")
                            Spacer(Modifier.width(12.dp))
                            if (model.heroArtwork) {
                                EntityArtwork(model.title, model.title, 72.dp)
                                Spacer(Modifier.width(14.dp))
                            }
                            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                Text(
                                    model.title,
                                    style = MaterialTheme.typography.titleLarge,
                                    color = KcpTheme.colors.textPrimary,
                                    fontWeight = FontWeight.Bold,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                Text(
                                    model.subtitle,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = KcpTheme.colors.textSecondary,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                    } else {
                        Row(
                            Modifier.fillMaxWidth().heightIn(min = if (model.heroArtwork) 184.dp else 112.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            LibraryCircleAction(LibraryIconGraphic.Back, "返回本地音乐", onBack)
                            Spacer(Modifier.width(KcpSpacing.xl))
                            if (model.heroArtwork) {
                                EntityArtwork(model.title, model.title, 148.dp)
                                Spacer(Modifier.width(KcpSpacing.xxl))
                            }
                            Column(Modifier.weight(1f)) {
                                Text(model.title, style = MaterialTheme.typography.displaySmall, color = KcpTheme.colors.textPrimary, fontWeight = FontWeight.Bold)
                                Text(model.subtitle, style = MaterialTheme.typography.titleMedium, color = KcpTheme.colors.textSecondary)
                            }
                        }
                    }
                }
                stickyHeader("local-grouped-toolbar") {
                    Column(
                        Modifier
                            .fillMaxWidth()
                            .background(KcpTheme.colors.background)
                            .padding(horizontal = if (isPhone) 4.dp else 0.dp),
                    ) {
                        when {
                            search.isActive -> LibraryScopedSearchBar(search, { search = search.updateQuery(it) }, { search = search.cancel() })
                            selection.isActive -> LibrarySelectionHeader(
                                selectedCount = selection.selectedCount,
                                allSelected = visibleTracks.isNotEmpty() && selection.isAllSelected(visibleTracks.map(LocalDownloadTrack::id)),
                                onToggleAll = {
                                    selection = if (selection.isAllSelected(visibleTracks.map(LocalDownloadTrack::id))) {
                                        selection.deselectAll()
                                    } else {
                                        selection.selectAll(visibleTracks.map(LocalDownloadTrack::id))
                                    }
                                },
                                onDone = { selection = selection.exit() },
                            )
                            else -> LibraryListToolbar(
                                songCount = visibleTracks.size,
                                onPlayAll = { if (queueEntries.isNotEmpty()) onPlayQueueEntries(queueEntries, 0) },
                                actions = listOf(
                                    LibraryToolbarAction("搜索", LibraryIconGraphic.Search, onClick = {
                                        sortExpanded = false
                                        search = search.activate()
                                    }),
                                    LibraryToolbarAction(
                                        "排序", LibraryIconGraphic.Sort, onClick = { sortExpanded = !sortExpanded },
                                        triggerAnchoredContent = {
                                            LibrarySortPicker(
                                                expanded = sortExpanded && !search.isActive && !selection.isActive,
                                                presentation = sortPresentation,
                                                state = sortState,
                                                options = sortOptions,
                                                onOptionSelected = { option ->
                                                    sortState = sortState.select(option.id, sortOptions)
                                                    sortPreferences.write(
                                                        sortPreferenceScope, sortState.selectedOptionId, sortOptions,
                                                    )
                                                    sortExpanded = false
                                                },
                                                onDismissRequest = { sortExpanded = false },
                                            )
                                        },
                                    ),
                                    LibraryToolbarAction("管理", LibraryIconGraphic.Manage, onClick = {
                                        sortExpanded = false
                                        selection = selection.enter()
                                    }),
                                ),
                            )
                        }
                        if (androidx.compose.ui.platform.LocalConfiguration.current.screenWidthDp >= 600) DetailSongTableHeader()
                    }
                }
                if (collection.isExplicitNoResult) {
                    item("local-grouped-no-results") {
                        LibrarySearchNoResults(search.query, Modifier.fillMaxWidth())
                    }
                } else {
                    itemsIndexed(visibleTracks, key = { _, track -> track.id }) { index, track ->
                        val song = track.asPlaybackSong()
                        val current = playerState.currentSong?.id == song.id
                        LibrarySongRow(
                            presentation = com.wenking.samoyedmusic.feature.library.components.responsiveLibrarySongRowPresentation(),
                            rowNumber = index + 1,
                            title = track.title,
                            titleMatchRanges = collection.titleMatches[track.id].orEmpty(),
                            isCurrentSong = current,
                            isPlaying = current && playerState.isPlaying,
                            compactDisplay = com.wenking.samoyedmusic.feature.library.components.CanonicalSongRowDisplay(
                                artist = if (track is LocalExternalTrack && !track.isPlayable) {
                                    "${track.artist} · ${track.availabilityLabel ?: "不可播放"}"
                                } else track.artist,
                                highestKnownQuality = track.quality,
                                durationLabel = formatLibraryDuration(track.durationMs),
                            ),
                            onRowPlayback = {
                                val request = localPlaybackRequest(visibleTracks, track.id)
                                if (request != null) {
                                    if (current) onPlayPause()
                                    else onPlayQueueEntries(request.entries, request.startIndex)
                                }
                            },
                            onOverflow = { anchor ->
                                requestLocalTrackSongActions(
                                    track = track,
                                    context = model.songActionContext,
                                    anchor = anchor,
                                    onRemoveLocalConfirmed = null,
                                    onSongActionRequest = onSongActionRequest,
                                )
                            },
                            artwork = {
                                LocalArtwork(
                                    track = track,
                                    size = if (isPhone) 48.dp else LibraryDensity.songArtworkSize,
                                )
                            },
                            titleTrailing = {
                                if (track is LocalExternalTrack && !track.isPlayable) {
                                    Text(
                                        text = track.availabilityLabel ?: "不可播放",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = KcpTheme.colors.textSecondary,
                                    )
                                }
                            },
                            onMv = null,
                            selection = selection.takeIf { it.isActive }?.let {
                                LibrarySongRowSelection(track.id in it.selectedIds) { selection = selection.toggle(track.id) }
                            },
                            metadata = {
                                LibraryMetadataCell(track.artist, Modifier.weight(CanonicalSongColumnMetrics.artistWeight))
                                LibraryQualityCell(track.quality, Modifier.weight(CanonicalSongColumnMetrics.qualityWeight))
                                LibraryMetadataCell(formatLibraryDuration(track.durationMs), Modifier.weight(CanonicalSongColumnMetrics.durationWeight))
                            },
                            playbackEnabled = track.isPlaybackEligible(),
                        )
                    }
                }
            }
            if (selection.isActive) {
                LibrarySelectionActionBar(
                    policy = selectionPolicy,
                    selectedCount = selection.selectedCount,
                    onAction = { action ->
                        when (action) {
                            CollectionSelectionActionId.Play -> selectedPlan.playbackEntries.takeIf { it.isNotEmpty() }
                                ?.let { onPlayQueueEntries(it, 0) }
                            CollectionSelectionActionId.PlayNext -> selectedPlan.playbackEntries.takeIf { it.isNotEmpty() }
                                ?.let(onQueueNextEntries)
                            CollectionSelectionActionId.AddTo -> PlaylistAddRequest.of(
                                selectedPlan.playlistSongs.takeIf { selectedPlan.allPlaylistEligible }.orEmpty(),
                            )?.let {
                                onAddToPlaylist(it)
                                selection = selection.exit()
                            }
                            CollectionSelectionActionId.RemoveLocal -> confirmation = localConfirmationRequest(
                                LocalConfirmationKind.RemoveLocal,
                                selectedTracks.filterIsInstance<LocalExternalTrack>(),
                            )
                            CollectionSelectionActionId.DeleteDownload -> confirmation = localConfirmationRequest(
                                LocalConfirmationKind.DeleteDownload,
                                selectedTracks.filterIsInstance<DownloadedKugouTrack>(),
                            )
                            else -> Unit
                        }
                    },
                )
            }
        }

        confirmation?.let { request ->
            LocalConfirmationSurface(
                request = request,
                presentation = confirmationPresentation,
                onDismiss = { confirmation = null },
                onConfirm = {
                    when (request.kind) {
                        LocalConfirmationKind.RemoveLocal -> {
                            val affected = onRemoveExternalTracks(request.trackIds)
                            notice = "已从本地音乐移除 $affected 首"
                        }
                        LocalConfirmationKind.DeleteDownload -> {
                            notice = "正在删除 ${request.trackIds.size} 首…"
                            operationScope.launch {
                                notice = managedDownloadDeleteNotice(onDeleteDownloadTracks(request.trackIds))
                            }
                        }
                    }
                    selection = selection.exit()
                    confirmation = null
                },
            )
        }
        notice?.let { LocalNoticeSurface(it) { notice = null } }
    }
}
