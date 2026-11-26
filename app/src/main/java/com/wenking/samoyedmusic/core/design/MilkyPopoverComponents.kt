package com.wenking.samoyedmusic.core.design

import android.graphics.BlurMaskFilter
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.addOutline
import androidx.compose.ui.graphics.asAndroidPath
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.PopupPositionProvider

/**
 * Shared Stage A/B tokens for P3 near-opaque cool milky-white popovers and P2 cyan radio markers.
 * Kept isolated from [SoftRaisedBox] and [ComposePolishSurface] so existing fifth-batch surfaces
 * retain their exact defaults.
 */
@Immutable
object MilkyPopoverDefaults {
    val CornerRadius: Dp = 21.dp
    val BottomSheetTopCornerRadius: Dp = 24.dp
    val ShadowInset: Dp = 16.dp
    val ViewportMargin: Dp = 16.dp
    val VerticalAnchorGap: Dp = 6.dp
    val MinimumRowHeight: Dp = 48.dp
    val RadioIndicatorSize: Dp = 23.dp
    val TinyWindowMinWidth: Dp = 220.dp
    val TinyWindowMinHeight: Dp = 200.dp

    val FillTop: Color = Color(0xFEFFFFFF)
    val FillBottom: Color = Color(0xFCF5F8FC)
    val SheetContainerColor: Color = Color(0xFEFAFBFD)

    val RimTopHighlight: Color = Color(0xF5FFFFFF)
    val RimBottomEdge: Color = Color(0x52C8D5E4)
    val BorderWidth: Dp = 0.9.dp
    val TopSheenAlpha: Float = 0.72f

    val ShadowColor: Color = Color(0xFF1E324B)
    val AmbientShadowAlpha: Float = 0.125f
    val AmbientShadowBlur: Dp = 10.5.dp
    val AmbientShadowOffsetY: Dp = 4.dp
    val ContactShadowAlpha: Float = 0.055f
    val ContactShadowBlur: Dp = 3.5.dp
    val ContactShadowOffsetY: Dp = 1.5.dp

    val DividerColor: Color = Color(0x1F64748B)
    val RowSelectedBackground: Color = Color(0x1200A8FF)
    val TextPrimary: Color = Color(0xFF141E2E)
    val TextSelected: Color = Color(0xFF009CEB)
    val TextSecondary: Color = Color(0xFF64748B)
    val TextDisabled: Color = Color(0xFF94A3B8)
    val DestructiveColor: Color = Color(0xFFD94B55)
    val DragHandleColor: Color = Color(0x3D64748B)

    val RadioSelectedTop: Color = Color(0xFF2CC2FF)
    val RadioSelectedBottom: Color = Color(0xFF009EF5)
    val RadioSelectedRimTop: Color = Color(0x45FFFFFF)
    val RadioSelectedRimBottom: Color = Color(0x1A0072B5)
    val RadioUnselectedTop: Color = Color(0xFFF6F8FB)
    val RadioUnselectedBottom: Color = Color(0xFFECEFF4)
    val RadioUnselectedRim: Color = Color(0xFFD8E0EA)
    val RadioDisabledFill: Color = Color(0xFFE8EDF3)
    val RadioDisabledRim: Color = Color(0xFFC5CFD9)
    val RadioDisabledSelectedFill: Color = Color(0xFF7CCDF5)
}

@Immutable
data class MilkyPopoverWindowBounds(
    val windowWidthDp: Dp,
    val windowHeightDp: Dp,
    val safeHorizontalWidthDp: Dp,
    val safeVerticalHeightDp: Dp,
) {
    val isTinyWindow: Boolean
        get() = windowWidthDp < MilkyPopoverDefaults.TinyWindowMinWidth ||
            windowHeightDp < MilkyPopoverDefaults.TinyWindowMinHeight

    fun maxCardWidth(preferredMax: Dp, fallbackFloor: Dp = 160.dp): Dp =
        preferredMax.coerceAtMost((safeHorizontalWidthDp - 8.dp).coerceAtLeast(fallbackFloor))

    fun maxCardHeight(fallbackFloor: Dp = 120.dp): Dp =
        (safeVerticalHeightDp - 16.dp).coerceAtLeast(fallbackFloor)
}

@Composable
fun rememberMilkyPopoverWindowBounds(): MilkyPopoverWindowBounds {
    val density = LocalDensity.current
    val configuration = LocalConfiguration.current
    val containerSize = LocalWindowInfo.current.containerSize
    val safeDrawing = WindowInsets.safeDrawing
    val layoutDirection = LocalLayoutDirection.current

    val windowWidthDp = with(density) {
        if (containerSize.width > 0) containerSize.width.toDp() else configuration.screenWidthDp.dp
    }
    val windowHeightDp = with(density) {
        if (containerSize.height > 0) containerSize.height.toDp() else configuration.screenHeightDp.dp
    }
    val marginPx = with(density) { MilkyPopoverDefaults.ViewportMargin.roundToPx() }
    val leftInsetPx = maxOf(marginPx, safeDrawing.getLeft(density, layoutDirection))
    val rightInsetPx = maxOf(marginPx, safeDrawing.getRight(density, layoutDirection))
    val topInsetPx = maxOf(marginPx, safeDrawing.getTop(density))
    val bottomInsetPx = maxOf(marginPx, safeDrawing.getBottom(density))

    val safeHorizontalWidthDp = with(density) {
        (with(density) { windowWidthDp.roundToPx() } - leftInsetPx - rightInsetPx)
            .coerceAtLeast(160.dp.roundToPx())
            .toDp()
    }
    val safeVerticalHeightDp = with(density) {
        (with(density) { windowHeightDp.roundToPx() } - topInsetPx - bottomInsetPx)
            .coerceAtLeast(120.dp.roundToPx())
            .toDp()
    }
    return MilkyPopoverWindowBounds(
        windowWidthDp = windowWidthDp,
        windowHeightDp = windowHeightDp,
        safeHorizontalWidthDp = safeHorizontalWidthDp,
        safeVerticalHeightDp = safeVerticalHeightDp,
    )
}

/**
 * Single sculpted P3 milky-raised card container.
 * Uses [MilkyPopoverDefaults.ShadowInset] inside the Popup window so the soft directional shadow
 * breathes without clipping and without stacking duplicate Material Surface shadows.
 */
@Composable
fun MilkyRaisedPopoverCard(
    modifier: Modifier = Modifier,
    shape: Shape = RoundedCornerShape(MilkyPopoverDefaults.CornerRadius),
    includeShadowInset: Boolean = true,
    content: @Composable ColumnScope.() -> Unit,
) {
    val outerModifier = if (includeShadowInset) {
        Modifier.padding(MilkyPopoverDefaults.ShadowInset)
    } else {
        Modifier
    }
    Box(modifier = outerModifier) {
        Column(
            modifier = modifier
                .drawWithCache {
                    val outline = shape.createOutline(size, layoutDirection, this)
                    val outlinePath = Path().apply { addOutline(outline) }
                    val androidPath = outlinePath.asAndroidPath()
                    val ambientBlurPx = MilkyPopoverDefaults.AmbientShadowBlur.toPx()
                    val contactBlurPx = MilkyPopoverDefaults.ContactShadowBlur.toPx().coerceAtLeast(1.5f)
                    val ambientOffsetYPx = MilkyPopoverDefaults.AmbientShadowOffsetY.toPx()
                    val contactOffsetYPx = MilkyPopoverDefaults.ContactShadowOffsetY.toPx()

                    val ambientPaint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
                        style = android.graphics.Paint.Style.FILL
                        color = MilkyPopoverDefaults.ShadowColor
                            .copy(alpha = MilkyPopoverDefaults.AmbientShadowAlpha)
                            .toArgb()
                        if (ambientBlurPx > 0.5f) {
                            maskFilter = BlurMaskFilter(ambientBlurPx, BlurMaskFilter.Blur.NORMAL)
                        }
                    }
                    val contactPaint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
                        style = android.graphics.Paint.Style.FILL
                        color = MilkyPopoverDefaults.ShadowColor
                            .copy(alpha = MilkyPopoverDefaults.ContactShadowAlpha)
                            .toArgb()
                        if (contactBlurPx > 0.5f) {
                            maskFilter = BlurMaskFilter(contactBlurPx, BlurMaskFilter.Blur.NORMAL)
                        }
                    }
                    onDrawBehind {
                        drawIntoCanvas { canvas ->
                            val native = canvas.nativeCanvas
                            native.save()
                            native.translate(0f, ambientOffsetYPx)
                            native.drawPath(androidPath, ambientPaint)
                            native.restore()

                            native.save()
                            native.translate(0f, contactOffsetYPx)
                            native.drawPath(androidPath, contactPaint)
                            native.restore()
                        }
                    }
                }
                .clip(shape)
                .drawWithCache {
                    val outline = shape.createOutline(size, layoutDirection, this)
                    val outlinePath = Path().apply { addOutline(outline) }
                    val fillBrush = Brush.verticalGradient(
                        colors = listOf(
                            MilkyPopoverDefaults.FillTop,
                            MilkyPopoverDefaults.FillBottom,
                        ),
                    )
                    val sheenHeight = (size.height * 0.34f).coerceIn(12f, 30.dp.toPx())
                    val sheenBrush = Brush.verticalGradient(
                        colors = listOf(
                            Color.White.copy(alpha = MilkyPopoverDefaults.TopSheenAlpha),
                            Color.Transparent,
                        ),
                        startY = 0f,
                        endY = sheenHeight,
                    )
                    onDrawBehind {
                        drawRect(brush = fillBrush)
                        if (outline is Outline.Rounded || outline is Outline.Generic) {
                            clipPath(outlinePath) {
                                drawRect(
                                    brush = sheenBrush,
                                    size = Size(size.width, sheenHeight),
                                )
                            }
                        }
                    }
                }
                .border(
                    width = MilkyPopoverDefaults.BorderWidth,
                    brush = Brush.verticalGradient(
                        colors = listOf(
                            MilkyPopoverDefaults.RimTopHighlight,
                            MilkyPopoverDefaults.RimBottomEdge,
                        ),
                    ),
                    shape = shape,
                ),
            content = content,
        )
    }
}

/**
 * Shared P2 circular selection indicator (23dp):
 * - Selected: cyan-blue gradient circle + crisp vector white checkmark (no Unicode glyph).
 * - Unselected: soft milky-gray circle + subtle light-gray rim.
 * - Disabled: low-contrast muted indicator that stays clearly legible as non-interactive.
 */
@Composable
fun MilkyRadioIndicator(
    selected: Boolean,
    enabled: Boolean,
    modifier: Modifier = Modifier,
) {
    val sizeDp = MilkyPopoverDefaults.RadioIndicatorSize
    Box(
        modifier = modifier
            .size(sizeDp)
            .alpha(if (enabled) 1f else 0.68f),
        contentAlignment = Alignment.Center,
    ) {
        Canvas(modifier = Modifier.size(sizeDp)) {
            val radius = this.size.minDimension / 2f
            val center = Offset(this.size.width / 2f, this.size.height / 2f)
            when {
                selected && enabled -> {
                    drawCircle(
                        brush = Brush.verticalGradient(
                            colors = listOf(
                                MilkyPopoverDefaults.RadioSelectedTop,
                                MilkyPopoverDefaults.RadioSelectedBottom,
                            ),
                        ),
                        radius = radius,
                        center = center,
                    )
                    val rimWidth = 0.8.dp.toPx()
                    drawCircle(
                        brush = Brush.verticalGradient(
                            colors = listOf(
                                MilkyPopoverDefaults.RadioSelectedRimTop,
                                MilkyPopoverDefaults.RadioSelectedRimBottom,
                            ),
                        ),
                        radius = radius - rimWidth / 2f,
                        center = center,
                        style = Stroke(width = rimWidth),
                    )
                    drawCheckmarkPath(color = Color.White, strokeDp = 2.1.dp.toPx())
                }

                selected && !enabled -> {
                    drawCircle(
                        color = MilkyPopoverDefaults.RadioDisabledSelectedFill,
                        radius = radius,
                        center = center,
                    )
                    drawCheckmarkPath(color = Color.White.copy(alpha = 0.9f), strokeDp = 2.0.dp.toPx())
                }

                !enabled -> {
                    drawCircle(
                        color = MilkyPopoverDefaults.RadioDisabledFill,
                        radius = radius,
                        center = center,
                    )
                    val strokePx = 1.1.dp.toPx()
                    drawCircle(
                        color = MilkyPopoverDefaults.RadioDisabledRim,
                        radius = radius - strokePx / 2f,
                        center = center,
                        style = Stroke(width = strokePx),
                    )
                }

                else -> {
                    drawCircle(
                        brush = Brush.verticalGradient(
                            colors = listOf(
                                MilkyPopoverDefaults.RadioUnselectedTop,
                                MilkyPopoverDefaults.RadioUnselectedBottom,
                            ),
                        ),
                        radius = radius,
                        center = center,
                    )
                    val strokePx = 1.2.dp.toPx()
                    drawCircle(
                        color = MilkyPopoverDefaults.RadioUnselectedRim,
                        radius = radius - strokePx / 2f,
                        center = center,
                        style = Stroke(width = strokePx),
                    )
                }
            }
        }
    }
}

private fun DrawScope.drawCheckmarkPath(
    color: Color,
    strokeDp: Float,
) {
    val w = size.width
    val h = size.height
    val path = Path().apply {
        moveTo(w * 0.29f, h * 0.51f)
        lineTo(w * 0.44f, h * 0.66f)
        lineTo(w * 0.72f, h * 0.36f)
    }
    drawPath(
        path = path,
        color = color,
        style = Stroke(
            width = strokeDp,
            cap = StrokeCap.Round,
            join = StrokeJoin.Round,
        ),
    )
}

@Composable
fun MilkyPopoverDivider(modifier: Modifier = Modifier) {
    HorizontalDivider(
        modifier = modifier,
        thickness = 0.75.dp,
        color = MilkyPopoverDefaults.DividerColor,
    )
}

/**
 * Computes popup origin so the visible card inside [MilkyRaisedPopoverCard] aligns to the trigger,
 * flips upward when space below is insufficient, and clamps cleanly inside safe window margins.
 */
fun computeAnchoredPopoverPosition(
    anchorBounds: IntRect,
    windowSize: IntSize,
    popupContentSize: IntSize,
    layoutDirection: LayoutDirection,
    marginPx: Int,
    shadowInsetPx: Int,
    verticalGapPx: Int,
): IntOffset = computeAnchoredPopoverPosition(
    anchorBounds = anchorBounds,
    windowSize = windowSize,
    popupContentSize = popupContentSize,
    layoutDirection = layoutDirection,
    leftMarginPx = marginPx,
    topMarginPx = marginPx,
    rightMarginPx = marginPx,
    bottomMarginPx = marginPx,
    shadowInsetPx = shadowInsetPx,
    verticalGapPx = verticalGapPx,
)

fun computeAnchoredPopoverPosition(
    anchorBounds: IntRect,
    windowSize: IntSize,
    popupContentSize: IntSize,
    layoutDirection: LayoutDirection,
    leftMarginPx: Int,
    topMarginPx: Int,
    rightMarginPx: Int,
    bottomMarginPx: Int,
    shadowInsetPx: Int,
    verticalGapPx: Int,
): IntOffset {
    val safeW = windowSize.width.coerceAtLeast(0)
    val safeH = windowSize.height.coerceAtLeast(0)
    val cardW = (popupContentSize.width - shadowInsetPx * 2).coerceAtLeast(0)
    val cardH = (popupContentSize.height - shadowInsetPx * 2).coerceAtLeast(0)

    val maxCardX = (safeW - rightMarginPx - cardW).coerceAtLeast(leftMarginPx)
    val preferredCardX = if (layoutDirection == LayoutDirection.Rtl) {
        anchorBounds.left
    } else {
        anchorBounds.right - cardW
    }
    val cardX = preferredCardX.coerceIn(leftMarginPx, maxCardX)

    val belowY = anchorBounds.bottom + verticalGapPx
    val aboveY = anchorBounds.top - verticalGapPx - cardH
    val maxCardY = (safeH - bottomMarginPx - cardH).coerceAtLeast(topMarginPx)
    val cardY = when {
        belowY + cardH <= safeH - bottomMarginPx -> belowY.coerceAtLeast(topMarginPx)
        aboveY >= topMarginPx -> aboveY
        else -> belowY.coerceIn(topMarginPx, maxCardY)
    }

    return IntOffset(x = cardX - shadowInsetPx, y = cardY - shadowInsetPx)
}

class AnchoredMilkyPopoverPositionProvider(
    private val leftMarginPx: Int,
    private val topMarginPx: Int,
    private val rightMarginPx: Int,
    private val bottomMarginPx: Int,
    private val shadowInsetPx: Int,
    private val verticalGapPx: Int,
) : PopupPositionProvider {
    constructor(
        marginPx: Int,
        shadowInsetPx: Int,
        verticalGapPx: Int,
    ) : this(
        leftMarginPx = marginPx,
        topMarginPx = marginPx,
        rightMarginPx = marginPx,
        bottomMarginPx = marginPx,
        shadowInsetPx = shadowInsetPx,
        verticalGapPx = verticalGapPx,
    )

    override fun calculatePosition(
        anchorBounds: IntRect,
        windowSize: IntSize,
        layoutDirection: LayoutDirection,
        popupContentSize: IntSize,
    ): IntOffset = computeAnchoredPopoverPosition(
        anchorBounds = anchorBounds,
        windowSize = windowSize,
        popupContentSize = popupContentSize,
        layoutDirection = layoutDirection,
        leftMarginPx = leftMarginPx,
        topMarginPx = topMarginPx,
        rightMarginPx = rightMarginPx,
        bottomMarginPx = bottomMarginPx,
        shadowInsetPx = shadowInsetPx,
        verticalGapPx = verticalGapPx,
    )
}

@Composable
fun rememberAnchoredMilkyPopoverPositionProvider(): PopupPositionProvider {
    val density = LocalDensity.current
    val layoutDirection = LocalLayoutDirection.current
    val safeDrawing = WindowInsets.safeDrawing
    val marginPx = with(density) { MilkyPopoverDefaults.ViewportMargin.roundToPx() }
    val shadowInsetPx = with(density) { MilkyPopoverDefaults.ShadowInset.roundToPx() }
    val verticalGapPx = with(density) { MilkyPopoverDefaults.VerticalAnchorGap.roundToPx() }
    val leftMarginPx = maxOf(marginPx, safeDrawing.getLeft(density, layoutDirection))
    val topMarginPx = maxOf(marginPx, safeDrawing.getTop(density))
    val rightMarginPx = maxOf(marginPx, safeDrawing.getRight(density, layoutDirection))
    val bottomMarginPx = maxOf(marginPx, safeDrawing.getBottom(density))
    return remember(
        leftMarginPx,
        topMarginPx,
        rightMarginPx,
        bottomMarginPx,
        shadowInsetPx,
        verticalGapPx,
    ) {
        AnchoredMilkyPopoverPositionProvider(
            leftMarginPx = leftMarginPx,
            topMarginPx = topMarginPx,
            rightMarginPx = rightMarginPx,
            bottomMarginPx = bottomMarginPx,
            shadowInsetPx = shadowInsetPx,
            verticalGapPx = verticalGapPx,
        )
    }
}

/**
 * Shared P3 bottom sheet drag handle for Phone SongOverflowSurface.
 */
@Composable
fun MilkySheetDragHandle(modifier: Modifier = Modifier) {
    Box(modifier = modifier.padding(top = 10.dp, bottom = 6.dp)) {
        Canvas(modifier = Modifier.size(width = 36.dp, height = 4.dp)) {
            drawRoundRect(
                color = MilkyPopoverDefaults.DragHandleColor,
                cornerRadius = CornerRadius(size.height / 2f, size.height / 2f),
            )
        }
    }
}
