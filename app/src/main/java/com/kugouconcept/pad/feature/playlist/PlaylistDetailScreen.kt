package com.kugouconcept.pad.feature.playlist

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.kugouconcept.pad.core.common.KcpPage
import com.kugouconcept.pad.core.design.GlassLevel
import com.kugouconcept.pad.core.design.KcpDimensions
import com.kugouconcept.pad.core.design.KcpGlassSurface
import com.kugouconcept.pad.core.design.KcpIcon
import com.kugouconcept.pad.core.design.KcpIconGraphic
import com.kugouconcept.pad.core.design.KcpRadii
import com.kugouconcept.pad.core.design.KcpSpacing
import com.kugouconcept.pad.core.design.KcpTheme
import com.kugouconcept.pad.core.model.AudioQuality
import com.kugouconcept.pad.core.model.Song
import com.kugouconcept.pad.playback.PlayerUiState

@Composable
fun PlaylistDetailScreen(
    detail: PlaylistDetail,
    playerState: PlayerUiState,
    onBack: () -> Unit,
    onPlayQueue: (List<Song>, Int) -> Unit,
    onPlayPause: () -> Unit,
    onSongOverflow: (Song) -> Unit,
    onDownload: (PlaylistDetail) -> Unit = {},
    onShare: (PlaylistDetail) -> Unit = {},
    modifier: Modifier = Modifier,
) {
    KcpPage(modifier = modifier) {
        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = androidx.compose.foundation.layout.PaddingValues(
                top = KcpSpacing.xxl,
                bottom = KcpSpacing.xxl,
            ),
        ) {
            item(key = "playlist-header") {
                PlaylistHeader(
                    detail = detail,
                    onBack = onBack,
                    onPlayAll = {
                        val selection = detail.playAllSelection
                        onPlayQueue(selection.queue, selection.startIndex)
                    },
                    onDownload = { onDownload(detail) },
                    onShare = { onShare(detail) },
                )
            }
            item(key = "song-list-header") {
                SongListHeader(detail = detail)
            }
            item(key = "song-columns") {
                SongTableHeader()
            }
            itemsIndexed(
                items = detail.tracks,
                key = { _, track -> track.id },
            ) { index, track ->
                val isCurrentSong = playerState.currentSong?.id == track.id
                PlaylistSongRow(
                    rowNumber = index + 1,
                    song = track,
                    isCurrentSong = isCurrentSong,
                    isPlaying = isCurrentSong && playerState.isPlaying,
                    onPlayPause = {
                        if (isCurrentSong) {
                            onPlayPause()
                        } else {
                            detail.playbackSelectionFor(track.id)?.let { selection ->
                                onPlayQueue(selection.queue, selection.startIndex)
                            }
                        }
                    },
                    onOverflow = { onSongOverflow(track) },
                )
            }
        }
    }
}

@Composable
private fun PlaylistHeader(
    detail: PlaylistDetail,
    onBack: () -> Unit,
    onPlayAll: () -> Unit,
    onDownload: () -> Unit,
    onShare: () -> Unit,
) {
    BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
        val compactHeader = maxWidth < 1_020.dp
        val coverSize = if (compactHeader) 196.dp else 248.dp
        val horizontalGap = if (compactHeader) KcpSpacing.xl else KcpSpacing.xxl

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(bottom = KcpSpacing.xxl),
            verticalAlignment = Alignment.Top,
        ) {
            RoundIconButton(
                graphic = KcpIconGraphic.Back,
                contentDescription = "返回",
                onClick = onBack,
            )
            Spacer(modifier = Modifier.width(horizontalGap))
            PlaylistArtwork(
                identity = detail.artworkIdentity,
                title = detail.title,
                size = coverSize,
            )
            Spacer(modifier = Modifier.width(horizontalGap))
            Column(
                modifier = Modifier
                    .weight(1f)
                    .heightIn(min = coverSize),
                verticalArrangement = Arrangement.Center,
            ) {
                Text(
                    text = detail.title,
                    style = if (compactHeader) {
                        MaterialTheme.typography.headlineMedium
                    } else {
                        MaterialTheme.typography.headlineLarge
                    },
                    color = KcpTheme.colors.textPrimary,
                    fontWeight = FontWeight.Bold,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                Spacer(modifier = Modifier.height(KcpSpacing.sm))
                Text(
                    text = detail.description,
                    style = MaterialTheme.typography.bodyLarge,
                    color = KcpTheme.colors.textSecondary,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                Spacer(modifier = Modifier.height(KcpSpacing.md))
                CreatorRow(creator = detail.creator)
                Spacer(modifier = Modifier.height(KcpSpacing.lg))
                PlaylistTags(tags = detail.tags.take(if (compactHeader) 3 else 4))
                Spacer(modifier = Modifier.height(KcpSpacing.lg))
                Row(
                    horizontalArrangement = Arrangement.spacedBy(KcpSpacing.sm),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    PlaylistActionButton(
                        label = "播放全部",
                        glyph = PlaylistGlyph.Play,
                        emphasized = true,
                        onClick = onPlayAll,
                    )
                    PlaylistActionButton(
                        label = "下载",
                        glyph = PlaylistGlyph.Download,
                        onClick = onDownload,
                    )
                    PlaylistActionButton(
                        label = "分享",
                        glyph = PlaylistGlyph.Share,
                        onClick = onShare,
                    )
                }
            }
        }
    }
}

@Composable
private fun CreatorRow(creator: String) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(KcpSpacing.sm),
    ) {
        Box(
            modifier = Modifier
                .size(36.dp)
                .clip(CircleShape)
                .background(
                    Brush.linearGradient(
                        listOf(Color(0xFFB9DFF4), Color(0xFFD8CCE9)),
                    ),
                ),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text = creator.take(1),
                style = MaterialTheme.typography.labelLarge,
                color = KcpTheme.colors.textPrimary,
                fontWeight = FontWeight.SemiBold,
            )
        }
        Text(
            text = creator,
            style = MaterialTheme.typography.bodyLarge,
            color = KcpTheme.colors.textPrimary,
            fontWeight = FontWeight.Medium,
        )
        Box(
            modifier = Modifier
                .size(16.dp)
                .clip(CircleShape)
                .background(KcpTheme.colors.accent),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text = "✓",
                style = MaterialTheme.typography.labelSmall,
                color = Color.White,
                fontWeight = FontWeight.Bold,
            )
        }
    }
}

@Composable
private fun PlaylistTags(tags: List<String>) {
    Row(horizontalArrangement = Arrangement.spacedBy(KcpSpacing.sm)) {
        tags.forEach { tag ->
            Box(
                modifier = Modifier
                    .clip(RoundedCornerShape(KcpRadii.pill))
                    .border(
                        width = 1.dp,
                        color = KcpTheme.colors.divider,
                        shape = RoundedCornerShape(KcpRadii.pill),
                    )
                    .padding(horizontal = KcpSpacing.md, vertical = KcpSpacing.xxs),
            ) {
                Text(
                    text = tag,
                    style = MaterialTheme.typography.labelLarge,
                    color = KcpTheme.colors.textSecondary,
                )
            }
        }
    }
}

@Composable
private fun PlaylistActionButton(
    label: String,
    glyph: PlaylistGlyph,
    onClick: () -> Unit,
    emphasized: Boolean = false,
) {
    Row(
        modifier = Modifier
            .height(KcpDimensions.minimumTouchTarget)
            .clip(RoundedCornerShape(KcpRadii.pill))
            .background(
                if (emphasized) KcpTheme.colors.accentSoft else KcpTheme.colors.glassSubtle,
            )
            .border(
                width = 1.dp,
                color = if (emphasized) {
                    KcpTheme.colors.accent.copy(alpha = 0.14f)
                } else {
                    KcpTheme.colors.glassBorder
                },
                shape = RoundedCornerShape(KcpRadii.pill),
            )
            .clickable(role = Role.Button, onClick = onClick)
            .semantics {
                role = Role.Button
                contentDescription = label
            }
            .padding(horizontal = KcpSpacing.lg),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(KcpSpacing.xs),
    ) {
        PlaylistGlyphIcon(
            glyph = glyph,
            tint = if (emphasized) KcpTheme.colors.accent else KcpTheme.colors.textPrimary,
            modifier = Modifier.size(20.dp),
        )
        Text(
            text = label,
            style = MaterialTheme.typography.labelLarge,
            color = if (emphasized) KcpTheme.colors.accent else KcpTheme.colors.textPrimary,
            fontWeight = FontWeight.SemiBold,
        )
    }
}

@Composable
private fun SongListHeader(detail: PlaylistDetail) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = KcpSpacing.sm, bottom = KcpSpacing.md),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = detail.songCountLabel,
            style = MaterialTheme.typography.titleLarge,
            color = KcpTheme.colors.textPrimary,
            fontWeight = FontWeight.Bold,
        )
    }
}

@Composable
private fun SongTableHeader() {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(42.dp)
            .padding(horizontal = KcpSpacing.xs),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        TableHeaderText("#", Modifier.width(52.dp))
        TableHeaderText("歌曲", Modifier.weight(2.2f))
        TableHeaderText("歌手", Modifier.weight(1.2f))
        TableHeaderText("专辑", Modifier.weight(1.5f))
        TableHeaderText("音质", Modifier.weight(0.72f))
        TableHeaderText("时长", Modifier.weight(0.72f))
        TableHeaderText("操作", Modifier.width(104.dp))
    }
    HorizontalDivider(color = KcpTheme.colors.divider.copy(alpha = 0.65f))
}

@Composable
private fun TableHeaderText(text: String, modifier: Modifier) {
    Text(
        text = text,
        modifier = modifier.padding(horizontal = KcpSpacing.xs),
        style = MaterialTheme.typography.labelLarge,
        color = KcpTheme.colors.textSecondary,
        maxLines = 1,
    )
}

@Composable
private fun PlaylistSongRow(
    rowNumber: Int,
    song: Song,
    isCurrentSong: Boolean,
    isPlaying: Boolean,
    onPlayPause: () -> Unit,
    onOverflow: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 62.dp)
            .clip(RoundedCornerShape(KcpRadii.sm))
            .background(
                if (isCurrentSong) {
                    KcpTheme.colors.accentSoft.copy(alpha = 0.46f)
                } else {
                    Color.Transparent
                },
            )
            .padding(horizontal = KcpSpacing.xs),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            modifier = Modifier
                .width(52.dp)
                .padding(horizontal = KcpSpacing.xs),
            contentAlignment = Alignment.CenterStart,
        ) {
            if (isCurrentSong) {
                PlaylistGlyphIcon(
                    glyph = PlaylistGlyph.Equalizer,
                    tint = KcpTheme.colors.accent,
                    modifier = Modifier.size(20.dp),
                )
            } else {
                Text(
                    text = rowNumber.toString(),
                    style = MaterialTheme.typography.bodyMedium,
                    color = KcpTheme.colors.textSecondary,
                )
            }
        }
        Row(
            modifier = Modifier
                .weight(2.2f)
                .padding(horizontal = KcpSpacing.xs),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(KcpSpacing.sm),
        ) {
            PlaylistArtwork(
                identity = song.id,
                title = song.title,
                size = 42.dp,
                cornerRadius = KcpRadii.sm,
            )
            Text(
                text = song.title,
                modifier = Modifier.weight(1f),
                style = MaterialTheme.typography.bodyLarge,
                color = if (isCurrentSong) KcpTheme.colors.accent else KcpTheme.colors.textPrimary,
                fontWeight = if (isCurrentSong) FontWeight.SemiBold else FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        SongMetadataCell(song.artist, Modifier.weight(1.2f))
        SongMetadataCell(song.album ?: "单曲", Modifier.weight(1.5f))
        Box(
            modifier = Modifier
                .weight(0.72f)
                .padding(horizontal = KcpSpacing.xs),
            contentAlignment = Alignment.CenterStart,
        ) {
            QualityBadge(song.quality)
        }
        SongMetadataCell(formatDuration(song.durationMs), Modifier.weight(0.72f))
        Row(
            modifier = Modifier.width(104.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceEvenly,
        ) {
            SongRowAction(
                glyph = if (isPlaying) PlaylistGlyph.Pause else PlaylistGlyph.Play,
                contentDescription = if (isPlaying) "暂停${song.title}" else "播放${song.title}",
                emphasized = true,
                onClick = onPlayPause,
            )
            RoundIconButton(
                graphic = KcpIconGraphic.More,
                contentDescription = "${song.title}的更多操作",
                onClick = onOverflow,
                subtle = true,
            )
        }
    }
    HorizontalDivider(
        modifier = Modifier.padding(start = 60.dp),
        color = KcpTheme.colors.divider.copy(alpha = 0.42f),
    )
}

@Composable
private fun SongMetadataCell(text: String, modifier: Modifier) {
    Text(
        text = text,
        modifier = modifier.padding(horizontal = KcpSpacing.xs),
        style = MaterialTheme.typography.bodyMedium,
        color = KcpTheme.colors.textSecondary,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
    )
}

@Composable
private fun QualityBadge(quality: AudioQuality) {
    val (label, color) = when (quality) {
        AudioQuality.Standard -> "标准" to Color(0xFF6D8093)
        AudioQuality.HighQuality -> "HQ" to Color(0xFFB08248)
        AudioQuality.SuperQuality -> "SQ" to Color(0xFF708567)
        AudioQuality.HiRes -> "Hi-Res" to Color(0xFF6D70A5)
    }
    Box(
        modifier = Modifier
            .border(1.dp, color.copy(alpha = 0.62f), RoundedCornerShape(4.dp))
            .padding(horizontal = 5.dp, vertical = 1.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = color,
            maxLines = 1,
        )
    }
}

@Composable
private fun SongRowAction(
    glyph: PlaylistGlyph,
    contentDescription: String,
    emphasized: Boolean,
    onClick: () -> Unit,
) {
    Box(
        modifier = Modifier
            .size(KcpDimensions.minimumTouchTarget)
            .clip(CircleShape)
            .background(
                if (emphasized) KcpTheme.colors.glassStrong.copy(alpha = 0.86f)
                else Color.Transparent,
            )
            .clickable(role = Role.Button, onClick = onClick)
            .semantics {
                role = Role.Button
                this.contentDescription = contentDescription
            },
        contentAlignment = Alignment.Center,
    ) {
        PlaylistGlyphIcon(
            glyph = glyph,
            tint = if (emphasized) KcpTheme.colors.accent else KcpTheme.colors.textSecondary,
            modifier = Modifier.size(20.dp),
        )
    }
}

@Composable
private fun RoundIconButton(
    graphic: KcpIconGraphic,
    contentDescription: String,
    onClick: () -> Unit,
    subtle: Boolean = false,
) {
    val content: @Composable () -> Unit = {
        Box(
            modifier = Modifier
                .size(KcpDimensions.minimumTouchTarget)
                .clip(CircleShape)
                .clickable(role = Role.Button, onClick = onClick)
                .semantics {
                    role = Role.Button
                    this.contentDescription = contentDescription
                },
            contentAlignment = Alignment.Center,
        ) {
            KcpIcon(
                graphic = graphic,
                tint = KcpTheme.colors.textPrimary,
                modifier = Modifier.size(22.dp),
            )
        }
    }

    if (subtle) {
        content()
    } else {
        KcpGlassSurface(
            level = GlassLevel.Level1,
            shape = CircleShape,
            content = content,
        )
    }
}

@Composable
private fun PlaylistArtwork(
    identity: String,
    title: String,
    size: Dp,
    cornerRadius: Dp = KcpRadii.lg,
) {
    val palettes = listOf(
        listOf(Color(0xFF254F78), Color(0xFF83B5D7), Color(0xFFF2C5D3)),
        listOf(Color(0xFF617D9B), Color(0xFFB5CCE2), Color(0xFFEBCBD6)),
        listOf(Color(0xFF355A65), Color(0xFF8DB7AF), Color(0xFFF0D5B5)),
        listOf(Color(0xFF504970), Color(0xFFA3A4D1), Color(0xFFF1D5DF)),
        listOf(Color(0xFF49637D), Color(0xFF9FC6DA), Color(0xFFD9CCE6)),
    )
    val colors = palettes[(identity.hashCode() and Int.MAX_VALUE) % palettes.size]
    val shape = RoundedCornerShape(cornerRadius)

    Box(
        modifier = Modifier
            .size(size)
            .clip(shape)
            .background(Brush.linearGradient(colors)),
        contentAlignment = Alignment.Center,
    ) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            drawCircle(
                color = Color.White.copy(alpha = 0.34f),
                radius = this.size.minDimension * 0.08f,
                center = Offset(this.size.width * 0.76f, this.size.height * 0.22f),
            )
            drawLine(
                color = Color.White.copy(alpha = 0.28f),
                start = Offset(0f, this.size.height * 0.72f),
                end = Offset(this.size.width, this.size.height * 0.58f),
                strokeWidth = this.size.minDimension * 0.015f,
                cap = StrokeCap.Round,
            )
        }
        Text(
            text = title.take(1),
            style = if (size >= 100.dp) {
                MaterialTheme.typography.displaySmall
            } else {
                MaterialTheme.typography.titleLarge
            },
            color = Color.White.copy(alpha = 0.84f),
            fontWeight = FontWeight.SemiBold,
        )
    }
}

private enum class PlaylistGlyph {
    Play,
    Pause,
    Download,
    Share,
    Equalizer,
}

@Composable
private fun PlaylistGlyphIcon(
    glyph: PlaylistGlyph,
    tint: Color,
    modifier: Modifier = Modifier,
) {
    Canvas(modifier = modifier) {
        val strokeWidth = 2.dp.toPx()
        val width = size.width
        val height = size.height
        when (glyph) {
            PlaylistGlyph.Play -> drawPath(
                path = Path().apply {
                    moveTo(width * 0.32f, height * 0.22f)
                    lineTo(width * 0.78f, height * 0.5f)
                    lineTo(width * 0.32f, height * 0.78f)
                    close()
                },
                color = tint,
            )

            PlaylistGlyph.Pause -> {
                drawRoundRect(
                    color = tint,
                    topLeft = Offset(width * 0.28f, height * 0.22f),
                    size = androidx.compose.ui.geometry.Size(width * 0.16f, height * 0.56f),
                    cornerRadius = androidx.compose.ui.geometry.CornerRadius(strokeWidth),
                )
                drawRoundRect(
                    color = tint,
                    topLeft = Offset(width * 0.56f, height * 0.22f),
                    size = androidx.compose.ui.geometry.Size(width * 0.16f, height * 0.56f),
                    cornerRadius = androidx.compose.ui.geometry.CornerRadius(strokeWidth),
                )
            }

            PlaylistGlyph.Download -> {
                drawLine(
                    color = tint,
                    start = Offset(width * 0.5f, height * 0.18f),
                    end = Offset(width * 0.5f, height * 0.64f),
                    strokeWidth = strokeWidth,
                    cap = StrokeCap.Round,
                )
                drawLine(
                    color = tint,
                    start = Offset(width * 0.3f, height * 0.48f),
                    end = Offset(width * 0.5f, height * 0.68f),
                    strokeWidth = strokeWidth,
                    cap = StrokeCap.Round,
                )
                drawLine(
                    color = tint,
                    start = Offset(width * 0.7f, height * 0.48f),
                    end = Offset(width * 0.5f, height * 0.68f),
                    strokeWidth = strokeWidth,
                    cap = StrokeCap.Round,
                )
                drawLine(
                    color = tint,
                    start = Offset(width * 0.22f, height * 0.82f),
                    end = Offset(width * 0.78f, height * 0.82f),
                    strokeWidth = strokeWidth,
                    cap = StrokeCap.Round,
                )
            }

            PlaylistGlyph.Share -> {
                drawRoundRect(
                    color = tint,
                    topLeft = Offset(width * 0.18f, height * 0.38f),
                    size = androidx.compose.ui.geometry.Size(width * 0.58f, height * 0.45f),
                    cornerRadius = androidx.compose.ui.geometry.CornerRadius(width * 0.08f),
                    style = Stroke(width = strokeWidth),
                )
                drawLine(
                    color = tint,
                    start = Offset(width * 0.48f, height * 0.54f),
                    end = Offset(width * 0.78f, height * 0.22f),
                    strokeWidth = strokeWidth,
                    cap = StrokeCap.Round,
                )
                drawLine(
                    color = tint,
                    start = Offset(width * 0.56f, height * 0.22f),
                    end = Offset(width * 0.78f, height * 0.22f),
                    strokeWidth = strokeWidth,
                    cap = StrokeCap.Round,
                )
                drawLine(
                    color = tint,
                    start = Offset(width * 0.78f, height * 0.22f),
                    end = Offset(width * 0.78f, height * 0.44f),
                    strokeWidth = strokeWidth,
                    cap = StrokeCap.Round,
                )
            }

            PlaylistGlyph.Equalizer -> {
                listOf(0.25f to 0.52f, 0.5f to 0.76f, 0.75f to 0.38f).forEach { (x, top) ->
                    drawLine(
                        color = tint,
                        start = Offset(width * x, height * top),
                        end = Offset(width * x, height * 0.82f),
                        strokeWidth = strokeWidth,
                        cap = StrokeCap.Round,
                    )
                }
            }
        }
    }
}

internal fun formatDuration(durationMs: Long?): String {
    val totalSeconds = (durationMs ?: 0L).coerceAtLeast(0L) / 1_000L
    val minutes = totalSeconds / 60L
    val seconds = totalSeconds % 60L
    return "$minutes:${seconds.toString().padStart(2, '0')}"
}
