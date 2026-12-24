package com.wenking.samoyedmusic.core.navigation

import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.View
import androidx.activity.BackEventCompat
import androidx.activity.ComponentActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.navigation.NavHostController
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import com.wenking.samoyedmusic.core.design.KcpTheme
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
@Config(sdk = [35], qualifiers = "sw393dp-w393dp-h800dp-mdpi")
class SecondaryPageOcclusionTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    private lateinit var nav: NavHostController
    private lateinit var view: View
    private var pageColor = 0
    private val under = Color.Red.toArgb()
    private val ink = Color.Blue.toArgb()
    private val detail = AppDestination.PlaylistDetail

    // Two contrasting synthetic layers make leaks measurable; no account, songs or network.
    private fun openDetail(from: String, isPad: Boolean, paintedEntry: Boolean = true) {
        compose.setContent {
            val controller = rememberNavController()
            val composeView = LocalView.current
            val themeBackground = KcpTheme.colors.background.toArgb()
            SideEffect { nav = controller; view = composeView; pageColor = themeBackground }
            NavHost(
                navController = controller,
                startDestination = from,
                modifier = Modifier.fillMaxSize().background(KcpTheme.colors.background),
                enterTransition = { rootMediaEnter(initialState.destination.route, targetState.destination.route) },
                exitTransition = { rootMediaExit(initialState.destination.route, targetState.destination.route) },
                popEnterTransition = { rootSideSwipePopEnter(initialState.destination.route, targetState.destination.route) },
                popExitTransition = { rootSideSwipePopExit(initialState.destination.route, targetState.destination.route, isPad) },
            ) {
                composable(from) { Box(Modifier.fillMaxSize().background(Color.Red)) }
                val content: @Composable () -> Unit = {
                    // The lower half stays transparent, as real page gutters/blank rows can.
                    Box(Modifier.fillMaxSize()) {
                        Box(Modifier.fillMaxWidth().fillMaxHeight(.5f).background(Color.Blue))
                    }
                }
                if (paintedEntry) SecondaryPageDestinations(this).composable(detail.route) { content() }
                else composable(detail.route) { content() } // PRE: the same fixed NavHost floor, without a moving floor.
            }
        }
        compose.runOnIdle { nav.navigate(detail.routeFor("fixture")) }
        compose.waitForIdle()
        assertPageFrame(revealed = false)
        compose.mainClock.autoAdvance = false
    }

    private fun frame(): Bitmap = compose.runOnIdle {
        Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888).also { view.draw(Canvas(it)) }
    }

    private fun assertPageFrame(revealed: Boolean, expectedBlank: Int = pageColor): Int {
        val bitmap = frame()
        try {
            val y = bitmap.height / 4
            val blank = 3 * y
            val edge = (0 until bitmap.width).firstOrNull { bitmap.getPixel(it, y) == ink } ?: -1
            if (revealed) {
                assertTrue("Expected a partial slide, edge=$edge, width=${bitmap.width}", edge in 2 until bitmap.width - 2)
                assertEquals("Revealed old page", under, bitmap.getPixel(edge / 2, blank))
            } else {
                assertEquals("Settled foreground", 0, edge)
            }
            val coveredX = (edge + bitmap.width) / 2
            assertEquals("Page marker", ink, bitmap.getPixel(coveredX, y))
            assertEquals("Pixel in empty area of moving page", expectedBlank, bitmap.getPixel(coveredX, blank))
            if (revealed) println("Viewport=${bitmap.width}x${bitmap.height}, moving edge=$edge, x=$coveredX, blank ARGB=${Integer.toHexString(expectedBlank)}")
            return edge
        } finally { bitmap.recycle() }
    }

    private fun assertReturned(from: String) {
        compose.mainClock.autoAdvance = true
        compose.waitForIdle()
        val bitmap = frame()
        try {
            assertEquals(under, bitmap.getPixel(bitmap.width / 2, bitmap.height / 4))
            assertEquals(under, bitmap.getPixel(bitmap.width / 2, bitmap.height * 3 / 4))
        } finally { bitmap.recycle() }
        compose.runOnIdle { assertEquals(from, nav.currentDestination?.route) }
    }

    private fun buttonPop(from: String, isPad: Boolean) {
        openDetail(from, isPad)
        // Same NavController action used by the page's back button.
        compose.runOnIdle { assertTrue(nav.navigateUp()) }
        compose.mainClock.advanceTimeBy(112)
        val first = assertPageFrame(revealed = true)
        compose.mainClock.advanceTimeBy(80)
        val second = assertPageFrame(revealed = true)
        assertTrue("Moving pane must advance: $first → $second", second > first)
        assertReturned(from)
    }

    @Test fun transparentPreFixControlLeaksOnlyDuringThePop() {
        openDetail(AppDestination.Discover.route, false, paintedEntry = false)
        compose.runOnIdle { assertTrue(nav.navigateUp()) }
        compose.mainClock.advanceTimeBy(112)
        assertPageFrame(revealed = true, expectedBlank = under)
        assertReturned(AppDestination.Discover.route)
    }

    @Test fun phonePlaylistPopsToDiscover() = buttonPop(AppDestination.Discover.route, false)
    @Test fun phonePlaylistPopsToSearch() = buttonPop(AppDestination.Search.route, false)

    @Test
    @Config(qualifiers = "sw800dp-w1000dp-h800dp-mdpi")
    fun padPlaylistPopsToMy() = buttonPop(AppDestination.Library.route, true)

    @Test fun predictiveBackCancelsThenCommitsWithoutLeaking() {
        val from = AppDestination.Discover.route
        openDetail(from, false)
        val dispatcher = compose.activity.onBackPressedDispatcher
        fun beginGesture() {
            compose.runOnIdle { dispatcher.dispatchOnBackStarted(BackEventCompat(0f, 240f, 0f, BackEventCompat.EDGE_LEFT)) }
            compose.mainClock.advanceTimeByFrame()
            compose.runOnIdle { dispatcher.dispatchOnBackProgressed(BackEventCompat(160f, 240f, .50f, BackEventCompat.EDGE_LEFT)) }
            compose.mainClock.advanceTimeBy(80)
            assertPageFrame(revealed = true)
        }
        beginGesture()
        compose.runOnIdle { dispatcher.dispatchOnBackCancelled() }
        compose.mainClock.autoAdvance = true
        compose.waitForIdle()
        assertPageFrame(revealed = false)
        compose.runOnIdle { assertEquals(detail.route, nav.currentDestination?.route) }
        compose.mainClock.autoAdvance = false
        beginGesture()
        compose.runOnIdle { dispatcher.onBackPressed() }
        assertReturned(from)
    }
}
