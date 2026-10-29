package com.wenking.samoyedmusic.feature.search

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import com.wenking.samoyedmusic.core.design.KcpRadii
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
) {
    if (results.videos.isEmpty()) {
        Box(
            modifier = modifier.fillMaxWidth().padding(top = KcpSpacing.giant),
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
        return
    }

    BoxWithConstraints(
        modifier = modifier
            .fillMaxWidth()
            .padding(top = KcpSpacing.md),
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
private fun SearchVideoCard(
    result: SearchVideoResult,
    onCanonicalVideoClick: ((SearchVideoResult) -> Unit)?,
    modifier: Modifier = Modifier,
) {
    val video = result.video
    var artworkLoadFailed by remember(result.relationArtworkUrl) { mutableStateOf(false) }
    val artworkModel = searchVideoArtworkModel(result.relationArtworkUrl, artworkLoadFailed)
    val artistDisplay = video.artistDisplayNames.takeIf(List<String>::isNotEmpty)?.joinToString("、")

    val cardModifier = modifier
        .fillMaxWidth()
        .clip(RoundedCornerShape(KcpRadii.md))
        .background(KcpTheme.colors.surfaceElevated)
        .let { base ->
            onCanonicalVideoClick?.let { callback ->
                base.clickable(role = Role.Button) { callback(result) }
            } ?: base
        }
    Column(
        modifier = cardModifier,
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .aspectRatio(4f / 3f)
                .background(KcpTheme.colors.accentSoft)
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
                    color = KcpTheme.colors.textSecondary,
                    fontWeight = FontWeight.Medium,
                )
            }

            video.durationMs
                ?.takeIf { durationMs -> durationMs > 0L }
                ?.let(::formatVideoDuration)
                ?.let { duration ->
                    Text(
                        text = duration,
                        modifier = Modifier
                            .align(Alignment.BottomEnd)
                            .padding(KcpSpacing.xs)
                            .clip(RoundedCornerShape(KcpRadii.sm))
                            .background(Color.Black.copy(alpha = 0.62f))
                            .padding(horizontal = KcpSpacing.xs, vertical = KcpSpacing.xxs),
                        style = MaterialTheme.typography.labelMedium,
                        color = Color.White,
                        fontWeight = FontWeight.Medium,
                    )
                }
        }

        Column(
            modifier = Modifier.padding(
                start = KcpSpacing.sm,
                top = KcpSpacing.sm,
                end = KcpSpacing.sm,
                bottom = KcpSpacing.md,
            ),
            verticalArrangement = Arrangement.spacedBy(KcpSpacing.xxs),
        ) {
            Text(
                text = video.title,
                style = MaterialTheme.typography.bodyLarge,
                color = KcpTheme.colors.textPrimary,
                fontWeight = FontWeight.SemiBold,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            artistDisplay?.let { artist ->
                Text(
                    text = artist,
                    style = MaterialTheme.typography.bodyMedium,
                    color = KcpTheme.colors.textSecondary,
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
        modifier = modifier.fillMaxWidth().padding(top = KcpSpacing.giant),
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
