package com.wenking.samoyedmusic.feature.library.components

import androidx.compose.foundation.Canvas
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.dp
import com.wenking.samoyedmusic.core.design.KcpIcon
import com.wenking.samoyedmusic.core.design.KcpIconGraphic

enum class LibraryIconGraphic {
    Back,
    Search,
    Play,
    Pause,
    More,
    Sort,
    Manage,
    Download,
    Upload,
    Share,
    Equalizer,
    Refresh,
    Close,
    EmptyCollection,
    HistoryMusic,
}

@Composable
fun LibraryIcon(
    graphic: LibraryIconGraphic,
    tint: Color,
    modifier: Modifier = Modifier,
) {
    val sharedGraphic = when (graphic) {
        LibraryIconGraphic.Back -> KcpIconGraphic.Back
        LibraryIconGraphic.Search -> KcpIconGraphic.Search
        LibraryIconGraphic.Play -> KcpIconGraphic.Play
        LibraryIconGraphic.More -> KcpIconGraphic.More
        else -> null
    }
    if (sharedGraphic != null) {
        KcpIcon(graphic = sharedGraphic, tint = tint, modifier = modifier)
        return
    }

    Canvas(modifier = modifier) {
        val strokeWidth = 2.dp.toPx()
        val w = size.width
        val h = size.height
        when (graphic) {
            LibraryIconGraphic.Pause -> {
                drawRoundRect(tint, Offset(w * .28f, h * .22f), Size(w * .16f, h * .56f), CornerRadius(strokeWidth))
                drawRoundRect(tint, Offset(w * .56f, h * .22f), Size(w * .16f, h * .56f), CornerRadius(strokeWidth))
            }
            LibraryIconGraphic.Sort -> {
                drawLine(tint, Offset(w * .28f, h * .2f), Offset(w * .28f, h * .8f), strokeWidth, StrokeCap.Round)
                drawLine(tint, Offset(w * .16f, h * .32f), Offset(w * .28f, h * .2f), strokeWidth, StrokeCap.Round)
                drawLine(tint, Offset(w * .4f, h * .32f), Offset(w * .28f, h * .2f), strokeWidth, StrokeCap.Round)
                drawLine(tint, Offset(w * .7f, h * .2f), Offset(w * .7f, h * .8f), strokeWidth, StrokeCap.Round)
                drawLine(tint, Offset(w * .58f, h * .68f), Offset(w * .7f, h * .8f), strokeWidth, StrokeCap.Round)
                drawLine(tint, Offset(w * .82f, h * .68f), Offset(w * .7f, h * .8f), strokeWidth, StrokeCap.Round)
            }
            LibraryIconGraphic.Manage -> listOf(.27f, .5f, .73f).forEachIndexed { index, y ->
                val knob = if (index == 1) .68f else .38f
                drawLine(tint, Offset(w * .18f, h * y), Offset(w * .82f, h * y), strokeWidth, StrokeCap.Round)
                drawCircle(tint, w * .07f, Offset(w * knob, h * y))
            }
            LibraryIconGraphic.Download -> {
                drawLine(tint, Offset(w * .5f, h * .16f), Offset(w * .5f, h * .67f), strokeWidth, StrokeCap.Round)
                drawLine(tint, Offset(w * .3f, h * .48f), Offset(w * .5f, h * .69f), strokeWidth, StrokeCap.Round)
                drawLine(tint, Offset(w * .7f, h * .48f), Offset(w * .5f, h * .69f), strokeWidth, StrokeCap.Round)
                drawLine(tint, Offset(w * .2f, h * .84f), Offset(w * .8f, h * .84f), strokeWidth, StrokeCap.Round)
            }
            LibraryIconGraphic.Upload -> {
                drawLine(tint, Offset(w * .5f, h * .67f), Offset(w * .5f, h * .18f), strokeWidth, StrokeCap.Round)
                drawLine(tint, Offset(w * .3f, h * .37f), Offset(w * .5f, h * .16f), strokeWidth, StrokeCap.Round)
                drawLine(tint, Offset(w * .7f, h * .37f), Offset(w * .5f, h * .16f), strokeWidth, StrokeCap.Round)
                drawLine(tint, Offset(w * .2f, h * .84f), Offset(w * .8f, h * .84f), strokeWidth, StrokeCap.Round)
            }
            LibraryIconGraphic.Share -> {
                drawRoundRect(tint, Offset(w * .18f, h * .38f), Size(w * .58f, h * .45f), CornerRadius(w * .08f), Stroke(strokeWidth))
                drawLine(tint, Offset(w * .48f, h * .54f), Offset(w * .78f, h * .22f), strokeWidth, StrokeCap.Round)
                drawLine(tint, Offset(w * .56f, h * .22f), Offset(w * .78f, h * .22f), strokeWidth, StrokeCap.Round)
                drawLine(tint, Offset(w * .78f, h * .22f), Offset(w * .78f, h * .44f), strokeWidth, StrokeCap.Round)
            }
            LibraryIconGraphic.Equalizer -> listOf(.25f to .52f, .5f to .3f, .75f to .62f).forEach { (x, top) ->
                drawLine(tint, Offset(w * x, h * top), Offset(w * x, h * .82f), strokeWidth, StrokeCap.Round)
            }
            LibraryIconGraphic.Refresh -> {
                drawArc(tint, -55f, 255f, false, Offset(w * .16f, h * .16f), Size(w * .68f, h * .68f), style = Stroke(strokeWidth, cap = StrokeCap.Round))
                drawLine(tint, Offset(w * .76f, h * .16f), Offset(w * .84f, h * .36f), strokeWidth, StrokeCap.Round)
                drawLine(tint, Offset(w * .76f, h * .16f), Offset(w * .56f, h * .19f), strokeWidth, StrokeCap.Round)
            }
            LibraryIconGraphic.Close -> {
                drawLine(tint, Offset(w * .24f, h * .24f), Offset(w * .76f, h * .76f), strokeWidth, StrokeCap.Round)
                drawLine(tint, Offset(w * .76f, h * .24f), Offset(w * .24f, h * .76f), strokeWidth, StrokeCap.Round)
            }
            LibraryIconGraphic.EmptyCollection -> {
                drawPath(Path().apply { moveTo(w * .25f, h * .3f); quadraticTo(w * .5f, h * .05f, w * .75f, h * .3f); quadraticTo(w * .94f, h * .52f, w * .5f, h * .86f); quadraticTo(w * .06f, h * .52f, w * .25f, h * .3f); close() }, tint.copy(alpha = .78f))
            }
            LibraryIconGraphic.HistoryMusic -> {
                drawArc(tint, -60f, 290f, false, Offset(w * .12f, h * .12f), Size(w * .76f, h * .76f), style = Stroke(strokeWidth, cap = StrokeCap.Round))
                drawLine(tint, Offset(w * .5f, h * .28f), Offset(w * .5f, h * .53f), strokeWidth, StrokeCap.Round)
                drawLine(tint, Offset(w * .5f, h * .53f), Offset(w * .67f, h * .62f), strokeWidth, StrokeCap.Round)
            }
            else -> Unit
        }
    }
}
