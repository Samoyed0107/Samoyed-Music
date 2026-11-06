package com.wenking.samoyedmusic.feature.search

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.TextButton
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.wenking.samoyedmusic.core.design.KcpRadii
import com.wenking.samoyedmusic.core.design.KcpSpacing
import com.wenking.samoyedmusic.core.design.KcpTheme
import coil3.compose.AsyncImage
import java.util.Locale

@Composable
internal fun SearchResultsPlaylists(
    submittedQuery: String,
    results: List<SearchPlaylistResult>,
    onPlaylistClick: ((SearchPlaylistResult) -> Unit)?,
    qualifiedRowKeys: Map<String, String> = emptyMap(),
    gidOnlySaveEligible: Set<String> = emptySet(),
    onGidOnlySave: ((SearchPlaylistResult) -> Unit)? = null,
    pagination: SearchPaginationState? = null,
    onLoadMore: (() -> Unit)? = null,
    modifier: Modifier = Modifier,
) {
    if (results.isEmpty()) {
        SearchPlaylistsEmptyState(
            submittedQuery = submittedQuery,
            modifier = modifier,
        )
        return
    }

    BoxWithConstraints(
        modifier = modifier
            .fillMaxWidth()
            .padding(top = KcpSpacing.lg),
    ) {
        val columnCount = when {
            maxWidth >= 960.dp -> 4
            maxWidth >= 680.dp -> 3
            else -> 2
        }

        LazyVerticalGrid(
            columns = GridCells.Fixed(columnCount),
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(bottom = KcpSpacing.xl),
            horizontalArrangement = Arrangement.spacedBy(KcpSpacing.lg),
            verticalArrangement = Arrangement.spacedBy(KcpSpacing.xl),
        ) {
            items(
                items = results,
                key = { result -> qualifiedRowKeys[result.playlist.id] ?: result.playlist.id },
            ) { result ->
                SearchPlaylistCard(
                    result = result,
                    onClick = onPlaylistClick
                        ?.takeIf { result.detailActionEnabled }
                        ?.let { callback -> { callback(result) } },
                    onGidOnlySave = onGidOnlySave
                        ?.takeIf { !result.detailActionEnabled && result.playlist.id in gidOnlySaveEligible }
                        ?.let { callback -> { callback(result) } },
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
private fun SearchPlaylistCard(
    result: SearchPlaylistResult,
    onClick: (() -> Unit)?,
    onGidOnlySave: (() -> Unit)? = null,
    modifier: Modifier = Modifier,
) {
    var confirmGidOnlySave by remember(result.playlist.id) { mutableStateOf(false) }
    if (confirmGidOnlySave && onGidOnlySave != null) {
        AlertDialog(
            onDismissRequest = { confirmGidOnlySave = false },
            title = { Text("确认收藏公开歌单") },
            text = { Text("此歌单只有酷狗 GID，无法打开详情。Debug 受控操作将尝试真实收藏，并根据账号 Root 回读核对结果；结果不明确时不要重复提交。") },
            confirmButton = {
                TextButton(onClick = {
                    confirmGidOnlySave = false
                    onGidOnlySave()
                }) { Text("执行真实收藏") }
            },
            dismissButton = { TextButton(onClick = { confirmGidOnlySave = false }) { Text("取消") } },
        )
    }
    val cardModifier = modifier
        .fillMaxWidth()
        .clip(RoundedCornerShape(KcpRadii.md))
        .let { base ->
            if (onClick == null) {
                base
            } else {
                base
                    .clickable(role = Role.Button, onClick = onClick)
                    .semantics {
                        role = Role.Button
                        contentDescription = buildString {
                            append("打开歌单").append(result.playlist.title)
                            result.playlist.songCount?.let { append("，").append(it).append(" 首") }
                        }
                    }
            }
        }
    Column(
        modifier = cardModifier,
        verticalArrangement = Arrangement.spacedBy(KcpSpacing.xxs),
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .aspectRatio(1.22f),
        ) {
            if (result.artworkUrl != null || result.artworkIdentity == null) {
                SearchRemotePlaylistArtwork(
                    title = result.playlist.title,
                    artworkUrl = result.artworkUrl,
                    modifier = Modifier.fillMaxSize(),
                )
            } else {
                SearchResultArtwork(
                    identity = result.artworkIdentity,
                    modifier = Modifier.fillMaxSize(),
                )
            }
        }
        Text(
            text = result.playlist.title,
            modifier = Modifier.padding(top = KcpSpacing.xxs),
            style = MaterialTheme.typography.bodyLarge,
            color = KcpTheme.colors.textPrimary,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        result.creator?.let { creator ->
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(KcpSpacing.xxs),
            ) {
                Box(
                    modifier = Modifier
                        .size(16.dp)
                        .clip(CircleShape)
                        .background(KcpTheme.colors.accentSoft),
                )
                Text(
                    text = creator,
                    style = MaterialTheme.typography.bodySmall,
                    color = KcpTheme.colors.textSecondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        val metadata = listOfNotNull(
            result.playlist.songCount?.let { "$it 首" },
            result.playCount?.let { "${formatPlaylistPlayCount(it)}播放" },
        ).joinToString(" · ")
        metadata.takeIf(String::isNotEmpty)?.let { value ->
            Text(
                text = value,
                style = MaterialTheme.typography.bodySmall,
                color = KcpTheme.colors.textSecondary.copy(alpha = 0.86f),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        if (!result.detailActionEnabled) {
            Text(
                text = "当前条目暂不支持打开",
                style = MaterialTheme.typography.bodySmall,
                color = KcpTheme.colors.textSecondary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (onGidOnlySave != null) {
                Text(
                    text = "收藏到账号",
                    modifier = Modifier.clickable(role = Role.Button) { confirmGidOnlySave = true },
                    style = MaterialTheme.typography.bodySmall,
                    fontWeight = FontWeight.SemiBold,
                    color = KcpTheme.colors.textPrimary,
                )
            }
        }
    }
}

@Composable
private fun SearchRemotePlaylistArtwork(
    title: String,
    artworkUrl: String?,
    modifier: Modifier = Modifier,
) {
    Box(
        modifier = modifier
            .clip(RoundedCornerShape(KcpRadii.md))
            .background(KcpTheme.colors.accentSoft),
    ) {
        artworkUrl?.let { url ->
            AsyncImage(
                model = url,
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
