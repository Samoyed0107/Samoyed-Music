package com.wenking.samoyedmusic.core.design

import android.graphics.BlurMaskFilter
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.interaction.InteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.addOutline
import androidx.compose.ui.graphics.asAndroidPath
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/**
 * Hierarchical 3.0-inspired soft relief levels tuned for Samoyed Music's icy light palette.
 */
enum class SoftMaterialLevel {
    /** Strongest raised porcelain card for primary My entry tiles. */
    MyCardProminent,

    /** Moderate raised white bar for Profile identity and Listening Rank entries. */
    MyBarModerate,

    /** Subtle raised outer container for Playlist card groups (rows remain flat inside). */
    MySectionSubtle,

    /** Compact raised keycap/pill for toolbar actions, chips, and comments affordance. */
    ControlPill,

    /** Raised circular/squircle button for icon actions and player utility controls. */
    ControlCircle,

    /** Soft icy-white keycap keeping Play All silhouette with specular bevel and lift. */
    PlayAllCapsule,

    /** Prominent sculptural white porcelain circle/squircle for Native Player Play/Pause. */
    PlayerPrimaryCircle,

    /** Medium sculptural white porcelain circle for Native Player Prev/Next controls. */
    PlayerSecondaryCircle,
}

@Immutable
data class SoftMaterialSpec(
    val fillTop: Color,
    val fillBottom: Color,
    val pressedFillTop: Color,
    val pressedFillBottom: Color,
    val rimTopLeft: Color,
    val rimBottomRight: Color,
    val borderWidth: Dp,
    val sheenAlpha: Float,
    val shadowColor: Color,
    val shadowAlpha: Float,
    val shadowBlur: Dp,
    val shadowOffsetY: Dp,
    val contactShadowAlpha: Float,
    val pressedScale: Float,
)

fun softMaterialSpec(
    level: SoftMaterialLevel,
    translucentOverlay: Boolean = false,
): SoftMaterialSpec = when (level) {
    SoftMaterialLevel.MyCardProminent -> SoftMaterialSpec(
        fillTop = Color(0xFFFFFFFF),
        fillBottom = Color(0xFFF5FAFF),
        pressedFillTop = Color(0xFFF7FBFF),
        pressedFillBottom = Color(0xFFEDF6FF),
        rimTopLeft = Color(0xFFFFFFFF),
        rimBottomRight = Color(0x88BEE3FF),
        borderWidth = 1.15.dp,
        sheenAlpha = 0.85f,
        shadowColor = Color(0xFF4273A0),
        shadowAlpha = 0.11f,
        shadowBlur = 10.dp,
        shadowOffsetY = 3.5.dp,
        contactShadowAlpha = 0.055f,
        pressedScale = 0.985f,
    )

    SoftMaterialLevel.MyBarModerate -> SoftMaterialSpec(
        fillTop = if (translucentOverlay) Color(0xFAFFFFFF) else Color(0xFFFFFFFF),
        fillBottom = if (translucentOverlay) Color(0xF0F4FAFF) else Color(0xFFF6FBFF),
        pressedFillTop = Color(0xFFF8FCFF),
        pressedFillBottom = Color(0xFFEEF6FF),
        rimTopLeft = Color(0xFFFFFFFF),
        rimBottomRight = Color(0x6EB7DFFB),
        borderWidth = 1.dp,
        sheenAlpha = 0.70f,
        shadowColor = Color(0xFF4575A1),
        shadowAlpha = 0.085f,
        shadowBlur = 8.dp,
        shadowOffsetY = 2.8.dp,
        contactShadowAlpha = 0.045f,
        pressedScale = 0.988f,
    )

    SoftMaterialLevel.MySectionSubtle -> SoftMaterialSpec(
        fillTop = Color(0xFFFFFFFF),
        fillBottom = Color(0xFFFAFDFF),
        pressedFillTop = Color(0xFFF9FCFF),
        pressedFillBottom = Color(0xFFF3F9FF),
        rimTopLeft = Color(0xFFFFFFFF),
        rimBottomRight = Color(0x52C6E4FA),
        borderWidth = 0.9.dp,
        sheenAlpha = 0.50f,
        shadowColor = Color(0xFF4976A1),
        shadowAlpha = 0.055f,
        shadowBlur = 6.dp,
        shadowOffsetY = 2.dp,
        contactShadowAlpha = 0.03f,
        pressedScale = 0.995f,
    )

    SoftMaterialLevel.ControlPill -> SoftMaterialSpec(
        fillTop = if (translucentOverlay) Color(0xEDFFFFFF) else Color(0xFFFFFFFF),
        fillBottom = if (translucentOverlay) Color(0xD9F0F7FE) else Color(0xFFF3F9FF),
        pressedFillTop = Color(0xFFF0F7FF),
        pressedFillBottom = Color(0xFFE5F2FE),
        rimTopLeft = Color(0xFFFFFFFF),
        rimBottomRight = if (translucentOverlay) Color(0x8CCBE2F6) else Color(0x6BB5DCF8),
        borderWidth = 1.dp,
        sheenAlpha = 0.72f,
        shadowColor = Color(0xFF3E6F9C),
        shadowAlpha = if (translucentOverlay) 0.11f else 0.08f,
        shadowBlur = 5.5.dp,
        shadowOffsetY = 2.dp,
        contactShadowAlpha = 0.04f,
        pressedScale = 0.968f,
    )

    SoftMaterialLevel.ControlCircle -> SoftMaterialSpec(
        fillTop = if (translucentOverlay) Color(0xEBFFFFFF) else Color(0xFFFFFFFF),
        fillBottom = if (translucentOverlay) Color(0xD4EFF7FE) else Color(0xFFF3F9FF),
        pressedFillTop = if (translucentOverlay) Color(0xDCEEF6FE) else Color(0xFFF0F7FF),
        pressedFillBottom = if (translucentOverlay) Color(0xCAE4F1FD) else Color(0xFFE5F2FE),
        rimTopLeft = Color(0xFFFFFFFF),
        rimBottomRight = if (translucentOverlay) Color(0x90CFE3F5) else Color(0x70B9DFF8),
        borderWidth = 1.dp,
        sheenAlpha = 0.78f,
        shadowColor = Color(0xFF3C6E9B),
        shadowAlpha = if (translucentOverlay) 0.12f else 0.085f,
        shadowBlur = 6.5.dp,
        shadowOffsetY = 2.2.dp,
        contactShadowAlpha = 0.045f,
        pressedScale = 0.945f,
    )

    SoftMaterialLevel.PlayAllCapsule -> SoftMaterialSpec(
        fillTop = Color(0xFFFFFFFF),
        fillBottom = Color(0xFFF5FBFF),
        pressedFillTop = Color(0xFFF0F8FF),
        pressedFillBottom = Color(0xFFE4F3FE),
        rimTopLeft = Color(0xFFFFFFFF),
        rimBottomRight = Color(0xFFBBE3FD),
        borderWidth = 1.dp,
        sheenAlpha = 0.85f,
        shadowColor = Color(0xFF2884BF),
        shadowAlpha = 0.10f,
        shadowBlur = 6.dp,
        shadowOffsetY = 2.dp,
        contactShadowAlpha = 0.045f,
        pressedScale = 0.97f,
    )

    SoftMaterialLevel.PlayerPrimaryCircle -> SoftMaterialSpec(
        fillTop = Color(0xFCFFFFFF),
        fillBottom = Color(0xECF1F8FF),
        pressedFillTop = Color(0xF0F5FAFF),
        pressedFillBottom = Color(0xE0E8F4FE),
        rimTopLeft = Color(0xFFFFFFFF),
        rimBottomRight = Color(0xA6C9E5FA),
        borderWidth = 1.4.dp,
        sheenAlpha = 0.90f,
        shadowColor = Color(0xFF356C9E),
        shadowAlpha = 0.16f,
        shadowBlur = 13.dp,
        shadowOffsetY = 4.5.dp,
        contactShadowAlpha = 0.07f,
        pressedScale = 0.945f,
    )

    SoftMaterialLevel.PlayerSecondaryCircle -> SoftMaterialSpec(
        fillTop = Color(0xF2FFFFFF),
        fillBottom = Color(0xDFF1F7FE),
        pressedFillTop = Color(0xE6F3F9FF),
        pressedFillBottom = Color(0xD4E8F3FE),
        rimTopLeft = Color(0xFFFFFFFF),
        rimBottomRight = Color(0x96CCE4F7),
        borderWidth = 1.1.dp,
        sheenAlpha = 0.82f,
        shadowColor = Color(0xFF3A6F9F),
        shadowAlpha = 0.125f,
        shadowBlur = 9.dp,
        shadowOffsetY = 3.dp,
        contactShadowAlpha = 0.055f,
        pressedScale = 0.945f,
    )
}

/**
 * Draws a sculpted soft relief shell (cool directional shadow, luminous icy gradient fill,
 * inner top specular sheen, and diagonal highlight bevel) around [shape].
 */
fun Modifier.softRaisedRelief(
    shape: Shape,
    level: SoftMaterialLevel,
    interactionSource: InteractionSource? = null,
    pressed: Boolean? = null,
    translucentOverlay: Boolean = false,
    compactShadow: Boolean = false,
): Modifier = composed {
    val isPressedFromSource = interactionSource?.collectIsPressedAsState()?.value ?: false
    val isPressed = pressed ?: isPressedFromSource
    val spec = softMaterialSpec(level = level, translucentOverlay = translucentOverlay)
    val pressProgress by animateFloatAsState(
        targetValue = if (isPressed) 1f else 0f,
        animationSpec = tween(durationMillis = 90),
        label = "softRaisedPress",
    )
    val effectiveBlur = if (compactShadow) (spec.shadowBlur * 0.55f) else spec.shadowBlur
    val effectiveOffsetY = if (compactShadow) (spec.shadowOffsetY * 0.55f) else spec.shadowOffsetY

    this
        .graphicsLayer {
            val scale = 1f - (1f - spec.pressedScale) * pressProgress
            scaleX = scale
            scaleY = scale
        }
        .drawWithCache {
            val outline = shape.createOutline(size, layoutDirection, this)
            val outlinePath = Path().apply { addOutline(outline) }
            val androidPath = outlinePath.asAndroidPath()
            val blurPx = effectiveBlur.toPx()
            val contactBlurPx = (effectiveBlur * 0.35f).toPx().coerceAtLeast(1.5f)
            val baseOffsetYPx = effectiveOffsetY.toPx()
            val offsetXPx = 0.4.dp.toPx()
            val baseContactOffsetYPx = (effectiveOffsetY * 0.35f).toPx()

            val dropPaint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
                style = android.graphics.Paint.Style.FILL
                color = spec.shadowColor.toArgb()
                if (blurPx > 0.5f) {
                    maskFilter = BlurMaskFilter(blurPx, BlurMaskFilter.Blur.NORMAL)
                }
            }
            val contactPaint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
                style = android.graphics.Paint.Style.FILL
                color = spec.shadowColor.toArgb()
                if (contactBlurPx > 0.5f) {
                    maskFilter = BlurMaskFilter(contactBlurPx, BlurMaskFilter.Blur.NORMAL)
                }
            }
            onDrawBehind {
                val p = pressProgress
                dropPaint.alpha = (spec.shadowAlpha * (1f - 0.45f * p) * 255f).toInt().coerceIn(0, 255)
                contactPaint.alpha = (spec.contactShadowAlpha * (1f - 0.4f * p) * 255f).toInt().coerceIn(0, 255)
                val currentOffsetY = baseOffsetYPx * (1f - 0.55f * p)
                val currentContactOffsetY = baseContactOffsetYPx * (1f - 0.55f * p)
                drawIntoCanvas { canvas ->
                    val native = canvas.nativeCanvas
                    native.save()
                    native.translate(offsetXPx, currentOffsetY)
                    native.drawPath(androidPath, dropPaint)
                    native.restore()

                    native.save()
                    native.translate(0f, currentContactOffsetY)
                    native.drawPath(androidPath, contactPaint)
                    native.restore()
                }
            }
        }
        .clip(shape)
        .drawWithCache {
            val outline = shape.createOutline(size, layoutDirection, this)
            val outlinePath = Path().apply { addOutline(outline) }
            val sheenHeight = (size.height * 0.42f).coerceIn(10f, 32.dp.toPx())
            val normalFill = Brush.linearGradient(listOf(spec.fillTop, spec.fillBottom))
            val pressedFill = Brush.linearGradient(listOf(spec.pressedFillTop, spec.pressedFillBottom))
            val sheenBrush = Brush.verticalGradient(
                colors = listOf(Color.White.copy(alpha = spec.sheenAlpha), Color.Transparent),
                startY = 0f,
                endY = sheenHeight,
            )
            onDrawBehind {
                val p = pressProgress
                drawRect(brush = normalFill)
                if (p > 0.001f) {
                    drawRect(brush = pressedFill, alpha = p)
                }
                if (outline is Outline.Rounded || outline is Outline.Generic) {
                    clipPath(outlinePath) {
                        drawRect(
                            brush = sheenBrush,
                            size = androidx.compose.ui.geometry.Size(size.width, sheenHeight),
                            alpha = 1f - 0.35f * p,
                        )
                    }
                }
            }
        }
        .border(
            width = spec.borderWidth,
            brush = Brush.linearGradient(listOf(spec.rimTopLeft, spec.rimBottomRight)),
            shape = shape,
        )
}

/**
 * Recessed icy capsule channel for P3-inspired segmented controls.
 */
fun Modifier.softRecessedChannel(
    shape: Shape,
    trackTopColor: Color = Color(0xFFEAF3FB),
    trackBottomColor: Color = Color(0xFFF6FAFE),
): Modifier = this
    .clip(shape)
    .background(
        brush = Brush.verticalGradient(
            colors = listOf(trackTopColor, trackBottomColor),
        ),
        shape = shape,
    )
    .drawWithCache {
        val topShadowH = 4.dp.toPx()
        val bottomHighlightH = 3.dp.toPx()
        val topShadowBrush = Brush.verticalGradient(
            colors = listOf(Color(0x1C3A6894), Color.Transparent),
            startY = 0f,
            endY = topShadowH,
        )
        val bottomHighlightBrush = Brush.verticalGradient(
            colors = listOf(Color.Transparent, Color(0xC8FFFFFF)),
            startY = size.height - bottomHighlightH,
            endY = size.height,
        )
        onDrawBehind {
            drawRect(brush = topShadowBrush, size = androidx.compose.ui.geometry.Size(size.width, topShadowH))
            drawRect(
                brush = bottomHighlightBrush,
                topLeft = Offset(0f, size.height - bottomHighlightH),
                size = androidx.compose.ui.geometry.Size(size.width, bottomHighlightH),
            )
        }
    }
    .border(
        width = 1.dp,
        brush = Brush.verticalGradient(
            colors = listOf(Color(0x365B88B3), Color(0xD8FFFFFF)),
        ),
        shape = shape,
    )

/**
 * Soft layered occlusion shadow for stacked artwork thumbnails on My entry cards.
 */
fun Modifier.softArtworkTileShadow(
    shape: Shape,
    elevationAlpha: Float = 0.14f,
    blurRadius: Dp = 5.dp,
    offsetY: Dp = 2.dp,
): Modifier = this.drawWithCache {
    val outline = shape.createOutline(size, layoutDirection, this)
    val path = Path().apply { addOutline(outline) }.asAndroidPath()
    val blurPx = blurRadius.toPx()
    val paint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
        style = android.graphics.Paint.Style.FILL
        color = Color(0xFF28527A).copy(alpha = elevationAlpha).toArgb()
        if (blurPx > 0.5f) {
            maskFilter = BlurMaskFilter(blurPx, BlurMaskFilter.Blur.NORMAL)
        }
    }
    val dy = offsetY.toPx()
    val dx = 0.8.dp.toPx()
    onDrawBehind {
        drawIntoCanvas { canvas ->
            val native = canvas.nativeCanvas
            native.save()
            native.translate(dx, dy)
            native.drawPath(path, paint)
            native.restore()
        }
    }
}

@Composable
fun SoftRaisedBox(
    shape: Shape,
    level: SoftMaterialLevel,
    modifier: Modifier = Modifier,
    interactionSource: InteractionSource? = null,
    pressed: Boolean? = null,
    translucentOverlay: Boolean = false,
    contentAlignment: Alignment = Alignment.TopStart,
    content: @Composable BoxScope.() -> Unit,
) {
    Box(
        modifier = modifier.softRaisedRelief(
            shape = shape,
            level = level,
            interactionSource = interactionSource,
            pressed = pressed,
            translucentOverlay = translucentOverlay,
        ),
        contentAlignment = contentAlignment,
        content = content,
    )
}

/**
 * P4-inspired delicate seekbar track + luminous spherical white orb thumb visuals
 * intended for Material3 Slider's track & thumb slots (preserving semantics & drag contracts).
 */
@Composable
fun SoftSeekTrack(
    fraction: Float,
    enabled: Boolean,
    trackHeight: Dp = 4.dp,
    activeColor: Color = Color(0xFF00B2FE),
    inactiveColor: Color = Color(0x8FD4E0EC),
    modifier: Modifier = Modifier,
) {
    Box(
        modifier = modifier
            .drawWithCache {
                val trackPx = trackHeight.toPx()
                val cy = size.height / 2f
                val top = cy - trackPx / 2f
                val corner = trackPx / 2f
                val activeAlpha = if (enabled) 1f else 0.45f
                val activeBrush = Brush.horizontalGradient(
                    colors = listOf(
                        activeColor.copy(alpha = 0.78f * activeAlpha),
                        activeColor.copy(alpha = activeAlpha),
                    ),
                )
                val highlightH = (trackPx * 0.35f).coerceAtLeast(1f)
                onDrawBehind {
                    val activeW = (size.width * fraction.coerceIn(0f, 1f)).coerceIn(0f, size.width)
                    // Base icy channel with subtle top inset shadow
                    drawRoundRect(
                        color = inactiveColor,
                        topLeft = Offset(0f, top),
                        size = androidx.compose.ui.geometry.Size(size.width, trackPx),
                        cornerRadius = androidx.compose.ui.geometry.CornerRadius(corner, corner),
                    )
                    drawRoundRect(
                        color = Color(0x223E6D99),
                        topLeft = Offset(0f, top),
                        size = androidx.compose.ui.geometry.Size(size.width, (trackPx * 0.42f).coerceAtLeast(1f)),
                        cornerRadius = androidx.compose.ui.geometry.CornerRadius(corner, corner),
                    )
                    if (activeW > 0.5f) {
                        drawRoundRect(
                            brush = activeBrush,
                            topLeft = Offset(0f, top),
                            size = androidx.compose.ui.geometry.Size(activeW, trackPx),
                            cornerRadius = androidx.compose.ui.geometry.CornerRadius(corner, corner),
                        )
                        drawRoundRect(
                            color = Color.White.copy(alpha = 0.36f * activeAlpha),
                            topLeft = Offset(0f, top),
                            size = androidx.compose.ui.geometry.Size(activeW, highlightH),
                            cornerRadius = androidx.compose.ui.geometry.CornerRadius(corner, corner),
                        )
                    }
                }
            },
    )
}

@Composable
fun SoftSeekOrbThumb(
    pressed: Boolean,
    enabled: Boolean,
    orbSize: Dp = 15.dp,
    accentColor: Color = Color(0xFF00B2FE),
    modifier: Modifier = Modifier,
) {
    val scale by animateFloatAsState(
        targetValue = if (pressed) 1.14f else 1f,
        animationSpec = tween(durationMillis = 90),
        label = "softSeekThumbScale",
    )
    Box(
        modifier = modifier
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
                alpha = if (enabled) 1f else 0.55f
            }
            .drawWithCache {
                val radius = (orbSize.toPx() / 2f).coerceAtMost(size.minDimension / 2f)
                val center = Offset(size.width / 2f, size.height / 2f)
                val shadowPaint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
                    style = android.graphics.Paint.Style.FILL
                    color = Color(0xFF286092).toArgb()
                    maskFilter = BlurMaskFilter(4.dp.toPx(), BlurMaskFilter.Blur.NORMAL)
                }
                val glowPaint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
                    style = android.graphics.Paint.Style.FILL
                    color = accentColor.toArgb()
                    maskFilter = BlurMaskFilter(5.dp.toPx(), BlurMaskFilter.Blur.NORMAL)
                }
                val bodyBrush = Brush.radialGradient(
                    colors = listOf(Color.White, Color(0xFFF9FCFF), Color(0xFFE7F2FC)),
                    center = Offset(center.x - radius * 0.25f, center.y - radius * 0.28f),
                    radius = radius * 1.45f,
                )
                val rimBrush = Brush.linearGradient(
                    colors = listOf(Color.White, Color(0xFFAED7F7)),
                    start = Offset(center.x - radius, center.y - radius),
                    end = Offset(center.x + radius, center.y + radius),
                )
                val shadowOffsetY = 1.5.dp.toPx()
                val rimStroke = androidx.compose.ui.graphics.drawscope.Stroke(width = 0.9.dp.toPx())
                val rimRadius = radius - 0.4.dp.toPx()
                onDrawBehind {
                    shadowPaint.alpha = ((if (pressed) 0.28f else 0.22f) * 255f).toInt()
                    glowPaint.alpha = ((if (pressed) 0.16f else 0.08f) * 255f).toInt()
                    drawIntoCanvas { canvas ->
                        val native = canvas.nativeCanvas
                        native.drawCircle(center.x, center.y + shadowOffsetY, radius, shadowPaint)
                        native.drawCircle(center.x, center.y, radius * 1.05f, glowPaint)
                    }
                    drawCircle(brush = bodyBrush, radius = radius, center = center)
                    drawCircle(
                        brush = rimBrush,
                        radius = rimRadius,
                        center = center,
                        style = rimStroke,
                    )
                    // Core cyan glint when pressed for crisp tactile feedback
                    if (pressed) {
                        drawCircle(
                            color = accentColor.copy(alpha = 0.22f),
                            radius = radius * 0.28f,
                            center = center,
                        )
                    }
                }
            },
    )
}
