package com.wenking.samoyedmusic.playback

import android.content.Context
import android.content.SharedPreferences

/** Stores only mode preference. The service coordinator owns the live playback state. */
internal interface PlaybackModePreferenceStore {
    fun read(): PlaybackMode
    fun write(mode: PlaybackMode): Boolean
}

internal class SharedPreferencesPlaybackModePreferenceStore(
    private val preferences: SharedPreferences,
) : PlaybackModePreferenceStore {
    constructor(context: Context) : this(context.applicationContext.getSharedPreferences(
        "playback_mode_preference", Context.MODE_PRIVATE,
    ))

    override fun read(): PlaybackMode = when (preferences.all[KEY_MODE]) {
        "shuffle" -> PlaybackMode.Shuffle
        "single_repeat" -> PlaybackMode.SingleRepeat
        else -> PlaybackMode.Sequential
    }

    @Synchronized
    override fun write(mode: PlaybackMode): Boolean {
        val previous = read().storageId()
        try {
            if (preferences.edit().putString(KEY_MODE, mode.storageId()).commit()) return true
        } catch (failure: Exception) {
            restore(previous)
            throw failure
        }
        // commit() may update SharedPreferences' in-memory map even when disk writing fails.
        // Compensate before the coordinator rolls back its native policy and runtime mode.
        restore(previous)
        return false
    }

    private fun restore(previous: String) {
        check(preferences.edit().putString(KEY_MODE, previous).commit()) {
            "Unable to restore durable playback mode after a failed write"
        }
    }

    private fun PlaybackMode.storageId(): String = when (this) {
        PlaybackMode.Sequential -> "sequential"
        PlaybackMode.Shuffle -> "shuffle"
        PlaybackMode.SingleRepeat -> "single_repeat"
    }

    private companion object { const val KEY_MODE = "mode" }
}
