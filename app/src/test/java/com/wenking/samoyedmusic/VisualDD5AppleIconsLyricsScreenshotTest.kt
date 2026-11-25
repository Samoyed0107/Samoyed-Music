package com.wenking.samoyedmusic

import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color as AndroidColor
import android.graphics.Paint
import android.graphics.Rect as AndroidRect
import android.view.View
import androidx.activity.ComponentActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.wenking.samoyedmusic.core.design.KugouConceptTheme
import com.wenking.samoyedmusic.core.model.AudioQuality
import com.wenking.samoyedmusic.core.model.PlaybackAccess
import com.wenking.samoyedmusic.core.model.Song
import com.wenking.samoyedmusic.feature.account.write.AccountFavoriteMembership
import com.wenking.samoyedmusic.feature.player.LyricsContent
import com.wenking.samoyedmusic.feature.player.LyricsDisplayCapabilities
import com.wenking.samoyedmusic.feature.player.LyricsDisplayMode
import com.wenking.samoyedmusic.feature.player.PlayerLyricsLoadState
import com.wenking.samoyedmusic.feature.player.TimedLyricLine
import com.wenking.samoyedmusic.feature.player.apple.AppleBottomActionsRow
import com.wenking.samoyedmusic.feature.player.apple.AppleImmersiveLyricsView
import com.wenking.samoyedmusic.feature.player.apple.ApplePalette
import com.wenking.samoyedmusic.feature.player.apple.AppleTrackInfoRow
import com.wenking.samoyedmusic.feature.player.phone.apple.PhoneAppleAmbientBackground
import com.wenking.samoyedmusic.feature.player.phone.apple.PhoneAppleArtworkCover
import com.wenking.samoyedmusic.feature.player.phone.apple.PhoneAppleBottomActionsRow
import com.wenking.samoyedmusic.feature.player.phone.apple.PhoneAppleImmersivePresentation
import com.wenking.samoyedmusic.feature.player.phone.apple.PhoneAppleStandardPresentation
import com.wenking.samoyedmusic.feature.player.phone.apple.PhoneAppleTrackInfoRow
import com.wenking.samoyedmusic.feature.settings.LyricFontChoice
import com.wenking.samoyedmusic.feature.settings.LyricSizeLevel
import com.wenking.samoyedmusic.feature.settings.PageLyricsTypographyPreference
import com.wenking.samoyedmusic.playback.PlaybackMode
import com.wenking.samoyedmusic.playback.PlaybackPhase
import com.wenking.samoyedmusic.playback.PlaybackQueueEntry
import com.wenking.samoyedmusic.playback.PlaybackQueueEntryId
import com.wenking.samoyedmusic.playback.PlaybackQueueSource
import com.wenking.samoyedmusic.playback.PlayerUiState
import java.io.File
import kotlin.math.roundToInt
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w393dp-h852dp")
class VisualDD5AppleIconsLyricsScreenshotTest {
    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    @Test
    @Config(qualifiers = "w360dp-h800dp")
    fun d5Apple_phone360dp_immersiveLyrics_fontScale1_0() {
        runPhoneImmersiveCase(
            widthDp = 360,
            heightDp = 800,
            fontScale = 1.0f,
            fileName = "d5_apple_phone_360dp_1_0.png",
        )
    }

    @Test
    @Config(qualifiers = "w393dp-h852dp")
    fun d5Apple_phone393dp_immersiveLyrics_fontScale1_0() {
        runPhoneImmersiveCase(
            widthDp = 393,
            heightDp = 852,
            fontScale = 1.0f,
            fileName = "d5_apple_phone_393dp_1_0.png",
        )
    }

    @Test
    @Config(qualifiers = "w393dp-h852dp")
    fun d5Apple_phone393dp_immersiveLyrics_fontScale1_3() {
        runPhoneImmersiveCase(
            widthDp = 393,
            heightDp = 852,
            fontScale = 1.3f,
            fileName = "d5_apple_phone_393dp_1_3.png",
        )
    }

    @Test
    @Config(qualifiers = "w393dp-h852dp")
    fun d5Apple_phone393dp_immersiveLyrics_fontScale1_6() {
        runPhoneImmersiveCase(
            widthDp = 393,
            heightDp = 852,
            fontScale = 1.6f,
            fileName = "d5_apple_phone_393dp_1_6.png",
        )
    }

    @Test
    @Config(qualifiers = "w430dp-h932dp")
    fun d5Apple_phone430dp_standard_fontScale1_0() {
        var playerState by mutableStateOf(samplePlayerState(PlaybackMode.Sequential))
        var membership by mutableStateOf(AccountFavoriteMembership.NotFavorite)
        var favoriteClicks = 0
        var repeatClicks = 0
        val lyricsState = sampleLyricsState()
        val typography = PageLyricsTypographyPreference(LyricFontChoice.FollowDefault, LyricSizeLevel.Standard)

        setAppleHost(widthDp = 430, heightDp = 932, fontScale = 1.0f) {
            PhoneAppleStandardPresentation(
                playerState = playerState,
                palette = ApplePalette.Default,
                lyricsState = lyricsState,
                favoriteMembership = { membership },
                isFavoriteActionEnabled = { true },
                onFavorite = {
                    favoriteClicks++
                    membership = if (membership == AccountFavoriteMembership.Favorite) {
                        AccountFavoriteMembership.NotFavorite
                    } else {
                        AccountFavoriteMembership.Favorite
                    }
                },
                lyricTypography = typography,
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
                onRepeat = {
                    repeatClicks++
                    playerState = playerState.copy(
                        playbackMode = when (playerState.playbackMode) {
                            PlaybackMode.Sequential -> PlaybackMode.Shuffle
                            PlaybackMode.Shuffle -> PlaybackMode.SingleRepeat
                            PlaybackMode.SingleRepeat -> PlaybackMode.Sequential
                        },
                    )
                },
                onSeek = {},
                onQueue = {},
            )
        }

        val bitmap = captureComposeBitmap()
        saveAndMaybeCompare("D5_APPLE_ICONS_LYRICS", "d5_apple_phone_430dp_1_0.png", bitmap)
        bitmap.recycle()

        // One-tap favorite toggle without confirmation dialog.
        compose.onNodeWithContentDescription("收藏").assertIsDisplayed().performClick()
        compose.waitForIdle()
        assertEquals(1, favoriteClicks)
        compose.onNodeWithContentDescription("取消收藏").assertIsDisplayed().performClick()
        compose.waitForIdle()
        assertEquals(2, favoriteClicks)

        // Cycle PlaybackMode Sequential -> Shuffle -> SingleRepeat.
        compose.onNodeWithContentDescription("顺序播放").assertIsDisplayed().performClick()
        compose.waitForIdle()
        compose.onNodeWithContentDescription("列表随机").assertIsDisplayed().performClick()
        compose.waitForIdle()
        compose.onNodeWithContentDescription("单曲循环").assertIsDisplayed()
        assertEquals(2, repeatClicks)
    }

    @Test
    @Config(qualifiers = "w1200dp-h800dp")
    fun d5Apple_pad1200dp_controls_fontScale1_0() {
        var playerState by mutableStateOf(samplePlayerState(PlaybackMode.Shuffle))
        var membership by mutableStateOf(AccountFavoriteMembership.Favorite)
        var favoriteClicks = 0
        var repeatClicks = 0
        val lyricsState = sampleLyricsState()
        val typography = PageLyricsTypographyPreference(LyricFontChoice.FollowDefault, LyricSizeLevel.Standard)

        setAppleHost(widthDp = 1200, heightDp = 800, fontScale = 1.0f) {
            Box(modifier = Modifier.fillMaxSize()) {
                PhoneAppleAmbientBackground(palette = ApplePalette.Default, isLandscape = true)
                Row(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(horizontal = 48.dp, vertical = 40.dp),
                    horizontalArrangement = Arrangement.spacedBy(48.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(
                        modifier = Modifier
                            .weight(0.42f)
                            .fillMaxHeight(),
                        verticalArrangement = Arrangement.Center,
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        PhoneAppleArtworkCover(
                            song = playerState.currentPresentation,
                            size = 300.dp,
                            cornerRadius = 22.dp,
                        )
                        Spacer(Modifier.height(24.dp))
                        AppleTrackInfoRow(
                            title = playerState.currentPresentation?.title.orEmpty(),
                            artist = playerState.currentPresentation?.artist.orEmpty(),
                            favoriteMembership = membership,
                            isFavoriteEnabled = true,
                            onFavorite = {
                                favoriteClicks++
                                membership = if (membership == AccountFavoriteMembership.Favorite) {
                                    AccountFavoriteMembership.NotFavorite
                                } else {
                                    AccountFavoriteMembership.Favorite
                                }
                            },
                        )
                        Spacer(Modifier.height(24.dp))
                        AppleBottomActionsRow(
                            playbackMode = playerState.playbackMode,
                            onRepeat = {
                                repeatClicks++
                                playerState = playerState.copy(
                                    playbackMode = when (playerState.playbackMode) {
                                        PlaybackMode.Sequential -> PlaybackMode.Shuffle
                                        PlaybackMode.Shuffle -> PlaybackMode.SingleRepeat
                                        PlaybackMode.SingleRepeat -> PlaybackMode.Sequential
                                    },
                                )
                            },
                            commentsEnabled = true,
                            onComments = {},
                            onQueue = {},
                        )
                    }
                    AppleImmersiveLyricsView(
                        lyricsState = lyricsState,
                        playbackPositionMs = playerState.currentPositionMs,
                        playbackIsPlaying = false,
                        lyricTypography = typography,
                        onSeek = {},
                        textAlign = TextAlign.Start,
                        isLandscape = true,
                        compactPhoneViewport = false,
                        modifier = Modifier
                            .weight(0.58f)
                            .fillMaxHeight(),
                    )
                }
            }
        }

        val bitmap = captureComposeBitmap()
        saveAndMaybeCompare("D5_APPLE_ICONS_LYRICS", "d5_apple_pad_1200dp_1_0.png", bitmap)
        bitmap.recycle()

        compose.onNodeWithContentDescription("取消收藏").assertIsDisplayed().performClick()
        compose.waitForIdle()
        assertEquals(1, favoriteClicks)
        compose.onNodeWithContentDescription("添加收藏").assertIsDisplayed()

        compose.onNodeWithContentDescription("播放模式：列表随机").assertIsDisplayed().performClick()
        compose.waitForIdle()
        compose.onNodeWithContentDescription("播放模式：单曲循环").assertIsDisplayed().performClick()
        compose.waitForIdle()
        compose.onNodeWithContentDescription("播放模式：顺序播放").assertIsDisplayed()
        assertEquals(2, repeatClicks)
    }

    @Test
    @Config(qualifiers = "w430dp-h932dp")
    fun d5Apple_icons_and_lyrics_contact_sheet() {
        var mode by mutableStateOf(0)
        val playerState = samplePlayerState(PlaybackMode.Sequential)
        val song = playerState.currentSong!!
        val presentation = playerState.currentPresentation
        val lyricsState = sampleLyricsState()
        val typography = PageLyricsTypographyPreference(LyricFontChoice.FollowDefault, LyricSizeLevel.Standard)

        setAppleHost(widthDp = 430, heightDp = 932, fontScale = 1.0f) {
            when (mode) {
                0 -> Box(modifier = Modifier.fillMaxSize()) {
                    PhoneAppleAmbientBackground(palette = ApplePalette.Default, isLandscape = false)
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 24.dp, vertical = 28.dp),
                        verticalArrangement = Arrangement.spacedBy(24.dp),
                    ) {
                        Text("Phone 38dp Circle (20dp Star)", color = Color.White, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                        PhoneAppleTrackInfoRow(
                            song = presentation,
                            canonicalSong = song,
                            favoriteMembership = AccountFavoriteMembership.NotFavorite,
                            favEnabled = true,
                            onFavorite = {},
                            onArtistClick = {},
                        )
                        PhoneAppleTrackInfoRow(
                            song = presentation,
                            canonicalSong = song,
                            favoriteMembership = AccountFavoriteMembership.Favorite,
                            favEnabled = true,
                            onFavorite = {},
                            onArtistClick = {},
                        )
                        Text("Pad 44dp Circle (22dp Star)", color = Color.White, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                        AppleTrackInfoRow(
                            title = presentation?.title.orEmpty(),
                            artist = presentation?.artist.orEmpty(),
                            favoriteMembership = AccountFavoriteMembership.NotFavorite,
                            isFavoriteEnabled = true,
                            onFavorite = {},
                        )
                        AppleTrackInfoRow(
                            title = presentation?.title.orEmpty(),
                            artist = presentation?.artist.orEmpty(),
                            favoriteMembership = AccountFavoriteMembership.Favorite,
                            isFavoriteEnabled = true,
                            onFavorite = {},
                        )
                    }
                }
                1 -> Box(modifier = Modifier.fillMaxSize()) {
                    PhoneAppleAmbientBackground(palette = ApplePalette.Default, isLandscape = false)
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 24.dp, vertical = 28.dp),
                        verticalArrangement = Arrangement.spacedBy(20.dp),
                    ) {
                        Text("Phone 40dp PlaybackMode (20dp Icon)", color = Color.White, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                        PhoneAppleBottomActionsRow(PlaybackMode.Sequential, {}, true, {}, {})
                        PhoneAppleBottomActionsRow(PlaybackMode.Shuffle, {}, true, {}, {})
                        PhoneAppleBottomActionsRow(PlaybackMode.SingleRepeat, {}, true, {}, {})
                        Text("Pad 44dp PlaybackMode (24dp Icon)", color = Color.White, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                        AppleBottomActionsRow(PlaybackMode.Sequential, {}, true, {}, {})
                        AppleBottomActionsRow(PlaybackMode.Shuffle, {}, true, {}, {})
                        AppleBottomActionsRow(PlaybackMode.SingleRepeat, {}, true, {}, {})
                    }
                }
                else -> Box(modifier = Modifier.size(393.dp, 852.dp)) {
                    PhoneAppleImmersivePresentation(
                        playerState = playerState,
                        palette = ApplePalette.Default,
                        lyricsState = lyricsState,
                        lyricsDisplayCapabilities = LyricsDisplayCapabilities(translation = true, romanization = true),
                        lyricsDisplayMode = LyricsDisplayMode.TRANSLATION,
                        onToggleLyricsDisplayMode = {},
                        favoriteMembership = { AccountFavoriteMembership.Favorite },
                        isFavoriteActionEnabled = { true },
                        onFavorite = {},
                        lyricTypography = typography,
                        onBack = {},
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
                        onLyricPlay = {},
                        onQueue = {},
                    )
                }
            }
        }

        val starsBmp = captureFractionCrop(topFraction = 0.0f, bottomFraction = 0.50f)

        mode = 1
        compose.waitForIdle()
        val modesFull = captureComposeBitmap()
        val modesBmp = cropVerticalFraction(modesFull, topFraction = 0.0f, bottomFraction = 0.54f)

        if (STAGE == "AFTER") {
            val phoneSeq = compose.onNodeWithContentDescription("顺序播放").fetchSemanticsNode().boundsInRoot
            val phoneShuf = compose.onNodeWithContentDescription("列表随机").fetchSemanticsNode().boundsInRoot
            val phoneRep = compose.onNodeWithContentDescription("单曲循环").fetchSemanticsNode().boundsInRoot
            val padSeq = compose.onNodeWithContentDescription("播放模式：顺序播放").fetchSemanticsNode().boundsInRoot
            val padShuf = compose.onNodeWithContentDescription("播放模式：列表随机").fetchSemanticsNode().boundsInRoot
            val padRep = compose.onNodeWithContentDescription("播放模式：单曲循环").fetchSemanticsNode().boundsInRoot
            assertDistinctNonEmptyButtonIcons(modesFull, listOf(phoneSeq, phoneShuf, phoneRep), "Phone PlaybackMode")
            assertDistinctNonEmptyButtonIcons(modesFull, listOf(padSeq, padShuf, padRep), "Pad PlaybackMode")
        }
        modesFull.recycle()

        mode = 2
        compose.waitForIdle()
        val lyricsFull = captureComposeBitmap()
        val lyricsBmp = Bitmap.createBitmap(
            lyricsFull,
            0,
            (lyricsFull.height * 0.10f).roundToInt(),
            (393 * compose.density.density).roundToInt().coerceAtMost(lyricsFull.width),
            (lyricsFull.height * 0.62f).roundToInt().coerceAtLeast(1),
        )
        lyricsFull.recycle()

        val sheet = stackLabeledCrops(
            listOf(
                "1. Apple Star Favorite (Outline vs Filled · Phone 20dp / Pad 22dp)" to starsBmp,
                "2. Apple PlaybackMode (Sequential / Shuffle / SingleRepeat · Phone 20dp / Pad 24dp)" to modesBmp,
                "3. Phone 393dp Immersive Lyrics + Bottom-Right Stack" to lyricsBmp,
            ),
        )
        starsBmp.recycle()
        modesBmp.recycle()
        lyricsBmp.recycle()
        saveAndMaybeCompare("D5_APPLE_ICONS_LYRICS", "d5_apple_icons_lyrics_crop.png", sheet)
        sheet.recycle()
    }

    // -------------------------------------------------------------------------
    // Case runners & helpers
    // -------------------------------------------------------------------------

    private fun runPhoneImmersiveCase(
        widthDp: Int,
        heightDp: Int,
        fontScale: Float,
        fileName: String,
    ) {
        var playerState by mutableStateOf(samplePlayerState(PlaybackMode.SingleRepeat))
        var membership by mutableStateOf(AccountFavoriteMembership.NotFavorite)
        var lyricsMode by mutableStateOf(LyricsDisplayMode.TRANSLATION)
        var favoriteClicks = 0
        var repeatClicks = 0
        val lyricsState = sampleLyricsState()
        val typography = PageLyricsTypographyPreference(LyricFontChoice.FollowDefault, LyricSizeLevel.Standard)

        setAppleHost(widthDp = widthDp, heightDp = heightDp, fontScale = fontScale) {
            PhoneAppleImmersivePresentation(
                playerState = playerState,
                palette = ApplePalette.Default,
                lyricsState = lyricsState,
                lyricsDisplayCapabilities = LyricsDisplayCapabilities(translation = true, romanization = true),
                lyricsDisplayMode = lyricsMode,
                onToggleLyricsDisplayMode = { next ->
                    lyricsMode = if (lyricsMode == next) LyricsDisplayMode.ORIGINAL else next
                },
                favoriteMembership = { membership },
                isFavoriteActionEnabled = { true },
                onFavorite = {
                    favoriteClicks++
                    membership = if (membership == AccountFavoriteMembership.Favorite) {
                        AccountFavoriteMembership.NotFavorite
                    } else {
                        AccountFavoriteMembership.Favorite
                    }
                },
                lyricTypography = typography,
                onBack = {},
                onDismissPlayer = {},
                onMore = {},
                onArtistClick = {},
                commentsEnabled = true,
                onComments = {},
                onPlayPause = {},
                onPrevious = {},
                onNext = {},
                onRepeat = {
                    repeatClicks++
                    playerState = playerState.copy(
                        playbackMode = when (playerState.playbackMode) {
                            PlaybackMode.Sequential -> PlaybackMode.Shuffle
                            PlaybackMode.Shuffle -> PlaybackMode.SingleRepeat
                            PlaybackMode.SingleRepeat -> PlaybackMode.Sequential
                        },
                    )
                },
                onSeek = {},
                onLyricPlay = {},
                onQueue = {},
            )
        }

        val bitmap = captureComposeBitmap()
        saveAndMaybeCompare("D5_APPLE_ICONS_LYRICS", fileName, bitmap)
        bitmap.recycle()

        val lyricBounds = compose.onAllNodesWithText("Oh I want something just like this")[0]
            .assertIsDisplayed()
            .fetchSemanticsNode()
            .boundsInRoot
        // AnchoredLyricRow reserves 52dp gutters on each side for candidate timestamp/play overlay;
        // verify no extra permanent 56dp right-column squeeze is applied.
        val fullMinPx = ((widthDp - 148) * compose.density.density)
        assertTrue(
            "Expected immersive lyric row to use full viewport without extra 56dp column (>= $fullMinPx px), got ${lyricBounds.width}",
            lyricBounds.width >= fullMinPx,
        )

        compose.onNodeWithContentDescription("收藏").assertIsDisplayed().performClick()
        compose.waitForIdle()
        assertEquals(1, favoriteClicks)
        compose.onNodeWithContentDescription("取消收藏").assertIsDisplayed()

        compose.onNodeWithContentDescription("单曲循环").assertIsDisplayed().performClick()
        compose.waitForIdle()
        compose.onNodeWithContentDescription("顺序播放").assertIsDisplayed()
        assertEquals(1, repeatClicks)
    }

    private fun samplePlayerState(playbackMode: PlaybackMode): PlayerUiState {
        val song = Song(
            id = "song-apple-d5",
            hash = "hash-apple-d5",
            title = "Something Just Like This",
            artist = "The Chainsmokers & Coldplay",
            album = "Memories...Do Not Open",
            artworkUrl = null,
            durationMs = 247_000L,
            quality = AudioQuality.SuperQuality,
            playbackAccess = PlaybackAccess.Free,
        )
        val entry = PlaybackQueueEntry(
            occurrenceId = PlaybackQueueEntryId("occ-apple-d5"),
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
            playbackMode = playbackMode,
            playbackPhase = PlaybackPhase.Ready,
            playbackError = null,
            hasPrevious = true,
            hasNext = true,
            qualityInfo = null,
        )
    }

    private fun sampleLyricsState(): PlayerLyricsLoadState.Content {
        val lines = listOf(
            TimedLyricLine(
                text = "I've been reading books of old",
                startPositionMs = 10_000L,
                translation = "我曾翻阅古老的传奇与神话",
            ),
            TimedLyricLine(
                text = "The legends and the myths",
                startPositionMs = 20_000L,
                translation = "那些流传千古的英雄诗篇",
            ),
            TimedLyricLine(
                text = "Achilles and his gold, Hercules and his gifts",
                startPositionMs = 30_000L,
                translation = "阿喀琉斯的金甲，赫拉克勒斯的天赋",
            ),
            TimedLyricLine(
                text = "Oh I want something just like this",
                startPositionMs = 42_000L,
                translation = "我想要的不过是这些",
            ),
            TimedLyricLine(
                text = "Doo doo doo, doo doo doo",
                startPositionMs = 52_000L,
                translation = "简简单单陪伴在身边",
            ),
            TimedLyricLine(
                text = "Oh I want something just like this · 传奇与神话",
                startPositionMs = 62_000L,
                translation = "只要有你在身旁就已足够",
            ),
            TimedLyricLine(
                text = "She said where'd you wanna go, how much you wanna risk",
                startPositionMs = 74_000L,
                translation = "她问我想去向何方，愿意承担多少未知",
            ),
        )
        return PlayerLyricsLoadState.Content(
            songId = "song-apple-d5",
            lyrics = LyricsContent.Timed(lines),
        )
    }

    private fun setAppleHost(
        widthDp: Int,
        heightDp: Int,
        fontScale: Float,
        content: @Composable () -> Unit,
    ) {
        compose.setContent {
            val baseDensity = LocalDensity.current
            val baseConfig = LocalConfiguration.current
            val overriddenConfig = Configuration(baseConfig).apply {
                screenWidthDp = widthDp
                screenHeightDp = heightDp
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

    private fun assertDistinctNonEmptyButtonIcons(
        bitmap: Bitmap,
        rects: List<androidx.compose.ui.geometry.Rect>,
        groupLabel: String,
    ) {
        val signatures = rects.map { rect ->
            val left = rect.left.roundToInt().coerceIn(0, bitmap.width - 1)
            val top = rect.top.roundToInt().coerceIn(0, bitmap.height - 1)
            val right = rect.right.roundToInt().coerceIn(left + 1, bitmap.width)
            val bottom = rect.bottom.roundToInt().coerceIn(top + 1, bitmap.height)
            // Sample bright interior pixels (excluding outer circular border) to build icon shape signature.
            val inset = ((right - left) * 0.22f).roundToInt().coerceAtLeast(2)
            var brightCount = 0
            val sb = StringBuilder()
            for (y in (top + inset) until (bottom - inset) step 2) {
                for (x in (left + inset) until (right - inset) step 2) {
                    val px = bitmap.getPixel(x, y)
                    val lum = (AndroidColor.red(px) + AndroidColor.green(px) + AndroidColor.blue(px)) / 3
                    val bright = lum >= 165
                    if (bright) brightCount++
                    sb.append(if (bright) '1' else '0')
                }
            }
            assertTrue("$groupLabel icon button should have non-empty bright vector pixels ($rect)", brightCount > 0)
            sb.toString()
        }
        assertEquals(
            "$groupLabel must render 3 visually distinct mode icons (Sequential, Shuffle, SingleRepeat)",
            3,
            signatures.toSet().size,
        )
    }

    private fun captureComposeBitmap(): Bitmap {
        return compose.runOnIdle {
            val decorView = compose.activity.window.decorView
            val width = decorView.width.coerceAtLeast(1)
            val height = decorView.height.coerceAtLeast(1)
            Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888).also { bitmap ->
                val canvas = Canvas(bitmap)
                decorView.draw(canvas)
                windowRootViews().forEach { rootView ->
                    if (rootView !== decorView && rootView.isShown && rootView.width > 0 && rootView.height > 0) {
                        canvas.save()
                        val dx = ((bitmap.width - rootView.width) / 2f).coerceAtLeast(0f)
                        val dy = ((bitmap.height - rootView.height) / 2f).coerceAtLeast(0f)
                        canvas.translate(dx, dy)
                        rootView.draw(canvas)
                        canvas.restore()
                    }
                }
            }
        }
    }

    private fun captureFractionCrop(topFraction: Float, bottomFraction: Float): Bitmap {
        val full = captureComposeBitmap()
        val crop = cropVerticalFraction(full, topFraction, bottomFraction)
        full.recycle()
        return crop
    }

    private fun cropVerticalFraction(source: Bitmap, topFraction: Float, bottomFraction: Float): Bitmap {
        val startY = (source.height * topFraction).roundToInt().coerceIn(0, source.height - 1)
        val endY = (source.height * bottomFraction).roundToInt().coerceIn(startY + 1, source.height)
        return Bitmap.createBitmap(source, 0, startY, source.width, endY - startY)
    }

    private fun windowRootViews(): List<View> {
        val wmgClass = Class.forName("android.view.WindowManagerGlobal")
        val wmg = wmgClass.getMethod("getInstance").invoke(null)
        val viewsField = wmgClass.getDeclaredField("mViews").apply { isAccessible = true }
        @Suppress("UNCHECKED_CAST")
        return (viewsField.get(wmg) as? List<View>).orEmpty()
    }

    private fun saveAndMaybeCompare(phaseFolder: String, fileName: String, bitmap: Bitmap) {
        val dir = File(HANDOFF_ROOT, "$phaseFolder/$STAGE")
        dir.mkdirs()
        val outFile = File(dir, fileName)
        outFile.outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
        assertTrue("Screenshot missing or empty: ${outFile.absolutePath}", outFile.exists() && outFile.length() > 0L)

        if (STAGE == "AFTER") {
            val beforeFile = File(HANDOFF_ROOT, "$phaseFolder/BEFORE/$fileName")
            if (beforeFile.exists()) {
                val beforeBmp = BitmapFactory.decodeFile(beforeFile.absolutePath)
                if (beforeBmp != null) {
                    val cmp = sideBySide(beforeBmp, bitmap)
                    beforeBmp.recycle()
                    val cmpName = if (fileName.contains("contact_sheet") || fileName.contains("crop")) {
                        "before_vs_after_comparison.png"
                    } else {
                        "cmp_${fileName}"
                    }
                    File(dir, cmpName).outputStream().use { cmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
                    cmp.recycle()
                }
            }
        }
    }

    private fun stackLabeledCrops(items: List<Pair<String, Bitmap>>): Bitmap {
        val margin = 24
        val headerHeight = 34
        val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = AndroidColor.rgb(15, 23, 42)
            textSize = 22f
            isFakeBoldText = true
        }
        val maxTextWidth = items.maxOfOrNull { kotlin.math.ceil(textPaint.measureText(it.first)).toInt() } ?: 0
        val width = maxOf(items.maxOfOrNull { it.second.width } ?: 600, maxTextWidth) + margin * 2
        val height = items.sumOf { it.second.height + headerHeight + margin } + margin
        val out = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(out)
        canvas.drawColor(AndroidColor.rgb(244, 248, 253))
        val borderPaint = Paint().apply {
            color = AndroidColor.rgb(203, 213, 225)
            style = Paint.Style.STROKE
            strokeWidth = 2f
        }
        var y = margin
        items.forEach { (label, bmp) ->
            canvas.drawText(label, margin.toFloat(), (y + 24).toFloat(), textPaint)
            y += headerHeight
            canvas.drawBitmap(bmp, margin.toFloat(), y.toFloat(), null)
            canvas.drawRect(
                AndroidRect(margin, y, margin + bmp.width, y + bmp.height),
                borderPaint,
            )
            y += bmp.height + margin
        }
        return out
    }

    private fun sideBySide(before: Bitmap, after: Bitmap): Bitmap {
        val gap = 24
        val header = 36
        val width = before.width + after.width + gap * 3
        val height = maxOf(before.height, after.height) + header + gap * 2
        val out = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(out)
        canvas.drawColor(AndroidColor.rgb(241, 245, 249))
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = AndroidColor.rgb(15, 23, 42)
            textSize = 24f
            isFakeBoldText = true
        }
        canvas.drawText("BEFORE", gap.toFloat(), gap + 24f, paint)
        canvas.drawText("AFTER", (gap * 2 + before.width).toFloat(), gap + 24f, paint)
        canvas.drawBitmap(before, gap.toFloat(), (gap + header).toFloat(), null)
        canvas.drawBitmap(after, (gap * 2 + before.width).toFloat(), (gap + header).toFloat(), null)
        return out
    }

    private companion object {
        val HANDOFF_ROOT = System.getenv("SAMOYED_VISUAL_D_OUTPUT_ROOT")
            ?: "build/outputs/third-batch-visual-d"
        const val STAGE = "AFTER"
    }
}
