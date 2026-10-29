package com.wenking.samoyedmusic.feature.search

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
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
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil3.compose.AsyncImage
import com.wenking.samoyedmusic.core.design.KcpRadii
import com.wenking.samoyedmusic.core.design.KcpSpacing
import com.wenking.samoyedmusic.core.design.KcpTheme
import java.util.Locale

@Composable
internal fun SearchResultsAlbums(
    submittedQuery: String,
    results: SearchAlbumResults,
    onAlbumClick: ((SearchAlbumResult) -> Unit)?,
    qualifiedRowKeys: Map<String, String> = emptyMap(),
    pagination: SearchPaginationState? = null,
    onLoadMore: (() -> Unit)? = null,
    modifier: Modifier = Modifier,
) {
    if (results.albums.isEmpty()) {
        SearchAlbumsNoResults(
            submittedQuery = submittedQuery,
            modifier = modifier,
        )
        return
    }

    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(top = KcpSpacing.md),
    ) {
        AlbumResultsHeader(totalCount = results.totalCount)
        Spacer(modifier = Modifier.size(KcpSpacing.sm))
        LazyVerticalGrid(
            columns = GridCells.Adaptive(minSize = 176.dp),
            modifier = Modifier.fillMaxSize(),
            horizontalArrangement = Arrangement.spacedBy(KcpSpacing.lg),
            verticalArrangement = Arrangement.spacedBy(KcpSpacing.xl),
        ) {
            items(
                items = results.albums,
                key = { album -> qualifiedRowKeys[album.id] ?: album.id },
            ) { album ->
                SearchAlbumItem(
                    album = album,
                    onClick = onAlbumClick?.let { callback -> { callback(album) } },
                )
            }
            if (pagination != null && onLoadMore != null) {
                item(
                    key = "search-albums-pagination-footer",
                    span = { GridItemSpan(maxLineSpan) },
                ) {
                    SearchPaginationFooter(pagination, onLoadMore)
                }
            }
        }
    }
}

@Composable
private fun AlbumResultsHeader(totalCount: Int) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = "相关专辑",
            style = MaterialTheme.typography.titleLarge,
            color = KcpTheme.colors.textPrimary,
            fontWeight = FontWeight.SemiBold,
        )
        Text(
            text = "共 $totalCount 个结果",
            modifier = Modifier.padding(start = KcpSpacing.md),
            style = MaterialTheme.typography.bodyMedium,
            color = KcpTheme.colors.textSecondary.copy(alpha = 0.72f),
        )
    }
}

@Composable
private fun SearchAlbumItem(album: SearchAlbumResult, onClick: (() -> Unit)?) {
    val metadata = listOfNotNull(
        album.releaseLabel,
        album.songCount?.let { count -> "$count 首" },
    ).joinToString(separator = " · ")
    val itemModifier = Modifier.fillMaxWidth().let { base ->
        if (onClick != null) base.clickable(onClick = onClick) else base
    }
    Column(
        modifier = itemModifier,
        verticalArrangement = Arrangement.spacedBy(KcpSpacing.xxs),
    ) {
        val artworkModifier = Modifier.fillMaxWidth().aspectRatio(1f)
        if (album.artworkUrl != null || album.artworkIdentity == null) {
            SearchRemoteAlbumArtwork(
                title = album.title,
                artworkUrl = album.artworkUrl,
                modifier = artworkModifier,
            )
        } else {
            SearchAlbumArtwork(
                title = album.title,
                identity = album.artworkIdentity,
                modifier = artworkModifier,
            )
        }
        Text(
            text = album.title,
            style = MaterialTheme.typography.bodyLarge,
            color = KcpTheme.colors.textPrimary,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        album.artist?.let { artist ->
            Text(
                text = artist,
                style = MaterialTheme.typography.bodyMedium,
                color = KcpTheme.colors.textSecondary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            metadata.takeIf(String::isNotEmpty)?.let { value ->
                Text(
                    text = value,
                    style = MaterialTheme.typography.bodySmall,
                    color = KcpTheme.colors.textSecondary.copy(alpha = 0.76f),
                    maxLines = 1,
                )
            }
            Spacer(modifier = Modifier.weight(1f))
            album.typeLabel?.let { badge ->
                AlbumMetadataBadge(label = badge)
                Spacer(modifier = Modifier.size(KcpSpacing.xs))
            }
            SearchResultIcon(
                glyph = SearchResultGlyph.More,
                tint = KcpTheme.colors.textSecondary,
                modifier = Modifier.size(18.dp),
            )
        }
    }
}

@Composable
private fun AlbumMetadataBadge(label: String) {
    val badgeColor = KcpTheme.colors.accent
    Box(
        modifier = Modifier
            .border(1.dp, badgeColor.copy(alpha = 0.62f), RoundedCornerShape(4.dp))
            .padding(horizontal = 5.dp, vertical = 1.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = badgeColor,
            maxLines = 1,
        )
    }
}

@Composable
private fun SearchRemoteAlbumArtwork(
    title: String,
    artworkUrl: String?,
    modifier: Modifier = Modifier,
) {
    Box(
        modifier = modifier
            .clip(RoundedCornerShape(KcpRadii.sm))
            .background(KcpTheme.colors.accentSoft),
    ) {
        artworkUrl?.let { url ->
            AsyncImage(
                model = url,
                contentDescription = title,
                modifier = Modifier.fillMaxSize(),
                contentScale = ContentScale.Crop,
            )
        }
    }
}

@Composable
private fun SearchAlbumArtwork(
    title: String,
    identity: SearchAlbumArtworkIdentity,
    modifier: Modifier = Modifier,
) {
    val palette = albumArtworkPalettes[identity.ordinal % albumArtworkPalettes.size]
    Box(
        modifier = modifier
            .clip(RoundedCornerShape(KcpRadii.sm))
            .background(Brush.linearGradient(palette)),
    ) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            val width = size.width
            val height = size.height
            when (identity) {
                SearchAlbumArtworkIdentity.SilverVault,
                SearchAlbumArtworkIdentity.GoldVault -> {
                    drawCircle(
                        color = Color.Black.copy(alpha = 0.34f),
                        radius = size.minDimension * 0.30f,
                        center = center,
                    )
                    drawCircle(
                        color = Color.White.copy(alpha = 0.36f),
                        radius = size.minDimension * 0.22f,
                        center = center,
                        style = Stroke(width = size.minDimension * 0.025f),
                    )
                    drawLine(
                        color = Color.White.copy(alpha = 0.40f),
                        start = Offset(width * 0.50f, height * 0.28f),
                        end = Offset(width * 0.50f, height * 0.72f),
                        strokeWidth = size.minDimension * 0.018f,
                    )
                    drawLine(
                        color = Color.White.copy(alpha = 0.40f),
                        start = Offset(width * 0.28f, height * 0.50f),
                        end = Offset(width * 0.72f, height * 0.50f),
                        strokeWidth = size.minDimension * 0.018f,
                    )
                }

                SearchAlbumArtworkIdentity.Desert,
                SearchAlbumArtworkIdentity.DawnHill -> {
                    drawCircle(
                        color = Color.White.copy(alpha = 0.38f),
                        radius = size.minDimension * 0.14f,
                        center = Offset(width * 0.72f, height * 0.28f),
                    )
                    drawPath(
                        path = Path().apply {
                            moveTo(0f, height * 0.68f)
                            quadraticTo(width * 0.32f, height * 0.52f, width * 0.60f, height * 0.68f)
                            quadraticTo(width * 0.82f, height * 0.78f, width, height * 0.60f)
                            lineTo(width, height)
                            lineTo(0f, height)
                            close()
                        },
                        color = Color(0xFF755E50).copy(alpha = 0.34f),
                    )
                }

                SearchAlbumArtworkIdentity.LiveStage,
                SearchAlbumArtworkIdentity.CityLights -> {
                    drawPath(
                        path = Path().apply {
                            moveTo(width * 0.18f, 0f)
                            lineTo(width * 0.46f, height * 0.82f)
                            lineTo(width * 0.06f, height * 0.82f)
                            close()
                        },
                        color = Color.White.copy(alpha = 0.18f),
                    )
                    drawPath(
                        path = Path().apply {
                            moveTo(width * 0.82f, 0f)
                            lineTo(width * 0.94f, height * 0.82f)
                            lineTo(width * 0.54f, height * 0.82f)
                            close()
                        },
                        color = Color.White.copy(alpha = 0.14f),
                    )
                    repeat(9) { index ->
                        drawCircle(
                            color = Color.Black.copy(alpha = 0.50f),
                            radius = size.minDimension * 0.035f,
                            center = Offset(width * (0.08f + index * 0.105f), height * 0.86f),
                        )
                    }
                }

                SearchAlbumArtworkIdentity.Ocean,
                SearchAlbumArtworkIdentity.BlueHorizon -> {
                    repeat(5) { index ->
                        val y = height * (0.54f + index * 0.09f)
                        drawLine(
                            color = Color.White.copy(alpha = 0.18f + index * 0.035f),
                            start = Offset(0f, y),
                            end = Offset(width, y - height * 0.05f),
                            strokeWidth = size.minDimension * 0.028f,
                            cap = StrokeCap.Round,
                        )
                    }
                }

                SearchAlbumArtworkIdentity.Meadow,
                SearchAlbumArtworkIdentity.PaleSky -> {
                    drawCircle(
                        color = Color.White.copy(alpha = 0.36f),
                        radius = size.minDimension * 0.18f,
                        center = Offset(width * 0.72f, height * 0.26f),
                    )
                    drawPath(
                        path = Path().apply {
                            moveTo(0f, height * 0.72f)
                            quadraticTo(width * 0.36f, height * 0.60f, width, height * 0.76f)
                            lineTo(width, height)
                            lineTo(0f, height)
                            close()
                        },
                        color = Color(0xFF526D53).copy(alpha = 0.35f),
                    )
                    drawLine(
                        color = Color(0xFF263D35).copy(alpha = 0.48f),
                        start = Offset(width * 0.28f, height * 0.38f),
                        end = Offset(width * 0.28f, height * 0.76f),
                        strokeWidth = size.minDimension * 0.025f,
                    )
                    drawCircle(
                        color = Color(0xFF263D35).copy(alpha = 0.42f),
                        radius = size.minDimension * 0.14f,
                        center = Offset(width * 0.28f, height * 0.36f),
                    )
                }

                else -> {
                    drawCircle(
                        color = Color.White.copy(alpha = 0.28f),
                        radius = size.minDimension * 0.22f,
                        center = Offset(width * 0.72f, height * 0.26f),
                    )
                    drawPath(
                        path = Path().apply {
                            moveTo(0f, height * 0.80f)
                            lineTo(width * 0.34f, height * 0.50f)
                            lineTo(width * 0.58f, height * 0.70f)
                            lineTo(width, height * 0.42f)
                            lineTo(width, height)
                            lineTo(0f, height)
                            close()
                        },
                        color = Color(0xFF20304C).copy(alpha = 0.28f),
                    )
                }
            }

            if (identity == SearchAlbumArtworkIdentity.InstrumentalFrame) {
                drawRect(
                    color = Color.White.copy(alpha = 0.42f),
                    topLeft = Offset(width * 0.07f, height * 0.07f),
                    size = androidx.compose.ui.geometry.Size(width * 0.86f, height * 0.86f),
                    style = Stroke(width = size.minDimension * 0.009f),
                )
            }
        }
        Text(
            text = title.uppercase(Locale.ROOT),
            modifier = Modifier
                .align(Alignment.TopCenter)
                .padding(horizontal = KcpSpacing.sm, vertical = KcpSpacing.lg),
            color = Color.White.copy(alpha = 0.72f),
            fontSize = 10.sp,
            fontWeight = FontWeight.Medium,
            letterSpacing = 1.8.sp,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun SearchAlbumsNoResults(
    submittedQuery: String,
    modifier: Modifier = Modifier,
) {
    Box(
        modifier = modifier
            .fillMaxWidth()
            .padding(top = KcpSpacing.giant),
        contentAlignment = Alignment.TopCenter,
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(KcpSpacing.xs),
        ) {
            Text(
                text = "未找到相关专辑",
                style = MaterialTheme.typography.titleMedium,
                color = KcpTheme.colors.textPrimary,
                fontWeight = FontWeight.Medium,
            )
            Text(
                text = "没有找到与“$submittedQuery”匹配的专辑",
                style = MaterialTheme.typography.bodyMedium,
                color = KcpTheme.colors.textSecondary,
            )
        }
    }
}

private val albumArtworkPalettes = listOf(
    listOf(Color(0xFF82B8D8), Color(0xFFE8C6B2)),
    listOf(Color(0xFF101819), Color(0xFF556165)),
    listOf(Color(0xFF302615), Color(0xFF9D7542)),
    listOf(Color(0xFFC9D0D8), Color(0xFFE4C2A8)),
    listOf(Color(0xFFD9D5DC), Color(0xFF6D7C87)),
    listOf(Color(0xFFECC8B5), Color(0xFF6F635E)),
    listOf(Color(0xFF151719), Color(0xFF656A70)),
    listOf(Color(0xFFE5E2D3), Color(0xFF9DA78D)),
    listOf(Color(0xFF375866), Color(0xFF95A8A7)),
    listOf(Color(0xFF8FAFC2), Color(0xFFEACBBC)),
    listOf(Color(0xFFB8D1DE), Color(0xFFEDE3D4)),
    listOf(Color(0xFF202A39), Color(0xFF717A8E)),
    listOf(Color(0xFF4F8098), Color(0xFFB8D6D8)),
    listOf(Color(0xFF283244), Color(0xFFAD8B76)),
    listOf(Color(0xFFF0B48F), Color(0xFF6B7890)),
)
