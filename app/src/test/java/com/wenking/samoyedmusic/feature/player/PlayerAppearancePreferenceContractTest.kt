package com.wenking.samoyedmusic.feature.player

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PlayerAppearancePreferenceContractTest {
    @Test
    fun versionedDurableValueRoundTripsAndUnknownValuesFallbackToNative() {
        for (value in PlayerAppearance.entries) {
            assertEquals(value, PlayerAppearancePreferenceStore.decode(PlayerAppearancePreferenceStore.encode(value)))
        }
        listOf(null, "", "apple-music", "unknown", "Native").forEach { invalid ->
            assertEquals(PlayerAppearance.Native, PlayerAppearancePreferenceStore.decode(invalid))
        }
        assertEquals("player_appearance_v1", PlayerAppearancePreferenceStore.KEY_APPEARANCE)
        assertEquals("player_appearance_preferences", PlayerAppearancePreferenceStore.PREFERENCES_NAME)
    }

    @Test
    fun rendererGateFailClosesUntilApplePresentationIsReadyForDeviceClass() {
        val before = PlayerAppearanceAvailability()
        assertTrue(before.permits(PlayerAppearance.Native))
        assertFalse(before.permits(PlayerAppearance.AppleMusic))
        assertEquals(PlayerAppearance.Native, before.effective(PlayerAppearance.AppleMusic))
        val ready = PlayerAppearanceAvailability(applePadRendererReady = true)
        assertTrue(ready.permits(PlayerAppearance.AppleMusic))
        assertEquals(PlayerAppearance.AppleMusic, ready.effective(PlayerAppearance.AppleMusic))
        val readyPhone = PlayerAppearanceAvailability(applePhoneRendererReady = true)
        assertTrue(readyPhone.permits(PlayerAppearance.AppleMusic))
        assertEquals(PlayerAppearance.AppleMusic, readyPhone.effective(PlayerAppearance.AppleMusic))
    }

    @Test
    fun rootOwnsPersistentAppearanceWithoutTouchingPlaybackServiceOrQueue() {
        val nav = File("src/main/java/com/wenking/samoyedmusic/core/navigation/KcpNavHost.kt").readText()
        assertTrue(nav.contains("PlayerAppearancePreferenceStore(context.applicationContext)"))
        assertTrue(nav.contains("projectPlayerAppearance(playerAppearanceForRenderer, playerAppearanceAvailability)"))
        assertTrue(nav.contains("playerAppearanceEditOrNull(playerAppearanceAvailability)"))
        assertTrue(nav.contains("playerAppearancePreferenceStore.set(playerAppearanceEdit)"))
        assertTrue(nav.contains("applePadRendererReady = playerConfiguration.smallestScreenWidthDp >= 600"))
        assertTrue(nav.contains("applePhoneRendererReady = playerConfiguration.smallestScreenWidthDp < 600"))
        assertTrue(nav.contains("playerAppearanceForRenderer == PlayerAppearance.AppleMusic"))
        assertTrue(nav.contains("ApplePadPlayerScreen("))
    }
}
