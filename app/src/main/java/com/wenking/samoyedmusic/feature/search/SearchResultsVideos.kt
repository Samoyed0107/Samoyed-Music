package com.wenking.samoyedmusic.feature.search

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.wenking.samoyedmusic.core.design.KcpRadii
import com.wenking.samoyedmusic.core.design.KcpSpacing
import com.wenking.samoyedmusic.core.design.KcpTheme
import com.wenking.samoyedmusic.core.model.Video

@Composable
internal fun SearchResultsVideos(
    submittedQuery: String,
    results: SearchVideoResults,
    onCanonicalVideoClick: ((Video) -> Unit)?,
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

    LazyColumn(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(KcpSpacing.xxs),
    ) {
        items(results.videos, key = { it.video.id }) { result ->
            val video = result.video
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(KcpRadii.md))
                    .clickable(
                        enabled = onCanonicalVideoClick != null,
                        role = Role.Button,
                    ) { onCanonicalVideoClick?.invoke(video) }
                    .padding(horizontal = KcpSpacing.sm, vertical = KcpSpacing.xs),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(KcpSpacing.sm),
            ) {
                Box(
                    modifier = Modifier.size(width = 112.dp, height = 64.dp).clip(RoundedCornerShape(KcpRadii.sm)),
                    contentAlignment = Alignment.Center,
                ) {
                    Text("MV", color = KcpTheme.colors.accent, fontWeight = FontWeight.SemiBold)
                }
                Column(Modifier.weight(1f)) {
                    Text(
                        text = video.title,
                        style = MaterialTheme.typography.bodyLarge,
                        color = KcpTheme.colors.textPrimary,
                        fontWeight = FontWeight.Medium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    val metadata = buildList {
                        video.artistDisplayNames.takeIf(List<String>::isNotEmpty)?.joinToString("、")?.let(::add)
                        video.durationMs?.takeIf { it > 0L }?.let(::formatVideoDuration)?.let(::add)
                    }.joinToString(" · ")
                    if (metadata.isNotEmpty()) {
                        Text(
                            text = metadata,
                            style = MaterialTheme.typography.bodySmall,
                            color = KcpTheme.colors.textSecondary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
                Spacer(Modifier.size(KcpSpacing.xxs))
            }
        }
    }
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
