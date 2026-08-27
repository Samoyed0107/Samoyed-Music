package com.kugouconcept.pad.feature.favorite

import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue

enum class FavoriteCollectionSegment(val label: String) {
    Favorites("收藏"),
    Purchased("已购"),
}

enum class FavoriteContentCategory(val label: String) {
    Songs("歌曲"),
    Artists("歌手"),
    Albums("专辑"),
    Videos("视频"),
}

@Stable
class FavoritesUiState(
    initialCollection: FavoriteCollectionSegment = FavoriteCollectionSegment.Favorites,
    initialCategory: FavoriteContentCategory = FavoriteContentCategory.Songs,
) {
    var selectedCollection by mutableStateOf(initialCollection)
        private set

    var selectedCategory by mutableStateOf(initialCategory)
        private set

    fun selectCollection(collection: FavoriteCollectionSegment) {
        selectedCollection = collection
        selectedCategory = FavoriteContentCategory.Songs
    }

    fun selectCategory(category: FavoriteContentCategory) {
        selectedCategory = category
    }

    companion object {
        val Saver: Saver<FavoritesUiState, List<String>> = Saver(
            save = { state ->
                listOf(state.selectedCollection.name, state.selectedCategory.name)
            },
            restore = { saved ->
                FavoritesUiState(
                    initialCollection = saved.firstOrNull()
                        ?.let(FavoriteCollectionSegment::valueOf)
                        ?: FavoriteCollectionSegment.Favorites,
                    initialCategory = saved.getOrNull(1)
                        ?.let(FavoriteContentCategory::valueOf)
                        ?: FavoriteContentCategory.Songs,
                )
            },
        )
    }
}

@Composable
fun rememberFavoritesUiState(): FavoritesUiState = rememberSaveable(
    saver = FavoritesUiState.Saver,
) {
    FavoritesUiState()
}
