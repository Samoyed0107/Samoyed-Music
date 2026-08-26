package com.kugouconcept.pad.feature.discover

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import com.kugouconcept.pad.core.common.KcpScrollablePage
import com.kugouconcept.pad.core.design.GlassLevel
import com.kugouconcept.pad.core.design.KcpDimensions
import com.kugouconcept.pad.core.design.KcpGlassSurface
import com.kugouconcept.pad.core.design.KcpRadii
import com.kugouconcept.pad.core.design.KcpSpacing
import com.kugouconcept.pad.core.design.KcpTheme
import com.kugouconcept.pad.core.model.FakeMusicData
import com.kugouconcept.pad.core.model.Song

@Composable
fun DiscoverScreen() {
    KcpScrollablePage {
        Text(
            text = "下午好",
            style = MaterialTheme.typography.displaySmall,
            color = KcpTheme.colors.textPrimary,
        )
        Text(
            text = "今天想听点什么？",
            style = MaterialTheme.typography.titleLarge,
            color = KcpTheme.colors.textSecondary,
        )

        Spacer(modifier = Modifier.height(KcpSpacing.xxl))

        KcpGlassSurface(
            level = GlassLevel.Level1,
            shape = RoundedCornerShape(KcpRadii.xl),
            modifier = Modifier.fillMaxWidth(),
        ) {
            Column(modifier = Modifier.padding(KcpSpacing.xxl)) {
                Text(
                    text = "Discover Foundation",
                    style = MaterialTheme.typography.headlineMedium,
                )
                Spacer(modifier = Modifier.height(KcpSpacing.xs))
                Text(
                    text = "Task 1 占位内容，用于验证响应式壳层、设计令牌与集中假数据。",
                    style = MaterialTheme.typography.bodyLarge,
                    color = KcpTheme.colors.textSecondary,
                )
            }
        }

        Spacer(modifier = Modifier.height(KcpSpacing.xxl))

        Text(
            text = "Fake data foundation",
            style = MaterialTheme.typography.titleLarge,
        )
        Spacer(modifier = Modifier.height(KcpSpacing.md))
        FakeMusicData.songs.firstOrNull()?.let { song ->
            SongPlaceholder(song)
        }
    }
}

@Composable
private fun SongPlaceholder(song: Song) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = KcpSpacing.xs),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(KcpSpacing.md),
    ) {
        Box(
            modifier = Modifier
                .size(KcpDimensions.artworkThumbnailSize)
                .background(
                    color = KcpTheme.colors.accentSoft,
                    shape = RoundedCornerShape(KcpRadii.sm),
                ),
        )
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = song.title,
                style = MaterialTheme.typography.bodyLarge,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = listOfNotNull(song.artist, song.album).joinToString(" · "),
                style = MaterialTheme.typography.bodyMedium,
                color = KcpTheme.colors.textSecondary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}
