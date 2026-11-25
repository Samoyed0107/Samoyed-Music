package com.wenking.samoyedmusic.feature.player

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.basicMarquee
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
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.util.Locale
import com.wenking.samoyedmusic.core.design.GlassLevel
import com.wenking.samoyedmusic.core.design.KcpDimensions
import com.wenking.samoyedmusic.core.design.KcpGlassSurface
import com.wenking.samoyedmusic.core.design.KcpRadii
import com.wenking.samoyedmusic.core.design.KcpSpacing
import com.wenking.samoyedmusic.core.design.KcpTheme
import com.wenking.samoyedmusic.feature.metadata.metadataArtistLabel
import com.wenking.samoyedmusic.feature.metadata.metadataArtworkIdentity
import com.wenking.samoyedmusic.feature.metadata.metadataArtworkModel
import com.wenking.samoyedmusic.feature.metadata.metadataTitleLabel
import com.wenking.samoyedmusic.feature.player.motion.miniMotionCard
import com.wenking.samoyedmusic.feature.player.motion.playerMotionArtwork
import com.wenking.samoyedmusic.feature.player.motion.rememberPlayerArtworkRequest
import com.wenking.samoyedmusic.playback.PlaybackPresentation
import com.wenking.samoyedmusic.playback.PlayerUiState
import com.wenking.samoyedmusic.playback.PlaybackMode
import coil3.compose.AsyncImage

internal data class MiniPlayerControlAvailability(
    val previous: Boolean,
    val playPause: Boolean,
    val next: Boolean,
    val repeat: Boolean,
    val queue: Boolean,
)

internal data class MiniPlayerPresentation(
    val title: String,
    val secondaryText: String,
    val hasCurrentSong: Boolean,
    val controls: MiniPlayerControlAvailability,
)

internal fun miniPlayerPresentation(state: PlayerUiState): MiniPlayerPresentation {
    val song = state.currentPresentation
    return if (song == null) {
        MiniPlayerPresentation(
            title = "暂无播放歌曲",
            secondaryText = "选择歌曲开始播放",
            hasCurrentSong = false,
            controls = MiniPlayerControlAvailability(
                previous = false,
                playPause = false,
                next = false,
                repeat = false,
                queue = true,
            ),
        )
    } else {
        MiniPlayerPresentation(
            title = metadataTitleLabel(song.title),
            secondaryText = metadataArtistLabel(song.artist),
            hasCurrentSong = true,
            controls = MiniPlayerControlAvailability(
                previous = state.hasPrevious,
                playPause = true,
                next = state.hasNext,
                repeat = true,
                queue = true,
            ),
        )
    }
}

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
    val song = state.currentPresentation
    val presentation = miniPlayerPresentation(state)

    BoxWithConstraints(modifier = modifier.fillMaxWidth()) {
        val outerPadding = when {
            maxWidth >= KcpDimensions.expandedWindowWidth -> 50.dp
            maxWidth >= KcpDimensions.mediumWindowWidth -> 24.dp
            else -> 16.dp
        }
        val useSingleRow = maxWidth >= 1_050.dp
        val shape = RoundedCornerShape(if (useSingleRow) 28.dp else 20.dp)
        val playerSurfaceAction = if (presentation.hasCurrentSong) {
            Modifier
                .clickable(
                    role = Role.Button,
                    onClickLabel = "打开完整播放器",
                    onClick = onOpenFullPlayer,
                )
                .semantics {
                    contentDescription = "正在播放 ${presentation.title}，${presentation.secondaryText}"
                    role = Role.Button
                }
        } else {
            Modifier.semantics {
                contentDescription = "${presentation.title}，${presentation.secondaryText}"
            }
        }

        com.wenking.samoyedmusic.core.design.SoftRaisedBox(
            level = com.wenking.samoyedmusic.core.design.SoftMaterialLevel.MyBarModerate,
            shape = shape,
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = outerPadding, vertical = 6.dp)
                .miniMotionCard()
                .then(playerSurfaceAction),
        ) {
            if (useSingleRow) {
                SingleRowPlayer(
                    song = song,
                    presentation = presentation,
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
                    presentation = presentation,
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
    song: PlaybackPresentation?,
    presentation: MiniPlayerPresentation,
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
            .padding(horizontal = 16.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(KcpSpacing.lg),
    ) {
        SongInfo(
            song = song,
            presentation = presentation,
            artworkSize = 40.dp,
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
    song: PlaybackPresentation?,
    presentation: MiniPlayerPresentation,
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
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            SongInfo(
                song = song,
                presentation = presentation,
                artworkSize = 52.dp,
                enableTitleMarquee = true,
                modifier = Modifier.weight(1.55f),
            )
            StackedProgressInfo(
                state = state,
                modifier = Modifier
                    .weight(1f)
                    .widthIn(min = 88.dp, max = 148.dp),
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
    song: PlaybackPresentation?,
    presentation: MiniPlayerPresentation,
    artworkSize: Dp,
    modifier: Modifier = Modifier,
    enableTitleMarquee: Boolean = false,
) {
    Row(
        modifier = modifier,
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(KcpSpacing.sm),
    ) {
        if (song == null) {
            EmptyArtwork(artworkSize = artworkSize)
        } else {
            MiniPlayerArtwork(song = song, size = artworkSize)
        }
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = presentation.title,
                style = MaterialTheme.typography.bodyLarge,
                fontSize = 13.sp,
                lineHeight = 15.sp,
                fontWeight = FontWeight.Medium,
                color = KcpTheme.colors.textPrimary,
                maxLines = 1,
                softWrap = !enableTitleMarquee,
                overflow = if (enableTitleMarquee) TextOverflow.Clip else TextOverflow.Ellipsis,
                modifier = if (enableTitleMarquee) {
                    Modifier.basicMarquee(
                        iterations = Int.MAX_VALUE,
                        repeatDelayMillis = 2_000,
                        initialDelayMillis = 1_200,
                        velocity = 30.dp,
                    )
                } else {
                    Modifier
                },
            )
            Text(
                text = presentation.secondaryText,
                style = MaterialTheme.typography.bodyMedium,
                fontSize = 10.sp,
                lineHeight = 12.sp,
                color = KcpTheme.colors.textSecondary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun EmptyArtwork(artworkSize: Dp) {
    val iconColor = KcpTheme.colors.textSecondary.copy(alpha = 0.52f)
    Canvas(
        modifier = Modifier
            .size(artworkSize)
            .clip(RoundedCornerShape(KcpRadii.sm))
            .background(Color(0xFFE9EFF5)),
    ) {
        val strokeWidth = 2.dp.toPx()
        drawLine(
            color = iconColor,
            start = Offset(size.width * 0.56f, size.height * 0.27f),
            end = Offset(size.width * 0.56f, size.height * 0.64f),
            strokeWidth = strokeWidth,
            cap = StrokeCap.Round,
        )
        drawLine(
            color = iconColor,
            start = Offset(size.width * 0.56f, size.height * 0.27f),
            end = Offset(size.width * 0.76f, size.height * 0.33f),
            strokeWidth = strokeWidth,
            cap = StrokeCap.Round,
        )
        drawCircle(
            color = iconColor,
            radius = size.minDimension * 0.10f,
            center = Offset(size.width * 0.45f, size.height * 0.69f),
        )
    }
}

@Composable
private fun MiniPlayerArtwork(song: PlaybackPresentation, size: Dp) {
    val palettes = listOf(
        listOf(Color(0xFFADDFF8), Color(0xFFD7CFF4), Color(0xFFFFE0EC)),
        listOf(Color(0xFFC7E8FF), Color(0xFFBBD8EE), Color(0xFFE7F4FF)),
        listOf(Color(0xFFD3E4F5), Color(0xFFE4D9F6), Color(0xFFC7F1ED)),
    )
    val colors = palettes[(song.artworkSeed.hashCode() and Int.MAX_VALUE) % palettes.size]
    val artworkModel = metadataArtworkModel(song.artworkUrl)
    val artworkIdentity = metadataArtworkIdentity(song.artworkSeed, song.artworkUrl)

    Box(
        modifier = Modifier
            .size(size)
            .playerMotionArtwork(artworkIdentity, KcpRadii.sm, mini = true)
            .clip(RoundedCornerShape(KcpRadii.sm))
            .background(Brush.linearGradient(colors)),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = metadataTitleLabel(song.title).take(1),
            style = MaterialTheme.typography.titleLarge,
            color = Color.White.copy(alpha = 0.9f),
            fontWeight = FontWeight.SemiBold,
        )
        if (artworkModel != null) {
            key(artworkIdentity) {
                AsyncImage(
                    model = rememberPlayerArtworkRequest(artworkModel, artworkIdentity),
                    contentDescription = null,
                    modifier = Modifier.size(size),
                    contentScale = ContentScale.Crop,
                )
            }
        }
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
    val controls = miniPlayerPresentation(state).controls
    Row(
        modifier = modifier,
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        PlayerControlButton(
            icon = PlayerIcon.Previous,
            contentDescription = "上一首",
            enabled = controls.previous,
            onClick = onPrevious,
        )
        PlayerControlButton(
            icon = if (state.isPlaying) PlayerIcon.Pause else PlayerIcon.Play,
            contentDescription = if (state.isPlaying) "暂停" else "播放",
            stateDescription = if (state.isPlaying) "正在播放" else "已暂停",
            prominent = true,
            enabled = controls.playPause,
            onClick = onPlayPause,
        )
        PlayerControlButton(
            icon = PlayerIcon.Next,
            contentDescription = "下一首",
            enabled = controls.next,
            onClick = onNext,
        )
        PlayerControlButton(
            icon = PlayerIcon.Repeat,
            contentDescription = "切换播放模式",
            stateDescription = state.playbackMode.displayLabel,
            playbackMode = state.playbackMode,
            enabled = controls.repeat,
            onClick = onRepeat,
        )
        PlayerControlButton(
            icon = PlayerIcon.Queue,
            contentDescription = "播放队列",
            enabled = controls.queue,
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
    playbackMode: PlaybackMode = PlaybackMode.Sequential,
) {
    IconButton(
        onClick = onClick,
        enabled = enabled,
        modifier = modifier
            .size(if (prominent) 48.dp else KcpDimensions.minimumTouchTarget)
            .alpha(if (enabled) 1f else 0.38f)
            .semantics {
                this.contentDescription = contentDescription
                stateDescription?.let { this.stateDescription = it }
            },
    ) {
        PlayerIconGraphic(icon = icon, playbackMode = playbackMode)
    }
}

@Composable
private fun StackedProgressInfo(
    state: PlayerUiState,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier,
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        LinearProgressIndicator(
            progress = { state.progress },
            modifier = Modifier
                .fillMaxWidth()
                .height(3.dp),
            color = KcpTheme.colors.accent,
            trackColor = KcpTheme.colors.divider,
            strokeCap = StrokeCap.Round,
        )
        StackedProgressTimestamps(
            elapsed = formatMiniPlayerTime(state.currentPositionMs),
            total = formatMiniPlayerDuration(state.durationMs),
        )
    }
}

@Composable
private fun StackedProgressTimestamps(
    elapsed: String,
    total: String,
    modifier: Modifier = Modifier,
) {
    val baseStyle = MaterialTheme.typography.bodyMedium
    BoxWithConstraints(modifier = modifier.fillMaxWidth()) {
        val textMeasurer = rememberTextMeasurer()
        val maxWidthPx = constraints.maxWidth
        val gapPx = with(androidx.compose.ui.platform.LocalDensity.current) { 4.dp.roundToPx() }
        val resolvedFontSize: TextUnit = remember(elapsed, total, maxWidthPx, gapPx, baseStyle, textMeasurer) {
            if (maxWidthPx <= 0) {
                10.5.sp
            } else {
                var candidate = 10.5f
                var fitted: TextUnit? = null
                while (candidate >= 5.5f) {
                    val style = baseStyle.copy(fontSize = candidate.sp)
                    val elapsedWidth = textMeasurer.measure(
                        text = elapsed,
                        style = style,
                        maxLines = 1,
                        softWrap = false,
                        constraints = Constraints(),
                    ).size.width
                    val totalWidth = textMeasurer.measure(
                        text = total,
                        style = style,
                        maxLines = 1,
                        softWrap = false,
                        constraints = Constraints(),
                    ).size.width
                    if (elapsedWidth + gapPx + totalWidth <= maxWidthPx) {
                        fitted = candidate.sp
                        break
                    }
                    candidate -= 0.5f
                }
                fitted ?: 5.5.sp
            }
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = elapsed,
                style = baseStyle,
                fontSize = resolvedFontSize,
                lineHeight = 13.sp,
                color = KcpTheme.colors.textSecondary,
                maxLines = 1,
                softWrap = false,
                overflow = TextOverflow.Clip,
            )
            Text(
                text = total,
                style = baseStyle,
                fontSize = resolvedFontSize,
                lineHeight = 13.sp,
                color = KcpTheme.colors.textSecondary,
                maxLines = 1,
                softWrap = false,
                overflow = TextOverflow.Clip,
            )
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
            fontSize = 11.sp,
            lineHeight = 13.sp,
            color = KcpTheme.colors.textSecondary,
        )
        LinearProgressIndicator(
            progress = { state.progress },
            modifier = Modifier
                .weight(1f)
                .height(3.dp),
            color = KcpTheme.colors.accent,
            trackColor = KcpTheme.colors.divider,
            strokeCap = StrokeCap.Round,
        )
        Text(
            text = formatPlayerDurationTime(state.durationMs),
            style = MaterialTheme.typography.bodyMedium,
            fontSize = 11.sp,
            lineHeight = 13.sp,
            color = KcpTheme.colors.textSecondary,
        )
    }
}

private fun formatTime(milliseconds: Long): String {
    val totalSeconds = milliseconds.coerceAtLeast(0L) / 1_000L
    return "%d:%02d".format(totalSeconds / 60L, totalSeconds % 60L)
}

private fun formatMiniPlayerTime(milliseconds: Long): String {
    val totalSeconds = milliseconds.coerceAtLeast(0L) / 1_000L
    val hours = totalSeconds / 3_600L
    val minutes = (totalSeconds % 3_600L) / 60L
    val seconds = totalSeconds % 60L
    return if (hours > 0L) {
        "%d:%02d:%02d".format(Locale.US, hours, minutes, seconds)
    } else {
        "%d:%02d".format(Locale.US, minutes, seconds)
    }
}

private fun formatMiniPlayerDuration(milliseconds: Long): String =
    if (milliseconds <= 0L) "--:--" else formatMiniPlayerTime(milliseconds)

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
    playbackMode: PlaybackMode,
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

                PlayerIcon.Repeat -> if (playbackMode == PlaybackMode.Shuffle) {
                    drawLine(iconColor, Offset(w * 0.24f, h * 0.30f), Offset(w * 0.74f, h * 0.70f), strokeWidth = strokeWidth, cap = StrokeCap.Round)
                    drawLine(iconColor, Offset(w * 0.24f, h * 0.70f), Offset(w * 0.74f, h * 0.30f), strokeWidth = strokeWidth, cap = StrokeCap.Round)
                    drawLine(iconColor, Offset(w * 0.74f, h * 0.30f), Offset(w * 0.63f, h * 0.23f), strokeWidth = strokeWidth, cap = StrokeCap.Round)
                    drawLine(iconColor, Offset(w * 0.74f, h * 0.30f), Offset(w * 0.67f, h * 0.41f), strokeWidth = strokeWidth, cap = StrokeCap.Round)
                    drawLine(iconColor, Offset(w * 0.74f, h * 0.70f), Offset(w * 0.63f, h * 0.77f), strokeWidth = strokeWidth, cap = StrokeCap.Round)
                    drawLine(iconColor, Offset(w * 0.74f, h * 0.70f), Offset(w * 0.67f, h * 0.59f), strokeWidth = strokeWidth, cap = StrokeCap.Round)
                } else {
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

        if (icon == PlayerIcon.Repeat && playbackMode == PlaybackMode.SingleRepeat) {
            Text(
                text = "1",
                style = MaterialTheme.typography.labelLarge,
                color = KcpTheme.colors.textPrimary,
                fontWeight = FontWeight.SemiBold,
            )
        }
    }
}
