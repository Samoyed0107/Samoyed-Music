package com.wenking.samoyedmusic.feature.profile

import android.content.Context

/**
 * Presentation-only, app-local visibility preference, independent from profile/provider data.
 * OFF suppresses background-image composition/network fetches on My and Profile.
 * No remote account mutation, and no background URLs stored here.
 */
class ProfileBackgroundVisibilityPreferenceStore(context: Context) {
    private val preferences = context.applicationContext.getSharedPreferences(
        PREFERENCES_NAME,
        Context.MODE_PRIVATE,
    )

    fun read(): Boolean = decode(preferences.getString(KEY_VISIBLE, null))

    fun set(visible: Boolean) {
        // Use a durable write before reflecting the new display setting in the UI.
        preferences.edit().putString(KEY_VISIBLE, encode(visible)).commit()
    }

    companion object {
        internal const val PREFERENCES_NAME = "profile_background_visibility_preferences"
        internal const val KEY_VISIBLE = "show_profile_background_v1"
        internal fun encode(visible: Boolean): String = visible.toString()
        internal fun decode(raw: String?): Boolean = when (raw) {
            "false" -> false
            else -> true // fresh installs and malformed legacy state preserve existing ON behavior
        }
    }
}
