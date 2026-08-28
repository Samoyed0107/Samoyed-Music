package com.kugouconcept.pad

import com.kugouconcept.pad.core.navigation.AppDestination
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MiniPlayerVisibilityTest {
    @Test
    fun searchWithVisibleIme_suppressesMiniPlayer() {
        assertFalse(
            shouldShowMiniPlayer(
                hasCurrentSong = true,
                destination = AppDestination.Search,
                isImeVisible = true,
            ),
        )
    }

    @Test
    fun searchWithHiddenIme_allowsMiniPlayer() {
        assertTrue(
            shouldShowMiniPlayer(
                hasCurrentSong = true,
                destination = AppDestination.Search,
                isImeVisible = false,
            ),
        )
    }

    @Test
    fun nonSearchRouteWithVisibleIme_preservesExistingPolicy() {
        assertTrue(
            shouldShowMiniPlayer(
                hasCurrentSong = true,
                destination = AppDestination.Library,
                isImeVisible = true,
            ),
        )
        assertFalse(
            shouldShowMiniPlayer(
                hasCurrentSong = true,
                destination = AppDestination.FullPlayer,
                isImeVisible = true,
            ),
        )
    }

    @Test
    fun login_suppressesMiniPlayer() {
        assertFalse(
            shouldShowMiniPlayer(
                hasCurrentSong = true,
                destination = AppDestination.Login,
                isImeVisible = false,
            ),
        )
    }
}
