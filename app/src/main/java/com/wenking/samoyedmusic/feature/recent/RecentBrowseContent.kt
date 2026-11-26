package com.wenking.samoyedmusic.feature.recent

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.wenking.samoyedmusic.core.common.CompactPageVisualPolicy
import com.wenking.samoyedmusic.core.design.miniPlayerScrollClearance
import com.wenking.samoyedmusic.core.design.KcpSpacing
import com.wenking.samoyedmusic.feature.favorite.PlaylistGridCard
import com.wenking.samoyedmusic.feature.favorite.AlbumGridCard
import com.wenking.samoyedmusic.feature.favorite.MvGridCard
import com.wenking.samoyedmusic.feature.library.components.LibraryBrowseCount
import com.wenking.samoyedmusic.feature.library.components.LibraryEmptyState

/** Each grid-row key is scoped by category and the first real item identity. */
internal fun recentBrowseGridRowKey(category: String, firstItemKey: String): String =
    "$category:$firstItemKey"

/** Recent preserves its own navigation/provenance while sharing accepted Favourite grids. */
@Composable
internal fun RecentBrowseContent(
    category: RecentPlaybackCategory,
    projection: ProductionRecentPlaybackProjection,
    onPlaylistSelected: (ProductionRecentPlaylistEntry) -> Unit,
    onAlbumSelected: ((ProductionRecentAlbumEntry) -> Unit)?,
    onVideoSelected: ((ProductionRecentVideoEntry) -> Unit)?,
    header: @Composable () -> Unit,
    categoryTabs: @Composable () -> Unit,
    modifier: Modifier = Modifier,
) {
    BoxWithConstraints(modifier = modifier.fillMaxSize()) {
        val isPhone = CompactPageVisualPolicy.isPhoneCompact(maxWidth)
        val playlistColumns = if (isPhone) 2 else 5
        val albumColumns = if (isPhone) 2 else 5
        val videoColumns = if (isPhone) 2 else 4
        val rowHorizontalPadding = if (isPhone) 16.dp else 24.dp
        val gridSpacing = if (isPhone) 12.dp else 16.dp
        val browseCountModifier = Modifier.padding(horizontal = if (isPhone) 4.dp else 0.dp)
        val emptyStateModifier = Modifier.fillMaxWidth().padding(horizontal = rowHorizontalPadding)

        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(
                top = if (isPhone) CompactPageVisualPolicy.PhoneTopContentInset else 0.dp,
                bottom = miniPlayerScrollClearance(if (isPhone) CompactPageVisualPolicy.PhoneBottomContentInset else 84.dp),
            ),
            verticalArrangement = Arrangement.spacedBy(if (isPhone) 12.dp else 16.dp),
        ) {
            item("recent-header") { header() }
            stickyHeader("recent-categories") {
                Box(Modifier.fillMaxWidth()) { categoryTabs() }
            }
            when (category) {
                RecentPlaybackCategory.Playlists -> {
                    item { LibraryBrowseCount("${projection.playlists.size}个歌单", modifier = browseCountModifier) }
                    if (projection.playlists.isEmpty()) {
                        item {
                            LibraryEmptyState(
                                "暂无最近播放歌单",
                                "从歌单播放歌曲后会显示在这里",
                                modifier = emptyStateModifier,
                            )
                        }
                    }
                    items(projection.playlists.chunked(playlistColumns), key = { recentBrowseGridRowKey("playlist", it.first().key) }) { row ->
                        Row(
                            Modifier.fillMaxWidth().padding(horizontal = rowHorizontalPadding),
                            horizontalArrangement = Arrangement.spacedBy(gridSpacing),
                        ) {
                            row.forEach { entry ->
                                PlaylistGridCard(
                                    title = entry.title,
                                    subtitle = "${entry.playlist.songCount ?: 0}首 · ${entry.creator.orEmpty()}",
                                    artworkUrl = entry.artworkUrl,
                                    onClick = { onPlaylistSelected(entry) },
                                    modifier = Modifier.weight(1f),
                                )
                            }
                            repeat(playlistColumns - row.size) { Spacer(Modifier.weight(1f)) }
                        }
                    }
                }
                RecentPlaybackCategory.Albums -> {
                    item { LibraryBrowseCount("${projection.albums.size}张专辑", modifier = browseCountModifier) }
                    if (projection.albums.isEmpty()) {
                        item {
                            LibraryEmptyState(
                                "暂无最近播放专辑",
                                "从专辑播放歌曲后会显示在这里",
                                modifier = emptyStateModifier,
                            )
                        }
                    }
                    items(projection.albums.chunked(albumColumns), key = { recentBrowseGridRowKey("album", it.first().key) }) { row ->
                        Row(
                            Modifier.fillMaxWidth().padding(horizontal = rowHorizontalPadding),
                            horizontalArrangement = Arrangement.spacedBy(gridSpacing),
                        ) {
                            row.forEach { album ->
                                AlbumGridCard(
                                    title = album.title,
                                    subtitle = album.artist.orEmpty(),
                                    artworkUrl = album.artworkUrl,
                                    onClick = onAlbumSelected?.let { cb -> { cb(album) } },
                                    modifier = Modifier.weight(1f),
                                )
                            }
                            repeat(albumColumns - row.size) { Spacer(Modifier.weight(1f)) }
                        }
                    }
                }
                RecentPlaybackCategory.Videos -> {
                    item { LibraryBrowseCount("${projection.videos.size}个视频", modifier = browseCountModifier) }
                    if (projection.videos.isEmpty()) {
                        item {
                            LibraryEmptyState(
                                "暂无最近播放视频",
                                "观看视频后会显示在这里",
                                modifier = emptyStateModifier,
                            )
                        }
                    }
                    items(projection.videos.chunked(videoColumns), key = { recentBrowseGridRowKey("video", it.first().key) }) { row ->
                        Row(
                            Modifier.fillMaxWidth().padding(horizontal = rowHorizontalPadding),
                            horizontalArrangement = Arrangement.spacedBy(gridSpacing),
                        ) {
                            row.forEach { video ->
                                MvGridCard(
                                    title = video.title,
                                    subtitle = video.artistDisplayName,
                                    durationText = formatRecentDuration(video.durationMs),
                                    artworkUrl = video.artworkUrl,
                                    onClick = onVideoSelected?.let { cb -> { cb(video) } },
                                    modifier = Modifier.weight(1f),
                                )
                            }
                            repeat(videoColumns - row.size) { Spacer(Modifier.weight(1f)) }
                        }
                    }
                }
                RecentPlaybackCategory.Songs -> Unit
            }
            if (!isPhone) {
                item { Spacer(Modifier.height(KcpSpacing.sm)) }
            }
        }
    }
}
