package com.wenking.samoyedmusic.feature.discover

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DiscoverRemainderFeatureLocalContractTest {
    @Test
    fun landingEditorialHero_remainsPrimaryFrozenPlaylistHeroWithLocalCoastArtwork() {
        val editorialFile = discoverProductionFile("DiscoverEditorialContent.kt")
        assertTrue("Discover editorial authority must exist", editorialFile.isFile)

        val editorial = editorialFile.readText()
        assertTrue(editorial.contains("object DiscoverEditorialContent"))
        assertEquals(1, Regex("HeroRecommendation\\(").findAll(editorial).count())
        assertTrue(editorial.contains("category = \"歌单推荐\""))
        assertTrue(editorial.contains("title = \"海风与日落漫游指南\""))
        assertTrue(editorial.contains("subtitle = \"在温柔的旋律里，找回松弛的自己\""))
        assertTrue(editorial.contains("artworkStyle = DiscoverArtworkStyle.Coast"))
        assertTrue(editorial.contains("target = DiscoverTarget.PlaylistRecommendations"))
        assertFalse(editorial.contains("为你"))
        assertFalse(editorial.contains("personalized", ignoreCase = true))
        assertFalse(editorial.contains("实时"))
    }

    @Test
    fun landingScreen_usesProviderCompositionWithoutFakeData() {
        val screen = discoverProductionFile("DiscoverScreen.kt").readText()

        assertTrue(screen.contains("discoverLandingPresentation("))
        assertTrue(screen.contains("content.albumHero"))
        assertTrue(screen.contains("content.newSongHero.song"))
        assertTrue(screen.contains("content.todaySongs"))
        assertTrue(screen.contains("playlists.items"))
        assertFalse(screen.contains("FakeDiscoverData."))
        assertTrue(screen.contains("title = \"今日推荐\""))
        assertTrue(screen.contains("TodayRecommendations("))
        assertTrue(screen.contains("private val SongGridBreakpoint = 780.dp"))
        assertTrue(screen.contains("listOf(indexedSongs.take(splitIndex), indexedSongs.drop(splitIndex))"))
        assertTrue(screen.contains("RecommendationRow("))
    }

    @Test
    fun landingHero_restoresFrozenThreeCardResponsiveHeights() {
        val screen = discoverProductionFile("DiscoverScreen.kt").readText()

        assertTrue(screen.contains("val ExpandedHeroHeight = 160.dp"))
        assertTrue(screen.contains("val MediumDominantHeroHeight = 184.dp"))
        assertTrue(screen.contains("val MediumSecondaryHeroHeight = 152.dp"))
        assertTrue(screen.contains("val CompactDominantHeroHeight = 176.dp"))
        assertTrue(screen.contains("val CompactSecondaryHeroHeight = 144.dp"))
    }

    @Test
    fun landingForYou_usesRealRecommendationState() {
        val screen = discoverProductionFile("DiscoverScreen.kt").readText()

        assertTrue(screen.contains("title = \"为你推荐\""))
        assertTrue(screen.contains("landingDiscoverPlaylistRecommendations(state.recommendations)"))
        assertFalse(screen.contains("FakeDiscoverData.recommendations"))
    }

    @Test
    fun landingLoadsBothExistingOwners() {
        val navHost = navigationProductionFile("KcpNavHost.kt").readText()
        // Top-level Discover/My now share a root-owned pager. Both Discover data
        // owners are created once outside NavHost and loaded only when Discover settles.
        val landingSetup = navHost.substring(
            navHost.indexOf("val landingOwner: DiscoverLandingProviderStateOwner"),
            navHost.indexOf("    val libraryPage: @Composable"),
        )
        val dedicatedRoute = navHost.substring(
            navHost.indexOf("composable(AppDestination.DiscoverPlaylistRecommendations.route)"),
            navHost.indexOf("composable(AppDestination.DiscoverAlbumRecommendations.route)"),
        )

        assertTrue(landingSetup.contains("val landingOwner: DiscoverLandingProviderStateOwner = viewModel()"))
        assertTrue(landingSetup.contains("val playlistOwner: DiscoverPlaylistRecommendationStateOwner = viewModel()"))
        assertTrue(landingSetup.contains("topLevelPagerState.settledPage == 0"))
        assertTrue(landingSetup.contains("landingOwner.ensureLoaded()"))
        assertTrue(landingSetup.contains("playlistOwner.ensureLoaded()"))
        assertEquals(2, Regex("ensureLoaded\\(\\)").findAll(landingSetup).count())
        assertTrue(landingSetup.contains("discoverLandingPresentation(landingOwner.state, playlistOwner.state)"))
        assertTrue(landingSetup.contains("DiscoverScreen("))
        assertFalse(landingSetup.contains("FakeDiscoverData"))
        assertFalse(landingSetup.contains("FakeMusicData"))
        assertTrue(dedicatedRoute.contains("DiscoverPlaylistRecommendationStateOwner"))
        assertTrue(dedicatedRoute.contains("ensureLoaded()"))
    }

    @Test
    fun discoverSearchIngress_remainsExposedByUnchangedSharedNavigation() {
        val topLevel = navigationProductionFile("TopLevelNavigation.kt").readText()
        val navHost = navigationProductionFile("KcpNavHost.kt").readText()

        assertTrue(
            topLevel.contains(
                "AppDestination.Discover -> listOf(TopLevelAction.Search, TopLevelAction.Recognition)",
            ),
        )
        assertTrue(navHost.contains("composable(AppDestination.Search.route)"))
        assertTrue(navHost.contains("SearchScreen("))
        assertTrue(navHost.contains("fun NavHostController.navigateToSearch()"))
    }

    private fun discoverProductionFile(fileName: String): File =
        File("src/main/java/com/wenking/samoyedmusic/feature/discover/$fileName")

    private fun navigationProductionFile(fileName: String): File =
        File("src/main/java/com/wenking/samoyedmusic/core/navigation/$fileName")
}
