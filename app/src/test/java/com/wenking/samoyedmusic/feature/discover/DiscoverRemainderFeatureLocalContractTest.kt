package com.wenking.samoyedmusic.feature.discover

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DiscoverRemainderFeatureLocalContractTest {
    @Test
    fun landingHero_isSingleFrozenEditorialPlaylistHeroWithLocalCoastArtwork() {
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
    fun landingScreen_usesEditorialHeroAndRemovesVisibleTodayAlbumAndNewSongRemainder() {
        val screen = discoverProductionFile("DiscoverScreen.kt").readText()

        assertTrue(screen.contains("DiscoverEditorialContent.playlistHero"))
        assertFalse(screen.contains("FakeDiscoverData.heroRecommendations"))
        assertFalse(screen.contains("FakeDiscoverData.todaySongs"))
        assertFalse(screen.contains("title = \"今日推荐\""))
        assertFalse(screen.contains("TodayRecommendations("))
        assertFalse(screen.contains("recommendations[1]"))
        assertFalse(screen.contains("recommendations[2]"))
        assertFalse(screen.contains("recommendations.drop(1)"))
    }

    @Test
    fun landingHero_preservesFrozenDominantResponsiveHeights() {
        val screen = discoverProductionFile("DiscoverScreen.kt").readText()

        assertTrue(screen.contains("val ExpandedHeroHeight = 160.dp"))
        assertTrue(screen.contains("val MediumDominantHeroHeight = 184.dp"))
        assertTrue(screen.contains("val CompactDominantHeroHeight = 176.dp"))
        assertFalse(screen.contains("MediumSecondaryHeroHeight"))
        assertFalse(screen.contains("CompactSecondaryHeroHeight"))
    }

    @Test
    fun a8ProviderSection_preservesTruthfulStateProjectionWithoutFakeFallback() {
        val screen = discoverProductionFile("DiscoverScreen.kt").readText()

        assertTrue(screen.contains("title = \"为你推荐\""))
        assertTrue(screen.contains("DiscoverPlaylistRecommendationState.Loading"))
        assertTrue(screen.contains("DiscoverPlaylistRecommendationState.Empty"))
        assertTrue(screen.contains("is DiscoverPlaylistRecommendationState.Error"))
        assertTrue(screen.contains("is DiscoverPlaylistRecommendationState.Content"))
        assertTrue(screen.contains("onAction = onPlaylistRecommendationRetry"))
        assertTrue(screen.contains("landingDiscoverPlaylistRecommendations(state.items)"))
        assertTrue(screen.contains("onPlaylistClick = onPlaylistClick"))
        assertFalse(screen.contains("FakeDiscoverData"))
    }

    @Test
    fun deferredRemovedCallbacks_haveNoVisibleProductionIngress() {
        val screen = discoverProductionFile("DiscoverScreen.kt").readText()

        assertEquals(1, Regex("onRecommendedSongClick").findAll(screen).count())
        assertEquals(1, Regex("onSongActionRequest").findAll(screen).count())
        assertEquals(1, Regex("onVideoClick").findAll(screen).count())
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
