// R2 isolated port draft; no changes have been made to production.
// Directly adapts Samoyed's existing TimedLyricLine to the Apache-2.0
// ColorOSLyricJsonEncoder archived in this folder.
package com.wenking.samoyedmusic.playback.oem

import com.wenking.samoyedmusic.feature.player.TimedLyricLine
import io.github.andrealtb.coloroslyrics.provider.core.model.TrackIdentity
import io.github.andrealtb.coloroslyrics.provider.core.publisher.ColorOSLyricJsonEncoder
import io.github.andrealtb.coloroslyrics.provider.parser.lrc.model.LyricWord
import io.github.andrealtb.coloroslyrics.provider.parser.lrc.model.RichLyricLine

internal object ColorOsLyricPort {
    fun encode(
        songId: String,
        title: String,
        artist: String,
        album: String?,
        durationMs: Long?,
        generation: Long,
        sourceLines: List<TimedLyricLine>,
        includeWords: Boolean = true,
        includeTranslation: Boolean = true,
    ): String? {
        val track = TrackIdentity(
            id = songId, title = title, artist = artist,
            album = album, durationMs = durationMs?.coerceAtLeast(0L) ?: 0L,
        )
        val rows = sourceLines.asSequence()
            .filter { it.startPositionMs >= 0L && it.text.isNotBlank() }
            .sortedBy { it.startPositionMs }
            .map { line ->
                val start = line.startPositionMs
                val candidateWords = if (!includeWords) {
                    emptyList()
                } else {
                    line.words.mapNotNull { word ->
                        if (word.text.isBlank() || word.offsetMs < 0L || word.durationMs < 0L ||
                            start > Long.MAX_VALUE - word.offsetMs
                        ) return@mapNotNull null
                        val begin = start + word.offsetMs
                        if (begin > Long.MAX_VALUE - word.durationMs) return@mapNotNull null
                        LyricWord(begin = begin, end = begin + word.durationMs,
                            duration = word.durationMs, text = word.text)
                    }
                }
                // Do not invent word times when the provider's order is unreliable.
                val validWords = candidateWords.takeIf { words ->
                    words.isNotEmpty() && words.zipWithNext().all { (a, b) -> a.begin <= b.begin }
                }.orEmpty()
                val measuredEnd = validWords.maxOfOrNull { it.end } ?: start
                val lineEnd = line.lineDurationMs
                    ?.takeIf { it >= 0L && start <= Long.MAX_VALUE - it }
                    ?.let { start + it }
                    ?: measuredEnd
                RichLyricLine(
                    begin = start,
                    end = maxOf(lineEnd, measuredEnd),
                    duration = (maxOf(lineEnd, measuredEnd) - start).coerceAtLeast(0L),
                    text = line.text,
                    words = validWords,
                    secondary = if (includeTranslation) line.translation else null,
                )
            }.toList()
        return ColorOSLyricJsonEncoder.encode(
            track = track,
            lines = rows,
            trackGeneration = generation,
            playerPackage = "com.wenking.samoyedmusic",
            includeWords = includeWords,
            includeTranslation = includeTranslation,
        )?.jsonValue
    }
}
