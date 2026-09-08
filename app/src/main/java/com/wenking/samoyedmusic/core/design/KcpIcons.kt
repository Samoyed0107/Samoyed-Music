package com.wenking.samoyedmusic.core.design

import androidx.compose.foundation.Canvas
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.dp

enum class KcpIconGraphic {
    Search,
    Play,
    More,
    Back,
    ChevronRight,
    Settings,
    Recognition,
}

@Composable
fun KcpIcon(
    graphic: KcpIconGraphic,
    tint: Color,
    modifier: Modifier = Modifier,
) {
    Canvas(modifier = modifier) {
        val strokeWidth = 2.dp.toPx()
        val width = size.width
        val height = size.height

        when (graphic) {
            KcpIconGraphic.Search -> {
                drawCircle(
                    color = tint,
                    radius = size.minDimension * 0.29f,
                    center = Offset(width * 0.44f, height * 0.44f),
                    style = Stroke(width = strokeWidth),
                )
                drawLine(
                    color = tint,
                    start = Offset(width * 0.65f, height * 0.65f),
                    end = Offset(width * 0.84f, height * 0.84f),
                    strokeWidth = strokeWidth,
                    cap = StrokeCap.Round,
                )
            }

            KcpIconGraphic.Play -> drawPath(
                path = Path().apply {
                    moveTo(width * 0.34f, height * 0.23f)
                    lineTo(width * 0.78f, height * 0.50f)
                    lineTo(width * 0.34f, height * 0.77f)
                    close()
                },
                color = tint,
            )

            KcpIconGraphic.More -> listOf(0.25f, 0.5f, 0.75f).forEach { x ->
                drawCircle(
                    color = tint,
                    radius = size.minDimension * 0.075f,
                    center = Offset(width * x, height * 0.5f),
                )
            }

            KcpIconGraphic.Back -> {
                drawLine(
                    color = tint,
                    start = Offset(width * 0.72f, height * 0.18f),
                    end = Offset(width * 0.30f, height * 0.50f),
                    strokeWidth = strokeWidth,
                    cap = StrokeCap.Round,
                )
                drawLine(
                    color = tint,
                    start = Offset(width * 0.30f, height * 0.50f),
                    end = Offset(width * 0.72f, height * 0.82f),
                    strokeWidth = strokeWidth,
                    cap = StrokeCap.Round,
                )
            }

            KcpIconGraphic.ChevronRight -> {
                drawLine(
                    color = tint,
                    start = Offset(width * 0.36f, height * 0.24f),
                    end = Offset(width * 0.66f, height * 0.50f),
                    strokeWidth = strokeWidth,
                    cap = StrokeCap.Round,
                )
                drawLine(
                    color = tint,
                    start = Offset(width * 0.66f, height * 0.50f),
                    end = Offset(width * 0.36f, height * 0.76f),
                    strokeWidth = strokeWidth,
                    cap = StrokeCap.Round,
                )
            }

            KcpIconGraphic.Settings -> {
                val gear = Path().apply {
                    moveTo(width * 0.50f, height * 0.10f)
                    lineTo(width * 0.70f, height * 0.18f)
                    lineTo(width * 0.86f, height * 0.36f)
                    lineTo(width * 0.82f, height * 0.62f)
                    lineTo(width * 0.66f, height * 0.82f)
                    lineTo(width * 0.40f, height * 0.88f)
                    lineTo(width * 0.18f, height * 0.72f)
                    lineTo(width * 0.12f, height * 0.46f)
                    lineTo(width * 0.24f, height * 0.22f)
                    close()
                }
                drawPath(
                    path = gear,
                    color = tint,
                    style = Stroke(width = strokeWidth, cap = StrokeCap.Round),
                )
                drawCircle(
                    color = tint,
                    radius = size.minDimension * 0.16f,
                    center = Offset(width * 0.5f, height * 0.5f),
                    style = Stroke(width = strokeWidth),
                )
            }

            KcpIconGraphic.Recognition -> {
                drawRoundRect(
                    color = tint,
                    topLeft = Offset(width * .36f, height * .12f),
                    size = androidx.compose.ui.geometry.Size(width * .28f, height * .45f),
                    cornerRadius = androidx.compose.ui.geometry.CornerRadius(width * .14f),
                    style = Stroke(width = strokeWidth),
                )
                drawArc(
                    color = tint,
                    startAngle = 0f,
                    sweepAngle = 180f,
                    useCenter = false,
                    topLeft = Offset(width * .23f, height * .32f),
                    size = androidx.compose.ui.geometry.Size(width * .54f, height * .38f),
                    style = Stroke(width = strokeWidth, cap = StrokeCap.Round),
                )
                drawLine(
                    color = tint,
                    start = Offset(width * .5f, height * .7f),
                    end = Offset(width * .5f, height * .87f),
                    strokeWidth = strokeWidth,
                    cap = StrokeCap.Round,
                )
                drawLine(
                    color = tint,
                    start = Offset(width * .36f, height * .87f),
                    end = Offset(width * .64f, height * .87f),
                    strokeWidth = strokeWidth,
                    cap = StrokeCap.Round,
                )
            }
        }
    }
}
