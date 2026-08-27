package com.kugouconcept.pad.feature.favorite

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
import androidx.compose.foundation.layout.fillMaxHeight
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
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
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
fun FavoritesScreen(
    playerState: PlayerUiState,
    onBack: () -> Unit,
    onPlayQueue: (List<Song>, Int) -> Unit,
    onPlayPause: () -> Unit,
    onSongOverflow: (Song) -> Unit,
    modifier: Modifier = Modifier,
    onSearch: () -> Unit = {},
    onSort: () -> Unit = {},
    onManage: () -> Unit = {},
) {
    val state = rememberFavoritesUiState()
    val visibleSongs = when {
        state.selectedCollection != FavoriteCollectionSegment.Favorites -> emptyList()
        state.selectedCategory != FavoriteContentCategory.Songs -> emptyList()
        else -> FakeFavoritesData.songs
    }

    Box(modifier = modifier.fillMaxSize()) {
        FavoritesAmbientBackground()
        KcpPage {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(top = KcpSpacing.xs),
            ) {
                FavoritesHeader(
                    selectedCollection = state.selectedCollection,
                    onCollectionSelected = state::selectCollection,
                    onBack = onBack,
                )
                FavoriteCategoryTabs(
                    selectedCategory = state.selectedCategory,
                    onCategorySelected = state::selectCategory,
                )

                if (visibleSongs.isNotEmpty()) {
                    FavoriteSongsContent(
                        songs = visibleSongs,
                        playerState = playerState,
                        onPlayAll = {
                            favoritePlaybackRequest(visibleSongs, 0)?.let { request ->
                                onPlayQueue(request.queue, request.startIndex)
                            }
                        },
                        onPlaySong = { index ->
                            val song = visibleSongs.getOrNull(index) ?: return@FavoriteSongsContent
                            val playback = favoriteSongPlaybackState(song, playerState)
                            val isFavoriteQueue = playerState.queue.map(Song::id) ==
                                visibleSongs.map(Song::id)

                            if (playback.isCurrent && isFavoriteQueue) {
                                onPlayPause()
                            } else {
                                favoritePlaybackRequest(visibleSongs, index)?.let { request ->
                                    onPlayQueue(request.queue, request.startIndex)
                                }
                            }
                        },
                        onSongOverflow = onSongOverflow,
                        onSearch = onSearch,
                        onSort = onSort,
                        onManage = onManage,
                        modifier = Modifier.weight(1f),
                    )
                } else {
                    FavoritesEmptyState(
                        collection = state.selectedCollection,
                        category = state.selectedCategory,
                        modifier = Modifier.weight(1f),
                    )
                }
            }
        }
    }
}

@Composable
private fun FavoritesHeader(
    selectedCollection: FavoriteCollectionSegment,
    onCollectionSelected: (FavoriteCollectionSegment) -> Unit,
    onBack: () -> Unit,
) {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(68.dp),
    ) {
        KcpGlassSurface(
            level = GlassLevel.Level1,
            shape = CircleShape,
            modifier = Modifier
                .align(Alignment.CenterStart)
                .size(KcpDimensions.minimumTouchTarget)
                .clip(CircleShape)
                .clickable(role = Role.Button, onClick = onBack)
                .semantics {
                    role = Role.Button
                    contentDescription = "返回我的"
                },
        ) {
            Box(contentAlignment = Alignment.Center) {
                KcpIcon(
                    graphic = KcpIconGraphic.Back,
                    tint = KcpTheme.colors.textPrimary,
                    modifier = Modifier.size(22.dp),
                )
            }
        }

        FavoriteSegmentedControl(
            selectedCollection = selectedCollection,
            onCollectionSelected = onCollectionSelected,
            modifier = Modifier
                .align(Alignment.Center)
                .width(312.dp),
        )

        Row(
            modifier = Modifier
                .align(Alignment.CenterEnd)
                .heightIn(min = KcpDimensions.minimumTouchTarget)
                .padding(horizontal = KcpSpacing.xs),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(KcpSpacing.xs),
        ) {
            Box(
                modifier = Modifier
                    .size(38.dp)
                    .clip(CircleShape)
                    .background(KcpTheme.colors.glassSubtle.copy(alpha = 0.70f)),
                contentAlignment = Alignment.Center,
            ) {
                FavoriteGlyphIcon(
                    glyph = FavoriteGlyph.Sync,
                    tint = KcpTheme.colors.textSecondary,
                    modifier = Modifier.size(20.dp),
                )
            }
            Column {
                Text(
                    text = "已同步",
                    style = MaterialTheme.typography.bodyMedium,
                    color = KcpTheme.colors.textSecondary,
                )
                Text(
                    text = "刚刚",
                    style = MaterialTheme.typography.labelMedium,
                    color = KcpTheme.colors.textSecondary.copy(alpha = 0.74f),
                )
            }
        }
    }
}

@Composable
private fun FavoriteSegmentedControl(
    selectedCollection: FavoriteCollectionSegment,
    onCollectionSelected: (FavoriteCollectionSegment) -> Unit,
    modifier: Modifier = Modifier,
) {
    KcpGlassSurface(
        level = GlassLevel.Level1,
        shape = RoundedCornerShape(KcpRadii.pill),
        modifier = modifier.height(52.dp),
    ) {
        Row(
            modifier = Modifier
                .fillMaxSize()
                .padding(4.dp),
        ) {
            FavoriteCollectionSegment.entries.forEach { segment ->
                val selected = segment == selectedCollection
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxHeight()
                        .clip(RoundedCornerShape(KcpRadii.pill))
                        .background(
                            if (selected) {
                                Brush.horizontalGradient(
                                    listOf(
                                        Color.White.copy(alpha = 0.94f),
                                        KcpTheme.colors.accentSoft.copy(alpha = 0.88f),
                                    ),
                                )
                            } else {
                                Brush.horizontalGradient(listOf(Color.Transparent, Color.Transparent))
                            },
                        )
                        .selectable(
                            selected = selected,
                            role = Role.Tab,
                            onClick = { onCollectionSelected(segment) },
                        )
                        .semantics {
                            stateDescription = if (selected) "已选择" else "未选择"
                        },
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = segment.label,
                        style = MaterialTheme.typography.titleMedium,
                        color = if (selected) {
                            KcpTheme.colors.textPrimary
                        } else {
                            KcpTheme.colors.textSecondary
                        },
                        fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                    )
                }
            }
        }
    }
}

@Composable
private fun FavoriteCategoryTabs(
    selectedCategory: FavoriteContentCategory,
    onCategorySelected: (FavoriteContentCategory) -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(60.dp)
            .padding(horizontal = KcpSpacing.giant),
        verticalAlignment = Alignment.Bottom,
    ) {
        FavoriteContentCategory.entries.forEach { category ->
            val selected = category == selectedCategory
            Column(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxHeight()
                    .selectable(
                        selected = selected,
                        role = Role.Tab,
                        onClick = { onCategorySelected(category) },
                    )
                    .semantics {
                        stateDescription = if (selected) "已选择" else "未选择"
                    },
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Bottom,
            ) {
                Text(
                    text = category.label,
                    style = MaterialTheme.typography.titleMedium,
                    color = if (selected) KcpTheme.colors.accent else KcpTheme.colors.textSecondary,
                    fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                )
                Spacer(modifier = Modifier.height(KcpSpacing.sm))
                Box(
                    modifier = Modifier
                        .width(38.dp)
                        .height(2.dp)
                        .background(
                            if (selected) KcpTheme.colors.accent else Color.Transparent,
                            RoundedCornerShape(KcpRadii.pill),
                        ),
                )
            }
        }
    }
}

@Composable
private fun FavoriteSongsContent(
    songs: List<Song>,
    playerState: PlayerUiState,
    onPlayAll: () -> Unit,
    onPlaySong: (Int) -> Unit,
    onSongOverflow: (Song) -> Unit,
    onSearch: () -> Unit,
    onSort: () -> Unit,
    onManage: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(modifier = modifier.fillMaxWidth()) {
        FavoriteActionsRow(
            songCount = songs.size,
            onPlayAll = onPlayAll,
            onSearch = onSearch,
            onSort = onSort,
            onManage = onManage,
        )
        BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
            val showArtist = maxWidth >= 760.dp
            val showDuration = maxWidth >= 620.dp

            Column(modifier = Modifier.fillMaxSize()) {
                FavoriteSongTableHeader(
                    showArtist = showArtist,
                    showDuration = showDuration,
                )
                LazyColumn(modifier = Modifier.fillMaxSize()) {
                    itemsIndexed(
                        items = songs,
                        key = { _, song -> song.id },
                    ) { index, song ->
                        val playback = favoriteSongPlaybackState(song, playerState)
                        FavoriteSongRow(
                            rowNumber = index + 1,
                            song = song,
                            playback = playback,
                            showArtist = showArtist,
                            showDuration = showDuration,
                            onPlay = { onPlaySong(index) },
                            onOverflow = { onSongOverflow(song) },
                        )
                        HorizontalDivider(
                            color = KcpTheme.colors.divider.copy(alpha = 0.46f),
                            thickness = 0.5.dp,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun FavoriteActionsRow(
    songCount: Int,
    onPlayAll: () -> Unit,
    onSearch: () -> Unit,
    onSort: () -> Unit,
    onManage: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 66.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        FavoriteActionButton(
            label = "播放全部",
            glyph = FavoriteGlyph.Play,
            contentDescription = "播放全部收藏歌曲",
            emphasized = true,
            onClick = onPlayAll,
        )
        Text(
            text = "$songCount 首歌曲",
            modifier = Modifier.padding(start = KcpSpacing.lg),
            style = MaterialTheme.typography.bodyLarge,
            color = KcpTheme.colors.textSecondary,
        )
        Spacer(modifier = Modifier.weight(1f))
        FavoriteToolbarAction(
            label = "搜索",
            glyph = FavoriteGlyph.Search,
            onClick = onSearch,
        )
        FavoriteToolbarAction(
            label = "排序",
            glyph = FavoriteGlyph.Sort,
            onClick = onSort,
        )
        FavoriteToolbarAction(
            label = "管理",
            glyph = FavoriteGlyph.Manage,
            onClick = onManage,
        )
    }
}

@Composable
private fun FavoriteActionButton(
    label: String,
    glyph: FavoriteGlyph,
    contentDescription: String,
    emphasized: Boolean,
    onClick: () -> Unit,
) {
    KcpGlassSurface(
        level = GlassLevel.Level1,
        shape = RoundedCornerShape(KcpRadii.pill),
        modifier = Modifier
            .height(KcpDimensions.minimumTouchTarget)
            .clip(RoundedCornerShape(KcpRadii.pill))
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
            FavoriteGlyphIcon(
                glyph = glyph,
                tint = if (emphasized) KcpTheme.colors.accent else KcpTheme.colors.textSecondary,
                modifier = Modifier.size(19.dp),
            )
            Text(
                text = label,
                style = MaterialTheme.typography.bodyLarge,
                color = KcpTheme.colors.textPrimary,
                fontWeight = FontWeight.Medium,
            )
        }
    }
}

@Composable
private fun FavoriteToolbarAction(
    label: String,
    glyph: FavoriteGlyph,
    onClick: () -> Unit,
) {
    Row(
        modifier = Modifier
            .height(KcpDimensions.minimumTouchTarget)
            .clip(RoundedCornerShape(KcpRadii.pill))
            .clickable(role = Role.Button, onClick = onClick)
            .semantics {
                role = Role.Button
                contentDescription = label
            }
            .padding(horizontal = KcpSpacing.sm),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(KcpSpacing.xs),
    ) {
        FavoriteGlyphIcon(
            glyph = glyph,
            tint = KcpTheme.colors.textSecondary,
            modifier = Modifier.size(18.dp),
        )
        Text(
            text = label,
            style = MaterialTheme.typography.bodyMedium,
            color = KcpTheme.colors.textSecondary,
            fontWeight = FontWeight.Medium,
        )
    }
}

@Composable
private fun FavoriteSongTableHeader(
    showArtist: Boolean,
    showDuration: Boolean,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(42.dp)
            .clip(RoundedCornerShape(KcpRadii.md))
            .background(KcpTheme.colors.glassSubtle.copy(alpha = 0.52f))
            .padding(horizontal = KcpSpacing.xs),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        FavoriteTableHeader(text = "#", modifier = Modifier.width(52.dp))
        FavoriteTableHeader(text = "歌曲", modifier = Modifier.weight(2.2f))
        if (showArtist) {
            FavoriteTableHeader(text = "歌手", modifier = Modifier.weight(1.35f))
        }
        if (showDuration) {
            FavoriteTableHeader(text = "时长", modifier = Modifier.width(92.dp))
        }
        FavoriteTableHeader(text = "操作", modifier = Modifier.width(104.dp))
    }
}

@Composable
private fun RowScope.FavoriteTableHeader(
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
private fun FavoriteSongRow(
    rowNumber: Int,
    song: Song,
    playback: FavoriteSongPlaybackState,
    showArtist: Boolean,
    showDuration: Boolean,
    onPlay: () -> Unit,
    onOverflow: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 64.dp)
            .clip(RoundedCornerShape(KcpRadii.sm))
            .background(
                if (playback.isCurrent) {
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
            if (playback.isCurrent) {
                FavoriteGlyphIcon(
                    glyph = FavoriteGlyph.Equalizer,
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
            FavoriteArtwork(song = song)
            Row(
                modifier = Modifier.weight(1f),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(KcpSpacing.xs),
            ) {
                Text(
                    text = song.title,
                    modifier = Modifier.weight(1f, fill = false),
                    style = MaterialTheme.typography.bodyLarge,
                    color = KcpTheme.colors.textPrimary,
                    fontWeight = if (playback.isCurrent) FontWeight.SemiBold else FontWeight.Medium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                FavoriteQualityBadge(quality = song.quality)
            }
        }
        if (showArtist) {
            FavoriteMetadataCell(
                text = song.artist,
                modifier = Modifier.weight(1.35f),
            )
        }
        if (showDuration) {
            FavoriteMetadataCell(
                text = formatFavoriteDuration(song.durationMs),
                modifier = Modifier.width(92.dp),
            )
        }
        Row(
            modifier = Modifier.width(104.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceEvenly,
        ) {
            FavoriteRowAction(
                glyph = if (playback.isPlaying) FavoriteGlyph.Pause else FavoriteGlyph.Play,
                contentDescription = if (playback.isPlaying) {
                    "暂停${song.title}"
                } else {
                    "播放${song.title}"
                },
                emphasized = true,
                onClick = onPlay,
            )
            FavoriteRowAction(
                glyph = FavoriteGlyph.More,
                contentDescription = "${song.title}的更多操作",
                emphasized = false,
                onClick = onOverflow,
            )
        }
    }
}

@Composable
private fun FavoriteMetadataCell(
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
private fun FavoriteArtwork(song: Song) {
    val palettes = listOf(
        listOf(Color(0xFF9BC4D9), Color(0xFFE8B7A1), Color(0xFF56677C)),
        listOf(Color(0xFF8EB5D5), Color(0xFFC5DBE9), Color(0xFFE4C9BF)),
        listOf(Color(0xFFB3A8D8), Color(0xFFF0C5D4), Color(0xFF89B9D5)),
        listOf(Color(0xFF4B607B), Color(0xFF7994B0), Color(0xFFC8D8E8)),
    )
    val paletteIndex = song.id.lastOrNull()?.digitToIntOrNull()?.minus(1) ?: 0
    Box(
        modifier = Modifier
            .size(44.dp)
            .clip(RoundedCornerShape(8.dp))
            .background(Brush.linearGradient(palettes[paletteIndex.mod(palettes.size)])),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = song.title.take(1),
            style = MaterialTheme.typography.titleMedium,
            color = Color.White.copy(alpha = 0.92f),
            fontWeight = FontWeight.SemiBold,
        )
    }
}

@Composable
private fun FavoriteQualityBadge(quality: AudioQuality) {
    val label = when (quality) {
        AudioQuality.Standard -> "标准"
        AudioQuality.HighQuality -> "HQ"
        AudioQuality.SuperQuality -> "SQ"
        AudioQuality.HiRes -> "Hi-Res"
    }
    val badgeColor = when (quality) {
        AudioQuality.HighQuality -> Color(0xFF5D927A)
        AudioQuality.HiRes -> Color(0xFF8D6B37)
        else -> Color(0xFFB07B4B)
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
private fun FavoriteRowAction(
    glyph: FavoriteGlyph,
    contentDescription: String,
    emphasized: Boolean,
    onClick: () -> Unit,
) {
    Box(
        modifier = Modifier
            .size(KcpDimensions.minimumTouchTarget)
            .clip(CircleShape)
            .background(
                if (emphasized) {
                    KcpTheme.colors.glassStrong.copy(alpha = 0.86f)
                } else {
                    Color.Transparent
                },
            )
            .clickable(role = Role.Button, onClick = onClick)
            .semantics {
                role = Role.Button
                this.contentDescription = contentDescription
            },
        contentAlignment = Alignment.Center,
    ) {
        FavoriteGlyphIcon(
            glyph = glyph,
            tint = if (emphasized) KcpTheme.colors.accent else KcpTheme.colors.textSecondary,
            modifier = Modifier.size(19.dp),
        )
    }
}

@Composable
private fun FavoritesEmptyState(
    collection: FavoriteCollectionSegment,
    category: FavoriteContentCategory,
    modifier: Modifier = Modifier,
) {
    val title = when (collection) {
        FavoriteCollectionSegment.Purchased -> "暂无已购${category.label}"
        FavoriteCollectionSegment.Favorites -> "暂无收藏的${category.label}"
    }
    val message = when (collection) {
        FavoriteCollectionSegment.Purchased -> "购买的音乐内容会显示在这里"
        FavoriteCollectionSegment.Favorites -> "喜欢的音乐内容会显示在这里"
    }

    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(bottom = KcpSpacing.giant),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        FavoriteGlyphIcon(
            glyph = FavoriteGlyph.EmptyCollection,
            tint = KcpTheme.colors.textSecondary.copy(alpha = 0.68f),
            modifier = Modifier.size(72.dp),
        )
        Spacer(modifier = Modifier.height(KcpSpacing.lg))
        Text(
            text = title,
            style = MaterialTheme.typography.titleLarge,
            color = KcpTheme.colors.textPrimary,
            fontWeight = FontWeight.SemiBold,
        )
        Spacer(modifier = Modifier.height(KcpSpacing.xs))
        Text(
            text = message,
            style = MaterialTheme.typography.bodyLarge,
            color = KcpTheme.colors.textSecondary,
        )
    }
}

@Composable
private fun FavoritesAmbientBackground() {
    Canvas(modifier = Modifier.fillMaxSize()) {
        drawCircle(
            color = Color(0xFFA9DFFF).copy(alpha = 0.14f),
            radius = size.minDimension * 0.48f,
            center = Offset(size.width * 0.10f, size.height * 0.22f),
        )
        drawCircle(
            color = Color(0xFFD8D1FF).copy(alpha = 0.09f),
            radius = size.minDimension * 0.42f,
            center = Offset(size.width * 0.88f, size.height * 0.26f),
        )
        drawCircle(
            color = Color.White.copy(alpha = 0.34f),
            radius = size.minDimension * 0.50f,
            center = Offset(size.width * 0.52f, size.height * 0.90f),
        )
    }
}

private fun formatFavoriteDuration(durationMs: Long?): String {
    val totalSeconds = durationMs?.coerceAtLeast(0L)?.div(1_000L) ?: return "--:--"
    return "%02d:%02d".format(totalSeconds / 60L, totalSeconds % 60L)
}

private enum class FavoriteGlyph {
    Play,
    Pause,
    Search,
    Sort,
    Manage,
    More,
    Sync,
    Equalizer,
    EmptyCollection,
}

@Composable
private fun FavoriteGlyphIcon(
    glyph: FavoriteGlyph,
    tint: Color,
    modifier: Modifier = Modifier,
) {
    Canvas(modifier = modifier) {
        val w = size.width
        val h = size.height
        val stroke = (size.minDimension * 0.09f).coerceAtLeast(1.6.dp.toPx())

        when (glyph) {
            FavoriteGlyph.Play -> drawPath(
                path = Path().apply {
                    moveTo(w * 0.34f, h * 0.22f)
                    lineTo(w * 0.79f, h * 0.50f)
                    lineTo(w * 0.34f, h * 0.78f)
                    close()
                },
                color = tint,
            )

            FavoriteGlyph.Pause -> {
                drawRoundRect(
                    color = tint,
                    topLeft = Offset(w * 0.28f, h * 0.20f),
                    size = Size(w * 0.15f, h * 0.60f),
                    cornerRadius = CornerRadius(w * 0.05f),
                )
                drawRoundRect(
                    color = tint,
                    topLeft = Offset(w * 0.57f, h * 0.20f),
                    size = Size(w * 0.15f, h * 0.60f),
                    cornerRadius = CornerRadius(w * 0.05f),
                )
            }

            FavoriteGlyph.Search -> {
                drawCircle(
                    color = tint,
                    radius = size.minDimension * 0.27f,
                    center = Offset(w * 0.43f, h * 0.43f),
                    style = Stroke(stroke),
                )
                drawLine(tint, Offset(w * 0.63f, h * 0.63f), Offset(w * 0.83f, h * 0.83f), stroke, StrokeCap.Round)
            }

            FavoriteGlyph.Sort -> {
                drawLine(tint, Offset(w * 0.27f, h * 0.18f), Offset(w * 0.27f, h * 0.82f), stroke, StrokeCap.Round)
                drawLine(tint, Offset(w * 0.17f, h * 0.28f), Offset(w * 0.27f, h * 0.18f), stroke, StrokeCap.Round)
                drawLine(tint, Offset(w * 0.37f, h * 0.28f), Offset(w * 0.27f, h * 0.18f), stroke, StrokeCap.Round)
                drawLine(tint, Offset(w * 0.72f, h * 0.18f), Offset(w * 0.72f, h * 0.82f), stroke, StrokeCap.Round)
                drawLine(tint, Offset(w * 0.62f, h * 0.72f), Offset(w * 0.72f, h * 0.82f), stroke, StrokeCap.Round)
                drawLine(tint, Offset(w * 0.82f, h * 0.72f), Offset(w * 0.72f, h * 0.82f), stroke, StrokeCap.Round)
            }

            FavoriteGlyph.Manage -> listOf(0.28f, 0.50f, 0.72f).forEachIndexed { index, y ->
                drawLine(tint, Offset(w * 0.18f, h * y), Offset(w * 0.76f, h * y), stroke, StrokeCap.Round)
                val knobX = if (index == 1) w * 0.58f else w * 0.36f
                drawCircle(tint, radius = stroke * 0.92f, center = Offset(knobX, h * y))
            }

            FavoriteGlyph.More -> listOf(0.25f, 0.50f, 0.75f).forEach { x ->
                drawCircle(tint, radius = size.minDimension * 0.075f, center = Offset(w * x, h * 0.5f))
            }

            FavoriteGlyph.Sync -> {
                drawArc(
                    color = tint,
                    startAngle = 205f,
                    sweepAngle = 225f,
                    useCenter = false,
                    topLeft = Offset(w * 0.18f, h * 0.18f),
                    size = Size(w * 0.64f, h * 0.64f),
                    style = Stroke(stroke, cap = StrokeCap.Round),
                )
                drawLine(tint, Offset(w * 0.68f, h * 0.16f), Offset(w * 0.82f, h * 0.25f), stroke, StrokeCap.Round)
                drawLine(tint, Offset(w * 0.82f, h * 0.25f), Offset(w * 0.77f, h * 0.40f), stroke, StrokeCap.Round)
            }

            FavoriteGlyph.Equalizer -> listOf(0.22f, 0.40f, 0.58f, 0.76f).forEachIndexed { index, x ->
                val halfHeight = when (index) {
                    0 -> h * 0.16f
                    1 -> h * 0.32f
                    2 -> h * 0.24f
                    else -> h * 0.12f
                }
                drawLine(tint, Offset(w * x, h * 0.5f - halfHeight), Offset(w * x, h * 0.5f + halfHeight), stroke, StrokeCap.Round)
            }

            FavoriteGlyph.EmptyCollection -> {
                drawPath(
                    path = Path().apply {
                        moveTo(w * 0.50f, h * 0.82f)
                        cubicTo(w * 0.41f, h * 0.70f, w * 0.18f, h * 0.55f, w * 0.18f, h * 0.34f)
                        cubicTo(w * 0.18f, h * 0.17f, w * 0.39f, h * 0.12f, w * 0.50f, h * 0.29f)
                        cubicTo(w * 0.61f, h * 0.12f, w * 0.82f, h * 0.17f, w * 0.82f, h * 0.34f)
                        cubicTo(w * 0.82f, h * 0.55f, w * 0.59f, h * 0.70f, w * 0.50f, h * 0.82f)
                    },
                    color = tint,
                    style = Stroke(stroke, cap = StrokeCap.Round),
                )
                drawCircle(tint, radius = w * 0.055f, center = Offset(w * 0.62f, h * 0.55f))
                drawLine(tint, Offset(w * 0.68f, h * 0.54f), Offset(w * 0.68f, h * 0.38f), stroke, StrokeCap.Round)
                drawLine(tint, Offset(w * 0.68f, h * 0.38f), Offset(w * 0.77f, h * 0.41f), stroke, StrokeCap.Round)
            }
        }
    }
}
