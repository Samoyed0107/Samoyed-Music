package com.kugouconcept.pad.feature.player

import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.Composable
import com.kugouconcept.pad.core.model.Song

@Stable
class FakeFavoriteUiState(
    initialFavoriteSongs: List<Song> = emptyList(),
) {
    var favoriteSongIds: Set<String> by mutableStateOf(initialFavoriteSongs.mapTo(linkedSetOf(), Song::id))
        private set

    var songCatalog by mutableStateOf(initialFavoriteSongs.associateBy(Song::id))
        private set

    val favoriteSongs: List<Song>
        get() = songCatalog.values.filter { it.id in favoriteSongIds }

    fun isFavorite(songId: String): Boolean = songId in favoriteSongIds

    private fun toggleId(songId: String) {
        favoriteSongIds = if (isFavorite(songId)) {
            favoriteSongIds - songId
        } else {
            favoriteSongIds + songId
        }
    }

    fun toggle(song: Song) {
        songCatalog = songCatalog + (song.id to song)
        toggleId(song.id)
    }

    fun removeAll(songIds: Collection<String>) {
        favoriteSongIds = favoriteSongIds - songIds.toSet()
    }

}

@Composable
fun rememberFakeFavoriteUiState(initialFavoriteSongs: List<Song> = emptyList()): FakeFavoriteUiState =
    remember(initialFavoriteSongs) {
        FakeFavoriteUiState(initialFavoriteSongs = initialFavoriteSongs)
    }
