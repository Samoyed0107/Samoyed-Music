package com.kugouconcept.pad.feature.recent

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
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
import com.kugouconcept.pad.core.design.KcpTheme
import com.kugouconcept.pad.core.model.Song
import com.kugouconcept.pad.feature.library.components.*
import com.kugouconcept.pad.playback.PlayerUiState

@Composable
fun RecentPlaybackScreen(
    playerState: PlayerUiState,
    onBack: () -> Unit,
    onPlayQueue: (List<Song>, Int) -> Unit,
    onPlayPause: () -> Unit,
    onSongOverflow: (Song) -> Unit,
    modifier: Modifier = Modifier,
    entries: List<RecentSongEntry> = FakeRecentPlaybackData.songEntries,
) {
    var selectedCategory by rememberSaveable { mutableStateOf(RecentPlaybackCategory.Songs) }
    val recentQueue = entries.map(RecentSongEntry::song)

    Box(modifier.fillMaxSize().background(KcpTheme.colors.background)) {
        RecentBackground(Modifier.fillMaxSize())
        KcpPage(contentLane = KcpContentLane.Library) {
            Column(Modifier.fillMaxSize().padding(vertical = KcpSpacing.xs)) {
            RecentHeader(onBack)
            LibraryCategoryTabs(
                items = FakeRecentPlaybackData.categories,
                selectedItem = selectedCategory,
                label = RecentPlaybackCategory::label,
                onItemSelected = { selectedCategory = it },
                modifier = Modifier.fillMaxWidth().padding(horizontal = 48.dp),
            )
            if (selectedCategory != RecentPlaybackCategory.Songs || entries.isEmpty()) {
                val (title, message) = recentEmptyCopy(selectedCategory)
                LibraryEmptyState(
                    title = title,
                    message = message,
                    modifier = Modifier.fillMaxWidth().weight(1f),
                    graphic = LibraryIconGraphic.HistoryMusic,
                )
            } else {
                RecentSongsContent(
                    entries = entries,
                    playerState = playerState,
                    onPlayAll = {
                        recentPlaybackRequest(entries, 0)?.let { onPlayQueue(it.queue, it.startIndex) }
                    },
                    onPlayEntry = { index ->
                        recentPlaybackRequest(entries, index)?.let { request ->
                            val entry = entries[index]
                            val current = playerState.currentSong?.id == entry.song.id
                            val sameQueue = playerState.queue.map(Song::id) == recentQueue.map(Song::id)
                            if (current && sameQueue) onPlayPause()
                            else onPlayQueue(request.queue, request.startIndex)
                        }
                    },
                    onSongOverflow = onSongOverflow,
                    modifier = Modifier.weight(1f),
                )
            }
            }
        }
    }
}

@Composable
private fun RecentSongsContent(
    entries: List<RecentSongEntry>,
    playerState: PlayerUiState,
    onPlayAll: () -> Unit,
    onPlayEntry: (Int) -> Unit,
    onSongOverflow: (Song) -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(modifier.fillMaxWidth()) {
        LibraryListToolbar(
            songCount = entries.size,
            onPlayAll = onPlayAll,
            actions = listOf(
                LibraryToolbarAction("搜索", LibraryIconGraphic.Search, null),
                LibraryToolbarAction("排序", LibraryIconGraphic.Sort, null),
                LibraryToolbarAction("管理", LibraryIconGraphic.Manage, null),
            ),
            playAllContentDescription = "播放全部最近播放歌曲",
        )
        BoxWithConstraints(Modifier.fillMaxSize()) {
            val showArtist = maxWidth >= 720.dp
            Column(Modifier.fillMaxSize()) {
                LibrarySongTableHeader {
                    LibraryTableHeaderCell("#", Modifier.width(LibraryDensity.indexColumnWidth))
                    LibraryTableHeaderCell("歌曲", Modifier.weight(2.2f))
                    if (showArtist) LibraryTableHeaderCell("歌手", Modifier.weight(1.2f))
                    LibraryTableHeaderCell("时长", Modifier.weight(.72f))
                    LibraryTableHeaderCell("操作", Modifier.width(LibraryDensity.actionsColumnWidth))
                }
                LazyColumn(Modifier.fillMaxSize()) {
                    itemsIndexed(entries, key = { _, entry -> entry.historyEntryId }) { index, entry ->
                        val current = playerState.currentSong?.id == entry.song.id
                        LibrarySongRow(
                            rowNumber = index + 1,
                            title = entry.song.title,
                            isCurrentSong = current,
                            isPlaying = current && playerState.isPlaying,
                            onPlayPause = { onPlayEntry(index) },
                            onOverflow = { onSongOverflow(entry.song) },
                            artwork = { RecentArtwork(entry.artworkIdentity) },
                            titleTrailing = {
                                LibraryQualityBadge(entry.song.quality, showStandard = false)
                            },
                            metadata = {
                                if (showArtist) LibraryMetadataCell(entry.song.artist, Modifier.weight(1.2f))
                                LibraryMetadataCell(formatLibraryDuration(entry.song.durationMs), Modifier.weight(.72f))
                            },
                        )
                    }
                }
            }
        }
    }
}

private fun recentEmptyCopy(category: RecentPlaybackCategory): Pair<String, String> = when (category) {
    RecentPlaybackCategory.Songs -> FakeRecentPlaybackData.emptySongsTitle to FakeRecentPlaybackData.emptySongsMessage
    RecentPlaybackCategory.Playlists -> "暂无最近播放的歌单" to "播放过的歌单会出现在这里"
    RecentPlaybackCategory.Albums -> "暂无最近播放的专辑" to "播放过的专辑会出现在这里"
    RecentPlaybackCategory.Videos -> "暂无最近播放的视频" to "播放过的视频会出现在这里"
}

internal fun formatRecentDuration(durationMs: Long?): String = formatLibraryDuration(durationMs)
