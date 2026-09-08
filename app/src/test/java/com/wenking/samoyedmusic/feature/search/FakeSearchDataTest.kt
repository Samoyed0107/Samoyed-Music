package com.wenking.samoyedmusic.feature.search

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class FakeSearchDataTest {
    @Test
    fun recentSearches_haveStableUniqueIdsAndNonblankText() {
        val recentSearches = FakeSearchData.recentSearches

        assertEquals((1..10).map { index -> "recent-%02d".format(index) }, recentSearches.map { it.id })
        assertEquals(recentSearches.size, recentSearches.map { it.id }.distinct().size)
        assertTrue(recentSearches.all { it.text.isNotBlank() })
        assertEquals("where i stand", recentSearches.first().text)
        assertEquals("成都", recentSearches.last().text)
    }

    @Test
    fun suggestions_haveStableUniqueIdsAndNonblankText() {
        val suggestions = FakeSearchData.suggestions

        assertEquals(suggestions.size, suggestions.map { it.id }.distinct().size)
        assertTrue(suggestions.all { it.id.isNotBlank() && it.text.isNotBlank() })
        assertEquals("suggestion-you-01", suggestions.first().id)
        assertEquals("suggestion-artist-jay-chou", suggestions.last().id)
        assertEquals("favorite-artist-jay-chou", suggestions.last().artistRef?.id)
    }

    @Test
    fun suggestionsFor_isDeterministicAndUsesVisibleSubstringMatching() {
        val first = FakeSearchData.suggestionsFor("你")
        val second = FakeSearchData.suggestionsFor("你")

        assertEquals(first, second)
        assertEquals(10, first.size)
        assertTrue(first.all { "你" in it.text })
    }
}
