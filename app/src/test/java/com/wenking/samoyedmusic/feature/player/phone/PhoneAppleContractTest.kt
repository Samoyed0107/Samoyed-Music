package com.wenking.samoyedmusic.feature.player.phone

import java.io.File
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Validates Phone Apple contracts:
 * - Edge-to-edge drawing with safe insets.
 * - Inherited Pad Apple lyrics alignment, scrolling and candidate actions.
 * - Responsive phone layout dispatching without overriding Pad Apple landscape.
 * - Distinct Pad/Phone renderer availability after scoped integration.
 */
class PhoneAppleContractTest {
    private val base = "src/main/java/com/wenking/samoyedmusic/"

    private fun source(relativePath: String): String =
        File(base + relativePath).readText()

    @Test
    fun phoneApplePresentationsEnforceSafeDrawingPadding() {
        val standard = source("feature/player/phone/apple/PhoneAppleStandardPresentation.kt")
        val immersive = source("feature/player/phone/apple/PhoneAppleImmersivePresentation.kt")
        val landscape = source("feature/player/phone/apple/PhoneAppleLandscapePresentation.kt")

        assertTrue(standard.contains(".safeDrawingPadding()"))
        assertTrue(immersive.contains(".safeDrawingPadding()"))
        assertTrue(landscape.contains(".safeDrawingPadding()"))
    }

    @Test
    fun phoneAppleImmersiveInheritsPadAppleLyricsEngineAndCallbacks() {
        val immersive = source("feature/player/phone/apple/PhoneAppleImmersivePresentation.kt")
        assertTrue(immersive.contains("AppleImmersiveLyricsView("))
        assertTrue(immersive.contains("onLyricPlay = onLyricPlay"))
        assertTrue(immersive.contains("textAlign = TextAlign.Start"))
    }

    @Test
    fun phoneAppleDispatcherMaintainsUnifiedOrientationAndSurfaceRouting() {
        val dispatcher = source("feature/player/phone/apple/PhoneApplePlayerScreen.kt")
        assertTrue(dispatcher.contains("PhoneAppleLandscapePresentation("))
        assertTrue(dispatcher.contains("PhoneAppleStandardPresentation("))
        assertTrue(dispatcher.contains("PhoneAppleImmersivePresentation("))
        assertTrue(dispatcher.contains("PlayerSurface.Standard"))
        assertTrue(dispatcher.contains("PlayerSurface.ImmersiveLyrics"))
        assertTrue(dispatcher.contains("onLyricPlay = onLyricPlay"))
    }

    @Test
    fun applePadPlayerScreenProvidesMinimalPhoneSlotWithoutOverridingPadAuthority() {
        val padScreen = source("feature/player/apple/ApplePadPlayerScreen.kt")
        assertTrue(padScreen.contains("configuration.smallestScreenWidthDp < 600"))
        assertTrue(padScreen.contains("PhoneApplePlayerScreen("))
        assertTrue(padScreen.contains("ApplePadLandscapePresentation("))
        assertTrue(padScreen.contains("ApplePadStandardPresentation("))
        assertTrue(padScreen.contains("ApplePadImmersivePresentation("))
    }

    @Test
    fun productionSettingsAppleGateSupportsPhoneAfterIntegration() {
        val nav = source("core/navigation/KcpNavHost.kt")
        assertTrue(nav.contains("applePadRendererReady = playerConfiguration.smallestScreenWidthDp >= 600"))
        assertTrue(nav.contains("applePhoneRendererReady = playerConfiguration.smallestScreenWidthDp < 600"))
        assertFalse(nav.contains("applePadRendererReady = true"))
    }
}
