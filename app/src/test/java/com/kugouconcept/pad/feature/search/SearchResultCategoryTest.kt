package com.kugouconcept.pad.feature.search

import org.junit.Assert.assertEquals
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
            ),
            visibleSearchResultCategories,
        )
        assertEquals(
            listOf("歌曲", "视频", "专辑", "歌单"),
            visibleSearchResultCategories.map(SearchResultCategory::label),
        )
    }
}
