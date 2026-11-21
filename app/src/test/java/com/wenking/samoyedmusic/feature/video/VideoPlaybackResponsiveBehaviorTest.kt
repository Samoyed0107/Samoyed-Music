package com.wenking.samoyedmusic.feature.video

import android.graphics.Insets
import android.view.View
import android.view.WindowInsets
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import com.wenking.samoyedmusic.core.common.KcpPage
import com.wenking.samoyedmusic.core.design.KugouConceptTheme
import com.wenking.samoyedmusic.core.model.RemoteCatalogEntityKind
import com.wenking.samoyedmusic.core.model.RemoteCatalogProvider
import com.wenking.samoyedmusic.core.model.RemoteCatalogRef
import com.wenking.samoyedmusic.core.model.Video
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w1280dp-h1000dp-mdpi")
class VideoPlaybackResponsiveBehaviorTest {
    @get:Rule val compose = createComposeRule()

    @Test
    fun phoneAndPortraitPadKeepWholeTimesAndUsableSliderAtLargerFontScale() {
        val width = mutableStateOf(360)
        val fontScale = mutableStateOf(1f)
        compose.setContent {
            CompositionLocalProvider(LocalDensity provides Density(1f, fontScale.value)) {
                KugouConceptTheme {
                    Box(Modifier.width(width.value.dp).height(320.dp)) {
                        KcpPage {
                            VideoPlaybackFramePresentation(
                                positionMs = 14_000L,
                                durationMs = 137_000L,
                                phase = VideoPlaybackPhase.Paused,
                                userPlayIntent = false,
                                transportEnabled = true,
                                aspectRatio = 16f / 9f,
                                showTransport = true,
                                onPlay = {}, onPause = {}, onSeek = {}, onFullscreen = {},
                                surface = { Box(it) },
                                modifier = Modifier.fillMaxSize().testTag("frame"),
                            )
                        }
                    }
                }
            }
        }
        for (screenWidth in listOf(360, 393, 430, 600, 800)) {
            for (scale in listOf(1f, 1.5f, 2f)) {
                compose.runOnIdle { width.value = screenWidth; fontScale.value = scale }
                for (time in listOf("0:14", "2:17")) {
                    val layouts = mutableListOf<TextLayoutResult>()
                    compose.onNodeWithText(time, useUnmergedTree = true)
                        .performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(layouts) }
                    assertEquals("$screenWidth dp / $scale / $time", 1, layouts.single().lineCount)
                    val layout = layouts.single()
                    assertFalse("Time height clipped at $screenWidth dp / $scale", layout.didOverflowHeight)
                    assertFalse(layout.isLineEllipsized(0))
                    // Text's integer pixel size may round down its fractional advance.
                    assertTrue("Time $time clipped at $screenWidth dp / $scale", layout.getLineRight(0) - layout.getLineLeft(0) <= layout.size.width + 1f)
                    assertEquals(time.length, layout.getLineEnd(0))
                }
                val frame = compose.onNodeWithTag("frame").fetchSemanticsNode().boundsInRoot
                val slider = compose.onNodeWithContentDescription("视频播放进度").fetchSemanticsNode().boundsInRoot
                assertTrue("Slider too narrow at $screenWidth dp / $scale: $slider", slider.width >= 80f)
                for (label in listOf("播放视频", "进入全屏", "视频播放进度")) {
                    val control = compose.onNodeWithContentDescription(label).fetchSemanticsNode().boundsInRoot
                    assertTrue("$label outside frame at $screenWidth dp / $scale", control.left >= frame.left && control.top >= frame.top && control.right <= frame.right && control.bottom <= frame.bottom)
                }
            }
        }
    }

    @Test
    fun fitSurfaceKeepsSourceRatioWithoutClippingInPortraitAndLandscape() {
        val width = mutableStateOf(360)
        val height = mutableStateOf(800)
        val ratio = mutableStateOf(16f / 9f)
        compose.setContent {
            Box(Modifier.width(width.value.dp).height(height.value.dp).testTag("viewport")) {
                VideoPlaybackAspectSurface(ratio.value, Modifier.fillMaxSize()) {
                    Box(it.testTag("surface"))
                }
            }
        }
        for ((w, h, aspect) in listOf(Triple(360, 800, 16f / 9f), Triple(800, 360, 16f / 9f), Triple(800, 360, 9f / 16f), Triple(600, 960, 4f / 3f))) {
            compose.runOnIdle { width.value = w; height.value = h; ratio.value = aspect }
            val viewport = compose.onNodeWithTag("viewport").fetchSemanticsNode().boundsInRoot
            val surface = compose.onNodeWithTag("surface").fetchSemanticsNode().boundsInRoot
            assertEquals(aspect, surface.width / surface.height, 0.015f)
            assertTrue(surface.left >= viewport.left && surface.top >= viewport.top && surface.right <= viewport.right && surface.bottom <= viewport.bottom)
            assertEquals(viewport.center.x, surface.center.x, 1f)
            assertEquals(viewport.center.y, surface.center.y, 1f)
        }
    }

    @Test
    fun metadataActionsStayReachableOnPhoneAndPortraitPadWithLargeFonts() {
        val width = mutableStateOf(360)
        val scale = mutableStateOf(1f)
        val video = Video(RemoteCatalogRef(RemoteCatalogProvider.Kugou, RemoteCatalogEntityKind.Video, "123"), "A long MV title", 137_000L)
        compose.setContent {
            CompositionLocalProvider(LocalDensity provides Density(1f, scale.value)) {
                KugouConceptTheme {
                    Box(Modifier.width(width.value.dp).height(420.dp)) {
                        KcpPage {
                            RemoteVideoMetadataActions(video, false, {}, downloadLabel = "下载", downloadEnabled = true,
                                onDownload = {}, onShare = {}, modifier = Modifier.testTag("metadata"))
                        }
                    }
                }
            }
        }
        for (w in listOf(360, 393, 430, 600, 800)) {
            for (fontScale in listOf(1f, 1.5f, 2f)) {
                compose.runOnIdle { width.value = w; scale.value = fontScale }
                val bounds = compose.onNodeWithTag("metadata").fetchSemanticsNode().boundsInRoot
                for (label in listOf("收藏视频", "下载视频", "分享视频")) {
                    val action = compose.onNodeWithContentDescription(label).fetchSemanticsNode().boundsInRoot
                    assertTrue("$label clipped at $w dp / $fontScale: $action within $bounds", action.width >= 44f && action.left >= bounds.left && action.right <= bounds.right && action.top >= bounds.top && action.bottom <= bounds.bottom)
                }
                for (text in listOf("收藏", "下载", "分享")) {
                    val layouts = mutableListOf<TextLayoutResult>()
                    compose.onNodeWithText(text, useUnmergedTree = true).performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(layouts) }
                    assertEquals("$text wrapped at $w dp / $fontScale", 1, layouts.single().lineCount)
                    assertFalse(layouts.single().didOverflowHeight)
                }
            }
        }
    }

    @Test
    fun fullscreenInsetsProtectChromeWithoutShrinkingVideoViewport() {
        lateinit var view: View
        compose.setContent {
            view = LocalView.current
            KugouConceptTheme {
                Box(Modifier.width(800.dp).height(360.dp).testTag("viewport")) {
                    VideoPlaybackFullscreenPresentation(
                        title = "MV", subtitle = null, positionMs = 14_000L, durationMs = 137_000L,
                        phase = VideoPlaybackPhase.Paused, userPlayIntent = false, transportEnabled = true,
                        aspectRatio = 16f / 9f, showTransport = true,
                        onBack = {}, onPlay = {}, onPause = {}, onSeek = {},
                        surface = { Box(it.testTag("surface")) },
                    )
                }
            }
        }
        compose.runOnIdle {
            view.dispatchApplyWindowInsets(WindowInsets.Builder()
                .setInsets(WindowInsets.Type.statusBars(), Insets.of(0, 24, 0, 0))
                .setInsets(WindowInsets.Type.navigationBars(), Insets.of(0, 0, 0, 30))
                .setInsets(WindowInsets.Type.displayCutout(), Insets.of(32, 0, 0, 0))
                .build())
        }
        val viewport = compose.onNodeWithTag("viewport").fetchSemanticsNode().boundsInRoot
        val surface = compose.onNodeWithTag("surface", useUnmergedTree = true).fetchSemanticsNode().boundsInRoot
        val back = compose.onNodeWithContentDescription("退出全屏").fetchSemanticsNode().boundsInRoot
        val timeline = compose.onNodeWithContentDescription("视频播放进度").fetchSemanticsNode().boundsInRoot
        assertEquals(viewport.height, surface.height, 1f)
        assertEquals(viewport.center, surface.center)
        assertTrue(back.left >= viewport.left + 32f && back.top >= viewport.top + 24f)
        assertTrue(timeline.bottom <= viewport.bottom - 30f)
    }
}
