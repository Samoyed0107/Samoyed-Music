package com.wenking.samoyedmusic.feature.player

import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.View
import android.view.ViewGroup
import androidx.activity.ComponentActivity
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.wenking.samoyedmusic.R
import com.wenking.samoyedmusic.core.design.KugouConceptTheme
import com.wenking.samoyedmusic.core.design.SoftMaterialLevel
import com.wenking.samoyedmusic.core.design.SoftRaisedBox
import com.wenking.samoyedmusic.core.model.AudioQuality
import com.wenking.samoyedmusic.core.model.PlaybackAccess
import com.wenking.samoyedmusic.core.model.Song
import com.wenking.samoyedmusic.feature.account.write.AccountFavoriteMembership
import com.wenking.samoyedmusic.feature.player.phone.nativeui.PhoneNativeBottomActions
import com.wenking.samoyedmusic.feature.player.phone.nativeui.PhoneNativeFavoriteButton
import com.wenking.samoyedmusic.feature.player.phone.nativeui.PhoneNativeTokens
import com.wenking.samoyedmusic.feature.player.phone.nativeui.PhoneNativeTransportControls
import com.wenking.samoyedmusic.feature.settings.LyricFontChoice
import com.wenking.samoyedmusic.feature.settings.LyricSizeLevel
import com.wenking.samoyedmusic.feature.settings.PageLyricsTypographyPreference
import com.wenking.samoyedmusic.playback.PlaybackMode
import com.wenking.samoyedmusic.playback.PlaybackPhase
import com.wenking.samoyedmusic.playback.PlaybackQualityInfo
import com.wenking.samoyedmusic.playback.PlaybackQueueEntry
import com.wenking.samoyedmusic.playback.PlaybackQueueSource
import com.wenking.samoyedmusic.playback.PlayerUiState
import java.io.File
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
class NativePlayerVisualReconstructionTest {
    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    @Test
    @Config(qualifiers = "w393dp-h852dp-xxhdpi")
    fun phonePortraitStandard_393x852_capturesStage3VectorsAndSemantics() {
        val state = buildPlayerState(
            isPlaying = false,
            playbackMode = PlaybackMode.SingleRepeat,
            positionMs = 83_000L,
        )
        compose.setContent {
            KugouConceptTheme {
                Box(modifier = Modifier.size(393.dp, 852.dp)) {
                    StandardPlayerScreen(
                        playerState = state,
                        lyricsState = sampleLyrics(),
                        favoriteMembership = { AccountFavoriteMembership.Favorite },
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
                        lyricsDisplayCapabilities = LyricsDisplayCapabilities(translation = true, romanization = true),
                        lyricsDisplayMode = LyricsDisplayMode.TRANSLATION,
                        onToggleLyricsDisplayMode = {},
                    )
                }
            }
        }
        compose.waitForIdle()

        compose.onNodeWithContentDescription("返回").assertIsDisplayed()
        compose.onNodeWithContentDescription("更多").assertIsDisplayed()
        compose.onNodeWithContentDescription("取消收藏").assertIsDisplayed().assertIsSelected()
        compose.onNodeWithContentDescription("播放").assertIsDisplayed()
        compose.onNodeWithContentDescription("上一首").assertIsDisplayed()
        compose.onNodeWithContentDescription("下一首").assertIsDisplayed()
        compose.onNodeWithContentDescription("切换播放模式")
            .assertIsDisplayed()
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, PlaybackMode.SingleRepeat.displayLabel))
        compose.onNodeWithText("1", useUnmergedTree = true).assertIsDisplayed()
        compose.onNodeWithContentDescription("播放队列").assertIsDisplayed()
        compose.onNodeWithContentDescription("评论").assertIsDisplayed()

        captureBitmap(File("build/outputs/stage3-previews/native_phone_portrait_standard_393x852.png"))
    }

    @Test
    @Config(qualifiers = "w393dp-h852dp-xxhdpi")
    fun phonePortraitImmersive_393x852_capturesStage3VectorsAndSemantics() {
        val state = buildPlayerState(
            isPlaying = true,
            playbackMode = PlaybackMode.Shuffle,
            positionMs = 83_000L,
        )
        compose.mainClock.autoAdvance = false
        compose.setContent {
            KugouConceptTheme {
                Box(modifier = Modifier.size(393.dp, 852.dp)) {
                    ImmersiveLyricsScreen(
                        playerState = state,
                        lyricsState = sampleLyrics(),
                        favoriteMembership = { AccountFavoriteMembership.NotFavorite },
                        isFavoriteActionEnabled = { true },
                        onFavorite = {},
                        lyricTypography = defaultTypography(),
                        onBack = {},
                        onDismissPlayer = {},
                        onMore = {},
                        commentsEnabled = true,
                        onComments = {},
                        onPlayPause = {},
                        onPrevious = {},
                        onNext = {},
                        onRepeat = {},
                        onSeek = {},
                        onQueue = {},
                        lyricsDisplayCapabilities = LyricsDisplayCapabilities(translation = true, romanization = true),
                        lyricsDisplayMode = LyricsDisplayMode.TRANSLATION,
                        onToggleLyricsDisplayMode = {},
                    )
                }
            }
        }
        compose.mainClock.advanceTimeBy(300L)

        compose.onNodeWithContentDescription("返回").assertIsDisplayed()
        compose.onNodeWithContentDescription("更多").assertIsDisplayed()
        compose.onNodeWithContentDescription("收藏").assertIsDisplayed().assertIsNotSelected()
        compose.onNodeWithContentDescription("暂停").assertIsDisplayed()
        compose.onNodeWithContentDescription("切换播放模式")
            .assertIsDisplayed()
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, PlaybackMode.Shuffle.displayLabel))
        compose.onNodeWithContentDescription("播放队列").assertIsDisplayed()

        captureBitmap(File("build/outputs/stage3-previews/native_phone_portrait_immersive_393x852.png"))
    }

    @Test
    @Config(qualifiers = "w852dp-h393dp-land-xxhdpi")
    fun phoneLandscape_852x393_capturesStage3VectorsAndSemantics() {
        val state = buildPlayerState(
            isPlaying = true,
            playbackMode = PlaybackMode.Sequential,
            positionMs = 83_000L,
        )
        compose.mainClock.autoAdvance = false
        compose.setContent {
            KugouConceptTheme {
                Box(modifier = Modifier.size(852.dp, 393.dp)) {
                    StandardPlayerScreen(
                        playerState = state,
                        lyricsState = sampleLyrics(),
                        favoriteMembership = { AccountFavoriteMembership.Favorite },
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
                        lyricsDisplayCapabilities = LyricsDisplayCapabilities(translation = true, romanization = true),
                        lyricsDisplayMode = LyricsDisplayMode.ROMANIZATION,
                        onToggleLyricsDisplayMode = {},
                    )
                }
            }
        }
        compose.mainClock.advanceTimeBy(300L)

        compose.onNodeWithContentDescription("返回").assertIsDisplayed()
        compose.onNodeWithContentDescription("更多").assertIsDisplayed()
        compose.onNodeWithContentDescription("取消收藏").assertIsDisplayed().assertIsSelected()
        compose.onNodeWithContentDescription("上一首").assertIsDisplayed()
        compose.onNodeWithContentDescription("暂停").assertIsDisplayed()
        compose.onNodeWithContentDescription("下一首").assertIsDisplayed()
        compose.onNodeWithContentDescription("播放队列").assertIsDisplayed()

        captureBitmap(File("build/outputs/stage3-previews/native_phone_landscape_852x393.png"))
    }

    @Test
    @Config(qualifiers = "w1200dp-h800dp-land-xhdpi")
    fun padLandscapeStandard_1200x800_capturesStage3VectorsAndSemantics() {
        val state = buildPlayerState(
            isPlaying = false,
            playbackMode = PlaybackMode.SingleRepeat,
            positionMs = 83_000L,
        )
        compose.setContent {
            KugouConceptTheme {
                Box(modifier = Modifier.size(1200.dp, 800.dp)) {
                    StandardPlayerScreen(
                        playerState = state,
                        lyricsState = sampleLyrics(),
                        favoriteMembership = { AccountFavoriteMembership.Favorite },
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
                        lyricsDisplayCapabilities = LyricsDisplayCapabilities(translation = true, romanization = true),
                        lyricsDisplayMode = LyricsDisplayMode.TRANSLATION,
                        onToggleLyricsDisplayMode = {},
                    )
                }
            }
        }
        compose.waitForIdle()

        compose.onNodeWithContentDescription("返回").assertIsDisplayed()
        compose.onNodeWithContentDescription("更多").assertIsDisplayed()
        compose.onNodeWithContentDescription("播放").assertIsDisplayed()
        compose.onNodeWithContentDescription("取消收藏").assertIsDisplayed().assertIsSelected()
        compose.onNodeWithContentDescription("切换播放模式").assertIsDisplayed()
        compose.onNodeWithText("1", useUnmergedTree = true).assertIsDisplayed()
        compose.onNodeWithContentDescription("播放队列").assertIsDisplayed()

        captureBitmap(File("build/outputs/stage3-previews/native_pad_landscape_standard_1200x800.png"))
    }

    @Test
    @Config(qualifiers = "w1200dp-h800dp-land-xhdpi")
    fun padLandscapeImmersive_1200x800_capturesStage3VectorsAndSemantics() {
        val state = buildPlayerState(
            isPlaying = true,
            playbackMode = PlaybackMode.Shuffle,
            positionMs = 83_000L,
        )
        compose.mainClock.autoAdvance = false
        compose.setContent {
            KugouConceptTheme {
                Box(modifier = Modifier.size(1200.dp, 800.dp)) {
                    ImmersiveLyricsScreen(
                        playerState = state,
                        lyricsState = sampleLyrics(),
                        favoriteMembership = { AccountFavoriteMembership.NotFavorite },
                        isFavoriteActionEnabled = { true },
                        onFavorite = {},
                        lyricTypography = defaultTypography(),
                        onBack = {},
                        onDismissPlayer = {},
                        onMore = {},
                        commentsEnabled = true,
                        onComments = {},
                        onPlayPause = {},
                        onPrevious = {},
                        onNext = {},
                        onRepeat = {},
                        onSeek = {},
                        onQueue = {},
                        lyricsDisplayCapabilities = LyricsDisplayCapabilities(translation = true, romanization = true),
                        lyricsDisplayMode = LyricsDisplayMode.TRANSLATION,
                        onToggleLyricsDisplayMode = {},
                    )
                }
            }
        }
        compose.mainClock.advanceTimeBy(300L)

        compose.onNodeWithContentDescription("返回标准播放器").assertIsDisplayed()
        compose.onNodeWithContentDescription("更多").assertIsDisplayed()
        compose.onNodeWithContentDescription("暂停").assertIsDisplayed()
        compose.onNodeWithContentDescription("收藏").assertIsDisplayed().assertIsNotSelected()
        compose.onNodeWithContentDescription("切换播放模式").assertIsDisplayed()
        compose.onNodeWithContentDescription("播放队列").assertIsDisplayed()

        captureBitmap(File("build/outputs/stage3-previews/native_pad_landscape_immersive_1200x800.png"))
    }

    @Test
    @Config(qualifiers = "w768dp-h1024dp-port-xhdpi")
    fun padPortraitStandard_768x1024_capturesStage3VectorsAndSemantics() {
        val state = buildPlayerState(
            isPlaying = true,
            playbackMode = PlaybackMode.Sequential,
            positionMs = 83_000L,
        )
        compose.mainClock.autoAdvance = false
        compose.setContent {
            KugouConceptTheme {
                Box(modifier = Modifier.size(768.dp, 1024.dp)) {
                    StandardPlayerScreen(
                        playerState = state,
                        lyricsState = sampleLyrics(),
                        favoriteMembership = { AccountFavoriteMembership.Favorite },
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
                        lyricsDisplayCapabilities = LyricsDisplayCapabilities(translation = true, romanization = true),
                        lyricsDisplayMode = LyricsDisplayMode.ORIGINAL,
                        onToggleLyricsDisplayMode = {},
                    )
                }
            }
        }
        compose.mainClock.advanceTimeBy(300L)

        compose.onNodeWithContentDescription("返回").assertIsDisplayed()
        compose.onNodeWithContentDescription("更多").assertIsDisplayed()
        compose.onNodeWithContentDescription("暂停").assertIsDisplayed()
        compose.onNodeWithContentDescription("取消收藏").assertIsDisplayed().assertIsSelected()
        compose.onNodeWithContentDescription("切换播放模式").assertIsDisplayed()
        compose.onNodeWithContentDescription("播放队列").assertIsDisplayed()

        captureBitmap(File("build/outputs/stage3-previews/native_pad_portrait_standard_768x1024.png"))
    }

    @Test
    @Config(qualifiers = "w1200dp-h1020dp-xhdpi")
    fun controlsContactSheet_1200x900_capturesAll12VectorIconsAndStates() {
        val phonePlayingState = buildPlayerState(
            isPlaying = false,
            playbackMode = PlaybackMode.SingleRepeat,
            positionMs = 83_000L,
        )
        val padShuffleState = buildPlayerState(
            isPlaying = true,
            playbackMode = PlaybackMode.Shuffle,
            positionMs = 83_000L,
        )

        val entries = listOf(
            ContactSheetEntry("播放", "ic_native_play", R.drawable.ic_native_play, PhoneNativeTokens.IconForeground, SoftMaterialLevel.PlayerPrimaryCircle, 72.dp, 34.dp, false, "72 / 34dp · #172638"),
            ContactSheetEntry("暂停", "ic_native_pause", R.drawable.ic_native_pause, PhoneNativeTokens.IconForeground, SoftMaterialLevel.PlayerPrimaryCircle, 72.dp, 34.dp, false, "72 / 34dp · #172638"),
            ContactSheetEntry("上一首", "ic_native_previous", R.drawable.ic_native_previous, PhoneNativeTokens.IconForeground, SoftMaterialLevel.PlayerSecondaryCircle, 50.dp, 22.dp, false, "50 / 22dp · #172638"),
            ContactSheetEntry("下一首", "ic_native_next", R.drawable.ic_native_next, PhoneNativeTokens.IconForeground, SoftMaterialLevel.PlayerSecondaryCircle, 50.dp, 22.dp, false, "50 / 22dp · #172638"),
            ContactSheetEntry("顺序播放", "ic_native_sequential", R.drawable.ic_native_sequential, PhoneNativeTokens.IconForeground, SoftMaterialLevel.ControlCircle, 36.dp, 20.dp, false, "36 / 20dp · #172638"),
            ContactSheetEntry("单曲循环", "ic_native_single_repeat", R.drawable.ic_native_single_repeat, PhoneNativeTokens.ModeSelectedAccent, SoftMaterialLevel.ControlCircle, 36.dp, 20.dp, true, "36 / 20dp · #0095D9"),
            ContactSheetEntry("列表随机", "ic_native_shuffle", R.drawable.ic_native_shuffle, PhoneNativeTokens.ModeSelectedAccent, SoftMaterialLevel.ControlCircle, 36.dp, 20.dp, true, "36 / 20dp · #0095D9"),
            ContactSheetEntry("播放队列", "ic_native_queue", R.drawable.ic_native_queue, PhoneNativeTokens.IconForeground, SoftMaterialLevel.ControlCircle, 36.dp, 20.dp, false, "36 / 20dp · #172638"),
            ContactSheetEntry("收藏 · 未选中", "ic_native_favorite_outline", R.drawable.ic_native_favorite_outline, PhoneNativeTokens.IconForeground, SoftMaterialLevel.ControlCircle, 36.dp, 20.dp, false, "36 / 20dp · #172638"),
            ContactSheetEntry("收藏 · 已选中", "ic_native_favorite_filled", R.drawable.ic_native_favorite_filled, PhoneNativeTokens.FavoritePink, SoftMaterialLevel.ControlCircle, 36.dp, 20.dp, false, "36 / 20dp · #F23F68"),
            ContactSheetEntry("更多", "ic_native_more", R.drawable.ic_native_more, PhoneNativeTokens.IconForeground, SoftMaterialLevel.ControlCircle, 40.dp, 24.dp, false, "40 / 24dp · #172638"),
            ContactSheetEntry("收起播放器", "ic_native_back_dismiss", R.drawable.ic_native_back_dismiss, PhoneNativeTokens.IconForeground, SoftMaterialLevel.ControlCircle, 40.dp, 20.dp, false, "40 / 20dp · #172638"),
        )

        compose.setContent {
            KugouConceptTheme {
                Column(
                    modifier = Modifier
                        .size(1200.dp, 1020.dp)
                        .background(Color(0xFFEEF4FB))
                        .padding(24.dp),
                    verticalArrangement = Arrangement.spacedBy(16.dp),
                ) {
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(
                            text = "STAGE 3 · NATIVE PLAYER VECTOR RECONSTRUCTION",
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Bold,
                            color = Color(0xFF0077B6),
                        )
                        Text(
                            text = "12 Android VectorDrawables · SoftRaisedBox Shells · Phone & Pad Integration",
                            fontSize = 22.sp,
                            fontWeight = FontWeight.Bold,
                            color = PhoneNativeTokens.IconForeground,
                        )
                        Text(
                            text = "P3 -> Stage 3: Unified #172638 ink transport & queue, #F23F68 pink filled favorite, #0095D9 + #1600A8FF selected mode highlight, downward dismiss glyph.",
                            fontSize = 13.sp,
                            color = PhoneNativeTokens.TextSecondary,
                        )
                    }

                    // 4x3 Vector Contact Grid
                    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        entries.chunked(4).forEach { rowItems ->
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(12.dp),
                            ) {
                                rowItems.forEach { item ->
                                    ContactSheetCard(
                                        entry = item,
                                        modifier = Modifier.weight(1f),
                                    )
                                }
                            }
                        }
                    }

                    // Live Compose Control Strip Comparison
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(16.dp),
                    ) {
                        Surface(
                            modifier = Modifier.weight(1f),
                            shape = RoundedCornerShape(18.dp),
                            color = Color(0xCCFFFFFF),
                            border = BorderStroke(1.dp, Color(0xFFD9E6F2)),
                        ) {
                            Column(
                                modifier = Modifier.padding(16.dp),
                                verticalArrangement = Arrangement.spacedBy(10.dp),
                                horizontalAlignment = Alignment.CenterHorizontally,
                            ) {
                                Text(
                                    text = "Phone Native Controls (Play · SingleRepeat · Pink Favorite)",
                                    fontSize = 13.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    color = PhoneNativeTokens.IconForeground,
                                )
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                                ) {
                                    PhoneNativeFavoriteButton(
                                        favoriteMembership = AccountFavoriteMembership.Favorite,
                                        enabled = true,
                                        onFavorite = {},
                                    )
                                    Box(modifier = Modifier.weight(1f)) {
                                        PhoneNativeTransportControls(
                                            state = phonePlayingState,
                                            onPrevious = {},
                                            onPlayPause = {},
                                            onNext = {},
                                        )
                                    }
                                }
                                PhoneNativeBottomActions(
                                    state = phonePlayingState,
                                    commentsEnabled = true,
                                    onRepeat = {},
                                    onComments = {},
                                    onQueue = {},
                                )
                            }
                        }

                        Surface(
                            modifier = Modifier.weight(1f),
                            shape = RoundedCornerShape(18.dp),
                            color = Color(0xCCFFFFFF),
                            border = BorderStroke(1.dp, Color(0xFFD9E6F2)),
                        ) {
                            Column(
                                modifier = Modifier.padding(16.dp),
                                verticalArrangement = Arrangement.spacedBy(18.dp),
                                horizontalAlignment = Alignment.CenterHorizontally,
                            ) {
                                Text(
                                    text = "Pad Native Controls (Pause · Shuffle · Pink Favorite)",
                                    fontSize = 13.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    color = PhoneNativeTokens.IconForeground,
                                )
                                StandardPlayerControls(
                                    state = padShuffleState,
                                    favoriteMembership = AccountFavoriteMembership.Favorite,
                                    favoriteEnabled = true,
                                    onRepeat = {},
                                    onPrevious = {},
                                    onPlayPause = {},
                                    onNext = {},
                                    onFavorite = {},
                                    onQueue = {},
                                )
                            }
                        }
                    }
                }
            }
        }
        compose.waitForIdle()

        captureBitmap(File("build/outputs/stage3-previews/native_controls_contact_sheet.png"))
    }

    private data class ContactSheetEntry(
        val title: String,
        val resourceName: String,
        val resId: Int,
        val tint: Color,
        val level: SoftMaterialLevel,
        val shellSize: Dp,
        val iconSize: Dp,
        val highlightModeSurface: Boolean,
        val specLabel: String,
    )

    @Composable
    private fun ContactSheetCard(
        entry: ContactSheetEntry,
        modifier: Modifier = Modifier,
    ) {
        val interaction = remember { MutableInteractionSource() }
        Surface(
            modifier = modifier.height(172.dp),
            shape = RoundedCornerShape(16.dp),
            color = Color(0xD9FFFFFF),
            border = BorderStroke(1.dp, Color(0xFFD9E6F2)),
        ) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(horizontal = 14.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.SpaceBetween,
            ) {
                Column {
                    Text(
                        text = entry.title,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.Bold,
                        color = PhoneNativeTokens.IconForeground,
                    )
                    Text(
                        text = entry.resourceName,
                        fontSize = 11.sp,
                        color = PhoneNativeTokens.TextSecondary,
                    )
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceAround,
                ) {
                    Icon(
                        painter = painterResource(entry.resId),
                        contentDescription = null,
                        tint = entry.tint,
                        modifier = Modifier.size(28.dp),
                    )
                    SoftRaisedBox(
                        shape = CircleShape,
                        level = entry.level,
                        interactionSource = interaction,
                        translucentOverlay = true,
                        modifier = Modifier.size(entry.shellSize),
                        contentAlignment = Alignment.Center,
                    ) {
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .then(
                                    if (entry.highlightModeSurface) {
                                        Modifier.background(PhoneNativeTokens.ModeSelectedSurfaceTint, CircleShape)
                                    } else {
                                        Modifier
                                    },
                                ),
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(
                                painter = painterResource(entry.resId),
                                contentDescription = null,
                                tint = entry.tint,
                                modifier = Modifier.size(entry.iconSize),
                            )
                        }
                    }
                }

                Text(
                    text = entry.specLabel,
                    fontSize = 11.sp,
                    color = PhoneNativeTokens.TextMuted,
                )
            }
        }
    }

    private fun defaultTypography() = PageLyricsTypographyPreference(
        font = LyricFontChoice.FollowDefault,
        size = LyricSizeLevel.Standard,
    )

    private fun buildPlayerState(
        isPlaying: Boolean,
        playbackMode: PlaybackMode,
        positionMs: Long,
    ): PlayerUiState {
        val queue = sampleQueue()
        val entries = queue.map { PlaybackQueueEntry(song = it, source = PlaybackQueueSource.RemoteCatalog) }
        val activeSong = queue[1]
        return PlayerUiState(
            queueEntries = entries,
            currentQueueIndex = 1,
            isPlaying = isPlaying,
            positionMs = positionMs,
            durationMs = activeSong.durationMs ?: 240_000L,
            bufferedPositionMs = positionMs,
            playbackMode = playbackMode,
            playbackPhase = PlaybackPhase.Ready,
            playbackError = null,
            hasPrevious = true,
            hasNext = true,
            qualityInfo = PlaybackQualityInfo.forSong(activeSong),
        )
    }

    private fun sampleQueue(): List<Song> = listOf(
        Song(
            id = "stage3-song-0",
            hash = "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa",
            title = "晴空电台",
            artist = "林屿",
            album = "海风频道",
            artworkUrl = null,
            durationMs = 212_000L,
            quality = AudioQuality.HighQuality,
            playbackAccess = PlaybackAccess.Free,
        ),
        Song(
            id = "stage3-song-1",
            hash = "bbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbb",
            title = "白色海岸线",
            artist = "北纬二十二度",
            album = "蓝色时刻",
            artworkUrl = null,
            durationMs = 240_000L,
            quality = AudioQuality.SuperQuality,
            playbackAccess = PlaybackAccess.VipRequired,
        ),
        Song(
            id = "stage3-song-2",
            hash = "cccccccccccccccccccccccccccccccc",
            title = "微光信号",
            artist = "周末航线",
            album = "夜航集",
            artworkUrl = null,
            durationMs = 198_000L,
            quality = AudioQuality.HiRes,
            playbackAccess = PlaybackAccess.Free,
        ),
    )

    private fun sampleLyrics(): PlayerLyricsLoadState = PlayerLyricsLoadState.Content(
        songId = "stage3-song-1",
        lyrics = LyricsContent.Timed(
            lines = listOf(
                TimedLyricLine(
                    text = "海风吹过白色的海岸线",
                    startPositionMs = 15_000L,
                    translation = "Sea breeze sweeps past the white coastline",
                    romanization = "Hai feng chui guo bai se de hai an xian",
                    lineDurationMs = 8_000L,
                ),
                TimedLyricLine(
                    text = "微光把云层染成浅蓝色",
                    startPositionMs = 45_000L,
                    translation = "Soft light tints the clouds in pale blue",
                    romanization = "Wei guang ba yun ceng ran cheng qian lan se",
                    lineDurationMs = 10_000L,
                ),
                TimedLyricLine(
                    text = "你在耳机里唱着昨天的歌",
                    startPositionMs = 78_000L,
                    translation = "Singing yesterday's song inside my headphones",
                    romanization = "Ni zai er ji li chang zhe zuo tian de ge",
                    lineDurationMs = 12_000L,
                    words = listOf(
                        TimedLyricWord("你在", 0L, 1_800L),
                        TimedLyricWord("耳机里", 1_800L, 2_400L),
                        TimedLyricWord("唱着", 4_200L, 2_000L),
                        TimedLyricWord("昨天的歌", 6_200L, 4_000L),
                    ),
                ),
                TimedLyricLine(
                    text = "所有温柔都在这一刻停泊",
                    startPositionMs = 95_000L,
                    translation = "Every gentle moment anchors right here",
                    romanization = "Suo you wen rou dou zai zhe yi ke ting bo",
                    lineDurationMs = 10_000L,
                ),
                TimedLyricLine(
                    text = "星光落进半透明的窗格",
                    startPositionMs = 112_000L,
                    translation = "Starlight falls through translucent panes",
                    romanization = "Xing guang luo jin ban tou ming de chuang ge",
                    lineDurationMs = 10_000L,
                ),
            ),
        ),
    )

    private fun captureBitmap(targetFile: File) {
        targetFile.parentFile?.mkdirs()
        compose.runOnIdle {
            val view = requireNotNull(findComposeView(compose.activity.window.decorView))
            assertTrue("Compose view width must be positive", view.width > 0)
            assertTrue("Compose view height must be positive", view.height > 0)
            val bitmap = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
            try {
                view.draw(Canvas(bitmap))
                targetFile.outputStream().use { out ->
                    bitmap.compress(Bitmap.CompressFormat.PNG, 100, out)
                }
            } finally {
                bitmap.recycle()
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
