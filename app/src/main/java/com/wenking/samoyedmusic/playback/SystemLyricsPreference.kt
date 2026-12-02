package com.wenking.samoyedmusic.playback

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

internal data class SystemLyricsPreference(
    val carBluetoothLyrics: Boolean = false,
    val lockScreenLyrics: Boolean = false,
)

internal class SystemLyricsPreferenceStore(context: Context) {
    private val preferences = context.applicationContext.getSharedPreferences(
        PREFERENCES_NAME,
        Context.MODE_PRIVATE,
    )

    fun read(): SystemLyricsPreference = SystemLyricsPreference(
        carBluetoothLyrics = readBoolean(KEY_CAR_BLUETOOTH_LYRICS, defaultValue = false),
        lockScreenLyrics = readBoolean(KEY_LOCK_SCREEN_LYRICS, defaultValue = false),
    )

    fun write(preference: SystemLyricsPreference): Boolean =
        preferences.edit()
            .putString(KEY_CAR_BLUETOOTH_LYRICS, preference.carBluetoothLyrics.toString())
            .putString(KEY_LOCK_SCREEN_LYRICS, preference.lockScreenLyrics.toString())
            .commit()

    private fun readBoolean(key: String, defaultValue: Boolean): Boolean =
        when (preferences.getString(key, null)) {
            "true" -> true
            "false" -> false
            else -> defaultValue
        }

    companion object {
        internal const val PREFERENCES_NAME = "system_lyrics_preference"
        internal const val KEY_CAR_BLUETOOTH_LYRICS = "car_bluetooth_lyrics"
        internal const val KEY_LOCK_SCREEN_LYRICS = "lock_screen_lyrics"
    }
}

internal class SystemLyricsPreferenceOwner(
    private val store: SystemLyricsPreferenceStore,
) {
    private val mutablePreference = MutableStateFlow(store.read())
    val preference: StateFlow<SystemLyricsPreference> = mutablePreference.asStateFlow()

    val currentPreference: SystemLyricsPreference
        get() = mutablePreference.value

    @Synchronized
    fun setCarBluetoothLyrics(enabled: Boolean) {
        update(mutablePreference.value.copy(carBluetoothLyrics = enabled))
    }

    @Synchronized
    fun setLockScreenLyrics(enabled: Boolean) {
        update(mutablePreference.value.copy(lockScreenLyrics = enabled))
    }

    private fun update(updated: SystemLyricsPreference) {
        if (updated == mutablePreference.value) return
        check(store.write(updated)) { "Unable to persist system lyrics preference." }
        mutablePreference.value = updated
    }

    companion object {
        @Volatile
        private var productionInstance: SystemLyricsPreferenceOwner? = null

        fun production(context: Context): SystemLyricsPreferenceOwner =
            productionInstance ?: synchronized(this) {
                productionInstance ?: SystemLyricsPreferenceOwner(
                    SystemLyricsPreferenceStore(context.applicationContext),
                ).also { productionInstance = it }
            }
    }
}
