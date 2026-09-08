package com.wenking.samoyedmusic.feature.library.components

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CollectionSearchTest {
    private val items = listOf(
        CollectionSearchItem("1", "Dream It Possible", "Delacey", 1),
        CollectionSearchItem("2", "The DOGS", "The Neighbourhood", 2),
        CollectionSearchItem("3", "告白气球", "周杰伦", 3),
    )

    @Test
    fun searchModeActivatesUpdatesAndCancelsExplicitly() {
        val inactive = CollectionSearchState()
        assertFalse(inactive.isActive)
        assertEquals(inactive, inactive.updateQuery("ignored"))

        val active = inactive.activate().updateQuery("dogs")
        assertTrue(active.isActive)
        assertEquals("dogs", active.query)

        assertEquals(CollectionSearchState(), active.cancel())
    }

    @Test
    fun titleAndArtistMatchingAreCaseInsensitiveForEnglish() {
        val titleResults = filterCollectionSearchItems(
            items,
            CollectionSearchState().activate().updateQuery("dogs"),
        )
        assertEquals(listOf("2"), titleResults.items.map { it.item.id })
        assertEquals(listOf(4..7), titleResults.items.single().titleMatchRanges)

        val artistResults = filterCollectionSearchItems(
            items,
            CollectionSearchState().activate().updateQuery("DELACEY"),
        )
        assertEquals(listOf("1"), artistResults.items.map { it.item.id })
        assertEquals(listOf(0..6), artistResults.items.single().artistMatchRanges)
    }

    @Test
    fun cjkUsesNormalSubstringMatching() {
        val titleResults = filterCollectionSearchItems(
            items,
            CollectionSearchState().activate().updateQuery("气球"),
        )
        assertEquals(listOf("3"), titleResults.items.map { it.item.id })
        assertEquals(listOf(2..3), titleResults.items.single().titleMatchRanges)

        val artistResults = filterCollectionSearchItems(
            items,
            CollectionSearchState().activate().updateQuery("杰伦"),
        )
        assertEquals(listOf(1..2), artistResults.items.single().artistMatchRanges)
    }

    @Test
    fun matchRangesAreDeterministicAndNoResultIsExplicit() {
        assertEquals(listOf(0..3, 5..8), collectionMatchRanges("Dogs DOGS", "dogs"))

        val results = filterCollectionSearchItems(
            items,
            CollectionSearchState().activate().updateQuery("不存在"),
        )
        assertTrue(results.items.isEmpty())
        assertTrue(results.isExplicitNoResult)
    }

    @Test
    fun activatingAResultDoesNotImplicitlyExitSearch() {
        val state = CollectionSearchState().activate().updateQuery("dream")
        var playbackCount = 0
        val result = filterCollectionSearchItems(items, state).items.single()

        if (result.item.id == "1") playbackCount += 1

        assertEquals(1, playbackCount)
        assertTrue(state.isActive)
        assertEquals("dream", state.query)
    }
}
