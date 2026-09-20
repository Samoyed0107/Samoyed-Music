package com.wenking.samoyedmusic.feature.player

import android.content.Context
import com.wenking.samoyedmusic.feature.settings.LyricFontChoice
import com.wenking.samoyedmusic.feature.settings.LyricSizeLevel
import com.wenking.samoyedmusic.feature.settings.PageLyricsTypographyPreference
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
class PageLyricsPresentationPreferenceStoreTest {
    private lateinit var context: Context

    @Before
    fun setUp() {
        context = RuntimeEnvironment.getApplication()
        context.getSharedPreferences(PageLyricsPresentationPreferenceStore.PREFERENCES_NAME, Context.MODE_PRIVATE)
            .edit().clear().commit()
    }

    @After
    fun tearDown() {
        context.getSharedPreferences(PageLyricsPresentationPreferenceStore.PREFERENCES_NAME, Context.MODE_PRIVATE)
            .edit().clear().commit()
    }

    @Test
    fun defaultsAreFollowDefaultAndStandard() {
        assertEquals(
            PageLyricsTypographyPreference(LyricFontChoice.FollowDefault, LyricSizeLevel.Standard),
            PageLyricsPresentationPreferenceStore(context).read(),
        )
    }

    @Test
    fun persistsStableStringIdsAndReconstructionRestoresValues() {
        val store = PageLyricsPresentationPreferenceStore(context)
        store.setFont(LyricFontChoice.SystemSerif)
        store.setSize(LyricSizeLevel.VeryLarge)

        val raw = context.getSharedPreferences(PageLyricsPresentationPreferenceStore.PREFERENCES_NAME, Context.MODE_PRIVATE)
        assertEquals("system_serif", raw.getString(PageLyricsPresentationPreferenceStore.KEY_FONT, null))
        assertEquals("very_large", raw.getString(PageLyricsPresentationPreferenceStore.KEY_SIZE, null))
        assertFalse(raw.all.values.any { it is Int })

        assertEquals(
            PageLyricsTypographyPreference(LyricFontChoice.SystemSerif, LyricSizeLevel.VeryLarge),
            PageLyricsPresentationPreferenceStore(context).read(),
        )
    }

    @Test
    fun malformedFontFallsBackIndependently() {
        val raw = context.getSharedPreferences(PageLyricsPresentationPreferenceStore.PREFERENCES_NAME, Context.MODE_PRIVATE)
        raw.edit()
            .putString(PageLyricsPresentationPreferenceStore.KEY_FONT, "corrupt-font")
            .putString(PageLyricsPresentationPreferenceStore.KEY_SIZE, "huge")
            .commit()

        assertEquals(
            PageLyricsTypographyPreference(LyricFontChoice.FollowDefault, LyricSizeLevel.Huge),
            PageLyricsPresentationPreferenceStore(context).read(),
        )
    }

    @Test
    fun malformedSizeFallsBackIndependently() {
        val raw = context.getSharedPreferences(PageLyricsPresentationPreferenceStore.PREFERENCES_NAME, Context.MODE_PRIVATE)
        raw.edit()
            .putString(PageLyricsPresentationPreferenceStore.KEY_FONT, "system_monospace")
            .putString(PageLyricsPresentationPreferenceStore.KEY_SIZE, "corrupt-size")
            .commit()

        assertEquals(
            PageLyricsTypographyPreference(LyricFontChoice.SystemMonospace, LyricSizeLevel.Standard),
            PageLyricsPresentationPreferenceStore(context).read(),
        )
    }

    @Test
    fun storageIsAutoBackupEligibleSharedPreferencesNotNoBackupFiles() {
        val source = java.io.File(
            "src/main/java/com/wenking/samoyedmusic/feature/player/PageLyricsPresentationPreferenceStore.kt",
        ).readText()

        assertTrue(source.contains("getSharedPreferences"))
        assertFalse(source.contains("noBackupFilesDir"))
    }
}
