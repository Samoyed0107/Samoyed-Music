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
    @Test fun removedPlaylistIsDroppedFromPersistedOrder() {
        assertEquals(listOf("3","1"), orderedOwnedIds(listOf("1","3"), listOf("2","3","1")))
    }
}
