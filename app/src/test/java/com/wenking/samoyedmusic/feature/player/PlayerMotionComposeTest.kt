package com.wenking.samoyedmusic.feature.player

import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.background
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.dp
import androidx.navigation.NavHostController
import androidx.navigation.compose.*
import com.wenking.samoyedmusic.core.model.FakeMusicData
import com.wenking.samoyedmusic.feature.metadata.metadataArtworkIdentity
import com.wenking.samoyedmusic.feature.player.apple.AppleArtworkCover
import com.wenking.samoyedmusic.feature.player.motion.*
import com.wenking.samoyedmusic.feature.player.phone.apple.PhoneAppleArtworkCover
import com.wenking.samoyedmusic.feature.player.phone.nativeui.PhoneNativeArtwork
import com.wenking.samoyedmusic.playback.FakePlayerController
import coil3.ColorImage
import coil3.ImageLoader
import coil3.SingletonImageLoader
import coil3.annotation.DelicateCoilApi
import coil3.decode.DataSource
import coil3.intercept.Interceptor
import coil3.request.ImageResult
import coil3.request.SuccessResult
import kotlinx.coroutines.CompletableDeferred
import java.util.concurrent.atomic.AtomicInteger
import org.junit.After
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@OptIn(DelicateCoilApi::class)
class PlayerMotionComposeTest {
    @get:Rule val compose = createComposeRule()
    private lateinit var motion: PlayerMotion
    private lateinit var nav: NavHostController
    private lateinit var view: android.view.View
    private val variant = mutableIntStateOf(0)
    private val scrollChild = mutableStateOf(false)
    private val seeks = mutableListOf<Long>()
    private val player = FakePlayerController(queue = FakeMusicData.songs)
    private var originalLoader: ImageLoader? = null
    private var testLoader: ImageLoader? = null
    private val pendingCover = CompletableDeferred<Unit>()
    private var capturedSourcePixel: Int? = null

    @After fun restoreImages() {
        pendingCover.complete(Unit)
        originalLoader?.let { SingletonImageLoader.setUnsafe(it) }
        testLoader?.shutdown()
    }

    private fun content() {
        compose.mainClock.autoAdvance = false
        compose.setContent {
            view = LocalView.current
            nav = rememberNavController()
            val entry by nav.currentBackStackEntryAsState()
            val full = entry?.destination?.route == "full"
            motion = rememberPlayerMotion(full, false, !full)
            val state = player.state
            val song = requireNotNull(state.currentPresentation)
            Box(Modifier.size(390.dp, 740.dp)) {
                PlayerMotionScene(motion, full, false) {
                    FloatingMiniPlayerLayout(
                        visible = !full,
                        videoMotion = false,
                        edgeToEdge = full,
                        commentsAboveMini = false,
                        scrollBehind = true,
                        mini = {
                            CanonicalMiniPlayer(state, {
                                motion.open()
                                capturedSourcePixel = motion.backgroundImage?.toPixelMap()?.get(4, 4)?.toArgb()
                                nav.navigate("full") { launchSingleTop = true }
                            }, {}, {}, {}, {}, {}, Modifier.testTag("mini"))
                        },
                    ) { _, _ ->
                        NavHost(nav, "library", enterTransition = { EnterTransition.None },
                            exitTransition = { ExitTransition.None }) {
                            composable("library") {
                                Box(Modifier.fillMaxSize().background(Color(0xFFCA3456)))
                            }
                            composable("full") {
                                PlayerMotionDestination {
                                    Box(Modifier.fillMaxSize().background(Color(0xFF123456))
                                        .broadPlayerDismissGesture { nav.popBackStack() }.testTag("full")) {
                                        Box(Modifier.align(Alignment.Center)) {
                                            when (variant.intValue) {
                                                0 -> StandardPlayerArtwork(song, 200.dp)
                                                1 -> PhoneNativeArtwork(song, 210.dp)
                                                2 -> AppleArtworkCover(song, 220.dp)
                                                else -> PhoneAppleArtworkCover(song, size = 230.dp)
                                            }
                                        }
                                        StandardPlayerProgress(state, { seeks += it },
                                            Modifier.align(Alignment.BottomCenter).padding(bottom = 40.dp))
                                        if (scrollChild.value) {
                                            Column(Modifier.align(Alignment.TopStart).width(150.dp).height(300.dp)
                                                .testTag("lyrics-child").verticalScroll(rememberScrollState())) {
                                                Spacer(Modifier.height(2000.dp))
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
                PlayerMorphOverlay(motion, full, metadataArtworkIdentity(song.artworkSeed, song.artworkUrl), variant.intValue >= 2)
            }
        }
        compose.waitForIdle()
        renderFrame()
    }

    private fun renderFrame(point: Offset = Offset(4f, 4f)) = compose.runOnIdle {
        // Robolectric measures without scheduling an Android draw when the test clock is paused.
        val bitmap = android.graphics.Bitmap.createBitmap(view.width, view.height, android.graphics.Bitmap.Config.ARGB_8888)
        try {
            view.draw(android.graphics.Canvas(bitmap))
            bitmap.getPixel(point.x.toInt(), point.y.toInt())
        } finally { bitmap.recycle() }
    }

    private fun open() {
        compose.onNode(hasContentDescription("正在播放", substring = true)).performClick()
        compose.mainClock.advanceTimeBy(48)
        compose.waitForIdle()
        renderFrame()
    }

    @Test fun actualMiniAndFourArtworkOwnersMeasureAndFastBackRemovesOverlay() {
        content()
        repeat(4) { style ->
            compose.runOnIdle { variant.intValue = style }
            open()
            compose.runOnIdle {
                assertTrue(motion.state.ready)
                assertTrue(motion.fullFrameReady)
                assertNotNull(motion.state.miniArtwork)
                assertEquals(200f + style * 10f, motion.state.fullArtwork!!.width / compose.density.density, 1f)
                assertEquals("full", nav.currentDestination?.route)
                nav.popBackStack()
                assertEquals("library", nav.currentDestination?.route)
            }
            compose.mainClock.advanceTimeBy(500)
            compose.waitForIdle()
            compose.runOnIdle {
                assertFalse(motion.state.active)
                assertEquals(0f, motion.state.progress, 0f)
            }
            compose.onNodeWithTag("mini").assertExists()
        }
    }

    @Test fun dismissCancelReboundsAndHorizontalSeekKeepsItsSingleReleaseCommit() {
        content()
        open()
        compose.mainClock.advanceTimeBy(500)
        compose.waitForIdle()
        compose.onNodeWithTag("full").performTouchInput {
            down(Offset(width * .9f, height * .18f))
            moveBy(Offset(0f, height * .24f))
        }
        compose.runOnIdle {
            assertTrue(motion.state.dragging)
            assertTrue(motion.state.progress < 1f)
            assertEquals("full", nav.currentDestination?.route)
        }
        compose.onNodeWithTag("full").performTouchInput { cancel() }
        compose.mainClock.advanceTimeBy(500)
        compose.waitForIdle()
        compose.runOnIdle {
            assertFalse(motion.state.active)
            assertEquals(1f, motion.state.progress, 0f)
            assertEquals("full", nav.currentDestination?.route)
        }
        compose.onNode(SemanticsMatcher.keyIsDefined(SemanticsProperties.ProgressBarRangeInfo)).performTouchInput {
            down(Offset(width * .2f, centerY))
            moveTo(Offset(width * .7f, centerY))
        }
        compose.runOnIdle { assertTrue(seeks.isEmpty()); assertFalse(motion.state.dragging) }
        compose.onNode(SemanticsMatcher.keyIsDefined(SemanticsProperties.ProgressBarRangeInfo)).performTouchInput { up() }
        compose.runOnIdle { assertEquals(1, seeks.size); assertEquals("full", nav.currentDestination?.route) }
    }

    @Test fun cancellationPastDismissThresholdKeepsTheFullRoute() = cancelBeyondThreshold(false)

    @Test fun scrollChildBoundaryCancellationReboundsWithoutPopping() = cancelBeyondThreshold(true)

    @Test fun sourcePixelsRemainVisibleAfterNavigationDisposesTheOriginalScene() {
        content()
        assertEquals(0xFFCA3456.toInt(), renderFrame())
        open()
        assertEquals("Frame copy before Navigation", 0xFFCA3456.toInt(), capturedSourcePixel)
        compose.mainClock.advanceTimeBy(500)
        compose.waitForIdle()
        compose.onNodeWithTag("mini").assertDoesNotExist()
        compose.runOnIdle {
            assertEquals("Frozen background pixel", 0xFFCA3456.toInt(), motion.backgroundImage!!.toPixelMap()[4, 4].toArgb())
        }
        compose.mainClock.autoAdvance = true
        compose.runOnIdle {
            motion.state.startDrag()
            motion.state.dragBy(requireNotNull(motion.state.window).height * .6f)
        }
        compose.mainClock.advanceTimeBy(48)
        compose.waitForIdle()
        assertEquals("active=${motion.state.active} dragging=${motion.state.dragging} window=${motion.state.window} shell=${motion.state.containerBounds}",
            0xFFCA3456.toInt(), renderFrame())
    }

    @Test fun systemBackSnapshotsTheFullEntryBeforeNavigationDisposesIt() {
        content()
        open()
        compose.mainClock.advanceTimeBy(500)
        compose.waitForIdle()
        renderFrame()
        compose.runOnIdle {
            nav.popBackStack()
            assertEquals("library", nav.currentDestination?.route)
            assertNotNull("Full lifecycle captures before disposal", motion.fullImage)
            assertEquals(0xFF123456.toInt(), motion.fullImage!!.toPixelMap()[4, 4].toArgb())
        }
        compose.mainClock.advanceTimeBy(48)
        compose.waitForIdle()
        compose.runOnIdle {
            assertEquals(0xFF123456.toInt(), motion.fullImage!!.toPixelMap()[4, 4].toArgb())
        }
    }

    @Test fun loadedMiniCoverRemainsVisibleWhileLargerTargetImageIsPending() {
        val context = RuntimeEnvironment.getApplication()
        originalLoader = SingletonImageLoader.get(context)
        val requests = AtomicInteger()
        val imageColor = 0xFFFF00FF.toInt()
        testLoader = ImageLoader.Builder(context).components {
            add(object : Interceptor {
                override suspend fun intercept(chain: Interceptor.Chain): ImageResult {
                    if (requests.incrementAndGet() > 1) pendingCover.await()
                    return SuccessResult(ColorImage(imageColor, 100, 100), chain.request, DataSource.MEMORY)
                }
            })
        }.build()
        SingletonImageLoader.setUnsafe(requireNotNull(testLoader))
        player.playQueue(listOf(FakeMusicData.songs.first().copy(artworkUrl = "https://example.test/motion.jpg")), 0)
        content()
        compose.waitUntil(5_000) {
            val art = requireNotNull(motion.state.miniArtwork)
            renderFrame(art.center - requireNotNull(motion.state.window).topLeft) == imageColor
        }
        open()
        compose.runOnIdle { motion.state.advance(motion.state.epoch, .4f) }
        val art = requireNotNull(motion.state.artworkBounds)
        assertEquals(imageColor, renderFrame(art.center - requireNotNull(motion.state.window).topLeft))
        assertFalse(pendingCover.isCompleted)
    }

    private fun cancelBeyondThreshold(nested: Boolean) {
        scrollChild.value = nested
        content()
        open()
        compose.mainClock.advanceTimeBy(500)
        compose.waitForIdle()
        val node = compose.onNodeWithTag(if (nested) "lyrics-child" else "full")
        node.performTouchInput {
            down(Offset(width * .9f, height * .12f))
            moveBy(Offset(0f, 500.dp.toPx()))
        }
        compose.runOnIdle { assertTrue(motion.state.progress < .5f) }
        node.performTouchInput { cancel() }
        compose.mainClock.advanceTimeBy(500)
        compose.waitForIdle()
        compose.runOnIdle {
            assertEquals("full", nav.currentDestination?.route)
            assertFalse(motion.state.active)
            assertEquals(1f, motion.state.progress, 0f)
        }
    }
}
