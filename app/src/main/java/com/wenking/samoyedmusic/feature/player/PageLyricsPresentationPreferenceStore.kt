package com.wenking.samoyedmusic.feature.player

import android.content.Context
import com.wenking.samoyedmusic.feature.settings.LyricFontChoice
import com.wenking.samoyedmusic.feature.settings.LyricSizeLevel
import com.wenking.samoyedmusic.feature.settings.PageLyricsTypographyPreference

class PageLyricsPresentationPreferenceStore(context: Context) {
    private val preferences = context.applicationContext.getSharedPreferences(PREFERENCES_NAME, Context.MODE_PRIVATE)

    fun read(): PageLyricsTypographyPreference = PageLyricsTypographyPreference(
        font = decodeFont(preferences.getString(KEY_FONT, null)),
        size = decodeSize(preferences.getString(KEY_SIZE, null)),
    )

    fun setFont(font: LyricFontChoice) {
        preferences.edit().putString(KEY_FONT, encodeFont(font)).apply()
    }

    fun setSize(size: LyricSizeLevel) {
        preferences.edit().putString(KEY_SIZE, encodeSize(size)).apply()
    }

    companion object {
        internal const val PREFERENCES_NAME = "page_lyrics_presentation_preferences"
        internal const val KEY_FONT = "font"
        internal const val KEY_SIZE = "size"

        private fun encodeFont(font: LyricFontChoice): String = when (font) {
            LyricFontChoice.FollowDefault -> "follow_default"
            LyricFontChoice.SystemSans -> "system_sans"
            LyricFontChoice.SystemSerif -> "system_serif"
            LyricFontChoice.SystemMonospace -> "system_monospace"
        }

        private fun decodeFont(value: String?): LyricFontChoice = when (value) {
            "follow_default" -> LyricFontChoice.FollowDefault
            "system_sans" -> LyricFontChoice.SystemSans
            "system_serif" -> LyricFontChoice.SystemSerif
            "system_monospace" -> LyricFontChoice.SystemMonospace
            else -> LyricFontChoice.FollowDefault
        }

        private fun encodeSize(size: LyricSizeLevel): String = when (size) {
            LyricSizeLevel.Tiny -> "tiny"
            LyricSizeLevel.VerySmall -> "very_small"
            LyricSizeLevel.Small -> "small"
            LyricSizeLevel.Standard -> "standard"
            LyricSizeLevel.Large -> "large"
            LyricSizeLevel.VeryLarge -> "very_large"
            LyricSizeLevel.Huge -> "huge"
        }

        private fun decodeSize(value: String?): LyricSizeLevel = when (value) {
            "tiny" -> LyricSizeLevel.Tiny
            "very_small" -> LyricSizeLevel.VerySmall
            "small" -> LyricSizeLevel.Small
            "standard" -> LyricSizeLevel.Standard
            "large" -> LyricSizeLevel.Large
            "very_large" -> LyricSizeLevel.VeryLarge
            "huge" -> LyricSizeLevel.Huge
            else -> LyricSizeLevel.Standard
        }
    }
}
