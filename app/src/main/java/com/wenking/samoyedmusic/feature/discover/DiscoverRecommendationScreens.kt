package com.wenking.samoyedmusic.feature.discover

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import com.wenking.samoyedmusic.core.common.KcpPage
import com.wenking.samoyedmusic.core.design.KcpContentLane
import com.wenking.samoyedmusic.core.design.KcpSpacing
import com.wenking.samoyedmusic.core.design.KcpTheme
import com.wenking.samoyedmusic.core.model.PlaylistSummary
import com.wenking.samoyedmusic.feature.library.components.LibraryAlbumBrowseRow
import com.wenking.samoyedmusic.feature.library.components.LibraryBrowseCount
import com.wenking.samoyedmusic.feature.library.components.LibraryCircleAction
import com.wenking.samoyedmusic.feature.library.components.LibraryDensity
import com.wenking.samoyedmusic.feature.library.components.LibraryIconGraphic
import com.wenking.samoyedmusic.feature.library.components.LibraryPlaylistBrowseRow
import com.wenking.samoyedmusic.feature.recent.RecentAlbumEntry

@Composable
fun PlaylistRecommendationScreen(
    onBack: () -> Unit,
    onPlaylistClick: (PlaylistSummary) -> Unit,
    modifier: Modifier = Modifier,
) {
    RecommendationPage(
        title = "歌单推荐",
        onBack = onBack,
        modifier = modifier,
    ) {
        item { LibraryBrowseCount("${FakeDiscoverData.playlistRecommendations.size}个歌单") }
        items(FakeDiscoverData.playlistRecommendations, key = PlaylistSummary::id) { playlist ->
            LibraryPlaylistBrowseRow(
                title = playlist.title,
                songCount = playlist.songCount,
                sourceName = playlist.description,
                artworkIdentity = "discover-recommend-${playlist.id}",
                onClick = { onPlaylistClick(playlist) },
            )
        }
    }
}

@Composable
fun AlbumRecommendationScreen(
    onBack: () -> Unit,
    onAlbumClick: (RecentAlbumEntry) -> Unit,
    modifier: Modifier = Modifier,
) {
    RecommendationPage(
        title = "专辑推荐",
        onBack = onBack,
        modifier = modifier,
    ) {
        item { LibraryBrowseCount("${FakeDiscoverData.albumRecommendations.size}张专辑") }
        items(FakeDiscoverData.albumRecommendations, key = RecentAlbumEntry::id) { album ->
            LibraryAlbumBrowseRow(
                title = album.title,
                artist = album.artist,
                songCount = album.songCount,
                artworkIdentity = album.artworkIdentity,
                onClick = { onAlbumClick(album) },
            )
        }
    }
}

@Composable
private fun RecommendationPage(
    title: String,
    onBack: () -> Unit,
    modifier: Modifier,
    content: androidx.compose.foundation.lazy.LazyListScope.() -> Unit,
) {
    KcpPage(modifier = modifier, contentLane = KcpContentLane.Library) {
        Column(Modifier.fillMaxSize()) {
            androidx.compose.foundation.layout.Box(
                Modifier.fillMaxWidth().height(LibraryDensity.topUtilityHeight),
            ) {
                LibraryCircleAction(
                    graphic = LibraryIconGraphic.Back,
                    contentDescription = "返回发现",
                    onClick = onBack,
                    modifier = Modifier.align(Alignment.CenterStart),
                    glass = false,
                )
                Text(
                    text = title,
                    modifier = Modifier.align(Alignment.Center),
                    style = MaterialTheme.typography.headlineSmall,
                    color = KcpTheme.colors.textPrimary,
                    fontWeight = FontWeight.SemiBold,
                )
            }
            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                verticalArrangement = Arrangement.spacedBy(KcpSpacing.xxs),
                content = {
                    content()
                    item { Spacer(Modifier.height(KcpSpacing.sm)) }
                },
            )
        }
    }
}
