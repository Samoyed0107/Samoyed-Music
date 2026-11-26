package com.wenking.samoyedmusic.feature.recent

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import com.wenking.samoyedmusic.core.design.KcpRaisedBackButton
import com.wenking.samoyedmusic.core.design.KcpTheme
import com.wenking.samoyedmusic.feature.library.components.LibraryCircleAction
import com.wenking.samoyedmusic.feature.library.components.LibraryDensity
import com.wenking.samoyedmusic.feature.library.components.LibraryIconGraphic
import com.wenking.samoyedmusic.feature.metadata.metadataArtworkModel

@Composable
internal fun RecentHeader(
    onBack: () -> Unit,
    isPhone: Boolean = false,
) {
    if (isPhone) {
        Box(
            Modifier
                .fillMaxWidth()
                .heightIn(min = 52.dp)
                .padding(horizontal = 16.dp, vertical = 2.dp),
        ) {
            KcpRaisedBackButton(
                onClick = onBack,
                contentDescription = "返回我的",
                modifier = Modifier.align(Alignment.CenterStart),
            )
            Text(
                "最近播放",
                Modifier.align(Alignment.Center).padding(horizontal = 56.dp),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                style = MaterialTheme.typography.titleLarge,
                color = KcpTheme.colors.textPrimary,
                fontWeight = FontWeight.SemiBold,
            )
        }
    } else {
        Box(Modifier.fillMaxWidth().height(LibraryDensity.topUtilityHeight)) {
            LibraryCircleAction(
                LibraryIconGraphic.Back,
                "返回我的",
                onBack,
                Modifier.align(Alignment.CenterStart),
                glass = false,
            )
            Text(
                "最近播放",
                Modifier.align(Alignment.Center),
                style = MaterialTheme.typography.headlineSmall,
                color = KcpTheme.colors.textPrimary,
                fontWeight = FontWeight.SemiBold,
            )
        }
    }
}

@Composable
internal fun RecentBackground(modifier: Modifier = Modifier) {
    Canvas(modifier) {
        drawCircle(Color(0xFFB8E8FF).copy(alpha = .13f), size.minDimension * .48f, Offset(size.width * .2f, size.height * .18f))
        drawCircle(Color(0xFFDCCFFF).copy(alpha = .1f), size.minDimension * .44f, Offset(size.width * .84f, size.height * .26f))
    }
}

@Composable
internal fun RecentArtwork(
    identity: String,
    artworkUrl: String? = null,
    size: Dp = LibraryDensity.songArtworkSize,
) {
    val palettes = listOf(
        listOf(Color(0xFF557C9D), Color(0xFFE3B7A6)),
        listOf(Color(0xFF6D568E), Color(0xFFE79AB7)),
        listOf(Color(0xFF384F78), Color(0xFFF18B67)),
        listOf(Color(0xFF243F5E), Color(0xFF7899B9)),
    )
    val colors = palettes[(identity.hashCode() and Int.MAX_VALUE) % palettes.size]
    Box(
        Modifier.size(size)
            .clip(RoundedCornerShape(8.dp))
            .background(Brush.linearGradient(colors)),
        contentAlignment = Alignment.Center,
    ) {
        Text("♪", color = Color.White.copy(alpha = .82f), fontWeight = FontWeight.SemiBold)
        metadataArtworkModel(artworkUrl)?.let { artworkModel ->
            AsyncImage(
                model = artworkModel,
                contentDescription = null,
                modifier = Modifier.fillMaxSize(),
                contentScale = ContentScale.Crop,
            )
        }
    }
}
