package com.wenking.samoyedmusic.feature.player.queue

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.wenking.samoyedmusic.core.design.GlassLevel
import com.wenking.samoyedmusic.core.design.KcpDimensions
import com.wenking.samoyedmusic.core.design.KcpGlassSurface
import com.wenking.samoyedmusic.core.design.KcpIcon
import com.wenking.samoyedmusic.core.design.KcpIconGraphic
import com.wenking.samoyedmusic.core.design.KcpRadii
import com.wenking.samoyedmusic.core.design.KcpSpacing
import com.wenking.samoyedmusic.core.design.KcpTheme
import com.wenking.samoyedmusic.playback.PlaybackPresentation
import com.wenking.samoyedmusic.playback.PlayerUiState
import com.wenking.samoyedmusic.playback.PlaybackMode

@Composable
fun PlaybackQueueOverlay(
    isOpen: Boolean,
    state: PlayerUiState,
    onDismiss: () -> Unit,
    onPlayIndex: (Int) -> Unit,
    onRemoveIndex: (Int) -> Unit,
    onClearQueue: () -> Unit,
    onPlaybackModeSelected: (PlaybackMode) -> Unit,
    modifier: Modifier = Modifier,
) {
    AnimatedVisibility(
        visible = isOpen,
        enter = fadeIn(),
        exit = fadeOut(),
        modifier = modifier,
    ) {
        BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
            val interactionSource = remember { MutableInteractionSource() }
            val drawerWidth = when {
                maxWidth >= KcpDimensions.expandedWindowWidth -> maxWidth * 0.38f
                maxWidth >= KcpDimensions.mediumWindowWidth -> maxWidth * 0.48f
                else -> maxWidth * 0.88f
            }.coerceAtMost(600.dp)

            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Color(0xFFEAF3FF).copy(alpha = 0.58f))
                    .clickable(
                        interactionSource = interactionSource,
                        indication = null,
                        role = Role.Button,
                        onClickLabel = "关闭播放队列",
                        onClick = onDismiss,
                    )
                    .semantics {
                        contentDescription = "关闭播放队列"
                        role = Role.Button
                    },
            )

            PlaybackQueueDrawer(
                state = state,
                onDismiss = onDismiss,
                onPlayIndex = onPlayIndex,
                onRemoveIndex = onRemoveIndex,
                onClearQueue = onClearQueue,
                onPlaybackModeSelected = onPlaybackModeSelected,
                modifier = Modifier
                    .align(Alignment.CenterEnd)
                    .width(drawerWidth)
                    .fillMaxHeight()
                    .safeDrawingPadding()
                    .padding(start = KcpSpacing.xs, top = KcpSpacing.xs, bottom = KcpSpacing.xs),
            )
        }
    }
}

@Composable
private fun PlaybackQueueDrawer(
    state: PlayerUiState,
    onDismiss: () -> Unit,
    onPlayIndex: (Int) -> Unit,
    onRemoveIndex: (Int) -> Unit,
    onClearQueue: () -> Unit,
    onPlaybackModeSelected: (PlaybackMode) -> Unit,
    modifier: Modifier = Modifier,
) {
    KcpGlassSurface(
        level = GlassLevel.Level2,
        shape = RoundedCornerShape(
            topStart = KcpRadii.xl,
            bottomStart = KcpRadii.xl,
            topEnd = KcpRadii.sm,
            bottomEnd = KcpRadii.sm,
        ),
        modifier = modifier,
    ) {
        Column(modifier = Modifier.fillMaxSize()) {
            QueueHeader(
                songCount = state.queueEntries.size,
                onDismiss = onDismiss,
            )
            QueueDivider()

            if (state.queueEntries.isEmpty()) {
                EmptyQueue(modifier = Modifier.weight(1f))
            } else {
                LazyColumn(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth(),
                    contentPadding = androidx.compose.foundation.layout.PaddingValues(
                        horizontal = KcpSpacing.md,
                        vertical = KcpSpacing.sm,
                    ),
                    verticalArrangement = Arrangement.spacedBy(KcpSpacing.xxs),
                ) {
                    itemsIndexed(state.queueEntries, key = { _, entry -> entry.occurrenceId.value }) { index, entry ->
                        QueueRow(
                            song = entry.presentation,
                            queueIndex = index,
                            isCurrent = index == state.currentQueueIndex,
                            isPlaying = state.isPlaying,
                            onPlay = { onPlayIndex(index) },
                            onRemove = { onRemoveIndex(index) },
                        )
                    }
                }
            }

            QueueDivider()
            QueueFooter(
                playbackMode = state.playbackMode,
                canClear = state.queueEntries.isNotEmpty(),
                onPlaybackModeSelected = onPlaybackModeSelected,
                onClearQueue = onClearQueue,
            )
        }
    }
}

@Composable
private fun QueueHeader(
    songCount: Int,
    onDismiss: () -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = KcpSpacing.xl, end = KcpSpacing.sm, top = KcpSpacing.lg),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.Top,
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "播放队列",
                    style = MaterialTheme.typography.headlineSmall,
                    color = KcpTheme.colors.textPrimary,
                    fontWeight = FontWeight.SemiBold,
                )
                Text(
                    text = "${songCount}首",
                    style = MaterialTheme.typography.bodyMedium,
                    color = KcpTheme.colors.textSecondary,
                )
            }
            IconButton(onClick = onDismiss) {
                CloseGraphic(
                    tint = KcpTheme.colors.textPrimary,
                    modifier = Modifier.size(22.dp),
                )
            }
        }
    }
}

@Composable
private fun QueueRow(
    song: PlaybackPresentation,
    queueIndex: Int,
    isCurrent: Boolean,
    isPlaying: Boolean,
    onPlay: () -> Unit,
    onRemove: () -> Unit,
) {
    var menuExpanded by remember { mutableStateOf(false) }
    val rowShape = RoundedCornerShape(KcpRadii.md)

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(rowShape)
            .background(
                if (isCurrent) KcpTheme.colors.accentSoft.copy(alpha = 0.68f)
                else Color.Transparent,
            )
            .clickable(
                role = Role.Button,
                onClickLabel = "播放 ${song.title}",
                onClick = onPlay,
            )
            .padding(start = KcpSpacing.xs, top = KcpSpacing.xs, bottom = KcpSpacing.xs),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(KcpSpacing.xs),
    ) {
        Box(
            modifier = Modifier.width(24.dp),
            contentAlignment = Alignment.Center,
        ) {
            if (isCurrent) {
                PlayingIndicator(
                    isPlaying = isPlaying,
                    tint = KcpTheme.colors.accent,
                    modifier = Modifier.size(20.dp),
                )
            } else {
                Text(
                    text = (queueIndex + 1).toString(),
                    style = MaterialTheme.typography.bodyMedium,
                    color = KcpTheme.colors.textSecondary,
                )
            }
        }

        QueueArtwork(song = song, modifier = Modifier.size(48.dp))

        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = song.title,
                style = MaterialTheme.typography.bodyLarge,
                color = KcpTheme.colors.textPrimary,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = song.artist,
                style = MaterialTheme.typography.bodySmall,
                color = KcpTheme.colors.textSecondary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }

        Text(
            text = formatQueueDuration(song.durationMs),
            style = MaterialTheme.typography.bodySmall,
            color = KcpTheme.colors.textSecondary,
        )

        Box {
            IconButton(
                onClick = { menuExpanded = true },
                modifier = Modifier.semantics {
                    contentDescription = "${song.title} 的队列操作"
                },
            ) {
                KcpIcon(
                    graphic = KcpIconGraphic.More,
                    tint = KcpTheme.colors.textPrimary,
                    modifier = Modifier.size(22.dp),
                )
            }
            DropdownMenu(
                expanded = menuExpanded,
                onDismissRequest = { menuExpanded = false },
            ) {
                DropdownMenuItem(
                    text = { Text("从队列移除") },
                    onClick = {
                        menuExpanded = false
                        onRemove()
                    },
                )
            }
        }
    }
}

@Composable
private fun QueueFooter(
    playbackMode: PlaybackMode,
    canClear: Boolean,
    onPlaybackModeSelected: (PlaybackMode) -> Unit,
    onClearQueue: () -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = KcpSpacing.md, vertical = KcpSpacing.sm),
    ) {
        Text(
            text = "播放模式",
            style = MaterialTheme.typography.labelMedium,
            color = KcpTheme.colors.textSecondary,
        )
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(KcpSpacing.xxs),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            PlaybackMode.entries.forEach { mode ->
                TextButton(
                    onClick = { onPlaybackModeSelected(mode) },
                    modifier = Modifier
                        .clip(RoundedCornerShape(KcpRadii.pill))
                        .background(
                            if (mode == playbackMode) KcpTheme.colors.accentSoft else Color.Transparent,
                        ),
                ) {
                    Text(
                        text = mode.displayLabel,
                        color = if (mode == playbackMode) KcpTheme.colors.accent else KcpTheme.colors.textSecondary,
                        fontWeight = if (mode == playbackMode) FontWeight.SemiBold else FontWeight.Normal,
                    )
                }
            }
        }
        TextButton(
            onClick = onClearQueue,
            enabled = canClear,
            modifier = Modifier.align(Alignment.End),
        ) {
            DeleteGraphic(
                tint = KcpTheme.colors.textSecondary,
                modifier = Modifier.size(18.dp),
            )
            Spacer(modifier = Modifier.width(KcpSpacing.xs))
            Text("清空队列")
        }
    }
}

@Composable
private fun EmptyQueue(modifier: Modifier = Modifier) {
    Box(modifier = modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text(
                text = "队列为空",
                style = MaterialTheme.typography.titleMedium,
                color = KcpTheme.colors.textPrimary,
                fontWeight = FontWeight.Medium,
            )
            Spacer(modifier = Modifier.height(KcpSpacing.xs))
            Text(
                text = "从歌曲列表选择音乐即可开始播放",
                style = MaterialTheme.typography.bodyMedium,
                color = KcpTheme.colors.textSecondary,
            )
        }
    }
}

@Composable
private fun QueueDivider() {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(1.dp)
            .background(KcpTheme.colors.divider),
    )
}

@Composable
private fun QueueArtwork(song: PlaybackPresentation, modifier: Modifier = Modifier) {
    val palettes = listOf(
        listOf(Color(0xFF9AD4F5), Color(0xFFD5C7F3), Color(0xFFFFD7E4)),
        listOf(Color(0xFFA9DDE8), Color(0xFFB9E2D3), Color(0xFFF8DFC1)),
        listOf(Color(0xFFC2D8F7), Color(0xFFCAD0F4), Color(0xFFE8D7F4)),
        listOf(Color(0xFFF4C7B6), Color(0xFFE9D6A7), Color(0xFFC9D9F0)),
    )
    val palette = palettes[Math.floorMod(song.artworkSeed.hashCode(), palettes.size)]
    Canvas(modifier = modifier.clip(RoundedCornerShape(KcpRadii.sm))) {
        drawRect(
            brush = Brush.linearGradient(
                colors = palette,
                start = Offset.Zero,
                end = Offset(size.width, size.height),
            ),
        )
        drawCircle(
            color = Color.White.copy(alpha = 0.34f),
            radius = size.minDimension * 0.28f,
            center = Offset(size.width * 0.72f, size.height * 0.30f),
        )
        drawPath(
            path = androidx.compose.ui.graphics.Path().apply {
                moveTo(0f, size.height * 0.76f)
                quadraticTo(size.width * 0.34f, size.height * 0.50f, size.width * 0.58f, size.height * 0.70f)
                quadraticTo(size.width * 0.80f, size.height * 0.54f, size.width, size.height * 0.66f)
                lineTo(size.width, size.height)
                lineTo(0f, size.height)
                close()
            },
            color = Color.White.copy(alpha = 0.30f),
        )
    }
}

@Composable
private fun PlayingIndicator(isPlaying: Boolean, tint: Color, modifier: Modifier = Modifier) {
    Canvas(
        modifier = modifier.semantics {
            contentDescription = if (isPlaying) "正在播放" else "当前歌曲"
        },
    ) {
        val widths = size.width * 0.14f
        val heights = if (isPlaying) listOf(0.52f, 0.82f, 0.64f) else listOf(0.42f, 0.42f, 0.42f)
        listOf(0.22f, 0.50f, 0.78f).forEachIndexed { index, x ->
            val height = size.height * heights[index]
            drawRoundRect(
                color = tint,
                topLeft = Offset(size.width * x - widths / 2f, (size.height - height) / 2f),
                size = Size(widths, height),
                cornerRadius = CornerRadius(widths / 2f),
            )
        }
    }
}

@Composable
private fun CloseGraphic(tint: Color, modifier: Modifier = Modifier) {
    val surfaceColor = KcpTheme.colors.surface
    val dividerColor = KcpTheme.colors.divider
    Canvas(
        modifier = modifier.semantics { contentDescription = "关闭播放队列" },
    ) {
        val stroke = 2.dp.toPx()
        drawCircle(
            color = surfaceColor.copy(alpha = 0.72f),
            radius = size.minDimension / 2f,
        )
        drawCircle(
            color = dividerColor,
            radius = size.minDimension / 2f,
            style = Stroke(width = 1.dp.toPx()),
        )
        drawLine(tint, Offset(size.width * 0.35f, size.height * 0.35f), Offset(size.width * 0.65f, size.height * 0.65f), stroke, StrokeCap.Round)
        drawLine(tint, Offset(size.width * 0.65f, size.height * 0.35f), Offset(size.width * 0.35f, size.height * 0.65f), stroke, StrokeCap.Round)
    }
}

@Composable
private fun DeleteGraphic(tint: Color, modifier: Modifier = Modifier) {
    Canvas(modifier = modifier) {
        val stroke = 1.6.dp.toPx()
        drawRoundRect(
            color = tint,
            topLeft = Offset(size.width * 0.28f, size.height * 0.33f),
            size = Size(size.width * 0.44f, size.height * 0.50f),
            cornerRadius = CornerRadius(size.width * 0.06f),
            style = Stroke(width = stroke),
        )
        drawLine(tint, Offset(size.width * 0.22f, size.height * 0.25f), Offset(size.width * 0.78f, size.height * 0.25f), stroke, StrokeCap.Round)
        drawLine(tint, Offset(size.width * 0.42f, size.height * 0.16f), Offset(size.width * 0.58f, size.height * 0.16f), stroke, StrokeCap.Round)
    }
}

internal fun formatQueueDuration(milliseconds: Long?): String {
    val totalSeconds = (milliseconds ?: 0L).coerceAtLeast(0L) / 1_000L
    return "%d:%02d".format(totalSeconds / 60L, totalSeconds % 60L)
}
