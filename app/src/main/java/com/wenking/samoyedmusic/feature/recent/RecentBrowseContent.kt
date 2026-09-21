package com.wenking.samoyedmusic.feature.recent

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import com.wenking.samoyedmusic.core.design.KcpSpacing
import com.wenking.samoyedmusic.core.design.KcpTheme
import com.wenking.samoyedmusic.feature.library.components.LibraryAlbumBrowseRow
import com.wenking.samoyedmusic.feature.library.components.LibraryBrowseCount
import com.wenking.samoyedmusic.feature.library.components.LibraryPlaylistBrowseRow
import com.wenking.samoyedmusic.feature.library.components.LibraryVideoBrowseRow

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
    LazyColumn(
        modifier = modifier.fillMaxSize(),
        verticalArrangement = Arrangement.spacedBy(KcpSpacing.xxs),
    ) {
        item("recent-header") { header() }
        stickyHeader("recent-categories") {
            Box(Modifier.fillMaxWidth().background(KcpTheme.colors.background)) { categoryTabs() }
        }
        when (category) {
            RecentPlaybackCategory.Playlists -> {
                item { LibraryBrowseCount("${projection.playlists.size}个歌单") }
                items(
                    projection.playlists,
                    key = ProductionRecentPlaylistEntry::key,
                ) { entry ->
                    LibraryPlaylistBrowseRow(
                        title = entry.title,
                        songCount = entry.playlist.songCount,
                        sourceName = entry.creator,
                        artworkIdentity = entry.artworkUrl ?: entry.key,
                        onClick = { onPlaylistSelected(entry) },
                    )
                }
            }

            RecentPlaybackCategory.Albums -> {
                item { LibraryBrowseCount("${projection.albums.size}张专辑") }
                items(projection.albums, key = ProductionRecentAlbumEntry::key) { album ->
                    LibraryAlbumBrowseRow(
                        title = album.title,
                        artist = album.artist.orEmpty(),
                        songCount = album.songCount ?: 0,
                        artworkIdentity = album.artworkUrl ?: album.key,
                        onClick = onAlbumSelected?.let { callback -> { callback(album) } },
                    )
                }
            }

            RecentPlaybackCategory.Videos -> {
                item { LibraryBrowseCount("${projection.videos.size}个视频") }
                items(projection.videos, key = ProductionRecentVideoEntry::key) { video ->
                    LibraryVideoBrowseRow(
                        title = video.title,
                        artist = video.artistDisplayName,
                        durationLabel = formatRecentDuration(video.durationMs),
                        artworkIdentity = video.artworkUrl ?: video.key,
                        onClick = onVideoSelected?.let { callback -> { callback(video) } },
                    )
                }
            }

            RecentPlaybackCategory.Songs -> Unit
        }
        item { Spacer(Modifier.height(KcpSpacing.sm)) }
    }
}
