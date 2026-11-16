package com.wenking.samoyedmusic.core.design

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import kotlin.math.sign
import kotlin.math.roundToInt

internal fun selectionIndicatorBounds(
    item: Rect?, width: Float? = null, height: Float? = null, bottomInset: Float = 0f,
): Rect? {
    if (item == null || !listOf(item.left, item.top, item.right, item.bottom).all(Float::isFinite) ||
        item.width <= 0f || item.height <= 0f) return null
    val w = (width ?: item.width).coerceIn(0f, item.width)
    val h = (height ?: item.height).coerceIn(0f, item.height)
    return Rect(item.center.x - w / 2f, item.bottom - bottomInset - h,
        item.center.x + w / 2f, item.bottom - bottomInset)
}

internal fun selectionIndicatorInterpolate(from: Rect, to: Rect, fraction: Float): Rect {
    val progress = fraction.coerceIn(0f, 1f)
    return Rect(
        from.left + (to.left - from.left) * progress,
        from.top + (to.top - from.top) * progress,
        from.right + (to.right - from.right) * progress,
        from.bottom + (to.bottom - from.bottom) * progress,
    )
}

internal fun <T> selectionDirection(displayOrder: List<T>, previous: T, target: T): Int {
    val from = displayOrder.indexOf(previous)
    val to = displayOrder.indexOf(target)
    return if (from < 0 || to < 0) 0 else (to - from).sign
}

internal class MeasuredSelectionScope<T>(private val measure: (T, Rect?) -> Unit) {
    fun Modifier.selectionTarget(item: T): Modifier = composed {
        DisposableEffect(item) { onDispose { measure(item, null) } }
        onGloballyPositioned {
            val position = it.positionInRoot()
            measure(item, Rect(position.x, position.y, position.x + it.size.width, position.y + it.size.height))
        }
    }
}

/** One decoration follows actual item bounds, including scroll and responsive relayout. */
@Composable
internal fun <T> MeasuredSelection(
    selected: T,
    modifier: Modifier = Modifier,
    indicatorColor: Color = Color(0xFF00A8FF),
    indicatorShape: Shape = RoundedCornerShape(100.dp),
    indicatorWidth: Dp? = null,
    indicatorHeight: Dp? = 3.dp,
    bottomInset: Dp = 0.dp,
    indicatorBorder: BorderStroke? = null,
    indicatorBrush: Brush? = null,
    indicatorModifier: Modifier = Modifier,
    clipIndicatorToBounds: Boolean = true,
    itemBackground: ((T) -> Color)? = null,
    itemBorder: ((T) -> BorderStroke?)? = null,
    indicatorFollow: Triple<T, T, Float>? = null,
    content: @Composable MeasuredSelectionScope<T>.() -> Unit,
) {
    val bounds = remember { mutableStateMapOf<T, Rect>() }
    var origin by remember { mutableStateOf(Offset.Zero) }
    val scope = remember { MeasuredSelectionScope<T> { key, rect -> if (rect == null) bounds.remove(key) else bounds[key] = rect } }
    val density = LocalDensity.current
    val measured = bounds[selected]?.translate(-origin)
    val target = with(density) {
        val w = indicatorWidth?.toPx()
        val h = indicatorHeight?.toPx()
        val inset = bottomInset.toPx()
        val fallback = selectionIndicatorBounds(measured, w, h, inset)
        val follow = indicatorFollow
        if (follow == null) fallback else {
            val first = selectionIndicatorBounds(bounds[follow.first]?.translate(-origin), w, h, inset)
            val second = selectionIndicatorBounds(bounds[follow.second]?.translate(-origin), w, h, inset)
            if (first == null || second == null) fallback else {
                selectionIndicatorInterpolate(first, second, follow.third)
            }
        }
    }
    val color by animateColorAsState(indicatorColor, tween(180), label = "selectionDecorationColor")
    Box(
        modifier
            .then(if (clipIndicatorToBounds) Modifier.clipToBounds() else Modifier)
            .onGloballyPositioned { origin = it.positionInRoot() },
    ) {
        if (itemBackground != null) {
            bounds.forEach { (key, rootRect) ->
                val rect = rootRect.translate(-origin)
                if (rect.width > 0f && rect.height > 0f) {
                    val border = itemBorder?.invoke(key)
                    Box(Modifier.offset { IntOffset(rect.left.roundToInt(), rect.top.roundToInt()) }
                        .size(with(density) { rect.width.toDp() }, with(density) { rect.height.toDp() })
                        .background(itemBackground(key), indicatorShape)
                        .then(if (border == null) Modifier else Modifier.border(border, indicatorShape)))
                }
            }
        }
        if (target != null) {
            // animate*AsState retargets from the current frame, so rapid taps never queue old destinations.
            val animatedLeft by animateFloatAsState(target.left, tween(180, easing = FastOutSlowInEasing), label = "selectionX")
            val animatedTop by animateFloatAsState(target.top, tween(180, easing = FastOutSlowInEasing), label = "selectionY")
            val animatedWidth by animateFloatAsState(target.width, tween(180, easing = FastOutSlowInEasing), label = "selectionWidth")
            val animatedHeight by animateFloatAsState(target.height, tween(180, easing = FastOutSlowInEasing), label = "selectionHeight")
            val left = if (indicatorFollow == null) animatedLeft else target.left
            val top = if (indicatorFollow == null) animatedTop else target.top
            val width = if (indicatorFollow == null) animatedWidth else target.width
            val height = if (indicatorFollow == null) animatedHeight else target.height
            Box(Modifier.offset { IntOffset(left.roundToInt(), top.roundToInt()) }
                .size(with(density) { width.toDp() }, with(density) { height.toDp() })
                .then(indicatorModifier)
                .then(if (indicatorBrush == null) Modifier.background(color, indicatorShape)
                    else Modifier.background(indicatorBrush, indicatorShape))
                .then(if (indicatorBorder == null) Modifier else Modifier.border(indicatorBorder, indicatorShape)))
        }
        scope.content()
    }
}

@Composable
internal fun selectionLabelColor(selected: Boolean, active: Color, inactive: Color): Color =
    animateColorAsState(if (selected) active else inactive, tween(180), label = "selectionLabel").value

/** Moves only the current visual subtree; business/data owners are never duplicated or keyed. */
@Composable
internal fun Modifier.tabContentMotion(displayIndex: Int): Modifier {
    val progress = remember { Animatable(1f) }
    var previous by remember { mutableStateOf(displayIndex) }
    var direction by remember { mutableStateOf(0) }
    val distance = with(LocalDensity.current) { 10.dp.toPx() }
    LaunchedEffect(displayIndex) {
        if (displayIndex != previous) {
            direction = (displayIndex - previous).sign
            previous = displayIndex
            progress.snapTo(0f)
            progress.animateTo(1f, tween(180, easing = FastOutSlowInEasing))
        }
    }
    // A settled page needs no retained layer. Observe only this boundary in composition;
    // frame-by-frame progress continues to be read in the draw-phase layer block.
    val moving by remember { derivedStateOf { progress.value < 1f } }
    return if (!moving) this else graphicsLayer {
        translationX = direction * distance * (1f - progress.value)
        alpha = .88f + .12f * progress.value
    }
}
