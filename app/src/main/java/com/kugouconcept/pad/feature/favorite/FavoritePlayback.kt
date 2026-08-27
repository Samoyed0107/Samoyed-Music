package com.kugouconcept.pad.feature.favorite

import com.kugouconcept.pad.core.model.Song
import com.kugouconcept.pad.playback.PlayerUiState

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
