package com.wenking.samoyedmusic.feature.library

import org.junit.Assert.assertEquals
import org.junit.Test

class OwnedPlaylistManagementTest {
    @Test fun savedOrderPreservesKnownAndAppendsNew() {
        assertEquals(listOf("3","1","2","4"), orderedOwnedIds(listOf("1","2","3","4"), listOf("3","1","999")))
    }
    @Test fun orderNeverDuplicatesIds() {
        assertEquals(listOf("2","1"), orderedOwnedIds(listOf("1","2","1"), listOf("2","2")))
    }
    @Test fun moveIsStableAndHandlesUnknownIds() {
        assertEquals(listOf("2","3","1"), moveOwnedId(listOf("1","2","3"), "1", "3"))
        assertEquals(listOf("1","2","3"), moveOwnedId(listOf("1","2","3"), "1", "missing"))
    }
    @Test fun fingerFollowPreservesVisualOffsetAcrossSlotSwap() {
        val ids = listOf("1", "2", "3", "4")
        val before = reorderOwnedDrag(ids, "2", 30f, 62f)
        assertEquals(ids, before.order)
        assertEquals(30f, before.residualPx)
        val moved = reorderOwnedDrag(ids, "2", 45f, 62f)
        assertEquals(listOf("1", "3", "2", "4"), moved.order)
        assertEquals(-17f, moved.residualPx)
        val settled = reorderOwnedDrag(moved.order, "2", moved.residualPx - 3f, 62f)
        assertEquals(moved.order, settled.order)
    }
    @Test fun fastDragCrossesMultipleRowsAndReverseRemainsStable() {
        val ids = listOf("1", "2", "3", "4")
        val down = reorderOwnedDrag(ids, "1", 160f, 62f)
        assertEquals(listOf("2", "3", "4", "1"), down.order)
        assertEquals(-26f, down.residualPx)
        val up = reorderOwnedDrag(down.order, "1", -105f, 62f)
        assertEquals(listOf("2", "1", "3", "4"), up.order)
        assertEquals(19f, up.residualPx)
    }
    @Test fun dragBoundaryAndInvalidInputDoNotCreateExtraItems() {
        val ids = listOf("1", "2", "3")
        assertEquals(ids, reorderOwnedDrag(ids, "3", 80f, 62f).order)
        assertEquals(ids, reorderOwnedDrag(ids, "missing", 50f, 62f).order)
        assertEquals(0f, reorderOwnedDrag(ids, "2", Float.NaN, 62f).residualPx)
    }
    @Test fun removedPlaylistIsDroppedFromPersistedOrder() {
        assertEquals(listOf("3","1"), orderedOwnedIds(listOf("1","3"), listOf("2","3","1")))
    }
}
