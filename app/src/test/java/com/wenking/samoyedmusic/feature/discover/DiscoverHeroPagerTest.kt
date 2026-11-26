package com.wenking.samoyedmusic.feature.discover

import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.View
import android.view.ViewGroup
import androidx.activity.ComponentActivity
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeLeft
import androidx.compose.ui.test.swipeRight
import com.wenking.samoyedmusic.core.model.AudioQuality
import com.wenking.samoyedmusic.core.model.PlaybackAccess
import com.wenking.samoyedmusic.core.model.PlaylistOrigin
import com.wenking.samoyedmusic.core.model.PlaylistSummary
import com.wenking.samoyedmusic.core.model.Song
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w393dp-h852dp")
class DiscoverHeroPagerTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    private val playlist = PlaylistSummary(
        "kugou:playlist:9", "Actual playlist", 2, null, PlaylistOrigin.DiscoverRecommendation,
    )
    private val albumId = "kugou:album:7"
    private val songId = "kugou:song:3"
    private val heroes = listOf(
        HeroRecommendation(
            playlist.id, "歌单推荐", "Playlist hero", "Curator",
            DiscoverArtworkStyle.Coast, DiscoverTarget.Playlist(playlist.id),
        ),
        HeroRecommendation(
            albumId, "专辑推荐", "Album hero", "Artist",
            DiscoverArtworkStyle.BlueHour, DiscoverTarget.Album(albumId),
        ),
        HeroRecommendation(
            songId, "新歌推荐", "Song hero", "Artist",
            DiscoverArtworkStyle.Lotus, DiscoverTarget.Song(songId),
        ),
    )

    @Test
    fun phone_threePagesSnapExactlyOnceAndRouteCanonicalTargets() {
        val targets = mutableListOf<DiscoverTarget>()
        render(heroes, onHeroClick = { targets += it })
        assertPage(1, 3)
        capture("phone_393_page1.png")
        compose.onNodeWithContentDescription("打开歌单Playlist hero").performClick()

        pager().performTouchInput { swipeLeft() }
        compose.waitForIdle()
        assertPage(2, 3)
        capture("phone_393_page2.png")
        compose.onNodeWithContentDescription("打开专辑Album hero").performClick()

        pager().performTouchInput { swipeLeft() }
        compose.waitForIdle()
        assertPage(3, 3)
        capture("phone_393_page3.png")
        compose.onNodeWithContentDescription("播放Song hero").performClick()

        pager().performTouchInput { swipeLeft() }
        compose.waitForIdle()
        assertPage(3, 3) // Finite, not circular or infinite.
        pager().performTouchInput { swipeRight() }
        compose.waitForIdle()
        assertPage(2, 3)

        compose.runOnIdle {
            assertEquals(
                listOf(
                    DiscoverTarget.Playlist(playlist.id),
                    DiscoverTarget.Album(albumId),
                    DiscoverTarget.Song(songId),
                ),
                targets,
            )
        }
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp")
    fun phone360_twoPagesHaveNoThirdPageOrTrailingPeek() {
        render(heroes.take(2))
        assertPage(1, 2)
        pager().performTouchInput { swipeLeft() }
        compose.waitForIdle()
        assertPage(2, 2)
        pager().performTouchInput { swipeLeft() }
        compose.waitForIdle()
        assertPage(2, 2)
        capture("phone_360_page2.png")
    }

    @Test
    @Config(qualifiers = "w430dp-h932dp")
    fun phone430_singlePageHasValidIndicatorAndNoScrollBeyondOne() {
        render(heroes.take(1))
        assertPage(1, 1)
        pager().performTouchInput { swipeLeft() }
        compose.waitForIdle()
        assertPage(1, 1)
        capture("phone_430_single_page.png")
    }

    @Test
    @Config(qualifiers = "w1200dp-h800dp")
    fun padExpandedStillRendersAllThreeWithoutPhonePager() {
        render(heroes)
        compose.onNodeWithTag("discover-hero-pager").assertDoesNotExist()
        compose.onNodeWithText("Playlist hero").assertIsDisplayed()
        compose.onNodeWithText("Album hero").assertIsDisplayed()
        compose.onNodeWithText("Song hero").assertIsDisplayed()
    }

    @Test
    @Config(qualifiers = "w768dp-h1024dp")
    fun padPortraitKeepsDominantAndTwoSecondaryCards() {
        render(heroes)
        compose.onNodeWithTag("discover-hero-pager").assertDoesNotExist()
        compose.onNodeWithText("Playlist hero").assertIsDisplayed()
        compose.onNodeWithText("Album hero").assertIsDisplayed()
        compose.onNodeWithText("Song hero").assertIsDisplayed()
    }

    private fun pager() = compose.onNodeWithTag("discover-hero-pager")

    private fun assertPage(page: Int, count: Int) {
        pager().assert(
            SemanticsMatcher.expectValue(
                SemanticsProperties.StateDescription,
                "第" + page + "页，共" + count + "页",
            ),
        )
    }

    private fun render(recommendations: List<HeroRecommendation>, onHeroClick: (DiscoverTarget) -> Unit = {}) {
        val content = DiscoverLandingPresentationState.Content(
            heroes = recommendations,
            todaySongs = listOf(
                Song(songId, null, "Today", "Artist", null, null, null, AudioQuality.Unknown, PlaybackAccess.Unresolved),
            ),
            recommendations = listOf(DiscoverPlaylistRecommendation(playlist, null, "Curator", null, null)),
            newSong = Song(songId, null, "Song hero", "Artist", null, null, null, AudioQuality.Unknown, PlaybackAccess.Unresolved),
        )
        compose.setContent {
            DiscoverScreen(
                presentationState = content,
                onHeroClick = onHeroClick,
            )
        }
        compose.waitForIdle()
    }

    private fun capture(name: String) {
        compose.runOnIdle {
            val view = requireNotNull(findComposeView(compose.activity.window.decorView))
            val image = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
            try {
                view.draw(Canvas(image))
                val file = File("build/outputs/compose-polish-hero/" + name)
                file.parentFile?.mkdirs()
                file.outputStream().use { image.compress(Bitmap.CompressFormat.PNG, 100, it) }
            } finally {
                image.recycle()
            }
        }
    }

    private fun findComposeView(view: View): View? {
        if (view.javaClass.simpleName == "AndroidComposeView") return view
        if (view is ViewGroup) {
            for (index in 0 until view.childCount) {
                findComposeView(view.getChildAt(index))?.let { return it }
            }
        }
        return null
    }
}
