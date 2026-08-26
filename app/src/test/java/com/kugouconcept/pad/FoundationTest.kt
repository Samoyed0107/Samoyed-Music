package com.kugouconcept.pad

import com.kugouconcept.pad.core.model.FakeMusicData
import com.kugouconcept.pad.core.navigation.AppDestination
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class FoundationTest {
    @Test
    fun topLevelRoutes_areUnique() {
        val destinations = AppDestination.topLevelDestinations

        assertEquals(2, destinations.size)
        assertEquals(destinations.size, destinations.map { it.route }.distinct().size)
        assertTrue(destinations.all { it.isTopLevel })
    }

    @Test
    fun topLevelRouteLookup_requiresAnExactRoute() {
        assertEquals(AppDestination.Discover, AppDestination.fromRoute("discover"))
        assertEquals(AppDestination.Library, AppDestination.fromRoute("my"))
        assertNull(AppDestination.fromRoute("discover/search"))
        assertNull(AppDestination.fromRoute("my/recent"))
        assertNull(AppDestination.fromRoute("settings/about"))
    }

    @Test
    fun fakeSongs_haveUniqueIdsAndValidDurations() {
        val songs = FakeMusicData.songs

        assertTrue(songs.isNotEmpty())
        assertEquals(songs.size, songs.map { it.id }.distinct().size)
        assertTrue(songs.all { it.durationMs == null || it.durationMs > 0 })
    }
}
