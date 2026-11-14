package com.wenking.samoyedmusic.feature.profile

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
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
import com.wenking.samoyedmusic.core.design.GlassLevel
import com.wenking.samoyedmusic.core.design.KcpContentLane
import com.wenking.samoyedmusic.core.design.KcpGlassSurface
import com.wenking.samoyedmusic.core.design.KcpIcon
import com.wenking.samoyedmusic.core.design.KcpIconGraphic
import com.wenking.samoyedmusic.core.design.KcpRadii
import com.wenking.samoyedmusic.core.design.KcpSpacing
import com.wenking.samoyedmusic.core.design.KcpTheme
import com.wenking.samoyedmusic.core.model.PlaylistSummary
import com.wenking.samoyedmusic.feature.account.auth.AccountIdentity
import com.wenking.samoyedmusic.feature.account.session.AccountCapabilityGate
import com.wenking.samoyedmusic.feature.account.session.AccountSessionState
import com.wenking.samoyedmusic.feature.account.session.LoginRequest
import com.wenking.samoyedmusic.feature.library.MyIdentityAvatar
import com.wenking.samoyedmusic.feature.library.MyCapabilityAccess
import com.wenking.samoyedmusic.feature.library.components.LibraryCircleAction
import com.wenking.samoyedmusic.feature.library.components.LibraryIconGraphic
import com.wenking.samoyedmusic.feature.library.components.PadLibrarySegmentedControl
import com.wenking.samoyedmusic.feature.listeningrank.entriesFor
import com.wenking.samoyedmusic.feature.profile.provider.ProfileState
import com.wenking.samoyedmusic.feature.account.rank.ListeningRankEntry
import com.wenking.samoyedmusic.feature.account.rank.ListeningRankPeriod
import com.wenking.samoyedmusic.feature.account.rank.ListeningRankState
import kotlinx.coroutines.launch

@Composable
fun ProfileScreen(
    sessionState: AccountSessionState,
    accountIdentity: AccountIdentity?,
    profileState: ProfileState,
    listeningRankState: ListeningRankState,
    publicPlaylists: List<PlaylistSummary>?,
    capabilityAccess: MyCapabilityAccess? = null,
    onBack: () -> Unit,
    onLoginRequested: (LoginRequest) -> Unit,
    onListeningRankClick: () -> Unit,
    onPlaylistClick: (PlaylistSummary) -> Unit,
    favoriteCount: Int? = null,
    favoriteArtworkUrls: List<String> = emptyList(),
    onFavoriteSongsClick: () -> Unit = {},
    modifier: Modifier = Modifier,
    showProfileBackground: Boolean = true,
) {
    val pagerState = rememberPagerState(pageCount = { ProfileTab.entries.size })
    val pagerScope = rememberCoroutineScope()
    val effectiveAccess = capabilityAccess ?: when (val legacy = resolveProfileAccess(sessionState)) {
        ProfileAccess.Available -> MyCapabilityAccess.Available
        ProfileAccess.Unavailable -> MyCapabilityAccess.ValidationPending
        is ProfileAccess.LoginRequired -> MyCapabilityAccess.LoginRequired(legacy.request)
    }
    KcpPage(modifier = modifier, contentLane = KcpContentLane.Editorial) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(vertical = KcpSpacing.md),
        ) {
            ProfilePageHeader(onBack = onBack)
            Spacer(modifier = Modifier.height(KcpSpacing.md))
            when (val access = effectiveAccess) {
                MyCapabilityAccess.Available -> {
                    val verifiedIdentity = checkNotNull(accountIdentity) {
                        "LoggedIn profile projection requires a verified provider identity."
                    }
                    val identityProjection = profileIdentityProjection(verifiedIdentity, profileState)
                    ProfileIdentityHeader(identityProjection, showProfileBackground)
                    Spacer(modifier = Modifier.height(KcpSpacing.md))
                    PadLibrarySegmentedControl(
                        items = ProfileTab.entries,
                        selected = ProfileTab.entries[pagerState.currentPage],
                        label = ProfileTab::label,
                        onSelected = { tab ->
                            pagerScope.launch { pagerState.animateScrollToPage(tab.ordinal) }
                        },
                        modifier = Modifier.align(Alignment.CenterHorizontally),
                    )
                    Spacer(modifier = Modifier.height(KcpSpacing.md))
                    HorizontalPager(
                        state = pagerState,
                        modifier = Modifier.fillMaxWidth().weight(1f),
                        key = { ProfileTab.entries[it].name },
                    ) { page ->
                    when (ProfileTab.entries[page]) {
                        ProfileTab.Music -> ProfileMusicContent(
                            rankPreview = listeningRankState.entriesFor(ListeningRankPeriod.RecentWeek).take(3),
                            publicPlaylists = publicPlaylists,
                            onListeningRankClick = onListeningRankClick,
                            onPlaylistClick = onPlaylistClick,
                            favoriteCount = favoriteCount,
                            favoriteArtworkUrls = favoriteArtworkUrls,
                            onFavoriteSongsClick = onFavoriteSongsClick,
                            modifier = Modifier.fillMaxSize(),
                        )

                        ProfileTab.Information -> ProfileInformationContent(
                            fields = profileInformationProjection(verifiedIdentity, profileState),
                            modifier = Modifier.fillMaxSize(),
                        )
                    }
                    }
                }

                MyCapabilityAccess.NotSupported -> {
                    val verifiedIdentity = checkNotNull(accountIdentity) {
                        "Authenticated unsupported profile projection requires a verified provider identity."
                    }
                    ProfileIdentityHeader(
                        profileIdentityProjection(verifiedIdentity, profileState),
                        showProfileBackground,
                    )
                    Spacer(modifier = Modifier.height(KcpSpacing.md))
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxWidth(),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = "当前音乐服务已验证账号身份，但个人资料接口尚未接入。",
                            style = MaterialTheme.typography.bodyLarge,
                            color = KcpTheme.colors.textSecondary,
                        )
                    }
                }

                MyCapabilityAccess.ValidationPending,
                is MyCapabilityAccess.TemporarilyUnavailable,
                MyCapabilityAccess.Unavailable,
                -> Box(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth(),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = when (access) {
                            MyCapabilityAccess.ValidationPending -> "正在恢复或验证账号状态；暂时不会要求重新登录"
                            is MyCapabilityAccess.TemporarilyUnavailable -> "账号状态或个人资料暂时无法验证"
                            else -> "个人资料暂不可用"
                        },
                        style = MaterialTheme.typography.bodyLarge,
                        color = KcpTheme.colors.textSecondary,
                    )
                }

                is MyCapabilityAccess.LoginRequired,
                is MyCapabilityAccess.ReAuthRequired,
                -> Box(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth(),
                    contentAlignment = Alignment.Center,
                ) {
                    AccountCapabilityGate(
                        title = if (access is MyCapabilityAccess.ReAuthRequired) "重新验证后查看个人主页" else "登录后查看个人主页",
                        message = "个人主页使用账号身份与音乐资料；本地最近播放仍可在“我的”中使用。",
                        onLogin = {
                            val request = when (access) {
                                is MyCapabilityAccess.LoginRequired -> access.request
                                is MyCapabilityAccess.ReAuthRequired -> access.request
                                else -> error("unreachable")
                            }
                            onLoginRequested(request)
                        },
                        modifier = Modifier.widthIn(max = 620.dp),
                    )
                }
            }
        }
    }
}

@Composable
private fun ProfilePageHeader(
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Box(
        modifier = modifier
            .fillMaxWidth()
            .height(48.dp),
        contentAlignment = Alignment.Center,
    ) {
        LibraryCircleAction(
            graphic = LibraryIconGraphic.Back,
            contentDescription = "返回我的",
            onClick = onBack,
            modifier = Modifier.align(Alignment.CenterStart),
        )
        Text(
            text = "个人主页",
            style = MaterialTheme.typography.titleLarge,
            color = KcpTheme.colors.textPrimary,
            fontWeight = FontWeight.Bold,
            modifier = Modifier.align(Alignment.Center),
        )
    }
}

@Composable
private fun ProfileIdentityHeader(
    projection: ProfileIdentityProjection,
    showProfileBackground: Boolean,
    modifier: Modifier = Modifier,
) {
    Box(
        modifier = modifier
            .fillMaxWidth()
            .height(180.dp)
            .shadow(
                elevation = 6.dp,
                shape = RoundedCornerShape(KcpRadii.xl),
                ambientColor = Color(0x1400A8FF),
                spotColor = Color(0x1400A8FF),
            )
            .clip(RoundedCornerShape(KcpRadii.xl))
            .background(Color.White)
            .border(
                width = 1.dp,
                color = Color.White.copy(alpha = 0.85f),
                shape = RoundedCornerShape(KcpRadii.xl),
            ),
    ) {
        Box(modifier = Modifier.fillMaxSize()) {
            if (showProfileBackground) {
                ProfileBackgroundLayer(
                    backgroundUrl = projection.backgroundUrl,
                    staticBackgroundUrl = projection.staticBackgroundUrl,
                    scrimColor = Color.White.copy(alpha = 0.65f),
                    modifier = Modifier.matchParentSize(),
                )
            }
        }
        // Soft gradient mist overlay at bottom
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(100.dp)
                .align(Alignment.BottomCenter)
                .background(
                    Brush.verticalGradient(
                        colors = listOf(
                            Color.White.copy(alpha = 0f),
                            Color.White.copy(alpha = 0.12f),
                            Color.White.copy(alpha = 0.35f),
                        ),
                    ),
                ),
        )
        Row(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = KcpSpacing.xl, vertical = KcpSpacing.lg),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(KcpSpacing.lg),
        ) {
            Box(
                modifier = Modifier
                    .size(80.dp)
                    .shadow(elevation = 6.dp, shape = CircleShape, ambientColor = Color.Black.copy(alpha = 0.12f))
                    .border(width = 3.dp, color = Color.White, shape = CircleShape),
            ) {
                MyIdentityAvatar(
                    modifier = Modifier.fillMaxSize(),
                    avatarUrl = projection.avatarUrl,
                )
            }
            Text(
                text = projection.identity.nickname,
                style = MaterialTheme.typography.headlineMedium,
                color = Color(0xFF1E293B),
                fontWeight = FontWeight.Bold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun ProfileBadge(label: String) {
    Text(
        text = label,
        modifier = Modifier
            .background(KcpTheme.colors.accentSoft, RoundedCornerShape(KcpRadii.pill))
            .padding(horizontal = KcpSpacing.sm, vertical = 4.dp),
        style = MaterialTheme.typography.labelMedium,
        color = KcpTheme.colors.accent,
        fontWeight = FontWeight.SemiBold,
    )
}

@Composable
private fun ProfileMusicContent(
    rankPreview: List<ListeningRankEntry>,
    publicPlaylists: List<PlaylistSummary>?,
    onListeningRankClick: () -> Unit,
    onPlaylistClick: (PlaylistSummary) -> Unit,
    favoriteCount: Int? = null,
    favoriteArtworkUrls: List<String> = emptyList(),
    onFavoriteSongsClick: () -> Unit = {},
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(top = KcpSpacing.sm, bottom = 88.dp),
        horizontalArrangement = Arrangement.spacedBy(20.dp),
    ) {
        ProfileListenRankCard(
            onListeningRankClick = onListeningRankClick,
            modifier = Modifier
                .weight(1f)
                .height(180.dp),
        )
        ProfileFavoriteSongsCard(
            favoriteCount = favoriteCount,
            artworkUrls = favoriteArtworkUrls,
            onFavoriteSongsClick = onFavoriteSongsClick,
            modifier = Modifier
                .weight(1f)
                .height(180.dp),
        )
    }
}

@Composable
private fun ListeningRankPreviewCard(
    entries: List<ListeningRankEntry>,
    onClick: () -> Unit,
) {
    KcpGlassSurface(
        level = GlassLevel.Level1,
        shape = RoundedCornerShape(KcpRadii.xl),
        modifier = Modifier
            .fillMaxWidth()
            .clickable(role = Role.Button, onClick = onClick)
            .semantics {
                role = Role.Button
                contentDescription = "打开我的听歌排行"
            },
    ) {
        Column(
            modifier = Modifier.padding(horizontal = KcpSpacing.xl, vertical = KcpSpacing.md),
            verticalArrangement = Arrangement.spacedBy(KcpSpacing.sm),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "我的听歌排行",
                        style = MaterialTheme.typography.titleLarge,
                        color = KcpTheme.colors.textPrimary,
                        fontWeight = FontWeight.SemiBold,
                    )
                    Text(
                        text = "查看近7天与全部时间统计",
                        style = MaterialTheme.typography.bodyMedium,
                        color = KcpTheme.colors.textSecondary,
                    )
                }
                KcpIcon(
                    graphic = KcpIconGraphic.ChevronRight,
                    tint = KcpTheme.colors.textSecondary,
                    modifier = Modifier.size(18.dp),
                )
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(KcpSpacing.md),
            ) {
                entries.forEach { entry ->
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "${entry.ordinal}  ${entry.title}",
                            style = MaterialTheme.typography.bodyLarge,
                            color = KcpTheme.colors.textPrimary,
                            fontWeight = FontWeight.Medium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            text = entry.artist.ifBlank { "未知歌手" },
                            style = MaterialTheme.typography.bodySmall,
                            color = KcpTheme.colors.textSecondary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun ProfilePlaylistRow(
    playlist: PlaylistSummary,
    onClick: () -> Unit,
) {
    KcpGlassSurface(
        level = GlassLevel.Level1,
        shape = RoundedCornerShape(KcpRadii.lg),
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 76.dp)
            .clickable(role = Role.Button, onClick = onClick)
            .semantics {
                role = Role.Button
                contentDescription = "打开歌单${playlist.title}"
            },
    ) {
        Row(
            modifier = Modifier.padding(horizontal = KcpSpacing.md, vertical = KcpSpacing.sm),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(KcpSpacing.md),
        ) {
            ProfilePlaylistArtwork(playlist.id)
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = playlist.title,
                    style = MaterialTheme.typography.titleMedium,
                    color = KcpTheme.colors.textPrimary,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = listOfNotNull(
                        playlist.songCount?.let { "${it}首" },
                        playlist.description,
                    ).joinToString(" · "),
                    style = MaterialTheme.typography.bodyMedium,
                    color = KcpTheme.colors.textSecondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            KcpIcon(
                graphic = KcpIconGraphic.ChevronRight,
                tint = KcpTheme.colors.textSecondary,
                modifier = Modifier.size(18.dp),
            )
        }
    }
}

@Composable
private fun ProfilePlaylistArtwork(identity: String) {
    val palettes = listOf(
        listOf(Color(0xFF799DBA), Color(0xFFD6E7EC)),
        listOf(Color(0xFFA78078), Color(0xFFF0D7BE)),
        listOf(Color(0xFF77928A), Color(0xFFDCE2BD)),
        listOf(Color(0xFF8F86AA), Color(0xFFE6DDF0)),
    )
    val colors = palettes[(identity.hashCode() and Int.MAX_VALUE) % palettes.size]
    Box(
        modifier = Modifier
            .size(52.dp)
            .background(Brush.linearGradient(colors), RoundedCornerShape(KcpRadii.md)),
    ) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            drawCircle(
                color = Color.White.copy(alpha = .44f),
                radius = size.minDimension * .28f,
                center = Offset(size.width * .72f, size.height * .28f),
            )
            drawCircle(
                color = Color.White.copy(alpha = .28f),
                radius = size.minDimension * .34f,
                center = Offset(size.width * .22f, size.height * .84f),
            )
        }
    }
}

@Composable
private fun ProfileInformationContent(
    fields: List<ProfileInformationField>,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(top = KcpSpacing.sm, bottom = 88.dp),
        horizontalArrangement = Arrangement.spacedBy(20.dp),
    ) {
        ProfileAccountDataCard(
            fields = fields,
            modifier = Modifier
                .weight(1f)
                .heightIn(min = 360.dp),
        )
        ProfilePersonalStatisticsCard(
            fields = fields,
            modifier = Modifier
                .weight(1f)
                .heightIn(min = 360.dp),
        )
    }
}
