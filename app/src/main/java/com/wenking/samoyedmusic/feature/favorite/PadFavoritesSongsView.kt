package com.wenking.samoyedmusic.feature.favorite

import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.wenking.samoyedmusic.core.common.CompactPageVisualPolicy
import com.wenking.samoyedmusic.core.design.miniPlayerScrollClearance
import com.wenking.samoyedmusic.core.design.KcpSpacing
import com.wenking.samoyedmusic.core.design.KcpTheme
import com.wenking.samoyedmusic.core.design.SoftMaterialLevel
import com.wenking.samoyedmusic.core.design.SoftRaisedBox
import com.wenking.samoyedmusic.core.model.Song
import com.wenking.samoyedmusic.feature.download.ManagedDownloadPlan
import com.wenking.samoyedmusic.feature.download.ProductionDownloadLibrary
import com.wenking.samoyedmusic.feature.library.components.CanonicalSongColumnMetrics
import com.wenking.samoyedmusic.feature.library.components.CanonicalSongColumnMode
import com.wenking.samoyedmusic.feature.library.components.CanonicalSongColumnPolicy
import com.wenking.samoyedmusic.feature.library.components.CanonicalSongRowDisplay
import com.wenking.samoyedmusic.feature.library.components.CollectionSelectionActionId
import com.wenking.samoyedmusic.feature.library.components.LibraryDensity
import com.wenking.samoyedmusic.feature.library.components.LibraryEmptyState
import com.wenking.samoyedmusic.feature.library.components.LibraryHighlightedMatchText
import com.wenking.samoyedmusic.feature.library.components.LibraryIcon
import com.wenking.samoyedmusic.feature.library.components.LibraryIconGraphic
import com.wenking.samoyedmusic.feature.library.components.LibraryMetadataCell
import com.wenking.samoyedmusic.feature.library.components.LibraryQualityBadge
import com.wenking.samoyedmusic.feature.library.components.LibraryQualityCell
import com.wenking.samoyedmusic.feature.library.components.LibraryScopedSearchBar
import com.wenking.samoyedmusic.feature.library.components.LibrarySearchNoResults
import com.wenking.samoyedmusic.feature.library.components.LibrarySelectionActionBar
import com.wenking.samoyedmusic.feature.library.components.LibrarySelectionHeader
import com.wenking.samoyedmusic.feature.library.components.LibrarySongRow
import com.wenking.samoyedmusic.feature.library.components.LibrarySongRowPresentation
import com.wenking.samoyedmusic.feature.library.components.LibrarySongRowSelection
import com.wenking.samoyedmusic.feature.library.components.LibrarySortPicker
import com.wenking.samoyedmusic.feature.library.components.rememberCollectionSortPreferenceStore
import com.wenking.samoyedmusic.feature.library.components.LibraryVipBadge
import com.wenking.samoyedmusic.feature.library.components.canonicalResponsiveSongColumnPolicy
import com.wenking.samoyedmusic.feature.library.components.collectionPickerPresentation
import com.wenking.samoyedmusic.feature.library.components.dispatchCollectionSongRowPlayback
import com.wenking.samoyedmusic.feature.localmusic.LocalNoticeSurface
import com.wenking.samoyedmusic.feature.localmusic.managedDownloadBatchNotice
import com.wenking.samoyedmusic.feature.metadata.MetadataQualityEvidence
import com.wenking.samoyedmusic.feature.metadata.rememberProviderSongTruthForSongs
import com.wenking.samoyedmusic.feature.metadata.metadataArtistPresentation
import com.wenking.samoyedmusic.feature.metadata.metadataTitlePresentation
import com.wenking.samoyedmusic.feature.metadata.songMetadataPresentation
import com.wenking.samoyedmusic.feature.playlist.PlaylistAddRequest
import com.wenking.samoyedmusic.feature.playlist.StandardManagedBatchDownloadQualitySurface
import com.wenking.samoyedmusic.feature.songaction.SongActionContext
import com.wenking.samoyedmusic.feature.songaction.SongActionRequest
import com.wenking.samoyedmusic.feature.songaction.remoteSongActionRequest
import com.wenking.samoyedmusic.playback.PlayerUiState
import kotlinx.coroutines.launch

/**
 * G03 — Favorites / 收藏歌曲
 *
 * Implements the 2560x1600 Pad horizontal view authority (Node ID 42:490):
 * - Library Toolbar: play all capsule button, song count, search, sort, and batch management
 * - Canonical Song Table: Header (#, 歌曲, 时长, 操作) and reusable LibrarySongRow
 * - Non-blocking metadata completion from W1 + optimistic playback from W2
 * - Resident Mini Player coordinate bottom spacer
 */
@Composable
internal fun PadFavoritesSongsView(
    songs: List<Song>,
    playerState: PlayerUiState,
    onPlayQueue: (List<Song>, Int) -> Unit,
    onQueueNext: (List<Song>) -> Unit,
    onPlayPause: () -> Unit,
    onSongActionRequest: (SongActionRequest) -> Unit,
    downloadLibrary: ProductionDownloadLibrary,
    onAddToPlaylist: (PlaylistAddRequest) -> Unit,
    onVideoClick: (String) -> Unit = {},
    allowPlayback: Boolean = true,
    allowActions: Boolean = true,
    sortPreferenceScope: String? = null,
    modifier: Modifier = Modifier,
) {
    val sortPreferences = rememberCollectionSortPreferenceStore()
    var songsState by rememberSaveable(sortPreferenceScope, stateSaver = FavoriteSongsCollectionState.Saver) {
        mutableStateOf(FavoriteSongsCollectionState(
            selectedSortOptionId = sortPreferenceScope?.let {
                sortPreferences.read(it, favoriteSongSortOptions)
            } ?: favoriteSongSortOptions.first().id,
        ))
    }
    var sortExpanded by remember { mutableStateOf(false) }
    val listState = rememberLazyListState()
    var pendingDownloadPlan by remember { mutableStateOf<ManagedDownloadPlan?>(null) }
    var downloadNotice by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()

    LaunchedEffect(songs) {
        songsState = songsState.reconcileSongs(songs)
    }

    BoxWithConstraints(modifier = modifier.fillMaxSize()) {
        val isPhone = maxWidth < 600.dp
        val presentation = collectionPickerPresentation(maxWidth.value.toInt())
        val results = songsState.searchResults(songs)
        val sortedSongs = songsState.sortedSongs(songs)
        val displayedSongs = songsState.displayedSongs(songs)
        val selectedIds = songsState.selection.selectedIds.toSet()
        val selectedSongs = sortedSongs.filter { it.id in selectedIds }
        val downloadPlan = downloadLibrary.planDownloads(selectedSongs)
        val columnPolicy = if (isPhone) {
            CanonicalSongColumnPolicy(
                mode = CanonicalSongColumnMode.Narrow,
                showArtistColumn = false,
                showQualityColumn = false,
                showDurationColumn = false,
            )
        } else {
            canonicalResponsiveSongColumnPolicy(maxWidth.value)
        }
        // Enrich verified privilege, duration and MV evidence without hiding base rows.
        val providerTruthState = rememberProviderSongTruthForSongs(songs, enrichMissingDuration = true)

        pendingDownloadPlan?.let { pendingPlan ->
            StandardManagedBatchDownloadQualitySurface(
                songs = pendingPlan.eligibleMissingSongs,
                isDownloadRootReady = pendingPlan.isRootReady,
                repository = downloadLibrary.standardDownloadCapabilities,
                onConfirm = { _, quality ->
                    pendingDownloadPlan = null
                    songsState = songsState.exitSelection()
                    scope.launch {
                        downloadNotice = managedDownloadBatchNotice(
                            downloadLibrary.confirmDownloads(pendingPlan, quality),
                        )
                    }
                },
                onDismiss = { pendingDownloadPlan = null },
            )
        }

        downloadNotice?.let { notice ->
            LocalNoticeSurface(notice = notice, onDismiss = { downloadNotice = null })
        }

        Column(Modifier.fillMaxSize()) {
            LazyColumn(
                modifier = Modifier.fillMaxWidth().weight(1f),
                state = listState,
                contentPadding = PaddingValues(
                    start = if (isPhone) 12.dp else 24.dp,
                    end = if (isPhone) 12.dp else 24.dp,
                    bottom = if (allowActions && songsState.selection.isActive) KcpSpacing.sm else {
                        miniPlayerScrollClearance(
                            if (isPhone) CompactPageVisualPolicy.PhoneBottomContentInset else 84.dp,
                        )
                    },
                ),
            ) {
                // Toolbar or Search or Selection
                item("g03-toolbar") {
                    when {
                        songsState.search.isActive -> {
                            LibraryScopedSearchBar(
                                state = songsState.search,
                                onQueryChange = { songsState = songsState.updateSearchQuery(it) },
                                onCancel = { songsState = songsState.cancelSearch() },
                                modifier = Modifier.padding(vertical = 8.dp),
                            )
                        }

                        songsState.selection.isActive -> {
                            LibrarySelectionHeader(
                                selectedCount = songsState.selection.selectedCount,
                                allSelected = songsState.selection.isAllSelected(sortedSongs.map(Song::id)),
                                onToggleAll = { songsState = songsState.toggleSelectAll(songs) },
                                onDone = { songsState = songsState.exitSelection() },
                                modifier = Modifier.padding(vertical = 8.dp),
                            )
                        }

                        else -> {
                            PadSongListToolbar(
                                songCount = songs.size,
                                playAllEnabled = allowPlayback && displayedSongs.isNotEmpty(),
                                manageEnabled = allowActions,
                                onPlayAll = {
                                    if (displayedSongs.isNotEmpty()) {
                                        onPlayQueue(displayedSongs, 0)
                                    }
                                },
                                onSearchClick = {
                                    sortExpanded = false
                                    songsState = songsState.activateSearch()
                                },
                                onSortClick = {
                                    sortExpanded = !sortExpanded
                                },
                                onManageClick = {
                                    sortExpanded = false
                                    songsState = songsState.enterSelection()
                                },
                                sortExpanded = sortExpanded,
                                modifier = Modifier.padding(horizontal = if (isPhone) 4.dp else 0.dp),
                                sortPickerContent = {
                                    LibrarySortPicker(
                                        expanded = sortExpanded && !songsState.search.isActive && !songsState.selection.isActive,
                                        presentation = presentation,
                                        state = songsState.sortState,
                                        options = favoriteSongSortOptions,
                                        onOptionSelected = { option ->
                                            songsState = songsState.selectSort(option.id)
                                            if (sortPreferenceScope != null) sortPreferences.write(
                                                sortPreferenceScope, songsState.selectedSortOptionId,
                                                favoriteSongSortOptions,
                                            )
                                            sortExpanded = false
                                        },
                                        onDismissRequest = { sortExpanded = false },
                                    )
                                },
                            )
                        }
                    }
                }

                // Table Header (Hidden on compact phone, shown on Pad)
                if (!isPhone) {
                    stickyHeader("g03-table-header") {
                        PadSongTableHeader(modifier = Modifier.fillMaxWidth().background(Color(0xFFF8FCFF)))
                    }
                }

                // Songs content
                when {
                    songs.isEmpty() -> {
                        item("g03-empty") {
                            LibraryEmptyState(
                                title = "暂无收藏的歌曲",
                                message = "收藏歌曲后会显示在这里",
                                modifier = Modifier.fillMaxWidth().padding(top = 48.dp),
                            )
                        }
                    }

                    results.isExplicitNoResult -> {
                        item("g03-no-results") {
                            LibrarySearchNoResults(
                                query = results.query,
                                modifier = Modifier.fillMaxWidth().padding(top = 48.dp),
                            )
                        }
                    }

                    else -> {
                        itemsIndexed(displayedSongs, key = { _, song -> song.id }) { index, song ->
                            val playback = favoriteSongPlaybackState(song, playerState)
                            val result = results.items.firstOrNull { it.item.id == song.id }
                            val providerTruth = providerTruthState.rows[song.id]
                            val presentationSong = song.copy(
                                quality = providerTruth?.highestKnownQuality ?: song.quality,
                                playbackAccess = providerTruth?.playbackAccess ?: song.playbackAccess,
                                durationMs = providerTruth?.durationMs ?: song.durationMs,
                            )
                            val presentation = songMetadataPresentation(
                                presentationSong,
                                MetadataQualityEvidence.CatalogWithoutDefaultStandard,
                            )
                            val titlePresentation = metadataTitlePresentation(
                                song.title,
                                result?.titleMatchRanges.orEmpty(),
                            )
                            val artistPresentation = metadataArtistPresentation(
                                song.artist,
                                result?.artistMatchRanges.orEmpty(),
                            )

                            LibrarySongRow(
                                rowNumber = index + 1,
                                title = titlePresentation.label,
                                titleMatchRanges = titlePresentation.matchRanges,
                                isCurrentSong = playback.isCurrent,
                                isPlaying = playback.isPlaying,
                                playbackEnabled = allowPlayback,
                                dimTitleWhenPlaybackUnavailable = false,
                                indexWidth = if (isPhone) 24.dp else CanonicalSongColumnMetrics.indexWidth,
                                presentation = if (isPhone) {
                                    LibrarySongRowPresentation.PhoneCompact
                                } else {
                                    LibrarySongRowPresentation.PadTable
                                },
                                compactDisplay = CanonicalSongRowDisplay(
                                    artist = artistPresentation.label,
                                    highestKnownQuality = presentation.highestKnownQuality,
                                    vipLabel = presentation.vipLabel,
                                    durationLabel = presentation.durationLabel,
                                ),
                                onRowPlayback = {
                                    dispatchCollectionSongRowPlayback(
                                        collectionQueue = displayedSongs,
                                        selectedIndex = index,
                                        playerState = playerState,
                                        onPlayQueue = onPlayQueue,
                                        onToggleCurrentSong = onPlayPause,
                                    )
                                },
                                onOverflow = if (allowActions) { anchor ->
                                    onSongActionRequest(
                                        remoteSongActionRequest(
                                            song = song,
                                            context = SongActionContext.Favorites,
                                            anchor = anchor,
                                        ),
                                    )
                                } else null,
                                // A Song ID is not a verified Video ID; do not navigate to a fake MV.
                                onMv = null,
                                selection = songsState.selection.takeIf { allowActions && it.isActive }?.let { selection ->
                                    LibrarySongRowSelection(
                                        selected = song.id in selection.selectedIds,
                                        onToggle = { songsState = songsState.toggleSelection(song.id) },
                                    )
                                },
                                artwork = {
                                    FavoriteArtwork(
                                        song = song,
                                        size = if (isPhone) 48.dp else LibraryDensity.songArtworkSize,
                                    )
                                },
                                titleTrailing = {
                                    if (columnPolicy.showQualityInTitle) {
                                        LibraryQualityBadge(presentation.highestKnownQuality)
                                    }
                                    presentation.vipLabel?.let { LibraryVipBadge(it) }
                                },
                                metadata = {
                                    if (columnPolicy.showArtistColumn) {
                                        LibraryHighlightedMatchText(
                                            text = artistPresentation.label,
                                            matchRanges = artistPresentation.matchRanges,
                                            modifier = Modifier.weight(CanonicalSongColumnMetrics.artistWeight)
                                                .padding(horizontal = KcpSpacing.xs),
                                            color = KcpTheme.colors.textSecondary,
                                            style = MaterialTheme.typography.bodyMedium,
                                        )
                                    }
                                    if (columnPolicy.showQualityColumn) {
                                        LibraryQualityCell(
                                            presentation.highestKnownQuality,
                                            Modifier.weight(CanonicalSongColumnMetrics.qualityWeight),
                                        )
                                    }
                                    if (columnPolicy.showDurationColumn) {
                                        LibraryMetadataCell(
                                            presentation.durationLabel,
                                            Modifier.weight(CanonicalSongColumnMetrics.durationWeight),
                                        )
                                    }
                                },
                            )
                        }
                    }
                }

            }

            if (allowActions && songsState.selection.isActive) {
                LibrarySelectionActionBar(
                    // Account favorite batch removal has no verified command here.
                    // Keep this action visible but unavailable rather than open a dead confirmation.
                    policy = favoriteStage1SelectionPolicy(downloadPlan.selectedCount > 0).let { original ->
                        original.copy(actions = original.actions.map { action ->
                            if (action.id == CollectionSelectionActionId.RemoveFavorite) {
                                action.copy(available = false)
                            } else action
                        })
                    },
                    selectedCount = songsState.selection.selectedCount,
                    onAction = { action ->
                        when (action) {
                            CollectionSelectionActionId.PlayNext -> {
                                val selected = sortedSongs.filter { it.id in selectedIds }
                                onQueueNext(selected)
                                songsState = songsState.exitSelection()
                            }
                            CollectionSelectionActionId.RemoveFavorite -> {
                                songsState = songsState.requestRemoval()
                            }
                            CollectionSelectionActionId.Download -> {
                                pendingDownloadPlan = downloadPlan
                            }
                            CollectionSelectionActionId.AddTo -> {
                                PlaylistAddRequest.of(selectedSongs)?.let(onAddToPlaylist)
                                songsState = songsState.exitSelection()
                            }
                            else -> Unit
                        }
                    },
                )
            }
        }
    }
}

/**
 * G03 / F06 Toolbar: "播放全部" capsule button, song count, and actions pills.
 */
@Composable
internal fun PadSongListToolbar(
    songCount: Int,
    playAllEnabled: Boolean = true,
    manageEnabled: Boolean = true,
    onPlayAll: () -> Unit,
    onSearchClick: () -> Unit,
    onSortClick: () -> Unit,
    onManageClick: () -> Unit,
    sortExpanded: Boolean,
    sortPickerContent: @Composable () -> Unit,
    modifier: Modifier = Modifier,
) {
    val isPhone = LocalConfiguration.current.screenWidthDp.dp < 600.dp
    if (isPhone) {
        Layout(
            modifier = modifier
                .fillMaxWidth()
                .heightIn(min = 38.dp)
                .padding(top = 4.dp, bottom = 6.dp),
            content = {
                // Left: Play All compact capsule + Song count (Figma 1210:6139)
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

                // Right: Search, Sort, Manage circular buttons (Figma 1210:6151)
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    PhoneToolbarActionButton(
                        graphic = LibraryIconGraphic.Search,
                        contentDescription = "搜索",
                        onClick = onSearchClick,
                    )

                    Box {
                        PhoneToolbarActionButton(
                            graphic = LibraryIconGraphic.Sort,
                            contentDescription = "排序",
                            onClick = onSortClick,
                        )
                        sortPickerContent()
                    }

                    if (manageEnabled) {
                        PhoneToolbarActionButton(
                            graphic = LibraryIconGraphic.Manage,
                            contentDescription = "管理",
                            onClick = onManageClick,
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
                // Compose requires each child to be measured at most once per pass.
                // leftPlaceable is already constrained to the available width.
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
    } else {
        Row(
            modifier = modifier
                .fillMaxWidth()
                .height(56.dp)
                .padding(vertical = 8.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            // Left: Play All capsule + Song count
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                val playAllInteraction = remember { MutableInteractionSource() }
                SoftRaisedBox(
                    shape = RoundedCornerShape(100.dp),
                    level = SoftMaterialLevel.PlayAllCapsule,
                    interactionSource = playAllInteraction,
                    modifier = Modifier
                        .height(40.dp)
                        .alpha(if (playAllEnabled) 1f else 0.38f)
                        .clickable(
                            interactionSource = playAllInteraction,
                            indication = LocalIndication.current,
                            enabled = playAllEnabled,
                            role = Role.Button,
                            onClick = onPlayAll,
                        ),
                    contentAlignment = Alignment.Center,
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 18.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        LibraryIcon(
                            graphic = LibraryIconGraphic.Play,
                            tint = Color(0xFF00A8FF),
                            modifier = Modifier.size(16.dp),
                        )
                        Text(
                            text = "播放全部",
                            fontSize = 14.sp,
                            fontWeight = FontWeight.Bold,
                            color = Color(0xFF00A8FF),
                        )
                    }
                }

                Text(
                    text = "${songCount}首歌曲",
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Medium,
                    color = Color(0xFF111827),
                )
            }

            // Right: Search, Sort, Manage pills
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                PadActionPill(
                    graphic = LibraryIconGraphic.Search,
                    label = "搜索",
                    onClick = onSearchClick,
                )

                Box {
                    PadActionPill(
                        graphic = LibraryIconGraphic.Sort,
                        label = "排序",
                        onClick = onSortClick,
                    )
                    sortPickerContent()
                }

                if (manageEnabled) {
                    PadActionPill(
                        graphic = LibraryIconGraphic.Manage,
                        label = "管理",
                        onClick = onManageClick,
                    )
                }
            }
        }
    }
}

@Composable
private fun PhoneToolbarActionButton(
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
private fun PadActionPill(
    graphic: LibraryIconGraphic,
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val interactionSource = remember { MutableInteractionSource() }
    SoftRaisedBox(
        shape = RoundedCornerShape(100.dp),
        level = SoftMaterialLevel.ControlPill,
        interactionSource = interactionSource,
        modifier = modifier
            .height(34.dp)
            .clickable(
                interactionSource = interactionSource,
                indication = LocalIndication.current,
                role = Role.Button,
                onClick = onClick,
            ),
        contentAlignment = Alignment.Center,
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            LibraryIcon(
                graphic = graphic,
                tint = Color(0xFF64748B),
                modifier = Modifier.size(15.dp),
            )
            Text(
                text = label,
                fontSize = 13.sp,
                color = Color(0xFF64748B),
            )
        }
    }
}

/**
 * G03 / F06 Song Table Header matching Figma Node ID 1340:6971
 */
@Composable
internal fun PadSongTableHeader(modifier: Modifier = Modifier) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .height(LibraryDensity.tableHeaderHeight)
            .padding(horizontal = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = "#",
            modifier = Modifier.width(52.dp),
            style = MaterialTheme.typography.bodySmall,
            color = Color(0xFF94A3B8),
            fontWeight = FontWeight.Medium,
        )
        Text(
            text = "歌曲",
            modifier = Modifier.weight(1f),
            style = MaterialTheme.typography.bodySmall,
            color = Color(0xFF94A3B8),
            fontWeight = FontWeight.Medium,
        )
        Text(
            text = "时长",
            modifier = Modifier.width(72.dp),
            style = MaterialTheme.typography.bodySmall,
            color = Color(0xFF94A3B8),
            fontWeight = FontWeight.Medium,
        )
        Text(
            text = "操作",
            modifier = Modifier.width(60.dp),
            style = MaterialTheme.typography.bodySmall,
            color = Color(0xFF94A3B8),
            fontWeight = FontWeight.Medium,
        )
    }
}
