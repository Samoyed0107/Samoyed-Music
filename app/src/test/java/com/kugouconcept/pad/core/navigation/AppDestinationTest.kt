package com.kugouconcept.pad.core.navigation

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Test

class AppDestinationTest {
    @Test
    fun login_usesOneExactCanonicalRoute() {
        assertEquals("login", AppDestination.Login.route)
        assertEquals(AppDestination.Login, AppDestination.fromRoute("login"))
        assertNull(AppDestination.fromRoute("login/qr"))
        assertNull(AppDestination.fromRoute("login/phone"))
        assertNull(AppDestination.fromRoute("account/login"))
    }

    @Test
    fun search_requiresExactSecondaryRoute() {
        assertEquals(AppDestination.Search, AppDestination.fromRoute("search"))
        assertNull(AppDestination.fromRoute("discover/search"))
        assertNull(AppDestination.fromRoute("search/results"))
        assertNull(AppDestination.fromRoute("prefix/search"))
    }

    @Test
    fun immersiveLyrics_requiresExactSecondaryRoute() {
        assertEquals(
            AppDestination.ImmersiveLyrics,
            AppDestination.fromRoute("player/lyrics"),
        )
        assertNull(AppDestination.fromRoute("player/lyrics/extra"))
        assertNull(AppDestination.fromRoute("prefix/player/lyrics"))
        assertNull(AppDestination.fromRoute("player/lyrics-preview"))
    }

    @Test
    fun playlistDetail_buildsAndParsesSourceNeutralRoute() {
        val route = AppDestination.PlaylistDetail.routeFor("playlist-healing")

        assertEquals("playlist/playlist-healing", route)
        assertEquals("playlist-healing", AppDestination.PlaylistDetail.playlistIdFromRoute(route))
        assertEquals(AppDestination.PlaylistDetail, AppDestination.fromRoute(route))
    }

    @Test
    fun playlistDetail_rejectsLegacyAndInvalidRoutes() {
        assertNull(AppDestination.PlaylistDetail.playlistIdFromRoute("my/playlist/night-cycle"))
        assertNull(
            AppDestination.PlaylistDetail.playlistIdFromRoute(
                "search/playlist/search-playlist-where-i-stand-01",
            ),
        )
        assertNull(
            AppDestination.fromRoute("search/playlist/search-playlist-where-i-stand-01"),
        )
        assertNull(AppDestination.PlaylistDetail.playlistIdFromRoute("playlist/"))
        assertNull(AppDestination.PlaylistDetail.playlistIdFromRoute("playlist/a/b"))
        assertThrows(IllegalArgumentException::class.java) {
            AppDestination.PlaylistDetail.routeFor("")
        }
    }
}
