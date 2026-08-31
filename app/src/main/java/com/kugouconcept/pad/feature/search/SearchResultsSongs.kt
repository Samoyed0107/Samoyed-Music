package com.kugouconcept.pad.feature.search

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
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
import androidx.compose.ui.unit.dp
import com.kugouconcept.pad.core.design.GlassLevel
import com.kugouconcept.pad.core.design.KcpDimensions
import com.kugouconcept.pad.core.design.KcpGlassSurface
import com.kugouconcept.pad.core.design.KcpRadii
import com.kugouconcept.pad.core.design.KcpSpacing
import com.kugouconcept.pad.core.design.KcpTheme
import com.kugouconcept.pad.core.model.Song
import com.kugouconcept.pad.feature.entitydetail.FakeEntityDetailCatalog
import com.kugouconcept.pad.feature.library.components.LibraryDensity
import com.kugouconcept.pad.feature.library.components.LibraryMetadataCell
import com.kugouconcept.pad.feature.library.components.LibrarySongRow
import com.kugouconcept.pad.feature.library.components.LibrarySongTableHeader
import com.kugouconcept.pad.feature.library.components.LibraryTableHeaderCell
import com.kugouconcept.pad.playback.PlayerUiState
import com.kugouconcept.pad.feature.songaction.SongActionContext
import com.kugouconcept.pad.feature.songaction.SongActionRequest
import com.kugouconcept.pad.feature.songaction.SongOverflowAnchor
import com.kugouconcept.pad.feature.songaction.SongDownloadState
import com.kugouconcept.pad.feature.songaction.remoteSongActionRequest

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
    onSongActionRequest: (SongActionRequest) -> Unit,
    onVideoClick: (String) -> Unit,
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
                    onOverflow = { anchor ->
                        onSongActionRequest(
                            remoteSongActionRequest(
                                song = result.song,
                                context = SongActionContext.Search,
                                anchor = anchor,
                                canDownload = true,
                            ),
                        )
                    },
                    onMv = FakeEntityDetailCatalog.videoForSong(result.song.id)
                        ?.let { video -> ({ onVideoClick(video.id) }) },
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
    LibrarySongTableHeader {
        LibraryTableHeaderCell(text = "#", modifier = Modifier.width(LibraryDensity.indexColumnWidth))
        LibraryTableHeaderCell(text = "歌曲", modifier = Modifier.weight(2.2f))
        LibraryTableHeaderCell(text = "歌手", modifier = Modifier.weight(1.2f))
        LibraryTableHeaderCell(text = "专辑", modifier = Modifier.weight(1.5f))
        LibraryTableHeaderCell(text = "音质", modifier = Modifier.weight(0.72f))
        LibraryTableHeaderCell(text = "时长", modifier = Modifier.weight(0.72f))
        LibraryTableHeaderCell(text = "操作", modifier = Modifier.width(LibraryDensity.actionsColumnWidth))
    }
}

@Composable
private fun SearchSongRow(
    rowNumber: Int,
    result: SearchSongResult,
    isCurrentSong: Boolean,
    isPlaying: Boolean,
    onPlayPause: () -> Unit,
    onOverflow: (SongOverflowAnchor?) -> Unit,
    onMv: (() -> Unit)?,
) {
    LibrarySongRow(
        rowNumber = rowNumber,
        title = result.song.title,
        isCurrentSong = isCurrentSong,
        isPlaying = isPlaying,
        onRowPlayback = onPlayPause,
        onOverflow = onOverflow,
        onMv = onMv,
        artwork = {
            SearchResultArtwork(
                identity = result.artworkIdentity,
                modifier = Modifier.size(LibraryDensity.songArtworkSize),
            )
        },
        metadata = {
            LibraryMetadataCell(result.song.artist, Modifier.weight(1.2f))
            LibraryMetadataCell(result.albumTitle, Modifier.weight(1.5f))
            Box(
                modifier = Modifier
                    .weight(0.72f)
                    .padding(horizontal = KcpSpacing.xs),
                contentAlignment = Alignment.CenterStart,
            ) {
                SearchQualityBadge(result.qualityLabel)
            }
            LibraryMetadataCell(formatSearchDuration(result.song.durationMs), Modifier.weight(0.72f))
        },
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
