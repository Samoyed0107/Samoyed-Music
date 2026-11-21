package com.wenking.samoyedmusic.feature.profile

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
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
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil3.compose.AsyncImage
import com.wenking.samoyedmusic.core.design.KcpIcon
import com.wenking.samoyedmusic.core.design.KcpIconGraphic
import com.wenking.samoyedmusic.core.design.KcpRadii
import com.wenking.samoyedmusic.core.design.KcpSpacing
import com.wenking.samoyedmusic.core.design.KcpTheme

// =========================================================================
// STAGE B P-PROFILE01 MUSIC CARDS VISUAL COMPONENTS
// Contract Flag for WebCodex integration:
// WEB_CODEX_PROFILE_FAVORITES_ROUTE_AND_DATA_PENDING:
// - favoriteCount: Int? (null = unknown, do not show "0"; Int = actual account count)
// - favoriteArtworkUrls: List<String> (actual favorite cover art URLs from accountLibraryContent)
// - onFavoriteSongsClick: () -> Unit (forward to AppDestination.Favorites Songs tab)
// =========================================================================

/**
 * P_PROFILE_01 Left Card — 我的听歌排行 (Figma node 1500:10551)
 */
@Composable
fun ProfileListenRankCard(
    onListeningRankClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    BoxWithConstraints(
        modifier = modifier
            .shadow(
                elevation = 6.dp,
                shape = RoundedCornerShape(KcpRadii.xl),
                ambientColor = Color(0x1400A8FF),
                spotColor = Color(0x1400A8FF),
            )
            .clip(RoundedCornerShape(KcpRadii.xl))
            .background(Color.White.copy(alpha = 0.88f))
            .border(
                width = 1.dp,
                color = Color.White.copy(alpha = 0.90f),
                shape = RoundedCornerShape(KcpRadii.xl),
            )
            .clickable(role = Role.Button, onClick = onListeningRankClick)
            .semantics {
                role = Role.Button
                contentDescription = "我的听歌排行"
            },
    ) {
        val isCompactCard = maxWidth < 420.dp
        val isTightCard = maxWidth < 340.dp || LocalDensity.current.fontScale > 1.35f
        val horizontalPad = if (isCompactCard) 16.dp else 24.dp
        val verticalPad = if (isCompactCard) 16.dp else 20.dp
        val iconContainerSize = if (isCompactCard) 44.dp else 54.dp
        val iconContainerRadius = if (isCompactCard) 12.dp else 16.dp
        val itemGap = if (isCompactCard) 12.dp else 16.dp

        // Decorative wave background at the bottom of the card
        ProfileCardWaveBackground(
            modifier = Modifier
                .fillMaxWidth()
                .height(if (isCompactCard) 56.dp else 72.dp)
                .align(Alignment.BottomCenter),
        )

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = if (isCompactCard) 124.dp else 180.dp)
                .padding(horizontal = horizontalPad, vertical = verticalPad),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            // Left: Cyan icon container with Trophy icon
            Box(
                modifier = Modifier
                    .size(iconContainerSize)
                    .clip(RoundedCornerShape(iconContainerRadius))
                    .background(Color(0xFF00A8FF).copy(alpha = 0.12f))
                    .border(
                        1.dp,
                        Color(0xFF00A8FF).copy(alpha = 0.25f),
                        RoundedCornerShape(iconContainerRadius),
                    ),
                contentAlignment = Alignment.Center,
            ) {
                ProfileTrophyIcon(
                    tint = Color(0xFF00A8FF),
                    modifier = Modifier.size(if (isCompactCard) 22.dp else 28.dp),
                )
            }

            Spacer(modifier = Modifier.width(itemGap))

            // Hairline vertical divider
            Box(
                modifier = Modifier
                    .width(1.dp)
                    .height(if (isCompactCard) 36.dp else 44.dp)
                    .background(Color(0xFF94A3B8).copy(alpha = 0.25f)),
            )

            Spacer(modifier = Modifier.width(itemGap))

            // Title (clean, bounded so right-side motif never crushes it)
            Text(
                text = "我的听歌排行",
                modifier = Modifier
                    .weight(1f)
                    .padding(end = if (isCompactCard) 8.dp else 12.dp),
                style = MaterialTheme.typography.titleLarge.copy(
                    fontSize = if (isCompactCard) 17.sp else 20.sp,
                    lineHeight = if (isCompactCard) 22.sp else 26.sp,
                ),
                color = Color(0xFF0F172A),
                fontWeight = FontWeight.Bold,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )

            // Right: Decorative cyan bars motif (Figma 1500:10558)
            ProfileDecorativeBars(
                compact = isCompactCard,
                tight = isTightCard,
                modifier = Modifier
                    .height(if (isTightCard) 56.dp else if (isCompactCard) 68.dp else 90.dp)
                    .padding(end = if (isCompactCard) 8.dp else 12.dp),
            )

            // Chevron
            KcpIcon(
                graphic = KcpIconGraphic.ChevronRight,
                tint = Color(0xFF94A3B8),
                modifier = Modifier.size(if (isCompactCard) 18.dp else 20.dp),
            )
        }
    }
}

/**
 * P_PROFILE_01 Right Card — 我收藏的歌曲 (Figma node 1500:10552)
 */
@Composable
fun ProfileFavoriteSongsCard(
    favoriteCount: Int? = null,
    artworkUrls: List<String> = emptyList(),
    onFavoriteSongsClick: () -> Unit = {},
    modifier: Modifier = Modifier,
) {
    BoxWithConstraints(
        modifier = modifier
            .shadow(
                elevation = 6.dp,
                shape = RoundedCornerShape(KcpRadii.xl),
                ambientColor = Color(0x1400A8FF),
                spotColor = Color(0x1400A8FF),
            )
            .clip(RoundedCornerShape(KcpRadii.xl))
            .background(Color.White.copy(alpha = 0.88f))
            .border(
                width = 1.dp,
                color = Color.White.copy(alpha = 0.90f),
                shape = RoundedCornerShape(KcpRadii.xl),
            )
            .clickable(role = Role.Button, onClick = onFavoriteSongsClick)
            .semantics {
                role = Role.Button
                contentDescription = "我收藏的歌曲"
            },
    ) {
        val isCompactCard = maxWidth < 420.dp
        val isTightCard = maxWidth < 340.dp || LocalDensity.current.fontScale > 1.35f
        val horizontalPad = if (isCompactCard) 16.dp else 24.dp
        val verticalPad = if (isCompactCard) 16.dp else 20.dp
        val iconContainerSize = if (isCompactCard) 44.dp else 54.dp
        val iconContainerRadius = if (isCompactCard) 12.dp else 16.dp
        val itemGap = if (isCompactCard) 12.dp else 16.dp

        // Decorative wave background at the bottom of the card
        ProfileCardWaveBackground(
            modifier = Modifier
                .fillMaxWidth()
                .height(if (isCompactCard) 56.dp else 72.dp)
                .align(Alignment.BottomCenter),
        )

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = if (isCompactCard) 124.dp else 180.dp)
                .padding(horizontal = horizontalPad, vertical = verticalPad),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            // Left: Cyan icon container with Heart icon
            Box(
                modifier = Modifier
                    .size(iconContainerSize)
                    .clip(RoundedCornerShape(iconContainerRadius))
                    .background(Color(0xFF00A8FF).copy(alpha = 0.12f))
                    .border(
                        1.dp,
                        Color(0xFF00A8FF).copy(alpha = 0.25f),
                        RoundedCornerShape(iconContainerRadius),
                    ),
                contentAlignment = Alignment.Center,
            ) {
                ProfileHeartIcon(
                    tint = Color(0xFF00A8FF),
                    modifier = Modifier.size(if (isCompactCard) 22.dp else 26.dp),
                )
            }

            Spacer(modifier = Modifier.width(itemGap))

            // Hairline vertical divider
            Box(
                modifier = Modifier
                    .width(1.dp)
                    .height(if (isCompactCard) 36.dp else 44.dp)
                    .background(Color(0xFF94A3B8).copy(alpha = 0.25f)),
            )

            Spacer(modifier = Modifier.width(itemGap))

            // Title + optional real count (only when account-scoped count is present)
            Column(
                modifier = Modifier
                    .weight(1f)
                    .padding(end = if (isCompactCard) 8.dp else 12.dp),
                verticalArrangement = Arrangement.Center,
            ) {
                Text(
                    text = "我收藏的歌曲",
                    style = MaterialTheme.typography.titleLarge.copy(
                        fontSize = if (isCompactCard) 17.sp else 20.sp,
                        lineHeight = if (isCompactCard) 22.sp else 26.sp,
                    ),
                    color = Color(0xFF0F172A),
                    fontWeight = FontWeight.Bold,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                if (favoriteCount != null) {
                    Spacer(modifier = Modifier.height(4.dp))
                    Text(
                        text = "${favoriteCount}首",
                        style = MaterialTheme.typography.bodyMedium,
                        color = Color(0xFF64748B),
                        fontWeight = FontWeight.Medium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }

            // Stacked three album covers (Figma 1500:10571)
            ProfileStackedCovers(
                artworkUrls = artworkUrls,
                compact = isCompactCard,
                tight = isTightCard,
                modifier = Modifier.padding(end = if (isCompactCard) 8.dp else 12.dp),
            )

            // Chevron
            KcpIcon(
                graphic = KcpIconGraphic.ChevronRight,
                tint = Color(0xFF94A3B8),
                modifier = Modifier.size(if (isCompactCard) 18.dp else 20.dp),
            )
        }
    }
}

/**
 * 5 decorative gradient bars (pure visual motif per Figma node 1500:10558, NOT a measured chart).
 */
@Composable
fun ProfileDecorativeBars(
    modifier: Modifier = Modifier,
    compact: Boolean = false,
    tight: Boolean = false,
) {
    val barHeights = when {
        tight -> listOf(18.dp, 36.dp, 28.dp, 48.dp)
        compact -> listOf(18.dp, 38.dp, 28.dp, 50.dp, 62.dp)
        else -> listOf(24.dp, 52.dp, 40.dp, 68.dp, 84.dp)
    }
    val barWidth = when {
        tight -> 8.dp
        compact -> 10.dp
        else -> 12.dp
    }
    val barSpacing = when {
        tight -> 5.dp
        compact -> 6.dp
        else -> 8.dp
    }
    val cornerRadius = if (tight) 4.dp else if (compact) 5.dp else 6.dp
    Row(
        modifier = modifier,
        horizontalArrangement = Arrangement.spacedBy(barSpacing),
        verticalAlignment = Alignment.Bottom,
    ) {
        barHeights.forEach { h ->
            Box(
                modifier = Modifier
                    .width(barWidth)
                    .height(h)
                    .clip(RoundedCornerShape(cornerRadius))
                    .background(
                        Brush.verticalGradient(
                            colors = listOf(
                                Color(0xFF00A8FF).copy(alpha = 0.85f),
                                Color(0xFF80D9FF).copy(alpha = 0.20f),
                            ),
                        ),
                    ),
            )
        }
    }
}

/**
 * Genuine 3-cover stacked layout (Figma node 1500:10571).
 * Uses real artwork URLs if provided by account state; otherwise displays neutral pastel gradient placeholders.
 */
@Composable
fun ProfileStackedCovers(
    artworkUrls: List<String>,
    modifier: Modifier = Modifier,
    compact: Boolean = false,
    tight: Boolean = false,
) {
    val urlBack = artworkUrls.getOrNull(2)
    val urlMid = artworkUrls.getOrNull(1)
    val urlFront = artworkUrls.getOrNull(0)
    val containerWidth = when {
        tight -> 84.dp
        compact -> 94.dp
        else -> 110.dp
    }
    val containerHeight = when {
        tight -> 62.dp
        compact -> 68.dp
        else -> 80.dp
    }
    val backSize = when {
        tight -> 48.dp
        compact -> 54.dp
        else -> 64.dp
    }
    val midSize = when {
        tight -> 52.dp
        compact -> 60.dp
        else -> 70.dp
    }
    val frontSize = when {
        tight -> 58.dp
        compact -> 66.dp
        else -> 76.dp
    }
    val backOffsetX = if (tight) 34.dp else if (compact) 38.dp else 42.dp
    val backOffsetY = if (tight) 7.dp else if (compact) 7.dp else 8.dp
    val midOffsetX = if (tight) 17.dp else if (compact) 18.dp else 20.dp
    val midOffsetY = if (tight) 3.dp else 4.dp

    Box(
        modifier = modifier.size(width = containerWidth, height = containerHeight),
        contentAlignment = Alignment.CenterStart,
    ) {
        // Back album
        AlbumCoverItem(
            artworkUrl = urlBack,
            size = backSize,
            cornerRadius = if (tight) 8.dp else 10.dp,
            gradientColors = listOf(Color(0xFFFFD6E7), Color(0xFFFFEBF3)),
            modifier = Modifier
                .offset(x = backOffsetX, y = backOffsetY)
                .shadow(4.dp, RoundedCornerShape(if (tight) 8.dp else 10.dp), ambientColor = Color.Black.copy(alpha = 0.08f)),
        )

        // Mid album
        AlbumCoverItem(
            artworkUrl = urlMid,
            size = midSize,
            cornerRadius = if (tight) 10.dp else 12.dp,
            gradientColors = listOf(Color(0xFFD6E4FF), Color(0xFFEDF2FF)),
            modifier = Modifier
                .offset(x = midOffsetX, y = midOffsetY)
                .shadow(6.dp, RoundedCornerShape(if (tight) 10.dp else 12.dp), ambientColor = Color.Black.copy(alpha = 0.10f)),
        )

        // Front album
        AlbumCoverItem(
            artworkUrl = urlFront,
            size = frontSize,
            cornerRadius = if (tight) 11.dp else 14.dp,
            gradientColors = listOf(Color(0xFFE2D6FF), Color(0xFFF3EDFF)),
            modifier = Modifier
                .offset(x = 0.dp, y = 0.dp)
                .shadow(8.dp, RoundedCornerShape(if (tight) 11.dp else 14.dp), ambientColor = Color.Black.copy(alpha = 0.14f)),
        )
    }
}

@Composable
private fun AlbumCoverItem(
    artworkUrl: String?,
    size: androidx.compose.ui.unit.Dp,
    cornerRadius: androidx.compose.ui.unit.Dp,
    gradientColors: List<Color>,
    modifier: Modifier = Modifier,
) {
    Box(
        modifier = modifier
            .size(size)
            .clip(RoundedCornerShape(cornerRadius))
            .background(Brush.linearGradient(gradientColors))
            .border(1.dp, Color.White.copy(alpha = 0.85f), RoundedCornerShape(cornerRadius)),
    ) {
        if (!artworkUrl.isNullOrBlank()) {
            AsyncImage(
                model = artworkUrl,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize(),
            )
        } else {
            // Neutral musical circular motif
            Canvas(modifier = Modifier.fillMaxSize()) {
                drawCircle(
                    color = Color.White.copy(alpha = 0.35f),
                    radius = this.size.minDimension * 0.30f,
                    center = Offset(this.size.width * 0.5f, this.size.height * 0.5f),
                )
            }
        }
    }
}

/**
 * Soft decorative wave background at the bottom of frosted cards.
 */
@Composable
fun ProfileCardWaveBackground(
    modifier: Modifier = Modifier,
) {
    Canvas(modifier = modifier) {
        val w = size.width
        val h = size.height

        // Lower wave
        val path1 = Path().apply {
            moveTo(0f, h * 0.35f)
            cubicTo(w * 0.35f, h * 0.10f, w * 0.65f, h * 0.60f, w, h * 0.25f)
            lineTo(w, h)
            lineTo(0f, h)
            close()
        }
        drawPath(
            path = path1,
            brush = Brush.verticalGradient(
                colors = listOf(
                    Color(0xFFBEDFFD).copy(alpha = 0.25f),
                    Color(0xFFD5ECFD).copy(alpha = 0.45f),
                ),
            ),
        )

        // Upper wave
        val path2 = Path().apply {
            moveTo(0f, h * 0.60f)
            cubicTo(w * 0.30f, h * 0.75f, w * 0.70f, h * 0.35f, w, h * 0.50f)
            lineTo(w, h)
            lineTo(0f, h)
            close()
        }
        drawPath(
            path = path2,
            brush = Brush.verticalGradient(
                colors = listOf(
                    Color.White.copy(alpha = 0.35f),
                    Color(0xFFE3F3FE).copy(alpha = 0.60f),
                ),
            ),
        )
    }
}

/**
 * Clean vector Trophy icon matching Figma node 1501:10578.
 */
@Composable
fun ProfileTrophyIcon(
    tint: Color,
    modifier: Modifier = Modifier,
) {
    Canvas(modifier = modifier) {
        val stroke = 2.2.dp.toPx()
        val w = size.width
        val h = size.height

        // Cup bowl
        val cupPath = Path().apply {
            moveTo(w * 0.25f, h * 0.20f)
            lineTo(w * 0.75f, h * 0.20f)
            lineTo(w * 0.70f, h * 0.55f)
            cubicTo(w * 0.68f, h * 0.70f, w * 0.32f, h * 0.70f, w * 0.30f, h * 0.55f)
            close()
        }
        drawPath(cupPath, color = tint, style = Stroke(width = stroke, cap = StrokeCap.Round, join = StrokeJoin.Round))

        // Stem & base
        drawLine(tint, Offset(w * 0.50f, h * 0.68f), Offset(w * 0.50f, h * 0.82f), strokeWidth = stroke, cap = StrokeCap.Round)
        drawLine(tint, Offset(w * 0.32f, h * 0.82f), Offset(w * 0.68f, h * 0.82f), strokeWidth = stroke, cap = StrokeCap.Round)

        // Left handle
        val leftHandle = Path().apply {
            moveTo(w * 0.25f, h * 0.28f)
            cubicTo(w * 0.10f, h * 0.28f, w * 0.10f, h * 0.48f, w * 0.27f, h * 0.50f)
        }
        drawPath(leftHandle, color = tint, style = Stroke(width = stroke, cap = StrokeCap.Round))

        // Right handle
        val rightHandle = Path().apply {
            moveTo(w * 0.75f, h * 0.28f)
            cubicTo(w * 0.90f, h * 0.28f, w * 0.90f, h * 0.48f, w * 0.73f, h * 0.50f)
        }
        drawPath(rightHandle, color = tint, style = Stroke(width = stroke, cap = StrokeCap.Round))
    }
}

/**
 * Clean vector Heart icon matching Figma node 1501:10585.
 */
@Composable
fun ProfileHeartIcon(
    tint: Color,
    modifier: Modifier = Modifier,
) {
    Canvas(modifier = modifier) {
        val stroke = 2.4.dp.toPx()
        val w = size.width
        val h = size.height

        val heartPath = Path().apply {
            moveTo(w * 0.5f, h * 0.80f)
            cubicTo(w * 0.15f, h * 0.55f, w * 0.12f, h * 0.26f, w * 0.32f, h * 0.20f)
            cubicTo(w * 0.44f, h * 0.17f, w * 0.50f, h * 0.30f, w * 0.50f, h * 0.30f)
            cubicTo(w * 0.50f, h * 0.30f, w * 0.56f, h * 0.17f, w * 0.68f, h * 0.20f)
            cubicTo(w * 0.88f, h * 0.26f, w * 0.85f, h * 0.55f, w * 0.50f, h * 0.80f)
            close()
        }
        drawPath(heartPath, color = tint, style = Stroke(width = stroke, cap = StrokeCap.Round, join = StrokeJoin.Round))
    }
}

// =========================================================================
// PREVIEW-ONLY FIXTURES FOR STAGE B
// =========================================================================

@Preview(name = "ProfilePad_MusicCards_Default_Preview", widthDp = 1024, heightDp = 300, showBackground = true)
@Composable
private fun ProfilePadMusicCardsDefaultPreview() {
    MaterialTheme {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(24.dp),
            horizontalArrangement = Arrangement.spacedBy(20.dp),
        ) {
            ProfileListenRankCard(
                onListeningRankClick = {},
                modifier = Modifier
                    .weight(1f)
                    .height(180.dp),
            )
            ProfileFavoriteSongsCard(
                favoriteCount = null,
                artworkUrls = emptyList(),
                onFavoriteSongsClick = {},
                modifier = Modifier
                    .weight(1f)
                    .height(180.dp),
            )
        }
    }
}

@Preview(name = "ProfilePad_MusicCards_Populated_Preview", widthDp = 1024, heightDp = 300, showBackground = true)
@Composable
private fun ProfilePadMusicCardsPopulatedPreview() {
    MaterialTheme {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(24.dp),
            horizontalArrangement = Arrangement.spacedBy(20.dp),
        ) {
            ProfileListenRankCard(
                onListeningRankClick = {},
                modifier = Modifier
                    .weight(1f)
                    .height(180.dp),
            )
            ProfileFavoriteSongsCard(
                favoriteCount = 128,
                artworkUrls = emptyList(),
                onFavoriteSongsClick = {},
                modifier = Modifier
                    .weight(1f)
                    .height(180.dp),
            )
        }
    }
}
