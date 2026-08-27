package com.kugouconcept.pad.feature.search

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SearchUiStateTest {
    @Test
    fun blankAndWhitespaceQueries_useInitialState() {
        assertEquals(SearchContentState.Initial, searchContentStateFor(""))
        assertEquals(SearchContentState.Initial, searchContentStateFor("   \t"))
    }

    @Test
    fun nonblankQuery_usesSuggestionsState() {
        assertEquals(SearchContentState.Suggestions, searchContentStateFor("你"))
        assertEquals(SearchContentState.Suggestions, searchContentStateFor("  Take Me Hand  "))
    }

    @Test
    fun submitNonblankQuery_entersResultsAndKeepsNormalizedQueryVisible() {
        val state = SearchUiState()

        state.updateQuery("  where i stand  ")
        val submitted = state.submitQuery()

        assertTrue(submitted)
        assertEquals("where i stand", state.query)
        assertEquals("where i stand", state.submittedQuery)
        assertEquals(SearchContentState.Results, state.contentState)
    }

    @Test
    fun editingSubmittedQuery_returnsToSuggestionsUntilResubmitted() {
        val state = SearchUiState(initialQuery = "where i stand")
        state.submitQuery()

        state.updateQuery("where i stand acoustic")

        assertEquals(SearchContentState.Suggestions, state.contentState)
        assertEquals(null, state.submittedQuery)
    }

    @Test
    fun clearSubmittedQuery_returnsToInitial() {
        val state = SearchUiState(initialQuery = "where i stand")
        state.submitQuery()

        state.clearQuery()

        assertEquals(SearchContentState.Initial, state.contentState)
        assertEquals(null, state.submittedQuery)
    }

    @Test
    fun blankSubmit_doesNotEnterResults() {
        val state = SearchUiState(initialQuery = "   ")

        val submitted = state.submitQuery()

        assertEquals(false, submitted)
        assertEquals(SearchContentState.Initial, state.contentState)
        assertEquals(null, state.submittedQuery)
    }

    @Test
    fun clearQuery_returnsRouteLocalStateToInitial() {
        val state = SearchUiState()

        state.updateQuery("你")
        assertEquals(SearchContentState.Suggestions, state.contentState)

        state.clearQuery()

        assertEquals("", state.query)
        assertEquals(SearchContentState.Initial, state.contentState)
    }

    @Test
    fun recentSelection_entersSameSuggestionsFlowAsTyping() {
        val state = SearchUiState()
        val recentText = FakeSearchData.recentSearches.first().text

        state.selectSearchText(recentText)

        assertEquals(recentText, state.query)
        assertEquals(SearchContentState.Suggestions, state.contentState)
        assertTrue(state.suggestions.isNotEmpty())
    }

    @Test
    fun clearHistory_onlyMutatesRouteLocalHistory() {
        val state = SearchUiState(initialQuery = "你")

        state.clearRecentSearches()

        assertTrue(state.recentSearches.isEmpty())
        assertEquals("你", state.query)
        assertEquals(SearchContentState.Suggestions, state.contentState)
    }
}
