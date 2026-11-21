package com.wenking.samoyedmusic.feature.video

import android.content.pm.ActivityInfo
import android.view.WindowInsets
import android.view.WindowInsetsController
import androidx.activity.ComponentActivity
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsControllerCompat
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.util.ReflectionHelpers

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w393dp-h850dp")
class VideoFullscreenWindowEffectTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    @Test
    fun remoteFullscreenRequestsLandscapeAndRestoresWindowOnRemovalAndReentry() {
        val active = mutableStateOf(false)
        val owner = idleOwner()
        compose.setContent {
            if (active.value) RemoteFullscreenVideoPlaybackScreen(owner, {}, false, {})
        }
        val activity = compose.activity
        val bars = WindowCompat.getInsetsController(activity.window, activity.window.decorView)
        compose.runOnIdle {
            activity.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
            bars.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_DEFAULT
            bars.isAppearanceLightStatusBars = true
            bars.isAppearanceLightNavigationBars = false
            active.value = true
        }
        compose.runOnIdle {
            assertEquals(ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE, activity.requestedOrientation)
            assertEquals(WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE, bars.systemBarsBehavior)
            assertEquals(false, bars.isAppearanceLightStatusBars)
            assertEquals(false, bars.isAppearanceLightNavigationBars)
            active.value = false
        }
        compose.runOnIdle {
            assertEquals(ActivityInfo.SCREEN_ORIENTATION_PORTRAIT, activity.requestedOrientation)
            assertEquals(WindowInsetsControllerCompat.BEHAVIOR_DEFAULT, bars.systemBarsBehavior)
            assertEquals(true, bars.isAppearanceLightStatusBars)
            assertEquals(false, bars.isAppearanceLightNavigationBars)
            activity.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
            active.value = true
        }
        compose.runOnIdle {
            assertEquals(ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE, activity.requestedOrientation)
            active.value = false
        }
        compose.runOnIdle { assertEquals(ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED, activity.requestedOrientation) }
    }

    @Test
    fun downloadedFullscreenUsesTheSameScopedOrientationPolicy() {
        val active = mutableStateOf(false)
        val owner = idleOwner()
        compose.setContent {
            if (active.value) DownloadedFullscreenVideoPlaybackScreen(null, owner, {})
        }
        compose.runOnIdle { compose.activity.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_USER; active.value = true }
        compose.runOnIdle {
            assertEquals(ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE, compose.activity.requestedOrientation)
            active.value = false
        }
        compose.runOnIdle { assertEquals(ActivityInfo.SCREEN_ORIENTATION_USER, compose.activity.requestedOrientation) }
    }

    @Test
    @Config(qualifiers = "w600dp-h960dp")
    fun portraitPadKeepsItsOrientationWhileEnteringImmersiveAndRestoresBars() {
        val active = mutableStateOf(false)
        val owner = idleOwner()
        compose.setContent {
            if (active.value) RemoteFullscreenVideoPlaybackScreen(owner, {}, false, {}, showPlaybackQualityControl = false)
        }
        val bars = WindowCompat.getInsetsController(compose.activity.window, compose.activity.window.decorView)
        compose.runOnIdle { compose.activity.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_USER; active.value = true }
        compose.runOnIdle {
            assertEquals(ActivityInfo.SCREEN_ORIENTATION_USER, compose.activity.requestedOrientation)
            assertEquals(WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE, bars.systemBarsBehavior)
            active.value = false
        }
        compose.runOnIdle { assertEquals(WindowInsetsControllerCompat.BEHAVIOR_DEFAULT, bars.systemBarsBehavior) }
    }

    @Test
    fun restoredFullscreenDoesNotMistakeRequestedLandscapeForThePreentryOrientation() {
        val active = mutableStateOf(true)
        val owner = idleOwner()
        val restoration = StateRestorationTester(compose)
        compose.activity.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
        restoration.setContent {
            if (active.value) RemoteFullscreenVideoPlaybackScreen(owner, {}, false, {})
        }
        compose.runOnIdle { assertEquals(ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE, compose.activity.requestedOrientation) }
        restoration.emulateSavedInstanceStateRestore()
        compose.runOnIdle {
            assertEquals(ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE, compose.activity.requestedOrientation)
            active.value = false
        }
        compose.runOnIdle { assertEquals(ActivityInfo.SCREEN_ORIENTATION_PORTRAIT, compose.activity.requestedOrientation) }
    }

    @Test
    fun fullscreenHidesBothBarsAndRestoresTheirIndependentVisibility() {
        val active = mutableStateOf(false)
        val owner = idleOwner()
        compose.setContent { if (active.value) RemoteFullscreenVideoPlaybackScreen(owner, {}, false, {}) }
        val decor = compose.activity.window.decorView
        val controller = requireNotNull(decor.windowInsetsController)
        compose.runOnIdle {
            controller.hide(WindowInsets.Type.statusBars())
            controller.show(WindowInsets.Type.navigationBars())
        }
        compose.waitForIdle()
        compose.runOnIdle { active.value = true }
        compose.runOnIdle {
            assertEquals(0, requestedBars(controller))
            active.value = false
        }
        compose.runOnIdle { assertEquals(WindowInsets.Type.navigationBars(), requestedBars(controller)) }
    }

    private fun requestedBars(controller: WindowInsetsController): Int =
        ReflectionHelpers.callInstanceMethod<Int>(controller, "getRequestedVisibleTypes") and
            (WindowInsets.Type.statusBars() or WindowInsets.Type.navigationBars())

    @Test
    fun phoneInMultiwindowRetainsOrientationAndStillEntersImmersive() {
        val active = mutableStateOf(false)
        val owner = idleOwner()
        compose.setContent { if (active.value) RemoteFullscreenVideoPlaybackScreen(owner, {}, false, {}) }
        val bars = WindowCompat.getInsetsController(compose.activity.window, compose.activity.window.decorView)
        compose.runOnIdle {
            shadowOf(compose.activity).setInMultiWindowMode(true)
            compose.activity.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_USER
            active.value = true
        }
        compose.runOnIdle {
            assertEquals(ActivityInfo.SCREEN_ORIENTATION_USER, compose.activity.requestedOrientation)
            assertEquals(WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE, bars.systemBarsBehavior)
            active.value = false
        }
        compose.runOnIdle { assertEquals(ActivityInfo.SCREEN_ORIENTATION_USER, compose.activity.requestedOrientation) }
    }

    private fun idleOwner() = VideoPlaybackSessionOwner(
        engine = object : VideoPlaybackEngine {
            override val currentPositionMs = 0L
            override fun prepare(source: VideoPlaybackPreparedSource, startPositionMs: Long, mediaGeneration: VideoPlaybackMediaGeneration) = error("No media should be opened")
            override fun play() = error("Window ownership must not play media")
            override fun pause() = Unit
            override fun seekTo(positionMs: Long) = error("Window ownership must not seek")
            override fun release() = Unit
        },
        sourceRepository = VideoSourceRepository { error("Window ownership must not resolve media") },
        pauseCanonicalAudio = {},
    )
}
