package com.wenking.samoyedmusic.core.navigation

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TopLevelNavigationContractTest {
    @Test fun primaryContentDirectionUsesDisplayedOrderAndExcludesSecondaryRoutes() {
        assertEquals(1, primaryTabDirection(AppDestination.Discover.route, AppDestination.Library.route))
        assertEquals(-1, primaryTabDirection(AppDestination.Library.route, AppDestination.Discover.route))
        assertEquals(0, primaryTabDirection(AppDestination.Discover.route, AppDestination.Discover.route))
        assertEquals(0, primaryTabDirection(AppDestination.FullPlayer.route, AppDestination.Library.route))
        assertEquals(0, primaryTabDirection(null, AppDestination.Discover.route))
    }
    @Test
    fun discoverExposesFrozenSearchAndRecognitionPair() {
        assertEquals(
            listOf(TopLevelAction.Search, TopLevelAction.Recognition),
            topLevelActionsFor(AppDestination.Discover),
        )
    }

    @Test
    fun myExposesSearchAndSettingsInFrozenOrder() {
        assertEquals(
            listOf(TopLevelAction.Search, TopLevelAction.Settings),
            topLevelActionsFor(AppDestination.Library),
        )
    }

    @Test
    fun settingsActionTargetsCanonicalSettingsRoute() {
        assertEquals(AppDestination.Settings, TopLevelAction.Settings.destination)
        assertEquals("settings", TopLevelAction.Settings.destination.route)
    }

    @Test
    fun recognitionActionTargetsDedicatedDiscoverRoute() {
        assertEquals(AppDestination.Recognition, TopLevelAction.Recognition.destination)
        assertEquals("discover/recognition", TopLevelAction.Recognition.destination.route)
    }

    @Test
    fun topLevelTabsRemainExactlyTwoWithPreTask18Point1Geometry() {
        assertEquals(
            listOf(AppDestination.Discover, AppDestination.Library),
            AppDestination.topLevelDestinations,
        )
        val source = File(
            "src/main/java/com/wenking/samoyedmusic/core/navigation/TopLevelNavigation.kt",
        ).readText()
        assertTrue(source.contains(".width(88.dp)"))
        assertTrue(source.contains(".height(KcpDimensions.minimumTouchTarget)"))
        assertFalse(source.contains("TopLevelTabMinimumWidth"))
        assertFalse(source.contains("TopLevelTabHorizontalPadding"))
        assertFalse(source.contains("widthIn(min ="))
    }

    @Test
    fun rootWiresSettingsActionAndSettingsUsesNormalBackStack() {
        val appSource = File(
            "src/main/java/com/wenking/samoyedmusic/SamoyedMusicApp.kt",
        ).readText()
        val navHostSource = File(
            "src/main/java/com/wenking/samoyedmusic/core/navigation/KcpNavHost.kt",
        ).readText()

        assertTrue(appSource.contains("onSettings = navController::navigateToSettings"))
        assertTrue(appSource.contains("onRecognition = navController::navigateToRecognition"))
        assertTrue(navHostSource.contains("onBack = navController::navigateUp"))
    }
}
