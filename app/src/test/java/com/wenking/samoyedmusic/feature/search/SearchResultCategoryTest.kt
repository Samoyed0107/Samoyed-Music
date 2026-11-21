package com.wenking.samoyedmusic.feature.search

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SearchResultCategoryTest {
    @Test
    fun visibleCategoryOrder_matchesFrozenSearchScaffold() {
        assertEquals(
            listOf(
                SearchResultCategory.Songs,
                SearchResultCategory.Videos,
                SearchResultCategory.Albums,
                SearchResultCategory.Playlists,
                SearchResultCategory.Artists,
            ),
            visibleSearchResultCategories,
        )
        assertEquals(
            listOf("歌曲", "视频", "专辑", "歌单", "歌手"),
            visibleSearchResultCategories.map(SearchResultCategory::label),
        )
    }

    @Test
    fun enabledCategories_includeAllFiveCanonicalResultTypes() {
        assertTrue(SearchResultCategory.Songs in enabledSearchResultCategories)
        assertTrue(SearchResultCategory.Videos in enabledSearchResultCategories)
        assertTrue(SearchResultCategory.Albums in enabledSearchResultCategories)
        assertTrue(SearchResultCategory.Playlists in enabledSearchResultCategories)
        assertTrue(SearchResultCategory.Artists in enabledSearchResultCategories)
    }
}
