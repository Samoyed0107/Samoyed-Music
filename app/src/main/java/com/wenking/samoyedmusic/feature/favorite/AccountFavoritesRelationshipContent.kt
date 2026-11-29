package com.wenking.samoyedmusic.feature.favorite

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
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
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.distinctUntilChanged
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil3.compose.AsyncImage
import com.wenking.samoyedmusic.core.common.CompactPageVisualPolicy
import com.wenking.samoyedmusic.core.design.ComposePolishRole
import com.wenking.samoyedmusic.core.design.ComposePolishSurface
import com.wenking.samoyedmusic.core.design.KcpRaisedBackButton
import com.wenking.samoyedmusic.core.design.miniPlayerScrollClearance
import com.wenking.samoyedmusic.core.design.SoftMaterialLevel
import com.wenking.samoyedmusic.core.design.SoftRaisedBox
import java.util.Locale
import com.wenking.samoyedmusic.core.model.RemoteCatalogRef
import com.wenking.samoyedmusic.core.remote.KugouBackend
import com.wenking.samoyedmusic.core.remote.RemoteDataResult
import com.wenking.samoyedmusic.data.remote.kugou.KugouAnonymousContext
import com.wenking.samoyedmusic.data.remote.kugou.KugouArtistDetailRequestFactory
import com.wenking.samoyedmusic.data.remote.kugou.KugouHttpClient
import com.wenking.samoyedmusic.feature.account.artist.ArtistFollowSnapshotResult
import com.wenking.samoyedmusic.feature.account.artist.KugouArtistFollowReadRepository
import com.wenking.samoyedmusic.feature.account.auth.AuthenticatedRequestContext
import com.wenking.samoyedmusic.feature.account.library.AccountSavedResourceKind
import com.wenking.samoyedmusic.feature.account.library.presentation.AccountPlaylistPresentation
import com.wenking.samoyedmusic.feature.account.mvcollect.KugouMvCollectReadRepository
import com.wenking.samoyedmusic.feature.account.mvcollect.MvCollectBackendProfile
import com.wenking.samoyedmusic.feature.account.mvcollect.MvCollectProviderGate
import com.wenking.samoyedmusic.feature.account.mvcollect.MvCollectRowSubtype
import com.wenking.samoyedmusic.feature.account.mvcollect.MvCollectSnapshotResult
import com.wenking.samoyedmusic.feature.entitydetail.remote.KugouArtistDetailEvidence
import com.wenking.samoyedmusic.feature.entitydetail.remote.KugouArtistDetailRemoteDataSource
import com.wenking.samoyedmusic.feature.library.components.PadLibraryCategoryTabs
import com.wenking.samoyedmusic.feature.library.components.PadLibrarySegmentedControl
import com.wenking.samoyedmusic.feature.library.components.LibraryEmptyState
import com.wenking.samoyedmusic.feature.library.components.LibraryIcon
import com.wenking.samoyedmusic.feature.library.components.LibraryIconGraphic
import com.wenking.samoyedmusic.feature.search.SearchVideoResult
import com.wenking.samoyedmusic.feature.search.defaultSearchVideoRepository
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit

internal enum class AccountFavoriteCategory(val title: String) {
    Songs("歌曲"),
    Playlists("歌单"),
    Albums("专辑"),
    Artists("歌手"),
    Mvs("视频"),
}

internal enum class AccountPurchasedCategory(val title: String) {
    Albums("数字专辑"),
    Songs("付费单曲"),
}

/**
 * Pad Header Bar for Favorites and Purchased screens matching Figma 50:2 / 51:9.
 */
@Composable
internal fun PadFavoritesHeader(
    selectedCollection: FavoriteCollectionSegment,
    onCollectionSelected: (FavoriteCollectionSegment) -> Unit,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val isPhone = LocalConfiguration.current.screenWidthDp.dp < 600.dp
    if (isPhone) {
        Box(
            modifier = modifier
                .fillMaxWidth()
                .heightIn(min = 52.dp)
                .padding(horizontal = 16.dp, vertical = 2.dp),
        ) {
            KcpRaisedBackButton(
                onClick = onBack,
                contentDescription = "返回",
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

            // Right: Right_Spacer
            Spacer(
                modifier = Modifier
                    .size(48.dp)
                    .align(Alignment.CenterEnd),
            )
        }
    } else {
        val headerHeight = 56.dp
        val hPadding = 24.dp
        val backSize = 44.dp
        val iconSize = 20.dp

        Box(
            modifier = modifier
                .fillMaxWidth()
                .height(headerHeight)
                .padding(horizontal = hPadding),
        ) {
            // Left: Circular Back Button with 3.0 soft porcelain relief
            val backInteraction = remember { MutableInteractionSource() }
            SoftRaisedBox(
                shape = CircleShape,
                level = SoftMaterialLevel.ControlCircle,
                interactionSource = backInteraction,
                modifier = Modifier
                    .size(backSize)
                    .align(Alignment.CenterStart)
                    .clickable(
                        interactionSource = backInteraction,
                        indication = LocalIndication.current,
                        role = Role.Button,
                        onClick = onBack,
                    )
                    .semantics { contentDescription = "返回" },
                contentAlignment = Alignment.Center,
            ) {
                LibraryIcon(
                    graphic = LibraryIconGraphic.Back,
                    tint = Color(0xFF111827),
                    modifier = Modifier.size(iconSize),
                )
            }

            PadLibrarySegmentedControl(
                items = FavoriteCollectionSegment.entries,
                selected = selectedCollection,
                label = FavoriteCollectionSegment::label,
                onSelected = onCollectionSelected,
                modifier = Modifier
                    .align(Alignment.Center)
                    .padding(horizontal = backSize + 8.dp),
                raisedMaterial = true,
            )

            // Right: Right_Spacer
            Spacer(
                modifier = Modifier
                    .size(backSize)
                    .align(Alignment.CenterEnd),
            )
        }
    }
}

/**
 * Secondary Tabs for Favorites: [歌曲, 歌单, 专辑, 歌手, 视频] (Figma 1358:9177)
 */
@Composable
internal fun AccountFavoriteCategoryTabs(
    selected: AccountFavoriteCategory,
    onSelected: (AccountFavoriteCategory) -> Unit,
    modifier: Modifier = Modifier,
) = PadLibraryCategoryTabs(
    items = AccountFavoriteCategory.entries,
    selected = selected,
    label = AccountFavoriteCategory::title,
    onSelected = onSelected,
    modifier = modifier,
)

/**
 * Secondary Tabs for Purchased: [数字专辑, 付费单曲] (Figma 1354:8819)
 */
@Composable
internal fun AccountPurchasedCategoryTabs(
    selected: AccountPurchasedCategory,
    onSelected: (AccountPurchasedCategory) -> Unit,
    modifier: Modifier = Modifier,
) = PadLibraryCategoryTabs(
    items = AccountPurchasedCategory.entries,
    selected = selected,
    label = AccountPurchasedCategory::title,
    onSelected = onSelected,
    modifier = modifier,
    centered = true,
)

/**
 * Card for F01 Playlist Grid (Figma 1354:8907)
 */
@Composable
internal fun PlaylistGridCard(
    title: String,
    subtitle: String,
    artworkUrl: String?,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Card(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .clickable(onClick = onClick),
        shape = RoundedCornerShape(12.dp),
        colors = CardDefaults.cardColors(containerColor = Color.White.copy(alpha = 0.85f)),
        border = BorderStroke(1.dp, Color(0xFFE0EBF5).copy(alpha = 0.9f)),
        elevation = CardDefaults.cardElevation(defaultElevation = 2.dp),
    ) {
        Column(
            modifier = Modifier.padding(10.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .aspectRatio(1f)
                    .clip(RoundedCornerShape(9.dp))
                    .background(Color(0xFFE2E8F0)),
                contentAlignment = Alignment.Center,
            ) {
                if (!artworkUrl.isNullOrBlank()) {
                    AsyncImage(
                        model = artworkUrl,
                        contentDescription = title,
                        modifier = Modifier.fillMaxSize(),
                        contentScale = ContentScale.Crop,
                    )
                } else {
                    Text(
                        text = title.take(1),
                        style = MaterialTheme.typography.titleLarge,
                        color = Color(0xFF64748B),
                        fontWeight = FontWeight.Bold,
                    )
                }
            }
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.Bold,
                    color = Color(0xFF111827),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = Color(0xFF73859E),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

/**
 * Card for F02 Album Grid (Figma 1354:9009)
 */
@Composable
internal fun AlbumGridCard(
    title: String,
    subtitle: String,
    artworkUrl: String?,
    onClick: (() -> Unit)?,
    modifier: Modifier = Modifier,
    useSettingsGroupSurface: Boolean = false,
) {
    var artworkLoaded by remember(artworkUrl) { mutableStateOf(false) }
    val isPhone = LocalConfiguration.current.screenWidthDp.dp < 600.dp
    val cardRadius = if (isPhone) 12.dp else 16.dp
    val artRadius = if (isPhone) 9.dp else 12.dp
    val cardContent: @Composable () -> Unit = {
        Column(
            modifier = Modifier.padding(if (isPhone) 10.dp else 12.dp),
            verticalArrangement = Arrangement.spacedBy(if (isPhone) 8.dp else 10.dp),
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .aspectRatio(1f)
                    .clip(RoundedCornerShape(artRadius))
                    .background(Color(0xFFE2E8F0)),
                contentAlignment = Alignment.Center,
            ) {
                if (!artworkLoaded) {
                    LibraryIcon(
                        graphic = LibraryIconGraphic.EmptyCollection,
                        tint = Color(0xFF64748B),
                        modifier = Modifier.size(36.dp),
                    )
                }
                if (!artworkUrl.isNullOrBlank()) {
                    AsyncImage(
                        model = artworkUrl,
                        contentDescription = title,
                        modifier = Modifier.fillMaxSize(),
                        contentScale = ContentScale.Crop,
                        onSuccess = { artworkLoaded = true },
                        onError = { artworkLoaded = false },
                    )
                }
            }
            Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.Bold,
                    color = Color(0xFF111827),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = Color(0xFF73859E),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
    if (useSettingsGroupSurface) {
        val interactionSource = remember { MutableInteractionSource() }
        ComposePolishSurface(
            role = ComposePolishRole.SettingsGroup,
            interactionSource = interactionSource,
            modifier = modifier
                .fillMaxWidth()
                .then(
                    if (onClick != null) {
                        Modifier.clickable(
                            interactionSource = interactionSource,
                            indication = null,
                            role = Role.Button,
                            onClick = onClick,
                        )
                    } else {
                        Modifier
                    },
                ),
        ) {
            cardContent()
        }
    } else {
        Card(
            modifier = modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(cardRadius))
                .then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier),
            shape = RoundedCornerShape(cardRadius),
            colors = CardDefaults.cardColors(containerColor = Color.White.copy(alpha = 0.85f)),
            border = BorderStroke(1.dp, Color(0xFFE0EBF5).copy(alpha = 0.9f)),
            elevation = CardDefaults.cardElevation(defaultElevation = 2.dp),
        ) {
            cardContent()
        }
    }
}

internal data class ArtistFollowerSubtitle(
    val displayText: String,
    val accessibleText: String,
)

internal fun formatArtistFollowerSubtitle(followerCount: Long): ArtistFollowerSubtitle {
    val safeCount = followerCount.coerceAtLeast(0L)
    val accessibleText = "$safeCount 粉丝"
    val displayText = when {
        safeCount >= 100_000_000L -> "${formatCompactUnit(safeCount / 100_000_000.0)}亿粉丝"
        safeCount >= 10_000L -> "${formatCompactUnit(safeCount / 10_000.0)}万粉丝"
        else -> "$safeCount 粉丝"
    }
    return ArtistFollowerSubtitle(
        displayText = displayText,
        accessibleText = accessibleText,
    )
}

private fun formatCompactUnit(value: Double): String {
    val formatted = String.format(Locale.ROOT, "%.1f", value)
    return if (formatted.endsWith(".0")) formatted.dropLast(2) else formatted
}

private fun resolveFittingArtistSubtitle(
    subtitle: String,
    baseStyle: TextStyle,
    maxWidthPx: Int,
    textMeasurer: TextMeasurer,
): Pair<String, TextUnit> {
    val baseSizeSp = if (baseStyle.fontSize.isSp) baseStyle.fontSize.value else 12f
    if (maxWidthPx <= 0) return subtitle to baseSizeSp.sp

    fun fits(text: String, fontSizeSp: Float): Boolean {
        val result = textMeasurer.measure(
            text = text,
            style = baseStyle.copy(fontSize = fontSizeSp.sp),
            maxLines = 1,
            softWrap = false,
            constraints = Constraints(),
        )
        return result.size.width <= (maxWidthPx - 2).coerceAtLeast(1)
    }

    if (fits(subtitle, baseSizeSp)) return subtitle to baseSizeSp.sp

    val primaryCandidates = listOf(11f, 10f, 9.5f).filter { it < baseSizeSp }
    for (candidateSp in primaryCandidates) {
        if (fits(subtitle, candidateSp)) return subtitle to candidateSp.sp
    }

    val compactSubtitle = if (subtitle.endsWith("万粉丝") || subtitle.endsWith("亿粉丝")) {
        subtitle.removeSuffix("粉丝")
    } else {
        null
    }
    if (compactSubtitle != null) {
        val compactCandidates = listOf(11.5f, 10.5f, 9.5f, 8.5f, 7.5f, 6.5f, 6f, 5.5f).filter { it <= baseSizeSp }
        for (candidateSp in compactCandidates) {
            if (fits(compactSubtitle, candidateSp)) return compactSubtitle to candidateSp.sp
        }
        return compactSubtitle to 5.5f.sp
    }

    val fallbackCandidates = listOf(8.5f, 7.5f, 6.5f, 6f, 5.5f).filter { it < baseSizeSp }
    for (candidateSp in fallbackCandidates) {
        if (fits(subtitle, candidateSp)) return subtitle to candidateSp.sp
    }
    return subtitle to 5.5f.sp
}

/**
 * Card for F03 Artist Grid (Figma 1354:9062)
 */
@Composable
internal fun ArtistGridCard(
    name: String,
    subtitle: String,
    artworkUrl: String?,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    subtitleContentDescription: String? = null,
) {
    val isPhone = LocalConfiguration.current.screenWidthDp.dp < 600.dp
    val interactionSource = remember { MutableInteractionSource() }
    ComposePolishSurface(
        role = ComposePolishRole.SettingsGroup,
        interactionSource = interactionSource,
        modifier = modifier
            .fillMaxWidth()
            .clickable(
                interactionSource = interactionSource,
                indication = null,
                role = Role.Button,
                onClick = onClick,
            ),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(
                    vertical = if (isPhone) 12.dp else 18.dp,
                    horizontal = if (isPhone) 8.dp else 12.dp,
                ),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(if (isPhone) 8.dp else 12.dp),
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth(0.72f)
                    .aspectRatio(1f)
                    .clip(CircleShape)
                    .background(Color(0xFFE2E8F0)),
                contentAlignment = Alignment.Center,
            ) {
                if (!artworkUrl.isNullOrBlank()) {
                    AsyncImage(
                        model = artworkUrl,
                        contentDescription = name,
                        modifier = Modifier.fillMaxSize(),
                        contentScale = ContentScale.Crop,
                    )
                } else {
                    LibraryIcon(
                        graphic = LibraryIconGraphic.EmptyCollection,
                        tint = Color(0xFF64748B),
                        modifier = Modifier.size(36.dp),
                    )
                }
            }
            Column(
                modifier = Modifier.fillMaxWidth(),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(3.dp),
            ) {
                Text(
                    text = name,
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.Bold,
                    color = Color(0xFF111827),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    textAlign = TextAlign.Center,
                )
                val baseSubtitleStyle = MaterialTheme.typography.bodySmall
                BoxWithConstraints(
                    modifier = Modifier.fillMaxWidth(),
                    contentAlignment = Alignment.Center,
                ) {
                    val textMeasurer = rememberTextMeasurer()
                    val density = LocalDensity.current
                    val maxWidthPx = constraints.maxWidth
                    val (resolvedSubtitle, resolvedFontSize) = remember(
                        subtitle,
                        maxWidthPx,
                        baseSubtitleStyle,
                        density,
                        textMeasurer,
                    ) {
                        resolveFittingArtistSubtitle(
                            subtitle = subtitle,
                            baseStyle = baseSubtitleStyle,
                            maxWidthPx = maxWidthPx,
                            textMeasurer = textMeasurer,
                        )
                    }
                    Text(
                        text = resolvedSubtitle,
                        style = baseSubtitleStyle.copy(fontSize = resolvedFontSize),
                        color = Color(0xFF73859E),
                        maxLines = 1,
                        softWrap = false,
                        overflow = TextOverflow.Ellipsis,
                        textAlign = TextAlign.Center,
                        modifier = Modifier
                            .fillMaxWidth()
                            .semantics {
                                subtitleContentDescription?.let { contentDescription = it }
                            },
                    )
                }
            }
        }
    }
}

/**
 * Card for F04 Video MV Grid (Figma 1354:9115)
 */
@Composable
internal fun MvGridCard(
    title: String,
    subtitle: String,
    durationText: String?,
    artworkUrl: String?,
    onClick: (() -> Unit)?,
    modifier: Modifier = Modifier,
    thumbnailBitmap: ImageBitmap? = null,
) {
    val isPhone = LocalConfiguration.current.screenWidthDp.dp < 600.dp
    val cardRadius = if (isPhone) 14.dp else 16.dp
    val artRadius = if (isPhone) 10.dp else 12.dp
    val innerPadding = if (isPhone) 10.dp else 12.dp
    val contentSpacing = if (isPhone) 8.dp else 10.dp

    Card(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(cardRadius))
            .then(if (onClick != null) Modifier.clickable(role = Role.Button, onClick = onClick) else Modifier),
        shape = RoundedCornerShape(cardRadius),
        colors = CardDefaults.cardColors(containerColor = Color.White.copy(alpha = 0.85f)),
        border = BorderStroke(1.dp, Color(0xFFE0EBF5).copy(alpha = 0.9f)),
        elevation = CardDefaults.cardElevation(defaultElevation = 2.dp),
    ) {
        Column(
            modifier = Modifier.padding(innerPadding),
            verticalArrangement = Arrangement.spacedBy(contentSpacing),
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .aspectRatio(16f / 9f)
                    .clip(RoundedCornerShape(artRadius))
                    .background(Color(0xFF1E293B)),
                contentAlignment = Alignment.Center,
            ) {
                when {
                    thumbnailBitmap != null -> Image(
                        bitmap = thumbnailBitmap,
                        contentDescription = title,
                        modifier = Modifier.fillMaxSize(),
                        contentScale = ContentScale.Crop,
                    )
                    !artworkUrl.isNullOrBlank() -> AsyncImage(
                        model = artworkUrl,
                        contentDescription = title,
                        modifier = Modifier.fillMaxSize(),
                        contentScale = ContentScale.Crop,
                    )
                    else -> LibraryIcon(
                        graphic = LibraryIconGraphic.EmptyCollection,
                        tint = Color(0xFF94A3B8),
                        modifier = Modifier.size(if (isPhone) 26.dp else 32.dp),
                    )
                }
                if (!durationText.isNullOrBlank()) {
                    Box(
                        modifier = Modifier
                            .align(Alignment.BottomEnd)
                            .padding(if (isPhone) 6.dp else 8.dp)
                            .clip(RoundedCornerShape(6.dp))
                            .background(Color.Black.copy(alpha = 0.72f))
                            .padding(
                                horizontal = if (isPhone) 6.dp else 8.dp,
                                vertical = if (isPhone) 2.dp else 3.dp,
                            ),
                    ) {
                        Text(
                            text = durationText,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Bold,
                            color = Color.White,
                            maxLines = 1,
                            softWrap = false,
                        )
                    }
                }
            }
            Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.Bold,
                    color = Color(0xFF111827),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (subtitle.isNotBlank()) {
                    Text(
                        text = subtitle,
                        style = MaterialTheme.typography.bodySmall,
                        color = Color(0xFF73859E),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}

/** Holds verified relationship results across lazy pager page disposal; scoped by account/session. */
internal class AccountFavoritesRelationshipCache {
    val artistResult = mutableStateOf<ArtistFollowSnapshotResult?>(null)
    val mvResult = mutableStateOf<MvCollectSnapshotResult?>(null)
    val artistDetails = mutableStateOf<Map<Long, KugouArtistDetailEvidence>>(emptyMap())
    val artistDetailsReady = mutableStateOf(false)
    val mvDetails = mutableStateOf<Map<Long, SearchVideoResult>>(emptyMap())
    val mvDetailsReady = mutableStateOf(false)
    val mvArtwork = mutableStateOf<Map<String, String>>(emptyMap())
    val reload = mutableIntStateOf(0)
}

/** Read-only, source-backed personal collections. No fake favorites or cold MV playback links. */
@Composable
internal fun AccountFavoritesRelationshipContent(
    selected: AccountFavoriteCategory,
    backend: KugouBackend,
    context: AuthenticatedRequestContext?,
    cache: AccountFavoritesRelationshipCache,
    savedPlaylists: List<AccountPlaylistPresentation>,
    onArtistClick: (RemoteCatalogRef) -> Unit,
    onAlbumClick: (String) -> Unit = {},
    onMvClick: (SearchVideoResult) -> Unit = {},
    onPlaylistClick: (String) -> Unit = {},
    rootReady: Boolean = true,
) {
    val currentContext by rememberUpdatedState(context)
    val mvGridState = rememberLazyGridState()
    val authorityKey = context?.let {
        "${it.accountIdentity}:${it.sessionGeneration}:${it.sessionNamespace}"
    } ?: "none"
    var artistResult by cache.artistResult
    var mvResult by cache.mvResult
    var artistDetails by cache.artistDetails
    var artistDetailsReady by cache.artistDetailsReady
    var mvArtwork by cache.mvArtwork
    var mvDetails by cache.mvDetails
    var mvDetailsReady by cache.mvDetailsReady
    var reload by cache.reload
    LaunchedEffect(selected, backend, authorityKey, reload) {
        val captured = context ?: return@LaunchedEffect
        // Lite has a separate authenticated Artist/MV read profile.
        // Do not reject the whole Favorites page before a Provider request.
        val isCurrent: (AuthenticatedRequestContext) -> Boolean = { candidate ->
            val latest = currentContext
            latest != null && candidate.accountIdentity == latest.accountIdentity &&
                candidate.sessionGeneration == latest.sessionGeneration &&
                candidate.sessionNamespace == latest.sessionNamespace
        }
        when (selected) {
            AccountFavoriteCategory.Artists -> {
                if (artistResult == null) {
                    val result = KugouArtistFollowReadRepository(isCurrent, backend).readAll(captured)
                    if (isCurrent(captured)) artistResult = result
                }
            }
            AccountFavoriteCategory.Mvs -> {
                if (mvResult != null) return@LaunchedEffect
                val selectedProfile = when (backend) {
                    KugouBackend.STANDARD -> MvCollectBackendProfile.Standard1005_20489
                    KugouBackend.LITE -> MvCollectBackendProfile.Lite3116_11440
                }
                val allowed = setOf(selectedProfile)
                val repository = KugouMvCollectReadRepository(
                    profile = selectedProfile,
                    gate = MvCollectProviderGate(readAccepted = allowed),
                    isContextCurrent = isCurrent,
                )
                val result = repository.readCompleteSnapshot(captured)
                if (isCurrent(captured)) mvResult = result
            }
            else -> Unit
        }
    }

    // Only enrich matching relation identities with independent provider metadata.
    val completedArtists = artistResult as? ArtistFollowSnapshotResult.Complete
    val completedMvs = mvResult as? MvCollectSnapshotResult.Complete
    LaunchedEffect(authorityKey, selected, completedArtists, reload) {
        if (selected != AccountFavoriteCategory.Artists || completedArtists == null || artistDetailsReady) return@LaunchedEffect
        val captured = context ?: return@LaunchedEffect
        val source = KugouArtistDetailRemoteDataSource(
            KugouHttpClient(), KugouArtistDetailRequestFactory(KugouAnonymousContext()),
        )
        val gate = Semaphore(4)
        val verified = coroutineScope {
            completedArtists.snapshot.followedArtists.map { target ->
                async {
                    gate.withPermit {
                        val detail = try {
                            (source.fetch(target.providerSingerId.toString()) as? RemoteDataResult.Success)
                                ?.value
                        } catch (cancelled: CancellationException) {
                            throw cancelled
                        } catch (_: Exception) { null }
                        detail?.takeIf { it.nativeId == target.providerSingerId.toString() }
                            ?.let { target.providerSingerId to it }
                    }
                }
            }.awaitAll().filterNotNull().toMap()
        }
        val latest = currentContext
        if (latest != null && captured.accountIdentity == latest.accountIdentity &&
            captured.sessionGeneration == latest.sessionGeneration &&
            captured.sessionNamespace == latest.sessionNamespace
        ) {
            artistDetails = verified
            artistDetailsReady = true
        }
    }
    LaunchedEffect(authorityKey, backend, selected, completedMvs, reload) {
        if (selected != AccountFavoriteCategory.Mvs || backend != KugouBackend.STANDARD || completedMvs == null) return@LaunchedEffect
        val captured = context ?: return@LaunchedEffect
        val exactIds = completedMvs.snapshot.rows.filter { it.subtype == MvCollectRowSubtype.Mv }
            .map { it.providerMvId }.toSet()
        // One attempt per ID per visible-page session; a page/source change can retry transient failures.
        val attempted = hashSetOf<String>()
        snapshotFlow {
            mvGridState.layoutInfo.visibleItemsInfo.mapNotNull { it.key as? Long }
                .filter { it in exactIds && it.toString() !in mvArtwork && mvDetails[it]?.relationArtworkUrl == null }
                .map(Long::toString).distinct()
        }.distinctUntilChanged().collectLatest { ids ->
            if (ids.isEmpty()) return@collectLatest
            // A moving viewport must settle before any new request. Cancellation reaches OkHttp.
            delay(200)
            val pending = ids.filterNot(attempted::contains)
            if (pending.isEmpty()) return@collectLatest
            val posters = com.wenking.samoyedmusic.feature.video.remote.standardVideoArtworkRepository.loadPosters(pending)
            attempted.addAll(pending)
            val latest = currentContext
            if (latest != null && captured.accountIdentity == latest.accountIdentity &&
                captured.sessionGeneration == latest.sessionGeneration && captured.sessionNamespace == latest.sessionNamespace) {
                mvArtwork = mvArtwork + posters
            }
        }
    }
    LaunchedEffect(authorityKey, backend, selected, completedMvs, reload) {
        if (selected != AccountFavoriteCategory.Mvs || completedMvs == null || mvDetailsReady) return@LaunchedEffect
        val captured = context ?: return@LaunchedEffect
        val repository = when (backend) {
            KugouBackend.STANDARD -> defaultSearchVideoRepository()
            KugouBackend.LITE -> com.wenking.samoyedmusic.feature.search.remote.defaultKugouLiteVideoSearchRepository()
        }
        val verified = linkedMapOf<Long, SearchVideoResult>()
        for (mv in completedMvs.snapshot.rows.filter { it.subtype == MvCollectRowSubtype.Mv }) {
            val search = try {
                repository.searchVideos(mv.videoName)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) { null }
            val exact = (search as? RemoteDataResult.Success)
                ?.value?.videos
                ?.singleOrNull { it.video.remoteRef.nativeId == mv.providerMvId.toString() }
            if (exact != null) verified[mv.providerMvId] = exact
        }
        val latest = currentContext
        if (latest != null && captured.accountIdentity == latest.accountIdentity &&
            captured.sessionGeneration == latest.sessionGeneration &&
            captured.sessionNamespace == latest.sessionNamespace
        ) {
            mvDetails = verified.toMap()
            mvDetailsReady = true
        }
    }

    val isPhone = LocalConfiguration.current.screenWidthDp.dp < 600.dp
    val horizontalMargin = if (isPhone) CompactPageVisualPolicy.PhoneHorizontalPadding else 24.dp
    val bottomMinimum = if (isPhone) CompactPageVisualPolicy.PhoneBottomContentInset else 84.dp
    val gridPadding = PaddingValues(
        start = horizontalMargin,
        end = horizontalMargin,
        top = 12.dp,
        bottom = miniPlayerScrollClearance(bottomMinimum),
    )
    val gridSpacing = if (isPhone) 12.dp else 16.dp
    val emptyStateModifier = Modifier.fillMaxWidth().padding(start = horizontalMargin, end = horizontalMargin, top = 48.dp)

    Column(Modifier.fillMaxSize()) {
        if (context == null) {
            Text(
                "需要有效账号会话才能读取这类收藏。",
                modifier = Modifier.padding(horizontal = horizontalMargin, vertical = 20.dp),
            )
            return@Column
        }
        when (selected) {
            AccountFavoriteCategory.Playlists -> {
                val playlists = savedPlaylists.filter {
                    it.membership.savedResourceKind == AccountSavedResourceKind.Playlist &&
                        it.membership.providerType == 1 &&
                        it.membership.providerSource == 1
                }
                if (!rootReady) {
                    LibraryEmptyState(
                        title = "正在读取账号歌单",
                        message = "正在确认账号收藏的公开歌单…",
                        modifier = emptyStateModifier,
                    )
                } else if (playlists.isEmpty()) {
                    LibraryEmptyState(
                        title = "暂无收藏的歌单",
                        message = "在歌单详情页收藏歌单后会显示在这里",
                        modifier = emptyStateModifier,
                    )
                } else {
                    LazyVerticalGrid(
                        columns = GridCells.Fixed(if (isPhone) 2 else 5),
                        modifier = Modifier.fillMaxSize(),
                        contentPadding = gridPadding,
                        horizontalArrangement = Arrangement.spacedBy(gridSpacing),
                        verticalArrangement = Arrangement.spacedBy(gridSpacing),
                    ) {
                        items(playlists, key = { it.routeRef.providerListId }) { item ->
                            PlaylistGridCard(
                                title = item.summary.title,
                                subtitle = listOfNotNull(
                                    item.creator?.displayName ?: "酷狗歌单",
                                    item.summary.songCount?.let { "${it} 首歌曲" },
                                ).joinToString(" · "),
                                artworkUrl = item.artworkUrl,
                                onClick = { onPlaylistClick(item.summary.id) },
                            )
                        }
                    }
                }
            }
                        AccountFavoriteCategory.Artists -> {
                when (val result = artistResult) {
                    null -> {
                        LibraryEmptyState(
                            title = "正在读取关注歌手",
                            message = "正在确认真实关注列表…",
                            modifier = emptyStateModifier,
                        )
                    }
                    ArtistFollowSnapshotResult.Incomplete -> {
                        RetryNotice("关注列表无法完整验证，不能显示为零关注。") {
                            artistResult = null
                            artistDetails = emptyMap()
                            artistDetailsReady = false
                            reload++
                        }
                    }
                    is ArtistFollowSnapshotResult.Complete -> {
                        val artists = result.snapshot.followedArtists.sortedBy { it.providerSingerId }
                        if (artists.isEmpty()) {
                            LibraryEmptyState(
                                title = "暂无关注的歌手",
                                message = "关注歌手后会显示在这里",
                                modifier = emptyStateModifier,
                            )
                        } else {
                            LazyVerticalGrid(
                                columns = GridCells.Fixed(if (isPhone) 3 else 5),
                                modifier = Modifier.fillMaxSize(),
                                contentPadding = gridPadding,
                                horizontalArrangement = Arrangement.spacedBy(gridSpacing),
                                verticalArrangement = Arrangement.spacedBy(gridSpacing),
                            ) {
                                items(artists, key = { it.providerSingerId }) { artist ->
                                    val detail = artistDetails[artist.providerSingerId]
                                    val name = detail?.name?.takeIf(String::isNotBlank)
                                        ?: result.snapshot.displayNamesBySingerId[artist.providerSingerId]
                                        ?: if (artistDetailsReady) "歌手 ID ${artist.providerSingerId}"
                                        else "歌手资料加载中…"
                                    val followerSubtitle = detail?.followerCount?.let(::formatArtistFollowerSubtitle)
                                    ArtistGridCard(
                                        name = name,
                                        subtitle = followerSubtitle?.displayText ?: "已关注歌手",
                                        artworkUrl = detail?.artworkUrl,
                                        onClick = { onArtistClick(artist.catalogRef) },
                                        subtitleContentDescription = followerSubtitle?.accessibleText,
                                    )
                                }
                            }
                        }
                    }
                }
            }
            AccountFavoriteCategory.Mvs -> {
                when (val result = mvResult) {
                    null -> {
                        LibraryEmptyState(
                            title = "正在读取收藏 MV",
                            message = "正在确认真实 MV 收藏列表…",
                            modifier = emptyStateModifier,
                        )
                    }
                    MvCollectSnapshotResult.Incomplete -> {
                        RetryNotice("MV 收藏列表未能完成验证，不能当作空列表。") {
                            mvResult = null
                            mvDetails = emptyMap()
                            mvDetailsReady = false
                            reload++
                        }
                    }
                    is MvCollectSnapshotResult.Complete -> {
                        val rows = result.snapshot.rows.filter { it.subtype == MvCollectRowSubtype.Mv }
                        if (rows.isEmpty()) {
                            LibraryEmptyState(
                                title = "暂无收藏的 MV",
                                message = "收藏 MV 后会显示在这里",
                                modifier = emptyStateModifier,
                            )
                        } else {
                            LazyVerticalGrid(
                                state = mvGridState,
                                columns = GridCells.Fixed(if (isPhone) 2 else 4),
                                modifier = Modifier.fillMaxSize(),
                                contentPadding = gridPadding,
                                horizontalArrangement = Arrangement.spacedBy(gridSpacing),
                                verticalArrangement = Arrangement.spacedBy(gridSpacing),
                            ) {
                                items(rows, key = { it.providerMvId }) { mv ->
                                    val matched = mvDetails[mv.providerMvId]
                                    val durationText = matched?.video?.durationMs?.let { ms ->
                                        val seconds = ms / 1000L
                                        String.format("%02d:%02d", seconds / 60, seconds % 60)
                                    }
                                    val subtitle = matched?.video?.artistDisplayNames?.joinToString(" / ")
                                        ?.takeIf(String::isNotBlank)
                                        ?: "已收藏 MV"
                                    MvGridCard(
                                        title = matched?.video?.title ?: mv.videoName,
                                        subtitle = subtitle,
                                        durationText = durationText,
                                        artworkUrl = matched?.relationArtworkUrl ?: if (backend == KugouBackend.STANDARD) mvArtwork[mv.providerMvId.toString()] else null,
                                        onClick = matched?.let { m -> { onMvClick(m) } },
                                    )
                                }
                            }
                        }
                    }
                }
            }
            AccountFavoriteCategory.Albums -> {
                val rows = savedPlaylists.filter {
                    it.membership.savedResourceKind == AccountSavedResourceKind.Album &&
                        it.membership.providerType == 1 &&
                        it.membership.providerSource == 2
                }
                if (!rootReady) {
                    LibraryEmptyState(
                        title = "正在读取账号专辑",
                        message = "正在确认账号收藏的专辑…",
                        modifier = emptyStateModifier,
                    )
                } else if (rows.isEmpty()) {
                    LibraryEmptyState(
                        title = "暂无收藏的专辑",
                        message = "在专辑详情页收藏专辑后会显示在这里",
                        modifier = emptyStateModifier,
                    )
                } else {
                    LazyVerticalGrid(
                        columns = GridCells.Fixed(if (isPhone) 2 else 5),
                        modifier = Modifier.fillMaxSize(),
                        contentPadding = gridPadding,
                        horizontalArrangement = Arrangement.spacedBy(gridSpacing),
                        verticalArrangement = Arrangement.spacedBy(gridSpacing),
                    ) {
                        items(rows, key = { it.routeRef.providerListId }) { row ->
                            val originalAlbumId = row.membership.creator?.providerListId
                                ?.toLongOrNull()?.takeIf { it > 0L }?.toString()
                            AlbumGridCard(
                                title = row.summary.title,
                                subtitle = row.creator?.displayName ?: "已收藏专辑",
                                artworkUrl = row.artworkUrl,
                                onClick = originalAlbumId?.let { id -> { onAlbumClick(id) } },
                            )
                        }
                    }
                }
            }
AccountFavoriteCategory.Songs -> Unit
        }
    }
}

@Composable
private fun ProviderArtwork(url: String?, placeholder: String, circular: Boolean) {
    val shape = if (circular) CircleShape else RoundedCornerShape(12.dp)
    val box = Modifier.size(66.dp).clip(shape)
    if (!url.isNullOrBlank()) {
        AsyncImage(
            model = url,
            contentDescription = placeholder,
            modifier = box,
            contentScale = ContentScale.Crop,
        )
    } else {
        Box(
            box.background(MaterialTheme.colorScheme.surfaceVariant),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                placeholder,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun RetryNotice(message: String, onRetry: () -> Unit) {
    val isPhone = LocalConfiguration.current.screenWidthDp.dp < 600.dp
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(
                horizontal = if (isPhone) CompactPageVisualPolicy.PhoneHorizontalPadding else 24.dp,
                vertical = 16.dp,
            ),
    ) {
        Text(message)
        TextButton(onClick = onRetry) { Text("重新读取") }
    }
}
