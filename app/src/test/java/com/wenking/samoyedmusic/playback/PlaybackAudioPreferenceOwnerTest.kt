package com.wenking.samoyedmusic.playback

import android.content.Context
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
class PlaybackAudioPreferenceOwnerTest {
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

    @Test fun `default preserves existing play with other apps behavior`() {
        val owner = PlaybackAudioPreferenceOwner(PlaybackAudioPreferenceStore(context))

        assertTrue(owner.currentPreference.playWithOtherApps)
        assertTrue(owner.preference.value.playWithOtherApps)
    }

    @Test fun `false and true round trip across owner reconstruction using stable string values`() {
        val first = PlaybackAudioPreferenceOwner(PlaybackAudioPreferenceStore(context))
        first.setPlayWithOtherApps(false)
        assertEquals("false", preferences().getString(PlaybackAudioPreferenceStore.KEY_PLAY_WITH_OTHER_APPS, null))
        assertFalse(PlaybackAudioPreferenceOwner(PlaybackAudioPreferenceStore(context)).currentPreference.playWithOtherApps)

        first.setPlayWithOtherApps(true)
        assertEquals("true", preferences().getString(PlaybackAudioPreferenceStore.KEY_PLAY_WITH_OTHER_APPS, null))
        assertTrue(PlaybackAudioPreferenceOwner(PlaybackAudioPreferenceStore(context)).currentPreference.playWithOtherApps)
    }

    @Test fun `missing or malformed durable value safely restores true`() {
        assertTrue(PlaybackAudioPreferenceOwner(PlaybackAudioPreferenceStore(context)).currentPreference.playWithOtherApps)

        preferences().edit().putString(PlaybackAudioPreferenceStore.KEY_PLAY_WITH_OTHER_APPS, "corrupt").commit()
        assertTrue(PlaybackAudioPreferenceOwner(PlaybackAudioPreferenceStore(context)).currentPreference.playWithOtherApps)
    }

    @Test fun `owner publishes persisted changes`() {
        val owner = PlaybackAudioPreferenceOwner(PlaybackAudioPreferenceStore(context))

        owner.setPlayWithOtherApps(false)
        assertFalse(owner.preference.value.playWithOtherApps)
        assertFalse(owner.currentPreference.playWithOtherApps)
        owner.setPlayWithOtherApps(true)
        assertTrue(owner.preference.value.playWithOtherApps)
        assertTrue(owner.currentPreference.playWithOtherApps)
    }

    private fun preferences() = context.getSharedPreferences(
        PlaybackAudioPreferenceStore.PREFERENCES_NAME,
        Context.MODE_PRIVATE,
    )
}
