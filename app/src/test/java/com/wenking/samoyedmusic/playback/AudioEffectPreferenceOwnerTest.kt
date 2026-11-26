package com.wenking.samoyedmusic.playback

import android.app.Application
import android.content.Context
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33], application = Application::class)
class AudioEffectPreferenceOwnerTest {
    private val app: Context get() = RuntimeEnvironment.getApplication()
    private val preferences get() = app.getSharedPreferences("samoyed_audio_effect_v1", Context.MODE_PRIVATE)

    @Test fun defaultAndUnrecognizedStoredIdsResolveToOff() {
        assertEquals(AudioEffectPreset.OFF, AudioEffectPreferenceOwner(app).preset.value)
        preferences.edit().putString("preset", "REMOVED").apply()
        assertEquals(AudioEffectPreset.OFF, AudioEffectPreferenceOwner(app).preset.value)
        preferences.edit().putInt("preset", 99).apply()
        assertEquals(AudioEffectPreset.OFF, AudioEffectPreferenceOwner(app).preset.value)
    }

    @Test fun settingsAndPlaybackShareOneAuthorityAndEveryIdSurvivesReconstruction() {
        val settings = AudioEffectPreferenceOwner.production(app)
        val playback = AudioEffectPreferenceOwner.production(app)
        assertSame(settings, playback)

        AudioEffectPreset.entries.reversed().forEach { preset ->
            settings.setPreset(preset)
            assertEquals(preset, playback.preset.value)
            assertEquals(preset.name, preferences.getString("preset", null))
            assertEquals(preset, AudioEffectPreferenceOwner(app).preset.value)
        }
    }
}
