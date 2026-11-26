package com.wenking.samoyedmusic.feature.favorite

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.wenking.samoyedmusic.core.design.KcpDimensions
import com.wenking.samoyedmusic.core.design.KcpRaisedBackButton
import com.wenking.samoyedmusic.core.design.KcpSpacing
import com.wenking.samoyedmusic.core.design.KcpTheme
import com.wenking.samoyedmusic.core.model.Song
import com.wenking.samoyedmusic.feature.library.components.*
import com.wenking.samoyedmusic.feature.metadata.metadataArtworkIdentity
import com.wenking.samoyedmusic.feature.metadata.metadataArtworkModel
import com.wenking.samoyedmusic.feature.metadata.metadataTitleLabel
import coil3.compose.AsyncImage

@Composable
internal fun FavoritesHeader(
    selectedCollection: FavoriteCollectionSegment,
    onCollectionSelected: (FavoriteCollectionSegment) -> Unit,
    onBack: () -> Unit,
) {
    val isPhone = LocalConfiguration.current.screenWidthDp.dp < 600.dp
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
            PadLibrarySegmentedControl(
                items = FavoriteCollectionSegment.entries,
                selected = selectedCollection,
                label = FavoriteCollectionSegment::label,
                onSelected = onCollectionSelected,
                modifier = Modifier
                    .align(Alignment.Center)
                    .padding(horizontal = 56.dp),
                raisedMaterial = true,
            )
            Spacer(
                Modifier
                    .size(48.dp)
                    .align(Alignment.CenterEnd),
            )
        }
    } else {
        Box(Modifier.fillMaxWidth().height(LibraryDensity.topUtilityHeight)) {
            LibraryCircleAction(
                LibraryIconGraphic.Back,
                "返回我的",
                onBack,
                Modifier.align(Alignment.CenterStart),
                raisedMaterial = true,
            )
            LibrarySegmentedControl(
                FavoriteCollectionSegment.entries,
                selectedCollection,
                FavoriteCollectionSegment::label,
                onCollectionSelected,
                Modifier.align(Alignment.Center).width(280.dp),
                raisedMaterial = true,
            )
            Row(
                Modifier.align(Alignment.CenterEnd).heightIn(min = KcpDimensions.minimumTouchTarget),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(KcpSpacing.xs),
            ) {
                Box(
                    Modifier.size(32.dp).clip(CircleShape)
                        .background(KcpTheme.colors.glassSubtle.copy(alpha = .7f)),
                    contentAlignment = Alignment.Center,
                ) {
                    LibraryIcon(LibraryIconGraphic.Refresh, KcpTheme.colors.textSecondary, Modifier.size(18.dp))
                }
                Column {
                    Text("已同步", style = MaterialTheme.typography.bodyMedium, color = KcpTheme.colors.textSecondary)
                    Text("刚刚", style = MaterialTheme.typography.labelMedium, color = KcpTheme.colors.textSecondary.copy(alpha = .74f))
                }
            }
        }
    }
}

@Composable
internal fun FavoritesBackground(modifier: Modifier = Modifier) {
    Canvas(modifier) {
        drawCircle(Color(0xFFB9E5FF).copy(alpha = .15f), size.minDimension * .48f, Offset(size.width * .18f, size.height * .18f))
        drawCircle(Color(0xFFD8D4FF).copy(alpha = .11f), size.minDimension * .42f, Offset(size.width * .82f, size.height * .2f))
    }
}

@Composable
internal fun FavoriteArtwork(
    song: Song,
    size: androidx.compose.ui.unit.Dp = LibraryDensity.songArtworkSize,
) {
    val palettes = listOf(
        listOf(Color(0xFF9BC4D9), Color(0xFFE8B7A1), Color(0xFF56677C)),
        listOf(Color(0xFF8EB5D5), Color(0xFFC5DBE9), Color(0xFFE4C9BF)),
        listOf(Color(0xFFB3A8D8), Color(0xFFF0C5D4), Color(0xFF89B9D5)),
        listOf(Color(0xFF4B607B), Color(0xFF7994B0), Color(0xFFC8D8E8)),
    )
    val index = song.id.lastOrNull()?.digitToIntOrNull()?.minus(1) ?: 0
    val artworkModel = metadataArtworkModel(song.artworkUrl)
    val artworkIdentity = metadataArtworkIdentity(song.id, song.artworkUrl)
    Box(
        Modifier.size(size).clip(RoundedCornerShape(8.dp))
            .background(Brush.linearGradient(palettes[index.mod(palettes.size)])),
        contentAlignment = Alignment.Center,
    ) {
        Text(metadataTitleLabel(song.title).take(1), style = MaterialTheme.typography.titleMedium, color = Color.White.copy(alpha = .92f), fontWeight = FontWeight.SemiBold)
        if (artworkModel != null) {
            key(artworkIdentity) {
                AsyncImage(
                    model = artworkModel,
                    contentDescription = null,
                    modifier = Modifier.fillMaxSize(),
                    contentScale = ContentScale.Crop,
                )
            }
        }
    }
}
