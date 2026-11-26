package com.wenking.samoyedmusic

import android.graphics.Bitmap
import android.graphics.Canvas
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeUp
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import com.wenking.samoyedmusic.core.design.KugouConceptTheme
import com.wenking.samoyedmusic.core.model.AudioQuality
import com.wenking.samoyedmusic.core.model.PlaybackAccess
import com.wenking.samoyedmusic.core.model.Song
import com.wenking.samoyedmusic.feature.account.write.AccountFavoriteMembership
import com.wenking.samoyedmusic.feature.player.ImmersiveLyricsScreen
import com.wenking.samoyedmusic.feature.player.LyricsContent
import com.wenking.samoyedmusic.feature.player.LyricsDisplayCapabilities
import com.wenking.samoyedmusic.feature.player.LyricsDisplayMode
import com.wenking.samoyedmusic.feature.player.PlayerLyricsLoadState
import com.wenking.samoyedmusic.feature.player.PlayerSurface
import com.wenking.samoyedmusic.feature.player.StandardPlayerScreen
import com.wenking.samoyedmusic.feature.player.TimedLyricLine
import com.wenking.samoyedmusic.feature.player.phone.nativeui.PhoneNativePlayerScreen
import com.wenking.samoyedmusic.feature.settings.SettingsUiState
import com.wenking.samoyedmusic.feature.settings.pageLyricsTypography
import com.wenking.samoyedmusic.feature.songaction.SongOverflowAnchor
import com.wenking.samoyedmusic.playback.FakePlayerController
import java.io.File
import kotlin.math.abs
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35])
class VisualFifthBatchUiBNativeTest {
    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    @Test
    @Config(qualifiers = "w393dp-h852dp")
    fun phoneStandard_393x852_f10() {
        verifyPhoneStandard(
            screenshotName = "native_phone_standard_393_f10.png",
            fontScale = 1.0f,
            longContent = false,
            lyricsDisplayMode = LyricsDisplayMode.ORIGINAL,
        )
    }

    @Test
    @Config(qualifiers = "w360dp-h740dp")
    fun phoneStandard_360x740_f15_withTranslationAndLongText() {
        verifyPhoneStandard(
            screenshotName = "native_phone_standard_360_f15.png",
            fontScale = 1.5f,
            longContent = true,
            lyricsDisplayMode = LyricsDisplayMode.TRANSLATION,
        )
    }

    @Test
    @Config(qualifiers = "w320dp-h640dp")
    fun phoneStandard_320x640_f20_extremeFont() {
        verifyPhoneStandard(
            screenshotName = "native_phone_standard_320_f20.png",
            fontScale = 2.0f,
            longContent = true,
            lyricsDisplayMode = LyricsDisplayMode.TRANSLATION,
        )
    }

    @Test
    @Config(qualifiers = "w393dp-h852dp")
    fun phoneImmersive_393x852_f10() {
        verifyPhoneImmersive(
            screenshotName = "native_phone_immersive_393_f10.png",
            fontScale = 1.0f,
            longContent = false,
            lyricsDisplayMode = LyricsDisplayMode.ORIGINAL,
            verifyBrowse = false,
        )
    }

    @Test
    @Config(qualifiers = "w360dp-h740dp")
    fun phoneImmersive_360x740_f15_withTranslationAndManualBrowse() {
        verifyPhoneImmersive(
            screenshotName = "native_phone_immersive_360_f15.png",
            fontScale = 1.5f,
            longContent = true,
            lyricsDisplayMode = LyricsDisplayMode.TRANSLATION,
            verifyBrowse = true,
        )
    }

    @Test
    @Config(qualifiers = "w320dp-h640dp")
    fun phoneImmersive_320x640_f20_extremeFont() {
        verifyPhoneImmersive(
            screenshotName = "native_phone_immersive_320_f20.png",
            fontScale = 2.0f,
            longContent = true,
            lyricsDisplayMode = LyricsDisplayMode.TRANSLATION,
            verifyBrowse = false,
        )
    }

    @Test
    @Config(qualifiers = "w852dp-h393dp-land")
    fun phoneLandscape_852x393_immersive_f10() {
        verifyPhoneLandscape(
            screenshotName = "native_phone_landscape_852_immersive_f10.png",
            surface = PlayerSurface.ImmersiveLyrics,
            fontScale = 1.0f,
            longContent = false,
        )
    }

    @Test
    @Config(qualifiers = "w852dp-h393dp-land")
    fun phoneLandscape_852x393_standard_f10() {
        verifyPhoneLandscape(
            screenshotName = "native_phone_landscape_852_standard_f10.png",
            surface = PlayerSurface.Standard,
            fontScale = 1.0f,
            longContent = false,
        )
    }

    @Test
    @Config(qualifiers = "w640dp-h320dp-land")
    fun phoneLandscape_640x320_f15_short() {
        verifyPhoneLandscape(
            screenshotName = "native_phone_landscape_640_f15.png",
            surface = PlayerSurface.ImmersiveLyrics,
            fontScale = 1.5f,
            longContent = true,
        )
    }

    @Test
    @Config(qualifiers = "sw800dp-w800dp-h1180dp-port")
    fun padStandard_800x1180_port_stacksProgressTime() {
        verifyPadStandard(
            screenshotName = "native_pad_standard_800_port.png",
            expectStacked = true,
        )
    }

    @Test
    @Config(qualifiers = "sw800dp-w800dp-h1180dp-port")
    fun padImmersive_800x1180_port_stacksProgressTime() {
        verifyPadImmersive(
            screenshotName = "native_pad_immersive_800_port.png",
            expectStacked = true,
        )
    }

    @Test
    @Config(qualifiers = "sw900dp-w900dp-h1400dp-port")
    fun padStandard_900x1400_widePort_stillStacksProgressTime() {
        verifyPadStandard(
            screenshotName = "native_pad_standard_900_port.png",
            expectStacked = true,
        )
    }

    @Test
    @Config(qualifiers = "sw900dp-w900dp-h1400dp-port")
    fun padImmersive_900x1400_widePort_stillStacksProgressTime() {
        verifyPadImmersive(
            screenshotName = "native_pad_immersive_900_port.png",
            expectStacked = true,
        )
    }

    @Test
    @Config(qualifiers = "sw800dp-w1180dp-h800dp-land")
    fun padStandard_1180x800_land_keepsInlineProgressTime() {
        verifyPadStandard(
            screenshotName = "native_pad_standard_1180_land.png",
            expectStacked = false,
        )
    }

    @Test
    @Config(qualifiers = "sw800dp-w1180dp-h800dp-land")
    fun padImmersive_1180x800_land_keepsInlineProgressTime() {
        verifyPadImmersive(
            screenshotName = "native_pad_immersive_1180_land.png",
            expectStacked = false,
        )
    }

    private fun verifyPhoneStandard(
        screenshotName: String,
        fontScale: Float,
        longContent: Boolean,
        lyricsDisplayMode: LyricsDisplayMode,
    ) {
        val song = sampleSong(longContent)
        val lyrics = sampleTimedLyrics(longContent)
        val controller = FakePlayerController(
            queue = listOf(song),
            initialQueueIndex = 0,
            initialPositionMs = 42_000L,
            initiallyPlaying = true,
        )
        val seeks = mutableListOf<Long>()
        var favoriteClicks = 0
        var lyricsClicks = 0

        compose.mainClock.autoAdvance = false
        compose.setContent {
            val baseDensity = LocalDensity.current.density
            CompositionLocalProvider(LocalDensity provides Density(baseDensity, fontScale)) {
                KugouConceptTheme {
                    Box(modifier = Modifier.fillMaxSize()) {
                        PhoneNativePlayerScreen(
                            surface = PlayerSurface.Standard,
                            playerState = controller.state,
                            lyricsState = PlayerLyricsLoadState.Content(song.id, lyrics),
                            lyricsDisplayCapabilities = LyricsDisplayCapabilities(
                                translation = true,
                                romanization = true,
                            ),
                            lyricsDisplayMode = lyricsDisplayMode,
                            onToggleLyricsDisplayMode = {},
                            favoriteMembership = { AccountFavoriteMembership.NotFavorite },
                            isFavoriteActionEnabled = { true },
                            onFavorite = { favoriteClicks++ },
                            lyricTypography = SettingsUiState().pageLyricsTypography,
                            onBack = {},
                            onDismissPlayer = {},
                            onMore = {},
                            onArtistClick = {},
                            commentsEnabled = true,
                            onComments = {},
                            onLyrics = { lyricsClicks++ },
                            onPlayPause = { controller.togglePlayPause() },
                            onPrevious = {},
                            onNext = {},
                            onRepeat = {},
                            onSeek = { seeks += it },
                            onQueue = {},
                        )
                    }
                }
            }
        }
        settleFrames()
        saveScreenshot(screenshotName)

        val density = compose.density.density
        val rootWidth = compose.activity.window.decorView.width.toFloat()

        val backBounds = compose.onNodeWithContentDescription("返回")
            .assertIsDisplayed()
            .fetchSemanticsNode()
            .boundsInRoot
        val coverBounds = compose.onNodeWithContentDescription("${song.title} 封面")
            .assertIsDisplayed()
            .fetchSemanticsNode()
            .boundsInRoot
        assertTrue(
            "Cover top (${coverBounds.top}) should sit close to header bottom (${backBounds.bottom})",
            coverBounds.top - backBounds.bottom <= 40f * density,
        )

        val prevText = lyrics.lines[1].text
        val activeText = lyrics.lines[2].text
        val nextText = lyrics.lines[3].text

        val line1Bounds = compose.onNodeWithText(prevText, useUnmergedTree = true).assertIsDisplayed().fetchSemanticsNode().boundsInRoot
        val line2Bounds = compose.onNodeWithText(activeText, useUnmergedTree = true).assertIsDisplayed().fetchSemanticsNode().boundsInRoot
        val line3Bounds = compose.onNodeWithText(nextText, useUnmergedTree = true).assertIsDisplayed().fetchSemanticsNode().boundsInRoot

        assertEquals("Line 1 and 2 must share left X", line1Bounds.left, line2Bounds.left, 2f)
        assertEquals("Line 2 and 3 must share left X", line2Bounds.left, line3Bounds.left, 2f)
        assertTrue("3-line lyrics must be left-aligned", line1Bounds.left < rootWidth * 0.5f)
        assertTrue("Line 3 must have positive rendered height", line3Bounds.height > 0f)

        val sliderNode = compose.onNode(SemanticsMatcher.keyIsDefined(SemanticsProperties.ProgressBarRangeInfo))
            .assertIsDisplayed()
        val sliderBounds = sliderNode.fetchSemanticsNode().boundsInRoot
        val elapsedBounds = compose.onNodeWithText("0:42").assertIsDisplayed().fetchSemanticsNode().boundsInRoot
        val totalBounds = compose.onNodeWithText("4:00").assertIsDisplayed().fetchSemanticsNode().boundsInRoot

        assertTrue(
            "Stacked slider bottom (${sliderBounds.bottom}) must be above elapsed top (${elapsedBounds.top})",
            sliderBounds.bottom <= elapsedBounds.top + 4f,
        )
        assertTrue(
            "Stacked slider bottom (${sliderBounds.bottom}) must be above total top (${totalBounds.top})",
            sliderBounds.bottom <= totalBounds.top + 4f,
        )
        assertTrue("Line 3 must not clip below slider", line3Bounds.bottom <= sliderBounds.top + 2f)

        if (lyricsDisplayMode == LyricsDisplayMode.TRANSLATION) {
            val transText = requireNotNull(lyrics.lines[2].translation)
            val transBounds = compose.onNodeWithText(transText, useUnmergedTree = true).assertIsDisplayed().fetchSemanticsNode().boundsInRoot
            assertTrue("Translation must be unclipped above slider", transBounds.bottom <= sliderBounds.top + 2f)
            assertTrue("Translation must align left with active lyric", abs(transBounds.left - line2Bounds.left) <= 2f)
        }

        val favNode = compose.onNodeWithContentDescription("收藏").assertIsDisplayed()
        val favBounds = favNode.fetchSemanticsNode().boundsInRoot
        assertTrue(
            "Favorite top (${favBounds.top}) must be below line 1 bottom (${line1Bounds.bottom})",
            favBounds.top >= line1Bounds.bottom - 2f,
        )
        assertTrue(
            "Favorite bottom (${favBounds.bottom}) must be above slider top (${sliderBounds.top})",
            favBounds.bottom <= sliderBounds.top + 2f,
        )
        assertTrue("Favorite must not overlap line 1", !rectsOverlap(favBounds, line1Bounds))
        assertTrue("Favorite must not overlap line 2", !rectsOverlap(favBounds, line2Bounds))
        assertTrue("Favorite must not overlap line 3", !rectsOverlap(favBounds, line3Bounds))

        favNode.performClick()
        compose.onNodeWithText(activeText, useUnmergedTree = true).performClick()
        sliderNode.performTouchInput {
            down(Offset(width * 0.25f, centerY))
            moveTo(Offset(width * 0.72f, centerY))
            up()
        }
        settleFrames()

        assertEquals("Favorite callback must fire once", 1, favoriteClicks)
        assertEquals("Lyrics callback must fire once", 1, lyricsClicks)
        assertEquals("Drag seek must commit once", 1, seeks.size)
    }

    private fun verifyPhoneImmersive(
        screenshotName: String,
        fontScale: Float,
        longContent: Boolean,
        lyricsDisplayMode: LyricsDisplayMode,
        verifyBrowse: Boolean,
    ) {
        val song = sampleSong(longContent)
        val lyrics = sampleTimedLyrics(longContent)
        val controller = FakePlayerController(
            queue = listOf(song),
            initialQueueIndex = 0,
            initialPositionMs = 42_000L,
            initiallyPlaying = true,
        )
        val lyricPlays = mutableListOf<Long>()

        compose.mainClock.autoAdvance = false
        compose.setContent {
            val baseDensity = LocalDensity.current.density
            CompositionLocalProvider(LocalDensity provides Density(baseDensity, fontScale)) {
                KugouConceptTheme {
                    Box(modifier = Modifier.fillMaxSize()) {
                        PhoneNativePlayerScreen(
                            surface = PlayerSurface.ImmersiveLyrics,
                            playerState = controller.state,
                            lyricsState = PlayerLyricsLoadState.Content(song.id, lyrics),
                            lyricsDisplayCapabilities = LyricsDisplayCapabilities(
                                translation = true,
                                romanization = true,
                            ),
                            lyricsDisplayMode = lyricsDisplayMode,
                            onToggleLyricsDisplayMode = {},
                            favoriteMembership = { AccountFavoriteMembership.NotFavorite },
                            isFavoriteActionEnabled = { true },
                            onFavorite = {},
                            lyricTypography = SettingsUiState().pageLyricsTypography,
                            onBack = {},
                            onDismissPlayer = {},
                            onMore = {},
                            onArtistClick = {},
                            commentsEnabled = true,
                            onComments = {},
                            onLyrics = {},
                            onPlayPause = { controller.togglePlayPause() },
                            onPrevious = {},
                            onNext = {},
                            onRepeat = {},
                            onSeek = {},
                            onLyricPlay = { lyricPlays += it },
                            onQueue = {},
                        )
                    }
                }
            }
        }
        settleFrames()
        val bitmap = saveScreenshot(screenshotName)
        assertBitmapHasNonZeroPixels(bitmap)
        bitmap.recycle()

        val sliderNode = compose.onNode(SemanticsMatcher.keyIsDefined(SemanticsProperties.ProgressBarRangeInfo))
            .assertIsDisplayed()
        val sliderBounds = sliderNode.fetchSemanticsNode().boundsInRoot
        val elapsedBounds = compose.onNodeWithText("0:42").assertIsDisplayed().fetchSemanticsNode().boundsInRoot
        val totalBounds = compose.onNodeWithText("4:00").assertIsDisplayed().fetchSemanticsNode().boundsInRoot

        assertTrue(
            "Stacked slider bottom (${sliderBounds.bottom}) must be above elapsed top (${elapsedBounds.top})",
            sliderBounds.bottom <= elapsedBounds.top + 4f,
        )
        assertTrue(
            "Stacked slider bottom (${sliderBounds.bottom}) must be above total top (${totalBounds.top})",
            sliderBounds.bottom <= totalBounds.top + 4f,
        )

        if (verifyBrowse) {
            val viewport = compose.onNodeWithContentDescription("沉浸歌词，可上下滚动浏览").assertIsDisplayed()
            viewport.performTouchInput {
                swipeUp(startY = bottom * 0.72f, endY = bottom * 0.36f, durationMillis = 250L)
            }
            settleFlingAndFrames()

            compose.onNodeWithText("返回实时歌词").assertIsDisplayed()
            val candidatePlay = compose.onNode(
                SemanticsMatcher("candidatePlay") { node ->
                    val desc = node.config.getOrNull(SemanticsProperties.ContentDescription)?.joinToString("") ?: ""
                    desc.startsWith("从 ") && desc.endsWith(" 播放")
                },
            ).assertIsDisplayed()

            saveScreenshot("native_phone_immersive_360_f15_browse.png").recycle()

            candidatePlay.performClick()
            settleFrames()
            assertEquals("Candidate seek must invoke onLyricPlay once", 1, lyricPlays.size)

            // Re-enter browse mode and verify 返回实时歌词 exits browse mode
            viewport.performTouchInput {
                swipeUp(startY = bottom * 0.72f, endY = bottom * 0.40f, durationMillis = 250L)
            }
            settleFlingAndFrames()
            val returnPill = compose.onNodeWithText("返回实时歌词").assertIsDisplayed()
            returnPill.performClick()
            settleFrames()
            compose.onNodeWithText("返回实时歌词").assertDoesNotExist()
        }
    }

    private fun verifyPhoneLandscape(
        screenshotName: String,
        surface: PlayerSurface,
        fontScale: Float,
        longContent: Boolean,
    ) {
        val song = sampleSong(longContent)
        val lyrics = sampleTimedLyrics(longContent)
        val controller = FakePlayerController(
            queue = listOf(song),
            initialQueueIndex = 0,
            initialPositionMs = 42_000L,
            initiallyPlaying = true,
        )
        var backClicks = 0
        var moreAnchor: SongOverflowAnchor? = null

        compose.mainClock.autoAdvance = false
        compose.setContent {
            val baseDensity = LocalDensity.current.density
            CompositionLocalProvider(LocalDensity provides Density(baseDensity, fontScale)) {
                KugouConceptTheme {
                    Box(modifier = Modifier.fillMaxSize()) {
                        PhoneNativePlayerScreen(
                            surface = surface,
                            playerState = controller.state,
                            lyricsState = PlayerLyricsLoadState.Content(song.id, lyrics),
                            lyricsDisplayCapabilities = LyricsDisplayCapabilities(
                                translation = true,
                                romanization = true,
                            ),
                            lyricsDisplayMode = LyricsDisplayMode.ORIGINAL,
                            onToggleLyricsDisplayMode = {},
                            favoriteMembership = { AccountFavoriteMembership.NotFavorite },
                            isFavoriteActionEnabled = { true },
                            onFavorite = {},
                            lyricTypography = SettingsUiState().pageLyricsTypography,
                            onBack = { backClicks++ },
                            onDismissPlayer = {},
                            onMore = { moreAnchor = it },
                            onArtistClick = {},
                            commentsEnabled = true,
                            onComments = {},
                            onLyrics = {},
                            onPlayPause = { controller.togglePlayPause() },
                            onPrevious = {},
                            onNext = {},
                            onRepeat = {},
                            onSeek = {},
                            onQueue = {},
                        )
                    }
                }
            }
        }
        settleFrames()
        saveScreenshot(screenshotName).recycle()

        val rootWidth = compose.activity.window.decorView.width.toFloat()

        val backNode = compose.onNodeWithContentDescription("返回").assertIsDisplayed()
        val moreNode = compose.onNodeWithContentDescription("更多").assertIsDisplayed()
        val backBounds = backNode.fetchSemanticsNode().boundsInRoot
        val moreBounds = moreNode.fetchSemanticsNode().boundsInRoot

        assertTrue("Back must be top-left (${backBounds.center.x} < ${rootWidth * 0.15f})", backBounds.center.x < rootWidth * 0.15f)
        assertTrue("More must be top-right (${moreBounds.center.x} > ${rootWidth * 0.85f})", moreBounds.center.x > rootWidth * 0.85f)
        assertTrue(
            "Back and More must share centerY (${backBounds.center.y} vs ${moreBounds.center.y})",
            abs(backBounds.center.y - moreBounds.center.y) <= 2f,
        )

        val coverBounds = compose.onNodeWithContentDescription("${song.title} 封面")
            .assertIsDisplayed()
            .fetchSemanticsNode()
            .boundsInRoot
        val titleBounds = compose.onNodeWithText(song.title).assertIsDisplayed().fetchSemanticsNode().boundsInRoot
        val artistBounds = compose.onNodeWithText(song.artist).assertIsDisplayed().fetchSemanticsNode().boundsInRoot
        val sliderBounds = compose.onNode(SemanticsMatcher.keyIsDefined(SemanticsProperties.ProgressBarRangeInfo))
            .assertIsDisplayed()
            .fetchSemanticsNode()
            .boundsInRoot
        val elapsedBounds = compose.onNodeWithText("0:42").assertIsDisplayed().fetchSemanticsNode().boundsInRoot

        assertTrue("Back must not overlap cover", !rectsOverlap(backBounds, coverBounds))
        assertTrue("More must not overlap title", !rectsOverlap(moreBounds, titleBounds))
        assertTrue("More must not overlap artist", !rectsOverlap(moreBounds, artistBounds))
        assertTrue("More must not overlap progress slider", !rectsOverlap(moreBounds, sliderBounds))

        assertTrue(
            "Landscape progress must remain inline (|${elapsedBounds.center.y} - ${sliderBounds.center.y}| <= 12)",
            abs(elapsedBounds.center.y - sliderBounds.center.y) <= 12f,
        )

        moreNode.performClick()
        backNode.performClick()
        settleFrames()

        assertEquals(1, backClicks)
        val anchor = moreAnchor
        assertNotNull("More click must produce non-null SongOverflowAnchor", anchor)
        assertTrue("SongOverflowAnchor must have non-zero bounds", anchor!!.right > anchor.left && anchor.bottom > anchor.top)
    }

    private fun verifyPadStandard(
        screenshotName: String,
        expectStacked: Boolean,
    ) {
        val song = sampleSong(longContent = false)
        val lyrics = sampleTimedLyrics(longContent = false)
        val controller = FakePlayerController(
            queue = listOf(song),
            initialQueueIndex = 0,
            initialPositionMs = 42_000L,
            initiallyPlaying = true,
        )

        compose.mainClock.autoAdvance = false
        compose.setContent {
            KugouConceptTheme {
                StandardPlayerScreen(
                    playerState = controller.state,
                    lyricsState = PlayerLyricsLoadState.Content(song.id, lyrics),
                    favoriteMembership = { AccountFavoriteMembership.NotFavorite },
                    isFavoriteActionEnabled = { true },
                    onFavorite = {},
                    lyricTypography = SettingsUiState().pageLyricsTypography,
                    onBack = {},
                    onDismissPlayer = {},
                    onMore = {},
                    onArtistClick = {},
                    commentsEnabled = true,
                    onComments = {},
                    onLyrics = {},
                    onPlayPause = { controller.togglePlayPause() },
                    onPrevious = {},
                    onNext = {},
                    onRepeat = {},
                    onSeek = {},
                    onQueue = {},
                )
            }
        }
        settleFrames()
        saveScreenshot(screenshotName).recycle()

        assertPadProgressAlignment(expectStacked)
    }

    private fun verifyPadImmersive(
        screenshotName: String,
        expectStacked: Boolean,
    ) {
        val song = sampleSong(longContent = false)
        val lyrics = sampleTimedLyrics(longContent = false)
        val controller = FakePlayerController(
            queue = listOf(song),
            initialQueueIndex = 0,
            initialPositionMs = 42_000L,
            initiallyPlaying = true,
        )

        compose.mainClock.autoAdvance = false
        compose.setContent {
            KugouConceptTheme {
                ImmersiveLyricsScreen(
                    playerState = controller.state,
                    lyricsState = PlayerLyricsLoadState.Content(song.id, lyrics),
                    favoriteMembership = { AccountFavoriteMembership.NotFavorite },
                    isFavoriteActionEnabled = { true },
                    onFavorite = {},
                    lyricTypography = SettingsUiState().pageLyricsTypography,
                    onBack = {},
                    onDismissPlayer = {},
                    onMore = {},
                    commentsEnabled = true,
                    onComments = {},
                    onPlayPause = { controller.togglePlayPause() },
                    onPrevious = {},
                    onNext = {},
                    onRepeat = {},
                    onSeek = {},
                    onQueue = {},
                )
            }
        }
        settleFrames()
        saveScreenshot(screenshotName).recycle()

        assertPadProgressAlignment(expectStacked)
    }

    private fun settleFrames() {
        repeat(20) {
            compose.mainClock.advanceTimeByFrame()
        }
        compose.waitForIdle()
    }

    private fun settleFlingAndFrames() {
        repeat(50) {
            compose.mainClock.advanceTimeByFrame()
        }
        compose.waitForIdle()
    }

    private fun assertPadProgressAlignment(expectStacked: Boolean) {
        val sliderBounds = compose.onNode(SemanticsMatcher.keyIsDefined(SemanticsProperties.ProgressBarRangeInfo))
            .assertIsDisplayed()
            .fetchSemanticsNode()
            .boundsInRoot
        val elapsedBounds = compose.onNodeWithText("0:42").assertIsDisplayed().fetchSemanticsNode().boundsInRoot
        val totalBounds = compose.onNodeWithText("4:00").assertIsDisplayed().fetchSemanticsNode().boundsInRoot

        if (expectStacked) {
            assertTrue(
                "Pad portrait slider bottom (${sliderBounds.bottom}) must be above elapsed top (${elapsedBounds.top})",
                sliderBounds.bottom <= elapsedBounds.top + 4f,
            )
            assertTrue(
                "Pad portrait slider bottom (${sliderBounds.bottom}) must be above total top (${totalBounds.top})",
                sliderBounds.bottom <= totalBounds.top + 4f,
            )
        } else {
            assertTrue(
                "Pad landscape progress must remain inline (|${elapsedBounds.center.y} - ${sliderBounds.center.y}| <= 12)",
                abs(elapsedBounds.center.y - sliderBounds.center.y) <= 12f,
            )
            assertTrue(
                "Pad landscape total time must remain inline (|${totalBounds.center.y} - ${sliderBounds.center.y}| <= 12)",
                abs(totalBounds.center.y - sliderBounds.center.y) <= 12f,
            )
        }
    }

    private fun rectsOverlap(a: Rect, b: Rect): Boolean =
        a.left < b.right && b.left < a.right && a.top < b.bottom && b.top < a.bottom

    private fun saveScreenshot(filename: String): Bitmap {
        val bitmap = compose.runOnIdle {
            val view = compose.activity.window.decorView
            Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888).also {
                view.draw(Canvas(it))
            }
        }
        val dir = File("build/reports/fifth-batch-ui-b/screenshots").apply { mkdirs() }
        File(dir, filename).outputStream().use { out ->
            assertTrue("Failed to write $filename", bitmap.compress(Bitmap.CompressFormat.PNG, 100, out))
        }
        return bitmap
    }

    private fun assertBitmapHasNonZeroPixels(bitmap: Bitmap) {
        var found = false
        var y = 0
        while (y < bitmap.height && !found) {
            var x = 0
            while (x < bitmap.width) {
                if (bitmap.getPixel(x, y) != 0) {
                    found = true
                    break
                }
                x += 24
            }
            y += 24
        }
        assertTrue("Rendered bitmap must contain drawn pixels", found)
    }

    private fun sampleSong(longContent: Boolean): Song = Song(
        id = "ui-b-native-song",
        hash = "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa",
        title = if (longContent) "Someone You Loved (Acoustic Midnight Extended Edition)" else "风经过的地方",
        artist = if (longContent) "Conor Maynard & Example Philharmonic" else "林屿",
        album = "蓝色时刻",
        artworkUrl = null,
        durationMs = 240_000L,
        quality = AudioQuality.HiRes,
        playbackAccess = PlaybackAccess.Free,
    )

    private fun sampleTimedLyrics(longContent: Boolean): LyricsContent.Timed = LyricsContent.Timed(
        lines = listOf(
            TimedLyricLine(
                text = if (longContent) "I'm going under and this time I fear there's no one to save me" else "夜风穿过白色海岸线",
                startPositionMs = 10_000L,
                translation = "我渐渐沉沦 这一次恐怕再无人能救赎我",
                romanization = "ye feng chuan guo bai se hai an xian",
            ),
            TimedLyricLine(
                text = if (longContent) "This all or nothing really got a way of driving me crazy" else "我们爱的没有错",
                startPositionMs = 25_000L,
                translation = "这孤注一掷的一切真的几乎令我疯狂",
                romanization = "wo men ai de mei you cuo",
            ),
            TimedLyricLine(
                text = if (longContent) "I need somebody to heal somebody to know somebody to have" else "只是美丽的独秀",
                startPositionMs = 40_000L,
                translation = "我需要有人来治愈 有人来倾听 有人去拥有",
                romanization = "zhi shi mei li de du xiu",
            ),
            TimedLyricLine(
                text = if (longContent) "Somebody to hold it's easy to say but it's never the same" else "太折磨却又舍不得放手",
                startPositionMs = 55_000L,
                translation = "有人去拥抱 说起来容易可永远无法替代",
                romanization = "tai zhe mo que you she bu de fang shou",
            ),
            TimedLyricLine(
                text = "I guess I kinda liked the way you numbed all the pain",
                startPositionMs = 70_000L,
                translation = "我想我甚至有点习惯你抚平所有伤痛的方式",
                romanization = "ye xu wo xi guan le zhe yang de wen rou",
            ),
            TimedLyricLine(
                text = "Now the day bleeds into nightfall",
                startPositionMs = 85_000L,
                translation = "如今白昼渐褪 染透暮色深沉",
                romanization = "ru jin bai zhou jian tui",
            ),
            TimedLyricLine(
                text = "And you're not here to get me through it all",
                startPositionMs = 100_000L,
                translation = "而你已不在身旁陪我度过这一切",
                romanization = "er ni yi bu zai shen pang",
            ),
            TimedLyricLine(
                text = "I let my guard down and then you pulled the rug",
                startPositionMs = 115_000L,
                translation = "当我卸下防备 你却抽走了所有依靠",
                romanization = "dang wo xie xia fang bei",
            ),
            TimedLyricLine(
                text = "I was getting kinda used to being someone you loved",
                startPositionMs = 130_000L,
                translation = "我曾渐渐习惯成为那个被你爱着的人",
                romanization = "wo ceng jian jian xi guan",
            ),
            TimedLyricLine(
                text = "We are drifting quietly beneath the northern lights",
                startPositionMs = 145_000L,
                translation = "我们在北极光下安静地漂流",
                romanization = "wo men zai bei ji guang xia",
            ),
        ),
    )
}
