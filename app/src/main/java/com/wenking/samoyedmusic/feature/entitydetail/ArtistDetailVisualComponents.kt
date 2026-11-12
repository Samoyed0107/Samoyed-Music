package com.wenking.samoyedmusic.feature.entitydetail

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.wenking.samoyedmusic.feature.library.components.LibraryCircleAction
import com.wenking.samoyedmusic.feature.library.components.LibraryIconGraphic
import com.wenking.samoyedmusic.core.model.VideoEntity
import com.wenking.samoyedmusic.feature.favorite.AlbumGridCard
import com.wenking.samoyedmusic.feature.favorite.MvGridCard

/**
 * Shared Artist Hero Identity Header matching Figma E01-E04 (Node 396:3758).
 */
@Composable
internal fun ArtistHeroIdentityHeader(
    detail: ArtistDetail,
    isFavorite: Boolean,
    onFavoriteToggle: (() -> Unit)?,
    favoriteStatusLabel: String?,
    onBack: () -> Unit,
    onMoreClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    BoxWithConstraints(modifier = modifier.fillMaxWidth()) {
        val isWide = maxWidth >= 840.dp
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(16.dp),
                modifier = Modifier.weight(1f, fill = false),
            ) {
                LibraryCircleAction(LibraryIconGraphic.Back, "返回", onBack)

                // Hero Identity Card (Figma Node 396:3758)
                Surface(
                    shape = RoundedCornerShape(24.dp),
                    color = Color(0x66FFFFFF), // #FFFFFF66 Milky Glass
                    border = BorderStroke(1.5.dp, Color(0xA6D9EDFF)), // #D9EDFFA6
                    shadowElevation = 0.dp,
                    tonalElevation = 0.dp,
                    modifier = Modifier
                        .shadow(
                            elevation = 2.dp,
                            shape = RoundedCornerShape(24.dp),
                            spotColor = Color(0x140AA3ED),
                            ambientColor = Color(0x080F1A2E),
                        ),
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(18.dp),
                    ) {
                        EntityArtwork(
                            identity = detail.artworkIdentity ?: detail.id,
                            label = detail.name,
                            size = if (isWide) 96.dp else 76.dp,
                            circle = true,
                            artworkUrl = detail.artworkUrl,
                        )
                        Column(
                            verticalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            Text(
                                text = detail.name,
                                fontSize = if (isWide) 26.sp else 22.sp,
                                fontWeight = FontWeight.Bold,
                                color = Color(0xFF0F1729),
                            )
                            (detail.followerLabel ?: detail.followerCount?.let { "$it 粉丝" })?.let {
                                Text(
                                    text = it,
                                    fontSize = 14.sp,
                                    fontWeight = FontWeight.Medium,
                                    color = Color(0xFF63738C),
                                )
                            }
                            detail.descriptor?.takeIf(String::isNotBlank)?.let {
                                Text(
                                    text = it,
                                    fontSize = 13.sp,
                                    color = Color(0xFF94A3B8),
                                )
                            }
                        }
                    }
                }
            }

            // Right Action Controls
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                // Collect Button (Figma Node 310:2581)
                val collectShape = RoundedCornerShape(999.dp)
                val collectBg = if (isFavorite) Color(0xFFEBF5FF) else Color(0xCCFFFFFF)
                val collectText = favoriteStatusLabel ?: if (isFavorite) "♥ 已收藏" else "+ 收藏"
                val collectTextColor = if (isFavorite) Color(0xFF0385C7) else Color(0xFF1E293B)

                Surface(
                    shape = collectShape,
                    color = collectBg,
                    border = BorderStroke(1.dp, if (isFavorite) Color(0x400385C7) else Color(0xCCE2E8F0)),
                    modifier = Modifier
                        .clip(collectShape)
                        .clickable(enabled = onFavoriteToggle != null) { onFavoriteToggle?.invoke() }
                        .semantics {
                            role = Role.Button
                            contentDescription = collectText
                        },
                ) {
                    Text(
                        text = collectText,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.Bold,
                        color = collectTextColor,
                        modifier = Modifier.padding(horizontal = 18.dp, vertical = 10.dp),
                    )
                }

                LibraryCircleAction(LibraryIconGraphic.More, "歌手更多操作", onMoreClick, glass = false)
            }
        }
    }
}

/**
 * Shared secondary tab bar matching Figma E01-E04 (Node 311:2585).
 */
@Composable
internal fun ArtistDetailTabsBar(
    selectedTab: ArtistDetailTab,
    onTabSelected: (ArtistDetailTab) -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .height(52.dp)
            .padding(horizontal = 8.dp),
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        ArtistDetailTab.entries.forEach { currentTab ->
            val isSelected = currentTab == selectedTab
            val contentColor by animateColorAsState(
                targetValue = if (isSelected) Color(0xFF00A8FF) else Color(0xFF64748B),
                animationSpec = tween(180, easing = FastOutSlowInEasing),
                label = "TabColor",
            )
            Column(
                modifier = Modifier
                    .clip(RoundedCornerShape(8.dp))
                    .clickable { onTabSelected(currentTab) }
                    .padding(horizontal = 24.dp, vertical = 6.dp)
                    .semantics {
                        role = Role.Tab
                        this.selected = isSelected
                        contentDescription = "标签：${currentTab.label}"
                    },
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Text(
                    text = currentTab.label,
                    fontSize = 16.sp,
                    fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium,
                    color = contentColor,
                )
                if (isSelected) {
                    Box(
                        modifier = Modifier
                            .width(28.dp)
                            .height(4.dp)
                            .clip(RoundedCornerShape(2.dp))
                            .background(Color(0xFF00A8FF)),
                    )
                } else {
                    Spacer(modifier = Modifier.height(4.dp))
                }
            }
        }
    }
}

/**
 * Responsive Album Grid matching Figma E02 (Node 294:2468).
 */
@Composable
internal fun ArtistAlbumsResponsiveGrid(
    albums: List<ArtistAlbumSummary>,
    onAlbumClick: (String) -> Unit,
    columns: Int = 5,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        albums.chunked(columns).forEach { rowAlbums ->
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                rowAlbums.forEach { album ->
                    Box(modifier = Modifier.weight(1f)) {
                        AlbumGridCard(
                            title = album.title,
                            subtitle = album.year?.takeIf(String::isNotBlank) ?: "专辑",
                            artworkUrl = album.artworkUrl,
                            onClick = { onAlbumClick(album.id) },
                        )
                    }
                }
                repeat(columns - rowAlbums.size) {
                    Spacer(modifier = Modifier.weight(1f))
                }
            }
        }
    }
}

/**
 * Responsive Video Grid matching Figma E03 (Node 294:2469), with truthful deferred banner.
 */
@Composable
internal fun ArtistVideosResponsiveGrid(
    videos: List<VideoEntity>,
    isDeferred: Boolean,
    onVideoClick: (String) -> Unit,
    columns: Int = 3,
    modifier: Modifier = Modifier,
) {
    if (isDeferred || videos.isEmpty()) {
        Card(
            shape = RoundedCornerShape(20.dp),
            colors = CardDefaults.cardColors(containerColor = Color.White.copy(alpha = 0.65f)),
            border = BorderStroke(1.dp, Color(0xFFE2E8F0).copy(alpha = 0.8f)),
            modifier = modifier
                .fillMaxWidth()
                .padding(vertical = 32.dp, horizontal = 16.dp),
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = 48.dp, horizontal = 24.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Text(
                    text = "歌手视频当前暂不可用",
                    fontSize = 18.sp,
                    fontWeight = FontWeight.Bold,
                    color = Color(0xFF111827),
                )
                Text(
                    text = "当前生产数据源中暂未提供经过验证的歌手视频列表，保留真实待提供状态。",
                    fontSize = 14.sp,
                    color = Color(0xFF64748B),
                    textAlign = TextAlign.Center,
                )
            }
        }
    } else {
        Column(
            modifier = modifier
                .fillMaxWidth()
                .padding(vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            videos.chunked(columns).forEach { rowVideos ->
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(16.dp),
                ) {
                    rowVideos.forEach { video ->
                        Box(modifier = Modifier.weight(1f)) {
                            MvGridCard(
                                title = video.title,
                                subtitle = "MV · ${video.album}",
                                durationText = null,
                                artworkUrl = null,
                                onClick = { onVideoClick(video.id) },
                            )
                        }
                    }
                    repeat(columns - rowVideos.size) {
                        Spacer(modifier = Modifier.weight(1f))
                    }
                }
            }
        }
    }
}


/** The Artist tab uses Search's exact VideoCatalogCard and responsive columns. */
@Composable
internal fun ArtistUnifiedVideoGridRow(
    items: List<com.wenking.samoyedmusic.feature.search.SearchVideoResult>,
    columns: Int,
    onVideoClick: (com.wenking.samoyedmusic.feature.search.SearchVideoResult) -> Unit,
    modifier: Modifier = Modifier,
) {
    require(columns >= 1)
    Row(
        modifier = modifier.fillMaxWidth().padding(bottom = 20.dp),
        horizontalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        items.forEach { item ->
            Box(modifier = Modifier.weight(1f)) {
                com.wenking.samoyedmusic.feature.video.VideoCatalogCard(
                    video = item.video,
                    artworkUrl = item.relationArtworkUrl,
                    onClick = { onVideoClick(item) },
                )
            }
        }
        repeat(columns - items.size) {
            Spacer(modifier = Modifier.weight(1f))
        }
    }
}
