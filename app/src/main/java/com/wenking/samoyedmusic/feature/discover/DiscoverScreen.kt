package com.wenking.samoyedmusic.feature.discover

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import androidx.compose.runtime.DisposableEffect
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import java.util.Calendar

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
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
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import com.wenking.samoyedmusic.R
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.wenking.samoyedmusic.core.common.CompactPageVisualPolicy
import com.wenking.samoyedmusic.core.common.KcpPage
import com.wenking.samoyedmusic.core.design.miniPlayerScrollClearance
import com.wenking.samoyedmusic.core.design.ComposePolishRole
import com.wenking.samoyedmusic.core.design.ComposePolishSurface
import com.wenking.samoyedmusic.core.design.KcpDimensions
import com.wenking.samoyedmusic.core.design.KcpIcon
import com.wenking.samoyedmusic.core.design.KcpIconGraphic
import com.wenking.samoyedmusic.core.design.KcpRadii
import com.wenking.samoyedmusic.core.design.KcpSpacing
import com.wenking.samoyedmusic.core.design.KcpTheme
import com.wenking.samoyedmusic.core.model.PlaylistSummary
import com.wenking.samoyedmusic.core.model.Song
import com.wenking.samoyedmusic.feature.songaction.SongActionContext
import com.wenking.samoyedmusic.feature.songaction.SongActionRequest
import com.wenking.samoyedmusic.feature.songaction.SongOverflowAnchor
import com.wenking.samoyedmusic.feature.songaction.remoteSongActionRequest
import coil3.compose.AsyncImage
import kotlin.math.roundToInt

private val HeroExpandedBreakpoint = 1_000.dp
private val HeroMediumBreakpoint = 600.dp
private val SongGridBreakpoint = 780.dp
private val RecommendationSixColumnBreakpoint = 900.dp
private val RecommendationFiveColumnBreakpoint = 720.dp
private val RecommendationFourColumnBreakpoint = 560.dp

private object DiscoverDensity {
    // Frozen G01 master: 2560 x 1600 px. Compose dimensions are adaptive dp values.
    val PageTopPadding = 6.dp
    val PageBottomPadding = 52.dp
    val HeaderToHeroGap = 24.dp
    val SectionGap = 24.dp
    val HeadingToContentGap = 10.dp
    val ExpandedHeroHeight = 160.dp
    val MediumDominantHeroHeight = 184.dp
    val MediumSecondaryHeroHeight = 152.dp
    val CompactDominantHeroHeight = 176.dp
    val CompactSecondaryHeroHeight = 144.dp
    val SongRowHeight = 48.dp
    val SongVisualHeight = 44.dp
    val SongArtworkSize = 36.dp
    val SongRowGap = 4.dp
    val RecommendationRowHeight = 136.dp
    val RecommendationGap = 12.dp
    val RecommendationContentPadding = 12.dp
}

sealed interface DiscoverLandingPresentationState {
    data object Loading : DiscoverLandingPresentationState
    data class Empty(val message: String) : DiscoverLandingPresentationState
    data class Error(val message: String) : DiscoverLandingPresentationState
    data class Content(
        val heroes: List<HeroRecommendation>,
        val todaySongs: List<Song>,
        val recommendations: List<DiscoverPlaylistRecommendation>,
        val newSong: Song,
    ) : DiscoverLandingPresentationState
}

fun discoverLandingPresentation(
    provider: DiscoverLandingProviderState,
    playlists: DiscoverPlaylistRecommendationState,
): DiscoverLandingPresentationState {
    if (provider is DiscoverLandingProviderState.Error) {
        return DiscoverLandingPresentationState.Error("发现内容加载失败")
    }
    if (playlists is DiscoverPlaylistRecommendationState.Error) {
        return DiscoverLandingPresentationState.Error("歌单推荐加载失败")
    }
    if (provider is DiscoverLandingProviderState.Empty) {
        return DiscoverLandingPresentationState.Empty("暂时没有可用的发现内容")
    }
    if (playlists is DiscoverPlaylistRecommendationState.Empty) {
        return DiscoverLandingPresentationState.Empty("暂时没有可用的歌单推荐")
    }
    if (provider !is DiscoverLandingProviderState.Content || playlists !is DiscoverPlaylistRecommendationState.Content) {
        return DiscoverLandingPresentationState.Loading
    }
    val content = provider.value
    val firstPlaylist = playlists.items.firstOrNull()
        ?: return DiscoverLandingPresentationState.Empty("暂时没有可用的歌单推荐")
    return DiscoverLandingPresentationState.Content(
        heroes = listOf(
            HeroRecommendation(
                id = firstPlaylist.id,
                category = "歌单推荐",
                title = firstPlaylist.title,
                subtitle = firstPlaylist.subtitle,
                artworkStyle = DiscoverArtworkStyle.Coast,
                target = DiscoverTarget.Playlist(firstPlaylist.id),
                artworkUrl = firstPlaylist.artworkUrl,
            ),
            HeroRecommendation(
                id = content.albumHero.id,
                category = "专辑推荐",
                title = content.albumHero.title,
                subtitle = content.albumHero.artist.orEmpty(),
                artworkStyle = DiscoverArtworkStyle.BlueHour,
                target = DiscoverTarget.Album(content.albumHero.id),
                artworkUrl = content.albumHero.artworkUrl,
            ),
            HeroRecommendation(
                id = content.newSongHero.song.id,
                category = "新歌推荐",
                title = content.newSongHero.song.title,
                subtitle = content.newSongHero.song.artist,
                artworkStyle = DiscoverArtworkStyle.Lotus,
                target = DiscoverTarget.Song(content.newSongHero.song.id),
                artworkUrl = content.newSongHero.song.artworkUrl,
            ),
        ),
        todaySongs = content.todaySongs,
        recommendations = playlists.items,
        newSong = content.newSongHero.song,
    )
}

fun discoverLandingHeroSongQueue(
    state: DiscoverLandingPresentationState,
    target: DiscoverTarget.Song,
): List<Song>? = (state as? DiscoverLandingPresentationState.Content)
    ?.newSong
    ?.takeIf { it.id == target.songId }
    ?.let(::listOf)

fun discoverLandingTodayQueue(
    state: DiscoverLandingPresentationState,
    startIndex: Int,
): Pair<List<Song>, Int>? = (state as? DiscoverLandingPresentationState.Content)
    ?.todaySongs
    ?.takeIf { startIndex in it.indices }
    ?.let { it to startIndex }

@Composable
fun DiscoverScreen(
    modifier: Modifier = Modifier,
    listState: LazyListState = rememberLazyListState(),
    presentationState: DiscoverLandingPresentationState,
    onRetry: () -> Unit = {},
    onHeroClick: (DiscoverTarget) -> Unit = {},
    onRecommendedSongClick: (Int) -> Unit = {},
    onSongActionRequest: (SongActionRequest) -> Unit = {},
    onPlaylistClick: (PlaylistSummary) -> Unit = {},
    onSeeMore: () -> Unit = {},
) {
    Box(modifier = modifier.fillMaxSize()) {
        DiscoverAmbientBackground()

        KcpPage(
            compactHorizontalPadding = CompactPageVisualPolicy.PhoneHorizontalPadding,
        ) {
            val screenWidth = LocalConfiguration.current.screenWidthDp.dp
            val isPhone = screenWidth < 600.dp
            LazyColumn(
                state = listState,
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(
                    top = DiscoverDensity.PageTopPadding,
                    bottom = miniPlayerScrollClearance(
                        if (isPhone) CompactPageVisualPolicy.PhoneBottomContentInset else DiscoverDensity.PageBottomPadding,
                    ),
                ),
            ) {
                item(key = "discover-header") {
                    DiscoverHeader()
                }
                item(key = "discover-header-gap") {
                    Spacer(modifier = Modifier.height(DiscoverDensity.HeaderToHeroGap))
                }
                when (val state = presentationState) {
                    DiscoverLandingPresentationState.Loading -> item(key = "discover-loading") {
                        DiscoverPlaylistRecommendationStatus("正在加载发现内容…")
                    }
                    is DiscoverLandingPresentationState.Empty -> item(key = "discover-empty") {
                        DiscoverPlaylistRecommendationStatus(state.message, "重试", onRetry)
                    }
                    is DiscoverLandingPresentationState.Error -> item(key = "discover-error") {
                        DiscoverPlaylistRecommendationStatus(state.message, "重试", onRetry)
                    }
                    is DiscoverLandingPresentationState.Content -> {
                        item(key = "discover-heroes") {
                            DiscoverHeroLayout(
                                recommendations = state.heroes,
                                onTarget = onHeroClick,
                            )
                        }
                        item(key = "today-gap") {
                            Spacer(modifier = Modifier.height(DiscoverDensity.SectionGap))
                        }
                        item(key = "today-header") {
                            DiscoverSectionHeader(title = "今日推荐")
                        }
                        item(key = "today-content") {
                            Spacer(modifier = Modifier.height(DiscoverDensity.HeadingToContentGap))
                            TodayRecommendations(
                                songs = state.todaySongs,
                                onSongClick = onRecommendedSongClick,
                                onOverflow = onSongActionRequest,
                            )
                        }
                        item(key = "for-you-gap") {
                            Spacer(modifier = Modifier.height(DiscoverDensity.SectionGap))
                        }
                        item(key = "for-you-header") {
                            DiscoverSectionHeader(
                                title = "为你推荐",
                                actionLabel = "查看更多",
                                onAction = onSeeMore,
                            )
                        }
                        item(key = "for-you-content") {
                            Spacer(modifier = Modifier.height(DiscoverDensity.HeadingToContentGap))
                            RecommendationRow(
                                recommendations = landingDiscoverPlaylistRecommendations(state.recommendations),
                                onPlaylistClick = onPlaylistClick,
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun DiscoverAmbientBackground() {
    Canvas(modifier = Modifier.fillMaxSize()) {
        drawCircle(
            color = Color(0xFFB9E8FF).copy(alpha = 0.02f),
            radius = size.minDimension * 0.44f,
            center = Offset(size.width * 0.12f, size.height * 0.28f),
        )
        drawCircle(
            color = Color(0xFFD7D2FF).copy(alpha = 0.02f),
            radius = size.minDimension * 0.38f,
            center = Offset(size.width * 0.88f, size.height * 0.18f),
        )
        drawCircle(
            color = Color.White.copy(alpha = 0.05f),
            radius = size.minDimension * 0.48f,
            center = Offset(size.width * 0.55f, size.height * 0.74f),
        )
    }
}

internal fun discoverGreetingForMinute(minuteOfDay: Int): String = when (minuteOfDay) {
    in 300..539 -> "早上好"
    in 540..689 -> "上午好"
    in 690..809 -> "中午好"
    in 810..1109 -> "下午好"
    else -> "晚上好"
}

private fun currentDiscoverGreeting(): String {
    val now = Calendar.getInstance()
    return discoverGreetingForMinute(now.get(Calendar.HOUR_OF_DAY) * 60 + now.get(Calendar.MINUTE))
}

@Composable
private fun rememberDiscoverGreeting(): String {
    val context = LocalContext.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    var greeting by remember { mutableStateOf(currentDiscoverGreeting()) }
    DisposableEffect(context, lifecycle) {
        var registered = false
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context?, intent: Intent?) {
                greeting = currentDiscoverGreeting()
            }
        }
        fun start() {
            greeting = currentDiscoverGreeting()
            if (!registered) {
                ContextCompat.registerReceiver(
                    context,
                    receiver,
                    IntentFilter().apply {
                        addAction(Intent.ACTION_TIME_TICK)
                        addAction(Intent.ACTION_TIME_CHANGED)
                        addAction(Intent.ACTION_TIMEZONE_CHANGED)
                    },
                    ContextCompat.RECEIVER_NOT_EXPORTED,
                )
                registered = true
            }
        }
        fun stop() {
            if (registered) {
                context.unregisterReceiver(receiver)
                registered = false
            }
        }
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_START, Lifecycle.Event.ON_RESUME -> start()
                Lifecycle.Event.ON_STOP -> stop()
                else -> Unit
            }
        }
        lifecycle.addObserver(observer)
        if (lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) start()
        onDispose {
            lifecycle.removeObserver(observer)
            stop()
        }
    }
    return greeting
}

@Composable
private fun DiscoverHeader() {
    val greeting = rememberDiscoverGreeting()
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(
                text = greeting,
                style = MaterialTheme.typography.headlineMedium,
                fontSize = 26.sp,
                lineHeight = 32.sp,
                color = Color(0xFF111827),
                fontWeight = FontWeight.Bold,
            )
            Text(
                text = "今天想听点什么？",
                style = MaterialTheme.typography.titleMedium,
                fontSize = 13.sp,
                lineHeight = 17.sp,
                color = Color(0xFF64748B),
                fontWeight = FontWeight.Normal,
            )
        }
    }
}

@Composable
private fun DiscoverHeroLayout(
    recommendations: List<HeroRecommendation>,
    onTarget: (DiscoverTarget) -> Unit,
) {
    if (recommendations.isEmpty()) return

    BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
        when {
            maxWidth >= HeroExpandedBreakpoint && recommendations.size >= 3 -> {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(DiscoverDensity.ExpandedHeroHeight),
                    horizontalArrangement = Arrangement.spacedBy(16.dp),
                ) {
                    DiscoverHeroCard(
                        recommendation = recommendations[0],
                        dominant = true,
                        onTarget = onTarget,
                        modifier = Modifier.weight(2.07f).fillMaxHeight(),
                    )
                    DiscoverHeroCard(
                        recommendation = recommendations[1],
                        dominant = false,
                        onTarget = onTarget,
                        modifier = Modifier.weight(1f).fillMaxHeight(),
                    )
                    DiscoverHeroCard(
                        recommendation = recommendations[2],
                        dominant = false,
                        onTarget = onTarget,
                        modifier = Modifier.weight(1f).fillMaxHeight(),
                    )
                }
            }

            maxWidth >= HeroMediumBreakpoint && recommendations.size >= 3 -> {
                Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
                    DiscoverHeroCard(
                        recommendation = recommendations[0],
                        dominant = true,
                        onTarget = onTarget,
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(DiscoverDensity.MediumDominantHeroHeight),
                    )
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(DiscoverDensity.MediumSecondaryHeroHeight),
                        horizontalArrangement = Arrangement.spacedBy(14.dp),
                    ) {
                        recommendations.drop(1).take(2).forEach { recommendation ->
                            DiscoverHeroCard(
                                recommendation = recommendation,
                                dominant = false,
                                onTarget = onTarget,
                                modifier = Modifier.weight(1f).fillMaxHeight(),
                            )
                        }
                    }
                }
            }

            else -> {
                // Phone: finite, full-width, one-card-per-gesture pages. The real
                // recommendation identities stay attached to each page on updates.
                val pagerState = rememberPagerState(pageCount = { recommendations.size })
                HorizontalPager(
                    state = pagerState,
                    key = { page ->
                        val recommendation = recommendations[page]
                        recommendation.category + ":" + recommendation.id
                    },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(154.dp)
                        .testTag("discover-hero-pager")
                        .semantics {
                            stateDescription = "第" + (pagerState.currentPage + 1) + "页，共" + recommendations.size + "页"
                        },
                ) { page ->
                    DiscoverHeroCard(
                        recommendation = recommendations[page],
                        dominant = true,
                        onTarget = onTarget,
                        itemCount = recommendations.size,
                        currentIndex = pagerState.currentPage,
                        modifier = Modifier.fillMaxSize(),
                    )
                }
            }
        }
    }
}

@Composable
private fun DiscoverHeroCard(
    recommendation: HeroRecommendation,
    dominant: Boolean,
    onTarget: (DiscoverTarget) -> Unit,
    modifier: Modifier = Modifier,
    itemCount: Int = 1,
    currentIndex: Int = 0,
) {
    val palette = artworkPalette(recommendation.artworkStyle)
    val shape = RoundedCornerShape(18.dp)
    val actionContentDescription = heroActionContentDescription(
        target = recommendation.target,
        title = recommendation.title,
    )
    val actionModifier = if (actionContentDescription != null) {
        Modifier
            .clickable(role = Role.Button) { onTarget(recommendation.target) }
            .semantics {
                role = Role.Button
                contentDescription = actionContentDescription
            }
    } else {
        Modifier
    }

    Box(
        modifier = modifier
            .shadow(
                elevation = 6.dp,
                shape = shape,
                ambientColor = Color(0x100A142E),
                spotColor = Color(0x1A00A8FF),
            )
            .clip(shape)
            .border(0.8.dp, Color(0x3300A8FF), shape)
            .background(Brush.linearGradient(palette.gradient))
            .then(actionModifier),
    ) {
        Image(
            painter = painterResource(
                when (recommendation.category) {
                    "歌单推荐" -> R.drawable.discover_hero_coast
                    "专辑推荐" -> R.drawable.discover_hero_album
                    else -> R.drawable.discover_hero_newsong
                },
            ),
            contentDescription = null,
            modifier = Modifier.fillMaxSize(),
            contentScale = ContentScale.Crop,
        )
        // The real Provider cover wins over editorial fallback artwork.
        recommendation.artworkUrl?.let { artworkUrl ->
            AsyncImage(
                model = artworkUrl,
                contentDescription = null,
                modifier = Modifier.fillMaxSize(),
                contentScale = ContentScale.Crop,
            )
        }
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(
                    Brush.verticalGradient(
                        colors = listOf(
                            Color(0x1A0D0D1A),
                            Color(0x661A1F40),
                            Color(0xD90F1A33),
                        ),
                    ),
                ),
        )
        Text(
            text = recommendation.category,
            modifier = Modifier
                .padding(start = 14.dp, top = 12.dp)
                .clip(RoundedCornerShape(999.dp))
                .background(Color.White.copy(alpha = 0.25f))
                .padding(horizontal = 9.dp, vertical = 3.dp),
            style = MaterialTheme.typography.labelLarge,
            fontSize = 11.sp,
            lineHeight = 14.sp,
            color = Color.White,
            fontWeight = FontWeight.Medium,
        )
        Column(
            modifier = Modifier
                .align(Alignment.BottomStart)
                .padding(
                    start = 14.dp,
                    end = 56.dp,
                    bottom = 12.dp,
                ),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Text(
                text = recommendation.title,
                style = if (dominant) {
                    MaterialTheme.typography.headlineMedium
                } else {
                    MaterialTheme.typography.titleLarge
                },
                fontSize = if (dominant) 17.sp else 15.sp,
                lineHeight = if (dominant) 21.sp else 19.sp,
                color = Color.White,
                fontWeight = FontWeight.Bold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = recommendation.subtitle,
                style = MaterialTheme.typography.bodyMedium,
                fontSize = 11.sp,
                lineHeight = 15.sp,
                color = Color.White.copy(alpha = 0.85f),
                fontWeight = FontWeight.Normal,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (itemCount > 1) {
                Spacer(modifier = Modifier.height(2.dp))
                Row(
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    repeat(itemCount) { dotIdx ->
                        Box(
                            modifier = Modifier
                                .width(if (dotIdx == currentIndex) 14.dp else 4.dp)
                                .height(3.dp)
                                .clip(RoundedCornerShape(1.5.dp))
                                .background(if (dotIdx == currentIndex) Color.White else Color.White.copy(alpha = 0.45f)),
                        )
                    }
                }
            }
        }
        Box(
            modifier = Modifier
                .align(Alignment.BottomEnd)
                .padding(end = 14.dp, bottom = 12.dp)
                .size(36.dp)
                .shadow(4.dp, CircleShape, spotColor = Color(0x330D1A33))
                .clip(CircleShape)
                .background(Color.White.copy(alpha = 0.95f)),
            contentAlignment = Alignment.Center,
        ) {
            KcpIcon(
                graphic = KcpIconGraphic.Play,
                tint = Color(0xFF0F172A),
                modifier = Modifier.size(16.dp),
            )
        }
    }
}

internal fun heroActionContentDescription(
    target: DiscoverTarget,
    title: String,
): String? = when (target) {
    is DiscoverTarget.Song -> "播放$title"
    is DiscoverTarget.Playlist -> "打开歌单$title"
    is DiscoverTarget.Album -> "打开专辑$title"
    DiscoverTarget.PlaylistRecommendations -> DiscoverEditorialContent.PLAYLIST_HERO_ACTION
    DiscoverTarget.AlbumRecommendations -> "打开专辑推荐"
    DiscoverTarget.NewSongRecommendations -> "打开新歌推荐"
    DiscoverTarget.None -> null
}

@Composable
private fun DiscoverSectionHeader(
    title: String,
    actionLabel: String? = null,
    onAction: () -> Unit = {},
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = title,
            modifier = Modifier.weight(1f),
            style = MaterialTheme.typography.titleLarge,
            fontSize = 16.sp,
            lineHeight = 20.sp,
            color = Color(0xFF111827),
            fontWeight = FontWeight.Bold,
        )
        if (actionLabel != null) {
            Row(
                modifier = Modifier
                    .height(KcpDimensions.minimumTouchTarget)
                    .clip(RoundedCornerShape(KcpRadii.md))
                    .clickable(role = Role.Button, onClick = onAction)
                    .semantics {
                        role = Role.Button
                        contentDescription = actionLabel
                    }
                    .padding(horizontal = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Text(
                    text = actionLabel,
                    style = MaterialTheme.typography.bodyMedium,
                    fontSize = 12.sp,
                    lineHeight = 16.sp,
                    color = Color(0xFF64748B),
                )
                KcpIcon(
                    graphic = KcpIconGraphic.ChevronRight,
                    tint = Color(0xFF64748B),
                    modifier = Modifier.size(14.dp),
                )
            }
        }
    }
}

@Composable
internal fun TodayRecommendations(
    songs: List<Song>,
    onSongClick: (Int) -> Unit,
    onOverflow: (SongActionRequest) -> Unit,
) {
    if (songs.isEmpty()) return

    BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
        // Dynamic songs preserving Provider click-queue indices across balanced columns.
        val indexedSongs = songs.withIndex().toList()
        if (maxWidth >= SongGridBreakpoint) {
            val splitIndex = (indexedSongs.size + 1) / 2
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                listOf(indexedSongs.take(splitIndex), indexedSongs.drop(splitIndex)).forEach { columnSongs ->
                    ComposePolishSurface(
                        role = ComposePolishRole.TodayRecommendations,
                        modifier = Modifier.weight(1f),
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 12.dp, vertical = 8.dp),
                            verticalArrangement = Arrangement.spacedBy(DiscoverDensity.SongRowGap),
                        ) {
                            columnSongs.forEach { indexedSong ->
                                RecommendedSongRow(
                                    song = indexedSong.value,
                                    onClick = { onSongClick(indexedSong.index) },
                                    onOverflow = onOverflow,
                                    onMv = null,
                                )
                            }
                        }
                    }
                }
            }
        } else {
            ComposePolishSurface(
                role = ComposePolishRole.TodayRecommendations,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(DiscoverDensity.SongRowGap),
                ) {
                    indexedSongs.forEach { indexedSong ->
                        RecommendedSongRow(
                            song = indexedSong.value,
                            onClick = { onSongClick(indexedSong.index) },
                            onOverflow = onOverflow,
                            onMv = null,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun RecommendedSongRow(
    song: Song,
    onClick: () -> Unit,
    onOverflow: (SongActionRequest) -> Unit,
    onMv: (() -> Unit)?,
    modifier: Modifier = Modifier,
) {
    var overflowAnchor by remember { mutableStateOf<SongOverflowAnchor?>(null) }
    Box(
        modifier = modifier
            .fillMaxWidth()
            // A fixed 48.dp row cuts off the second text line at Pad font_scale=1.6.
            // Keep the normal compact minimum while allowing the title/artist to grow.
            .heightIn(min = DiscoverDensity.SongRowHeight)
            .clip(RoundedCornerShape(8.dp))
            .clickable(role = Role.Button, onClick = onClick)
            .semantics {
                role = Role.Button
                contentDescription = "播放${song.title}，${song.artist}"
            },
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = DiscoverDensity.SongVisualHeight)
                .align(Alignment.Center)
                .padding(
                    start = 4.dp,
                    end = if (onMv == null) 48.dp else 88.dp,
                    top = 4.dp,
                    bottom = 4.dp,
                ),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            SongArtwork(song = song)
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                Text(
                    text = song.title,
                    style = MaterialTheme.typography.bodyMedium,
                    fontSize = 13.sp,
                    lineHeight = 17.sp,
                    color = Color(0xFF111827),
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = song.artist,
                    style = MaterialTheme.typography.labelSmall,
                    fontSize = 11.sp,
                    lineHeight = 14.sp,
                    color = Color(0xFF64748B),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Text(
                text = formatDuration(song.durationMs),
                style = MaterialTheme.typography.bodyMedium,
                fontSize = 11.sp,
                lineHeight = 14.sp,
                color = Color(0xFF64748B),
            )
        }
        Row(
            modifier = Modifier
                .align(Alignment.CenterEnd)
                .height(KcpDimensions.minimumTouchTarget),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            onMv?.let { callback ->
                Box(
                    modifier = Modifier
                        .size(KcpDimensions.minimumTouchTarget)
                        .clickable(role = Role.Button, onClick = callback)
                        .semantics { contentDescription = "播放${song.title}的MV" },
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = "MV",
                        color = KcpTheme.colors.accent,
                        style = MaterialTheme.typography.labelMedium,
                    )
                }
            }
            Box(
                modifier = Modifier
                    .size(KcpDimensions.minimumTouchTarget)
                    .clip(CircleShape)
                    .onGloballyPositioned { coordinates ->
                        val bounds = coordinates.boundsInWindow()
                        overflowAnchor = SongOverflowAnchor(
                            bounds.left.roundToInt(),
                            bounds.top.roundToInt(),
                            bounds.right.roundToInt(),
                            bounds.bottom.roundToInt(),
                        )
                    }
                    .clickable(role = Role.Button) {
                        onOverflow(
                            remoteSongActionRequest(
                                song = song,
                                context = SongActionContext.RemoteCatalog,
                                anchor = overflowAnchor,
                            ),
                        )
                    }
                    .semantics {
                        role = Role.Button
                        contentDescription = "${song.title}的更多操作"
                    },
                contentAlignment = Alignment.Center,
            ) {
                KcpIcon(
                    graphic = KcpIconGraphic.More,
                    tint = Color(0xFF94A3B8),
                    modifier = Modifier.size(18.dp),
                )
            }
        }
    }
}

@Composable
private fun SongArtwork(song: Song) {
    val palette = songArtworkPalettes[(song.id.hashCode() and Int.MAX_VALUE) % songArtworkPalettes.size]
    Box(
        modifier = Modifier
            .size(DiscoverDensity.SongArtworkSize)
            .clip(RoundedCornerShape(8.dp))
            .background(Brush.linearGradient(palette)),
    ) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            drawCircle(
                color = Color.White.copy(alpha = 0.24f),
                radius = size.minDimension * 0.34f,
                center = Offset(size.width * 0.72f, size.height * 0.25f),
            )
            drawPath(
                path = Path().apply {
                    moveTo(0f, size.height * 0.76f)
                    lineTo(size.width * 0.34f, size.height * 0.48f)
                    lineTo(size.width * 0.58f, size.height * 0.70f)
                    lineTo(size.width, size.height * 0.39f)
                    lineTo(size.width, size.height)
                    lineTo(0f, size.height)
                    close()
                },
                color = Color(0xFF20304C).copy(alpha = 0.28f),
            )
        }
        song.artworkUrl?.let { artworkUrl ->
            AsyncImage(
                model = artworkUrl,
                contentDescription = null,
                modifier = Modifier.fillMaxSize(),
                contentScale = ContentScale.Crop,
            )
        }
    }
}

@Composable
private fun LocalRecommendationRow(
    recommendations: List<DiscoverRecommendation>,
    onPlaylistClick: (PlaylistSummary) -> Unit,
) {
    BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
        val visibleCardCount = when {
            maxWidth >= RecommendationSixColumnBreakpoint -> 6
            maxWidth >= RecommendationFiveColumnBreakpoint -> 5
            maxWidth >= RecommendationFourColumnBreakpoint -> 4
            else -> 2
        }
        val gap = DiscoverDensity.RecommendationGap
        val cardWidth = (maxWidth - gap * (visibleCardCount - 1)) / visibleCardCount
        LazyRow(
            modifier = Modifier
                .fillMaxWidth()
                .height(DiscoverDensity.RecommendationRowHeight),
            horizontalArrangement = Arrangement.spacedBy(gap),
        ) {
            items(items = recommendations, key = DiscoverRecommendation::id) { recommendation ->
                LocalRecommendationCard(
                    recommendation = recommendation,
                    onClick = { onPlaylistClick(recommendation.playlist) },
                    modifier = Modifier
                        .width(cardWidth)
                        .fillMaxHeight(),
                )
            }
        }
    }
}

@Composable
private fun LocalRecommendationCard(
    recommendation: DiscoverRecommendation,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val palette = artworkPalette(recommendation.artworkStyle)
    Box(
        modifier = modifier
            .clip(RoundedCornerShape(KcpRadii.md))
            .background(Brush.linearGradient(palette.gradient))
            .clickable(role = Role.Button, onClick = onClick)
            .semantics {
                role = Role.Button
                contentDescription = "打开歌单${recommendation.title}"
            },
    ) {
        AtmosphericArtwork(
            style = recommendation.artworkStyle,
            palette = palette,
            modifier = Modifier.fillMaxSize(),
        )
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(
                    Brush.verticalGradient(
                        listOf(
                            Color(0xFF0B1425).copy(alpha = 0.05f),
                            Color(0xFF0B1425).copy(alpha = 0.58f),
                        ),
                    ),
                ),
        )
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(DiscoverDensity.RecommendationContentPadding),
        ) {
            Text(
                text = recommendation.title,
                style = MaterialTheme.typography.bodyLarge,
                color = Color.White,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = recommendation.subtitle,
                style = MaterialTheme.typography.bodyMedium,
                color = Color.White.copy(alpha = 0.78f),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Spacer(modifier = Modifier.weight(1f))
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(KcpSpacing.xxs),
            ) {
                KcpIcon(
                    graphic = KcpIconGraphic.Play,
                    tint = Color.White.copy(alpha = 0.9f),
                    modifier = Modifier.size(14.dp),
                )
                Text(
                    text = recommendation.playCountLabel,
                    style = MaterialTheme.typography.bodyMedium,
                    color = Color.White.copy(alpha = 0.86f),
                )
            }
        }
    }
}

@Composable
private fun RecommendationRow(
    recommendations: List<DiscoverPlaylistRecommendation>,
    onPlaylistClick: (PlaylistSummary) -> Unit,
) {
    BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
        val isPhone = maxWidth < 600.dp
        if (isPhone) {
            // PHONE_B: 2-column grid layout matching Figma 1210:6529
            val chunkedRecommendations = recommendations.take(4).chunked(2)
            Column(verticalArrangement = Arrangement.spacedBy(11.dp)) {
                chunkedRecommendations.forEach { rowItems ->
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(11.dp),
                    ) {
                        rowItems.forEach { recommendation ->
                            RecommendationCard(
                                recommendation = recommendation,
                                onClick = { onPlaylistClick(recommendation.playlist) },
                                modifier = Modifier
                                    .weight(1f)
                                    .height(110.dp),
                            )
                        }
                        repeat(2 - rowItems.size) {
                            Spacer(modifier = Modifier.weight(1f))
                        }
                    }
                }
            }
        } else {
            val visibleCardCount = when {
                maxWidth >= RecommendationSixColumnBreakpoint -> 6
                maxWidth >= RecommendationFiveColumnBreakpoint -> 5
                maxWidth >= RecommendationFourColumnBreakpoint -> 4
                else -> 2
            }
            val gap = DiscoverDensity.RecommendationGap
            val cardWidth = (maxWidth - gap * (visibleCardCount - 1)) / visibleCardCount

            LazyRow(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(DiscoverDensity.RecommendationRowHeight),
                horizontalArrangement = Arrangement.spacedBy(gap),
            ) {
                items(
                    items = recommendations,
                    key = DiscoverPlaylistRecommendation::id,
                ) { recommendation ->
                    RecommendationCard(
                        recommendation = recommendation,
                        onClick = { onPlaylistClick(recommendation.playlist) },
                        modifier = Modifier
                            .width(cardWidth)
                            .fillMaxHeight(),
                    )
                }
            }
        }
    }
}

@Composable
private fun RecommendationCard(
    recommendation: DiscoverPlaylistRecommendation,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val artworkStyle = DiscoverArtworkStyle.entries[
        (recommendation.id.hashCode() and Int.MAX_VALUE) % DiscoverArtworkStyle.entries.size
    ]
    val palette = artworkPalette(artworkStyle)
    val shape = RoundedCornerShape(16.dp)
    Box(
        modifier = modifier
            .shadow(
                elevation = 4.dp,
                shape = shape,
                ambientColor = Color(0x0A0A142E),
                spotColor = Color(0x1400A8FF),
            )
            .clip(shape)
            .border(0.8.dp, Color(0x3300A8FF), shape)
            .background(Brush.linearGradient(palette.gradient))
            .clickable(role = Role.Button, onClick = onClick)
            .semantics {
                role = Role.Button
                contentDescription = "打开歌单${recommendation.title}"
            },
    ) {
        Image(
            painter = painterResource(
                when ((recommendation.id.hashCode() and Int.MAX_VALUE) % 6) {
                    0 -> R.drawable.discover_card_healing
                    1 -> R.drawable.discover_card_folk
                    2 -> R.drawable.discover_card_citypop
                    3 -> R.drawable.discover_card_night
                    4 -> R.drawable.discover_card_romance
                    else -> R.drawable.discover_card_classical
                },
            ),
            contentDescription = null,
            modifier = Modifier.fillMaxSize(),
            contentScale = ContentScale.Crop,
        )
        // Provider artwork replaces the decorative Figma fallback when available.
        recommendation.artworkUrl?.let { artworkUrl ->
            AsyncImage(
                model = artworkUrl,
                contentDescription = recommendation.title,
                modifier = Modifier.fillMaxSize(),
                contentScale = ContentScale.Crop,
            )
        }
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(
                    Brush.verticalGradient(
                        listOf(
                            Color(0x660D141F),
                            Color(0x260D141F),
                            Color(0xBF050A14),
                        ),
                    ),
                ),
        )
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(DiscoverDensity.RecommendationContentPadding),
        ) {
            Text(
                text = recommendation.title,
                style = MaterialTheme.typography.bodyLarge,
                fontSize = 13.sp,
                lineHeight = 17.sp,
                color = Color.White,
                fontWeight = FontWeight.Bold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Spacer(modifier = Modifier.height(2.dp))
            Text(
                text = recommendation.subtitle,
                style = MaterialTheme.typography.bodyMedium,
                fontSize = 11.sp,
                lineHeight = 14.sp,
                color = Color.White.copy(alpha = 0.85f),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Spacer(modifier = Modifier.weight(1f))
            recommendation.playCountLabel?.let { playCountLabel ->
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    KcpIcon(
                        graphic = KcpIconGraphic.Play,
                        tint = Color.White.copy(alpha = 0.90f),
                        modifier = Modifier.size(12.dp),
                    )
                    Text(
                        text = playCountLabel,
                        style = MaterialTheme.typography.bodyMedium,
                        fontSize = 11.sp,
                        lineHeight = 14.sp,
                        color = Color.White.copy(alpha = 0.90f),
                    )
                }
            }
        }
    }
}

@Composable
private fun DiscoverPlaylistRecommendationStatus(
    message: String,
    actionLabel: String? = null,
    onAction: () -> Unit = {},
) {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(DiscoverDensity.RecommendationRowHeight),
        contentAlignment = Alignment.Center,
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text(
                text = message,
                style = MaterialTheme.typography.bodyMedium,
                color = KcpTheme.colors.textSecondary,
            )
            actionLabel?.let { label ->
                TextButton(onClick = onAction) { Text(label) }
            }
        }
    }
}

@Composable
private fun AtmosphericArtwork(
    style: DiscoverArtworkStyle,
    palette: ArtworkPalette,
    modifier: Modifier = Modifier,
) {
    Canvas(modifier = modifier) {
        val styleIndex = style.ordinal
        drawCircle(
            color = palette.glow.copy(alpha = 0.34f),
            radius = size.minDimension * (0.36f + (styleIndex % 3) * 0.06f),
            center = Offset(
                x = size.width * (0.70f + (styleIndex % 2) * 0.08f),
                y = size.height * (0.22f + (styleIndex % 4) * 0.08f),
            ),
        )
        drawCircle(
            color = Color.White.copy(alpha = 0.12f),
            radius = size.minDimension * 0.24f,
            center = Offset(size.width * 0.22f, size.height * 0.18f),
        )
        drawPath(
            path = Path().apply {
                moveTo(0f, size.height * 0.72f)
                cubicTo(
                    size.width * 0.24f,
                    size.height * (0.48f + styleIndex * 0.01f),
                    size.width * 0.48f,
                    size.height * 0.90f,
                    size.width * 0.70f,
                    size.height * 0.60f,
                )
                cubicTo(
                    size.width * 0.82f,
                    size.height * 0.46f,
                    size.width * 0.92f,
                    size.height * 0.72f,
                    size.width,
                    size.height * 0.54f,
                )
                lineTo(size.width, size.height)
                lineTo(0f, size.height)
                close()
            },
            color = palette.shadow.copy(alpha = 0.34f),
        )
    }
}

private data class ArtworkPalette(
    val gradient: List<Color>,
    val glow: Color,
    val shadow: Color,
)

private fun artworkPalette(style: DiscoverArtworkStyle): ArtworkPalette = when (style) {
    DiscoverArtworkStyle.Coast -> ArtworkPalette(
        gradient = listOf(Color(0xFF8DAAE7), Color(0xFFC9BAEB), Color(0xFFF4C7D1)),
        glow = Color(0xFFFFE7CF),
        shadow = Color(0xFF405E9B),
    )
    DiscoverArtworkStyle.BlueHour -> ArtworkPalette(
        gradient = listOf(Color(0xFF6F9DCD), Color(0xFF93B8D8), Color(0xFFC3D7E8)),
        glow = Color(0xFFD9EDFF),
        shadow = Color(0xFF294D7B),
    )
    DiscoverArtworkStyle.Lotus -> ArtworkPalette(
        gradient = listOf(Color(0xFFF09AA6), Color(0xFFF6B9B4), Color(0xFFF6DDCC)),
        glow = Color(0xFFFFEFE6),
        shadow = Color(0xFFB7546E),
    )
    DiscoverArtworkStyle.Greenhouse -> ArtworkPalette(
        gradient = listOf(Color(0xFF547B74), Color(0xFF91AA82), Color(0xFFD8C77D)),
        glow = Color(0xFFFFE8A7),
        shadow = Color(0xFF294C48),
    )
    DiscoverArtworkStyle.Lounge -> ArtworkPalette(
        gradient = listOf(Color(0xFF2D3844), Color(0xFF68493F), Color(0xFFC48258)),
        glow = Color(0xFFFFC681),
        shadow = Color(0xFF182C36),
    )
    DiscoverArtworkStyle.City -> ArtworkPalette(
        gradient = listOf(Color(0xFF453C68), Color(0xFF9A5373), Color(0xFFF28A63)),
        glow = Color(0xFFFFA97C),
        shadow = Color(0xFF262A57),
    )
    DiscoverArtworkStyle.Midnight -> ArtworkPalette(
        gradient = listOf(Color(0xFF18375A), Color(0xFF315B83), Color(0xFF8398B8)),
        glow = Color(0xFFA8D5FF),
        shadow = Color(0xFF112342),
    )
    DiscoverArtworkStyle.Lavender -> ArtworkPalette(
        gradient = listOf(Color(0xFF927EA7), Color(0xFFD49AB6), Color(0xFF8A9EC9)),
        glow = Color(0xFFFFDBF4),
        shadow = Color(0xFF4F4D7C),
    )
    DiscoverArtworkStyle.Mist -> ArtworkPalette(
        gradient = listOf(Color(0xFF8A9A91), Color(0xFFBBC1AD), Color(0xFFD8C8AA)),
        glow = Color(0xFFF2E4C8),
        shadow = Color(0xFF4D655E),
    )
}

private val songArtworkPalettes = listOf(
    listOf(Color(0xFF79A6D2), Color(0xFFD0E3F4)),
    listOf(Color(0xFFE49BA8), Color(0xFFF3CCB9)),
    listOf(Color(0xFF748F9F), Color(0xFFCAD7D6)),
    listOf(Color(0xFFD3A758), Color(0xFFE5D4A5)),
    listOf(Color(0xFF8D82B6), Color(0xFFD3CDEA)),
    listOf(Color(0xFF6B9A8B), Color(0xFFBFD1B4)),
)

private fun formatDuration(durationMs: Long?): String {
    val totalSeconds = (durationMs ?: 0L).coerceAtLeast(0L) / 1_000L
    return "%02d:%02d".format(totalSeconds / 60L, totalSeconds % 60L)
}
