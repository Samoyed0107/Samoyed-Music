package com.kugouconcept.pad.feature.player

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.kugouconcept.pad.core.design.GlassLevel
import com.kugouconcept.pad.core.design.KcpDimensions
import com.kugouconcept.pad.core.design.KcpGlassSurface
import com.kugouconcept.pad.core.design.KcpRadii
import com.kugouconcept.pad.core.design.KcpSpacing
import com.kugouconcept.pad.core.design.KcpTheme
import com.kugouconcept.pad.core.model.Song
import com.kugouconcept.pad.playback.PlayerUiState
import com.kugouconcept.pad.playback.RepeatMode

@Composable
fun CanonicalMiniPlayer(
    state: PlayerUiState,
    onOpenFullPlayer: () -> Unit,
    onPlayPause: () -> Unit,
    onPrevious: () -> Unit,
    onNext: () -> Unit,
    onRepeat: () -> Unit,
    onQueue: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val song = state.currentSong ?: return

    BoxWithConstraints(modifier = modifier.fillMaxWidth()) {
        val outerPadding = when {
            maxWidth >= KcpDimensions.expandedWindowWidth -> KcpSpacing.xxl
            maxWidth >= KcpDimensions.mediumWindowWidth -> KcpSpacing.xl
            else -> KcpSpacing.md
        }
        val useSingleRow = maxWidth >= 1_050.dp
        val shape = RoundedCornerShape(KcpRadii.xl)

        KcpGlassSurface(
            level = GlassLevel.Level2,
            shape = shape,
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = outerPadding, vertical = KcpSpacing.sm)
                .clip(shape)
                .clickable(
                    role = Role.Button,
                    onClickLabel = "打开完整播放器",
                    onClick = onOpenFullPlayer,
                )
                .semantics {
                    contentDescription = "正在播放 ${song.title}，${song.artist}"
                    role = Role.Button
                },
        ) {
            if (useSingleRow) {
                SingleRowPlayer(
                    song = song,
                    state = state,
                    onPlayPause = onPlayPause,
                    onPrevious = onPrevious,
                    onNext = onNext,
                    onRepeat = onRepeat,
                    onQueue = onQueue,
                )
            } else {
                StackedPlayer(
                    song = song,
                    state = state,
                    onPlayPause = onPlayPause,
                    onPrevious = onPrevious,
                    onNext = onNext,
                    onRepeat = onRepeat,
                    onQueue = onQueue,
                )
            }
        }
    }
}

@Composable
private fun SingleRowPlayer(
    song: Song,
    state: PlayerUiState,
    onPlayPause: () -> Unit,
    onPrevious: () -> Unit,
    onNext: () -> Unit,
    onRepeat: () -> Unit,
    onQueue: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = KcpSpacing.md, vertical = KcpSpacing.sm),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(KcpSpacing.lg),
    ) {
        SongInfo(
            song = song,
            artworkSize = 56.dp,
            modifier = Modifier.weight(1f),
        )
        PlayerControls(
            state = state,
            onPlayPause = onPlayPause,
            onPrevious = onPrevious,
            onNext = onNext,
            onRepeat = onRepeat,
            onQueue = onQueue,
            modifier = Modifier.width(304.dp),
        )
        ProgressInfo(
            state = state,
            modifier = Modifier.weight(1f),
        )
    }
}

@Composable
private fun StackedPlayer(
    song: Song,
    state: PlayerUiState,
    onPlayPause: () -> Unit,
    onPrevious: () -> Unit,
    onNext: () -> Unit,
    onRepeat: () -> Unit,
    onQueue: () -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = KcpSpacing.md, vertical = KcpSpacing.sm),
        verticalArrangement = Arrangement.spacedBy(KcpSpacing.xs),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(KcpSpacing.md),
        ) {
            SongInfo(
                song = song,
                artworkSize = 52.dp,
                modifier = Modifier.weight(1f),
            )
            ProgressInfo(
                state = state,
                modifier = Modifier
                    .weight(1f)
                    .widthIn(min = 160.dp),
            )
        }
        PlayerControls(
            state = state,
            onPlayPause = onPlayPause,
            onPrevious = onPrevious,
            onNext = onNext,
            onRepeat = onRepeat,
            onQueue = onQueue,
            modifier = Modifier
                .align(Alignment.CenterHorizontally)
                .widthIn(max = 304.dp)
                .fillMaxWidth(),
        )
    }
}

@Composable
private fun SongInfo(
    song: Song,
    artworkSize: Dp,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier,
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(KcpSpacing.sm),
    ) {
        FakeArtwork(song = song, size = artworkSize)
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = song.title,
                style = MaterialTheme.typography.bodyLarge,
                fontWeight = FontWeight.Medium,
                color = KcpTheme.colors.textPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = song.artist,
                style = MaterialTheme.typography.bodyMedium,
                color = KcpTheme.colors.textSecondary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun FakeArtwork(song: Song, size: Dp) {
    val palettes = listOf(
        listOf(Color(0xFFADDFF8), Color(0xFFD7CFF4), Color(0xFFFFE0EC)),
        listOf(Color(0xFFC7E8FF), Color(0xFFBBD8EE), Color(0xFFE7F4FF)),
        listOf(Color(0xFFD3E4F5), Color(0xFFE4D9F6), Color(0xFFC7F1ED)),
    )
    val colors = palettes[(song.id.hashCode() and Int.MAX_VALUE) % palettes.size]

    Box(
        modifier = Modifier
            .size(size)
            .clip(RoundedCornerShape(KcpRadii.sm))
            .background(Brush.linearGradient(colors)),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = song.title.take(1),
            style = MaterialTheme.typography.titleLarge,
            color = Color.White.copy(alpha = 0.9f),
            fontWeight = FontWeight.SemiBold,
        )
    }
}

@Composable
private fun PlayerControls(
    state: PlayerUiState,
    onPlayPause: () -> Unit,
    onPrevious: () -> Unit,
    onNext: () -> Unit,
    onRepeat: () -> Unit,
    onQueue: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier,
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        PlayerControlButton(
            icon = PlayerIcon.Previous,
            contentDescription = "上一首",
            enabled = state.hasPrevious,
            onClick = onPrevious,
        )
        PlayerControlButton(
            icon = if (state.isPlaying) PlayerIcon.Pause else PlayerIcon.Play,
            contentDescription = if (state.isPlaying) "暂停" else "播放",
            stateDescription = if (state.isPlaying) "正在播放" else "已暂停",
            prominent = true,
            onClick = onPlayPause,
        )
        PlayerControlButton(
            icon = PlayerIcon.Next,
            contentDescription = "下一首",
            enabled = state.hasNext,
            onClick = onNext,
        )
        PlayerControlButton(
            icon = PlayerIcon.Repeat,
            contentDescription = "切换循环模式",
            stateDescription = when (state.repeatMode) {
                RepeatMode.ListRepeat -> "列表循环"
                RepeatMode.SingleRepeat -> "单曲循环"
            },
            repeatMode = state.repeatMode,
            onClick = onRepeat,
        )
        PlayerControlButton(
            icon = PlayerIcon.Queue,
            contentDescription = "播放队列",
            onClick = onQueue,
        )
    }
}

@Composable
private fun PlayerControlButton(
    icon: PlayerIcon,
    contentDescription: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    prominent: Boolean = false,
    stateDescription: String? = null,
    repeatMode: RepeatMode = RepeatMode.ListRepeat,
) {
    IconButton(
        onClick = onClick,
        enabled = enabled,
        modifier = modifier
            .size(if (prominent) 56.dp else KcpDimensions.minimumTouchTarget)
            .alpha(if (enabled) 1f else 0.38f)
            .semantics {
                this.contentDescription = contentDescription
                stateDescription?.let { this.stateDescription = it }
            },
    ) {
        if (prominent) {
            Surface(
                modifier = Modifier.size(52.dp),
                shape = CircleShape,
                color = KcpTheme.colors.accentSoft,
                shadowElevation = 2.dp,
            ) {
                Box(contentAlignment = Alignment.Center) {
                    PlayerIconGraphic(icon = icon, repeatMode = repeatMode)
                }
            }
        } else {
            PlayerIconGraphic(icon = icon, repeatMode = repeatMode)
        }
    }
}

@Composable
private fun ProgressInfo(
    state: PlayerUiState,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier,
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(KcpSpacing.sm),
    ) {
        Text(
            text = formatTime(state.currentPositionMs),
            style = MaterialTheme.typography.bodyMedium,
            color = KcpTheme.colors.textSecondary,
        )
        LinearProgressIndicator(
            progress = { state.progress },
            modifier = Modifier
                .weight(1f)
                .height(2.dp),
            color = KcpTheme.colors.accent,
            trackColor = KcpTheme.colors.divider,
            strokeCap = StrokeCap.Round,
        )
        Text(
            text = formatTime(state.durationMs),
            style = MaterialTheme.typography.bodyMedium,
            color = KcpTheme.colors.textSecondary,
        )
    }
}

private fun formatTime(milliseconds: Long): String {
    val totalSeconds = milliseconds.coerceAtLeast(0L) / 1_000L
    return "%d:%02d".format(totalSeconds / 60L, totalSeconds % 60L)
}

private enum class PlayerIcon {
    Previous,
    Play,
    Pause,
    Next,
    Repeat,
    Queue,
}

@Composable
private fun PlayerIconGraphic(
    icon: PlayerIcon,
    repeatMode: RepeatMode,
) {
    val iconColor = KcpTheme.colors.textPrimary
    val accentColor = KcpTheme.colors.accent
    Box(
        modifier = Modifier.size(24.dp),
        contentAlignment = Alignment.Center,
    ) {
        Canvas(modifier = Modifier.size(24.dp)) {
            val w = size.width
            val h = size.height
            val strokeWidth = 2.2.dp.toPx()

            when (icon) {
                PlayerIcon.Previous -> {
                    drawLine(iconColor, Offset(w * 0.23f, h * 0.24f), Offset(w * 0.23f, h * 0.76f), strokeWidth = 2.2.dp.toPx(), cap = StrokeCap.Round)
                    drawPath(
                        Path().apply {
                            moveTo(w * 0.72f, h * 0.24f)
                            lineTo(w * 0.31f, h * 0.50f)
                            lineTo(w * 0.72f, h * 0.76f)
                            close()
                        },
                        color = iconColor,
                    )
                }

                PlayerIcon.Play -> drawPath(
                    Path().apply {
                        moveTo(w * 0.32f, h * 0.22f)
                        lineTo(w * 0.78f, h * 0.50f)
                        lineTo(w * 0.32f, h * 0.78f)
                        close()
                    },
                    color = accentColor,
                )

                PlayerIcon.Pause -> {
                    drawRoundRect(iconColor, topLeft = Offset(w * 0.30f, h * 0.22f), size = androidx.compose.ui.geometry.Size(w * 0.13f, h * 0.56f), cornerRadius = androidx.compose.ui.geometry.CornerRadius(w * 0.05f))
                    drawRoundRect(iconColor, topLeft = Offset(w * 0.57f, h * 0.22f), size = androidx.compose.ui.geometry.Size(w * 0.13f, h * 0.56f), cornerRadius = androidx.compose.ui.geometry.CornerRadius(w * 0.05f))
                }

                PlayerIcon.Next -> {
                    drawPath(
                        Path().apply {
                            moveTo(w * 0.28f, h * 0.24f)
                            lineTo(w * 0.69f, h * 0.50f)
                            lineTo(w * 0.28f, h * 0.76f)
                            close()
                        },
                        color = iconColor,
                    )
                    drawLine(iconColor, Offset(w * 0.77f, h * 0.24f), Offset(w * 0.77f, h * 0.76f), strokeWidth = 2.2.dp.toPx(), cap = StrokeCap.Round)
                }

                PlayerIcon.Repeat -> {
                    drawLine(iconColor, Offset(w * 0.24f, h * 0.34f), Offset(w * 0.73f, h * 0.34f), strokeWidth = strokeWidth, cap = StrokeCap.Round)
                    drawLine(iconColor, Offset(w * 0.73f, h * 0.34f), Offset(w * 0.62f, h * 0.24f), strokeWidth = strokeWidth, cap = StrokeCap.Round)
                    drawLine(iconColor, Offset(w * 0.73f, h * 0.34f), Offset(w * 0.62f, h * 0.44f), strokeWidth = strokeWidth, cap = StrokeCap.Round)
                    drawLine(iconColor, Offset(w * 0.76f, h * 0.66f), Offset(w * 0.27f, h * 0.66f), strokeWidth = strokeWidth, cap = StrokeCap.Round)
                    drawLine(iconColor, Offset(w * 0.27f, h * 0.66f), Offset(w * 0.38f, h * 0.56f), strokeWidth = strokeWidth, cap = StrokeCap.Round)
                    drawLine(iconColor, Offset(w * 0.27f, h * 0.66f), Offset(w * 0.38f, h * 0.76f), strokeWidth = strokeWidth, cap = StrokeCap.Round)
                }

                PlayerIcon.Queue -> {
                    listOf(0.29f, 0.50f, 0.71f).forEach { y ->
                        drawCircle(iconColor, radius = 1.35.dp.toPx(), center = Offset(w * 0.20f, h * y))
                        drawLine(iconColor, Offset(w * 0.34f, h * y), Offset(w * 0.82f, h * y), strokeWidth = strokeWidth, cap = StrokeCap.Round)
                    }
                }
            }
        }

        if (icon == PlayerIcon.Repeat && repeatMode == RepeatMode.SingleRepeat) {
            Text(
                text = "1",
                style = MaterialTheme.typography.labelLarge,
                color = KcpTheme.colors.textPrimary,
                fontWeight = FontWeight.SemiBold,
            )
        }
    }
}
