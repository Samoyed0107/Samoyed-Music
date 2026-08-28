package com.kugouconcept.pad.feature.favorite

import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.kugouconcept.pad.core.common.KcpPage
import com.kugouconcept.pad.core.design.KcpContentLane
import com.kugouconcept.pad.core.design.KcpSpacing
import com.kugouconcept.pad.core.model.Song
import com.kugouconcept.pad.feature.library.components.*
import com.kugouconcept.pad.playback.PlayerUiState

@Composable
fun FavoritesScreen(
    playerState: PlayerUiState,
    onBack: () -> Unit,
    onPlayQueue: (List<Song>, Int) -> Unit,
    onPlayPause: () -> Unit,
    onSongOverflow: (Song) -> Unit,
    modifier: Modifier = Modifier,
    onSearch: () -> Unit = {},
    onSort: () -> Unit = {},
    onManage: () -> Unit = {},
) {
    val state = rememberFavoritesUiState()
    val visibleSongs = when {
        state.selectedCollection != FavoriteCollectionSegment.Favorites -> emptyList()
        state.selectedCategory != FavoriteContentCategory.Songs -> emptyList()
        else -> FakeFavoritesData.songs
    }

    Box(modifier = modifier.fillMaxSize()) {
        FavoritesBackground(Modifier.fillMaxSize())
        KcpPage(contentLane = KcpContentLane.Library) {
            Column(Modifier.fillMaxSize().padding(top = KcpSpacing.xs)) {
            FavoritesHeader(state.selectedCollection, state::selectCollection, onBack)
            LibraryCategoryTabs(
                items = FavoriteContentCategory.entries,
                selectedItem = state.selectedCategory,
                label = FavoriteContentCategory::label,
                onItemSelected = state::selectCategory,
                modifier = Modifier.fillMaxWidth().padding(horizontal = 48.dp),
            )
            if (visibleSongs.isEmpty()) {
                val purchased = state.selectedCollection == FavoriteCollectionSegment.Purchased
                LibraryEmptyState(
                    title = if (purchased) "暂无已购${state.selectedCategory.label}" else "暂无收藏的${state.selectedCategory.label}",
                    message = if (purchased) "购买的音乐内容会显示在这里" else "喜欢的音乐内容会显示在这里",
                    modifier = Modifier.fillMaxWidth().weight(1f),
                )
            } else {
                FavoriteSongsContent(
                    songs = visibleSongs,
                    playerState = playerState,
                    onPlayAll = {
                        favoritePlaybackRequest(visibleSongs, 0)?.let {
                            onPlayQueue(it.queue, it.startIndex)
                        }
                    },
                    onPlaySong = { index ->
                        val song = visibleSongs.getOrNull(index) ?: return@FavoriteSongsContent
                        val playback = favoriteSongPlaybackState(song, playerState)
                        val sameQueue = playerState.queue.map(Song::id) == visibleSongs.map(Song::id)
                        if (playback.isCurrent && sameQueue) onPlayPause()
                        else favoritePlaybackRequest(visibleSongs, index)?.let {
                            onPlayQueue(it.queue, it.startIndex)
                        }
                    },
                    onSongOverflow = onSongOverflow,
                    onSearch = onSearch,
                    onSort = onSort,
                    onManage = onManage,
                    modifier = Modifier.weight(1f),
                )
            }
            }
        }
    }
}

@Composable
private fun FavoriteSongsContent(
    songs: List<Song>,
    playerState: PlayerUiState,
    onPlayAll: () -> Unit,
    onPlaySong: (Int) -> Unit,
    onSongOverflow: (Song) -> Unit,
    onSearch: () -> Unit,
    onSort: () -> Unit,
    onManage: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(modifier.fillMaxWidth()) {
        LibraryListToolbar(
            songCount = songs.size,
            onPlayAll = onPlayAll,
            actions = listOf(
                LibraryToolbarAction("搜索", LibraryIconGraphic.Search, onSearch),
                LibraryToolbarAction("排序", LibraryIconGraphic.Sort, onSort),
                LibraryToolbarAction("管理", LibraryIconGraphic.Manage, onManage),
            ),
            playAllContentDescription = "播放全部收藏歌曲",
        )
        BoxWithConstraints(Modifier.fillMaxSize()) {
            val showArtist = maxWidth >= 760.dp
            val showDuration = maxWidth >= 620.dp
            Column(Modifier.fillMaxSize()) {
                LibrarySongTableHeader {
                    LibraryTableHeaderCell("#", Modifier.width(LibraryDensity.indexColumnWidth))
                    LibraryTableHeaderCell("歌曲", Modifier.weight(2.2f))
                    if (showArtist) LibraryTableHeaderCell("歌手", Modifier.weight(1.35f))
                    if (showDuration) LibraryTableHeaderCell("时长", Modifier.width(92.dp))
                    LibraryTableHeaderCell("操作", Modifier.width(LibraryDensity.actionsColumnWidth))
                }
                LazyColumn(Modifier.fillMaxSize()) {
                    itemsIndexed(songs, key = { _, song -> song.id }) { index, song ->
                        val playback = favoriteSongPlaybackState(song, playerState)
                        LibrarySongRow(
                            rowNumber = index + 1,
                            title = song.title,
                            isCurrentSong = playback.isCurrent,
                            isPlaying = playback.isPlaying,
                            onPlayPause = { onPlaySong(index) },
                            onOverflow = { onSongOverflow(song) },
                            artwork = { FavoriteArtwork(song) },
                            titleTrailing = { LibraryQualityBadge(song.quality) },
                            metadata = {
                                if (showArtist) LibraryMetadataCell(song.artist, Modifier.weight(1.35f))
                                if (showDuration) LibraryMetadataCell(formatLibraryDuration(song.durationMs), Modifier.width(92.dp))
                            },
                        )
                    }
                }
            }
        }
    }
}
