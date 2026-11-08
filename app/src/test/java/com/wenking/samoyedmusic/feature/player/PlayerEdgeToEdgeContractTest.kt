package com.wenking.samoyedmusic.feature.player

import java.io.File
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Guards the player-only window inset split. This is a source contract test,
 * not a replacement for visual checks of actual OEM status-bar contrast.
 */
class PlayerEdgeToEdgeContractTest {
    private val root = "src/main/java/com/wenking/samoyedmusic/"

    private fun source(path: String) = File(root + path).readText()

    @Test fun activityEnablesTransparentSystemBarDrawing() {
        assertTrue(source("MainActivity.kt").contains("enableEdgeToEdge()"))
    }

    @Test fun onlyPlayerDestinationsDrawBehindSystemBars() {
        val app = source("SamoyedMusicApp.kt")
        assertTrue(app.contains("currentRoute == AppDestination.FullPlayer.route"))
        assertTrue(app.contains("currentRoute == AppDestination.ImmersiveLyrics.route"))
        assertTrue(app.contains("modifier = if (playerPageVisible) Modifier.fillMaxSize()"))
        assertTrue(app.contains("else Modifier.safeDrawingPadding()"))
        assertTrue(app.contains("isAppearanceLightStatusBars = !applePlayerChrome"))
    }

    @Test fun nativeAndAppleKeepInteractiveContentInsideSafeInsets() {
        assertTrue(source("feature/player/StandardPlayerScreen.kt")
            .contains("KcpPage(modifier = Modifier.safeDrawingPadding())"))
        assertTrue(source("feature/player/ImmersiveLyricsScreen.kt")
            .contains("KcpPage(modifier = Modifier.safeDrawingPadding())"))
        for (file in listOf(
            "ApplePadLandscapePresentation.kt",
            "ApplePadStandardPresentation.kt",
            "ApplePadImmersivePresentation.kt",
        )) {
            assertTrue(file, source("feature/player/apple/" + file)
                .contains(".safeDrawingPadding()"))
        }
    }
}
