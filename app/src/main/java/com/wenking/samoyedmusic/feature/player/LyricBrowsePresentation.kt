package com.wenking.samoyedmusic.feature.player

import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.gestures.animateScrollBy
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyListLayoutInfo
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.wenking.samoyedmusic.R
import com.wenking.samoyedmusic.core.design.SoftMaterialLevel
import com.wenking.samoyedmusic.core.design.SoftRaisedBox
import com.wenking.samoyedmusic.feature.player.phone.apple.PhoneAppleGlassCircleButton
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
    appleGlass: Boolean = false,
    minimumHeight: Dp = 48.dp,
    compact: Boolean = false,
    trailingOnlyCandidateRail: Boolean = false,
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit,
) {
    val density = LocalDensity.current
    val fontScale = density.fontScale
    val timestampStyle = remember {
        TextStyle(
            fontSize = 12.sp,
            fontWeight = FontWeight.SemiBold,
        )
    }
    val textMeasurer = rememberTextMeasurer()
    val measuredTimestampDp = remember(fontScale, density.density, textMeasurer) {
        with(density) {
            textMeasurer.measure("59:59", style = timestampStyle).size.width.toDp()
        }
    }
    val railGap = 8.dp
    val trailingRailWidth = if (trailingOnlyCandidateRail) {
        maxOf(54.dp, maxOf(38.dp, measuredTimestampDp) + railGap + 4.dp)
    } else {
        0.dp
    }
    val effectiveMinHeight = if (trailingOnlyCandidateRail) {
        maxOf(minimumHeight, 42.dp + (18f * fontScale).dp)
    } else {
        minimumHeight
    }
    val gutter = if (compact) 52.dp else 68.dp

    Box(modifier = modifier.fillMaxWidth().heightIn(min = effectiveMinHeight)) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .then(
                    if (trailingOnlyCandidateRail) {
                        Modifier.padding(start = 0.dp, end = trailingRailWidth)
                    } else {
                        Modifier.padding(horizontal = gutter)
                    },
                ),
        ) {
            content()
        }
        if (isCandidate) {
            if (trailingOnlyCandidateRail) {
                Canvas(Modifier.matchParentSize()) {
                    val railLeft = size.width - trailingRailWidth.toPx()
                    val hairlineX = (railLeft + 2.dp.toPx()).coerceIn(0f, size.width)
                    drawLine(
                        color = accentColor.copy(alpha = 0.36f),
                        start = Offset(hairlineX, size.height * 0.22f),
                        end = Offset(hairlineX, size.height * 0.78f),
                        strokeWidth = 1.dp.toPx(),
                        cap = StrokeCap.Round,
                    )
                }
                Box(
                    modifier = Modifier.matchParentSize(),
                    contentAlignment = Alignment.CenterEnd,
                ) {
                    Column(
                        modifier = Modifier.width(trailingRailWidth - railGap),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(4.dp, Alignment.CenterVertically),
                    ) {
                        Text(
                            text = formatPlayerTime(lineStartMs),
                            color = accentColor,
                            style = timestampStyle,
                            textAlign = TextAlign.Center,
                            maxLines = 1,
                            softWrap = false,
                        )
                        AnchoredCandidatePlayButton(
                            lineStartMs = lineStartMs,
                            onCandidateActivated = onCandidateActivated,
                            accentColor = accentColor,
                            appleGlass = appleGlass,
                        )
                    }
                }
            } else {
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
                    AnchoredCandidatePlayButton(
                        lineStartMs = lineStartMs,
                        onCandidateActivated = onCandidateActivated,
                        accentColor = accentColor,
                        appleGlass = appleGlass,
                    )
                }
            }
        }
    }
}

@Composable
private fun AnchoredCandidatePlayButton(
    lineStartMs: Long,
    onCandidateActivated: () -> Unit,
    accentColor: Color,
    appleGlass: Boolean,
) {
    val playDescription = "从 ${formatPlayerTime(lineStartMs)} 播放"
    val playIcon: @Composable () -> Unit = {
        Icon(
            painter = painterResource(R.drawable.ic_native_play),
            contentDescription = null,
            tint = accentColor,
            modifier = Modifier.size(19.dp),
        )
    }
    if (appleGlass) {
        PhoneAppleGlassCircleButton(
            onClick = onCandidateActivated,
            contentDescription = playDescription,
            size = 38.dp,
            content = playIcon,
        )
    } else {
        val interactionSource = remember { MutableInteractionSource() }
        SoftRaisedBox(
            shape = CircleShape,
            level = SoftMaterialLevel.ControlCircle,
            interactionSource = interactionSource,
            modifier = Modifier.size(38.dp),
        ) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .clickable(
                        interactionSource = interactionSource,
                        indication = null,
                        role = Role.Button,
                        onClick = onCandidateActivated,
                    )
                    .semantics { contentDescription = playDescription },
                contentAlignment = Alignment.Center,
            ) {
                playIcon()
            }
        }
    }
}
