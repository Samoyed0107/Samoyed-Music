package com.wenking.samoyedmusic.feature.player

import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.Composable
import com.wenking.samoyedmusic.core.model.Song
import com.wenking.samoyedmusic.core.model.PlaylistSummary
import com.wenking.samoyedmusic.feature.favorite.FavoriteAlbum
import com.wenking.samoyedmusic.feature.favorite.FavoriteArtist
import com.wenking.samoyedmusic.feature.favorite.FavoriteVideo

@Stable
class FakeFavoriteUiState(
    initialFavoriteSongs: List<Song> = emptyList(),
    initialFavoriteArtists: List<FavoriteArtist> = emptyList(),
    initialFavoriteAlbums: List<FavoriteAlbum> = emptyList(),
    initialFavoriteVideos: List<FavoriteVideo> = emptyList(),
    initialSavedPlaylists: List<PlaylistSummary> = emptyList(),
) {
    var favoriteSongIds: Set<String> by mutableStateOf(initialFavoriteSongs.mapTo(linkedSetOf(), Song::id))
        private set

    var songCatalog by mutableStateOf(initialFavoriteSongs.associateBy(Song::id))
        private set

    var favoriteArtistIds: Set<String> by mutableStateOf(initialFavoriteArtists.mapTo(linkedSetOf(), FavoriteArtist::id))
        private set

    var artistCatalog by mutableStateOf(initialFavoriteArtists.associateBy(FavoriteArtist::id))
        private set

    var favoriteAlbumIds: Set<String> by mutableStateOf(initialFavoriteAlbums.mapTo(linkedSetOf(), FavoriteAlbum::id))
        private set

    var albumCatalog by mutableStateOf(initialFavoriteAlbums.associateBy(FavoriteAlbum::id))
        private set

    var favoriteVideoIds: Set<String> by mutableStateOf(initialFavoriteVideos.mapTo(linkedSetOf(), FavoriteVideo::id))
        private set

    var videoCatalog by mutableStateOf(initialFavoriteVideos.associateBy(FavoriteVideo::id))
        private set

    var savedPlaylistIds: Set<String> by mutableStateOf(initialSavedPlaylists.mapTo(linkedSetOf(), PlaylistSummary::id))
        private set

    var playlistCatalog by mutableStateOf(initialSavedPlaylists.associateBy(PlaylistSummary::id))
        private set

    val favoriteSongs: List<Song>
        get() = songCatalog.values.filter { it.id in favoriteSongIds }

    val favoriteArtists: List<FavoriteArtist>
        get() = artistCatalog.values.filter { it.id in favoriteArtistIds }

    val favoriteAlbums: List<FavoriteAlbum>
        get() = favoriteAlbumIds.mapNotNull(albumCatalog::get)

    val favoriteVideos: List<FavoriteVideo>
        get() = favoriteVideoIds.mapNotNull(videoCatalog::get)

    val savedPlaylists: List<PlaylistSummary>
        get() = playlistCatalog.values.filter { it.id in savedPlaylistIds }

    fun isFavorite(songId: String): Boolean = songId in favoriteSongIds

    fun toggle(song: Song) {
        songCatalog = songCatalog + (song.id to song)
        favoriteSongIds = toggleMembership(favoriteSongIds, song.id)
    }

    fun removeAll(songIds: Collection<String>) {
        favoriteSongIds = favoriteSongIds - songIds.toSet()
    }

    fun isArtistFavorite(artistId: String): Boolean = artistId in favoriteArtistIds

    fun toggleArtist(artist: FavoriteArtist) {
        if (artist.id !in artistCatalog) artistCatalog = artistCatalog + (artist.id to artist)
        favoriteArtistIds = toggleMembership(favoriteArtistIds, artist.id)
    }

    fun isAlbumFavorite(albumId: String): Boolean = albumId in favoriteAlbumIds

    fun toggleAlbum(album: FavoriteAlbum) {
        if (isAlbumFavorite(album.id)) {
            favoriteAlbumIds = favoriteAlbumIds - album.id
        } else {
            albumCatalog = albumCatalog + (album.id to album)
            favoriteAlbumIds = favoriteFirst(favoriteAlbumIds, album.id)
        }
    }

    fun isVideoFavorite(videoId: String): Boolean = videoId in favoriteVideoIds

    fun toggleVideo(video: FavoriteVideo) {
        if (isVideoFavorite(video.id)) {
            favoriteVideoIds = favoriteVideoIds - video.id
        } else {
            videoCatalog = videoCatalog + (video.id to video)
            favoriteVideoIds = favoriteFirst(favoriteVideoIds, video.id)
        }
    }

    fun isPlaylistSaved(playlistId: String): Boolean = playlistId in savedPlaylistIds

    fun togglePlaylistSaved(playlist: PlaylistSummary) {
        if (playlist.id !in playlistCatalog) playlistCatalog = playlistCatalog + (playlist.id to playlist)
        savedPlaylistIds = toggleMembership(savedPlaylistIds, playlist.id)
    }

}

private fun toggleMembership(ids: Set<String>, id: String): Set<String> =
    if (id in ids) ids - id else ids + id

private fun favoriteFirst(ids: Set<String>, id: String): Set<String> =
    linkedSetOf(id).apply { addAll(ids) }

@Composable
fun rememberFakeFavoriteUiState(
    initialFavoriteSongs: List<Song> = emptyList(),
    initialFavoriteArtists: List<FavoriteArtist> = emptyList(),
    initialFavoriteAlbums: List<FavoriteAlbum> = emptyList(),
    initialFavoriteVideos: List<FavoriteVideo> = emptyList(),
    initialSavedPlaylists: List<PlaylistSummary> = emptyList(),
): FakeFavoriteUiState =
    remember(
        initialFavoriteSongs,
        initialFavoriteArtists,
        initialFavoriteAlbums,
        initialFavoriteVideos,
        initialSavedPlaylists,
    ) {
        FakeFavoriteUiState(
            initialFavoriteSongs = initialFavoriteSongs,
            initialFavoriteArtists = initialFavoriteArtists,
            initialFavoriteAlbums = initialFavoriteAlbums,
            initialFavoriteVideos = initialFavoriteVideos,
            initialSavedPlaylists = initialSavedPlaylists,
        )
    }
