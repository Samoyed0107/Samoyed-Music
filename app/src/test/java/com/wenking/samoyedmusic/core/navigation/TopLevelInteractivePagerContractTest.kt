package com.wenking.samoyedmusic.core.navigation

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TopLevelInteractivePagerContractTest {
    @Test fun settledSwipeOnlyNavigatesBetweenTheTwoPrimaryDestinations() {
        assertEquals(0, topLevelPagerIndex(AppDestination.Discover.route))
        assertEquals(1, topLevelPagerIndex(AppDestination.Library.route))
        assertNull(topLevelPagerIndex(AppDestination.Search.route))
        assertNull(topLevelPagerIndex(null))
        assertEquals(AppDestination.Library, topLevelSettledDestination(AppDestination.Discover.route, 1))
        assertEquals(AppDestination.Discover, topLevelSettledDestination(AppDestination.Library.route, 0))
        assertNull(topLevelSettledDestination(AppDestination.Library.route, 1))
        assertNull(topLevelSettledDestination(AppDestination.Discover.route, 0))
        assertNull(topLevelSettledDestination(AppDestination.Search.route, 1))
        assertNull(topLevelSettledDestination(AppDestination.Discover.route, 42))
    }

    @Test fun fullPagerSharesTwoRealScreensWithoutReconstructingDataOwnersOrSubpages() {
        val nav = File("src/main/java/com/wenking/samoyedmusic/core/navigation/KcpNavHost.kt").readText()
        val app = File("src/main/java/com/wenking/samoyedmusic/SamoyedMusicApp.kt").readText()
        val indicator = File("src/main/java/com/wenking/samoyedmusic/core/navigation/TopLevelNavigation.kt").readText()
        assertEquals(2, Regex("topLevelSwipeContent\\(\\)").findAll(nav).count())
        assertTrue(nav.contains("if (page == 0) discoverPage() else libraryPage()"))
        assertTrue(nav.contains("if (topLevelRoute == AppDestination.Discover.route"))
        assertTrue(nav.contains("topLevelPagerState.settledPage == 0"))
        assertTrue(nav.contains("listState = discoverListState"))
        assertTrue(nav.contains("listState = libraryListState"))
        assertTrue(app.contains("topLevelPagerState = topLevelPagerState"))
        assertTrue(indicator.contains("indicatorFollow = indicatorFollowFraction?.let"))
        assertTrue(nav.contains("restoreState = true"))
        assertTrue(nav.contains("saveState = true"))
    }
}
