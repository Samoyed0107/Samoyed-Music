package com.wenking.samoyedmusic.feature.settings

import com.wenking.samoyedmusic.feature.profile.ProfileBackgroundVisibilityPreferenceStore
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SettingsProfileBackgroundVisibilityTest {
    @Test
    fun defaultOnAndStoredOffAreDurableAndMalformedStateFailsOpenToExistingPresentation() {
        assertTrue(SettingsUiState().showProfileBackground)
        assertTrue(ProfileBackgroundVisibilityPreferenceStore.decode(null))
        assertTrue(ProfileBackgroundVisibilityPreferenceStore.decode("garbage"))
        assertTrue(ProfileBackgroundVisibilityPreferenceStore.decode("true"))
        assertFalse(ProfileBackgroundVisibilityPreferenceStore.decode("false"))
        assertEquals("false", ProfileBackgroundVisibilityPreferenceStore.encode(false))
        assertEquals("true", ProfileBackgroundVisibilityPreferenceStore.encode(true))
    }

    @Test
    fun personalizationTemporarilyDisablesPublicToggleButPreservesStoredState() {
        val initial = SettingsUiState()
        val category = settingsContentFor(initial, SettingsCategory.Personalization) as SettingsPanelContent.Rows
        val row = category.rows.single { it.control == SettingsControl.ShowProfileBackground }
        assertEquals(SettingsControlInteraction.Passive, row.interaction)
        assertNull(row.toggleValue)
        assertEquals("暂未开放", row.value)
        assertNull(row.supportingText)

        val action = SettingsAction.Toggle(SettingsControl.ShowProfileBackground)
        assertEquals(false, action.profileBackgroundVisibilityEditOrNull(initial.showProfileBackground))
        val disabled = initial.projectProfileBackgroundVisibility(false)
        assertFalse(disabled.showProfileBackground)
        assertEquals("暂未开放", (settingsContentFor(disabled, SettingsCategory.Personalization)
            as SettingsPanelContent.Rows).rows.single { it.control == SettingsControl.ShowProfileBackground }.value)
        assertEquals(true, action.profileBackgroundVisibilityEditOrNull(disabled.showProfileBackground))
        assertNull(SettingsAction.Toggle(SettingsControl.PlayWithOtherApps)
            .profileBackgroundVisibilityEditOrNull(disabled.showProfileBackground))
    }

    @Test
    fun bothHeadersSkipBackgroundComposablesCompletelyWhenDisabled() {
        val my = source("feature/library/LibraryScreen.kt")
        val profile = source("feature/profile/ProfileScreen.kt")
        val nav = source("core/navigation/KcpNavHost.kt")

        assertTrue(my.contains("if (showProfileBackground) {\n            ProfileBackgroundLayer("))
        assertTrue(profile.contains("if (showProfileBackground) {\n                ProfileBackgroundLayer("))
        assertTrue(nav.contains("showProfileBackground = showProfileBackground,"))
        assertTrue(nav.contains("profileBackgroundVisibilityStore.set(profileBackgroundEdit)"))
        assertTrue(nav.contains(".projectProfileBackgroundVisibility(showProfileBackground)"))
        assertFalse(source("feature/profile/ProfileBackgroundVisibilityPreferenceStore.kt")
            .contains("AccountIdentity"))
    }

    private fun source(path: String) =
        File("src/main/java/com/wenking/samoyedmusic/$path").readText()
            .replace("\r\n", "\n")
}
