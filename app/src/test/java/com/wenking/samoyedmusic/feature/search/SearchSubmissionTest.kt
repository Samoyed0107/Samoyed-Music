package com.wenking.samoyedmusic.feature.search

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SearchSubmissionTest {
    @Test
    fun imeStyleSubmit_recordsAcceptedNormalizedQueryExactlyOnce() {
        val uiState = SearchUiState(initialQuery = "  Q  ")
        val history = SearchHistoryStateOwner()

        assertTrue(submitSearchQuery(uiState, history, uiState.query))

        assertEquals("Q", uiState.query)
        assertEquals("Q", uiState.submittedQuery)
        assertEquals(listOf("Q"), history.recentSearches.map(RecentSearch::text))
    }

    @Test
    fun recentHistorySubmit_movesExistingQueryToNewestWithoutDuplicate() {
        val uiState = SearchUiState()
        val history = SearchHistoryStateOwner()
        submitSearchQuery(uiState, history, "Q")
        submitSearchQuery(uiState, history, "R")
        uiState.clearQuery()

        assertTrue(submitSearchQuery(uiState, history, "Q"))

        assertEquals("Q", uiState.submittedQuery)
        assertEquals(listOf("Q", "R"), history.recentSearches.map(RecentSearch::text))
    }

    @Test
    fun genericSuggestionSubmit_usesSameBoundary_andBlankIsRejected() {
        val uiState = SearchUiState(initialQuery = "周")
        val history = SearchHistoryStateOwner()
        val suggestion = SearchSuggestion(id = "kugou-tip-0-local", text = "周杰伦")

        assertTrue(submitSearchQuery(uiState, history, suggestion.text))
        assertEquals("周杰伦", uiState.submittedQuery)
        assertEquals(listOf("周杰伦"), history.recentSearches.map(RecentSearch::text))

        uiState.clearQuery()
        assertFalse(submitSearchQuery(uiState, history, "  "))
        assertEquals(null, uiState.submittedQuery)
        assertEquals(listOf("周杰伦"), history.recentSearches.map(RecentSearch::text))
    }
}
