package com.wenking.samoyedmusic.feature.player

import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.animateScrollBy
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyListLayoutInfo
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.abs

/**
 * Focused lyric = item physically nearest the viewport midpoint, NOT the
 * middle item in visibleItemsInfo (a wrapped line can be three rows tall).
 * Shared by Native and Apple, for both input and post-scroll snapshots.
 */
internal fun focusedLyricIndex(layout: LazyListLayoutInfo): Int? {
    val viewportCenter = (layout.viewportStartOffset + layout.viewportEndOffset) / 2
    return layout.visibleItemsInfo.minByOrNull { item ->
        abs((item.offset + item.size / 2) - viewportCenter)
    }?.index
}

internal fun lyricFollowDistancePx(
    itemOffset: Int,
    itemHeight: Int,
    viewportStart: Int,
    viewportEnd: Int,
): Int = itemOffset + itemHeight / 2 - (viewportStart + viewportEnd) / 2

/**
 * One scrolling policy for both appearances. Short adjacent transitions use
 * the same eased motion; first attach/distant seeks snap instead of visibly
 * flying through the entire lyric list. User-input browse cancels this
 * coroutine via the caller's LaunchedEffect browsing key.
 */
internal suspend fun LazyListState.followLyricLine(
    index: Int,
    previousIndex: Int,
    largeJumpDistance: Int,
) {
    val viewport = layoutInfo
    val info = viewport.visibleItemsInfo.firstOrNull { it.index == index }
    val viewportHeight = (viewport.viewportEndOffset - viewport.viewportStartOffset).coerceAtLeast(0)
    val rowHeight = info?.size ?: viewport.visibleItemsInfo.firstOrNull()?.size ?: 0
    val centeredOffset = -((viewportHeight - rowHeight) / 2).coerceAtLeast(0)
    if (previousIndex < 0 || abs(index - previousIndex) > largeJumpDistance) {
        scrollToItem(index, centeredOffset)
    } else if (info != null) {
        val delta = lyricFollowDistancePx(
            info.offset, info.size, viewport.viewportStartOffset, viewport.viewportEndOffset,
        )
        if (delta != 0) {
            animateScrollBy(delta.toFloat(), animationSpec = tween(520, easing = FastOutSlowInEasing))
        }
    } else {
        animateScrollToItem(index, centeredOffset)
    }
}

/**
 * Stable lyric lane. Time, hairlines and explicit ▶ are OVERLAYS: their
 * appearance NEVER changes the width, line breaks or height of a lyric row.
 * Every row reserves identical gutters, including non-candidate rows.
 */
@Composable
internal fun AnchoredLyricRow(
    isCandidate: Boolean,
    lineStartMs: Long,
    onCandidateActivated: () -> Unit,
    accentColor: Color,
    contentColor: Color,
    minimumHeight: Dp = 48.dp,
    compact: Boolean = false,
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit,
) {
    val gutter = if (compact) 52.dp else 68.dp
    Box(modifier = modifier.fillMaxWidth().heightIn(min = minimumHeight)) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(horizontal = gutter),
        ) {
            content()
        }
        if (isCandidate) {
            Canvas(Modifier.matchParentSize()) {
                val y = size.height / 2f
                val side = gutter.toPx()
                val lineStart = 46.dp.toPx()
                val lineEnd = (side - 7.dp.toPx()).coerceAtLeast(lineStart)
                val rightStart = size.width - side + 7.dp.toPx()
                val rightEnd = size.width - 43.dp.toPx()
                val tone = accentColor.copy(alpha = .42f)
                if (lineEnd > lineStart) {
                    drawLine(tone, Offset(lineStart, y), Offset(lineEnd, y), 1.dp.toPx(), StrokeCap.Round)
                }
                if (rightEnd > rightStart) {
                    drawLine(tone, Offset(rightStart, y), Offset(rightEnd, y), 1.dp.toPx(), StrokeCap.Round)
                }
            }
            Row(
                modifier = Modifier.matchParentSize(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(
                    text = formatPlayerTime(lineStartMs),
                    color = accentColor,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold,
                    textAlign = TextAlign.Start,
                    maxLines = 1,
                    modifier = Modifier.width(gutter),
                )
                Surface(
                    onClick = onCandidateActivated,
                    shape = CircleShape,
                    color = contentColor.copy(alpha = .13f),
                    shadowElevation = 1.dp,
                    modifier = Modifier.size(38.dp).semantics {
                        contentDescription = "从 ${formatPlayerTime(lineStartMs)} 播放"
                    },
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Text("▶", color = accentColor, fontSize = 15.sp)
                    }
                }
            }
        }
    }
}
