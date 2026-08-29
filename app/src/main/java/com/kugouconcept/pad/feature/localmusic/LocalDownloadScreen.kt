package com.kugouconcept.pad.feature.localmusic

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.kugouconcept.pad.core.common.KcpPage
import com.kugouconcept.pad.core.design.KcpContentLane
import com.kugouconcept.pad.core.design.KcpSpacing
import com.kugouconcept.pad.core.model.Song
import com.kugouconcept.pad.feature.library.components.*
import com.kugouconcept.pad.playback.PlayerUiState

@Composable
fun LocalDownloadScreen(
    playerState: PlayerUiState,
    onBack: () -> Unit,
    onPlayQueue: (List<Song>, Int) -> Unit,
    onPlayPause: () -> Unit,
    onTrackOverflow: (LocalDownloadTrack) -> Unit,
    onPageMore: (List<LocalPageAction>) -> Unit,
    modifier: Modifier = Modifier,
    onSearch: () -> Unit = {},
    onSort: () -> Unit = {},
    onManageSongs: () -> Unit = {},
    onScanSongs: () -> Unit = {},
) {
    var selectedSection by rememberSaveable { mutableStateOf(LocalDownloadSection.Local) }
    val visibleTracks = FakeLocalDownloadData.tracks(selectedSection)
    val visibleQueue = visibleTracks.map(LocalDownloadTrack::asPlaybackSong)

    Box(modifier.fillMaxSize()) {
        LocalBackground(Modifier.fillMaxSize())
        KcpPage(contentLane = KcpContentLane.Library) {
            Column(Modifier.fillMaxSize().padding(vertical = KcpSpacing.xs)) {
            LocalHeader(
                selectedSection,
                { selectedSection = it },
                onBack,
                { onPageMore(LocalPageActionPolicy.visibleActions) },
            )
            Spacer(Modifier.height(KcpSpacing.sm))
            LibraryCategoryTabs(
                items = LocalMediaCategory.entries,
                selectedItem = LocalMediaCategory.Songs,
                label = LocalMediaCategory::label,
                onItemSelected = {},
                enabled = { false },
                modifier = Modifier.width(320.dp),
            )
            Spacer(Modifier.height(KcpSpacing.sm))
            LibraryListToolbar(
                songCount = visibleTracks.size,
                onPlayAll = {
                    visibleTracks.firstOrNull()?.let { first ->
                        localPlaybackRequest(visibleTracks, first.id)?.let {
                            onPlayQueue(it.queue, it.startIndex)
                        }
                    }
                },
                actions = listOf(
                    LibraryToolbarAction("搜索", LibraryIconGraphic.Search, onSearch, showLabel = false),
                    LibraryToolbarAction("默认排序", LibraryIconGraphic.Sort, onSort),
                    LibraryToolbarAction("管理歌曲", LibraryIconGraphic.Manage, onManageSongs),
                ),
                playAllContentDescription = "播放全部本地歌曲",
            )
            Spacer(Modifier.height(KcpSpacing.xs))
            LocalTrackTable(
                tracks = visibleTracks,
                playerState = playerState,
                onPlayTrack = { track ->
                    dispatchCollectionSongRowPlayback(
                        collectionQueue = visibleQueue,
                        selectedIndex = visibleTracks.indexOfFirst { it.id == track.id },
                        playerState = playerState,
                        onPlayQueue = onPlayQueue,
                        onToggleCurrentSong = onPlayPause,
                    )
                },
                onTrackOverflow = onTrackOverflow,
                modifier = Modifier.weight(1f),
            )
            if (selectedSection == LocalDownloadSection.Local) {
                Spacer(Modifier.height(KcpSpacing.xs))
                LocalScanStatus(FakeLocalDownloadData.scanPresentation, onScanSongs)
            }
            }
        }
    }
}

@Composable
private fun LocalTrackTable(
    tracks: List<LocalDownloadTrack>,
    playerState: PlayerUiState,
    onPlayTrack: (LocalDownloadTrack) -> Unit,
    onTrackOverflow: (LocalDownloadTrack) -> Unit,
    modifier: Modifier = Modifier,
) {
    BoxWithConstraints(modifier.fillMaxWidth()) {
        val compact = maxWidth < 780.dp
        val medium = maxWidth < 1_040.dp
        Column(Modifier.fillMaxSize()) {
            LibrarySongTableHeader {
                LibraryTableHeaderCell("#", Modifier.width(LibraryDensity.indexColumnWidth))
                LibraryTableHeaderCell("歌曲", Modifier.weight(2.2f))
                if (!compact) LibraryTableHeaderCell("歌手", Modifier.weight(1.2f))
                if (!medium) LibraryTableHeaderCell("专辑", Modifier.weight(1.5f))
                if (!compact) LibraryTableHeaderCell("音质", Modifier.weight(.7f))
                LibraryTableHeaderCell("时长", Modifier.weight(.7f))
                LibraryTableHeaderCell("操作", Modifier.width(LibraryDensity.actionsColumnWidth))
            }
            LazyColumn(Modifier.fillMaxSize()) {
                itemsIndexed(tracks, key = { _, track -> track.id }) { index, track ->
                    val song = track.asPlaybackSong()
                    val current = playerState.currentSong?.id == song.id
                    LibrarySongRow(
                        rowNumber = index + 1,
                        title = track.title,
                        isCurrentSong = current,
                        isPlaying = current && playerState.isPlaying,
                        onRowPlayback = { onPlayTrack(track) },
                        onOverflow = { onTrackOverflow(track) },
                        artwork = { LocalArtwork(track) },
                        metadata = {
                            if (!compact) LibraryMetadataCell(track.artist, Modifier.weight(1.2f))
                            if (!medium) LibraryMetadataCell(track.album, Modifier.weight(1.5f))
                            if (!compact) LibraryQualityCell(track.quality, Modifier.weight(.7f))
                            LibraryMetadataCell(formatLibraryDuration(track.durationMs), Modifier.weight(.7f))
                        },
                    )
                }
            }
        }
    }
}
