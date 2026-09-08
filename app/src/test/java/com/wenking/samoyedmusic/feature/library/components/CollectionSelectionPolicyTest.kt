package com.wenking.samoyedmusic.feature.library.components

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class CollectionSelectionPolicyTest {
    @Test
    fun fivePagePoliciesRemainDistinctAndRepresentable() {
        val policies = listOf(
            CollectionSelectionPolicies.favorites,
            CollectionSelectionPolicies.recent,
            CollectionSelectionPolicies.local,
            CollectionSelectionPolicies.download,
            CollectionSelectionPolicies.playlist,
        )

        assertEquals(5, policies.map { it.id }.distinct().size)
        assertTrue(policies.all { it.actions.size == 4 })
        assertEquals(CollectionSelectionActionId.RemoveFavorite, policies[0].actions.last().id)
        assertEquals(CollectionSelectionActionId.RemoveRecent, policies[1].actions.last().id)
        assertEquals(CollectionSelectionActionId.RemoveLocal, policies[2].actions.last().id)
        assertEquals(CollectionSelectionActionId.DeleteDownload, policies[3].actions.last().id)
        assertEquals(CollectionSelectionActionId.RemoveFromPlaylist, policies[4].actions.last().id)
    }

    @Test
    fun onePolicyCannotLeakItsDestructiveActionIntoAnother() {
        val favoriteIds = CollectionSelectionPolicies.favorites.actions.map { it.id }
        val recentIds = CollectionSelectionPolicies.recent.actions.map { it.id }

        assertTrue(CollectionSelectionActionId.RemoveFavorite in favoriteIds)
        assertTrue(CollectionSelectionActionId.RemoveFavorite !in recentIds)
        assertNotEquals(favoriteIds, recentIds)
    }
}
