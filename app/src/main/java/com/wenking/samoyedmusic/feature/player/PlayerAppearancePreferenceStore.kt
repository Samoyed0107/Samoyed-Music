package com.wenking.samoyedmusic.feature.player

import android.content.Context

/**
 * Player appearance is presentation-only: no PlaybackService, MediaSession,
 * occurrence, queue, or playhead ownership may be coupled to this preference.
 */
enum class PlayerAppearance(val label: String) {
    Native("Samoyed Native"),
    AppleMusic("Apple Music 风格"),
}

/**
 * Explicit rollout gate per device class. Pad and Phone have separate
 * presentations; availability must describe the current renderer and never
 * mutate the playback, queue or persisted appearance selection itself.
 */
data class PlayerAppearanceAvailability(
    val applePadRendererReady: Boolean = false,
    val applePhoneRendererReady: Boolean = false,
) {
    val appleRendererReady: Boolean get() = applePadRendererReady || applePhoneRendererReady

    fun permits(choice: PlayerAppearance): Boolean =
        choice == PlayerAppearance.Native || appleRendererReady

    fun effective(preferred: PlayerAppearance): PlayerAppearance =
        preferred.takeIf(::permits) ?: PlayerAppearance.Native
}

class PlayerAppearancePreferenceStore(context: Context) {
    private val preferences = context.applicationContext
        .getSharedPreferences(PREFERENCES_NAME, Context.MODE_PRIVATE)

    fun read(): PlayerAppearance = decode(preferences.getString(KEY_APPEARANCE, null))

    fun set(appearance: PlayerAppearance) {
        preferences.edit().putString(KEY_APPEARANCE, encode(appearance)).apply()
    }

    companion object {
        internal const val PREFERENCES_NAME = "player_appearance_preferences"
        internal const val KEY_APPEARANCE = "player_appearance_v1"

        internal fun encode(value: PlayerAppearance): String = when (value) {
            PlayerAppearance.Native -> "samoyed_native"
            PlayerAppearance.AppleMusic -> "apple_music"
        }

        internal fun decode(value: String?): PlayerAppearance = when (value) {
            "samoyed_native" -> PlayerAppearance.Native
            "apple_music" -> PlayerAppearance.AppleMusic
            else -> PlayerAppearance.Native
        }
    }
}
