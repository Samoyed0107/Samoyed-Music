package com.kugouconcept.pad.feature.recent

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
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
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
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
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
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
fun RecentPlaybackScreen(
    playerState: PlayerUiState,
    onBack: () -> Unit,
    onPlayQueue: (List<Song>, Int) -> Unit,
    onPlayPause: () -> Unit,
    onSongOverflow: (Song) -> Unit,
    modifier: Modifier = Modifier,
    entries: List<RecentSongEntry> = FakeRecentPlaybackData.songEntries,
) {
    var selectedCategory by rememberSaveable { mutableStateOf(RecentPlaybackCategory.Songs) }
    val recentQueue = entries.map(RecentSongEntry::song)

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(KcpTheme.colors.background),
    ) {
        RecentAmbientBackground(modifier = Modifier.fillMaxSize())
        KcpPage {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(vertical = KcpSpacing.lg),
            ) {
                RecentHeader(onBack = onBack)
                RecentCategoryTabs(
                    selectedCategory = selectedCategory,
                    onCategorySelected = { selectedCategory = it },
                )

                when (selectedCategory) {
                    RecentPlaybackCategory.Songs -> if (entries.isEmpty()) {
                        RecentEmptyState(
                            title = FakeRecentPlaybackData.emptySongsTitle,
                            message = FakeRecentPlaybackData.emptySongsMessage,
                            modifier = Modifier
                                .fillMaxWidth()
                                .weight(1f),
                        )
                    } else {
                        RecentSongsContent(
                            entries = entries,
                            playerState = playerState,
                            onPlayAll = {
                                recentPlaybackRequest(entries, startIndex = 0)?.let { request ->
                                    onPlayQueue(request.queue, request.startIndex)
                                }
                            },
                            onPlayEntry = { index ->
                                recentPlaybackRequest(entries, startIndex = index)?.let { request ->
                                    val currentEntry = entries[index]
                                    val isCurrentSong = playerState.currentSong?.id == currentEntry.song.id
                                    val isRecentQueue = playerState.queue.map(Song::id) == recentQueue.map(Song::id)
                                    if (isCurrentSong && isRecentQueue) {
                                        onPlayPause()
                                    } else {
                                        onPlayQueue(request.queue, request.startIndex)
                                    }
                                }
                            },
                            onSongOverflow = onSongOverflow,
                            modifier = Modifier
                                .fillMaxWidth()
                                .weight(1f),
                        )
                    }

                    RecentPlaybackCategory.Playlists -> RecentEmptyState(
                        title = "暂无最近播放的歌单",
                        message = "播放过的歌单会出现在这里",
                        modifier = Modifier
                            .fillMaxWidth()
                            .weight(1f),
                    )

                    RecentPlaybackCategory.Albums -> RecentEmptyState(
                        title = "暂无最近播放的专辑",
                        message = "播放过的专辑会出现在这里",
                        modifier = Modifier
                            .fillMaxWidth()
                            .weight(1f),
                    )

                    RecentPlaybackCategory.Videos -> RecentEmptyState(
                        title = "暂无最近播放的视频",
                        message = "播放过的视频会出现在这里",
                        modifier = Modifier
                            .fillMaxWidth()
                            .weight(1f),
                    )
                }
            }
        }
    }
}

@Composable
private fun RecentHeader(onBack: () -> Unit) {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(KcpDimensions.minimumTouchTarget),
    ) {
        IconButton(
            onClick = onBack,
            modifier = Modifier
                .align(Alignment.CenterStart)
                .size(KcpDimensions.minimumTouchTarget)
                .semantics { contentDescription = "返回我的" },
        ) {
            KcpIcon(
                graphic = KcpIconGraphic.Back,
                tint = KcpTheme.colors.textPrimary,
                modifier = Modifier.size(24.dp),
            )
        }
        Text(
            text = FakeRecentPlaybackData.pageTitle,
            modifier = Modifier.align(Alignment.Center),
            style = MaterialTheme.typography.headlineSmall,
            color = KcpTheme.colors.textPrimary,
            fontWeight = FontWeight.SemiBold,
        )
    }
}

@Composable
private fun RecentCategoryTabs(
    selectedCategory: RecentPlaybackCategory,
    onCategorySelected: (RecentPlaybackCategory) -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = KcpSpacing.xs)
            .height(58.dp),
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.Bottom,
    ) {
        Row(
            modifier = Modifier
                .widthIn(max = 560.dp)
                .fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceEvenly,
            verticalAlignment = Alignment.Bottom,
        ) {
            FakeRecentPlaybackData.categories.forEach { category ->
                val isSelected = category == selectedCategory
                Column(
                    modifier = Modifier
                        .width(76.dp)
                        .height(52.dp)
                        .clickable(role = Role.Tab) { onCategorySelected(category) }
                        .semantics {
                            role = Role.Tab
                            selected = isSelected
                            contentDescription = "最近播放${category.label}"
                        },
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Bottom,
                ) {
                    Text(
                        text = category.label,
                        style = MaterialTheme.typography.titleMedium,
                        color = if (isSelected) {
                            KcpTheme.colors.textPrimary
                        } else {
                            KcpTheme.colors.textSecondary
                        },
                        fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Normal,
                    )
                    Spacer(modifier = Modifier.height(10.dp))
                    Box(
                        modifier = Modifier
                            .width(42.dp)
                            .height(2.dp)
                            .background(
                                color = if (isSelected) KcpTheme.colors.accent else Color.Transparent,
                                shape = RoundedCornerShape(KcpRadii.pill),
                            ),
                    )
                }
            }
        }
    }
}

@Composable
private fun RecentSongsContent(
    entries: List<RecentSongEntry>,
    playerState: PlayerUiState,
    onPlayAll: () -> Unit,
    onPlayEntry: (Int) -> Unit,
    onSongOverflow: (Song) -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier.padding(top = KcpSpacing.sm),
    ) {
        RecentListActionRow(
            songCount = entries.size,
            onPlayAll = onPlayAll,
        )
        Spacer(modifier = Modifier.height(KcpSpacing.xs))
        BoxWithConstraints(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f),
        ) {
            val showArtistColumn = maxWidth >= 720.dp
            Column(modifier = Modifier.fillMaxSize()) {
                RecentSongTableHeader(showArtistColumn = showArtistColumn)
                LazyColumn(modifier = Modifier.fillMaxSize()) {
                    itemsIndexed(
                        items = entries,
                        key = { _, entry -> entry.historyEntryId },
                    ) { index, entry ->
                        val isCurrentSong = playerState.currentSong?.id == entry.song.id
                        RecentSongRow(
                            rowNumber = index + 1,
                            entry = entry,
                            isCurrentSong = isCurrentSong,
                            isPlaying = isCurrentSong && playerState.isPlaying,
                            showArtistColumn = showArtistColumn,
                            onPlay = { onPlayEntry(index) },
                            onOverflow = { onSongOverflow(entry.song) },
                        )
                        HorizontalDivider(
                            color = KcpTheme.colors.divider.copy(alpha = 0.48f),
                            thickness = 0.5.dp,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun RecentListActionRow(
    songCount: Int,
    onPlayAll: () -> Unit,
) {
    BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
        val compact = maxWidth < 820.dp
        val controls: @Composable () -> Unit = {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(KcpSpacing.xs),
            ) {
                RecentPassiveControl(label = "搜索", glyph = RecentGlyph.Search)
                RecentPassiveControl(label = "排序", glyph = RecentGlyph.Sort)
                RecentPassiveControl(label = "管理", glyph = RecentGlyph.Manage)
            }
        }

        if (compact) {
            Column(verticalArrangement = Arrangement.spacedBy(KcpSpacing.xs)) {
                RecentPlayAllAndCount(songCount = songCount, onPlayAll = onPlayAll)
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.End,
                ) {
                    controls()
                }
            }
        } else {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = KcpDimensions.minimumTouchTarget),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                RecentPlayAllAndCount(songCount = songCount, onPlayAll = onPlayAll)
                Spacer(modifier = Modifier.weight(1f))
                controls()
            }
        }
    }
}

@Composable
private fun RecentPlayAllAndCount(
    songCount: Int,
    onPlayAll: () -> Unit,
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(KcpSpacing.lg),
    ) {
        Row(
            modifier = Modifier
                .height(KcpDimensions.minimumTouchTarget)
                .clip(RoundedCornerShape(KcpRadii.pill))
                .background(KcpTheme.colors.glassStrong.copy(alpha = 0.88f))
                .clickable(role = Role.Button, onClick = onPlayAll)
                .semantics {
                    role = Role.Button
                    contentDescription = "播放全部最近播放歌曲"
                }
                .padding(horizontal = KcpSpacing.md),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(KcpSpacing.xs),
        ) {
            RecentIcon(
                glyph = RecentGlyph.Play,
                tint = KcpTheme.colors.accent,
                modifier = Modifier.size(18.dp),
            )
            Text(
                text = "播放全部",
                style = MaterialTheme.typography.bodyLarge,
                color = KcpTheme.colors.textPrimary,
                fontWeight = FontWeight.SemiBold,
            )
        }
        Text(
            text = "${songCount}首歌曲",
            style = MaterialTheme.typography.bodyLarge,
            color = KcpTheme.colors.textSecondary,
        )
    }
}

@Composable
private fun RecentPassiveControl(
    label: String,
    glyph: RecentGlyph,
) {
    Row(
        modifier = Modifier
            .height(KcpDimensions.minimumTouchTarget)
            .padding(horizontal = KcpSpacing.sm),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(KcpSpacing.xs),
    ) {
        RecentIcon(
            glyph = glyph,
            tint = KcpTheme.colors.textSecondary,
            modifier = Modifier.size(18.dp),
        )
        Text(
            text = label,
            style = MaterialTheme.typography.bodyMedium,
            color = KcpTheme.colors.textSecondary,
        )
    }
}

@Composable
private fun RecentSongTableHeader(showArtistColumn: Boolean) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(42.dp)
            .clip(RoundedCornerShape(KcpRadii.md))
            .background(KcpTheme.colors.glassSubtle.copy(alpha = 0.54f))
            .padding(horizontal = KcpSpacing.xs),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        RecentTableHeader(text = "#", modifier = Modifier.width(52.dp))
        RecentTableHeader(text = "歌曲", modifier = Modifier.weight(2.2f))
        if (showArtistColumn) {
            RecentTableHeader(text = "歌手", modifier = Modifier.weight(1.2f))
        }
        RecentTableHeader(text = "时长", modifier = Modifier.weight(0.72f))
        RecentTableHeader(text = "操作", modifier = Modifier.width(104.dp))
    }
}

@Composable
private fun RowScope.RecentTableHeader(
    text: String,
    modifier: Modifier,
) {
    Text(
        text = text,
        modifier = modifier.padding(horizontal = KcpSpacing.xs),
        style = MaterialTheme.typography.labelLarge,
        color = KcpTheme.colors.textSecondary,
        maxLines = 1,
    )
}

@Composable
private fun RecentSongRow(
    rowNumber: Int,
    entry: RecentSongEntry,
    isCurrentSong: Boolean,
    isPlaying: Boolean,
    showArtistColumn: Boolean,
    onPlay: () -> Unit,
    onOverflow: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 64.dp)
            .clip(RoundedCornerShape(KcpRadii.sm))
            .background(
                if (isCurrentSong) {
                    KcpTheme.colors.accentSoft.copy(alpha = 0.48f)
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
                RecentIcon(
                    glyph = RecentGlyph.Equalizer,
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
            RecentArtwork(
                identity = entry.artworkIdentity,
                modifier = Modifier.size(44.dp),
            )
            Row(
                modifier = Modifier.weight(1f),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(KcpSpacing.xs),
            ) {
                Text(
                    text = entry.song.title,
                    modifier = Modifier.weight(1f, fill = false),
                    style = MaterialTheme.typography.bodyLarge,
                    color = KcpTheme.colors.textPrimary,
                    fontWeight = if (isCurrentSong) FontWeight.SemiBold else FontWeight.Medium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                RecentQualityBadge(quality = entry.song.quality)
            }
        }
        if (showArtistColumn) {
            RecentMetadataCell(
                text = entry.song.artist,
                modifier = Modifier.weight(1.2f),
            )
        }
        RecentMetadataCell(
            text = formatRecentDuration(entry.song.durationMs),
            modifier = Modifier.weight(0.72f),
        )
        Row(
            modifier = Modifier.width(104.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceEvenly,
        ) {
            RecentRowAction(
                glyph = if (isPlaying) RecentGlyph.Pause else RecentGlyph.Play,
                contentDescription = if (isPlaying) {
                    "暂停${entry.song.title}"
                } else {
                    "播放${entry.song.title}"
                },
                emphasized = true,
                onClick = onPlay,
            )
            RecentRowAction(
                glyph = RecentGlyph.More,
                contentDescription = "${entry.song.title}的更多操作",
                emphasized = false,
                onClick = onOverflow,
            )
        }
    }
}

@Composable
private fun RecentMetadataCell(
    text: String,
    modifier: Modifier,
) {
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
private fun RecentQualityBadge(quality: AudioQuality) {
    val label = when (quality) {
        AudioQuality.Standard -> null
        AudioQuality.HighQuality -> "HQ"
        AudioQuality.SuperQuality -> "SQ"
        AudioQuality.HiRes -> "Hi-Res"
    } ?: return
    val badgeColor = when (quality) {
        AudioQuality.HighQuality -> Color(0xFF4D9B7D)
        AudioQuality.SuperQuality -> Color(0xFFB08248)
        AudioQuality.HiRes -> Color(0xFF7564B5)
        AudioQuality.Standard -> KcpTheme.colors.textSecondary
    }
    Box(
        modifier = Modifier
            .border(1.dp, badgeColor.copy(alpha = 0.62f), RoundedCornerShape(4.dp))
            .padding(horizontal = 5.dp, vertical = 1.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = badgeColor,
            maxLines = 1,
        )
    }
}

@Composable
private fun RecentRowAction(
    glyph: RecentGlyph,
    contentDescription: String,
    emphasized: Boolean,
    onClick: () -> Unit,
) {
    Box(
        modifier = Modifier
            .size(KcpDimensions.minimumTouchTarget)
            .clip(CircleShape)
            .then(
                if (emphasized) {
                    Modifier.background(KcpTheme.colors.glassStrong.copy(alpha = 0.90f))
                } else {
                    Modifier
                },
            )
            .clickable(role = Role.Button, onClick = onClick)
            .semantics {
                role = Role.Button
                this.contentDescription = contentDescription
            },
        contentAlignment = Alignment.Center,
    ) {
        RecentIcon(
            glyph = glyph,
            tint = if (emphasized) KcpTheme.colors.accent else KcpTheme.colors.textSecondary,
            modifier = Modifier.size(20.dp),
        )
    }
}

@Composable
private fun RecentEmptyState(
    title: String,
    message: String,
    modifier: Modifier = Modifier,
) {
    Box(
        modifier = modifier.padding(top = KcpSpacing.giant),
        contentAlignment = Alignment.TopCenter,
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(KcpSpacing.xs),
        ) {
            KcpGlassSurface(
                level = GlassLevel.Level1,
                shape = CircleShape,
                modifier = Modifier.size(68.dp),
            ) {
                Box(contentAlignment = Alignment.Center) {
                    RecentIcon(
                        glyph = RecentGlyph.HistoryMusic,
                        tint = KcpTheme.colors.accent.copy(alpha = 0.72f),
                        modifier = Modifier.size(38.dp),
                    )
                }
            }
            Spacer(modifier = Modifier.height(KcpSpacing.xs))
            Text(
                text = title,
                style = MaterialTheme.typography.titleMedium,
                color = KcpTheme.colors.textPrimary,
                fontWeight = FontWeight.SemiBold,
            )
            Text(
                text = message,
                style = MaterialTheme.typography.bodyMedium,
                color = KcpTheme.colors.textSecondary,
            )
        }
    }
}

@Composable
private fun RecentArtwork(
    identity: String,
    modifier: Modifier = Modifier,
) {
    val palette = recentArtworkPalettes[(identity.hashCode() and Int.MAX_VALUE) % recentArtworkPalettes.size]
    Box(
        modifier = modifier
            .clip(RoundedCornerShape(9.dp))
            .background(Brush.linearGradient(palette)),
    ) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            drawCircle(
                color = Color.White.copy(alpha = 0.30f),
                radius = size.minDimension * 0.28f,
                center = Offset(size.width * 0.72f, size.height * 0.26f),
            )
            drawPath(
                path = Path().apply {
                    moveTo(0f, size.height * 0.78f)
                    lineTo(size.width * 0.36f, size.height * 0.46f)
                    lineTo(size.width * 0.62f, size.height * 0.72f)
                    lineTo(size.width, size.height * 0.42f)
                    lineTo(size.width, size.height)
                    lineTo(0f, size.height)
                    close()
                },
                color = Color(0xFF20304C).copy(alpha = 0.24f),
            )
        }
    }
}

@Composable
private fun RecentAmbientBackground(modifier: Modifier = Modifier) {
    val background = KcpTheme.colors.background
    Canvas(modifier = modifier) {
        drawRect(
            brush = Brush.linearGradient(
                colors = listOf(
                    background,
                    Color(0xFFF8FAFF),
                    Color(0xFFF2F8FF),
                ),
                start = Offset.Zero,
                end = Offset(size.width, size.height),
            ),
        )
        drawCircle(
            brush = Brush.radialGradient(
                colors = listOf(Color(0xFFBFE6FF).copy(alpha = 0.20f), Color.Transparent),
                center = Offset(size.width * 0.88f, size.height * 0.16f),
                radius = size.minDimension * 0.52f,
            ),
            radius = size.minDimension * 0.52f,
            center = Offset(size.width * 0.88f, size.height * 0.16f),
        )
    }
}

@Composable
private fun RecentIcon(
    glyph: RecentGlyph,
    tint: Color,
    modifier: Modifier = Modifier,
) {
    Canvas(modifier = modifier) {
        val strokeWidth = 1.8.dp.toPx()
        val width = size.width
        val height = size.height
        when (glyph) {
            RecentGlyph.Play -> drawPath(
                path = Path().apply {
                    moveTo(width * 0.34f, height * 0.22f)
                    lineTo(width * 0.78f, height * 0.50f)
                    lineTo(width * 0.34f, height * 0.78f)
                    close()
                },
                color = tint,
            )

            RecentGlyph.Pause -> listOf(0.38f, 0.62f).forEach { x ->
                drawLine(
                    color = tint,
                    start = Offset(width * x, height * 0.24f),
                    end = Offset(width * x, height * 0.76f),
                    strokeWidth = strokeWidth * 1.8f,
                    cap = StrokeCap.Round,
                )
            }

            RecentGlyph.More -> listOf(0.25f, 0.5f, 0.75f).forEach { x ->
                drawCircle(
                    color = tint,
                    radius = size.minDimension * 0.075f,
                    center = Offset(width * x, height * 0.5f),
                )
            }

            RecentGlyph.Equalizer -> listOf(
                0.30f to 0.48f,
                0.50f to 0.72f,
                0.70f to 0.58f,
            ).forEach { (x, barHeight) ->
                drawLine(
                    color = tint,
                    start = Offset(width * x, height * (0.5f - barHeight / 2f)),
                    end = Offset(width * x, height * (0.5f + barHeight / 2f)),
                    strokeWidth = strokeWidth,
                    cap = StrokeCap.Round,
                )
            }

            RecentGlyph.Search -> {
                drawCircle(
                    color = tint,
                    radius = size.minDimension * 0.27f,
                    center = Offset(width * 0.43f, height * 0.43f),
                    style = Stroke(strokeWidth),
                )
                drawLine(
                    color = tint,
                    start = Offset(width * 0.63f, height * 0.63f),
                    end = Offset(width * 0.82f, height * 0.82f),
                    strokeWidth = strokeWidth,
                    cap = StrokeCap.Round,
                )
            }

            RecentGlyph.Sort -> {
                drawLine(tint, Offset(width * 0.25f, height * 0.28f), Offset(width * 0.75f, height * 0.28f), strokeWidth, StrokeCap.Round)
                drawLine(tint, Offset(width * 0.35f, height * 0.50f), Offset(width * 0.75f, height * 0.50f), strokeWidth, StrokeCap.Round)
                drawLine(tint, Offset(width * 0.48f, height * 0.72f), Offset(width * 0.75f, height * 0.72f), strokeWidth, StrokeCap.Round)
            }

            RecentGlyph.Manage -> {
                listOf(0.28f, 0.50f, 0.72f).forEachIndexed { index, y ->
                    val dotX = if (index == 1) 0.68f else 0.30f
                    drawLine(tint, Offset(width * 0.20f, height * y), Offset(width * 0.80f, height * y), strokeWidth, StrokeCap.Round)
                    drawCircle(tint, size.minDimension * 0.065f, Offset(width * dotX, height * y))
                }
            }

            RecentGlyph.HistoryMusic -> {
                drawCircle(
                    color = tint,
                    radius = size.minDimension * 0.34f,
                    center = Offset(width * 0.47f, height * 0.50f),
                    style = Stroke(strokeWidth),
                )
                drawLine(tint, Offset(width * 0.47f, height * 0.50f), Offset(width * 0.47f, height * 0.30f), strokeWidth, StrokeCap.Round)
                drawLine(tint, Offset(width * 0.47f, height * 0.50f), Offset(width * 0.62f, height * 0.58f), strokeWidth, StrokeCap.Round)
                drawLine(tint, Offset(width * 0.68f, height * 0.42f), Offset(width * 0.68f, height * 0.76f), strokeWidth, StrokeCap.Round)
                drawLine(tint, Offset(width * 0.68f, height * 0.42f), Offset(width * 0.82f, height * 0.38f), strokeWidth, StrokeCap.Round)
                drawCircle(tint, size.minDimension * 0.075f, Offset(width * 0.62f, height * 0.76f))
            }
        }
    }
}

internal fun formatRecentDuration(durationMs: Long?): String {
    val totalSeconds = (durationMs ?: 0L).coerceAtLeast(0L) / 1_000L
    return "%02d:%02d".format(totalSeconds / 60L, totalSeconds % 60L)
}

private enum class RecentGlyph {
    Play,
    Pause,
    More,
    Equalizer,
    Search,
    Sort,
    Manage,
    HistoryMusic,
}

private val recentArtworkPalettes = listOf(
    listOf(Color(0xFF6FA8C9), Color(0xFFE7C5C3)),
    listOf(Color(0xFFAD6F91), Color(0xFFE5B9CC)),
    listOf(Color(0xFFD56B5A), Color(0xFF415A79)),
    listOf(Color(0xFF1F3B5B), Color(0xFF829BB9)),
    listOf(Color(0xFF425470), Color(0xFFB7C4D6)),
    listOf(Color(0xFF80B7D1), Color(0xFFE9E8DC)),
    listOf(Color(0xFF6E5943), Color(0xFFB79B75)),
    listOf(Color(0xFF8B5C52), Color(0xFFD6B0A3)),
)
