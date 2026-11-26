package com.wenking.samoyedmusic.feature.player

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign

internal data class KaraokeSegment(
    val start: Int,
    val end: Int,
    val offsetMs: Long,
    val durationMs: Long,
)

internal fun karaokeSegments(words: List<TimedLyricWord>): List<KaraokeSegment> {
    var cursor = 0
    return words.map { word ->
        val segment = KaraokeSegment(cursor, cursor + word.text.length, word.offsetMs, word.durationMs)
        cursor = segment.end
        segment
    }
}

internal fun karaokeSegmentFraction(
    timeMs: Long,
    lineStartMs: Long,
    segment: KaraokeSegment,
): Float {
    val start = lineStartMs + segment.offsetMs
    if (timeMs <= start) return 0f
    if (segment.durationMs <= 0L) return 1f
    return ((timeMs - start).toDouble() / segment.durationMs.toDouble()).toFloat().coerceIn(0f, 1f)
}

private data class KaraokeGlyph(val box: Rect, val segment: Int, val relativeIndex: Int, val length: Int)

private fun measureGlyphs(layout: TextLayoutResult, segments: List<KaraokeSegment>): List<KaraokeGlyph> {
    val limit = layout.layoutInput.text.length
    return buildList {
        segments.forEachIndexed { index, segment ->
            val stop = segment.end.coerceAtMost(limit)
            val count = (stop - segment.start).coerceAtLeast(0)
            for (offset in segment.start until stop) {
                add(KaraokeGlyph(layout.getBoundingBox(offset), index, offset - segment.start, count))
            }
        }
    }
}

/**
 * One full-line Text layout, fixed font metrics, one cached glyph map, and
 * ONE active-color overdraw. KRC clips progress within each word without
 * making individual Text children (which caused the long-English-word vertical
 * column). LRC-only lyrics retain their existing line-level presentation.
 *
 * Inspiration: Android Compose TextLayoutResult/drawWithCache idioms and the
 * Apache-2.0 AMLV project's lightweight line motion. This implementation
 * does not copy AMLV KRC logic (AMLV supports LRC, not KRC).
 */
@Composable
internal fun StableKaraokeText(
    words: List<TimedLyricWord>,
    lineStartMs: Long,
    framePosition: State<Long>,
    activeColor: Color,
    inactiveColor: Color,
    textStyle: TextStyle,
    textAlign: TextAlign,
    modifier: Modifier = Modifier,
) {
    val text = remember(words) { words.joinToString(separator = "") { it.text } }
    val segments = remember(words) { karaokeSegments(words) }
    var layout by remember(text, textStyle, textAlign) { mutableStateOf<TextLayoutResult?>(null) }
    Text(
        text = text,
        style = textStyle.copy(color = inactiveColor, fontWeight = FontWeight.SemiBold),
        textAlign = textAlign,
        // No time-dependent style, width, weight or line height; font layout is stable.
        onTextLayout = { measured -> if (layout != measured) layout = measured },
        modifier = modifier.fillMaxWidth().drawWithCache {
            val measured = layout
            val glyphs = if (measured != null) measureGlyphs(measured, segments) else emptyList()
            val paintPath = Path()
            onDrawWithContent {
                drawContent()
                if (measured != null && glyphs.isNotEmpty()) {
                    // State is READ ONLY in draw phase; it does not invalidate layout.
                    val timeMs = framePosition.value
                    val fill = segments.map { karaokeSegmentFraction(timeMs, lineStartMs, it) }
                    paintPath.reset()
                    for (glyph in glyphs) {
                        val amount = (fill[glyph.segment] * glyph.length - glyph.relativeIndex)
                            .coerceIn(0f, 1f)
                        if (amount <= 0f) continue
                        val rect = glyph.box
                        if (rect.width <= 0f || rect.height <= 0f) continue
                        paintPath.addRect(Rect(rect.left, rect.top, rect.left + rect.width * amount, rect.bottom))
                    }
                    clipPath(paintPath) {
                        drawText(measured, color = activeColor)
                    }
                }
            }
        },
    )
}
