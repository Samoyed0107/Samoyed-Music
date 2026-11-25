package com.wenking.samoyedmusic.feature.discover

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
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
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.wenking.samoyedmusic.core.common.KcpPage
import com.wenking.samoyedmusic.core.design.miniPlayerScrollClearance
import com.wenking.samoyedmusic.core.design.KcpContentLane
import com.wenking.samoyedmusic.core.design.KcpRadii
import com.wenking.samoyedmusic.core.design.KcpSpacing
import com.wenking.samoyedmusic.core.design.KcpTheme
import com.wenking.samoyedmusic.core.model.PlaylistSummary
import com.wenking.samoyedmusic.feature.library.components.LibraryCircleAction
import com.wenking.samoyedmusic.feature.library.components.LibraryIconGraphic

@Composable
fun MoreRecommendationsScreen(
    onBack: () -> Unit,
    onDailyClick: () -> Unit,
    onRankingClick: () -> Unit,
    onPlaylistClick: (PlaylistSummary) -> Unit,
    modifier: Modifier = Modifier,
) {
    KcpPage(modifier = modifier, contentLane = KcpContentLane.Editorial) {
        BoxWithConstraints(Modifier.fillMaxSize()) {
            val columns = when {
                maxWidth >= 1_000.dp -> 4
                maxWidth >= 720.dp -> 3
                else -> 2
            }
            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(
                    bottom = miniPlayerScrollClearance(KcpSpacing.xl),
                ),
                verticalArrangement = Arrangement.spacedBy(KcpSpacing.sm),
            ) {
                item("more-header") {
                    Row(
                        modifier = Modifier.fillMaxWidth().height(64.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        LibraryCircleAction(LibraryIconGraphic.Back, "返回", onBack)
                        Text(
                            text = "更多推荐",
                            modifier = Modifier.weight(1f),
                            style = MaterialTheme.typography.headlineSmall,
                            color = KcpTheme.colors.textPrimary,
                            fontWeight = FontWeight.Bold,
                        )
                    }
                }
                item("collection-entries") {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(KcpSpacing.md),
                    ) {
                        DiscoverCollectionEntryCard(
                            entry = DiscoverMoreEntry.Daily,
                            colors = listOf(Color(0xFFCFE3FF), Color(0xFFF2F7FF)),
                            onClick = onDailyClick,
                            modifier = Modifier.weight(1f),
                        )
                        DiscoverCollectionEntryCard(
                            entry = DiscoverMoreEntry.Ranking,
                            colors = listOf(Color(0xFFE4D7FF), Color(0xFFFFEFF5)),
                            onClick = onRankingClick,
                            modifier = Modifier.weight(1f),
                        )
                    }
                }
                item("playlist-title") {
                    Column(Modifier.padding(top = KcpSpacing.sm)) {
                        Text(
                            text = DiscoverMoreEntry.PlaylistRecommendation.label,
                            style = MaterialTheme.typography.titleLarge,
                            color = KcpTheme.colors.textPrimary,
                            fontWeight = FontWeight.SemiBold,
                        )
                        Text(
                            text = DiscoverMoreEntry.PlaylistRecommendation.subtitle,
                            style = MaterialTheme.typography.bodyMedium,
                            color = KcpTheme.colors.textSecondary,
                        )
                    }
                }
                FakeDiscoverData.moreRecommendations.chunked(columns).forEachIndexed { rowIndex, rowItems ->
                    item("playlist-row-$rowIndex") {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(KcpSpacing.sm),
                        ) {
                            rowItems.forEach { recommendation ->
                                RecommendationGridCard(
                                    recommendation = recommendation,
                                    onClick = { onPlaylistClick(recommendation.playlist) },
                                    modifier = Modifier.weight(1f),
                                )
                            }
                            repeat(columns - rowItems.size) { Spacer(Modifier.weight(1f)) }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun DiscoverCollectionEntryCard(
    entry: DiscoverMoreEntry,
    colors: List<Color>,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val shape = RoundedCornerShape(KcpRadii.lg)
    Box(
        modifier = modifier
            .height(126.dp)
            .clip(shape)
            .background(Brush.linearGradient(colors))
            .clickable(role = Role.Button, onClick = onClick)
            .semantics {
                role = Role.Button
                contentDescription = "打开${entry.label}"
            }
            .padding(KcpSpacing.lg),
    ) {
        Canvas(Modifier.fillMaxSize()) {
            drawCircle(
                Color.White.copy(alpha = .45f),
                radius = size.minDimension * .52f,
                center = Offset(size.width * .88f, size.height * .16f),
            )
        }
        Column(Modifier.align(Alignment.CenterStart)) {
            Text(
                text = entry.label,
                style = MaterialTheme.typography.titleLarge,
                color = KcpTheme.colors.textPrimary,
                fontWeight = FontWeight.Bold,
            )
            Text(
                text = entry.subtitle,
                style = MaterialTheme.typography.bodyMedium,
                color = KcpTheme.colors.textSecondary,
            )
        }
    }
}

@Composable
private fun RecommendationGridCard(
    recommendation: DiscoverRecommendation,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val palette = when (recommendation.artworkStyle.ordinal % 4) {
        0 -> listOf(Color(0xFFB7D9EE), Color(0xFFE8F1DD))
        1 -> listOf(Color(0xFFB8CBE9), Color(0xFFDAD5EC))
        2 -> listOf(Color(0xFFE7C7D9), Color(0xFFF6E2D0))
        else -> listOf(Color(0xFFACC5D9), Color(0xFFD4E2EF))
    }
    Column(
        modifier = modifier
            .clip(RoundedCornerShape(KcpRadii.lg))
            .clickable(role = Role.Button, onClick = onClick)
            .semantics {
                role = Role.Button
                contentDescription = "打开歌单${recommendation.title}"
            },
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .aspectRatio(1.28f)
                .clip(RoundedCornerShape(KcpRadii.lg))
                .background(Brush.linearGradient(palette)),
        ) {
            Canvas(Modifier.fillMaxSize()) {
                drawCircle(
                    color = Color.White.copy(alpha = .22f),
                    radius = size.minDimension * .4f,
                    center = Offset(size.width * .78f, size.height * .26f),
                )
                drawCircle(
                    color = Color(0xFF49618A).copy(alpha = .12f),
                    radius = size.minDimension * .32f,
                    center = Offset(size.width * .24f, size.height * .82f),
                )
            }
            Text(
                text = "▷ ${recommendation.playCountLabel}",
                modifier = Modifier.align(Alignment.BottomStart).padding(KcpSpacing.sm),
                style = MaterialTheme.typography.labelLarge,
                color = Color.White,
                fontWeight = FontWeight.Medium,
            )
        }
        Text(
            text = recommendation.title,
            modifier = Modifier.padding(top = KcpSpacing.xs),
            style = MaterialTheme.typography.titleMedium,
            color = KcpTheme.colors.textPrimary,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Text(
            text = recommendation.subtitle,
            style = MaterialTheme.typography.bodySmall,
            color = KcpTheme.colors.textSecondary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}
