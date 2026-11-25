package com.wenking.samoyedmusic.feature.search

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.unit.dp
import com.wenking.samoyedmusic.core.design.miniPlayerScrollClearance
import com.wenking.samoyedmusic.core.common.CompactPageVisualPolicy
import com.wenking.samoyedmusic.core.model.ArtistRef
import com.wenking.samoyedmusic.feature.favorite.ArtistGridCard
import com.wenking.samoyedmusic.feature.favorite.formatArtistFollowerSubtitle

@Composable
internal fun SearchResultsArtists(
    content: SearchArtistRemoteState.Content,
    gridState: LazyGridState,
    onArtistClick: (ArtistRef) -> Unit,
    onLoadMore: () -> Unit,
    modifier: Modifier = Modifier,
) {
    // Match the production Favorites Artists device boundary, columns and spacing.
    val isPhone = LocalConfiguration.current.screenWidthDp < 600
    val spacing = if (isPhone) 12.dp else 16.dp
    LazyVerticalGrid(
        columns = GridCells.Fixed(if (isPhone) 3 else 5),
        state = gridState,
        modifier = modifier.fillMaxSize(),
        contentPadding = PaddingValues(
            start = if (isPhone) CompactPageVisualPolicy.PhoneHorizontalPadding else 24.dp,
            end = if (isPhone) CompactPageVisualPolicy.PhoneHorizontalPadding else 24.dp,
            top = 12.dp,
            bottom = miniPlayerScrollClearance(if (isPhone) CompactPageVisualPolicy.PhoneBottomContentInset else 84.dp),
        ),
        horizontalArrangement = Arrangement.spacedBy(spacing),
        verticalArrangement = Arrangement.spacedBy(spacing),
    ) {
        items(content.rows, key = RoutedSearchArtistResult::qualifiedRowKey) { row ->
            val followerSubtitle = row.result.followerCount?.let(::formatArtistFollowerSubtitle)
            ArtistGridCard(
                name = row.result.artist.name,
                subtitle = followerSubtitle?.displayText ?: "歌手",
                artworkUrl = row.result.artworkUrl,
                onClick = { onArtistClick(row.result.artist) },
                subtitleContentDescription = followerSubtitle?.accessibleText,
            )
        }
        item(span = { GridItemSpan(maxLineSpan) }) {
            SearchPaginationFooter(content.pagination, onLoadMore)
        }
    }
}
