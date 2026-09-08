package com.wenking.samoyedmusic.feature.favorite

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

enum class FavoriteContentCategory(
    val label: String,
    val exposesSongManagement: Boolean,
) {
    Songs("歌曲", exposesSongManagement = true),
    Artists("歌手", exposesSongManagement = false),
    Albums("专辑", exposesSongManagement = false),
    Videos("视频", exposesSongManagement = false),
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
