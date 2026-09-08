package com.wenking.samoyedmusic.feature.favorite

import org.junit.Assert.assertEquals
import org.junit.Test

class FavoritesUiStateTest {
    @Test
    fun defaultsToFrozenFavoritesSongsState() {
        val state = FavoritesUiState()

        assertEquals(FavoriteCollectionSegment.Favorites, state.selectedCollection)
        assertEquals(FavoriteContentCategory.Songs, state.selectedCategory)
    }

    @Test
    fun collectionSegmentSelectionIsMutuallyExclusiveAndResetsContentToSongs() {
        val state = FavoritesUiState()
        state.selectCategory(FavoriteContentCategory.Albums)

        state.selectCollection(FavoriteCollectionSegment.Purchased)

        assertEquals(FavoriteCollectionSegment.Purchased, state.selectedCollection)
        assertEquals(FavoriteContentCategory.Songs, state.selectedCategory)

        state.selectCollection(FavoriteCollectionSegment.Favorites)

        assertEquals(FavoriteCollectionSegment.Favorites, state.selectedCollection)
        assertEquals(FavoriteContentCategory.Songs, state.selectedCategory)
    }

    @Test
    fun secondaryContentCategorySelectionStaysOnTheSamePage() {
        val state = FavoritesUiState()

        FavoriteContentCategory.entries.forEach { category ->
            state.selectCategory(category)
            assertEquals(category, state.selectedCategory)
            assertEquals(FavoriteCollectionSegment.Favorites, state.selectedCollection)
        }
    }
}
