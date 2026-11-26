package com.wenking.samoyedmusic.feature.search

import androidx.compose.foundation.Canvas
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
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil3.compose.AsyncImage
import com.wenking.samoyedmusic.core.common.CompactPageVisualPolicy
import com.wenking.samoyedmusic.core.design.miniPlayerScrollClearance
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
    scrollHeader: (@Composable () -> Unit)? = null,
) {
    if (results.albums.isEmpty()) {
        Column(modifier = modifier.fillMaxWidth()) {
            scrollHeader?.invoke()
            SearchAlbumsNoResults(
                submittedQuery = submittedQuery,
                modifier = Modifier.weight(1f),
            )
        }
        return
    }

    BoxWithConstraints(
        modifier = modifier.fillMaxWidth(),
    ) {
        val isPhone = CompactPageVisualPolicy.isPhoneCompact(maxWidth)
        val columnCount = when {
            maxWidth >= 960.dp -> 5
            maxWidth >= 720.dp -> 4
            maxWidth >= 520.dp -> 3
            else -> 2
        }

        LazyVerticalGrid(
            columns = GridCells.Fixed(columnCount),
            modifier = Modifier
                .fillMaxSize()
                .padding(top = if (isPhone) 4.dp else KcpSpacing.md),
            contentPadding = if (isPhone) {
                PaddingValues(
                    start = 16.dp,
                    end = 16.dp,
                    top = 2.dp,
                    bottom = miniPlayerScrollClearance(CompactPageVisualPolicy.PhoneBottomContentInset),
                )
            } else {
                PaddingValues(bottom = miniPlayerScrollClearance(KcpSpacing.xl))
            },
            horizontalArrangement = Arrangement.spacedBy(if (isPhone) 12.dp else 16.dp),
            verticalArrangement = Arrangement.spacedBy(if (isPhone) 12.dp else 16.dp),
        ) {
            item(key = "search-albums-scrollable-header", span = { GridItemSpan(maxLineSpan) }) {
                Column {
                    scrollHeader?.invoke()
                    AlbumResultsHeader(totalCount = results.totalCount, isPhone = isPhone)
                    Spacer(modifier = Modifier.height(if (isPhone) 4.dp else KcpSpacing.sm))
                }
            }
            items(
                items = results.albums,
                key = { album -> qualifiedRowKeys[album.id] ?: album.id },
            ) { album ->
                SearchAlbumItem(
                    album = album,
                    onClick = onAlbumClick?.let { callback -> { callback(album) } },
                    isPhone = isPhone,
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
private fun AlbumResultsHeader(
    totalCount: Int,
    isPhone: Boolean = false,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = if (isPhone) 36.dp else 48.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = "找到 $totalCount 张相关专辑",
            style = if (isPhone) MaterialTheme.typography.bodyMedium else MaterialTheme.typography.titleMedium,
            color = Color(0xFF64748B),
            fontWeight = FontWeight.Normal,
        )
    }
}

@Composable
private fun SearchAlbumItem(
    album: SearchAlbumResult,
    onClick: (() -> Unit)?,
    isPhone: Boolean = false,
) {
    val subtitle = listOfNotNull(
        album.artist?.takeIf(String::isNotBlank),
        album.releaseLabel?.takeIf(String::isNotBlank) ?: album.songCount?.let { "$it 首" },
    ).joinToString(" · ")

    val cardShape = RoundedCornerShape(if (isPhone) 14.dp else 18.dp)
    val artworkCornerRadius = if (isPhone) 10.dp else 14.dp
    val cardModifier = Modifier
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
                    .clickable(role = Role.Button, onClick = onClick)
                    .semantics {
                        role = Role.Button
                        contentDescription = buildString {
                            append("打开专辑：").append(album.title)
                            album.artist?.let { append("，").append(it) }
                            album.releaseLabel?.let { append("，").append(it) }
                        }
                    }
            } else {
                base
            }
        }
        .then(
            if (isPhone) {
                Modifier.padding(10.dp)
            } else {
                Modifier.padding(top = 16.dp, start = 16.dp, end = 16.dp, bottom = 18.dp)
            },
        )

    Column(
        modifier = cardModifier,
        verticalArrangement = Arrangement.spacedBy(if (isPhone) 8.dp else 12.dp),
    ) {
        val artworkModifier = Modifier
            .fillMaxWidth()
            .aspectRatio(1f)
            .clip(RoundedCornerShape(artworkCornerRadius))

        if (album.artworkUrl != null || album.artworkIdentity == null) {
            SearchRemoteAlbumArtwork(
                title = album.title,
                artworkUrl = album.artworkUrl,
                modifier = artworkModifier,
                cornerRadius = artworkCornerRadius,
            )
        } else {
            SearchAlbumArtwork(
                title = album.title,
                identity = album.artworkIdentity,
                modifier = artworkModifier,
                cornerRadius = artworkCornerRadius,
            )
        }

        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Text(
                text = album.title,
                style = MaterialTheme.typography.titleMedium,
                color = Color(0xFF111827),
                fontWeight = FontWeight.Bold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (subtitle.isNotBlank()) {
                Text(
                    text = subtitle,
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
    cornerRadius: Dp = 14.dp,
) {
    Box(
        modifier = modifier
            .clip(RoundedCornerShape(cornerRadius))
            .background(Color(0xFFF2F2F2)),
    ) {
        if (!artworkUrl.isNullOrBlank()) {
            AsyncImage(
                model = artworkUrl,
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
    cornerRadius: Dp = 14.dp,
) {
    val palette = albumArtworkPalettes[identity.ordinal % albumArtworkPalettes.size]
    Box(
        modifier = modifier
            .clip(RoundedCornerShape(cornerRadius))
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
            .padding(horizontal = 16.dp)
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
