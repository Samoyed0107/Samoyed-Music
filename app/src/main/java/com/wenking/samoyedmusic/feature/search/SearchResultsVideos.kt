package com.wenking.samoyedmusic.feature.search

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import com.wenking.samoyedmusic.core.design.KcpSpacing
import com.wenking.samoyedmusic.core.design.KcpTheme
import com.wenking.samoyedmusic.core.model.VideoEntity
import com.wenking.samoyedmusic.feature.library.components.LibraryBrowseCount
import com.wenking.samoyedmusic.feature.library.components.LibraryVideoBrowseRow
import com.wenking.samoyedmusic.feature.recent.FakeRecentPlaybackData

object FakeSearchVideosData {
    fun resolve(query: String): List<VideoEntity> = if (query.isBlank()) {
        emptyList()
    } else {
        FakeRecentPlaybackData.videoEntries
    }
}

@Composable
internal fun SearchResultsVideos(
    submittedQuery: String,
    videos: List<VideoEntity>,
    onVideoClick: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    if (videos.isEmpty()) {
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
        modifier = modifier.fillMaxSize().padding(top = KcpSpacing.md),
        verticalArrangement = Arrangement.spacedBy(KcpSpacing.xxs),
    ) {
        item { LibraryBrowseCount("${videos.size}个视频") }
        items(videos, key = VideoEntity::id) { video ->
            LibraryVideoBrowseRow(
                title = video.title,
                artist = video.artist,
                durationLabel = null,
                artworkIdentity = video.artworkIdentity,
                onClick = { onVideoClick(video.id) },
            )
        }
    }
}
