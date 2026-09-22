package com.wenking.samoyedmusic.feature.favorite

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
import com.wenking.samoyedmusic.core.model.RemoteCatalogRef
import com.wenking.samoyedmusic.feature.library.components.LibraryAlbumBrowseRow
import com.wenking.samoyedmusic.feature.library.components.LibraryArtistBrowseRow
import com.wenking.samoyedmusic.feature.library.components.LibraryBrowseCount
import com.wenking.samoyedmusic.feature.library.components.LibraryVideoBrowseRow
import com.wenking.samoyedmusic.feature.library.components.formatLibraryDuration

@Composable
internal fun FavoriteBrowseContent(
    category: FavoriteContentCategory,
    artists: List<FavoriteArtist>,
    albums: List<FavoriteAlbum>,
    videos: List<FavoriteVideoRecord>,
    onArtistSelected: ((FavoriteArtist) -> Unit)?,
    onAlbumSelected: ((FavoriteAlbum) -> Unit)?,
    onVideoSelected: ((FavoriteVideoRecord) -> Unit)?,
    header: @Composable () -> Unit,
    categoryTabs: @Composable () -> Unit,
    modifier: Modifier = Modifier,
) {
    LazyColumn(
        modifier = modifier.fillMaxSize(),
        verticalArrangement = Arrangement.spacedBy(KcpSpacing.xxs),
    ) {
        item("favorites-header") { header() }
        stickyHeader("favorites-categories") {
            Box(Modifier.fillMaxWidth().background(KcpTheme.colors.background)) {
                categoryTabs()
            }
        }
        when (category) {
            FavoriteContentCategory.Artists -> {
                item { LibraryBrowseCount("${artists.size}位歌手") }
                items(artists, key = FavoriteArtist::id) { artist ->
                    LibraryArtistBrowseRow(
                        name = artist.name,
                        artworkIdentity = artist.artworkIdentity,
                        onClick = onArtistSelected?.let { callback -> { callback(artist) } },
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            }

            FavoriteContentCategory.Albums -> {
                item { LibraryBrowseCount("${albums.size}张专辑") }
                items(albums, key = FavoriteAlbum::id) { album ->
                    LibraryAlbumBrowseRow(
                        title = album.title,
                        artist = album.artist,
                        songCount = album.songCount,
                        artworkIdentity = album.artworkIdentity,
                        onClick = onAlbumSelected?.let { callback -> { callback(album) } },
                    )
                }
            }

            FavoriteContentCategory.Videos -> {
                item { LibraryBrowseCount("${videos.size}个视频") }
                items(videos, key = FavoriteVideoRecord::id) { video ->
                    LibraryVideoBrowseRow(
                        title = video.title,
                        artist = favoriteVideoArtistLabel(video),
                        durationLabel = favoriteVideoDurationLabel(video),
                        artworkIdentity = favoriteVideoArtworkPresentationSeed(video),
                        onClick = if (favoriteVideoRowCanNavigate(video)) {
                            onVideoSelected?.let { callback -> { callback(video) } }
                        } else {
                            null
                        },
                    )
                }
            }

            FavoriteContentCategory.Songs -> Unit
        }
        item { Spacer(Modifier.height(KcpSpacing.sm)) }
    }
}

internal fun favoriteVideoArtistLabel(video: FavoriteVideoRecord): String =
    video.artistDisplayName.orEmpty()

internal fun favoriteVideoDurationLabel(video: FavoriteVideoRecord): String? =
    video.durationMs?.takeIf { it > 0L }?.let(::formatLibraryDuration)

// LibraryEntityArtwork consumes this only as a deterministic local gradient seed.
// A canonical Video ID used here is not provider artwork identity.
internal fun favoriteVideoArtworkPresentationSeed(video: FavoriteVideoRecord): String =
    video.artworkIdentity ?: video.id

internal fun favoriteVideoRowCanNavigate(video: FavoriteVideoRecord): Boolean =
    RemoteCatalogRef.parseCanonicalId(video.id) == null
