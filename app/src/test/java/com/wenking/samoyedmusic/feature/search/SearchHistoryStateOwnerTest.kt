package com.wenking.samoyedmusic.feature.search

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class SearchHistoryStateOwnerTest {
    @Test
    fun historySemantics_areTrimmedNewestFirstDeduplicatedCappedAt21AndClearable() {
        val owner = SearchHistoryStateOwner()

        assertTrue(owner.recentSearches.isEmpty())
        assertTrue(owner.recordSubmittedQuery("A"))
        assertEquals(listOf("A"), owner.texts())
        assertTrue(owner.recordSubmittedQuery("B"))
        assertEquals(listOf("B", "A"), owner.texts())
        assertTrue(owner.recordSubmittedQuery("  A  "))
        assertEquals(listOf("A", "B"), owner.texts())
        assertFalse(owner.recordSubmittedQuery("   \t"))
        assertEquals(listOf("A", "B"), owner.texts())

        (1..100).forEach { index -> owner.recordSubmittedQuery("Q$index") }
        assertEquals(21, owner.recentSearches.size)
        assertEquals("Q100", owner.recentSearches.first().text)
        assertEquals("Q80", owner.recentSearches.last().text)

        owner.clear()
        assertTrue(owner.recentSearches.isEmpty())
    }

    @Test
    fun oldPersistedHistory_isCompactedTo21WithoutChangingOrder() {
        val repo = InMemorySearchHistoryRepository((100 downTo 1).map { "Q$it" })
        val owner = SearchHistoryStateOwner(repo)
        assertEquals(21, owner.recentSearches.size)
        assertEquals((100 downTo 80).map { "Q$it" }, repo.load())
        owner.recordSubmittedQuery("Q98")
        assertEquals("Q98", repo.load().first())
        assertEquals(21, repo.load().size)
        assertEquals(repo.load().size, repo.load().distinct().size)
    }

    @Test
    fun sameSessionOwner_survivesFreshRouteStates_andClearCannotBeReseeded() {
        val owner = SearchHistoryStateOwner()
        var routeState = SearchUiState()

        assertTrue(submitSearchQuery(routeState, owner, "A"))
        assertTrue(submitSearchQuery(routeState, owner, "B"))
        assertEquals(listOf("B", "A"), owner.texts())

        routeState = SearchUiState()
        assertEquals("", routeState.query)
        assertEquals(null, routeState.submittedQuery)
        assertEquals(listOf("B", "A"), owner.texts())

        owner.clear()
        routeState = SearchUiState()
        assertEquals("", routeState.query)
        assertTrue(owner.recentSearches.isEmpty())
    }

    @Test
    fun activityViewModelStore_reacquiresSameHistoryOwner() {
        val store = ViewModelStore()
        val factory = object : ViewModelProvider.Factory {
            @Suppress("UNCHECKED_CAST")
            override fun <T : ViewModel> create(modelClass: Class<T>): T = SearchHistoryStateOwner() as T
        }

        val first = ViewModelProvider(store, factory)[SearchHistoryStateOwner::class.java]
        first.recordSubmittedQuery("Q")
        val recreatedActivityOwner = ViewModelProvider(store, factory)[SearchHistoryStateOwner::class.java]

        assertSame(first, recreatedActivityOwner)
        assertEquals(listOf("Q"), recreatedActivityOwner.texts())
        store.clear()
    }

    private fun SearchHistoryStateOwner.texts(): List<String> = recentSearches.map(RecentSearch::text)
}
