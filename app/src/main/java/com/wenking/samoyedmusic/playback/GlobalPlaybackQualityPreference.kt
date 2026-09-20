package com.wenking.samoyedmusic.playback

import android.content.Context
import com.wenking.samoyedmusic.core.model.AudioQuality
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

enum class GlobalPlaybackQualityPreference(
    val label: String,
    val audioQuality: AudioQuality,
    val storageId: String,
) {
    Standard("标准音质 / Standard", AudioQuality.Standard, "standard"),
    HQ("高品质 / HQ", AudioQuality.HighQuality, "hq"),
    SQ("无损 / SQ", AudioQuality.SuperQuality, "sq"),
    HiRes("Hi-Res", AudioQuality.HiRes, "hi_res"),
    ;

    companion object {
        val Default: GlobalPlaybackQualityPreference = Standard

        fun fromOptionId(optionId: String): GlobalPlaybackQualityPreference? =
            entries.firstOrNull { it.name == optionId }

        internal fun fromStorageId(storageId: String?): GlobalPlaybackQualityPreference =
            entries.firstOrNull { it.storageId == storageId } ?: Default
    }
}

internal class GlobalPlaybackQualityPreferenceStore(context: Context) {
    private val preferences = context.applicationContext.getSharedPreferences(
        PREFERENCES_NAME,
        Context.MODE_PRIVATE,
    )

    fun read(): GlobalPlaybackQualityPreference = GlobalPlaybackQualityPreference.fromStorageId(
        preferences.getString(KEY_QUALITY, null),
    )

    fun write(preference: GlobalPlaybackQualityPreference): Boolean =
        preferences.edit().putString(KEY_QUALITY, preference.storageId).commit()

    companion object {
        internal const val PREFERENCES_NAME = "global_playback_quality_preference"
        internal const val KEY_QUALITY = "quality"
    }
}

internal class GlobalPlaybackQualityPreferenceOwner(
    private val store: GlobalPlaybackQualityPreferenceStore,
) {
    private val mutablePreference = MutableStateFlow(store.read())
    val preference: StateFlow<GlobalPlaybackQualityPreference> = mutablePreference.asStateFlow()

    val currentPreference: GlobalPlaybackQualityPreference
        get() = mutablePreference.value

    @Synchronized
    fun setPreference(preference: GlobalPlaybackQualityPreference) {
        check(store.write(preference)) { "Unable to persist global playback quality preference." }
        mutablePreference.value = preference
    }

    companion object {
        @Volatile
        private var productionInstance: GlobalPlaybackQualityPreferenceOwner? = null

        fun production(context: Context): GlobalPlaybackQualityPreferenceOwner =
            productionInstance ?: synchronized(this) {
                productionInstance ?: GlobalPlaybackQualityPreferenceOwner(
                    GlobalPlaybackQualityPreferenceStore(context.applicationContext),
                ).also { productionInstance = it }
            }
    }
}
