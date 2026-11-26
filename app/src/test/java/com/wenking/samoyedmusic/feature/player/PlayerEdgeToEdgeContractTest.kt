package com.wenking.samoyedmusic.feature.player

import java.io.File
import org.junit.Assert.assertTrue
import org.junit.Assert.assertFalse
import org.junit.Test
import com.wenking.samoyedmusic.shouldDrawContentEdgeToEdge
import com.wenking.samoyedmusic.core.navigation.AppDestination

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

    @Test fun onlyAudioPlayersAndRealFullscreenVideoDrawBehindSystemBars() {
        for (destination in listOf(AppDestination.FullPlayer, AppDestination.ImmersiveLyrics,
            AppDestination.RemoteFullscreenVideoPlayback, AppDestination.DownloadedFullscreenVideoPlayback)) {
            assertTrue(destination.route, shouldDrawContentEdgeToEdge(destination.route))
        }
        for (destination in listOf(AppDestination.Library, AppDestination.Search, AppDestination.ArtistDetail,
            AppDestination.AlbumDetail, AppDestination.RemoteVideoPlayback, AppDestination.DownloadedVideoPlayback)) {
            assertFalse(destination.route, shouldDrawContentEdgeToEdge(destination.route))
        }
        assertFalse(shouldDrawContentEdgeToEdge(null))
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
