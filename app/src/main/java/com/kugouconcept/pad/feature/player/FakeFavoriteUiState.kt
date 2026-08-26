package com.kugouconcept.pad.feature.player

import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.Composable

@Stable
class FakeFavoriteUiState(
    initialFavoriteSongIds: Set<String> = emptySet(),
) {
    var favoriteSongIds by mutableStateOf(initialFavoriteSongIds)
        private set

    fun isFavorite(songId: String): Boolean = songId in favoriteSongIds

    fun toggle(songId: String) {
        favoriteSongIds = if (isFavorite(songId)) {
            favoriteSongIds - songId
        } else {
            favoriteSongIds + songId
        }
    }

    companion object {
        val Saver: Saver<FakeFavoriteUiState, ArrayList<String>> = Saver(
            save = { ArrayList(it.favoriteSongIds) },
            restore = { FakeFavoriteUiState(it.toSet()) },
        )
    }
}

@Composable
fun rememberFakeFavoriteUiState(): FakeFavoriteUiState = rememberSaveable(
    saver = FakeFavoriteUiState.Saver,
) {
    FakeFavoriteUiState()
}
