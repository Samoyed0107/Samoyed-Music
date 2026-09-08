package com.wenking.samoyedmusic.feature.favorite

import com.wenking.samoyedmusic.core.model.Song
import com.wenking.samoyedmusic.playback.PlayerUiState

data class FavoritePlaybackRequest(
    val queue: List<Song>,
    val startIndex: Int,
)

data class FavoriteSongPlaybackState(
    val isCurrent: Boolean,
    val isPlaying: Boolean,
)

fun favoritePlaybackRequest(
    songs: List<Song>,
    startIndex: Int,
): FavoritePlaybackRequest? {
    if (startIndex !in songs.indices) return null
    return FavoritePlaybackRequest(
        queue = songs.toList(),
        startIndex = startIndex,
    )
}

fun favoriteSongPlaybackState(
    song: Song,
    playerState: PlayerUiState,
): FavoriteSongPlaybackState {
    val isCurrent = playerState.currentSong?.id == song.id
    return FavoriteSongPlaybackState(
        isCurrent = isCurrent,
        isPlaying = isCurrent && playerState.isPlaying,
    )
}
