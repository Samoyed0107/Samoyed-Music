package com.wenking.samoyedmusic.playback

import android.content.Context
import com.wenking.samoyedmusic.feature.settings.DownloadQualityPreference
import com.wenking.samoyedmusic.feature.settings.SettingsAction
import com.wenking.samoyedmusic.feature.settings.SettingsControl
import com.wenking.samoyedmusic.feature.settings.SettingsUiState
import com.wenking.samoyedmusic.feature.settings.globalPlaybackQualityPreferenceEditOrNull
import com.wenking.samoyedmusic.feature.settings.projectPlaybackQualityPreference
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
class GlobalPlaybackQualityPreferenceOwnerTest {
    private lateinit var context: Context

    @Before
    fun setUp() {
        context = RuntimeEnvironment.getApplication()
        preferences().edit().clear().commit()
    }

    @After
    fun tearDown() {
        preferences().edit().clear().commit()
    }

    @Test
    fun `default is backward compatible standard`() {
        val owner = GlobalPlaybackQualityPreferenceOwner(GlobalPlaybackQualityPreferenceStore(context))
        assertEquals(GlobalPlaybackQualityPreference.Standard, owner.currentPreference)
        assertEquals(GlobalPlaybackQualityPreference.Standard, owner.preference.value)
    }

    @Test
    fun `all four tiers round trip across owner recreation using stable string ids`() {
        GlobalPlaybackQualityPreference.entries.forEach { preference ->
            preferences().edit().clear().commit()
            val firstOwner = GlobalPlaybackQualityPreferenceOwner(GlobalPlaybackQualityPreferenceStore(context))
            firstOwner.setPreference(preference)

            assertEquals(preference.storageId, preferences().getString(GlobalPlaybackQualityPreferenceStore.KEY_QUALITY, null))
            assertFalse(preferences().all.values.any { it is Int })
            val recreatedOwner = GlobalPlaybackQualityPreferenceOwner(GlobalPlaybackQualityPreferenceStore(context))
            assertEquals(preference, recreatedOwner.currentPreference)
            assertEquals(preference, recreatedOwner.preference.value)
        }
    }

    @Test
    fun `malformed durable value restores safely to standard`() {
        preferences().edit().putString(GlobalPlaybackQualityPreferenceStore.KEY_QUALITY, "corrupt-tier").commit()
        val recreatedOwner = GlobalPlaybackQualityPreferenceOwner(GlobalPlaybackQualityPreferenceStore(context))
        assertEquals(GlobalPlaybackQualityPreference.Standard, recreatedOwner.currentPreference)
    }

    @Test
    fun `owner publishes durable update`() {
        val owner = GlobalPlaybackQualityPreferenceOwner(GlobalPlaybackQualityPreferenceStore(context))
        owner.setPreference(GlobalPlaybackQualityPreference.HiRes)

        assertEquals(GlobalPlaybackQualityPreference.HiRes, owner.preference.value)
        assertEquals(GlobalPlaybackQualityPreference.HiRes, owner.currentPreference)
        assertTrue(preferences().contains(GlobalPlaybackQualityPreferenceStore.KEY_QUALITY))
    }

    @Test
    fun `settings edit event updates durable playback preference without touching download preference`() {
        val owner = GlobalPlaybackQualityPreferenceOwner(GlobalPlaybackQualityPreferenceStore(context))
        val settingsState = SettingsUiState(downloadQuality = DownloadQualityPreference.High)
        val action = SettingsAction.SelectChoice(
            SettingsControl.OnlinePlaybackQuality,
            GlobalPlaybackQualityPreference.SQ.name,
        )

        action.globalPlaybackQualityPreferenceEditOrNull()?.let(owner::setPreference)
        val projected = settingsState.projectPlaybackQualityPreference(owner.currentPreference)

        assertEquals(GlobalPlaybackQualityPreference.SQ, owner.currentPreference)
        assertEquals(GlobalPlaybackQualityPreference.SQ, projected.playbackQualityPreference)
        assertEquals(DownloadQualityPreference.High, projected.downloadQuality)
        assertEquals(
            GlobalPlaybackQualityPreference.SQ,
            GlobalPlaybackQualityPreferenceOwner(GlobalPlaybackQualityPreferenceStore(context)).currentPreference,
        )
    }

    @Test
    fun `storage is ordinary backup eligible shared preferences`() {
        val source = java.io.File(
            "src/main/java/com/wenking/samoyedmusic/playback/GlobalPlaybackQualityPreference.kt",
        ).readText()
        assertTrue(source.contains("getSharedPreferences"))
        assertTrue(source.contains("applicationContext"))
        assertFalse(source.contains("noBackupFilesDir"))
    }

    private fun preferences() = context.getSharedPreferences(
        GlobalPlaybackQualityPreferenceStore.PREFERENCES_NAME,
        Context.MODE_PRIVATE,
    )
}
