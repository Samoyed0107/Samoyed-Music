package com.wenking.samoyedmusic.feature.discover

import androidx.compose.ui.test.hasAnyDescendant
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import com.wenking.samoyedmusic.core.model.PlaylistSummary
import com.wenking.samoyedmusic.core.navigation.AppDestination
import com.wenking.samoyedmusic.core.navigation.TopLevelNavigation
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w1200dp-h1600dp")
class DiscoverScreenBehaviorTest {
    @get:Rule val composeRule = createComposeRule()

    @Test
    fun landingRendersThreeHeroCardsTodaySongsAndLocalRecommendations() {
        render()

        composeRule.onNodeWithText(DiscoverEditorialContent.playlistHero.title).assertExists()
        composeRule.onNodeWithText(FakeDiscoverData.heroRecommendations[1].title).assertExists()
        composeRule.onNodeWithText(FakeDiscoverData.heroRecommendations[2].title).assertExists()

        scrollToText("今日推荐")
        composeRule.onNodeWithText("今日推荐").assertExists()
        FakeDiscoverData.todaySongs.forEach { song ->
            composeRule.onNodeWithText(song.title).assertExists()
        }

        scrollToText("为你推荐")
        composeRule.onNodeWithText("为你推荐").assertExists()
        composeRule.onNodeWithText(FakeDiscoverData.recommendations.first().title).assertExists()
    }

    @Test
    fun todaySongAndRecommendationClicksDispatchLocalProductData() {
        val songClicks = mutableListOf<Int>()
        val playlistClicks = mutableListOf<PlaylistSummary>()
        render(
            onRecommendedSongClick = { songClicks += it },
            onPlaylistClick = { playlistClicks += it },
        )

        scrollToText("今日推荐")
        composeRule.onNodeWithText(FakeDiscoverData.todaySongs.first().title).performClick()
        composeRule.runOnIdle { assertEquals(listOf(0), songClicks) }

        scrollToText("为你推荐")
        composeRule.onNodeWithText(FakeDiscoverData.recommendations.first().title).performClick()
        composeRule.runOnIdle {
            assertEquals(listOf(FakeDiscoverData.recommendations.first().playlist), playlistClicks)
        }
    }

    @Test
    fun topLevelTabsExposeDiscoverAndMy_andMyDispatchesTopLevelNavigation() {
        var selected: AppDestination? = null
        composeRule.setContent {
            TopLevelNavigation(
                currentDestination = AppDestination.Discover,
                onDestinationSelected = { selected = it },
                onSearch = {},
                onRecognition = {},
                onSettings = {},
            )
        }

        composeRule.onNodeWithText("发现").assertExists()
        composeRule.onNodeWithText("我的").assertExists().performClick()
        composeRule.runOnIdle { assertEquals(AppDestination.Library, selected) }
    }

    private fun render(
        onRecommendedSongClick: (Int) -> Unit = {},
        onPlaylistClick: (PlaylistSummary) -> Unit = {},
    ) {
        composeRule.setContent {
            DiscoverScreen(
                onRecommendedSongClick = onRecommendedSongClick,
                onPlaylistClick = onPlaylistClick,
            )
        }
    }

    private fun scrollToText(text: String) {
        composeRule.onNode(hasScrollAction() and hasAnyDescendant(hasText(text)))
            .performScrollToNode(hasText(text))
    }
}
