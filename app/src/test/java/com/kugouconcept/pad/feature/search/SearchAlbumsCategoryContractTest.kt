package com.kugouconcept.pad.feature.search

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SearchAlbumsCategoryContractTest {
    @Test
    fun enabledPolicy_containsSongsAndAlbumsOnly() {
        assertEquals(
            setOf(SearchResultCategory.Songs, SearchResultCategory.Albums),
            enabledSearchResultCategories,
        )
        assertFalse(SearchResultCategory.Videos in enabledSearchResultCategories)
        assertFalse(SearchResultCategory.Playlists in enabledSearchResultCategories)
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
    fun videosAndPlaylistsRemainDisabledWithoutStateMutation() {
        val state = SearchUiState(initialQuery = "where i stand")
        state.submitQuery()
        state.selectResultCategory(SearchResultCategory.Albums, enabledSearchResultCategories)

        assertFalse(
            state.selectResultCategory(
                SearchResultCategory.Videos,
                enabledSearchResultCategories,
            ),
        )
        assertFalse(
            state.selectResultCategory(
                SearchResultCategory.Playlists,
                enabledSearchResultCategories,
            ),
        )
        assertEquals(SearchResultCategory.Albums, state.selectedResultCategory)
        assertEquals("where i stand", state.query)
        assertEquals("where i stand", state.submittedQuery)
    }
}
