package com.wenking.samoyedmusic.feature.discover

import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.hasAnyDescendant
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import com.wenking.samoyedmusic.core.model.AudioQuality
import com.wenking.samoyedmusic.core.model.PlaybackAccess
import com.wenking.samoyedmusic.core.model.PlaylistOrigin
import com.wenking.samoyedmusic.core.model.PlaylistSummary
import com.wenking.samoyedmusic.core.model.Song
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
    private val playlist = PlaylistSummary("kugou:playlist:9", "Live playlist", 2, null, PlaylistOrigin.DiscoverRecommendation)
    private val today = listOf(song("kugou:song:1", "Live today one"), song("kugou:song:2", "Live today two"))
    private val content = DiscoverLandingPresentationState.Content(
        heroes = listOf(
            HeroRecommendation(playlist.id, "歌单推荐", playlist.title, "Curator", DiscoverArtworkStyle.Coast, DiscoverTarget.Playlist(playlist.id)),
            HeroRecommendation("kugou:album:7", "专辑推荐", "Live album", "Artist", DiscoverArtworkStyle.BlueHour, DiscoverTarget.Album("kugou:album:7")),
            HeroRecommendation("kugou:song:3", "新歌推荐", "Live new song", "Artist", DiscoverArtworkStyle.Lotus, DiscoverTarget.Song("kugou:song:3")),
        ),
        todaySongs = today,
        recommendations = listOf(DiscoverPlaylistRecommendation(playlist, null, "Curator", null, null)),
        newSong = song("kugou:song:3", "Live new song"),
    )

    @Test fun landingRendersRealHeroTodayAndForYouSurfaces() {
        render(content)
        composeRule.onAllNodesWithText("Live playlist")[0].assertExists()
        listOf("Live album", "Live new song").forEach { composeRule.onNodeWithText(it).assertExists() }
        scrollToText("今日推荐")
        today.forEach { composeRule.onNodeWithText(it.title).assertExists() }
        scrollToText("为你推荐")
        composeRule.onAllNodesWithText("Live playlist")[1].assertExists()
    }

    @Test fun heroTodayAndRecommendationClicksDispatchCanonicalValues() {
        val heroes = mutableListOf<DiscoverTarget>()
        val songClicks = mutableListOf<Int>()
        val playlistClicks = mutableListOf<PlaylistSummary>()
        render(content, onHeroClick = { heroes += it }, onRecommendedSongClick = { songClicks += it }, onPlaylistClick = { playlistClicks += it })
        composeRule.onAllNodesWithText("Live playlist")[0].performClick()
        composeRule.onNodeWithText("Live album").performClick()
        composeRule.onNodeWithText("Live new song").performClick()
        scrollToText("今日推荐")
        composeRule.onNodeWithText(today[1].title).performClick()
        scrollToText("为你推荐")
        composeRule.onAllNodesWithText("Live playlist")[1].performClick()
        composeRule.runOnIdle {
            assertEquals(listOf(DiscoverTarget.Playlist(playlist.id), DiscoverTarget.Album("kugou:album:7"), DiscoverTarget.Song("kugou:song:3")), heroes)
            assertEquals(listOf(1), songClicks)
            assertEquals(listOf(playlist), playlistClicks)
        }
    }

    @Test fun landingErrorHasNoExtraNewSongHeaderEntry() {
        val targets = mutableListOf<DiscoverTarget>()
        render(DiscoverLandingPresentationState.Error("发现内容加载失败"), onHeroClick = { targets += it })
        composeRule.onNodeWithText("新歌推荐").assertDoesNotExist()
        composeRule.runOnIdle { assertEquals(emptyList<DiscoverTarget>(), targets) }
    }

    @Test fun newSongHeroRemainsTheOnlyNewSongRecommendationLabel() {
        render(content.copy(heroes = content.heroes.filter { it.target is DiscoverTarget.Song }))
        composeRule.onAllNodesWithText("新歌推荐").assertCountEquals(1)
    }

    @Test fun loadingHidesProviderCards() {
        render(DiscoverLandingPresentationState.Loading)
        composeRule.onNodeWithText("正在加载发现内容…").assertExists()
        composeRule.onNodeWithText("Live playlist").assertDoesNotExist()
    }

    @Test fun emptyHidesProviderCards() {
        render(DiscoverLandingPresentationState.Empty("暂时没有可用的发现内容"))
        composeRule.onNodeWithText("暂时没有可用的发现内容").assertExists()
        composeRule.onNodeWithText("Live playlist").assertDoesNotExist()
    }

    @Test fun errorHidesProviderCardsAndRetries() {
        var retries = 0
        render(DiscoverLandingPresentationState.Error("发现内容加载失败"), onRetry = { retries++ })
        composeRule.onNodeWithText("发现内容加载失败").assertExists()
        composeRule.onNodeWithText("Live playlist").assertDoesNotExist()
        composeRule.onNodeWithText("重试").performClick()
        composeRule.runOnIdle { assertEquals(1, retries) }
    }

    @Test fun topLevelTabsExposeDiscoverAndMy_andMyDispatchesTopLevelNavigation() {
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
        state: DiscoverLandingPresentationState,
        onRetry: () -> Unit = {},
        onHeroClick: (DiscoverTarget) -> Unit = {},
        onRecommendedSongClick: (Int) -> Unit = {},
        onPlaylistClick: (PlaylistSummary) -> Unit = {},
    ) {
        composeRule.setContent {
            DiscoverScreen(
                presentationState = state,
                onRetry = onRetry,
                onHeroClick = onHeroClick,
                onRecommendedSongClick = onRecommendedSongClick,
                onPlaylistClick = onPlaylistClick,
            )
        }
    }

    private fun scrollToText(text: String) {
        composeRule.onNode(hasScrollAction() and hasAnyDescendant(hasText(text)))
            .performScrollToNode(hasText(text))
    }

    private fun song(id: String, title: String) = Song(id, null, title, "Artist", null, null, null, AudioQuality.Unknown, PlaybackAccess.Unresolved)
}
