package com.kugouconcept.pad.feature.localmusic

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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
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
import com.kugouconcept.pad.core.model.Song
import com.kugouconcept.pad.playback.PlayerUiState

@Composable
fun LocalDownloadScreen(
    playerState: PlayerUiState,
    onBack: () -> Unit,
    onPlayQueue: (List<Song>, Int) -> Unit,
    onPlayPause: () -> Unit,
    onTrackOverflow: (LocalDownloadTrack) -> Unit,
    onPageMore: (List<LocalPageAction>) -> Unit,
    modifier: Modifier = Modifier,
    onSearch: () -> Unit = {},
    onSort: () -> Unit = {},
    onManageSongs: () -> Unit = {},
    onScanSongs: () -> Unit = {},
) {
    var selectedSection by rememberSaveable { mutableStateOf(LocalDownloadSection.Local) }
    val visibleTracks = FakeLocalDownloadData.tracks(selectedSection)

    Box(modifier = modifier.fillMaxSize()) {
        LocalAmbientBackground()
        KcpPage {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(top = KcpSpacing.md, bottom = KcpSpacing.sm),
            ) {
                LocalPageHeader(
                    selectedSection = selectedSection,
                    onSectionSelected = { selectedSection = it },
                    onBack = onBack,
                    onMore = { onPageMore(LocalPageActionPolicy.visibleActions) },
                )
                Spacer(modifier = Modifier.height(KcpSpacing.md))
                LocalCategoryTabs()
                Spacer(modifier = Modifier.height(KcpSpacing.sm))
                LocalToolbar(
                    trackCount = visibleTracks.size,
                    onPlayAll = {
                        visibleTracks.firstOrNull()?.let { firstTrack ->
                            localPlaybackRequest(visibleTracks, firstTrack.id)?.let { request ->
                                onPlayQueue(request.queue, request.startIndex)
                            }
                        }
                    },
                    onSearch = onSearch,
                    onSort = onSort,
                    onManageSongs = onManageSongs,
                )
                Spacer(modifier = Modifier.height(KcpSpacing.xs))
                LocalTrackTable(
                    tracks = visibleTracks,
                    playerState = playerState,
                    onPlayTrack = { track ->
                        val isCurrent = playerState.currentSong?.id == track.asPlaybackSong().id
                        if (isCurrent) {
                            onPlayPause()
                        } else {
                            localPlaybackRequest(visibleTracks, track.id)?.let { request ->
                                onPlayQueue(request.queue, request.startIndex)
                            }
                        }
                    },
                    onTrackOverflow = onTrackOverflow,
                    modifier = Modifier.weight(1f),
                )
                if (selectedSection == LocalDownloadSection.Local) {
                    Spacer(modifier = Modifier.height(KcpSpacing.xs))
                    LocalScanStatus(
                        presentation = FakeLocalDownloadData.scanPresentation,
                        onScanSongs = onScanSongs,
                    )
                }
            }
        }
    }
}

@Composable
private fun LocalAmbientBackground() {
    Canvas(modifier = Modifier.fillMaxSize()) {
        drawCircle(
            color = Color(0xFFB9E5FF).copy(alpha = 0.16f),
            radius = size.minDimension * 0.48f,
            center = Offset(size.width * 0.20f, size.height * 0.18f),
        )
        drawCircle(
            color = Color(0xFFD8D4FF).copy(alpha = 0.12f),
            radius = size.minDimension * 0.42f,
            center = Offset(size.width * 0.84f, size.height * 0.22f),
        )
        drawCircle(
            color = Color.White.copy(alpha = 0.34f),
            radius = size.minDimension * 0.52f,
            center = Offset(size.width * 0.50f, size.height * 0.86f),
        )
    }
}

@Composable
private fun LocalPageHeader(
    selectedSection: LocalDownloadSection,
    onSectionSelected: (LocalDownloadSection) -> Unit,
    onBack: () -> Unit,
    onMore: () -> Unit,
) {
    BoxWithConstraints(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 60.dp),
        contentAlignment = Alignment.Center,
    ) {
        val selectorWidth = (maxWidth - 120.dp).coerceIn(240.dp, 480.dp)
        LocalCircleAction(
            graphic = KcpIconGraphic.Back,
            contentDescription = "返回我的",
            onClick = onBack,
            modifier = Modifier.align(Alignment.CenterStart),
        )
        LocalSectionSelector(
            selectedSection = selectedSection,
            onSectionSelected = onSectionSelected,
            modifier = Modifier
                .align(Alignment.Center)
                .width(selectorWidth),
        )
        LocalCircleAction(
            graphic = KcpIconGraphic.More,
            contentDescription = "本地音乐更多操作",
            onClick = onMore,
            modifier = Modifier.align(Alignment.CenterEnd),
        )
    }
}

@Composable
private fun LocalSectionSelector(
    selectedSection: LocalDownloadSection,
    onSectionSelected: (LocalDownloadSection) -> Unit,
    modifier: Modifier = Modifier,
) {
    KcpGlassSurface(
        level = GlassLevel.Level1,
        shape = RoundedCornerShape(KcpRadii.pill),
        modifier = modifier.height(56.dp),
    ) {
        Row(modifier = Modifier.fillMaxSize()) {
            LocalDownloadSection.entries.forEach { section ->
                val isSelected = selectedSection == section
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxSize()
                        .padding(3.dp)
                        .clip(RoundedCornerShape(KcpRadii.pill))
                        .background(
                            if (isSelected) {
                                KcpTheme.colors.glassStrong.copy(alpha = 0.96f)
                            } else {
                                Color.Transparent
                            },
                        )
                        .clickable(role = Role.Tab) { onSectionSelected(section) }
                        .semantics {
                            role = Role.Tab
                            selected = isSelected
                            contentDescription = "${section.label}音乐"
                        },
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = section.label,
                        style = MaterialTheme.typography.titleMedium,
                        color = if (isSelected) {
                            KcpTheme.colors.textPrimary
                        } else {
                            KcpTheme.colors.textSecondary
                        },
                        fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Medium,
                    )
                }
            }
        }
    }
}

@Composable
private fun LocalCategoryTabs() {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(KcpSpacing.huge),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        LocalMediaCategory.entries.forEach { category ->
            val isSelected = category == LocalMediaCategory.Songs
            Column(
                modifier = Modifier.width(72.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Text(
                    text = category.label,
                    style = MaterialTheme.typography.titleMedium,
                    color = if (isSelected) KcpTheme.colors.textPrimary else KcpTheme.colors.textSecondary,
                    fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Medium,
                )
                Spacer(modifier = Modifier.height(KcpSpacing.xs))
                Box(
                    modifier = Modifier
                        .width(if (isSelected) 40.dp else 0.dp)
                        .height(3.dp)
                        .clip(RoundedCornerShape(KcpRadii.pill))
                        .background(if (isSelected) KcpTheme.colors.accent else Color.Transparent),
                )
            }
        }
    }
}

@Composable
private fun LocalToolbar(
    trackCount: Int,
    onPlayAll: () -> Unit,
    onSearch: () -> Unit,
    onSort: () -> Unit,
    onManageSongs: () -> Unit,
) {
    BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
        val compact = maxWidth < 760.dp
        if (compact) {
            Column(verticalArrangement = Arrangement.spacedBy(KcpSpacing.xs)) {
                LocalToolbarPrimary(trackCount = trackCount, onPlayAll = onPlayAll)
                LocalToolbarSecondary(
                    onSearch = onSearch,
                    onSort = onSort,
                    onManageSongs = onManageSongs,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        } else {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = KcpDimensions.minimumTouchTarget),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                LocalToolbarPrimary(trackCount = trackCount, onPlayAll = onPlayAll)
                Spacer(modifier = Modifier.weight(1f))
                LocalToolbarSecondary(
                    onSearch = onSearch,
                    onSort = onSort,
                    onManageSongs = onManageSongs,
                )
            }
        }
    }
}

@Composable
private fun LocalToolbarPrimary(
    trackCount: Int,
    onPlayAll: () -> Unit,
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(KcpSpacing.lg),
    ) {
        LocalToolbarButton(
            label = "播放全部",
            glyph = LocalGlyph.Play,
            contentDescription = "播放全部本地歌曲",
            onClick = onPlayAll,
        )
        Text(
            text = "${trackCount}首歌曲",
            style = MaterialTheme.typography.bodyLarge,
            color = KcpTheme.colors.textSecondary,
        )
    }
}

@Composable
private fun LocalToolbarSecondary(
    onSearch: () -> Unit,
    onSort: () -> Unit,
    onManageSongs: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier,
        horizontalArrangement = Arrangement.End,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        LocalCircleAction(
            graphic = KcpIconGraphic.Search,
            contentDescription = "搜索本地歌曲",
            onClick = onSearch,
        )
        Spacer(modifier = Modifier.width(KcpSpacing.sm))
        LocalToolbarButton(
            label = "默认排序",
            glyph = LocalGlyph.Sort,
            contentDescription = "本地歌曲排序",
            onClick = onSort,
        )
        Spacer(modifier = Modifier.width(KcpSpacing.sm))
        LocalToolbarButton(
            label = "管理歌曲",
            glyph = LocalGlyph.Manage,
            contentDescription = "管理本地歌曲",
            onClick = onManageSongs,
        )
    }
}

@Composable
private fun LocalToolbarButton(
    label: String,
    glyph: LocalGlyph,
    contentDescription: String,
    onClick: () -> Unit,
) {
    KcpGlassSurface(
        level = GlassLevel.Level1,
        shape = RoundedCornerShape(KcpRadii.pill),
        modifier = Modifier
            .height(KcpDimensions.minimumTouchTarget)
            .clickable(role = Role.Button, onClick = onClick)
            .semantics {
                role = Role.Button
                this.contentDescription = contentDescription
            },
    ) {
        Row(
            modifier = Modifier.padding(horizontal = KcpSpacing.md),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(KcpSpacing.xs),
        ) {
            LocalGlyphIcon(
                glyph = glyph,
                tint = KcpTheme.colors.textPrimary,
                modifier = Modifier.size(19.dp),
            )
            Text(
                text = label,
                style = MaterialTheme.typography.bodyMedium,
                color = KcpTheme.colors.textPrimary,
                fontWeight = FontWeight.Medium,
            )
        }
    }
}

@Composable
private fun LocalTrackTable(
    tracks: List<LocalDownloadTrack>,
    playerState: PlayerUiState,
    onPlayTrack: (LocalDownloadTrack) -> Unit,
    onTrackOverflow: (LocalDownloadTrack) -> Unit,
    modifier: Modifier = Modifier,
) {
    BoxWithConstraints(modifier = modifier.fillMaxWidth()) {
        val compact = maxWidth < 780.dp
        val medium = maxWidth < 1_040.dp
        Column(modifier = Modifier.fillMaxSize()) {
            LocalTableHeader(compact = compact, medium = medium)
            LazyColumn(modifier = Modifier.weight(1f)) {
                itemsIndexed(
                    items = tracks,
                    key = { _, track -> track.id },
                ) { index, track ->
                    val playbackSong = track.asPlaybackSong()
                    val isCurrent = playerState.currentSong?.id == playbackSong.id
                    LocalTrackRow(
                        rowNumber = index + 1,
                        track = track,
                        compact = compact,
                        medium = medium,
                        isCurrent = isCurrent,
                        isPlaying = isCurrent && playerState.isPlaying,
                        onPlay = { onPlayTrack(track) },
                        onOverflow = { onTrackOverflow(track) },
                    )
                    HorizontalDivider(
                        color = KcpTheme.colors.divider.copy(alpha = 0.45f),
                        thickness = 0.5.dp,
                    )
                }
            }
        }
    }
}

@Composable
private fun LocalTableHeader(
    compact: Boolean,
    medium: Boolean,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(42.dp)
            .clip(RoundedCornerShape(KcpRadii.md))
            .background(KcpTheme.colors.glassSubtle.copy(alpha = 0.46f))
            .padding(horizontal = KcpSpacing.xs),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        LocalHeaderCell("#", Modifier.width(52.dp))
        LocalHeaderCell("歌曲", Modifier.weight(2.2f))
        if (!compact) LocalHeaderCell("歌手", Modifier.weight(1.2f))
        if (!medium) LocalHeaderCell("专辑", Modifier.weight(1.5f))
        if (!compact) LocalHeaderCell("音质", Modifier.weight(0.70f))
        LocalHeaderCell("时长", Modifier.weight(0.70f))
        LocalHeaderCell("操作", Modifier.width(104.dp))
    }
}

@Composable
private fun RowScope.LocalHeaderCell(text: String, modifier: Modifier) {
    Text(
        text = text,
        modifier = modifier.padding(horizontal = KcpSpacing.xs),
        style = MaterialTheme.typography.labelLarge,
        color = KcpTheme.colors.textSecondary,
        maxLines = 1,
    )
}

@Composable
private fun LocalTrackRow(
    rowNumber: Int,
    track: LocalDownloadTrack,
    compact: Boolean,
    medium: Boolean,
    isCurrent: Boolean,
    isPlaying: Boolean,
    onPlay: () -> Unit,
    onOverflow: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 68.dp)
            .clip(RoundedCornerShape(KcpRadii.sm))
            .background(
                if (isCurrent) KcpTheme.colors.accentSoft.copy(alpha = 0.48f) else Color.Transparent,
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
            if (isCurrent) {
                LocalGlyphIcon(
                    glyph = LocalGlyph.Equalizer,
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
            LocalArtwork(
                track = track,
                modifier = Modifier.size(46.dp),
            )
            Text(
                text = track.title,
                modifier = Modifier.weight(1f),
                style = MaterialTheme.typography.bodyLarge,
                color = KcpTheme.colors.textPrimary,
                fontWeight = if (isCurrent) FontWeight.SemiBold else FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        if (!compact) LocalMetadataCell(track.artist, Modifier.weight(1.2f))
        if (!medium) LocalMetadataCell(track.album, Modifier.weight(1.5f))
        if (!compact) {
            Box(
                modifier = Modifier
                    .weight(0.70f)
                    .padding(horizontal = KcpSpacing.xs),
                contentAlignment = Alignment.CenterStart,
            ) {
                LocalQualityBadge(qualityLabel(track.quality))
            }
        }
        LocalMetadataCell(formatDuration(track.durationMs), Modifier.weight(0.70f))
        Row(
            modifier = Modifier.width(104.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceEvenly,
        ) {
            LocalRowAction(
                graphic = if (isPlaying) LocalGlyph.Pause else LocalGlyph.Play,
                contentDescription = if (isPlaying) "暂停${track.title}" else "播放${track.title}",
                emphasized = true,
                onClick = onPlay,
            )
            LocalRowAction(
                graphic = LocalGlyph.More,
                contentDescription = "${track.title}的更多操作",
                emphasized = false,
                onClick = onOverflow,
            )
        }
    }
}

@Composable
private fun LocalMetadataCell(text: String, modifier: Modifier) {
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
private fun LocalArtwork(
    track: LocalDownloadTrack,
    modifier: Modifier = Modifier,
) {
    val colors = when (track.artworkStyle) {
        LocalArtworkStyle.Autumn -> listOf(Color(0xFFF6C96E), Color(0xFFD77948), Color(0xFF87A264))
        LocalArtworkStyle.Concert -> listOf(Color(0xFF172350), Color(0xFF8B315E), Color(0xFFF58A49))
        LocalArtworkStyle.Coast -> listOf(Color(0xFFB9E9F8), Color(0xFF77BFD7), Color(0xFFF8D5BE))
        LocalArtworkStyle.BlueHour -> listOf(Color(0xFF172D4C), Color(0xFF5979A6), Color(0xFFC2D6E8))
        LocalArtworkStyle.Missing -> listOf(Color(0xFFE6F1FF), Color(0xFFDDE8F8), Color(0xFFF3F7FC))
    }
    Box(
        modifier = modifier
            .clip(RoundedCornerShape(KcpRadii.sm))
            .background(Brush.linearGradient(colors)),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = if (track.artworkStyle == LocalArtworkStyle.Missing) "♪" else track.title.take(1),
            style = MaterialTheme.typography.titleLarge,
            color = if (track.artworkStyle == LocalArtworkStyle.Missing) {
                KcpTheme.colors.accent.copy(alpha = 0.45f)
            } else {
                Color.White.copy(alpha = 0.90f)
            },
            fontWeight = FontWeight.SemiBold,
        )
    }
}

@Composable
private fun LocalQualityBadge(label: String) {
    val color = when (label) {
        "HQ" -> Color(0xFF8A7147)
        "SQ" -> Color(0xFF6D8566)
        "Hi-Res" -> Color(0xFF8C6A35)
        else -> KcpTheme.colors.textSecondary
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
private fun LocalRowAction(
    graphic: LocalGlyph,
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
                    Modifier.background(KcpTheme.colors.glassStrong.copy(alpha = 0.88f))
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
        LocalGlyphIcon(
            glyph = graphic,
            tint = if (emphasized) KcpTheme.colors.textPrimary else KcpTheme.colors.textSecondary,
            modifier = Modifier.size(20.dp),
        )
    }
}

@Composable
private fun LocalScanStatus(
    presentation: LocalScanPresentation,
    onScanSongs: () -> Unit,
) {
    Box(
        modifier = Modifier.fillMaxWidth(),
        contentAlignment = Alignment.Center,
    ) {
        KcpGlassSurface(
            level = GlassLevel.Level1,
            shape = RoundedCornerShape(KcpRadii.lg),
            modifier = Modifier.width(620.dp),
        ) {
            Row(
                modifier = Modifier.padding(horizontal = KcpSpacing.md, vertical = KcpSpacing.sm),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(KcpSpacing.md),
            ) {
                Box(
                    modifier = Modifier
                        .size(34.dp)
                        .clip(RoundedCornerShape(KcpRadii.sm))
                        .background(KcpTheme.colors.accentSoft),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(text = "♫", color = KcpTheme.colors.accent)
                }
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = if (presentation.isScanning) "正在扫描本地音乐库…" else "本地音乐库已更新",
                        style = MaterialTheme.typography.bodyMedium,
                        color = KcpTheme.colors.textPrimary,
                        fontWeight = FontWeight.Medium,
                    )
                    Text(
                        text = "已扫描 ${"%,d".format(presentation.scannedTrackCount)} 首歌曲，更新于 ${presentation.lastUpdatedLabel}",
                        style = MaterialTheme.typography.bodyMedium,
                        color = KcpTheme.colors.textSecondary,
                    )
                }
                LocalCircleAction(
                    graphic = KcpIconGraphic.More,
                    contentDescription = "重新扫描歌曲",
                    onClick = onScanSongs,
                    customGlyph = LocalGlyph.Refresh,
                )
            }
        }
    }
}

@Composable
private fun LocalCircleAction(
    graphic: KcpIconGraphic,
    contentDescription: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    customGlyph: LocalGlyph? = null,
) {
    KcpGlassSurface(
        level = GlassLevel.Level1,
        shape = CircleShape,
        modifier = modifier
            .size(KcpDimensions.minimumTouchTarget)
            .clickable(role = Role.Button, onClick = onClick)
            .semantics {
                role = Role.Button
                this.contentDescription = contentDescription
            },
    ) {
        Box(contentAlignment = Alignment.Center) {
            if (customGlyph != null) {
                LocalGlyphIcon(
                    glyph = customGlyph,
                    tint = KcpTheme.colors.textPrimary,
                    modifier = Modifier.size(20.dp),
                )
            } else {
                KcpIcon(
                    graphic = graphic,
                    tint = KcpTheme.colors.textPrimary,
                    modifier = Modifier.size(21.dp),
                )
            }
        }
    }
}

private enum class LocalGlyph {
    Play,
    Pause,
    More,
    Sort,
    Manage,
    Equalizer,
    Refresh,
}

@Composable
private fun LocalGlyphIcon(
    glyph: LocalGlyph,
    tint: Color,
    modifier: Modifier = Modifier,
) {
    Canvas(modifier = modifier) {
        val w = size.width
        val h = size.height
        val stroke = 2.dp.toPx()
        when (glyph) {
            LocalGlyph.Play -> drawPath(
                path = Path().apply {
                    moveTo(w * 0.34f, h * 0.22f)
                    lineTo(w * 0.78f, h * 0.50f)
                    lineTo(w * 0.34f, h * 0.78f)
                    close()
                },
                color = tint,
            )
            LocalGlyph.Pause -> {
                drawRoundRect(tint, Offset(w * 0.30f, h * 0.22f), androidx.compose.ui.geometry.Size(w * 0.13f, h * 0.56f), androidx.compose.ui.geometry.CornerRadius(w * 0.05f))
                drawRoundRect(tint, Offset(w * 0.57f, h * 0.22f), androidx.compose.ui.geometry.Size(w * 0.13f, h * 0.56f), androidx.compose.ui.geometry.CornerRadius(w * 0.05f))
            }
            LocalGlyph.More -> listOf(0.25f, 0.50f, 0.75f).forEach { x ->
                drawCircle(tint, radius = size.minDimension * 0.075f, center = Offset(w * x, h * 0.50f))
            }
            LocalGlyph.Sort -> {
                drawLine(tint, Offset(w * 0.25f, h * 0.25f), Offset(w * 0.25f, h * 0.75f), stroke, StrokeCap.Round)
                drawLine(tint, Offset(w * 0.25f, h * 0.25f), Offset(w * 0.14f, h * 0.39f), stroke, StrokeCap.Round)
                drawLine(tint, Offset(w * 0.25f, h * 0.25f), Offset(w * 0.36f, h * 0.39f), stroke, StrokeCap.Round)
                drawLine(tint, Offset(w * 0.72f, h * 0.25f), Offset(w * 0.72f, h * 0.75f), stroke, StrokeCap.Round)
                drawLine(tint, Offset(w * 0.72f, h * 0.75f), Offset(w * 0.61f, h * 0.61f), stroke, StrokeCap.Round)
                drawLine(tint, Offset(w * 0.72f, h * 0.75f), Offset(w * 0.83f, h * 0.61f), stroke, StrokeCap.Round)
            }
            LocalGlyph.Manage -> {
                listOf(0.28f, 0.50f, 0.72f).forEachIndexed { index, y ->
                    drawLine(tint, Offset(w * 0.20f, h * y), Offset(w * 0.78f, h * y), stroke, StrokeCap.Round)
                    drawCircle(Color.White, radius = stroke * 1.35f, center = Offset(w * (0.38f + index * 0.14f), h * y))
                    drawCircle(tint, radius = stroke * 0.75f, center = Offset(w * (0.38f + index * 0.14f), h * y))
                }
            }
            LocalGlyph.Equalizer -> listOf(0.24f to 0.48f, 0.50f to 0.74f, 0.76f to 0.40f).forEach { (x, extent) ->
                drawLine(tint, Offset(w * x, h * (0.50f - extent / 2f)), Offset(w * x, h * (0.50f + extent / 2f)), stroke, StrokeCap.Round)
            }
            LocalGlyph.Refresh -> {
                drawArc(tint, 35f, 275f, false, Offset(w * 0.18f, h * 0.18f), androidx.compose.ui.geometry.Size(w * 0.64f, h * 0.64f), style = Stroke(stroke, cap = StrokeCap.Round))
                drawLine(tint, Offset(w * 0.73f, h * 0.22f), Offset(w * 0.80f, h * 0.40f), stroke, StrokeCap.Round)
                drawLine(tint, Offset(w * 0.73f, h * 0.22f), Offset(w * 0.55f, h * 0.27f), stroke, StrokeCap.Round)
            }
        }
    }
}

private fun formatDuration(milliseconds: Long): String {
    val totalSeconds = milliseconds.coerceAtLeast(0L) / 1_000L
    return "%02d:%02d".format(totalSeconds / 60L, totalSeconds % 60L)
}
