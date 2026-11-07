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
import androidx.compose.material3.TextButton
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
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import com.wenking.samoyedmusic.core.design.KcpSpacing
import com.wenking.samoyedmusic.core.design.KcpTheme
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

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
) {
    if (results.videos.isEmpty()) {
        Column(modifier = modifier.fillMaxWidth()) {
            scrollHeader?.invoke()
            Box(
                modifier = Modifier
                    .fillMaxWidth()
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
        modifier = modifier
            .fillMaxWidth()
            .padding(top = KcpSpacing.md),
    ) {
        val columnCount = when {
            maxWidth >= 880.dp -> 4
            maxWidth >= 640.dp -> 3
            else -> 2
        }

        LazyVerticalGrid(
            columns = GridCells.Fixed(columnCount),
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(bottom = KcpSpacing.xl),
            horizontalArrangement = Arrangement.spacedBy(16.dp),
            verticalArrangement = Arrangement.spacedBy(20.dp),
        ) {
            item(key = "search-videos-scrollable-header", span = { GridItemSpan(maxLineSpan) }) {
                Column {
                    scrollHeader?.invoke()
                    val count = if (results.totalCount > 0) results.totalCount else results.videos.size
                    VideoResultsHeader(totalCount = count)
                    Spacer(modifier = Modifier.height(KcpSpacing.sm))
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
private fun VideoResultsHeader(totalCount: Int) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = "找到 $totalCount 个相关视频",
            style = MaterialTheme.typography.titleMedium,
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
    val video = result.video
    var artworkLoadFailed by remember(result.relationArtworkUrl) { mutableStateOf(false) }
    val artworkModel = searchVideoArtworkModel(result.relationArtworkUrl, artworkLoadFailed)
    val artistDisplay = video.artistDisplayNames.takeIf(List<String>::isNotEmpty)?.joinToString("、")

    val cardShape = RoundedCornerShape(18.dp)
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
            if (onCanonicalVideoClick != null) {
                base
                    .clickable(role = Role.Button) { onCanonicalVideoClick(result) }
                    .semantics {
                        role = Role.Button
                        contentDescription = "播放视频：${video.title}"
                    }
            } else {
                base
            }
        }
        .padding(top = 14.dp, start = 14.dp, end = 14.dp, bottom = 18.dp)

    Column(
        modifier = cardModifier,
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        val coverShape = RoundedCornerShape(12.dp)
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .aspectRatio(16f / 9f)
                .clip(coverShape)
                .background(Color(0xFFF2F2F2))
                .semantics {
                    contentDescription = if (artworkModel != null) {
                        "视频封面：${video.title}"
                    } else {
                        "视频封面不可用：${video.title}"
                    }
                },
            contentAlignment = Alignment.Center,
        ) {
            if (artworkModel != null) {
                AsyncImage(
                    model = artworkModel,
                    contentDescription = null,
                    modifier = Modifier.fillMaxSize(),
                    contentScale = ContentScale.Crop,
                    onError = { artworkLoadFailed = true },
                )
            } else {
                Text(
                    text = "暂无封面",
                    style = MaterialTheme.typography.bodyMedium,
                    color = Color(0xFF73859E),
                    fontWeight = FontWeight.Medium,
                )
            }

            video.durationMs
                ?.takeIf { durationMs -> durationMs > 0L }
                ?.let(::formatVideoDuration)
                ?.let { duration ->
                    Box(
                        modifier = Modifier
                            .align(Alignment.BottomEnd)
                            .padding(8.dp)
                            .clip(RoundedCornerShape(6.dp))
                            .background(Color(0xB8000000))
                            .padding(horizontal = 8.dp, vertical = 3.dp),
                    ) {
                        Text(
                            text = duration,
                            style = MaterialTheme.typography.labelSmall,
                            color = Color.White,
                            fontWeight = FontWeight.Bold,
                        )
                    }
                }
        }

        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Text(
                text = video.title,
                style = MaterialTheme.typography.titleMedium,
                color = Color(0xFF111827),
                fontWeight = FontWeight.Bold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            artistDisplay?.let { artist ->
                Text(
                    text = artist,
                    style = MaterialTheme.typography.bodyMedium,
                    color = Color(0xFF73859E),
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

internal fun searchVideoArtworkModel(
    relationArtworkUrl: String?,
    loadFailed: Boolean = false,
): String? {
    if (loadFailed) return null
    val candidate = relationArtworkUrl?.trim()?.takeIf(String::isNotEmpty) ?: return null
    return candidate.takeIf { it.toHttpUrlOrNull() != null }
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
