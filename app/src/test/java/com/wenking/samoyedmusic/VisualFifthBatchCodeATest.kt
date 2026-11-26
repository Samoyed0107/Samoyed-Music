package com.wenking.samoyedmusic

import android.graphics.Bitmap
import android.graphics.Canvas
import androidx.activity.ComponentActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.assertHasClickAction
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import com.wenking.samoyedmusic.core.design.KcpRaisedBackButton
import com.wenking.samoyedmusic.core.design.KugouConceptTheme
import com.wenking.samoyedmusic.core.model.AudioQuality
import com.wenking.samoyedmusic.core.model.PlaybackAccess
import com.wenking.samoyedmusic.core.model.Song
import com.wenking.samoyedmusic.feature.account.write.AccountFavoriteMembership
import com.wenking.samoyedmusic.feature.player.AnchoredLyricRow
import com.wenking.samoyedmusic.feature.player.CanonicalMiniPlayer
import com.wenking.samoyedmusic.feature.player.phone.apple.PhoneAppleTopBar
import com.wenking.samoyedmusic.feature.player.phone.apple.PhoneAppleTrackInfoRow
import com.wenking.samoyedmusic.feature.songaction.SongOverflowAnchor
import com.wenking.samoyedmusic.playback.FakePlayerController
import com.wenking.samoyedmusic.playback.PlaybackMode
import java.io.File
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
class VisualFifthBatchCodeATest {
    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    @Test
    @Config(qualifiers = "w393dp-h852dp")
    fun phoneNormal() = verifyParts("phone_393_f10", 1f)

    @Test
    @Config(qualifiers = "w360dp-h740dp")
    fun phoneLargeText() = verifyParts("phone_360_f15", 1.5f)

    @Test
    @Config(qualifiers = "sw800dp-w800dp-h1180dp-port")
    fun padPortrait() = verifyParts("pad_800_portrait", 1f)

    @Test
    @Config(qualifiers = "sw800dp-w1180dp-h800dp-land")
    fun padLandscape() = verifyParts("pad_1180_landscape", 1f)

    private fun verifyParts(name: String, fontScale: Float) {
        val song = Song("sample", null, "Someone You Loved (Acoustic)", "Example Artist",
            null, null, 196_000L, AudioQuality.Standard, PlaybackAccess.Free)
        val state = FakePlayerController(queue = listOf(song), initialQueueIndex = 0,
            initialPositionMs = 42_000L, initiallyPlaying = true).state
        val mode = mutableStateOf(PlaybackMode.Sequential)
        val candidate = mutableStateOf(true)
        var pageBack = 0
        var appleBack = 0
        var menuAnchor: SongOverflowAnchor? = null
        var favorite: Song? = null
        var nativeSeek = 0
        var appleSeek = 0
        var repeat = 0
        compose.setContent {
            val density = LocalDensity.current.density
            CompositionLocalProvider(LocalDensity provides Density(density, fontScale)) {
                KugouConceptTheme {
                    Column(
                        Modifier.fillMaxSize().background(Color(0xFFEDF5FC)).padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        KcpRaisedBackButton(onClick = { pageBack++ }, contentDescription = "返回列表")
                        AnchoredLyricRow(candidate.value, 46_000L, { nativeSeek++ }, Color(0xFF0088C9)) {
                            Text("Native timed lyrics")
                        }
                        Column(Modifier.fillMaxWidth().background(Color(0xFF5A3026)).padding(12.dp)) {
                            PhoneAppleTopBar(onBack = { appleBack++ }, onMore = { menuAnchor = it })
                            PhoneAppleTrackInfoRow(
                                song = state.currentPresentation,
                                canonicalSong = song,
                                favoriteMembership = AccountFavoriteMembership.NotFavorite,
                                favEnabled = true,
                                onFavorite = { favorite = it },
                                onArtistClick = {},
                            )
                            AnchoredLyricRow(candidate.value, 63_000L, { appleSeek++ }, Color(0xFFFFD54F), appleGlass = true) {
                                Text("Apple timed lyrics", color = Color.White)
                            }
                        }
                        CanonicalMiniPlayer(
                            state = state.copy(playbackMode = mode.value),
                            onOpenFullPlayer = {},
                            onPlayPause = {},
                            onPrevious = {},
                            onNext = {},
                            onRepeat = {
                                repeat++
                                val modes = PlaybackMode.entries
                                mode.value = modes[(mode.value.ordinal + 1) % modes.size]
                            },
                            onQueue = {},
                        )
                    }
                }
            }
        }
        val nativeLyrics = compose.onNodeWithText("Native timed lyrics")
        val appleLyrics = compose.onNodeWithText("Apple timed lyrics")
        val nativeBounds = nativeLyrics.fetchSemanticsNode().boundsInRoot
        val appleBounds = appleLyrics.fetchSemanticsNode().boundsInRoot
        compose.runOnIdle { candidate.value = false }
        assertEquals(nativeBounds, nativeLyrics.fetchSemanticsNode().boundsInRoot)
        assertEquals(appleBounds, appleLyrics.fetchSemanticsNode().boundsInRoot)
        compose.runOnIdle { candidate.value = true }
        val back = compose.onNodeWithContentDescription("返回列表").assertIsDisplayed().assertHasClickAction()
        assertEquals(with(compose.density) { 48.dp.toPx() }, back.fetchSemanticsNode().boundsInRoot.width, 1f)
        val modeButton = compose.onNodeWithContentDescription("切换播放模式").assertIsDisplayed()
        val modeBounds = modeButton.fetchSemanticsNode().boundsInRoot
        val signatures = mutableSetOf<Int>()
        PlaybackMode.entries.forEach { playbackMode ->
            assertEquals(playbackMode, mode.value)
            val bitmap = compose.runOnIdle {
                val view = compose.activity.window.decorView
                Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888).also { view.draw(Canvas(it)) }
            }
            val crop = Bitmap.createBitmap(bitmap, modeBounds.left.toInt(), modeBounds.top.toInt(),
                modeBounds.width.toInt(), modeBounds.height.toInt())
            val pixels = IntArray(crop.width * crop.height)
            crop.getPixels(pixels, 0, crop.width, 0, 0, crop.width, crop.height)
            signatures += pixels.contentHashCode()
            val dir = File("build/reports/fifth-batch-code-a/screenshots").apply { mkdirs() }
            File(dir, "${name}_${playbackMode.name}.png").outputStream().use {
                assertTrue(bitmap.compress(Bitmap.CompressFormat.PNG, 100, it))
            }
            crop.recycle()
            bitmap.recycle()
            modeButton.performClick()
        }
        assertEquals(3, signatures.size)
        back.performClick()
        compose.onNodeWithContentDescription("返回").assertIsDisplayed().performClick()
        compose.onNodeWithContentDescription("更多操作").assertIsDisplayed().performClick()
        compose.onNodeWithContentDescription("收藏").assertIsDisplayed().performClick()
        compose.onNodeWithText("0:46").assertIsDisplayed()
        compose.onNodeWithText("1:03").assertIsDisplayed()
        compose.onNodeWithContentDescription("从 0:46 播放").assertIsDisplayed().performClick()
        compose.onNodeWithContentDescription("从 1:03 播放").assertIsDisplayed().performClick()
        compose.runOnIdle {
            assertEquals(1, pageBack)
            assertEquals(1, appleBack)
            assertNotNull(menuAnchor)
            assertEquals(song, favorite)
            assertEquals(1, nativeSeek)
            assertEquals(1, appleSeek)
            assertEquals(3, repeat)
        }
    }
}
