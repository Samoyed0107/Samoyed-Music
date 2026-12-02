package com.wenking.samoyedmusic.feature.player

import androidx.compose.runtime.Immutable

/**
 * This is a *display* choice, not a provider/lyrics lookup option.
 * A single shared PlayerLyrics owner supplies it to both G04 and G05.
 */
enum class LyricsDisplayMode {
    ORIGINAL,
    ROMANIZATION,
    TRANSLATION,
}

/**
 * A script hint derived only from the actual original lyric text. It is not
 * a provider language code, and HAN_ONLY cannot distinguish Chinese lyrics
 * from Japanese lyrics written entirely with kanji.
 */
enum class LyricsPrimaryScript {
    KANA_PRESENT,
    HANGUL_PRESENT,
    HAN_ONLY,
    LATIN_ONLY,
    MIXED_OR_UNKNOWN,
}

@Immutable
data class LyricsDisplayCapabilities(
    val translation: Boolean = false,
    val romanization: Boolean = false,
    val primaryScript: LyricsPrimaryScript = LyricsPrimaryScript.MIXED_OR_UNKNOWN,
) {
    fun supports(mode: LyricsDisplayMode): Boolean = when (mode) {
        LyricsDisplayMode.ORIGINAL -> true
        LyricsDisplayMode.ROMANIZATION -> romanization
        LyricsDisplayMode.TRANSLATION -> translation
    }
}

@Immutable
data class LyricsDisplaySelection(
    val mode: LyricsDisplayMode = LyricsDisplayMode.ORIGINAL,
) {
    /**
     * One active option at most. Tapping the already-selected option returns
     * to original lyrics; tapping an unavailable option does nothing.
     */
    fun toggle(requested: LyricsDisplayMode, available: LyricsDisplayCapabilities): LyricsDisplaySelection {
        if (requested == LyricsDisplayMode.ORIGINAL) return LyricsDisplaySelection()
        if (!available.supports(requested)) return this
        return LyricsDisplaySelection(
            if (mode == requested) LyricsDisplayMode.ORIGINAL else requested,
        )
    }

    fun resolved(available: LyricsDisplayCapabilities): LyricsDisplayMode =
        mode.takeIf(available::supports) ?: LyricsDisplayMode.ORIGINAL
}

fun LyricsContent.displayCapabilities(): LyricsDisplayCapabilities {
    val timed = this as? LyricsContent.Timed ?: return LyricsDisplayCapabilities()
    val script = primaryLyricScript(timed.lines.joinToString(" ") { it.text })
    val translation = timed.lines.any { line ->
        line.translation.isMeaningfulAuxiliaryTo(line.text)
    }
    // Romanization of already-Latin original text is not a meaningful
    // additional rendering; any non-Latin script (including HAN_ONLY for
    // Chinese, Cantonese, or kanji-only Japanese) exposes romanization when
    // actual meaningful auxiliary text is supplied on a non-Latin line.
    val romanization = script != LyricsPrimaryScript.LATIN_ONLY &&
        timed.lines.any { line ->
            line.romanization.isMeaningfulAuxiliaryTo(line.text) && containsNonLatinLetter(line.text)
        }
    return LyricsDisplayCapabilities(
        translation = translation,
        romanization = romanization,
        primaryScript = script,
    )
}

/**
 * Keep original text, word timing and seek timestamps intact. Drop only
 * *rendered* auxiliary text for non-selected modes; raw provider content
 * remains retained by PlayerLyrics for later toggles.
 */
fun LyricsContent.forDisplayMode(mode: LyricsDisplayMode): LyricsContent {
    val timed = this as? LyricsContent.Timed ?: return this
    val available = timed.displayCapabilities()
    val resolved = mode.takeIf(available::supports) ?: LyricsDisplayMode.ORIGINAL
    return LyricsContent.Timed(
        timed.lines.map { line ->
            line.copy(
                translation = line.translation
                    .takeIf { resolved == LyricsDisplayMode.TRANSLATION && it.isMeaningfulAuxiliaryTo(line.text) },
                romanization = line.romanization
                    .takeIf {
                        resolved == LyricsDisplayMode.ROMANIZATION &&
                            containsNonLatinLetter(line.text) &&
                            it.isMeaningfulAuxiliaryTo(line.text)
                    },
            )
        },
    )
}

private fun String?.isMeaningfulAuxiliaryTo(original: String): Boolean {
    val secondary = this?.trim()?.takeIf(String::isNotEmpty) ?: return false
    return secondary.replace("\\s+".toRegex(), " ")
        .equals(original.trim().replace("\\s+".toRegex(), " "), ignoreCase = true).not()
}

private fun containsNonLatinLetter(text: String): Boolean = text.any { char ->
    char.isLetter() && Character.UnicodeScript.of(char.code) != Character.UnicodeScript.LATIN
}

private fun primaryLyricScript(original: String): LyricsPrimaryScript {
    var kana = false
    var hangul = false
    var han = false
    var latin = false
    var otherLetters = false
    for (char in original) {
        if (!char.isLetter()) continue
        when {
            char.code in 0x3040..0x30ff || char.code in 0xff66..0xff9f -> kana = true
            Character.UnicodeScript.of(char.code) == Character.UnicodeScript.HANGUL -> hangul = true
            Character.UnicodeScript.of(char.code) == Character.UnicodeScript.HAN -> han = true
            Character.UnicodeScript.of(char.code) == Character.UnicodeScript.LATIN -> latin = true
            else -> otherLetters = true
        }
    }
    return when {
        kana -> LyricsPrimaryScript.KANA_PRESENT
        hangul -> LyricsPrimaryScript.HANGUL_PRESENT
        han && !latin && !otherLetters -> LyricsPrimaryScript.HAN_ONLY
        latin && !han && !otherLetters -> LyricsPrimaryScript.LATIN_ONLY
        else -> LyricsPrimaryScript.MIXED_OR_UNKNOWN
    }
}
