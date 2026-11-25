package com.wenking.samoyedmusic.feature.search

import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.rememberScrollState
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
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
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
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import com.wenking.samoyedmusic.core.common.CompactPageVisualPolicy
import com.wenking.samoyedmusic.core.design.LocalMiniPlayerClearance
import com.wenking.samoyedmusic.core.design.miniPlayerScrollClearance
import com.wenking.samoyedmusic.core.design.KcpSpacing
import com.wenking.samoyedmusic.core.design.KcpTheme
import com.wenking.samoyedmusic.feature.video.VideoCatalogCard
import com.wenking.samoyedmusic.feature.video.videoCatalogArtworkModel
import com.wenking.samoyedmusic.feature.video.videoCatalogGridColumns
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged

@Composable
internal fun SearchResultsVideos(
    submittedQuery: String,
    results: SearchVideoResults,
    onCanonicalVideoClick: ((SearchVideoResult) -> Unit)?,
    qualifiedRowKeys: Map<String, String> = emptyMap(),
    pagination: SearchPaginationState? = null,
    onLoadMore: (() -> Unit)? = null,
    modifier: Modifier = Modifier,
    scrollHeader: (@Composable () -> Unit)? = null,
    onVisibleVideoIdsChanged: ((List<String>) -> Unit)? = null,
) {
    if (results.videos.isEmpty()) {
        Column(modifier = modifier.fillMaxWidth()) {
            scrollHeader?.invoke()
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp)
                    .padding(top = KcpSpacing.giant),
                contentAlignment = Alignment.TopCenter,
            ) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(
                        text = "未找到相关视频",
                        style = MaterialTheme.typography.titleMedium,
                        color = KcpTheme.colors.textPrimary,
                        fontWeight = FontWeight.Medium,
                    )
                    Text(
                        text = "没有找到与“$submittedQuery”匹配的视频",
                        style = MaterialTheme.typography.bodyMedium,
                        color = KcpTheme.colors.textSecondary,
                    )
                }
            }
        }
        return
    }

    BoxWithConstraints(
        modifier = modifier.fillMaxWidth(),
    ) {
        val isPhone = CompactPageVisualPolicy.isPhoneCompact(maxWidth)
        val columnCount = videoCatalogGridColumns(maxWidth)
        val gridState = rememberLazyGridState()
        val currentRows by rememberUpdatedState(results.videos)
        val currentKeys by rememberUpdatedState(qualifiedRowKeys)
        val currentVisibleCallback by rememberUpdatedState(onVisibleVideoIdsChanged)
        LaunchedEffect(gridState, submittedQuery, onVisibleVideoIdsChanged != null) {
            if (currentVisibleCallback == null) return@LaunchedEffect
            snapshotFlow {
                val visibleKeys = gridState.layoutInfo.visibleItemsInfo.map { it.key }.toSet()
                currentRows.filter { (currentKeys[it.video.id] ?: it.video.id) in visibleKeys }
                    .take(30).map { it.video.id }
            }.distinctUntilChanged().collectLatest { ids ->
                if (ids.isNotEmpty()) {
                    delay(200)
                    currentVisibleCallback?.invoke(ids)
                }
            }
        }

        LazyVerticalGrid(
            state = gridState,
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
            verticalArrangement = Arrangement.spacedBy(if (isPhone) 12.dp else 20.dp),
        ) {
            item(key = "search-videos-scrollable-header", span = { GridItemSpan(maxLineSpan) }) {
                Column {
                    scrollHeader?.invoke()
                    val count = if (results.totalCount > 0) results.totalCount else results.videos.size
                    VideoResultsHeader(totalCount = count, isPhone = isPhone)
                    Spacer(modifier = Modifier.height(if (isPhone) 4.dp else KcpSpacing.sm))
                }
            }
            items(
                items = results.videos,
                key = { result -> qualifiedRowKeys[result.video.id] ?: result.video.id },
            ) { result ->
                SearchVideoCard(
                    result = result,
                    onCanonicalVideoClick = onCanonicalVideoClick,
                )
            }
            if (pagination != null && onLoadMore != null) {
                item(
                    key = "search-videos-pagination-footer",
                    span = { GridItemSpan(maxLineSpan) },
                ) {
                    SearchPaginationFooter(pagination, onLoadMore)
                }
            }
        }
    }
}

@Composable
private fun VideoResultsHeader(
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
            text = "找到 $totalCount 个相关视频",
            style = if (isPhone) MaterialTheme.typography.bodyMedium else MaterialTheme.typography.titleMedium,
            color = Color(0xFF64748B),
            fontWeight = FontWeight.Normal,
        )
    }
}

@Composable
private fun SearchVideoCard(
    result: SearchVideoResult,
    onCanonicalVideoClick: ((SearchVideoResult) -> Unit)?,
    modifier: Modifier = Modifier,
) {
    val click = onCanonicalVideoClick?.let { callback -> { callback(result) } }
    VideoCatalogCard(
        video = result.video,
        artworkUrl = result.relationArtworkUrl,
        onClick = click,
        modifier = modifier,
    )
}

internal fun searchVideoArtworkModel(
    relationArtworkUrl: String?,
    loadFailed: Boolean = false,
): String? {
    return videoCatalogArtworkModel(relationArtworkUrl, loadFailed)
}

@Composable
internal fun SearchRemoteVideoStatus(
    message: String,
    modifier: Modifier = Modifier,
    onRetry: (() -> Unit)? = null,
) {
    Box(
        modifier = modifier
            .fillMaxWidth()
            .padding(bottom = LocalMiniPlayerClearance.current)
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp)
            .padding(top = KcpSpacing.giant),
        contentAlignment = Alignment.TopCenter,
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text(message, color = KcpTheme.colors.textSecondary)
            onRetry?.let { retry -> TextButton(onClick = retry) { Text("重试") } }
        }
    }
}

private fun formatVideoDuration(durationMs: Long): String {
    val totalSeconds = durationMs / 1_000L
    return "${totalSeconds / 60}:${(totalSeconds % 60).toString().padStart(2, '0')}"
}
