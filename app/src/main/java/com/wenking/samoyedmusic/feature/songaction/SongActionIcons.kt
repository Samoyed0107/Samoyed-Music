package com.wenking.samoyedmusic.feature.songaction

import androidx.compose.foundation.Canvas
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.dp
import com.wenking.samoyedmusic.feature.library.components.LibraryIcon
import com.wenking.samoyedmusic.feature.library.components.LibraryIconGraphic

@Composable
fun SongActionVectorIcon(
    actionId: SongActionId,
    tint: Color,
    modifier: Modifier = Modifier,
) {
    when (actionId) {
        SongActionId.PlayNext -> PlayNextVectorIcon(tint = tint, modifier = modifier)
        SongActionId.Favorite -> SongActionHeartIcon(filled = false, tint = tint, modifier = modifier)
        SongActionId.AddToPlaylist -> AddToPlaylistVectorIcon(tint = tint, modifier = modifier)
        SongActionId.Download,
        SongActionId.DownloadToLocal,
        SongActionId.CloudDownloadOriginal,
        -> LibraryIcon(graphic = LibraryIconGraphic.Download, tint = tint, modifier = modifier)
        SongActionId.PauseDownload -> LibraryIcon(graphic = LibraryIconGraphic.Pause, tint = tint, modifier = modifier)
        SongActionId.ResumeDownload -> LibraryIcon(graphic = LibraryIconGraphic.Play, tint = tint, modifier = modifier)
        SongActionId.RetryDownload -> LibraryIcon(graphic = LibraryIconGraphic.Refresh, tint = tint, modifier = modifier)
        SongActionId.Share -> LibraryIcon(graphic = LibraryIconGraphic.Share, tint = tint, modifier = modifier)
        SongActionId.SongInfo -> SongInfoVectorIcon(tint = tint, modifier = modifier)
        SongActionId.Quality -> LibraryIcon(graphic = LibraryIconGraphic.Equalizer, tint = tint, modifier = modifier)
        SongActionId.DeleteDownload,
        SongActionId.RemoveFromPlaylist,
        SongActionId.RemoveRecent,
        SongActionId.RemoveLocal,
        SongActionId.RemoveFromCloud,
        -> RemoveTrashVectorIcon(tint = tint, modifier = modifier)
    }
}

@Composable
fun SongActionHeartIcon(
    filled: Boolean,
    tint: Color,
    modifier: Modifier = Modifier,
) {
    Canvas(modifier = modifier) {
        val w = size.width
        val h = size.height
        val path = Path().apply {
            moveTo(w * 0.50f, h * 0.84f)
            cubicTo(
                w * 0.14f, h * 0.61f,
                w * 0.09f, h * 0.34f,
                w * 0.27f, h * 0.21f,
            )
            cubicTo(
                w * 0.39f, h * 0.13f,
                w * 0.48f, h * 0.20f,
                w * 0.50f, h * 0.29f,
            )
            cubicTo(
                w * 0.52f, h * 0.20f,
                w * 0.61f, h * 0.13f,
                w * 0.73f, h * 0.21f,
            )
            cubicTo(
                w * 0.91f, h * 0.34f,
                w * 0.86f, h * 0.61f,
                w * 0.50f, h * 0.84f,
            )
            close()
        }
        if (filled) {
            drawPath(path = path, color = tint)
        } else {
            drawPath(
                path = path,
                color = tint,
                style = Stroke(
                    width = 1.8.dp.toPx(),
                    cap = StrokeCap.Round,
                    join = StrokeJoin.Round,
                ),
            )
        }
    }
}

@Composable
private fun PlayNextVectorIcon(
    tint: Color,
    modifier: Modifier = Modifier,
) {
    Canvas(modifier = modifier) {
        val stroke = 1.75.dp.toPx()
        val w = size.width
        val h = size.height
        val arrowPath = Path().apply {
            moveTo(w * 0.18f, h * 0.22f)
            lineTo(w * 0.38f, h * 0.34f)
            lineTo(w * 0.18f, h * 0.46f)
            close()
        }
        drawPath(path = arrowPath, color = tint)
        drawLine(
            color = tint,
            start = Offset(w * 0.48f, h * 0.34f),
            end = Offset(w * 0.84f, h * 0.34f),
            strokeWidth = stroke,
            cap = StrokeCap.Round,
        )
        drawLine(
            color = tint,
            start = Offset(w * 0.18f, h * 0.58f),
            end = Offset(w * 0.84f, h * 0.58f),
            strokeWidth = stroke,
            cap = StrokeCap.Round,
        )
        drawLine(
            color = tint,
            start = Offset(w * 0.18f, h * 0.78f),
            end = Offset(w * 0.66f, h * 0.78f),
            strokeWidth = stroke,
            cap = StrokeCap.Round,
        )
    }
}

@Composable
private fun AddToPlaylistVectorIcon(
    tint: Color,
    modifier: Modifier = Modifier,
) {
    Canvas(modifier = modifier) {
        val stroke = 1.75.dp.toPx()
        val w = size.width
        val h = size.height
        drawLine(
            color = tint,
            start = Offset(w * 0.16f, h * 0.26f),
            end = Offset(w * 0.78f, h * 0.26f),
            strokeWidth = stroke,
            cap = StrokeCap.Round,
        )
        drawLine(
            color = tint,
            start = Offset(w * 0.16f, h * 0.49f),
            end = Offset(w * 0.64f, h * 0.49f),
            strokeWidth = stroke,
            cap = StrokeCap.Round,
        )
        drawLine(
            color = tint,
            start = Offset(w * 0.16f, h * 0.72f),
            end = Offset(w * 0.46f, h * 0.72f),
            strokeWidth = stroke,
            cap = StrokeCap.Round,
        )
        drawLine(
            color = tint,
            start = Offset(w * 0.58f, h * 0.72f),
            end = Offset(w * 0.86f, h * 0.72f),
            strokeWidth = stroke,
            cap = StrokeCap.Round,
        )
        drawLine(
            color = tint,
            start = Offset(w * 0.72f, h * 0.58f),
            end = Offset(w * 0.72f, h * 0.86f),
            strokeWidth = stroke,
            cap = StrokeCap.Round,
        )
    }
}

@Composable
private fun SongInfoVectorIcon(
    tint: Color,
    modifier: Modifier = Modifier,
) {
    Canvas(modifier = modifier) {
        val stroke = 1.75.dp.toPx()
        val w = size.width
        val h = size.height
        drawCircle(
            color = tint,
            radius = size.minDimension * 0.37f,
            center = Offset(w * 0.50f, h * 0.50f),
            style = Stroke(width = stroke),
        )
        drawCircle(
            color = tint,
            radius = stroke * 0.60f,
            center = Offset(w * 0.50f, h * 0.33f),
        )
        drawLine(
            color = tint,
            start = Offset(w * 0.50f, h * 0.47f),
            end = Offset(w * 0.50f, h * 0.70f),
            strokeWidth = stroke,
            cap = StrokeCap.Round,
        )
    }
}

@Composable
private fun RemoveTrashVectorIcon(
    tint: Color,
    modifier: Modifier = Modifier,
) {
    Canvas(modifier = modifier) {
        val stroke = 1.75.dp.toPx()
        val w = size.width
        val h = size.height
        val handlePath = Path().apply {
            moveTo(w * 0.38f, h * 0.28f)
            lineTo(w * 0.38f, h * 0.19f)
            lineTo(w * 0.62f, h * 0.19f)
            lineTo(w * 0.62f, h * 0.28f)
        }
        drawPath(
            path = handlePath,
            color = tint,
            style = Stroke(
                width = stroke,
                cap = StrokeCap.Round,
                join = StrokeJoin.Round,
            ),
        )
        drawLine(
            color = tint,
            start = Offset(w * 0.19f, h * 0.28f),
            end = Offset(w * 0.81f, h * 0.28f),
            strokeWidth = stroke,
            cap = StrokeCap.Round,
        )
        val bodyPath = Path().apply {
            moveTo(w * 0.27f, h * 0.28f)
            lineTo(w * 0.31f, h * 0.79f)
            lineTo(w * 0.69f, h * 0.79f)
            lineTo(w * 0.73f, h * 0.28f)
        }
        drawPath(
            path = bodyPath,
            color = tint,
            style = Stroke(
                width = stroke,
                cap = StrokeCap.Round,
                join = StrokeJoin.Round,
            ),
        )
        drawLine(
            color = tint,
            start = Offset(w * 0.43f, h * 0.43f),
            end = Offset(w * 0.44f, h * 0.65f),
            strokeWidth = stroke,
            cap = StrokeCap.Round,
        )
        drawLine(
            color = tint,
            start = Offset(w * 0.57f, h * 0.43f),
            end = Offset(w * 0.56f, h * 0.65f),
            strokeWidth = stroke,
            cap = StrokeCap.Round,
        )
    }
}
