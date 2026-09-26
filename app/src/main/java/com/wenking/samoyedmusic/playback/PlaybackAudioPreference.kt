package com.wenking.samoyedmusic.playback

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

internal data class PlaybackAudioPreference(
    val playWithOtherApps: Boolean = true,
)

internal class PlaybackAudioPreferenceStore(context: Context) {
    private val preferences = context.applicationContext.getSharedPreferences(
        PREFERENCES_NAME,
        Context.MODE_PRIVATE,
    )

    fun read(): PlaybackAudioPreference = PlaybackAudioPreference(
        playWithOtherApps = when (preferences.getString(KEY_PLAY_WITH_OTHER_APPS, null)) {
            "false" -> false
            "true" -> true
            else -> true
        },
    )

    fun write(preference: PlaybackAudioPreference): Boolean =
        preferences.edit()
            .putString(KEY_PLAY_WITH_OTHER_APPS, preference.playWithOtherApps.toString())
            .commit()

    companion object {
        internal const val PREFERENCES_NAME = "playback_audio_preference"
        internal const val KEY_PLAY_WITH_OTHER_APPS = "play_with_other_apps"
    }
}

internal class PlaybackAudioPreferenceOwner(
    private val store: PlaybackAudioPreferenceStore,
) {
    private val mutablePreference = MutableStateFlow(store.read())
    val preference: StateFlow<PlaybackAudioPreference> = mutablePreference.asStateFlow()

    val currentPreference: PlaybackAudioPreference
        get() = mutablePreference.value

    @Synchronized
    fun setPlayWithOtherApps(playWithOtherApps: Boolean) {
        val updated = PlaybackAudioPreference(playWithOtherApps)
        check(store.write(updated)) { "Unable to persist playback audio preference." }
        mutablePreference.value = updated
    }

    companion object {
        @Volatile
        private var productionInstance: PlaybackAudioPreferenceOwner? = null

        fun production(context: Context): PlaybackAudioPreferenceOwner =
            productionInstance ?: synchronized(this) {
                productionInstance ?: PlaybackAudioPreferenceOwner(
                    PlaybackAudioPreferenceStore(context.applicationContext),
                ).also { productionInstance = it }
            }
    }
}
