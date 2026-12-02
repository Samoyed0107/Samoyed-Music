package com.wenking.samoyedmusic.playback

import android.content.Context
import android.media.AudioDeviceInfo
import com.wenking.samoyedmusic.playback.oem.isBluetoothAudioOutputType
import com.wenking.samoyedmusic.playback.oem.shouldProjectLyricTitle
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
class SystemLyricsPreferenceOwnerTest {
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
    fun defaultsAreBothFalseAndMalformedValuesFallBackSafely() {
        val owner = SystemLyricsPreferenceOwner(SystemLyricsPreferenceStore(context))
        assertFalse(owner.currentPreference.carBluetoothLyrics)
        assertFalse(owner.currentPreference.lockScreenLyrics)

        preferences().edit()
            .putString(SystemLyricsPreferenceStore.KEY_CAR_BLUETOOTH_LYRICS, "invalid")
            .putString(SystemLyricsPreferenceStore.KEY_LOCK_SCREEN_LYRICS, "invalid")
            .commit()
        val restored = SystemLyricsPreferenceOwner(SystemLyricsPreferenceStore(context))
        assertFalse(restored.currentPreference.carBluetoothLyrics)
        assertFalse(restored.currentPreference.lockScreenLyrics)
    }

    @Test
    fun togglesPersistIndependentlyAcrossReconstruction() {
        val first = SystemLyricsPreferenceOwner(SystemLyricsPreferenceStore(context))
        first.setCarBluetoothLyrics(true)
        assertTrue(first.preference.value.carBluetoothLyrics)
        assertFalse(first.preference.value.lockScreenLyrics)

        val second = SystemLyricsPreferenceOwner(SystemLyricsPreferenceStore(context))
        assertTrue(second.currentPreference.carBluetoothLyrics)
        assertFalse(second.currentPreference.lockScreenLyrics)

        second.setLockScreenLyrics(true)
        val third = SystemLyricsPreferenceOwner(SystemLyricsPreferenceStore(context))
        assertTrue(third.currentPreference.carBluetoothLyrics)
        assertTrue(third.currentPreference.lockScreenLyrics)
    }

    @Test
    fun option1TitleProjectionPolicyRespectsBluetoothAndLockScreenToggles() {
        val off = SystemLyricsPreference(carBluetoothLyrics = false, lockScreenLyrics = false)
        assertFalse(shouldProjectLyricTitle(off, bluetoothAudioConnected = false))
        assertFalse(shouldProjectLyricTitle(off, bluetoothAudioConnected = true))

        val btOnly = SystemLyricsPreference(carBluetoothLyrics = true, lockScreenLyrics = false)
        assertFalse(shouldProjectLyricTitle(btOnly, bluetoothAudioConnected = false))
        assertTrue(shouldProjectLyricTitle(btOnly, bluetoothAudioConnected = true))

        val lockScreen = SystemLyricsPreference(carBluetoothLyrics = false, lockScreenLyrics = true)
        assertTrue(shouldProjectLyricTitle(lockScreen, bluetoothAudioConnected = false))
        assertTrue(shouldProjectLyricTitle(lockScreen, bluetoothAudioConnected = true))
    }

    @Test
    fun bluetoothOutputDeviceClassificationMatchesA2dpScoAndBleAudio() {
        assertTrue(isBluetoothAudioOutputType(AudioDeviceInfo.TYPE_BLUETOOTH_A2DP))
        assertTrue(isBluetoothAudioOutputType(AudioDeviceInfo.TYPE_BLUETOOTH_SCO))
        assertTrue(isBluetoothAudioOutputType(AudioDeviceInfo.TYPE_BLE_HEADSET))
        assertTrue(isBluetoothAudioOutputType(AudioDeviceInfo.TYPE_BLE_SPEAKER))
        assertTrue(isBluetoothAudioOutputType(AudioDeviceInfo.TYPE_BLE_BROADCAST))
        assertFalse(isBluetoothAudioOutputType(AudioDeviceInfo.TYPE_BUILTIN_SPEAKER))
        assertFalse(isBluetoothAudioOutputType(AudioDeviceInfo.TYPE_WIRED_HEADSET))
    }

    private fun preferences() = context.getSharedPreferences(
        SystemLyricsPreferenceStore.PREFERENCES_NAME,
        Context.MODE_PRIVATE,
    )
}
