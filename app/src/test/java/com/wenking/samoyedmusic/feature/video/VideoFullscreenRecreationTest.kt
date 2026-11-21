package com.wenking.samoyedmusic.feature.video

import android.content.pm.ActivityInfo
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotSame
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w393dp-h850dp")
class VideoFullscreenRecreationTest {
    @get:Rule val compose = createEmptyComposeRule()

    @Test
    fun activityRecreationKeepsLandscapeRequestThenRestoresOriginalPortraitOnExit() {
        VideoFullscreenTestActivity.recreateInMultiwindow = false
        val activityController = Robolectric.buildActivity(VideoFullscreenTestActivity::class.java).setup()
        try {
            compose.waitForIdle()
            val oldActivity = activityController.get()
            assertEquals(ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE, oldActivity.requestedOrientation)
            activityController.recreate()
            compose.waitForIdle()
            val recreated = activityController.get()
            assertNotSame(oldActivity, recreated)
            // Disposal of the old Activity must not send a portrait request.
            assertEquals(ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE, oldActivity.requestedOrientation)
            assertEquals(ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE, recreated.requestedOrientation)
            compose.runOnIdle { recreated.fullscreen = false }
            compose.runOnIdle { assertEquals(ActivityInfo.SCREEN_ORIENTATION_PORTRAIT, recreated.requestedOrientation) }
        } finally {
            activityController.pause().stop().destroy()
        }
    }

    @Test
    fun phoneFullscreenRecreatedIntoMultiwindowStillRestoresOriginalOrientationOnExit() {
        VideoFullscreenTestActivity.recreateInMultiwindow = false
        val activityController = Robolectric.buildActivity(VideoFullscreenTestActivity::class.java).setup()
        try {
            compose.waitForIdle()
            assertEquals(ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE, activityController.get().requestedOrientation)
            VideoFullscreenTestActivity.recreateInMultiwindow = true
            activityController.recreate()
            compose.waitForIdle()
            val recreated = activityController.get()
            compose.runOnIdle {
                // Android can retain the active request when entering a new
                // windowing mode; the fullscreen entry baseline is still portrait.
                recreated.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
                recreated.fullscreen = false
            }
            compose.runOnIdle { assertEquals(ActivityInfo.SCREEN_ORIENTATION_PORTRAIT, recreated.requestedOrientation) }
        } finally {
            activityController.pause().stop().destroy()
            VideoFullscreenTestActivity.recreateInMultiwindow = false
        }
    }
}

class VideoFullscreenTestActivity : ComponentActivity() {
    companion object {
        var recreateInMultiwindow = false
    }
    var fullscreen by mutableStateOf(true)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (savedInstanceState == null) requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
        if (recreateInMultiwindow) shadowOf(this).setInMultiWindowMode(true)
        setContent { if (fullscreen) VideoFullscreenWindowEffect() }
    }
}
