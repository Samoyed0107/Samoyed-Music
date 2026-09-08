package com.wenking.samoyedmusic.feature.search

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.dp

internal enum class SearchResultGlyph {
    Play,
    Pause,
    More,
    Equalizer,
    Sort,
    Filter,
}

@Composable
internal fun SearchResultArtwork(
    identity: String,
    modifier: Modifier = Modifier,
) {
    val palette = resultArtworkPalettes[(identity.hashCode() and Int.MAX_VALUE) % resultArtworkPalettes.size]
    Box(
        modifier = modifier
            .clip(RoundedCornerShape(9.dp))
            .background(Brush.linearGradient(palette)),
    ) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            drawCircle(
                color = Color.White.copy(alpha = 0.26f),
                radius = size.minDimension * 0.30f,
                center = Offset(size.width * 0.72f, size.height * 0.28f),
            )
            drawPath(
                path = Path().apply {
                    moveTo(0f, size.height * 0.76f)
                    lineTo(size.width * 0.34f, size.height * 0.48f)
                    lineTo(size.width * 0.60f, size.height * 0.70f)
                    lineTo(size.width, size.height * 0.42f)
                    lineTo(size.width, size.height)
                    lineTo(0f, size.height)
                    close()
                },
                color = Color(0xFF20304C).copy(alpha = 0.25f),
            )
        }
    }
}

@Composable
internal fun SearchResultIcon(
    glyph: SearchResultGlyph,
    tint: Color,
    modifier: Modifier = Modifier,
) {
    Canvas(modifier = modifier) {
        val strokeWidth = 1.8.dp.toPx()
        val width = size.width
        val height = size.height
        when (glyph) {
            SearchResultGlyph.Play -> drawPath(
                path = Path().apply {
                    moveTo(width * 0.34f, height * 0.22f)
                    lineTo(width * 0.78f, height * 0.50f)
                    lineTo(width * 0.34f, height * 0.78f)
                    close()
                },
                color = tint,
            )

            SearchResultGlyph.Pause -> {
                drawLine(
                    color = tint,
                    start = Offset(width * 0.38f, height * 0.24f),
                    end = Offset(width * 0.38f, height * 0.76f),
                    strokeWidth = strokeWidth * 1.8f,
                    cap = StrokeCap.Round,
                )
                drawLine(
                    color = tint,
                    start = Offset(width * 0.62f, height * 0.24f),
                    end = Offset(width * 0.62f, height * 0.76f),
                    strokeWidth = strokeWidth * 1.8f,
                    cap = StrokeCap.Round,
                )
            }

            SearchResultGlyph.More -> listOf(0.25f, 0.5f, 0.75f).forEach { x ->
                drawCircle(
                    color = tint,
                    radius = size.minDimension * 0.075f,
                    center = Offset(width * x, height * 0.5f),
                )
            }

            SearchResultGlyph.Equalizer -> listOf(
                0.30f to 0.48f,
                0.50f to 0.72f,
                0.70f to 0.58f,
            ).forEach { (x, barHeight) ->
                drawLine(
                    color = tint,
                    start = Offset(width * x, height * (0.5f - barHeight / 2f)),
                    end = Offset(width * x, height * (0.5f + barHeight / 2f)),
                    strokeWidth = strokeWidth,
                    cap = StrokeCap.Round,
                )
            }

            SearchResultGlyph.Sort -> {
                drawLine(
                    color = tint,
                    start = Offset(width * 0.30f, height * 0.24f),
                    end = Offset(width * 0.30f, height * 0.76f),
                    strokeWidth = strokeWidth,
                    cap = StrokeCap.Round,
                )
                drawLine(
                    color = tint,
                    start = Offset(width * 0.20f, height * 0.34f),
                    end = Offset(width * 0.30f, height * 0.24f),
                    strokeWidth = strokeWidth,
                    cap = StrokeCap.Round,
                )
                drawLine(
                    color = tint,
                    start = Offset(width * 0.30f, height * 0.24f),
                    end = Offset(width * 0.40f, height * 0.34f),
                    strokeWidth = strokeWidth,
                    cap = StrokeCap.Round,
                )
                drawLine(
                    color = tint,
                    start = Offset(width * 0.68f, height * 0.24f),
                    end = Offset(width * 0.68f, height * 0.76f),
                    strokeWidth = strokeWidth,
                    cap = StrokeCap.Round,
                )
                drawLine(
                    color = tint,
                    start = Offset(width * 0.58f, height * 0.66f),
                    end = Offset(width * 0.68f, height * 0.76f),
                    strokeWidth = strokeWidth,
                    cap = StrokeCap.Round,
                )
                drawLine(
                    color = tint,
                    start = Offset(width * 0.68f, height * 0.76f),
                    end = Offset(width * 0.78f, height * 0.66f),
                    strokeWidth = strokeWidth,
                    cap = StrokeCap.Round,
                )
            }

            SearchResultGlyph.Filter -> drawPath(
                path = Path().apply {
                    moveTo(width * 0.18f, height * 0.24f)
                    lineTo(width * 0.82f, height * 0.24f)
                    lineTo(width * 0.60f, height * 0.50f)
                    lineTo(width * 0.60f, height * 0.74f)
                    lineTo(width * 0.42f, height * 0.82f)
                    lineTo(width * 0.42f, height * 0.50f)
                    close()
                },
                color = tint,
                style = Stroke(
                    width = strokeWidth,
                    join = androidx.compose.ui.graphics.StrokeJoin.Round,
                ),
            )
        }
    }
}

internal fun formatSearchDuration(durationMs: Long?): String {
    val totalSeconds = (durationMs ?: 0L).coerceAtLeast(0L) / 1_000L
    return "%02d:%02d".format(totalSeconds / 60L, totalSeconds % 60L)
}

private val resultArtworkPalettes = listOf(
    listOf(Color(0xFFB46E63), Color(0xFFE4B49E)),
    listOf(Color(0xFF5C554E), Color(0xFFC9B89A)),
    listOf(Color(0xFF30343E), Color(0xFF9BA3B7)),
    listOf(Color(0xFF6E857E), Color(0xFFD7DDD0)),
    listOf(Color(0xFFC1975D), Color(0xFFF0DDB1)),
    listOf(Color(0xFF6C7784), Color(0xFFD1D7DA)),
    listOf(Color(0xFF9C5C69), Color(0xFFE4B5AA)),
    listOf(Color(0xFF596589), Color(0xFFC7CAE2)),
    listOf(Color(0xFF6D8F9C), Color(0xFFC6E1DF)),
)
