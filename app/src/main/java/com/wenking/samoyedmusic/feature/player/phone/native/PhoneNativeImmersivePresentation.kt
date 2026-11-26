package com.wenking.samoyedmusic.feature.player.phone.nativeui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.wenking.samoyedmusic.core.design.GlassLevel
import com.wenking.samoyedmusic.core.design.KcpGlassSurface
import com.wenking.samoyedmusic.core.design.KcpRadii
import com.wenking.samoyedmusic.core.design.KcpTheme
import com.wenking.samoyedmusic.core.model.ArtistRef
import com.wenking.samoyedmusic.core.model.Song
import com.wenking.samoyedmusic.feature.account.write.AccountFavoriteMembership
import com.wenking.samoyedmusic.feature.player.AnchoredLyricRow
import com.wenking.samoyedmusic.feature.player.LyricsBrowseSession
import com.wenking.samoyedmusic.feature.player.LyricsContent
import com.wenking.samoyedmusic.feature.player.LyricsDisplayCapabilities
import com.wenking.samoyedmusic.feature.player.LyricsDisplayMode
import com.wenking.samoyedmusic.feature.player.PlayerLyricsLoadState
import com.wenking.samoyedmusic.feature.player.StableKaraokeText
import com.wenking.samoyedmusic.feature.player.TimedLyricLine
import com.wenking.samoyedmusic.feature.player.broadPlayerDismissGesture
import com.wenking.samoyedmusic.feature.player.focusedLyricIndex
import com.wenking.samoyedmusic.feature.player.followLyricLine
import com.wenking.samoyedmusic.feature.player.presentationMessage
import com.wenking.samoyedmusic.feature.player.rememberKaraokeFramePosition
import com.wenking.samoyedmusic.feature.player.withPageLyricsTypography
import com.wenking.samoyedmusic.feature.settings.PageLyricsTypographyPreference
import com.wenking.samoyedmusic.feature.songaction.SongOverflowAnchor
import com.wenking.samoyedmusic.playback.PlayerUiState
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlin.math.abs

private const val PHONE_LYRICS_BROWSE_INACTIVITY_TIMEOUT_MS = 6_000L

/**
 * Stage B — PHONE-F: Native Portrait Immersive Lyrics Presentation.
 * Authoritative Figma Frame: 1259:6217 (393x852).
 *
 * Implements:
 * 1. Clean header: 40dp circular Back button, centered Title & Artist, 40dp circular More button.
 * 2. Full-bleed interactive lyrics viewport:
 *    - Follows active lyric line smoothly.
 *    - Manual scrolling pauses auto-tracking and enters Browse mode.
 *    - Candidate line reveals overlay timestamp on left, hairline, and ▶ play button on right.
 *    - Clicking ▶ triggers onLyricPlay(candidate.startPositionMs) with guaranteed playback resume.
 *    - "返回实时歌词" floating glass pill returns to realtime tracking without seeking.
 *    - 6-second inactivity timeout returns to realtime.
 * 3. Right-aligned floating action stack:
 *    - Mutually exclusive "音" / "译" capsule (visible only when capabilities present).
 *    - 36dp circular Favorite button.
 * 4. High-fidelity bottom controls:
 *    - 24dp Progress bar with glowing thumb and timestamps.
 *    - Main transport row (50dp Previous, 72dp glowing Play/Pause, 50dp Next).
 *    - Bottom actions row (Repeat mode, Comments affordance pill, Queue button).
 */
@Composable
fun PhoneNativeImmersivePresentation(
    playerState: PlayerUiState,
    lyricsState: PlayerLyricsLoadState,
    lyricsDisplayCapabilities: LyricsDisplayCapabilities,
    lyricsDisplayMode: LyricsDisplayMode,
    onToggleLyricsDisplayMode: (LyricsDisplayMode) -> Unit,
    favoriteMembership: (Song) -> AccountFavoriteMembership,
    isFavoriteActionEnabled: (Song) -> Boolean,
    onFavorite: (Song) -> Unit,
    lyricTypography: PageLyricsTypographyPreference,
    onBack: () -> Unit,
    onDismissPlayer: () -> Unit,
    onMore: (SongOverflowAnchor) -> Unit,
    onArtistClick: (ArtistRef) -> Unit,
    commentsEnabled: Boolean,
    onComments: () -> Unit,
    onPlayPause: () -> Unit,
    onPrevious: () -> Unit,
    onNext: () -> Unit,
    onRepeat: () -> Unit,
    onSeek: (Long) -> Unit,
    onQueue: () -> Unit,
    modifier: Modifier = Modifier,
    onLyricPlay: (Long) -> Unit = onSeek,
) {
    val song = playerState.currentPresentation
    val canonicalSong = playerState.currentSong

    PhoneNativeBackground(
        modifier = modifier
            .fillMaxSize()
            .broadPlayerDismissGesture(onDismissPlayer),
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .safeDrawingPadding()
                .padding(vertical = 8.dp),
        ) {
            // 2. Top Header Bar (Figma 1259:6219 - 1259:6225)
            PhoneNativeTopBar(
                song = song,
                onBack = onBack,
                onMore = onMore,
                onArtistClick = onArtistClick,
                useDismissIcon = false,
            )

            Spacer(modifier = Modifier.height(4.dp))

            // 3. Central Lyrics Viewport with Floating Controls (Figma 1259:6303, 1259:6256)
            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth(),
            ) {
                // Interactive Lyrics Viewport (alpha-masked at top/bottom edges)
                PhoneImmersiveLyricsBody(
                    lyricsState = lyricsState,
                    playbackPositionMs = playerState.currentPositionMs,
                    playbackIsPlaying = playerState.isPlaying,
                    lyricsDisplayCapabilities = lyricsDisplayCapabilities,
                    lyricsDisplayMode = lyricsDisplayMode,
                    lyricTypography = lyricTypography,
                    onLyricPlay = onLyricPlay,
                    modifier = Modifier.fillMaxSize(),
                )

                // Floating Action Stack (Right side: 音/译 Capsule + Favorite Button)
                Column(
                    modifier = Modifier
                        .align(Alignment.BottomEnd)
                        .padding(end = 20.dp, bottom = 12.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    PhoneNativeLyricsControlCapsule(
                        capabilities = lyricsDisplayCapabilities,
                        currentMode = lyricsDisplayMode,
                        onToggle = onToggleLyricsDisplayMode,
                    )

                    PhoneNativeFavoriteButton(
                        favoriteMembership = canonicalSong?.let(favoriteMembership) ?: AccountFavoriteMembership.Unknown,
                        enabled = canonicalSong?.let(isFavoriteActionEnabled) == true,
                        onFavorite = { canonicalSong?.let(onFavorite) },
                    )
                }
            }

            Spacer(modifier = Modifier.height(8.dp))

            // 4. Progress Row (Figma 1259:6226)
            PhoneNativeProgressBar(
                state = playerState,
                onSeek = onSeek,
                stackedTimeLabels = true,
                modifier = Modifier.fillMaxWidth(),
            )

            Spacer(modifier = Modifier.height(10.dp))

            // 5. Main Transport Row (Figma 1259:6232)
            PhoneNativeTransportControls(
                state = playerState,
                onPrevious = onPrevious,
                onPlayPause = onPlayPause,
                onNext = onNext,
                modifier = Modifier.fillMaxWidth(),
            )

            Spacer(modifier = Modifier.height(12.dp))

            // 6. Bottom Actions Row (Figma 1259:6240)
            PhoneNativeBottomActions(
                state = playerState,
                commentsEnabled = commentsEnabled,
                onRepeat = onRepeat,
                onComments = onComments,
                onQueue = onQueue,
                modifier = Modifier.fillMaxWidth(),
            )

            Spacer(modifier = Modifier.height(4.dp))
        }
    }
}

/**
 * Interactive Phone Lyrics Body: Handles Timed, PlainText, and Empty states.
 */
@Composable
private fun PhoneImmersiveLyricsBody(
    lyricsState: PlayerLyricsLoadState,
    playbackPositionMs: Long,
    playbackIsPlaying: Boolean,
    lyricsDisplayCapabilities: LyricsDisplayCapabilities,
    lyricsDisplayMode: LyricsDisplayMode,
    lyricTypography: PageLyricsTypographyPreference,
    onLyricPlay: (Long) -> Unit,
    modifier: Modifier = Modifier,
) {
    val content = (lyricsState as? PlayerLyricsLoadState.Content)?.lyrics
    when (content) {
        is LyricsContent.Timed -> {
            PhoneTimedLyricsViewport(
                lyrics = content,
                playbackPositionMs = playbackPositionMs,
                playbackIsPlaying = playbackIsPlaying,
                lyricsDisplayCapabilities = lyricsDisplayCapabilities,
                lyricsDisplayMode = lyricsDisplayMode,
                lyricTypography = lyricTypography,
                onLyricPlay = onLyricPlay,
                modifier = modifier,
            )
        }
        is LyricsContent.PlainText -> {
            LazyColumn(
                modifier = modifier
                    .fillMaxSize()
                    .verticalEdgeFadeMask(),
                contentPadding = PaddingValues(horizontal = 24.dp, vertical = 56.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                itemsIndexed(content.lines) { _, line ->
                    Text(
                        text = line,
                        style = KcpTheme.lyricTypography.surroundingLine
                            .copy(fontSize = 15.sp, lineHeight = 22.sp)
                            .withPageLyricsTypography(lyricTypography),
                        color = PhoneNativeTokens.TextSecondary,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            }
        }
        else -> {
            val message = lyricsState.presentationMessage() ?: "暂无歌词"
            Box(modifier = modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Text(
                    text = message,
                    style = MaterialTheme.typography.bodyLarge,
                    color = PhoneNativeTokens.TextInactiveLyric,
                )
            }
        }
    }
}

/**
 * Timed scrolling lyrics with user browse detection, AnchoredLyricRow candidate seeking,
 * and return-to-realtime controls.
 */
@Composable
private fun PhoneTimedLyricsViewport(
    lyrics: LyricsContent.Timed,
    playbackPositionMs: Long,
    playbackIsPlaying: Boolean,
    lyricsDisplayCapabilities: LyricsDisplayCapabilities,
    lyricsDisplayMode: LyricsDisplayMode,
    lyricTypography: PageLyricsTypographyPreference,
    onLyricPlay: (Long) -> Unit,
    modifier: Modifier = Modifier,
) {
    val listState = rememberLazyListState()
    val framePosition = rememberKaraokeFramePosition(playbackPositionMs, playbackIsPlaying, lyrics)
    var browseSession by remember(lyrics) { mutableStateOf(LyricsBrowseSession()) }
    var previousFollowedIndex by remember(lyrics) { mutableIntStateOf(-1) }
    val currentLineIndex = lyrics.currentLineIndex(playbackPositionMs)

    val browseConnection = remember(lyrics, listState) {
        object : NestedScrollConnection {
            override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset {
                if (source == NestedScrollSource.UserInput && abs(available.y) > 0.5f) {
                    focusedLyricIndex(listState.layoutInfo)?.let { candidate ->
                        browseSession = browseSession.browse(candidate, lyrics.lines.size)
                    }
                }
                return Offset.Zero
            }
        }
    }

    LaunchedEffect(currentLineIndex, browseSession.isBrowsing) {
        if (!browseSession.isBrowsing) {
            listState.followLyricLine(
                index = currentLineIndex,
                previousIndex = previousFollowedIndex,
                largeJumpDistance = 4,
            )
            previousFollowedIndex = currentLineIndex
        }
    }

    LaunchedEffect(listState, browseSession.isBrowsing) {
        snapshotFlow { focusedLyricIndex(listState.layoutInfo) }
            .distinctUntilChanged()
            .collect { candidate ->
                if (browseSession.isBrowsing && candidate != null) {
                    browseSession = browseSession.browse(candidate, lyrics.lines.size)
                }
            }
    }

    LaunchedEffect(browseSession.isBrowsing, browseSession.candidateLineIndex) {
        if (browseSession.isBrowsing) {
            val candidateAtRest = browseSession.candidateLineIndex
            delay(PHONE_LYRICS_BROWSE_INACTIVITY_TIMEOUT_MS)
            if (browseSession.isBrowsing && browseSession.candidateLineIndex == candidateAtRest) {
                browseSession = browseSession.returnToRealtime()
            }
        }
    }

    val showPhonetic = lyricsDisplayMode == LyricsDisplayMode.ROMANIZATION && lyricsDisplayCapabilities.romanization
    val showTranslation = lyricsDisplayMode == LyricsDisplayMode.TRANSLATION && lyricsDisplayCapabilities.translation

    Box(modifier = modifier.fillMaxSize()) {
        LazyColumn(
            state = listState,
            modifier = Modifier
                .fillMaxSize()
                .verticalEdgeFadeMask()
                .nestedScroll(browseConnection)
                .semantics { contentDescription = "沉浸歌词，可上下滚动浏览" },
            contentPadding = PaddingValues(
                horizontal = 16.dp,
                vertical = 120.dp,
            ),
        ) {
            itemsIndexed(
                items = lyrics.lines,
                key = { index, line -> "$index:${line.startPositionMs}" },
            ) { index, line ->
                val isCurrent = index == currentLineIndex
                val isCandidate = browseSession.isBrowsing && browseSession.candidateLineIndex == index

                PhoneTimedLyricRow(
                    line = line,
                    distanceFromCurrent = abs(index - currentLineIndex),
                    isCurrent = isCurrent,
                    isCandidate = isCandidate,
                    showPhonetic = showPhonetic,
                    showTranslation = showTranslation,
                    lyricTypography = lyricTypography,
                    framePosition = framePosition,
                    onCandidateActivated = {
                        val request = browseSession.activateCandidate(lyrics) ?: return@PhoneTimedLyricRow
                        onLyricPlay(request.positionMs)
                        browseSession = browseSession.returnToRealtime()
                    },
                )
            }
        }

        // Return to Realtime Floating Pill
        AnimatedVisibility(
            visible = browseSession.isBrowsing,
            enter = fadeIn(tween(180)),
            exit = fadeOut(tween(180)),
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .padding(bottom = 20.dp),
        ) {
            KcpGlassSurface(
                level = GlassLevel.Level1,
                shape = RoundedCornerShape(KcpRadii.pill),
            ) {
                TextButton(
                    onClick = { browseSession = browseSession.returnToRealtime() },
                    modifier = Modifier.semantics {
                        contentDescription = "返回实时歌词，不跳转播放位置"
                    },
                ) {
                    Text(
                        text = "返回实时歌词",
                        style = MaterialTheme.typography.bodyMedium.copy(
                            fontWeight = FontWeight.Medium,
                            fontSize = 13.sp,
                        ),
                        color = PhoneNativeTokens.AccentCyan,
                    )
                }
            }
        }
    }
}

/**
 * Single Phone Immersive Lyric Row. Uses AnchoredLyricRow for candidate overlays
 * without perturbing stable line measurement.
 */
@Composable
private fun PhoneTimedLyricRow(
    line: TimedLyricLine,
    distanceFromCurrent: Int,
    isCurrent: Boolean,
    isCandidate: Boolean,
    showPhonetic: Boolean,
    showTranslation: Boolean,
    lyricTypography: PageLyricsTypographyPreference,
    framePosition: State<Long>,
    onCandidateActivated: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val targetColor = when {
        isCandidate -> PhoneNativeTokens.AccentCyan
        isCurrent -> PhoneNativeTokens.AccentCyan
        distanceFromCurrent == 1 -> Color(0xBF475569) // 75%
        distanceFromCurrent == 2 -> Color(0x8C64748B) // 55%
        else -> Color(0x6664748B) // 40%
    }
    val animatedLineColor by animateColorAsState(
        targetValue = targetColor,
        animationSpec = spring(stiffness = Spring.StiffnessMediumLow, dampingRatio = Spring.DampingRatioNoBouncy),
        label = "phone-lyric-color",
    )

    val baseFontSize = when {
        isCurrent -> 18.sp
        distanceFromCurrent == 1 -> 14.sp
        else -> 13.sp
    }
    val fontWeight = when {
        isCurrent -> FontWeight.Bold
        distanceFromCurrent == 1 -> FontWeight.Medium
        else -> FontWeight.Normal
    }

    val lyricStyle = KcpTheme.lyricTypography.currentLine.copy(
        fontSize = baseFontSize,
        lineHeight = (baseFontSize.value * 1.35f).sp,
        fontWeight = fontWeight,
    ).withPageLyricsTypography(lyricTypography)

    AnchoredLyricRow(
        isCandidate = isCandidate,
        lineStartMs = line.startPositionMs,
        onCandidateActivated = onCandidateActivated,
        accentColor = PhoneNativeTokens.AccentCyan,
        minimumHeight = 44.dp,
        compact = true,
        modifier = modifier.fillMaxWidth().padding(vertical = 4.dp),
    ) {
        Column(
            modifier = Modifier.fillMaxWidth(),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            if (isCurrent && !isCandidate && line.words.isNotEmpty()) {
                StableKaraokeText(
                    words = line.words,
                    lineStartMs = line.startPositionMs,
                    framePosition = framePosition,
                    activeColor = PhoneNativeTokens.AccentCyan,
                    inactiveColor = Color(0xFF8A9CAD),
                    textStyle = lyricStyle,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.fillMaxWidth(),
                )
            } else {
                Text(
                    text = line.text,
                    style = lyricStyle,
                    color = animatedLineColor,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.fillMaxWidth(),
                )
            }

            if (showPhonetic) {
                line.romanization?.let { romanization ->
                    Spacer(modifier = Modifier.height(2.dp))
                    Text(
                        text = romanization,
                        style = MaterialTheme.typography.bodySmall.copy(
                            fontSize = if (isCurrent) 12.sp else 10.sp,
                            fontWeight = if (isCurrent) FontWeight.Medium else FontWeight.Normal,
                        ),
                        color = if (isCurrent || isCandidate) Color(0xF200A8FF) else Color(0xB394A3B8),
                        textAlign = TextAlign.Center,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            }

            if (showTranslation) {
                line.translation?.let { translation ->
                    Spacer(modifier = Modifier.height(2.dp))
                    Text(
                        text = translation,
                        style = MaterialTheme.typography.bodySmall.copy(
                            fontSize = if (isCurrent) 12.sp else 10.sp,
                            fontWeight = if (isCurrent) FontWeight.Medium else FontWeight.Normal,
                        ),
                        color = if (isCurrent || isCandidate) Color(0xE6334155) else Color(0xB364748B),
                        textAlign = TextAlign.Center,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            }
        }
    }
}

/**
 * True alpha-mask edge fade applied directly to scrolling lyrics lists so entering/exiting lines
 * dissolve smoothly into the ambient gradient background without solid-color seams.
 */
private fun Modifier.verticalEdgeFadeMask(
    topFadeHeight: Dp = 56.dp,
    bottomFadeHeight: Dp = 56.dp,
): Modifier = this
    .graphicsLayer(compositingStrategy = CompositingStrategy.Offscreen)
    .drawWithContent {
        drawContent()
        val height = size.height
        if (height > 0f) {
            val topFraction = maxOf(topFadeHeight.toPx() / height, 0.14f).coerceIn(0.08f, 0.24f)
            val bottomFraction = (1f - maxOf(bottomFadeHeight.toPx() / height, 0.14f)).coerceIn(0.76f, 0.92f)
            drawRect(
                brush = Brush.verticalGradient(
                    0.0f to Color.Transparent,
                    0.02f to Color.Transparent,
                    topFraction to Color.Black,
                    bottomFraction to Color.Black,
                    0.98f to Color.Transparent,
                    1.0f to Color.Transparent,
                ),
                blendMode = BlendMode.DstIn,
            )
        }
    }
