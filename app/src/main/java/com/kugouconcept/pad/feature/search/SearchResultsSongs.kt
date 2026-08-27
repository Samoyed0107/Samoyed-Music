package com.kugouconcept.pad.feature.search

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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.kugouconcept.pad.core.design.GlassLevel
import com.kugouconcept.pad.core.design.KcpDimensions
import com.kugouconcept.pad.core.design.KcpGlassSurface
import com.kugouconcept.pad.core.design.KcpRadii
import com.kugouconcept.pad.core.design.KcpSpacing
import com.kugouconcept.pad.core.design.KcpTheme
import com.kugouconcept.pad.core.model.Song
import com.kugouconcept.pad.playback.PlayerUiState

@Composable
internal fun SearchResultTabs(
    selectedCategory: SearchResultCategory,
    enabledCategories: Set<SearchResultCategory>,
    onCategorySelected: (SearchResultCategory) -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(top = KcpSpacing.md)
            .height(52.dp),
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.Bottom,
    ) {
        Row(
            modifier = Modifier
                .widthIn(max = 520.dp)
                .fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceEvenly,
            verticalAlignment = Alignment.Bottom,
        ) {
            visibleSearchResultCategories.forEach { category ->
                ResultTabLabel(
                    category = category,
                    selected = category == selectedCategory,
                    enabled = category in enabledCategories,
                    onClick = { onCategorySelected(category) },
                )
            }
        }
    }
}

@Composable
private fun ResultTabLabel(
    category: SearchResultCategory,
    selected: Boolean,
    enabled: Boolean,
    onClick: () -> Unit,
) {
    Column(
        modifier = Modifier
            .width(72.dp)
            .fillMaxHeight()
            .then(
                if (enabled) {
                    Modifier.clickable(role = Role.Tab, onClick = onClick)
                } else {
                    Modifier
                },
            ),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Bottom,
    ) {
        Text(
            text = category.label,
            style = MaterialTheme.typography.titleMedium,
            color = if (selected) KcpTheme.colors.textPrimary else KcpTheme.colors.textSecondary,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
        )
        Spacer(modifier = Modifier.height(10.dp))
        Box(
            modifier = Modifier
                .width(46.dp)
                .height(2.dp)
                .background(
                    if (selected) KcpTheme.colors.accent.copy(alpha = 0.82f) else Color.Transparent,
                    RoundedCornerShape(KcpRadii.pill),
                ),
        )
    }
}

@Composable
internal fun SearchResultsSongs(
    submittedQuery: String,
    results: SearchSongResults,
    playerState: PlayerUiState,
    onPlayAll: () -> Unit,
    onPlayResult: (Int) -> Unit,
    onSongOverflow: (Song) -> Unit,
    modifier: Modifier = Modifier,
) {
    if (results.songs.isEmpty()) {
        SearchNoResults(
            submittedQuery = submittedQuery,
            modifier = modifier,
        )
        return
    }

    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(top = KcpSpacing.md),
    ) {
        SearchResultsActionRow(
            totalCount = results.totalCount,
            onPlayAll = onPlayAll,
        )
        Spacer(modifier = Modifier.height(KcpSpacing.sm))
        SearchSongTableHeader()
        LazyColumn(modifier = Modifier.fillMaxSize()) {
            itemsIndexed(
                items = results.songs,
                key = { _, result -> result.id },
            ) { index, result ->
                val isCurrentSong = playerState.currentSong?.id == result.song.id
                SearchSongRow(
                    rowNumber = index + 1,
                    result = result,
                    isCurrentSong = isCurrentSong,
                    isPlaying = isCurrentSong && playerState.isPlaying,
                    onPlayPause = { onPlayResult(index) },
                    onOverflow = { onSongOverflow(result.song) },
                )
                HorizontalDivider(
                    color = KcpTheme.colors.divider.copy(alpha = 0.48f),
                    thickness = 0.5.dp,
                )
            }
        }
    }
}

@Composable
private fun SearchResultsActionRow(
    totalCount: Int,
    onPlayAll: () -> Unit,
) {
    BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
        val compact = maxWidth < 820.dp
        val leftContent: @Composable () -> Unit = {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(KcpSpacing.sm),
            ) {
                Text(
                    text = "共 $totalCount 首",
                    style = MaterialTheme.typography.bodyLarge,
                    color = KcpTheme.colors.textSecondary,
                )
                SearchPlayAllButton(onClick = onPlayAll)
            }
        }
        val rightContent: @Composable () -> Unit = {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(KcpSpacing.sm),
            ) {
                PassiveResultControl(
                    label = "默认排序",
                    glyph = SearchResultGlyph.Sort,
                )
                PassiveResultControl(
                    label = "音质筛选",
                    glyph = SearchResultGlyph.Filter,
                )
            }
        }

        if (compact) {
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(KcpSpacing.xs),
            ) {
                Row(modifier = Modifier.fillMaxWidth()) {
                    leftContent()
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.End,
                ) {
                    rightContent()
                }
            }
        } else {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = KcpDimensions.minimumTouchTarget),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                leftContent()
                Spacer(modifier = Modifier.weight(1f))
                rightContent()
            }
        }
    }
}

@Composable
private fun SearchPlayAllButton(onClick: () -> Unit) {
    Row(
        modifier = Modifier
            .height(KcpDimensions.minimumTouchTarget)
            .clip(RoundedCornerShape(KcpRadii.pill))
            .background(KcpTheme.colors.glassStrong.copy(alpha = 0.88f))
            .clickable(role = Role.Button, onClick = onClick)
            .semantics {
                role = Role.Button
                contentDescription = "播放全部搜索结果"
            }
            .padding(horizontal = KcpSpacing.md),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(KcpSpacing.xs),
    ) {
        SearchResultIcon(
            glyph = SearchResultGlyph.Play,
            tint = KcpTheme.colors.textPrimary,
            modifier = Modifier.size(18.dp),
        )
        Text(
            text = "播放全部",
            style = MaterialTheme.typography.bodyMedium,
            color = KcpTheme.colors.textPrimary,
            fontWeight = FontWeight.Medium,
        )
    }
}

@Composable
private fun PassiveResultControl(
    label: String,
    glyph: SearchResultGlyph,
) {
    KcpGlassSurface(
        level = GlassLevel.Level1,
        shape = RoundedCornerShape(KcpRadii.pill),
        modifier = Modifier.height(KcpDimensions.minimumTouchTarget),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = KcpSpacing.md),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(KcpSpacing.xs),
        ) {
            SearchResultIcon(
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
}

@Composable
private fun SearchSongTableHeader() {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(42.dp)
            .clip(RoundedCornerShape(KcpRadii.md))
            .background(KcpTheme.colors.glassSubtle.copy(alpha = 0.50f))
            .padding(horizontal = KcpSpacing.xs),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        TableHeader(text = "#", modifier = Modifier.width(52.dp))
        TableHeader(text = "歌曲", modifier = Modifier.weight(2.2f))
        TableHeader(text = "歌手", modifier = Modifier.weight(1.2f))
        TableHeader(text = "专辑", modifier = Modifier.weight(1.5f))
        TableHeader(text = "音质", modifier = Modifier.weight(0.72f))
        TableHeader(text = "时长", modifier = Modifier.weight(0.72f))
        TableHeader(text = "操作", modifier = Modifier.width(104.dp))
    }
}

@Composable
private fun RowScope.TableHeader(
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
private fun SearchSongRow(
    rowNumber: Int,
    result: SearchSongResult,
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
                SearchResultIcon(
                    glyph = SearchResultGlyph.Equalizer,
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
            SearchResultArtwork(
                identity = result.artworkIdentity,
                modifier = Modifier.size(42.dp),
            )
            Text(
                text = result.song.title,
                modifier = Modifier.weight(1f),
                style = MaterialTheme.typography.bodyLarge,
                color = KcpTheme.colors.textPrimary,
                fontWeight = if (isCurrentSong) FontWeight.SemiBold else FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        ResultMetadataCell(
            text = result.song.artist,
            modifier = Modifier.weight(1.2f),
        )
        ResultMetadataCell(
            text = result.albumTitle,
            modifier = Modifier.weight(1.5f),
        )
        Box(
            modifier = Modifier
                .weight(0.72f)
                .padding(horizontal = KcpSpacing.xs),
            contentAlignment = Alignment.CenterStart,
        ) {
            SearchQualityBadge(result.qualityLabel)
        }
        ResultMetadataCell(
            text = formatSearchDuration(result.song.durationMs),
            modifier = Modifier.weight(0.72f),
        )
        Row(
            modifier = Modifier.width(104.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceEvenly,
        ) {
            SearchRowAction(
                glyph = if (isPlaying) SearchResultGlyph.Pause else SearchResultGlyph.Play,
                contentDescription = if (isPlaying) {
                    "暂停${result.song.title}"
                } else {
                    "播放${result.song.title}"
                },
                emphasized = true,
                onClick = onPlayPause,
            )
            SearchRowAction(
                glyph = SearchResultGlyph.More,
                contentDescription = "${result.song.title}的更多操作",
                emphasized = false,
                onClick = onOverflow,
            )
        }
    }
}

@Composable
private fun ResultMetadataCell(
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
private fun SearchQualityBadge(label: String) {
    val badgeColor = if (label == "SQ") Color(0xFF708567) else Color(0xFFB08248)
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
private fun SearchRowAction(
    glyph: SearchResultGlyph,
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
                    Modifier.background(KcpTheme.colors.glassStrong.copy(alpha = 0.86f))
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
        SearchResultIcon(
            glyph = glyph,
            tint = if (emphasized) KcpTheme.colors.textPrimary else KcpTheme.colors.textSecondary,
            modifier = Modifier.size(20.dp),
        )
    }
}

@Composable
private fun SearchNoResults(
    submittedQuery: String,
    modifier: Modifier = Modifier,
) {
    Box(
        modifier = modifier
            .fillMaxWidth()
            .padding(top = KcpSpacing.giant),
        contentAlignment = Alignment.TopCenter,
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(KcpSpacing.xs),
        ) {
            Text(
                text = "未找到相关歌曲",
                style = MaterialTheme.typography.titleMedium,
                color = KcpTheme.colors.textPrimary,
                fontWeight = FontWeight.Medium,
            )
            Text(
                text = "没有找到与“$submittedQuery”匹配的歌曲",
                style = MaterialTheme.typography.bodyMedium,
                color = KcpTheme.colors.textSecondary,
            )
        }
    }
}
