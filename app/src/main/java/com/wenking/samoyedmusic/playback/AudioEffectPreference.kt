package com.wenking.samoyedmusic.playback

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

enum class AudioEffectPreset(val label: String) {
    OFF("关闭音效"),
    SURROUND_3D("3D环绕"),
    SUPER_BASS("超重低音"),
    CLEAR_VOCALS("纯净人声"),
    HIFI_LIVE("HiFi现场"),
    VINYL("黑胶唱片");

    companion object {
        internal fun fromId(id: String?): AudioEffectPreset? = entries.firstOrNull { it.name == id }
    }
}

internal class AudioEffectPreferenceOwner(context: Context) {
    private val preferences = context.applicationContext.getSharedPreferences(
        "samoyed_audio_effect_v1",
        Context.MODE_PRIVATE,
    )
    private val selected = MutableStateFlow(
        AudioEffectPreset.fromId(preferences.all[KEY_PRESET] as? String) ?: AudioEffectPreset.OFF,
    )
    val preset: StateFlow<AudioEffectPreset> = selected.asStateFlow()

    @Synchronized
    fun setPreset(preset: AudioEffectPreset) {
        if (selected.value == preset) return
        preferences.edit().putString(KEY_PRESET, preset.name).apply()
        selected.value = preset
    }

    companion object {
        private const val KEY_PRESET = "preset"
        private var instance: AudioEffectPreferenceOwner? = null

        @Synchronized
        fun production(context: Context): AudioEffectPreferenceOwner =
            instance ?: AudioEffectPreferenceOwner(context).also { instance = it }
    }
}
