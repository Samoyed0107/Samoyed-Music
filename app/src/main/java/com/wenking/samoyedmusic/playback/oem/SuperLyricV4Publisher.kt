// Isolated original adapter for SuperLyricApi 4.0 (library-linked, no copied SDK).
// Sender does not register a Binder service or start a second Player/MediaSession.
// Existing receiver service may be absent; playback must never depend on it.
package com.wenking.samoyedmusic.playback.oem

import com.hchen.superlyricapi.SuperLyric
import com.hchen.superlyricapi.Publisher
import com.hchen.superlyricapi.model.Lyric
import com.hchen.superlyricapi.model.Line
import com.hchen.superlyricapi.model.Word
import com.wenking.samoyedmusic.feature.player.TimedLyricLine

internal fun buildSuperLyricDocument(
    mediaId: String,
    title: String,
    artist: String,
    album: String?,
    durationMs: Long?,
    source: List<TimedLyricLine>,
    includeWords: Boolean = true,
    includeTranslation: Boolean = true,
    includePhonetic: Boolean = true,
): Lyric? {
    if (mediaId.isBlank() || title.isBlank()) return null
    val sorted = source.filter { it.startPositionMs >= 0L && it.text.isNotBlank() }
        .sortedBy { it.startPositionMs }
    if (sorted.isEmpty()) return null
    val endOfTrack = durationMs?.takeIf { it > 0L } ?: 0L
    val lines = sorted.mapIndexed { index, sourceLine ->
            val start = sourceLine.startPositionMs
            val words = if (!includeWords) {
                emptyList()
            } else {
                sourceLine.words.mapNotNull { word ->
                    if (word.text.isBlank() || word.offsetMs < 0L || word.durationMs < 0L ||
                        start > Long.MAX_VALUE - word.offsetMs) return@mapNotNull null
                    val begin = start + word.offsetMs
                    if (begin > Long.MAX_VALUE - word.durationMs) return@mapNotNull null
                    Word(word.text, begin, begin + word.durationMs)
                }
            }
            val knownEnd = sourceLine.lineDurationMs
                ?.takeIf { it >= 0L && start <= Long.MAX_VALUE - it }
                ?.let { start + it }
                ?: sorted.getOrNull(index + 1)?.startPositionMs
                ?: endOfTrack.takeIf { it >= start }
                ?: start
            val end = maxOf(knownEnd, words.maxOfOrNull { it.end } ?: start)
            Line(
                sourceLine.text,
                start,
                end,
                words.takeIf { it.isNotEmpty() },
                if (includeTranslation) sourceLine.translation else null,
                if (includePhonetic) sourceLine.romanization else null,
            )
        }
    return Lyric(mediaId, title, artist, album.orEmpty(), endOfTrack, lines)
}

internal object SuperLyricV4Publisher {
    fun publish(
        mediaId: String,
        title: String,
        artist: String,
        album: String?,
        durationMs: Long?,
        source: List<TimedLyricLine>,
        includeWords: Boolean = true,
        includeTranslation: Boolean = true,
        includePhonetic: Boolean = true,
    ): Publisher.PublishResult {
        val document = buildSuperLyricDocument(
            mediaId,
            title,
            artist,
            album,
            durationMs,
            source,
            includeWords = includeWords,
            includeTranslation = includeTranslation,
            includePhonetic = includePhonetic,
        ) ?: return Publisher.PublishResult.REJECTED
        return runCatching {
            SuperLyric.publisher().publish(document)
        }.getOrElse { Publisher.PublishResult.SERVICE_UNAVAILABLE }
    }

    fun clear() {
        runCatching { SuperLyric.publisher().clear() }
    }
}
