package com.wenking.samoyedmusic.feature.video

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.content.pm.ActivityInfo
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat

/** Window ownership lasts for this fullscreen destination, including recreation. */
@Composable
internal fun VideoFullscreenWindowEffect() {
    val context = LocalContext.current
    val activity = remember(context) { context.videoActivity() } ?: return
    val configuration = LocalConfiguration.current
    // Save the entry decision and baseline: landscape width must never turn a
    // Phone into a Pad or recapture our own landscape request as the baseline.
    val phone = rememberSaveable { configuration.smallestScreenWidthDp < 600 }
    val originalOrientation = rememberSaveable { activity.requestedOrientation }
    val window = activity.window
    val decor = window.decorView
    val controller = remember(window) { WindowCompat.getInsetsController(window, decor) }
    val originalBehavior = rememberSaveable { controller.systemBarsBehavior }
    val originalLightStatusBars = rememberSaveable { controller.isAppearanceLightStatusBars }
    val originalLightNavigationBars = rememberSaveable { controller.isAppearanceLightNavigationBars }
    val originalVisibleBars = rememberSaveable {
        val insets = ViewCompat.getRootWindowInsets(decor)
        listOf(WindowInsetsCompat.Type.statusBars(), WindowInsetsCompat.Type.navigationBars(), WindowInsetsCompat.Type.captionBar())
            .fold(0) { visible, type -> if (insets?.isVisible(type) != false) visible or type else visible }
    }
    DisposableEffect(activity) {
        val ownsOrientation = phone && !activity.isInMultiWindowMode
        controller.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        controller.isAppearanceLightStatusBars = false
        controller.isAppearanceLightNavigationBars = false
        controller.hide(WindowInsetsCompat.Type.systemBars())
        if (ownsOrientation) activity.requestVideoOrientation(ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE)
        onDispose {
            controller.systemBarsBehavior = originalBehavior
            controller.isAppearanceLightStatusBars = originalLightStatusBars
            controller.isAppearanceLightNavigationBars = originalLightNavigationBars
            controller.show(originalVisibleBars)
            controller.hide(WindowInsetsCompat.Type.systemBars() and originalVisibleBars.inv())
            // The replacement Activity takes over the same fullscreen request.
            // Restoring during configuration teardown would request a rotation
            // back to portrait while Android is constructing the landscape UI.
            // A Phone can recreate into multiwindow after requesting landscape.
            // The current window mode must not prevent restoring its entry baseline.
            if (phone && !activity.isChangingConfigurations) {
                activity.requestVideoOrientation(originalOrientation)
            }
        }
    }
}

private fun Activity.requestVideoOrientation(orientation: Int) {
    try {
        requestedOrientation = orientation
    } catch (_: IllegalStateException) {
        // Some window modes disallow orientation requests; adaptive UI remains usable.
    } catch (_: SecurityException) {
        // Device policy may retain control of rotation.
    }
}

private fun Context.videoActivity(): Activity? {
    var current = this
    while (current is ContextWrapper) {
        if (current is Activity) return current
        val base = current.baseContext
        if (base === current) return null
        current = base
    }
    return current as? Activity
}
