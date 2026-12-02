package com.wenking.samoyedmusic.feature.player

import com.wenking.samoyedmusic.core.model.AudioQuality
import com.wenking.samoyedmusic.core.model.PlaybackAccess
import com.wenking.samoyedmusic.core.model.Song
import com.wenking.samoyedmusic.core.remote.RemoteDataResult
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LyricsDisplayContractTest {
    private fun timed(vararg rows: TimedLyricLine) = LyricsContent.Timed(rows.toList())

    @Test
    fun japaneseActualProviderLayersYieldTwoButtonsButInitiallyOnlyOriginal() {
        val source = timed(
            TimedLyricLine(
                text = "君と夏の終わり",
                startPositionMs = 800L,
                romanization = "kimi to natsu no owari",
                translation = "与你一起度过的夏末",
                lineDurationMs = 2_000L,
                words = listOf(TimedLyricWord("君と", 0L, 300L)),
            ),
        )
        val capability = source.displayCapabilities()
        assertEquals(LyricsPrimaryScript.KANA_PRESENT, capability.primaryScript)
        assertTrue(capability.translation)
        assertTrue(capability.romanization)

        val default = source.forDisplayMode(LyricsDisplayMode.ORIGINAL) as LyricsContent.Timed
        assertNull(default.lines[0].translation)
        assertNull(default.lines[0].romanization)
        assertEquals(source.lines[0].words, default.lines[0].words)
        assertEquals(source.lines[0].lineDurationMs, default.lines[0].lineDurationMs)

        val roman = source.forDisplayMode(LyricsDisplayMode.ROMANIZATION) as LyricsContent.Timed
        assertEquals("kimi to natsu no owari", roman.lines[0].romanization)
        assertNull(roman.lines[0].translation)
        val trans = source.forDisplayMode(LyricsDisplayMode.TRANSLATION) as LyricsContent.Timed
        assertEquals("与你一起度过的夏末", trans.lines[0].translation)
        assertNull(trans.lines[0].romanization)
    }

    @Test
    fun threeStateSelectionIsExclusiveAndRepeatedTapClearsSelection() {
        val available = LyricsDisplayCapabilities(translation = true, romanization = true)
        val none = LyricsDisplaySelection()
        val roman = none.toggle(LyricsDisplayMode.ROMANIZATION, available)
        assertEquals(LyricsDisplayMode.ROMANIZATION, roman.mode)
        val trans = roman.toggle(LyricsDisplayMode.TRANSLATION, available)
        assertEquals(LyricsDisplayMode.TRANSLATION, trans.mode)
        assertEquals(LyricsDisplaySelection(), trans.toggle(LyricsDisplayMode.TRANSLATION, available))
        assertEquals(LyricsDisplaySelection(), roman.toggle(LyricsDisplayMode.ROMANIZATION, available))
        assertEquals(LyricsDisplaySelection(), trans.toggle(LyricsDisplayMode.ORIGINAL, available))
    }

    @Test
    fun englishWithTranslationShowsOnlyTranslationAndIgnoresRomanization() {
        val source = timed(
            TimedLyricLine(
                text = "I'm coming home",
                startPositionMs = 1_000,
                romanization = "I'm coming home",
                translation = "我回家了",
            ),
        )
        val available = source.displayCapabilities()
        assertEquals(LyricsPrimaryScript.LATIN_ONLY, available.primaryScript)
        assertTrue(available.translation)
        assertFalse(available.romanization)
        assertEquals(LyricsDisplaySelection(), LyricsDisplaySelection().toggle(LyricsDisplayMode.ROMANIZATION, available))
        val chosen = LyricsDisplaySelection().toggle(LyricsDisplayMode.TRANSLATION, available)
        assertEquals("我回家了", (source.forDisplayMode(chosen.mode) as LyricsContent.Timed).lines[0].translation)
    }

    @Test
    fun chineseLyricsWithoutActualAuxiliaryLayersExposeNoButtons() {
        val source = timed(TimedLyricLine("我伸出手你握住我", 12_000L))
        val available = source.displayCapabilities()
        assertEquals(LyricsPrimaryScript.HAN_ONLY, available.primaryScript)
        assertFalse(available.translation)
        assertFalse(available.romanization)
        assertEquals(LyricsDisplayMode.ORIGINAL, LyricsDisplaySelection(LyricsDisplayMode.TRANSLATION).resolved(available))
    }

    @Test
    fun auxiliaryWhoseTextEqualsOriginalIsNotASelectableCapability() {
        val source = timed(TimedLyricLine("Hello world", 5_000, translation = " hello   world "))
        assertFalse(source.displayCapabilities().translation)
    }

    @Test
    fun partialProviderLayerOnlyRendersOnTheRowsThatActuallyHaveIt() {
        val source = timed(
            TimedLyricLine("I am home", 1_000, translation = "我到家了"),
            TimedLyricLine("This is true", 2_000),
        )
        assertTrue(source.displayCapabilities().translation)
        val result = source.forDisplayMode(LyricsDisplayMode.TRANSLATION) as LyricsContent.Timed
        assertEquals("我到家了", result.lines[0].translation)
        assertNull(result.lines[1].translation)
    }

    @Test
    fun loadingPlainTextAndUnavailableNeverExposeFakeChoices() {
        assertFalse(LyricsContent.None.displayCapabilities().translation)
        assertFalse(LyricsContent.PlainText(listOf("Hello")).displayCapabilities().romanization)
        val source = timed(TimedLyricLine("Hello", 0, translation = "你好"))
        assertEquals(source.lines.single().startPositionMs,
            (source.forDisplayMode(LyricsDisplayMode.ORIGINAL) as LyricsContent.Timed).lines.single().startPositionMs)
    }

    @Test
    fun existingRootLyricsOwnerKeepsModeAcrossScreensAndResetsWhenSongChanges() {
        val owner = PlayerLyrics(
            repository = PlayerLyricsRepository { RemoteDataResult.Success(LyricsContent.None) },
            requestScope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined),
        )
        owner.acceptCurrentSong(song("song-001"))
        val available = owner.displayCapabilities
        assertTrue(available.translation) // Existing catalog song-001 has a verified translation line.
        val initial = (owner.state as PlayerLyricsLoadState.Content).lyrics as LyricsContent.Timed
        assertTrue(initial.lines.all { it.translation == null })
        owner.toggleDisplayMode(LyricsDisplayMode.TRANSLATION)
        assertEquals(LyricsDisplayMode.TRANSLATION, owner.displayMode)
        val translated = (owner.state as PlayerLyricsLoadState.Content).lyrics as LyricsContent.Timed
        assertTrue(translated.lines.any { it.translation != null })
        owner.toggleDisplayMode(LyricsDisplayMode.TRANSLATION)
        assertEquals(LyricsDisplayMode.ORIGINAL, owner.displayMode)
        owner.toggleDisplayMode(LyricsDisplayMode.TRANSLATION)
        owner.acceptCurrentSong(song("song-002"))
        assertEquals(LyricsDisplayMode.ORIGINAL, owner.displayMode)
        assertTrue(((owner.state as PlayerLyricsLoadState.Content).lyrics as LyricsContent.Timed)
            .lines.all { it.translation == null })
    }

    @Test
    fun hanOnlyChineseAndKanjiJapaneseWithRomanizationEnableRomanizationMode() {
        val chinesePinyin = timed(
            TimedLyricLine(
                text = "你好世界",
                startPositionMs = 1_000L,
                romanization = "ni hao shi jie",
            ),
        )
        val chineseCap = chinesePinyin.displayCapabilities()
        assertEquals(LyricsPrimaryScript.HAN_ONLY, chineseCap.primaryScript)
        assertTrue(chineseCap.romanization)
        assertFalse(chineseCap.translation)
        assertNull((chinesePinyin.forDisplayMode(LyricsDisplayMode.ORIGINAL) as LyricsContent.Timed).lines[0].romanization)
        assertEquals(
            "ni hao shi jie",
            (chinesePinyin.forDisplayMode(LyricsDisplayMode.ROMANIZATION) as LyricsContent.Timed).lines[0].romanization,
        )

        val kanjiJapanese = timed(
            TimedLyricLine(
                text = "夜空星光",
                startPositionMs = 2_000L,
                romanization = "yozora hoshikage",
                translation = "夜空星光译文",
            ),
        )
        val kanjiCap = kanjiJapanese.displayCapabilities()
        assertEquals(LyricsPrimaryScript.HAN_ONLY, kanjiCap.primaryScript)
        assertTrue(kanjiCap.romanization)
        assertTrue(kanjiCap.translation)
    }

    @Test
    fun mixedScriptLyricsRequireNonLatinLineForRomanizationCapability() {
        val englishOnlyRomanized = timed(
            TimedLyricLine(text = "中文副歌", startPositionMs = 1_000L),
            TimedLyricLine(text = "Baby tonight", startPositionMs = 2_000L, romanization = "ba by to night"),
        )
        val cap = englishOnlyRomanized.displayCapabilities()
        assertEquals(LyricsPrimaryScript.MIXED_OR_UNKNOWN, cap.primaryScript)
        assertFalse(cap.romanization)

        val mixedWithNonLatinRomanized = timed(
            TimedLyricLine(text = "中文副歌", startPositionMs = 1_000L, romanization = "zhong wen fu ge"),
            TimedLyricLine(text = "Baby tonight", startPositionMs = 2_000L, romanization = "ba by to night"),
        )
        assertTrue(mixedWithNonLatinRomanized.displayCapabilities().romanization)
        val rendered = mixedWithNonLatinRomanized.forDisplayMode(LyricsDisplayMode.ROMANIZATION) as LyricsContent.Timed
        assertEquals("zhong wen fu ge", rendered.lines[0].romanization)
        assertNull(rendered.lines[1].romanization)
    }

    private fun song(id: String) = Song(
        id = id,
        hash = null,
        title = "Test song",
        artist = "Test artist",
        album = null,
        artworkUrl = null,
        durationMs = null,
        quality = AudioQuality.Unknown,
        playbackAccess = PlaybackAccess.Free,
    )
}
