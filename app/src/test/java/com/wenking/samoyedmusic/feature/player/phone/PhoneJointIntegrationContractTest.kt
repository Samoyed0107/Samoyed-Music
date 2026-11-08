package com.wenking.samoyedmusic.feature.player.phone

import com.wenking.samoyedmusic.feature.player.PlayerAppearance
import com.wenking.samoyedmusic.feature.player.PlayerAppearanceAvailability
import com.wenking.samoyedmusic.feature.settings.SettingsCategory
import com.wenking.samoyedmusic.feature.settings.SettingsControl
import com.wenking.samoyedmusic.feature.settings.SettingsUiState
import com.wenking.samoyedmusic.feature.settings.choiceOptionsFor
import com.wenking.samoyedmusic.feature.settings.projectPlayerAppearance
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PhoneJointIntegrationContractTest {
    private fun source(path: String) =
        File("src/main/java/com/wenking/samoyedmusic/" + path).readText()

    @Test fun phoneAndPadHaveSeparateRealAppleRendererAvailability() {
        assertFalse(PlayerAppearanceAvailability().permits(PlayerAppearance.AppleMusic))
        val phone = PlayerAppearanceAvailability(applePhoneRendererReady = true)
        val pad = PlayerAppearanceAvailability(applePadRendererReady = true)
        assertTrue(phone.permits(PlayerAppearance.AppleMusic))
        assertTrue(pad.permits(PlayerAppearance.AppleMusic))
        assertEquals(PlayerAppearance.AppleMusic, phone.effective(PlayerAppearance.AppleMusic))
        assertEquals(PlayerAppearance.AppleMusic, pad.effective(PlayerAppearance.AppleMusic))
    }

    @Test fun phoneAppleStyleIsSelectableAndProjectedInSettings() {
        val phone = PlayerAppearanceAvailability(applePhoneRendererReady = true)
        val projected = SettingsUiState(selectedCategory = SettingsCategory.Personalization)
            .projectPlayerAppearance(PlayerAppearance.AppleMusic, phone)
        assertTrue(projected.applePadRendererReady) // Existing presentation-availability field.
        assertEquals(PlayerAppearance.AppleMusic, projected.playerAppearance)
        val option = choiceOptionsFor(SettingsControl.PlayerAppearance, phone)
            .single { it.id == PlayerAppearance.AppleMusic.name }
        assertTrue(option.available)
    }

    @Test fun nativeAndAppleHaveOneLandscapeSurfaceForBothEntryRoutes() {
        for (path in listOf(
            "feature/player/phone/native/PhoneNativePlayerScreen.kt",
            "feature/player/phone/apple/PhoneApplePlayerScreen.kt",
        )) {
            val dispatcher = source(path)
            assertTrue(path, dispatcher.contains("if (effectiveLandscape)"))
            assertTrue(path, dispatcher.contains("PlayerSurface.Standard"))
            assertTrue(path, dispatcher.contains("PlayerSurface.ImmersiveLyrics"))
            assertTrue(path, dispatcher.contains("maxWidth > maxHeight"))
            assertTrue(path, dispatcher.contains("onLyricPlay = onLyricPlay"))
        }
        assertTrue(source("feature/player/StandardPlayerScreen.kt")
            .contains("PhoneNativePlayerScreen("))
        assertTrue(source("feature/player/ImmersiveLyricsScreen.kt")
            .contains("PhoneNativePlayerScreen("))
        assertTrue(source("feature/player/apple/ApplePadPlayerScreen.kt")
            .contains("PhoneApplePlayerScreen("))
    }

    @Test fun immersiveBrowseAndArtistActionsRemainReal() {
        val native = source("feature/player/phone/native/PhoneNativeImmersivePresentation.kt")
        val apple = source("feature/player/phone/apple/PhoneAppleImmersivePresentation.kt")
        assertTrue(native.contains("AnchoredLyricRow("))
        assertTrue(native.contains("followLyricLine("))
        assertTrue(native.contains("focusedLyricIndex("))
        assertTrue(native.contains("onLyricPlay(request.positionMs)"))
        assertTrue(apple.contains("AppleImmersiveLyricsView("))
        assertTrue(apple.contains("onLyricPlay = onLyricPlay"))
        assertTrue(source("core/navigation/KcpNavHost.kt").contains(
            "applePhoneRendererReady = playerConfiguration.smallestScreenWidthDp < 600"))
        assertTrue(source("feature/player/ImmersiveLyricsScreen.kt")
            .contains("onArtistClick = onArtistClick"))
    }

    @Test fun phoneAppleStyleAlsoUsesDarkStatusBarChromeAndQueueTokens() {
        val app = source("SamoyedMusicApp.kt")
        assertTrue(app.contains("isAppearanceLightStatusBars = !applePlayerChrome"))
        assertTrue(app.contains("isAppearanceLightNavigationBars = !applePlayerChrome"))
        assertTrue(app.contains("appearance = if (applePlayerChrome) PlayerAppearance.AppleMusic"))
        assertFalse(app.contains("} && LocalConfiguration.current.smallestScreenWidthDp >= 600"))
    }
}
