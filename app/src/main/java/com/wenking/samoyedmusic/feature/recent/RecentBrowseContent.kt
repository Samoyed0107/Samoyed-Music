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
import com.wenking.samoyedmusic.core.model.PlaylistSummary
import com.wenking.samoyedmusic.feature.library.components.LibraryAlbumBrowseRow
import com.wenking.samoyedmusic.feature.library.components.LibraryBrowseCount
import com.wenking.samoyedmusic.feature.library.components.LibraryPlaylistBrowseRow
import com.wenking.samoyedmusic.feature.library.components.LibraryVideoBrowseRow

@Composable
internal fun RecentBrowseContent(
    category: RecentPlaybackCategory,
    onPlaylistSelected: (PlaylistSummary) -> Unit,
    onAlbumSelected: ((RecentAlbumEntry) -> Unit)?,
    onVideoSelected: ((RecentVideoEntry) -> Unit)?,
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
                item { LibraryBrowseCount("${FakeRecentPlaybackData.playlistCount}个歌单") }
                items(
                    FakeRecentPlaybackData.playlistEntries,
                    key = RecentPlaylistEntry::historyEntryId,
                ) { entry ->
                    LibraryPlaylistBrowseRow(
                        title = entry.playlist.title,
                        songCount = entry.playlist.songCount,
                        sourceName = entry.playlist.description,
                        artworkIdentity = entry.artworkIdentity,
                        onClick = { onPlaylistSelected(entry.playlist) },
                    )
                }
            }

            RecentPlaybackCategory.Albums -> {
                item { LibraryBrowseCount("${FakeRecentPlaybackData.albumCount}张专辑") }
                items(FakeRecentPlaybackData.albumEntries, key = RecentAlbumEntry::id) { album ->
                    LibraryAlbumBrowseRow(
                        title = album.title,
                        artist = album.artist,
                        songCount = album.songCount,
                        artworkIdentity = album.artworkIdentity,
                        onClick = onAlbumSelected?.let { callback -> { callback(album) } },
                    )
                }
            }

            RecentPlaybackCategory.Videos -> {
                item { LibraryBrowseCount("${FakeRecentPlaybackData.videoCount}个视频") }
                items(FakeRecentPlaybackData.videoEntries, key = RecentVideoEntry::id) { video ->
                    LibraryVideoBrowseRow(
                        title = video.title,
                        artist = video.artist,
                        durationLabel = null,
                        artworkIdentity = video.artworkIdentity,
                        onClick = onVideoSelected?.let { callback -> { callback(video) } },
                    )
                }
            }

            RecentPlaybackCategory.Songs -> Unit
        }
        item { Spacer(Modifier.height(KcpSpacing.sm)) }
    }
}
