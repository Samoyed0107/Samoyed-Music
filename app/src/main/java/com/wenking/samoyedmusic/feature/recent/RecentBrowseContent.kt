package com.wenking.samoyedmusic.feature.recent

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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
    LazyColumn(modifier = modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(16.dp)) {
        item("recent-header") { header() }
        stickyHeader("recent-categories") {
            Box(Modifier.fillMaxWidth()) { categoryTabs() }
        }
        when (category) {
            RecentPlaybackCategory.Playlists -> {
                item { LibraryBrowseCount("${projection.playlists.size}个歌单") }
                if (projection.playlists.isEmpty()) item { LibraryEmptyState("暂无最近播放歌单", "从歌单播放歌曲后会显示在这里") }
                items(projection.playlists.chunked(5), key = { recentBrowseGridRowKey("playlist", it.first().key) }) { row ->
                    Row(
                        Modifier.fillMaxWidth().padding(horizontal = 24.dp),
                        horizontalArrangement = Arrangement.spacedBy(16.dp),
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
                        repeat(5 - row.size) { Spacer(Modifier.weight(1f)) }
                    }
                }
            }
            RecentPlaybackCategory.Albums -> {
                item { LibraryBrowseCount("${projection.albums.size}张专辑") }
                if (projection.albums.isEmpty()) item { LibraryEmptyState("暂无最近播放专辑", "从专辑播放歌曲后会显示在这里") }
                items(projection.albums.chunked(5), key = { recentBrowseGridRowKey("album", it.first().key) }) { row ->
                    Row(
                        Modifier.fillMaxWidth().padding(horizontal = 24.dp),
                        horizontalArrangement = Arrangement.spacedBy(16.dp),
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
                        repeat(5 - row.size) { Spacer(Modifier.weight(1f)) }
                    }
                }
            }
            RecentPlaybackCategory.Videos -> {
                item { LibraryBrowseCount("${projection.videos.size}个视频") }
                if (projection.videos.isEmpty()) item { LibraryEmptyState("暂无最近播放视频", "观看视频后会显示在这里") }
                items(projection.videos.chunked(4), key = { recentBrowseGridRowKey("video", it.first().key) }) { row ->
                    Row(
                        Modifier.fillMaxWidth().padding(horizontal = 24.dp),
                        horizontalArrangement = Arrangement.spacedBy(16.dp),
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
                        repeat(4 - row.size) { Spacer(Modifier.weight(1f)) }
                    }
                }
            }
            RecentPlaybackCategory.Songs -> Unit
        }
        item { Spacer(Modifier.height(KcpSpacing.sm)) }
    }
}
