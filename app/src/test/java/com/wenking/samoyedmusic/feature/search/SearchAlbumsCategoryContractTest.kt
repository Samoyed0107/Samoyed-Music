package com.wenking.samoyedmusic.feature.search

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SearchAlbumsCategoryContractTest {
    @Test
    fun enabledPolicy_containsAllFiveResultCategories() {
        assertEquals(
            setOf(
                SearchResultCategory.Songs,
                SearchResultCategory.Videos,
                SearchResultCategory.Albums,
                SearchResultCategory.Playlists,
                SearchResultCategory.Artists,
            ),
            enabledSearchResultCategories,
        )
    }

    @Test
    fun songsAndAlbumsSwitching_preservesQueryAndSubmittedQuery() {
        val state = SearchUiState(initialQuery = "where i stand")
        state.submitQuery()

        assertTrue(
            state.selectResultCategory(
                SearchResultCategory.Albums,
                enabledSearchResultCategories,
            ),
        )
        assertEquals(SearchResultCategory.Albums, state.selectedResultCategory)
        assertEquals("where i stand", state.query)
        assertEquals("where i stand", state.submittedQuery)

        assertTrue(
            state.selectResultCategory(
                SearchResultCategory.Songs,
                enabledSearchResultCategories,
            ),
        )
        assertEquals(SearchResultCategory.Songs, state.selectedResultCategory)
        assertEquals("where i stand", state.query)
        assertEquals("where i stand", state.submittedQuery)
        assertEquals(SearchContentState.Results, state.contentState)
    }

    @Test
    fun videosAreSelectableWithoutLosingSubmittedQuery() {
        val state = SearchUiState(initialQuery = "where i stand")
        state.submitQuery()
        state.selectResultCategory(SearchResultCategory.Albums, enabledSearchResultCategories)

        assertTrue(
            state.selectResultCategory(
                SearchResultCategory.Videos,
                enabledSearchResultCategories,
            ),
        )
        assertEquals(SearchResultCategory.Videos, state.selectedResultCategory)
        assertEquals("where i stand", state.query)
        assertEquals("where i stand", state.submittedQuery)
    }
}
