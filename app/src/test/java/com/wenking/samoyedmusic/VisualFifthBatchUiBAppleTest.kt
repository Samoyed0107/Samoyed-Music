package com.wenking.samoyedmusic

import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.View
import androidx.activity.ComponentActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeUp
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import com.wenking.samoyedmusic.core.design.KugouConceptTheme
import com.wenking.samoyedmusic.core.model.ArtistRef
import com.wenking.samoyedmusic.core.model.AudioQuality
import com.wenking.samoyedmusic.core.model.PlaybackAccess
import com.wenking.samoyedmusic.core.model.Song
import com.wenking.samoyedmusic.feature.account.write.AccountFavoriteMembership
import com.wenking.samoyedmusic.feature.player.LyricsContent
import com.wenking.samoyedmusic.feature.player.LyricsDisplayCapabilities
import com.wenking.samoyedmusic.feature.player.LyricsDisplayMode
import com.wenking.samoyedmusic.feature.player.PlayerLyricsLoadState
import com.wenking.samoyedmusic.feature.player.PlayerSurface
import com.wenking.samoyedmusic.feature.player.TimedLyricLine
import com.wenking.samoyedmusic.feature.player.apple.ApplePadPlayerScreen
import com.wenking.samoyedmusic.feature.player.apple.ApplePalette
import com.wenking.samoyedmusic.feature.player.formatPlayerTime
import com.wenking.samoyedmusic.feature.player.phone.apple.PhoneAppleImmersivePresentation
import com.wenking.samoyedmusic.feature.player.phone.apple.PhoneApplePlayerScreen
import com.wenking.samoyedmusic.feature.player.phone.apple.PhoneAppleStandardPresentation
import com.wenking.samoyedmusic.feature.settings.LyricFontChoice
import com.wenking.samoyedmusic.feature.settings.LyricSizeLevel
import com.wenking.samoyedmusic.feature.settings.PageLyricsTypographyPreference
import com.wenking.samoyedmusic.feature.songaction.SongOverflowAnchor
import com.wenking.samoyedmusic.playback.PlaybackMode
import com.wenking.samoyedmusic.playback.PlaybackPhase
import com.wenking.samoyedmusic.playback.PlaybackQueueEntry
import com.wenking.samoyedmusic.playback.PlaybackQueueEntryId
import com.wenking.samoyedmusic.playback.PlaybackQueueSource
import com.wenking.samoyedmusic.playback.PlayerUiState
import java.io.File
import kotlin.math.abs
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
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
class VisualFifthBatchUiBAppleTest {
    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    // -------------------------------------------------------------------------
    // 1. Apple Phone Portrait Standard
    // -------------------------------------------------------------------------

    @Test
    @Config(qualifiers = "w393dp-h852dp")
    fun applePhoneStandard_393x852_f10() {
        runStandardCase(393, 852, 1.0f, "apple_standard_393x852_f10.png")
    }

    @Test
    @Config(qualifiers = "w360dp-h740dp")
    fun applePhoneStandard_360x740_f15() {
        runStandardCase(360, 740, 1.5f, "apple_standard_360x740_f15.png")
    }

    @Test
    @Config(qualifiers = "w320dp-h640dp")
    fun applePhoneStandard_320x640_f20() {
        runStandardCase(320, 640, 2.0f, "apple_standard_320x640_f20.png")
    }

    private fun runStandardCase(
        widthDp: Int,
        heightDp: Int,
        fontScale: Float,
        screenshotName: String,
    ) {
        val state = samplePlayerState()
        val lyricsState = sampleLyricsState()
        var membership by mutableStateOf(AccountFavoriteMembership.NotFavorite)
        var favEnabled by mutableStateOf(true)
        var favoriteClicks = 0
        var artistClicks = 0
        var lyricsClicks = 0

        setHost(widthDp = widthDp, heightDp = heightDp, fontScale = fontScale, isLandscape = false) {
            PhoneAppleStandardPresentation(
                playerState = state,
                palette = ApplePalette.Default,
                lyricsState = lyricsState,
                favoriteMembership = { membership },
                isFavoriteActionEnabled = { favEnabled },
                onFavorite = {
                    favoriteClicks++
                    membership = if (membership == AccountFavoriteMembership.Favorite) {
                        AccountFavoriteMembership.NotFavorite
                    } else {
                        AccountFavoriteMembership.Favorite
                    }
                },
                lyricTypography = defaultTypography(),
                onBack = {},
                onDismissPlayer = {},
                onMore = {},
                onArtistClick = { artistClicks++ },
                commentsEnabled = true,
                onComments = {},
                onLyrics = { lyricsClicks++ },
                onPlayPause = {},
                onPrevious = {},
                onNext = {},
                onRepeat = {},
                onSeek = {},
                onQueue = {},
            )
        }

        saveScreenshot(screenshotName)

        val density = compose.density.density
        val viewportWidthPx = widthDp * density
        val viewportHeightPx = heightDp * density

        val coverBounds = compose.onNodeWithContentDescription(SONG_TITLE).assertIsDisplayed()
            .fetchSemanticsNode().boundsInRoot
        val titleBounds = compose.onNodeWithText(SONG_TITLE).assertIsDisplayed()
            .fetchSemanticsNode().boundsInRoot
        val artistNode = compose.onNodeWithText(SONG_ARTIST).assertIsDisplayed()
        val artistBounds = artistNode.fetchSemanticsNode().boundsInRoot
        val activeLyricNode = compose.onNodeWithText(ACTIVE_LYRIC_TEXT).assertIsDisplayed()
        val activeLyricBounds = activeLyricNode.fetchSemanticsNode().boundsInRoot
        val prevLyricBounds = compose.onNodeWithText(PREV_LYRIC_TEXT).assertIsDisplayed()
            .fetchSemanticsNode().boundsInRoot
        val nextLyricBounds = compose.onNodeWithText(NEXT_LYRIC_TEXT).assertIsDisplayed()
            .fetchSemanticsNode().boundsInRoot
        val starNode = compose.onNodeWithContentDescription("收藏").assertIsDisplayed()
        val starBounds = starNode.fetchSemanticsNode().boundsInRoot
        val elapsedBounds = compose.onNodeWithText("0:46").assertIsDisplayed()
            .fetchSemanticsNode().boundsInRoot
        val playPauseBounds = compose.onNodeWithContentDescription("播放").assertIsDisplayed()
            .fetchSemanticsNode().boundsInRoot
        val repeatBounds = compose.onNodeWithContentDescription("顺序播放").assertIsDisplayed()
            .fetchSemanticsNode().boundsInRoot
        val queueBounds = compose.onNodeWithContentDescription("播放队列").assertIsDisplayed()
            .fetchSemanticsNode().boundsInRoot

        // All elements strictly within viewport without clipping
        listOf(
            "cover" to coverBounds,
            "title" to titleBounds,
            "artist" to artistBounds,
            "prevLyric" to prevLyricBounds,
            "activeLyric" to activeLyricBounds,
            "nextLyric" to nextLyricBounds,
            "star" to starBounds,
            "elapsed" to elapsedBounds,
            "playPause" to playPauseBounds,
            "repeat" to repeatBounds,
            "queue" to queueBounds,
        ).forEach { (label, rect) ->
            assertWithinViewport(label, rect, viewportWidthPx, viewportHeightPx)
        }

        // Star MUST be below title/artist and above progress bar (progress track sits 30dp above elapsed text)
        val progressTrackTopApprox = elapsedBounds.top - 24f * density
        assertTrue(
            "Star (${starBounds.top}) must be below artist (${artistBounds.bottom})",
            starBounds.top > artistBounds.bottom,
        )
        assertTrue(
            "Star (${starBounds.bottom}) must be above progress track ($progressTrackTopApprox)",
            starBounds.bottom <= progressTrackTopApprox + 4f * density,
        )

        // Star must not overlap any of the 3 lyric preview lines
        assertFalse("Star must not overlap prev lyric", rectsOverlap(starBounds, prevLyricBounds))
        assertFalse("Star must not overlap active lyric", rectsOverlap(starBounds, activeLyricBounds))
        assertFalse("Star must not overlap next lyric", rectsOverlap(starBounds, nextLyricBounds))

        // Interactions: favorite toggle, disabled & pending guards, artist click, lyrics click
        starNode.performClick()
        compose.waitForIdle()
        assertEquals(1, favoriteClicks)
        compose.onNodeWithContentDescription("取消收藏").assertIsDisplayed()

        // PendingFavorite blocks click
        membership = AccountFavoriteMembership.PendingFavorite
        compose.waitForIdle()
        compose.onNodeWithContentDescription("取消收藏").assertIsNotEnabled().performClick()
        compose.waitForIdle()
        assertEquals(1, favoriteClicks)

        // PendingUnfavorite blocks click
        membership = AccountFavoriteMembership.PendingUnfavorite
        compose.waitForIdle()
        compose.onNodeWithContentDescription("收藏").assertIsNotEnabled().performClick()
        compose.waitForIdle()
        assertEquals(1, favoriteClicks)

        // Disabled blocks click
        membership = AccountFavoriteMembership.NotFavorite
        favEnabled = false
        compose.waitForIdle()
        compose.onNodeWithContentDescription("收藏").assertIsNotEnabled().performClick()
        compose.waitForIdle()
        assertEquals(1, favoriteClicks)

        artistNode.performClick()
        compose.waitForIdle()
        assertEquals(1, artistClicks)

        activeLyricNode.performClick()
        compose.waitForIdle()
        assertEquals(1, lyricsClicks)
    }

    // -------------------------------------------------------------------------
    // 2. Apple Phone Portrait Immersive
    // -------------------------------------------------------------------------

    @Test
    @Config(qualifiers = "w393dp-h852dp")
    fun applePhoneImmersive_393x852_f10() {
        runImmersiveCase(
            widthDp = 393,
            heightDp = 852,
            fontScale = 1.0f,
            withAuxMode = false,
            screenshotBase = "apple_immersive_393x852_f10",
        )
    }

    @Test
    @Config(qualifiers = "w360dp-h740dp")
    fun applePhoneImmersive_360x740_f15_auxAndManualBrowse() {
        runImmersiveCase(
            widthDp = 360,
            heightDp = 740,
            fontScale = 1.5f,
            withAuxMode = true,
            screenshotBase = "apple_immersive_360x740_f15",
        )
    }

    @Test
    @Config(qualifiers = "w320dp-h640dp")
    fun applePhoneImmersive_320x640_f20() {
        runImmersiveCase(
            widthDp = 320,
            heightDp = 640,
            fontScale = 2.0f,
            withAuxMode = false,
            screenshotBase = "apple_immersive_320x640_f20",
        )
    }

    private fun runImmersiveCase(
        widthDp: Int,
        heightDp: Int,
        fontScale: Float,
        withAuxMode: Boolean,
        screenshotBase: String,
    ) {
        val state = samplePlayerState()
        val lyricsLines = sampleImmersiveLines()
        val lyricsState = PlayerLyricsLoadState.Content(
            songId = SONG_ID,
            lyrics = LyricsContent.Timed(lyricsLines),
        )
        var lyricsMode by mutableStateOf(
            if (withAuxMode) LyricsDisplayMode.TRANSLATION else LyricsDisplayMode.ORIGINAL,
        )
        var membership by mutableStateOf(AccountFavoriteMembership.NotFavorite)
        var backClicks = 0
        var lyricPlayMs: Long? = null
        var lyricPlayCount = 0

        setHost(widthDp = widthDp, heightDp = heightDp, fontScale = fontScale, isLandscape = false) {
            PhoneAppleImmersivePresentation(
                playerState = state,
                palette = ApplePalette.Default,
                lyricsState = lyricsState,
                lyricsDisplayCapabilities = LyricsDisplayCapabilities(
                    translation = true,
                    romanization = true,
                ),
                lyricsDisplayMode = lyricsMode,
                onToggleLyricsDisplayMode = { next ->
                    lyricsMode = if (lyricsMode == next) LyricsDisplayMode.ORIGINAL else next
                },
                favoriteMembership = { membership },
                isFavoriteActionEnabled = { true },
                onFavorite = {
                    membership = if (membership == AccountFavoriteMembership.Favorite) {
                        AccountFavoriteMembership.NotFavorite
                    } else {
                        AccountFavoriteMembership.Favorite
                    }
                },
                lyricTypography = defaultTypography(),
                onBack = { backClicks++ },
                onDismissPlayer = {},
                onMore = {},
                onArtistClick = {},
                commentsEnabled = true,
                onComments = {},
                onPlayPause = {},
                onPrevious = {},
                onNext = {},
                onRepeat = {},
                onSeek = {},
                onLyricPlay = { pos ->
                    lyricPlayCount++
                    lyricPlayMs = pos
                },
                onQueue = {},
            )
        }

        saveScreenshot("${screenshotBase}.png")

        // No top-right More button in Phone Apple Immersive
        compose.onNodeWithContentDescription("更多操作").assertDoesNotExist()
        compose.onNodeWithContentDescription("更多").assertDoesNotExist()

        // Mini cover left == first visible lyric left (within 2px)
        val miniCoverBounds = compose.onNodeWithContentDescription(SONG_TITLE).assertIsDisplayed()
            .fetchSemanticsNode().boundsInRoot

        val scrollableNode = compose.onNode(SemanticsMatcher.keyIsDefined(SemanticsProperties.VerticalScrollAxisRange))
        val lazyListBounds = scrollableNode.fetchSemanticsNode().boundsInRoot

        fun visibleLyricNodes(): List<Pair<TimedLyricLine, Rect>> =
            lyricsLines.mapNotNull { line ->
                compose.onAllNodesWithText(line.text).fetchSemanticsNodes()
                    .firstOrNull { node ->
                        val r = node.boundsInRoot
                        r.width > 1f &&
                            r.height > 1f &&
                            r.top >= lazyListBounds.top - 1f &&
                            r.bottom <= lazyListBounds.bottom + 1f
                    }
                    ?.let { line to it.boundsInRoot }
            }

        val visiblePreBrowse = visibleLyricNodes()
        assertTrue("Expected visible lyric lines", visiblePreBrowse.isNotEmpty())
        val firstLyricLeft = visiblePreBrowse.first().second.left
        assertEquals(
            "Mini cover left ($miniCoverBounds) must align with lyric text left ($firstLyricLeft)",
            miniCoverBounds.left,
            firstLyricLeft,
            2.0f,
        )

        // Enter manual browse via user touch scroll on the lyrics LazyColumn
        scrollableNode.performTouchInput {
            swipeUp(
                startY = bottom * 0.65f,
                endY = bottom * 0.42f,
            )
        }
        compose.waitForIdle()

        compose.onNodeWithText("返回实时歌词").assertIsDisplayed()
        if (withAuxMode) {
            saveScreenshot("${screenshotBase}_browse.png")
            // Also verify toggling romanization works during aux testing
            compose.onNodeWithContentDescription("显示音译歌词").assertIsDisplayed()
        }

        // Find active candidate play button ("从 <time> 播放")
        val candidatePlayMatcher = SemanticsMatcher("CandidatePlayButton") { node ->
            SemanticsProperties.ContentDescription in node.config &&
                node.config[SemanticsProperties.ContentDescription]
                    .any { it.startsWith("从 ") && it.endsWith(" 播放") }
        }
        val candidatePlayNode = compose.onNode(candidatePlayMatcher).assertIsDisplayed()
        val playDesc = candidatePlayNode.fetchSemanticsNode()
            .config[SemanticsProperties.ContentDescription].first()
        val candidateTimestamp = playDesc.removePrefix("从 ").removeSuffix(" 播放")
        val candidateLine = lyricsLines.first { formatPlayerTime(it.startPositionMs) == candidateTimestamp }

        val timestampBounds = compose.onNodeWithText(candidateTimestamp).assertIsDisplayed()
            .fetchSemanticsNode().boundsInRoot
        val playButtonBounds = candidatePlayNode.fetchSemanticsNode().boundsInRoot
        val candidateLyricBounds = compose.onNodeWithText(candidateLine.text).assertIsDisplayed()
            .fetchSemanticsNode().boundsInRoot

        val density = compose.density.density
        assertWithinViewport("candidateTimestamp", timestampBounds, widthDp * density, heightDp * density)
        assertWithinViewport("candidatePlayButton", playButtonBounds, widthDp * density, heightDp * density)

        // Candidate controls strictly to the right of candidate lyric text (zero overlap!)
        assertTrue(
            "Timestamp left (${timestampBounds.left}) must be >= candidate lyric right (${candidateLyricBounds.right})",
            timestampBounds.left >= candidateLyricBounds.right - 1f,
        )
        assertTrue(
            "Play button left (${playButtonBounds.left}) must be >= candidate lyric right (${candidateLyricBounds.right})",
            playButtonBounds.left >= candidateLyricBounds.right - 1f,
        )

        // Zero horizontal shift on visible lyrics during manual browse
        val visibleInBrowse = visibleLyricNodes().toMap()
        val overlapBrowse = visiblePreBrowse.filter { (line, _) -> line in visibleInBrowse }
        assertTrue("Expected at least one shared visible lyric in browse", overlapBrowse.isNotEmpty())
        overlapBrowse.forEach { (line, beforeRect) ->
            val afterRect = visibleInBrowse.getValue(line)
            assertEquals(
                "Horizontal shift on '${line.text}' when entering manual browse",
                beforeRect.left,
                afterRect.left,
                0.5f,
            )
        }

        // Test clicking "返回实时歌词" exits browse mode with 0px shift
        compose.onNodeWithText("返回实时歌词").performClick()
        compose.waitForIdle()
        compose.onNodeWithText("返回实时歌词").assertDoesNotExist()

        val visiblePostBrowse = visibleLyricNodes().toMap()
        val overlapPost = visiblePreBrowse.filter { (line, _) -> line in visiblePostBrowse }
        assertTrue("Expected at least one shared visible lyric after exiting browse", overlapPost.isNotEmpty())
        overlapPost.forEach { (line, beforeRect) ->
            val afterRect = visiblePostBrowse.getValue(line)
            assertEquals(
                "Horizontal shift on '${line.text}' when exiting manual browse",
                beforeRect.left,
                afterRect.left,
                0.5f,
            )
        }

        // Re-enter browse mode and click candidate play button -> fires onLyricPlay once
        scrollableNode.performTouchInput {
            swipeUp(
                startY = bottom * 0.65f,
                endY = bottom * 0.42f,
            )
        }
        compose.waitForIdle()
        val playNode2 = compose.onNode(candidatePlayMatcher).assertIsDisplayed()
        val expectedTimeStr = playNode2.fetchSemanticsNode()
            .config[SemanticsProperties.ContentDescription].first()
            .removePrefix("从 ").removeSuffix(" 播放")
        val expectedLine = lyricsLines.first { formatPlayerTime(it.startPositionMs) == expectedTimeStr }
        playNode2.performClick()
        compose.waitForIdle()
        assertEquals(1, lyricPlayCount)
        assertEquals(expectedLine.startPositionMs, lyricPlayMs)

        // Clicking mini cover / title header collapses immersive lyrics (calls onBack)
        compose.onNodeWithText(SONG_TITLE).assertIsDisplayed().performClick()
        compose.waitForIdle()
        assertEquals(1, backClicks)
    }

    // -------------------------------------------------------------------------
    // 3. Apple Phone Landscape
    // -------------------------------------------------------------------------

    @Test
    @Config(qualifiers = "w852dp-h393dp-land")
    fun applePhoneLandscape_852x393_f10() {
        runLandscapeCase(852, 393, 1.0f, "apple_landscape_852x393_f10.png")
    }

    @Test
    @Config(qualifiers = "w640dp-h320dp-land")
    fun applePhoneLandscape_640x320_f15() {
        runLandscapeCase(640, 320, 1.5f, "apple_landscape_640x320_f15.png")
    }

    private fun runLandscapeCase(
        widthDp: Int,
        heightDp: Int,
        fontScale: Float,
        screenshotName: String,
    ) {
        val state = samplePlayerState()
        val lyricsState = sampleLyricsState()
        var surface by mutableStateOf(PlayerSurface.Standard)
        var backClicks = 0
        var capturedAnchor: SongOverflowAnchor? = null

        setHost(widthDp = widthDp, heightDp = heightDp, fontScale = fontScale, isLandscape = true) {
            PhoneApplePlayerScreen(
                surface = surface,
                playerState = state,
                lyricsState = lyricsState,
                lyricsDisplayCapabilities = LyricsDisplayCapabilities(translation = true, romanization = true),
                lyricsDisplayMode = LyricsDisplayMode.ORIGINAL,
                onToggleLyricsDisplayMode = {},
                favoriteMembership = { AccountFavoriteMembership.NotFavorite },
                isFavoriteActionEnabled = { true },
                onFavorite = {},
                lyricTypography = defaultTypography(),
                onBack = { backClicks++ },
                onDismissPlayer = {},
                onMore = { capturedAnchor = it },
                onArtistClick = {},
                commentsEnabled = true,
                onComments = {},
                onLyrics = {},
                onPlayPause = {},
                onPrevious = {},
                onNext = {},
                onRepeat = {},
                onSeek = {},
                onQueue = {},
            )
        }

        saveScreenshot(screenshotName)

        val density = compose.density.density
        val viewportWidthPx = widthDp * density
        val viewportHeightPx = heightDp * density

        val backNode = compose.onNodeWithContentDescription("返回").assertIsDisplayed()
        val moreNode = compose.onNodeWithContentDescription("更多").assertIsDisplayed()
        val backBounds = backNode.fetchSemanticsNode().boundsInRoot
        val moreBounds = moreNode.fetchSemanticsNode().boundsInRoot
        val coverBounds = compose.onNodeWithContentDescription(SONG_TITLE).assertIsDisplayed()
            .fetchSemanticsNode().boundsInRoot
        val titleBounds = compose.onNodeWithText(SONG_TITLE).assertIsDisplayed()
            .fetchSemanticsNode().boundsInRoot
        val artistBounds = compose.onNodeWithText(SONG_ARTIST).assertIsDisplayed()
            .fetchSemanticsNode().boundsInRoot
        val activeLyricBounds = compose.onNodeWithText(ACTIVE_LYRIC_TEXT).assertIsDisplayed()
            .fetchSemanticsNode().boundsInRoot
        val elapsedBounds = compose.onNodeWithText("0:46").assertIsDisplayed()
            .fetchSemanticsNode().boundsInRoot
        val playPauseBounds = compose.onNodeWithContentDescription("播放").assertIsDisplayed()
            .fetchSemanticsNode().boundsInRoot

        // Top-left Back & Top-right More with unified center Y
        assertTrue("Back should be in top-left quadrant", backBounds.center.x < viewportWidthPx * 0.25f)
        assertTrue("Back should be near top", backBounds.center.y < viewportHeightPx * 0.30f)
        assertTrue("More should be in top-right quadrant", moreBounds.center.x > viewportWidthPx * 0.75f)
        assertTrue("More should be near top", moreBounds.center.y < viewportHeightPx * 0.30f)
        assertEquals(
            "Back centerY (${backBounds.center.y}) must match More centerY (${moreBounds.center.y})",
            backBounds.center.y,
            moreBounds.center.y,
            2.0f,
        )

        // Back does not overlap cover
        assertFalse("Back must not overlap cover", rectsOverlap(backBounds, coverBounds))

        // More does not overlap title, artist, lyrics, progress, or transport
        assertFalse("More must not overlap title", rectsOverlap(moreBounds, titleBounds))
        assertFalse("More must not overlap artist", rectsOverlap(moreBounds, artistBounds))
        assertFalse("More must not overlap lyrics", rectsOverlap(moreBounds, activeLyricBounds))
        assertFalse("More must not overlap progress", rectsOverlap(moreBounds, elapsedBounds))
        assertFalse("More must not overlap play/pause", rectsOverlap(moreBounds, playPauseBounds))

        // All elements within viewport
        listOf(
            "back" to backBounds,
            "more" to moreBounds,
            "cover" to coverBounds,
            "title" to titleBounds,
            "artist" to artistBounds,
            "activeLyric" to activeLyricBounds,
            "elapsed" to elapsedBounds,
            "playPause" to playPauseBounds,
        ).forEach { (label, rect) ->
            assertWithinViewport(label, rect, viewportWidthPx, viewportHeightPx)
        }

        // Real SongOverflowAnchor and Back callback
        moreNode.performClick()
        compose.waitForIdle()
        assertNotNull("SongOverflowAnchor must be reported", capturedAnchor)
        assertTrue(
            "SongOverflowAnchor must have non-zero size",
            capturedAnchor!!.right > capturedAnchor!!.left &&
                capturedAnchor!!.bottom > capturedAnchor!!.top,
        )

        backNode.performClick()
        compose.waitForIdle()
        assertEquals(1, backClicks)

        // Verify ImmersiveLyrics surface routes cleanly to the same landscape artboard
        surface = PlayerSurface.ImmersiveLyrics
        compose.waitForIdle()
        compose.onNodeWithContentDescription("返回").assertIsDisplayed()
        compose.onNodeWithContentDescription("更多").assertIsDisplayed()
    }

    // -------------------------------------------------------------------------
    // 4. Apple Pad Regression
    // -------------------------------------------------------------------------

    @Test
    @Config(qualifiers = "sw800dp-w800dp-h1180dp-port")
    fun applePadPortrait_800x1180_immersiveRegression() {
        runPadImmersiveRegression(800, 1180, isLandscape = false, "apple_pad_portrait_800x1180.png")
    }

    @Test
    @Config(qualifiers = "sw800dp-w1180dp-h800dp-land")
    fun applePadLandscape_1180x800_immersiveRegression() {
        runPadImmersiveRegression(1180, 800, isLandscape = true, "apple_pad_landscape_1180x800.png")
    }

    private fun runPadImmersiveRegression(
        widthDp: Int,
        heightDp: Int,
        isLandscape: Boolean,
        screenshotName: String,
    ) {
        val state = samplePlayerState()
        val lyricsLines = sampleImmersiveLines()
        val lyricsState = PlayerLyricsLoadState.Content(
            songId = SONG_ID,
            lyrics = LyricsContent.Timed(lyricsLines),
        )
        setHost(widthDp = widthDp, heightDp = heightDp, fontScale = 1.0f, isLandscape = isLandscape) {
            ApplePadPlayerScreen(
                surface = PlayerSurface.ImmersiveLyrics,
                playerState = state,
                lyricsState = lyricsState,
                lyricsDisplayCapabilities = LyricsDisplayCapabilities(translation = true, romanization = true),
                lyricsDisplayMode = LyricsDisplayMode.ORIGINAL,
                onToggleLyricsDisplayMode = {},
                favoriteMembership = { AccountFavoriteMembership.NotFavorite },
                isFavoriteActionEnabled = { true },
                onFavorite = {},
                lyricTypography = defaultTypography(),
                onBack = {},
                onDismissPlayer = {},
                onMore = {},
                onArtistClick = {},
                commentsEnabled = true,
                onComments = {},
                onLyrics = {},
                onPlayPause = {},
                onPrevious = {},
                onNext = {},
                onRepeat = {},
                onSeek = {},
                onQueue = {},
            )
        }

        saveScreenshot(screenshotName)

        val scrollableNode = compose.onNode(SemanticsMatcher.keyIsDefined(SemanticsProperties.VerticalScrollAxisRange))
        val lazyListBounds = scrollableNode.fetchSemanticsNode().boundsInRoot

        fun visiblePadLyrics(): List<Pair<TimedLyricLine, Rect>> =
            lyricsLines.mapNotNull { line ->
                compose.onAllNodesWithText(line.text).fetchSemanticsNodes()
                    .firstOrNull { node ->
                        val r = node.boundsInRoot
                        r.width > 1f &&
                            r.height > 1f &&
                            r.top >= lazyListBounds.top - 1f &&
                            r.bottom <= lazyListBounds.bottom + 1f
                    }
                    ?.let { line to it.boundsInRoot }
            }

        val visiblePreBrowse = visiblePadLyrics()
        assertTrue(visiblePreBrowse.isNotEmpty())

        // Trigger manual browse and verify Pad Apple keeps symmetric gutter (timestamp on LEFT, play button on RIGHT)
        scrollableNode.performTouchInput {
            swipeUp(
                startY = bottom * 0.65f,
                endY = bottom * 0.45f,
            )
        }
        compose.waitForIdle()

        val candidatePlayMatcher = SemanticsMatcher("PadCandidatePlayButton") { node ->
            SemanticsProperties.ContentDescription in node.config &&
                node.config[SemanticsProperties.ContentDescription]
                    .any { it.startsWith("从 ") && it.endsWith(" 播放") }
        }
        val playNode = compose.onNode(candidatePlayMatcher).assertIsDisplayed()
        val timestampText = playNode.fetchSemanticsNode()
            .config[SemanticsProperties.ContentDescription].first()
            .removePrefix("从 ").removeSuffix(" 播放")
        val timestampBounds = compose.onNodeWithText(timestampText).assertIsDisplayed()
            .fetchSemanticsNode().boundsInRoot
        val playBounds = playNode.fetchSemanticsNode().boundsInRoot
        val candidateLine = lyricsLines.first { formatPlayerTime(it.startPositionMs) == timestampText }
        val candidateLyricBounds = compose.onNodeWithText(candidateLine.text).assertIsDisplayed()
            .fetchSemanticsNode().boundsInRoot

        // Symmetric gutter on Pad: timestamp strictly left of lyric, play button strictly right of lyric
        assertTrue(
            "Pad timestamp (${timestampBounds.right}) must remain on left side of lyric (${candidateLyricBounds.left})",
            timestampBounds.right <= candidateLyricBounds.left + 2f,
        )
        assertTrue(
            "Pad play button (${playBounds.left}) must remain on right side of lyric (${candidateLyricBounds.right})",
            playBounds.left >= candidateLyricBounds.right - 2f,
        )

        val visiblePostBrowse = visiblePadLyrics().toMap()
        val overlapPad = visiblePreBrowse.filter { (line, _) -> line in visiblePostBrowse }
        assertTrue("Expected shared visible lyric lines on Pad", overlapPad.isNotEmpty())
        overlapPad.forEach { (line, beforeRect) ->
            val afterRect = visiblePostBrowse.getValue(line)
            assertEquals(
                "Pad horizontal shift on '${line.text}'",
                beforeRect.left,
                afterRect.left,
                0.5f,
            )
        }
    }

    // -------------------------------------------------------------------------
    // Helpers
    // -------------------------------------------------------------------------

    private fun setHost(
        widthDp: Int,
        heightDp: Int,
        fontScale: Float,
        isLandscape: Boolean,
        content: @Composable () -> Unit,
    ) {
        compose.setContent {
            val baseDensity = LocalDensity.current
            val baseConfig = LocalConfiguration.current
            val overriddenConfig = Configuration(baseConfig).apply {
                screenWidthDp = widthDp
                screenHeightDp = heightDp
                smallestScreenWidthDp = minOf(widthDp, heightDp)
                orientation = if (isLandscape) {
                    Configuration.ORIENTATION_LANDSCAPE
                } else {
                    Configuration.ORIENTATION_PORTRAIT
                }
                this.fontScale = fontScale
            }
            CompositionLocalProvider(
                LocalConfiguration provides overriddenConfig,
                LocalDensity provides Density(baseDensity.density, fontScale = fontScale),
            ) {
                KugouConceptTheme {
                    Box(
                        modifier = Modifier
                            .size(widthDp.dp, heightDp.dp)
                            .background(Color(0xFF1F2433)),
                    ) {
                        content()
                    }
                }
            }
        }
        compose.waitForIdle()
    }

    private fun saveScreenshot(fileName: String) {
        val bitmap = compose.runOnIdle {
            val decorView = compose.activity.window.decorView
            val width = decorView.width.coerceAtLeast(1)
            val height = decorView.height.coerceAtLeast(1)
            Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888).also { bmp ->
                val canvas = Canvas(bmp)
                decorView.draw(canvas)
                windowRootViews().forEach { rootView ->
                    if (rootView !== decorView && rootView.isShown && rootView.width > 0 && rootView.height > 0) {
                        canvas.save()
                        val dx = ((bmp.width - rootView.width) / 2f).coerceAtLeast(0f)
                        val dy = ((bmp.height - rootView.height) / 2f).coerceAtLeast(0f)
                        canvas.translate(dx, dy)
                        rootView.draw(canvas)
                        canvas.restore()
                    }
                }
            }
        }
        val dir = File("build/reports/fifth-batch-ui-b/screenshots").apply { mkdirs() }
        val file = File(dir, fileName)
        file.outputStream().use { out ->
            assertTrue("Failed to save $fileName", bitmap.compress(Bitmap.CompressFormat.PNG, 100, out))
        }
        bitmap.recycle()
        assertTrue("Screenshot missing or empty: ${file.absolutePath}", file.exists() && file.length() > 0L)
    }

    private fun windowRootViews(): List<View> {
        val wmgClass = Class.forName("android.view.WindowManagerGlobal")
        val wmg = wmgClass.getMethod("getInstance").invoke(null)
        val viewsField = wmgClass.getDeclaredField("mViews").apply { isAccessible = true }
        @Suppress("UNCHECKED_CAST")
        return (viewsField.get(wmg) as? List<View>).orEmpty()
    }

    private fun assertWithinViewport(label: String, rect: Rect, widthPx: Float, heightPx: Float) {
        assertTrue("$label left (${rect.left}) < 0", rect.left >= -1f)
        assertTrue("$label top (${rect.top}) < 0", rect.top >= -1f)
        assertTrue("$label right (${rect.right}) > $widthPx", rect.right <= widthPx + 1f)
        assertTrue("$label bottom (${rect.bottom}) > $heightPx", rect.bottom <= heightPx + 1f)
    }

    private fun rectsOverlap(a: Rect, b: Rect): Boolean {
        val tol = 0.5f
        return a.left < b.right - tol &&
            a.right > b.left + tol &&
            a.top < b.bottom - tol &&
            a.bottom > b.top + tol
    }

    private fun defaultTypography() =
        PageLyricsTypographyPreference(LyricFontChoice.FollowDefault, LyricSizeLevel.Standard)

    private fun samplePlayerState(): PlayerUiState {
        val song = Song(
            id = SONG_ID,
            hash = "hash-apple-ui-b",
            title = SONG_TITLE,
            artist = SONG_ARTIST,
            album = "Memories...Do Not Open",
            artworkUrl = null,
            durationMs = 247_000L,
            quality = AudioQuality.SuperQuality,
            playbackAccess = PlaybackAccess.Free,
            artistRef = ArtistRef(id = "artist-1", name = SONG_ARTIST),
        )
        val entry = PlaybackQueueEntry(
            occurrenceId = PlaybackQueueEntryId("occ-apple-ui-b"),
            song = song,
            source = PlaybackQueueSource.RemoteCatalog,
        )
        return PlayerUiState(
            queueEntries = listOf(entry),
            currentQueueIndex = 0,
            isPlaying = false,
            positionMs = 46_000L,
            durationMs = 247_000L,
            bufferedPositionMs = 150_000L,
            playbackMode = PlaybackMode.Sequential,
            playbackPhase = PlaybackPhase.Ready,
            playbackError = null,
            hasPrevious = true,
            hasNext = true,
            qualityInfo = null,
        )
    }

    private fun sampleLyricsState(): PlayerLyricsLoadState.Content {
        val lines = listOf(
            TimedLyricLine(text = "I've been reading books of old", startPositionMs = 10_000L),
            TimedLyricLine(text = "The legends and the myths", startPositionMs = 20_000L),
            TimedLyricLine(text = PREV_LYRIC_TEXT, startPositionMs = 30_000L),
            TimedLyricLine(text = ACTIVE_LYRIC_TEXT, startPositionMs = 42_000L),
            TimedLyricLine(text = NEXT_LYRIC_TEXT, startPositionMs = 52_000L),
            TimedLyricLine(text = "She said where'd you wanna go", startPositionMs = 64_000L),
        )
        return PlayerLyricsLoadState.Content(
            songId = SONG_ID,
            lyrics = LyricsContent.Timed(lines),
        )
    }

    private fun sampleImmersiveLines(): List<TimedLyricLine> = listOf(
        TimedLyricLine(
            text = "I've been reading books of old and stories untold",
            startPositionMs = 10_000L,
            translation = "我曾翻阅古老的传奇与未曾言说的故事",
            romanization = "aiv bin ri-ding buks ov old",
        ),
        TimedLyricLine(
            text = "The legends and the myths across the distant sky",
            startPositionMs = 20_000L,
            translation = "那些流传千古跨越天际的英雄诗篇",
            romanization = "za le-jends end za mis",
        ),
        TimedLyricLine(
            text = "Achilles and his gold, Hercules and his gifts",
            startPositionMs = 30_000L,
            translation = "阿喀琉斯的金甲，赫拉克勒斯的天赋",
            romanization = "a-ki-lis end hiz gold",
        ),
        TimedLyricLine(
            text = "Oh I want something just like this",
            startPositionMs = 42_000L,
            translation = "我想要的不过就是这样",
            romanization = "ou ai wont sam-sing jast laik dis",
        ),
        TimedLyricLine(
            text = "Doo doo doo, doo doo doo in the evening breeze",
            startPositionMs = 52_000L,
            translation = "在微凉晚风里轻轻哼唱",
            romanization = "du du du in di iv-ning briz",
        ),
        TimedLyricLine(
            text = "How much you wanna risk in a world full of mystery",
            startPositionMs = 62_000L,
            translation = "在充满未知的世界里你愿意冒险多少",
            romanization = "hau mach yu wo-na risk",
        ),
        TimedLyricLine(
            text = "I'm not looking for somebody with some superhuman gifts",
            startPositionMs = 74_000L,
            translation = "我并非寻找拥有超凡天赋之人",
            romanization = "aim not lu-king for sam-bo-di",
        ),
        TimedLyricLine(
            text = "Just something I can turn to, somebody I can kiss",
            startPositionMs = 86_000L,
            translation = "只愿有个可以依靠与相拥的身影",
            romanization = "jast sam-sing ai ken tern tu",
        ),
    )

    companion object {
        private const val SONG_ID = "song-apple-ui-b"
        private const val SONG_TITLE = "Something Just Like This"
        private const val SONG_ARTIST = "The Chainsmokers & Coldplay"
        private const val PREV_LYRIC_TEXT = "Achilles and his gold, Hercules and his gifts"
        private const val ACTIVE_LYRIC_TEXT = "Oh I want something just like this"
        private const val NEXT_LYRIC_TEXT = "Doo doo doo, doo doo doo"
    }
}
