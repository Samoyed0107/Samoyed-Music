package com.wenking.samoyedmusic.feature.video

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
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
import androidx.compose.ui.platform.LocalConfiguration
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
import com.wenking.samoyedmusic.core.model.Video
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

/** Same card, geometry and source-backed artwork semantics for Search and Artist Videos. */
internal fun videoCatalogGridColumns(maxWidth: Dp): Int = when {
    maxWidth >= 880.dp -> 4
    maxWidth >= 640.dp -> 3
    else -> 2
}

internal fun videoCatalogArtworkModel(source: String?, loadFailed: Boolean = false): String? {
    if (loadFailed) return null
    val candidate = source?.trim()?.takeIf(String::isNotEmpty) ?: return null
    return candidate.takeIf { it.toHttpUrlOrNull() != null }
}

@Composable
internal fun VideoCatalogCard(
    video: Video,
    artworkUrl: String?,
    onClick: (() -> Unit)?,
    modifier: Modifier = Modifier,
) {
    var artworkLoadFailed by remember(artworkUrl) { mutableStateOf(false) }
    val artworkModel = videoCatalogArtworkModel(artworkUrl, artworkLoadFailed)
    val artistDisplay = video.artistDisplayNames.takeIf(List<String>::isNotEmpty)?.joinToString("、")
    val isPhone = LocalConfiguration.current.screenWidthDp < CompactPageVisualPolicy.PhoneBreakpointDp

    val cardShape = RoundedCornerShape(if (isPhone) 14.dp else 18.dp)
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
                    .clickable(role = Role.Button) { onClick() }
                    .semantics {
                        role = Role.Button
                        contentDescription = "播放视频：${video.title}"
                    }
            } else {
                base
            }
        }
        .let { base ->
            if (isPhone) base.padding(10.dp)
            else base.padding(top = 14.dp, start = 14.dp, end = 14.dp, bottom = 18.dp)
        }

    Column(
        modifier = cardModifier,
        verticalArrangement = Arrangement.spacedBy(if (isPhone) 8.dp else 10.dp),
    ) {
        val coverShape = RoundedCornerShape(if (isPhone) 10.dp else 12.dp)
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
                    style = if (isPhone) MaterialTheme.typography.bodySmall else MaterialTheme.typography.bodyMedium,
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
                            .padding(if (isPhone) 6.dp else 8.dp)
                            .clip(RoundedCornerShape(6.dp))
                            .background(Color(0xB8000000))
                            .padding(horizontal = if (isPhone) 6.dp else 8.dp, vertical = if (isPhone) 2.dp else 3.dp),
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
            verticalArrangement = Arrangement.spacedBy(if (isPhone) 2.dp else 4.dp),
        ) {
            Text(
                text = video.title,
                style = if (isPhone) MaterialTheme.typography.bodyMedium else MaterialTheme.typography.titleMedium,
                color = Color(0xFF111827),
                fontWeight = FontWeight.Bold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            artistDisplay?.let { artist ->
                Text(
                    text = artist,
                    style = if (isPhone) MaterialTheme.typography.bodySmall else MaterialTheme.typography.bodyMedium,
                    color = Color(0xFF73859E),
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}


private fun formatVideoDuration(durationMs: Long): String {
    val totalSeconds = durationMs / 1_000L
    return (totalSeconds / 60L).toString() + ":" + (totalSeconds % 60).toString().padStart(2, '0')
}
