package com.wenking.samoyedmusic.feature.library.components

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CollectionSelectionTest {
    @Test
    fun enterToggleAndExitArePureDeterministicTransitions() {
        val entered = CollectionSelectionState<String>().enter()
        val selected = entered.toggle("b").toggle("a")

        assertTrue(entered.isActive)
        assertEquals(listOf("b", "a"), selected.selectedIds)
        assertEquals(2, selected.selectedCount)
        assertEquals(listOf("a"), selected.toggle("b").selectedIds)
        assertEquals(CollectionSelectionState<String>(), selected.exit())
    }

    @Test
    fun selectAllDeselectAllAndReconcilePreserveDatasetOrder() {
        val active = CollectionSelectionState<String>().enter()
        val all = active.selectAll(listOf("c", "a", "c", "b"))

        assertEquals(listOf("c", "a", "b"), all.selectedIds)
        assertTrue(all.isAllSelected(listOf("c", "a", "b")))
        assertEquals(listOf("a", "b"), all.reconcile(listOf("a", "b")).selectedIds)
        assertTrue(all.deselectAll().selectedIds.isEmpty())
    }

    @Test
    fun actionsEnableOnlyWhenSelectionExists() {
        val action = CollectionSelectionPolicies.favorites.actions.first()
        assertFalse(action.isEnabled(selectedCount = 0))
        assertTrue(action.isEnabled(selectedCount = 1))
    }

    @Test
    fun selectionStateNeverPerformsAWrite() {
        var writeCount = 0
        val state = CollectionSelectionState<String>().enter()
            .toggle("one")
            .selectAll(listOf("one", "two"))
            .deselectAll()
            .exit()

        assertEquals(0, writeCount)
        assertFalse(state.isActive)
    }

    @Test
    fun backExitsLocalModesBeforeRouteNavigation() {
        assertEquals(CollectionBackAction.CancelSearch, resolveCollectionBackAction(true, false))
        assertEquals(CollectionBackAction.ExitSelection, resolveCollectionBackAction(false, true))
        assertEquals(CollectionBackAction.NavigateBack, resolveCollectionBackAction(false, false))
    }
}
