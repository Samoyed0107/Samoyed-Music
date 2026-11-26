package com.wenking.samoyedmusic.feature.search

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import com.wenking.samoyedmusic.core.common.CompactPageVisualPolicy
import com.wenking.samoyedmusic.core.design.miniPlayerScrollClearance
import com.wenking.samoyedmusic.core.design.KcpSpacing
import com.wenking.samoyedmusic.core.design.KcpTheme
import com.wenking.samoyedmusic.feature.playlist.LiteGidOnlyPlaylistSaveUiState
import java.util.Locale

@Composable
internal fun SearchResultsPlaylists(
    submittedQuery: String,
    results: List<SearchPlaylistResult>,
    onPlaylistClick: ((SearchPlaylistResult) -> Unit)?,
    qualifiedRowKeys: Map<String, String> = emptyMap(),
    gidOnlySaveStates: Map<String, LiteGidOnlyPlaylistSaveUiState> = emptyMap(),
    onGidOnlySave: ((SearchPlaylistResult) -> Unit)? = null,
    onGidOnlyVerify: (() -> Unit)? = null,
    pagination: SearchPaginationState? = null,
    onLoadMore: (() -> Unit)? = null,
    modifier: Modifier = Modifier,
    scrollHeader: (@Composable () -> Unit)? = null,
) {
    if (results.isEmpty()) {
        Column(modifier = modifier.fillMaxWidth()) {
            scrollHeader?.invoke()
            SearchPlaylistsEmptyState(
                submittedQuery = submittedQuery,
                modifier = Modifier.weight(1f),
            )
        }
        return
    }

    BoxWithConstraints(
        modifier = modifier.fillMaxWidth(),
    ) {
        val isPhone = CompactPageVisualPolicy.isPhoneCompact(maxWidth)
        val columnCount = when {
            maxWidth >= 960.dp -> 5
            maxWidth >= 720.dp -> 4
            maxWidth >= 520.dp -> 3
            else -> 2
        }

        LazyVerticalGrid(
            columns = GridCells.Fixed(columnCount),
            modifier = Modifier
                .fillMaxSize()
                .padding(top = if (isPhone) 4.dp else KcpSpacing.md),
            contentPadding = if (isPhone) {
                PaddingValues(
                    start = 16.dp,
                    end = 16.dp,
                    top = 2.dp,
                    bottom = miniPlayerScrollClearance(CompactPageVisualPolicy.PhoneBottomContentInset),
                )
            } else {
                PaddingValues(bottom = miniPlayerScrollClearance(KcpSpacing.xl))
            },
            horizontalArrangement = Arrangement.spacedBy(if (isPhone) 12.dp else 16.dp),
            verticalArrangement = Arrangement.spacedBy(if (isPhone) 12.dp else 16.dp),
        ) {
            item(key = "search-playlists-scrollable-header", span = { GridItemSpan(maxLineSpan) }) {
                Column {
                    scrollHeader?.invoke()
                    PlaylistResultsHeader(totalCount = results.size, isPhone = isPhone)
                    Spacer(modifier = Modifier.height(if (isPhone) 4.dp else KcpSpacing.sm))
                }
            }
            items(
                items = results,
                key = { result -> qualifiedRowKeys[result.playlist.id] ?: result.playlist.id },
            ) { result ->
                SearchPlaylistCard(
                    result = result,
                    onClick = onPlaylistClick
                        ?.takeIf { result.detailActionEnabled }
                        ?.let { callback -> { callback(result) } },
                    gidOnlySaveState = gidOnlySaveStates[result.playlist.id],
                    onGidOnlyVerify = onGidOnlyVerify,
                    onGidOnlySave = onGidOnlySave
                        ?.takeIf {
                            !result.detailActionEnabled &&
                                gidOnlySaveStates[result.playlist.id] in setOf(
                                    LiteGidOnlyPlaylistSaveUiState.NotSaved,
                                    LiteGidOnlyPlaylistSaveUiState.Failed,
                                )
                        }
                        ?.let { callback -> { callback(result) } },
                    isPhone = isPhone,
                )
            }
            if (pagination != null && onLoadMore != null) {
                item(
                    key = "search-playlists-pagination-footer",
                    span = { GridItemSpan(maxLineSpan) },
                ) {
                    SearchPaginationFooter(pagination, onLoadMore)
                }
            }
        }
    }
}

@Composable
private fun PlaylistResultsHeader(
    totalCount: Int,
    isPhone: Boolean = false,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = if (isPhone) 36.dp else 48.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = "找到 $totalCount 个相关歌单",
            style = if (isPhone) MaterialTheme.typography.bodyMedium else MaterialTheme.typography.titleMedium,
            color = Color(0xFF64748B),
            fontWeight = FontWeight.Normal,
        )
    }
}

@Composable
private fun SearchPlaylistCard(
    result: SearchPlaylistResult,
    onClick: (() -> Unit)?,
    gidOnlySaveState: LiteGidOnlyPlaylistSaveUiState? = null,
    onGidOnlySave: (() -> Unit)? = null,
    onGidOnlyVerify: (() -> Unit)? = null,
    modifier: Modifier = Modifier,
    isPhone: Boolean = false,
) {

    val creatorLabel = result.creator?.takeIf(String::isNotBlank)?.let { "来自 $it" }
    val playCountLabel = result.playCount?.let { "播放 ${formatPlaylistPlayCount(it)}" }
    val songCountLabel = result.playlist.songCount?.let { "$it 首" }
    val subtitle = listOfNotNull(creatorLabel, playCountLabel ?: songCountLabel).joinToString(" · ")
        .ifEmpty { songCountLabel.orEmpty() }

    val cardShape = RoundedCornerShape(if (isPhone) 14.dp else 18.dp)
    val artworkCornerRadius = if (isPhone) 10.dp else 14.dp
    val cardModifier = modifier
        .fillMaxWidth()
        .shadow(
            elevation = 2.dp,
            shape = cardShape,
            spotColor = Color(0x1F0D1A33),
            ambientColor = Color(0x0A00A8FF),
        )
        .border(1.dp, Color(0xE5E0EBF5), cardShape)
        .clip(cardShape)
        .background(Color(0xD9FFFFFF))
        .let { base ->
            if (onClick != null) {
                base
                    .clickable(role = Role.Button, onClick = onClick)
                    .semantics {
                        role = Role.Button
                        contentDescription = buildString {
                            append("打开歌单：").append(result.playlist.title)
                            result.playlist.songCount?.let { append("，").append(it).append(" 首") }
                            result.creator?.let { append("，创建者 ").append(it) }
                        }
                    }
            } else {
                base
            }
        }
        .then(
            if (isPhone) {
                Modifier.padding(10.dp)
            } else {
                Modifier.padding(top = 16.dp, start = 16.dp, end = 16.dp, bottom = 18.dp)
            },
        )

    Column(
        modifier = cardModifier,
        verticalArrangement = Arrangement.spacedBy(if (isPhone) 8.dp else 12.dp),
    ) {
        val artworkModifier = Modifier
            .fillMaxWidth()
            .aspectRatio(1f)
            .clip(RoundedCornerShape(artworkCornerRadius))

        if (result.artworkUrl != null || result.artworkIdentity == null) {
            SearchRemotePlaylistArtwork(
                title = result.playlist.title,
                artworkUrl = result.artworkUrl,
                modifier = artworkModifier,
                cornerRadius = artworkCornerRadius,
            )
        } else {
            SearchResultArtwork(
                identity = result.artworkIdentity,
                modifier = artworkModifier,
            )
        }

        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Text(
                text = result.playlist.title,
                style = MaterialTheme.typography.titleMedium,
                color = Color(0xFF111827),
                fontWeight = FontWeight.Bold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (subtitle.isNotBlank()) {
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodyMedium,
                    color = Color(0xFF73859E),
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            if (!result.detailActionEnabled) {
                Spacer(modifier = Modifier.height(2.dp))
                Text(
                    text = "当前条目暂不支持打开",
                    style = MaterialTheme.typography.bodySmall,
                    color = Color(0xFF73859E),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                when (gidOnlySaveState) {
                    LiteGidOnlyPlaylistSaveUiState.NotSaved -> Text(
                        text = "收藏到账号",
                        modifier = if (onGidOnlySave != null) {
                            Modifier.clickable(role = Role.Button) { onGidOnlySave() }
                        } else Modifier,
                        style = MaterialTheme.typography.bodySmall,
                        fontWeight = FontWeight.SemiBold,
                        color = KcpTheme.colors.accent,
                    )
                    LiteGidOnlyPlaylistSaveUiState.PendingSave -> Text(
                        text = "收藏中 · 待确认",
                        style = MaterialTheme.typography.bodySmall,
                        color = Color(0xFF73859E),
                    )
                    LiteGidOnlyPlaylistSaveUiState.ConfirmedSaved -> Text(
                        text = "已收藏",
                        style = MaterialTheme.typography.bodySmall,
                        fontWeight = FontWeight.SemiBold,
                        color = KcpTheme.colors.accent,
                    )
                    LiteGidOnlyPlaylistSaveUiState.Failed -> Text(
                        text = "收藏失败 · 点此重试",
                        modifier = if (onGidOnlySave != null) {
                            Modifier.clickable(role = Role.Button) { onGidOnlySave() }
                        } else Modifier,
                        style = MaterialTheme.typography.bodySmall,
                        fontWeight = FontWeight.SemiBold,
                        color = KcpTheme.colors.accent,
                    )
                    LiteGidOnlyPlaylistSaveUiState.Ambiguous -> Text(
                        text = "收藏结果待核对 · 点击核对",
                        modifier = if (onGidOnlyVerify != null) {
                            Modifier.clickable(role = Role.Button) { onGidOnlyVerify() }
                        } else Modifier,
                        style = MaterialTheme.typography.bodySmall,
                        color = Color(0xFF73859E),
                    )
                    LiteGidOnlyPlaylistSaveUiState.Unavailable,
                    null,
                    -> Unit
                }
            }
        }
    }
}

@Composable
private fun SearchRemotePlaylistArtwork(
    title: String,
    artworkUrl: String?,
    modifier: Modifier = Modifier,
    cornerRadius: Dp = 14.dp,
) {
    Box(
        modifier = modifier
            .clip(RoundedCornerShape(cornerRadius))
            .background(Color(0xFFF2F2F2)),
    ) {
        if (!artworkUrl.isNullOrBlank()) {
            AsyncImage(
                model = artworkUrl,
                contentDescription = title,
                modifier = Modifier.fillMaxSize(),
                contentScale = ContentScale.Crop,
            )
        }
    }
}

@Composable
private fun SearchPlaylistsEmptyState(
    submittedQuery: String,
    modifier: Modifier = Modifier,
) {
    Box(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp)
            .padding(top = KcpSpacing.giant),
        contentAlignment = Alignment.TopCenter,
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(KcpSpacing.xs),
        ) {
            Text(
                text = "未找到相关歌单",
                style = MaterialTheme.typography.titleMedium,
                color = KcpTheme.colors.textPrimary,
                fontWeight = FontWeight.Medium,
            )
            Text(
                text = "没有找到与“$submittedQuery”匹配的歌单",
                style = MaterialTheme.typography.bodyMedium,
                color = KcpTheme.colors.textSecondary,
            )
        }
    }
}

internal fun formatPlaylistPlayCount(playCount: Long): String = when {
    playCount >= 10_000L -> "%.1f万".format(Locale.ROOT, playCount / 10_000.0)
    else -> playCount.toString()
}
